import ChatKit
import CryptoKit
import ETLKit
import NotifyKit
import SwiftUI
import UniformTypeIdentifiers

/// 성적 파일에서 내 점수 찾기 창의 상태(Kotlin `ResolveState`).
enum ScoreResolveState: Equatable {
    case idle
    case working
    case choose([GradeSheet.Candidate])
    case message(String)
}

/// 직접 올린 파일을 읽은 표(Kotlin `GradeFileSync.Upload`). 메모리에만 두고 창을 닫으면 버린다(다른 학생 점수가 든 표를 저장하지 않는다).
final class ScoreUploadTables {
    let tables: [GradeSheet.Table]
    let courseId: Int64?
    let courseName: String
    let hash: String
    let fileName: String

    init(tables: [GradeSheet.Table], courseId: Int64?, courseName: String, hash: String, fileName: String) {
        self.tables = tables
        self.courseId = courseId
        self.courseName = courseName
        self.hash = hash
        self.fileName = fileName
    }
}

/// "파일 올려 분석" 창(Kotlin `UploadUi`). [reading]이면 읽는 중, [ai]면 AI 안내와 "AI로 분석하기", [resolveHint]가 있으면 내 점수 찾기.
/// 고른 파일([data])은 이 창이 떠 있는 동안만 메모리에 둔다.
struct ScoreUpload: Identifiable {
    let id = UUID().uuidString
    let course: ScoreSummary.Course
    let name: String
    let mime: String
    let data: Data
    let kind: GradeUpload.Kind
    var message: String?
    var ai = false
    var reading = true
    var resolveHint: String?
    var tables: ScoreUploadTables?
}

/// 화면 문구 도우미.
enum ScoreStatsText {
    /// 과목명 앞의 "2026-2 "와 뒤의 분반 "(001)"을 떼어 짧게.
    static func shortCourse(_ name: String) -> String {
        name.replacingOccurrences(of: #"^\d{4}-\d\s+"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"\s*\(\d{3}\)$"#, with: "", options: .regularExpression)
    }

    static let pendingHint = "학번을 넣으면 파일을 다시 받아 내 행을 찾아요. 학번은 이 폰에만 저장돼 다음 파일부터 자동으로 써요."
}

/// 성적 통계 화면(Kotlin `ScoreStatsActivity`)의 상태와 동작. 화면이 보이는 동안 하나.
@MainActor
@Observable
final class ScoreStatsModel {
    private(set) var rows: [ScoreRow] = []
    /// 칩에 보일 과목: 통계가 있는 과목 + 이번 학기 eTL 과목·시간표에 직접 추가한 수업(숨긴 과목 제외).
    private(set) var courses: [ScoreSummary.Course] = []
    private(set) var hiddenCount = 0
    private(set) var loading = false
    /// 과목 칩 선택(마지막 선택을 기억, 그 과목이 사라지면 전체).
    var course = ScoreSummary.ALL {
        didSet { if course != oldValue { Self.uiPrefs.set(course, for: "course") } }
    }
    /// 내 점수를 못 찾은 성적 파일(출처만).
    private(set) var pending: [GradeFilePending] = []
    private(set) var needsId = false
    /// 확인 때 읽은 성적 파일의 내 점수 찾기 창(보류 항목).
    var resolving: GradeFilePending?
    var resolveState: ScoreResolveState = .idle
    /// 폰에 받아 여는 중인 성적 파일(보류 키).
    private(set) var opening: Set<String> = []
    var previewURL: URL?
    var editing: ScoreRow?
    var deleting: ScoreRow?
    /// "파일 올려 분석": "전체"에서 눌렀을 때 먼저 과목을 고르는 창, 파일 고르기 창, 고른 파일의 창.
    var choosingCourse = false
    var importing = false
    var upload: ScoreUpload?
    @ObservationIgnored private var pickCourse: ScoreSummary.Course?
    @ObservationIgnored private var autoRefreshed = false

    private static let uiPrefs = UserDefaultsStore(namespace: "score_stats_ui")

    init() {
        course = Self.uiPrefs.string("course") ?? ScoreSummary.ALL
    }

    /// 채팅 상단 칩·서랍 점에 보일 "내 점수 확인할 성적 파일" 수(숨긴 과목 제외, 네트워크 없음).
    nonisolated static func pendingCount() -> Int {
        let filter = SchedStores.courses.load()
        return SchedStores.gradeFiles.pending().filter { !filter.hidden($0.source.courseId) }.count
    }

    private var sync: GradeFileSync { AppWiring.notifyStores.gradeSync }

    // MARK: 읽기

    func reload() {
        let filter = SchedStores.courses.load()
        let all = SchedStores.scoreStats.rows()
        rows = all.filter { !filter.hidden($0.entry.courseId) }
        hiddenCount = all.count - rows.count
        let known = Self.knownCourses().filter { !filter.hidden($0.id) }.map { ScoreSummary.Course(ScoreSummary.idKey($0.id), $0.name) }
        courses = ScoreSummary.courses(rows, known: known)
        course = ScoreSummary.selected(course, courses)
        pending = SchedStores.gradeFiles.pending().filter { !filter.hidden($0.source.courseId) }
        needsId = !pending.isEmpty && SchedStores.studentIds.needsManual
    }

    /// 인식한 과목(네트워크 없음, Android `knownCourses`): 받아 둔 과제·수강편람 시간표의 이번 학기 eTL 과목(없으면 과목별 알림 화면이
    /// 받아 둔 목록)과 시간표에 직접 추가한 수업(음수 ID). eTL 점수가 없는 과목도 칩으로 골라 파일을 올릴 수 있게 한다.
    private static func knownCourses() -> [CourseRef] {
        let tt = SchedStores.timetable
        var etl = CourseFilterLogic.fallbackCourses(SchedStores.snapshot.load()?.assignments ?? [], tt.loadCatalog()?.courses ?? [])
        if etl.isEmpty { etl = SchedStores.courses.loadAll().known }
        return etl.filter { $0.id > 0 } + tt.customCourses().map { CourseRef($0.courseId, $0.name) }
    }

    func rowsOf(_ key: String) -> [ScoreRow] { ScoreSummary.rowsOf(rows, key) }

    func pendingOf(_ r: ScoreRow) -> GradeFilePending? {
        pending.first { p in r.ids.contains { $0.hasPrefix("xlsx:") && String($0.dropFirst(5)).hasPrefix(p.key + ":") } }
    }

    /// 통계 줄이 없는 보류 파일(전체 보기 아래 목록).
    var orphanPending: [GradeFilePending] { pending.filter { p in !rows.contains { pendingOf($0)?.key == p.key } } }

    func coursePending(_ key: String) -> [GradeFilePending] { pending.filter { "id:\($0.source.courseId)" == key } }

    // MARK: 화면 열기·새로 받기

    func onAppear(resolveKey: String?) {
        reload()
        if let resolveKey, resolving == nil, let p = pending.first(where: { $0.key == resolveKey }) ?? pending.first {
            openResolve(p)
        }
        // 과제 캐시가 새 것이어도 공지(120일)·게시판 성적 공지는 아직 읽지 않았을 수 있다. 게시판은 요청이 많아 6시간에 한 번만 자동으로.
        let cachedAt = SchedStores.snapshot.load()?.takenAt
        if !autoRefreshed && BoardScoreStats.shouldAutoRefresh(cachedAt, SchedStores.scoreStats.scannedAt(), Date().epochMilli) {
            autoRefreshed = true
            refresh(quiet: true)
        }
    }

    func refresh(quiet: Bool = false) {
        if loading { return }
        guard let token = SchedStores.token() else {
            if !quiet { ToastCenter.shared.show(School.current.lms("eTL에 연결하면 eTL 점수 분포를 받아 와요")) }
            return
        }
        loading = true
        let sync = self.sync
        Task {
            let msg = await Self.fetchAll(token, sync)
            loading = false
            reload()
            if let msg { ToastCenter.shared.show(msg) }
        }
    }

    /// 과제 목록(점수 분포)·공지 120일분·게시판 성적 공지·성적 파일을 받아 저장한다. 돌려주는 글은 실패 안내(없으면 nil).
    nonisolated private static func fetchAll(_ token: String, _ sync: GradeFileSync) async -> String? {
        do {
            let client = try EtlClient(token)
            let snapshot = try await SnapshotFetcher.fetch(client, Date(), announcementDays: 120)
            SchedStores.snapshot.save(snapshot)
            var errors = snapshot.errors
            // 가상 eTL은 외부 게시판(LearningX)에 접속하지 않는다.
            // 가상 eTL·Moodle 학교·고려대는 외부 게시판(LearningX)에 접속하지 않는다.
            let board: BoardClient? = StudyDataProfile.isDemo || !client.learningX ? nil : BoardClient(client, owner: BoardSession.ownerOf(token))
            var boardFiles: [(GradeFileSource, GradeFileRef)] = []
            if let board {
                let boards = try await BoardScoreStats.fetch(board, snapshot.courses, snapshot.assignments, snapshot.takenAt)
                SchedStores.scoreStats.addNew(boards.entries)
                errors += boards.errors
                boardFiles = boards.files
            }
            // 성적 글에 붙은 엑셀·CSV 성적 파일도 조용히 받아 읽고 지운다(집계·내 점수만 저장).
            do { _ = try await sync.fromAnnouncements(client, board, snapshot, snapshot.takenAt) } catch let e as EtlAuthException { throw e } catch {}
            do { _ = try await sync.process(client, board, boardFiles, snapshot.assignments, snapshot.takenAt) } catch let e as EtlAuthException { throw e } catch {}
            SchedStores.scoreStats.markScanned(snapshot.takenAt.epochMilli)
            return errors.first.map { "일부 통계를 받지 못했어요: \($0)" }
        } catch is EtlAuthException {
            return School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요")
        } catch let e as EtlException {
            return "새로 받지 못했어요: \(e.message)"
        } catch {
            return "새로 받지 못했어요(\(String(describing: type(of: error))))"
        }
    }

    // MARK: 통계 고치기·지우기

    func setScore(_ r: ScoreRow, _ my: Double?, _ points: Double?) {
        if let id = r.ids.first { SchedStores.scoreStats.setMyScore(id, my, points) }
        reload()
    }

    func delete(_ r: ScoreRow) {
        SchedStores.scoreStats.delete(r.ids)
        reload()
    }

    // MARK: 성적 파일에서 내 점수 찾기

    private static func client() -> EtlClient? { SchedStores.token().flatMap { try? EtlClient($0) } }
    private static func board(_ c: EtlClient?) -> BoardClient? {
        guard let c, let token = SchedStores.token(), !StudyDataProfile.isDemo, c.learningX else { return nil }
        return BoardClient(c, owner: BoardSession.ownerOf(token))
    }
    private static var assignments: [AssignmentItem] { SchedStores.snapshot.load()?.assignments ?? [] }

    func openResolve(_ p: GradeFilePending) {
        resolveState = .idle
        resolving = p
    }

    /// "학번을 넣으면 …" 줄에서 저장: 다음 파일부터 자동으로 쓰고, 남은 보류 항목도 조용히 다시 맞춰 본다.
    func saveId(_ id: String) {
        SchedStores.studentIds.setManual(id, SchedStores.studentIds.manualName)
        ToastCenter.shared.show("학번을 저장했어요. 성적 파일에서 내 점수를 다시 찾아볼게요")
        let sync = self.sync
        Task {
            let c = Self.client()
            await sync.retryAll(client: c, board: Self.board(c), assignments: Self.assignments)
            reload()
        }
    }

    /// 보류 항목: 학번(+이름)을 넣고 파일을 다시 받아 맞춰 본다.
    func findPending(_ p: GradeFilePending, id: String?, name: String?) {
        let sync = self.sync
        runResolve(p.key) { c, b, a in await sync.resolve(p.key, studentId: id, name: name, client: c, board: b, assignments: a) }
    }

    func choosePending(_ p: GradeFilePending, _ cand: GradeSheet.Candidate) {
        let sync = self.sync
        runResolve(p.key) { c, b, a in await sync.choose(p.key, cand, client: c, board: b, assignments: a) }
    }

    /// "이 파일에 내 점수 없음": 다시 묻지 않는다.
    func dismissPending(_ p: GradeFilePending) {
        sync.dismiss(p.key)
        resolving = nil
        reload()
    }

    /// 보류 항목([key]) 또는 직접 올린 파일(nil)에서 내 점수 찾기. 찾으면 남은 보류 항목도 같은 학번으로 다시 맞춘다.
    private func runResolve(_ key: String?, _ block: @escaping (EtlClient?, BoardClient?, [AssignmentItem]) async -> GradeFileSync.Resolve) {
        resolveState = .working
        let sync = self.sync
        Task {
            let c = Self.client()
            let b = Self.board(c)
            let a = Self.assignments
            let r = await block(c, b, a)
            if case .found = r { await sync.retryAll(except: key, client: c, board: b, assignments: a) }
            switch r {
            case .found:
                resolving = nil
                upload = nil
                ToastCenter.shared.show("내 점수를 찾아 넣었어요")
            case .choose(let list):
                resolveState = .choose(list)
            case .notFound:
                resolveState = .message("이 파일에서 찾지 못했어요. 학번(과 이름)을 확인해 주세요")
            case .failed(let m):
                resolveState = .message(m)
            }
            reload()
        }
    }

    /// 성적 파일 이름을 누르면: etl_download처럼 파일 앱의 영민이 폴더에 받아 미리 보기(Quick Look, 공유 가능)로 연다.
    func openFile(_ p: GradeFilePending) {
        if opening.contains(p.key) { return }
        guard let c = Self.client() else {
            ToastCenter.shared.show(School.current.lms("eTL에 연결해 주세요"))
            return
        }
        opening.insert(p.key)
        let sync = self.sync
        let board = Self.board(c)
        Task {
            var opened: URL?
            var message: String?
            do {
                let meta = try await sync.metadata(c, board, p.source, p.file)
                let saved = try await EtlDownloads.saveAttachment(c, meta: meta, saveToUser: true)
                opened = saved.userFile ?? saved.file
            } catch is EtlAuthException {
                message = School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요")
            } catch let e as EtlException {
                if e.kind == "timeout" || e.kind == "network" {
                    message = School.current.lms("eTL에 연결하지 못했어요. 잠시 뒤 다시 해 주세요")
                } else if e.message.contains("잠겨") {
                    message = School.current.lms("eTL에서 잠긴 파일이라 받을 수 없어요")
                } else {
                    message = "파일을 받지 못했어요: \(e.message)"
                }
            } catch {
                message = "파일을 받지 못했어요(\(String(describing: type(of: error))))"
            }
            opening.remove(p.key)
            if let opened { previewURL = opened }
            if let message { ToastCenter.shared.show(message) }
        }
    }

    // MARK: 파일 올려 분석(Android 2026-12-02)
    // 엑셀·CSV는 폰에서 GradeSheet로 읽어 저장하고(파일·다른 학생 점수는 남기지 않음), 사진·PDF 등은 사용자가 고르면 새 대화에 첨부해
    // 입력창만 채운다(보내지 않음). 과목 칩을 골랐으면 그 과목, "전체"면 먼저 과목을 묻는다.

    func startUpload() {
        guard let selected = courses.first(where: { $0.key == course }) else {
            choosingCourse = true
            return
        }
        pickCourse = selected
        importing = true
    }

    /// 과목 고르기 창에서 고른 과목.
    func pick(_ c: ScoreSummary.Course) {
        pickCourse = c
        // 과목 고르기 창이 닫힌 뒤에 파일 고르기 창을 연다(겹쳐 띄우면 SwiftUI가 무시한다).
        Task {
            try? await Task.sleep(nanoseconds: 350_000_000)
            importing = true
        }
    }

    /// 파일 고르기 결과: 앞 바이트·형식으로 종류를 보고, 엑셀·CSV면 폰에서 읽어 저장한다. 파일은 메모리에만 읽는다.
    func picked(_ result: Result<[URL], Error>) {
        guard let c = pickCourse else { return }
        guard case .success(let urls) = result, let url = urls.first else {
            if case .failure = result { ToastCenter.shared.show("파일을 열 수 없어요") }
            return
        }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
        let type = (try? url.resourceValues(forKeys: [.contentTypeKey]).contentType) ?? UTType(filenameExtension: url.pathExtension)
        let name = EtlLogic.safeName(url.lastPathComponent, "파일")
        if type?.conforms(to: .image) != true && size > AttachmentLogic.MAX_FILE_BYTES {
            ToastCenter.shared.show("50MB보다 큰 파일은 올릴 수 없어요")
            return
        }
        guard let data = try? Data(contentsOf: url) else {
            ToastCenter.shared.show("파일을 열 수 없어요")
            return
        }
        let mime = type?.preferredMIMEType
        let kind = GradeUpload.detect(mime, name, data)
        let u = ScoreUpload(course: c, name: name, mime: mime ?? (kind == .image ? "image/jpeg" : "application/octet-stream"),
                            data: data, kind: kind)
        upload = u
        analyze(u)
    }

    private static func courseAssignments(_ courseId: Int64?) -> [(Int64, String, Double?)] {
        guard let courseId else { return [] }
        return assignments.filter { $0.courseId == courseId }.map { ($0.assignmentId, $0.name, $0.points) }
    }

    /// 엑셀·CSV: 학번·이름(eTL에 연결돼 있으면 7일에 한 번 새로 받음)으로 내 행을 찾아 저장하고 결과를 창에 보인다.
    private func analyze(_ start: ScoreUpload) {
        var u = start
        guard u.kind.onDevice else {
            u.reading = false
            u.ai = true
            upload = u
            return
        }
        let tables: [GradeSheet.Table]
        do {
            tables = try GradeUpload.tables(u.data, kind: u.kind, name: u.name)
        } catch let e as EtlException {
            u.reading = false
            u.ai = true
            u.message = "\(e.message). AI로 분석해 볼 수 있어요."
            upload = u
            return
        } catch {
            u.reading = false
            u.message = "파일을 열지 못했어요(\(String(describing: type(of: error))))"
            upload = u
            return
        }
        let hash = SHA256.hash(data: u.data).map { String(format: "%02x", $0) }.joined()
        let box = ScoreUploadTables(tables: tables, courseId: ScoreSummary.courseId(u.course.key), courseName: u.course.name, hash: hash, fileName: u.name)
        Task {
            if let c = Self.client() { try? await SchedStores.studentIds.refreshAuto(c) }
            guard upload?.id == u.id else { return } // 그 사이 취소
            let r = Self.saveUpload(box, SchedStores.studentIds.identity(), nil)
            var next = u
            next.reading = false
            let saved = "통계 \(r.columns.count)개를 저장했어요."
            if !r.confident {
                next.ai = true
                next.message = "점수 표를 찾지 못했어요. 제목 행과 5명 이상의 점수 열이 있어야 폰에서 읽을 수 있어요. AI로 분석해 볼 수 있어요."
            } else if r.match == .FOUND {
                next.message = "\(saved) 내 점수도 찾았어요."
            } else if !r.identifiable {
                next.message = "\(saved) 학번·이름 열이 없어 내 점수는 카드의 ‘내 점수 넣기’로 넣어 주세요."
            } else {
                next.resolveHint = "\(saved) 학번을 넣으면 이 파일에서 내 행을 찾아요. 학번은 이 폰에만 저장돼 다음 파일부터 자동으로 써요."
                next.tables = box
                resolveState = r.match == .AMBIGUOUS ? .choose(r.candidates) : .idle
            }
            upload = next
            reload()
        }
    }

    /// 표 → 저장. 같은 파일을 다시 올리면 같은 id라 바꾸고, 이번에 내 행을 못 찾았으면 전의 내 점수는 둔다. 지운 적 있어도 직접 올리면 다시 넣는다.
    private static func saveUpload(_ u: ScoreUploadTables, _ me: GradeSheet.Identity, _ choose: GradeSheet.Candidate?) -> GradeSheet.Result {
        let r = choose.map { GradeSheet.choose(u.tables, $0) } ?? GradeSheet.analyze(u.tables, me)
        let fresh = GradeUpload.entries(r, courseId: u.courseId, courseName: u.courseName, hash: u.hash, fileName: u.fileName,
                                        assignments: courseAssignments(u.courseId), nowMs: Date().epochMilli)
        GradeUpload.keepMine(fresh, SchedStores.scoreStats.load()).forEach { SchedStores.scoreStats.upsert($0) }
        return r
    }

    private static func uploadResolve(_ r: GradeSheet.Result) -> GradeFileSync.Resolve {
        if !r.confident { return .failed("파일을 읽지 못했어요") }
        switch r.match {
        case .FOUND: return .found(r.columns.count)
        case .AMBIGUOUS: return .choose(r.candidates)
        default: return .notFound
        }
    }

    /// 직접 올린 파일: 학번(+이름)을 넣고 메모리의 표로 다시 맞춰 본다(다시 받을 곳이 없다). 학번은 저장해 다음 파일부터 쓴다.
    func findUpload(_ u: ScoreUploadTables, id: String?, name: String?) {
        let ids = SchedStores.studentIds
        if !(id ?? "").isEmpty || !(name ?? "").isEmpty { ids.setManual(id ?? ids.manualId, name ?? ids.manualName) }
        runResolve(nil) { _, _, _ in await MainActor.run { Self.uploadResolve(Self.saveUpload(u, ids.identity(), nil)) } }
    }

    func chooseUpload(_ u: ScoreUploadTables, _ cand: GradeSheet.Candidate) {
        runResolve(nil) { _, _, _ in await MainActor.run { Self.uploadResolve(Self.saveUpload(u, GradeSheet.Identity(), cand)) } }
    }

    /// 사진·PDF·못 읽은 파일: 새 대화에 첨부하고 입력창만 채운다. 사용자가 보내야 OpenAI로 간다.
    func sendToAI(_ app: AppState) {
        guard let u = upload else { return }
        upload = nil
        guard let a = ChatController.saveUpload(data: u.data, name: u.name, mime: u.mime) else {
            ToastCenter.shared.show("첨부하지 못했어요")
            return
        }
        let text = GradeUpload.prefill(ScoreStatsText.shortCourse(u.course.name), ScoreSummary.courseId(u.course.key))
        app.chatController().openNewConversation(prefill: text, attachments: [a])
        app.openFromNotification(prefill: nil, route: nil, chat: true)
    }
}

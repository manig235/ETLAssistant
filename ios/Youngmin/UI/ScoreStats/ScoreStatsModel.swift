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

/// 내 점수 찾기 창이 다루는 파일: 확인 때 읽은 성적 파일(보류 목록) 또는 방금 올린 파일(메모리에만 있는 표).
enum ScoreResolveTarget: Identifiable {
    case pending(GradeFilePending)
    case upload(ScoreUploadTables)

    var id: String {
        switch self {
        case .pending(let p): return "p:" + p.key
        case .upload(let u): return "u:" + u.id
        }
    }

    var title: String {
        switch self {
        case .pending(let p): return "\(ScoreStatsText.shortCourse(p.source.courseName)) · \(p.file.name)"
        case .upload(let u): return "\(ScoreStatsText.shortCourse(u.courseName)) · \(u.fileName)"
        }
    }
}

/// 올린 파일을 읽은 표(내 점수 찾기용). 창을 닫으면 버린다. 파일·다른 학생 점수는 저장하지 않는다.
final class ScoreUploadTables {
    let id = UUID().uuidString
    let tables: [GradeSheet.Table]
    let courseId: Int64
    let courseName: String
    let sha256: String
    let fileName: String

    init(tables: [GradeSheet.Table], courseId: Int64, courseName: String, sha256: String, fileName: String) {
        self.tables = tables
        self.courseId = courseId
        self.courseName = courseName
        self.sha256 = sha256
        self.fileName = fileName
    }
}

/// 고른 파일 하나(분석하는 동안만 메모리에 둔다).
struct ScoreUpload: Identifiable {
    enum Phase: Equatable {
        case ready
        case unreadable(String)
    }

    let id = UUID().uuidString
    let name: String
    let data: Data
    let mime: String
    let kind: GradeUpload.Kind
    let courseId: Int64
    let courseName: String
    var phase: Phase = .ready
}

/// 화면 문구 도우미.
enum ScoreStatsText {
    /// 과목명 앞의 "2026-2 "와 뒤의 분반 "(001)"을 떼어 짧게.
    static func shortCourse(_ name: String) -> String {
        name.replacingOccurrences(of: #"^\d{4}-\d\s+"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"\s*\(\d{3}\)$"#, with: "", options: .regularExpression)
    }

    static let uploadHint = "엑셀·CSV는 폰에서 바로, 사진·PDF는 AI로 분석해요"
}

/// 성적 통계 화면(Kotlin `ScoreStatsActivity`)의 상태와 동작. 화면이 보이는 동안 하나.
@MainActor
@Observable
final class ScoreStatsModel {
    private(set) var rows: [ScoreRow] = []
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
    var resolve: ScoreResolveTarget?
    var resolveState: ScoreResolveState = .idle
    /// 폰에 받아 여는 중인 성적 파일(보류 키).
    private(set) var opening: Set<String> = []
    var previewURL: URL?
    var editing: ScoreRow?
    var deleting: ScoreRow?
    /// "파일 올려 분석": 과목을 고르는 중인가, 고른 과목, 파일 고르기 창, 고른 파일.
    var askingCourse = false
    var importing = false
    var upload: ScoreUpload?
    @ObservationIgnored private var uploadCourse: ScoreSummary.Course?
    @ObservationIgnored private var autoRefreshed = false
    /// 마지막 새로 받기에서 받은 이번 학기 과목(통계가 없는 과목도 칩으로 보인다).
    @ObservationIgnored private var lastCourses: [CourseRef] = []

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
        courses = ScoreSummary.courses(rows, known: knownCourses(filter))
        course = ScoreSummary.selected(course, courses)
        pending = SchedStores.gradeFiles.pending().filter { !filter.hidden($0.source.courseId) }
        needsId = !pending.isEmpty && SchedStores.studentIds.needsManual
    }

    /// 칩에 보일 과목: 이번 학기 eTL 과목(마지막으로 받은 과목·받아 둔 과제·과목별 알림 목록·시간표) + 직접 넣은 수업(음수 ID). 숨긴 과목은 뺀다.
    private func knownCourses(_ filter: CourseFilter) -> [(id: Int64, name: String)] {
        var out: [(id: Int64, name: String)] = []
        var seen = Set<Int64>()
        func add(_ id: Int64, _ name: String) {
            if id == 0 || filter.hidden(id) || name.trimmingCharacters(in: .whitespaces).isEmpty || !seen.insert(id).inserted { return }
            out.append((id: id, name: name))
        }
        for c in lastCourses { add(c.id, c.name) }
        for a in SchedStores.snapshot.load()?.assignments ?? [] where a.courseId > 0 { add(a.courseId, a.courseName) }
        for c in SchedStores.courses.loadAll().known { add(c.id, c.name) }
        for c in SchedStores.timetable.load()?.courses ?? [] { add(c.courseId, c.name) }
        return out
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
        if let resolveKey, resolve == nil, let p = pending.first(where: { $0.key == resolveKey }) ?? pending.first {
            resolveState = .idle
            resolve = .pending(p)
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
            if !quiet { ToastCenter.shared.show("eTL에 연결하면 eTL 점수 분포를 받아 와요") }
            return
        }
        loading = true
        let sync = self.sync
        Task {
            let (msg, courses) = await Self.fetchAll(token, sync)
            if !courses.isEmpty { lastCourses = courses }
            loading = false
            reload()
            if let msg { ToastCenter.shared.show(msg) }
        }
    }

    /// 과제 목록(점수 분포)·공지 120일분·게시판 성적 공지·성적 파일을 받아 저장한다. 돌려주는 글은 실패 안내(없으면 nil).
    nonisolated private static func fetchAll(_ token: String, _ sync: GradeFileSync) async -> (String?, [CourseRef]) {
        do {
            let client = try EtlClient(token)
            let snapshot = try await SnapshotFetcher.fetch(client, Date(), announcementDays: 120)
            SchedStores.snapshot.save(snapshot)
            var errors = snapshot.errors
            // 가상 eTL은 외부 게시판(LearningX)에 접속하지 않는다.
            let board: BoardClient? = StudyDataProfile.isDemo ? nil : BoardClient(client, owner: BoardSession.ownerOf(token))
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
            return (errors.first.map { "일부 통계를 받지 못했어요: \($0)" }, snapshot.courses)
        } catch is EtlAuthException {
            return ("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요", [])
        } catch let e as EtlException {
            return ("새로 받지 못했어요: \(e.message)", [])
        } catch {
            return ("새로 받지 못했어요(\(String(describing: type(of: error))))", [])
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
        guard let c, let token = SchedStores.token(), !StudyDataProfile.isDemo else { return nil }
        return BoardClient(c, owner: BoardSession.ownerOf(token))
    }
    private static var assignments: [AssignmentItem] { SchedStores.snapshot.load()?.assignments ?? [] }

    func openResolve(_ p: GradeFilePending) {
        resolveState = .idle
        resolve = .pending(p)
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

    /// 찾기(학번·이름) 또는 후보 고르기.
    func find(_ target: ScoreResolveTarget, id: String?, name: String?) {
        switch target {
        case .pending(let p):
            let sync = self.sync
            runResolve(p.key) { c, b, a in await sync.resolve(p.key, studentId: id, name: name, client: c, board: b, assignments: a) }
        case .upload(let u):
            if !(id ?? "").isEmpty || !(name ?? "").isEmpty {
                let ids = SchedStores.studentIds
                ids.setManual(id ?? ids.manualId, name ?? ids.manualName)
            }
            applyUpload(u, GradeSheet.analyze(u.tables, SchedStores.studentIds.identity()))
        }
    }

    func choose(_ target: ScoreResolveTarget, _ cand: GradeSheet.Candidate) {
        switch target {
        case .pending(let p):
            let sync = self.sync
            runResolve(p.key) { c, b, a in await sync.choose(p.key, cand, client: c, board: b, assignments: a) }
        case .upload(let u):
            applyUpload(u, GradeSheet.choose(u.tables, cand))
        }
    }

    /// "이 파일에 내 점수 없음": 다시 묻지 않는다(올린 파일은 분포만 남긴다).
    func dismissFile(_ target: ScoreResolveTarget) {
        if case .pending(let p) = target { sync.dismiss(p.key) }
        resolve = nil
        reload()
    }

    private func runResolve(_ key: String, _ block: @escaping (EtlClient?, BoardClient?, [AssignmentItem]) async -> GradeFileSync.Resolve) {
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
                resolve = nil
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

    /// 올린 파일에서 내 행을 찾았으면 내 점수(와 파일로 센 등수)를 붙여 저장한다.
    private func applyUpload(_ u: ScoreUploadTables, _ r: GradeSheet.Result) {
        switch r.match {
        case .FOUND:
            let entries = GradeUpload.entries(r, courseId: u.courseId, courseName: u.courseName, sha256: u.sha256,
                                              assignments: Self.courseAssignments(u.courseId), nowMs: Date().epochMilli)
            entries.forEach { SchedStores.scoreStats.upsert($0) }
            resolve = nil
            ToastCenter.shared.show("내 점수를 찾아 넣었어요")
            reload()
        case .AMBIGUOUS:
            resolveState = .choose(r.candidates)
        default:
            resolveState = .message("이 파일에서 찾지 못했어요. 학번(과 이름)을 확인해 주세요")
        }
    }

    private static func courseAssignments(_ courseId: Int64) -> [(Int64, String, Double?)] {
        assignments.filter { $0.courseId == courseId }.map { ($0.assignmentId, $0.name, $0.points) }
    }

    /// 성적 파일 이름을 누르면: etl_download처럼 파일 앱의 영민이 폴더에 받아 미리 보기(Quick Look, 공유 가능)로 연다.
    func openFile(_ p: GradeFilePending) {
        if opening.contains(p.key) { return }
        guard let c = Self.client() else {
            ToastCenter.shared.show("eTL에 연결해 주세요")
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
                message = "eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요"
            } catch let e as EtlException {
                if e.kind == "timeout" || e.kind == "network" {
                    message = "eTL에 연결하지 못했어요. 잠시 뒤 다시 해 주세요"
                } else if e.message.contains("잠겨") {
                    message = "eTL에서 잠긴 파일이라 받을 수 없어요"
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

    // MARK: 파일 올려 분석

    /// 올릴 수 있는 과목(과목 ID가 있는 것).
    var uploadCourses: [ScoreSummary.Course] { courses.filter { Self.courseId($0.key) != nil } }

    private static func courseId(_ key: String) -> Int64? { key.hasPrefix("id:") ? Int64(key.dropFirst(3)) : nil }

    /// 툴바 "+"·요약의 "파일 올려 분석": 전체를 보고 있으면 과목부터 묻는다.
    func startUpload() {
        if let c = courses.first(where: { $0.key == course }), Self.courseId(c.key) != nil {
            uploadCourse = c
            importing = true
        } else if uploadCourses.isEmpty {
            ToastCenter.shared.show("과목을 불러온 뒤 올려 주세요. eTL에 연결하거나 시간표에 수업을 넣어 주세요")
        } else {
            askingCourse = true
        }
    }

    func uploadFor(_ c: ScoreSummary.Course) {
        uploadCourse = c
        // 과목 고르기 창이 닫힌 뒤에 파일 고르기 창을 연다(겹쳐 띄우면 SwiftUI가 무시한다).
        Task {
            try? await Task.sleep(nanoseconds: 350_000_000)
            importing = true
        }
    }

    /// 파일 고르기 결과: 내용·형식으로 종류를 알아내 창을 띄운다. 파일은 메모리에만 읽는다.
    func picked(_ result: Result<[URL], Error>) {
        guard let c = uploadCourse, let cid = Self.courseId(c.key) else { return }
        guard case .success(let urls) = result, let url = urls.first else {
            if case .failure = result { ToastCenter.shared.show("파일을 열 수 없어요") }
            return
        }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
        let type = (try? url.resourceValues(forKeys: [.contentTypeKey]).contentType) ?? UTType(filenameExtension: url.pathExtension)
        let isImage = type?.conforms(to: .image) == true
        if !isImage && size > AttachmentLogic.MAX_FILE_BYTES {
            ToastCenter.shared.show("50MB보다 큰 파일은 올릴 수 없어요")
            return
        }
        guard let data = try? Data(contentsOf: url) else {
            ToastCenter.shared.show("파일을 열 수 없어요")
            return
        }
        let kind = GradeUpload.detect(name: url.lastPathComponent, data: data, isImage: isImage,
                                      isPDF: type?.conforms(to: .pdf) == true, isText: type?.conforms(to: .plainText) == true)
        let mime = type?.preferredMIMEType ?? (kind == .image ? "image/jpeg" : "application/octet-stream")
        upload = ScoreUpload(name: url.lastPathComponent, data: data, mime: mime, kind: kind, courseId: cid, courseName: c.name)
    }

    /// 엑셀·CSV·텍스트: 기기 안에서 읽고 저장한다(다시 올리면 같은 항목을 바꾼다). 내 행을 못 찾았으면 학번 창을 연다.
    func analyzeUpload() {
        guard var u = upload else { return }
        let tables: [GradeSheet.Table]
        do {
            tables = try GradeUpload.tables(u.data, kind: u.kind, name: u.name)
        } catch let e as EtlException {
            u.phase = .unreadable("폰에서 읽지 못했어요: \(e.message)")
            upload = u
            return
        } catch {
            u.phase = .unreadable("폰에서 읽지 못했어요")
            upload = u
            return
        }
        let r = GradeSheet.analyze(tables, SchedStores.studentIds.identity())
        guard r.confident else {
            u.phase = .unreadable("점수 열을 찾지 못했어요(제목 행·학생 5명 이상이 필요해요)")
            upload = u
            return
        }
        let sha = SHA256.hash(data: u.data).map { String(format: "%02x", $0) }.joined()
        let entries = GradeUpload.entries(r, courseId: u.courseId, courseName: u.courseName, sha256: sha,
                                          assignments: Self.courseAssignments(u.courseId), nowMs: Date().epochMilli)
        entries.forEach { SchedStores.scoreStats.upsert($0) }
        // 다른 학생 점수가 든 원본은 더 두지 않는다(표는 내 점수 찾기 창이 닫히면 버린다).
        upload = nil
        course = "id:\(u.courseId)"
        reload()
        if r.match == .FOUND {
            ToastCenter.shared.show("성적 통계에 저장했어요. 내 점수도 찾았어요")
        } else if r.identifiable {
            ToastCenter.shared.show("분포를 저장했어요. 학번으로 내 점수를 찾아 주세요")
            let box = ScoreUploadTables(tables: tables, courseId: u.courseId, courseName: u.courseName, sha256: sha, fileName: u.name)
            let state: ScoreResolveState = r.match == .AMBIGUOUS ? .choose(r.candidates) : .idle
            // 분석 창이 닫힌 뒤에 내 점수 찾기 창을 연다(겹쳐 띄우면 SwiftUI가 무시한다).
            Task {
                try? await Task.sleep(nanoseconds: 450_000_000)
                resolveState = state
                resolve = .upload(box)
            }
        } else {
            ToastCenter.shared.show("분포를 저장했어요. 이 파일에는 학번·이름 열이 없어 내 점수는 직접 넣어 주세요")
        }
    }

    /// 사진·PDF(또는 폰에서 못 읽은 파일): 새 대화에 첨부하고 입력창만 채운다(보내지 않음).
    func sendToAI(_ app: AppState) {
        guard let u = upload else { return }
        upload = nil
        guard let a = ChatController.saveUpload(data: u.data, name: u.name, mime: u.mime) else {
            ToastCenter.shared.show("첨부하지 못했어요")
            return
        }
        app.chatController().openNewConversation(prefill: GradeUpload.aiPrompt(courseName: u.courseName), attachments: [a])
        app.openFromNotification(prefill: nil, route: nil, chat: true)
    }
}

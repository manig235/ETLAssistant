import Foundation
import ETLKit

/// 학번·이름(내 행 찾기용, Kotlin `notify/GradeFileSync.kt`의 `StudentIdStore`). eTL `users/self`·`users/self/profile`의
/// `sis_user_id`·`login_id`·이름을 먼저 쓰고, 그걸로 못 찾을 때 사용자가 성적 통계 화면에서 넣은 학번(+이름)을 쓴다.
/// 앱 안에만 두고 eTL 연결 해제([EtlDisconnect]) 때 지운다. 로그·도구 결과에 넣지 않는다.
public final class StudentIdStore: @unchecked Sendable {
    public static let NAMESPACE = "student_id"
    private let prefs: KeyValueStore
    private let lock = NSLock()

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: StudentIdStore.NAMESPACE)) { self.prefs = prefs }

    public var manualId: String? { prefs.string("manual_id")?.nilIfBlank }
    public var manualName: String? { prefs.string("manual_name")?.nilIfBlank }
    private var autoIds: [String] {
        guard let a = try? JSONArray(prefs.string("auto_ids") ?? "[]") else { return [] }
        return (0..<a.length()).map { a.optString($0) }.filter { !$0.kIsBlank }
    }
    private var autoName: String? { prefs.string("auto_name")?.nilIfBlank }
    private var autoAt: Int64 { prefs.int64("auto_at") ?? 0 }

    public func identity() -> GradeSheet.Identity { GradeSheet.Identity([manualId].compactMap { $0 } + autoIds, manualName ?? autoName) }

    /// eTL에서 받은 값이 없거나 7일 지났으면 다시 받는다(실패는 조용히 넘긴다, 토큰 거부만 던진다).
    public func refreshAuto(_ client: EtlClient, nowMs: Int64 = Date().epochMilli) async throws {
        let at = autoAt
        if nowMs - at < 7 * 86_400_000 && at <= nowMs { return }
        var ids: [String] = []
        var name: String?
        for path in ["/api/v1/users/self", "/api/v1/users/self/profile"] {
            let o: JSONObject
            do { o = try await client.getObject(path) } catch let e as EtlAuthException { throw e } catch { continue }
            for k in ["sis_user_id", "login_id"] {
                let v = o.optString(k)
                if !v.kIsBlank && v != "null" && v.filter({ $0.isASCII && $0.isNumber }).count >= 4 && !ids.contains(v) { ids.append(v) }
            }
            if name == nil { let n = o.optString("name"); if !n.kIsBlank && n != "null" { name = n } }
        }
        lock.withLock {
            prefs.set(JSONArray(ids).toString(), for: "auto_ids")
            prefs.set(name, for: "auto_name")
            prefs.set(nowMs, for: "auto_at")
        }
    }

    /// eTL이 학번을 주지 않았는가(화면에 "학번을 넣으면 …" 줄을 보일지).
    public var needsManual: Bool { manualId == nil && !autoIds.contains { $0.filter { $0.isASCII && $0.isNumber }.count >= 8 } }

    public func setManual(_ id: String?, _ name: String?) {
        lock.withLock {
            prefs.set(id.map { String($0.kTrim.prefix(20)) }, for: "manual_id")
            prefs.set(name.map { String($0.kTrim.prefix(20)) }, for: "manual_name")
        }
    }

    public func clear() { lock.withLock { for k in prefs.keys() { prefs.remove(k) } } }
}

/// 처리한 성적 파일, 내 점수 보류 목록, 다시 묻지 않을 파일(Kotlin `GradeFileStore`, prefs `grade_files`). eTL 연결 해제 때 지운다.
public final class GradeFileStore: @unchecked Sendable {
    public static let NAMESPACE = "grade_files"
    private let prefs: KeyValueStore
    private let lock = NSRecursiveLock()

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: GradeFileStore.NAMESPACE)) { self.prefs = prefs }

    private func list(_ k: String) -> [String] {
        guard let a = try? JSONArray(prefs.string(k) ?? "[]") else { return [] }
        return (0..<a.length()).map { a.optString($0) }
    }
    private func add(_ k: String, _ v: String) {
        var l = list(k).filter { $0 != v }
        l.append(v)
        prefs.set(JSONArray(Array(l.suffix(500))).toString(), for: k)
    }

    public func processed(_ key: String) -> Bool { lock.withLock { list("processed").contains(key) } }
    public func markProcessed(_ key: String) { lock.withLock { add("processed", key) } }

    public func pending(nowMs: Int64 = Date().epochMilli) -> [GradeFilePending] {
        lock.withLock { GradeFiles.prune(GradeFiles.pendingFromJson(prefs.string("pending")), nowMs) }
    }

    public func addPending(_ p: GradeFilePending) {
        lock.withLock {
            if list("done").contains(p.key) { return }
            let l = pending(nowMs: p.createdAt).filter { $0.key != p.key } + [p]
            prefs.set(GradeFiles.pendingToJson(l), for: "pending")
        }
    }

    /// 끝냄(내 점수를 붙였거나 "이 파일에 내 점수 없음"): 목록에서 빼고 다시 묻지 않는다.
    public func finish(_ key: String) {
        lock.withLock {
            prefs.set(GradeFiles.pendingToJson(pending().filter { $0.key != key }), for: "pending")
            add("done", key)
        }
    }

    public func clear() { lock.withLock { for k in prefs.keys() { prefs.remove(k) } } }
}

/// 성적 파일(xlsx·csv) 자동 처리(Kotlin `GradeFileSync`, "백그라운드로 할 수 있는 건 최대한 조용히"). 알림 확인과 성적 통계 화면 새로 고침에서
/// 성적 공지·게시판 성적 글의 첨부를 앱 비공개 폴더(`grade-files`, 백업 제외)에 받아 [GradeSheet]로 읽고 바로 지운다(파일 앱 사본·채팅 카드 없음).
/// 집계와 내 점수만 [ScoreStatsStore]에 저장한다. 내 행을 못 찾으면(또는 후보가 여럿) 출처만 [GradeFileStore] 보류 목록에 남겨
/// 채팅 상단 칩·성적 통계 화면에서 한 번 묻는다. 확인 창·알림은 없다.
public struct GradeFileSync: @unchecked Sendable {
    public static let MAX_FILES_PER_RUN = 3

    public let scores: ScoreStatsStore
    public let files: GradeFileStore
    public let ids: StudentIdStore
    /// 받은 파일을 잠시 두는 곳(nil이면 앱 기본 `grade-files`).
    let directory: URL?

    public init(scores: ScoreStatsStore, files: GradeFileStore, ids: StudentIdStore, directory: URL? = nil) {
        self.scores = scores
        self.files = files
        self.ids = ids
        self.directory = directory
    }

    struct Outcome {
        let result: GradeSheet.Result
        let saved: [ScoreStatEntry]
    }

    /// 확인 작업: 공지의 성적 파일을 처리하고, 새로 저장한 항목을 공지에 붙여 돌려준다(알림 줄용).
    public func fromAnnouncements(_ client: EtlClient, _ board: BoardClient?, _ snapshot: Snapshot, _ now: Date) async throws -> Snapshot {
        let items = snapshot.announcements.filter { !$0.gradeFiles.isEmpty }
        if items.isEmpty { return snapshot }
        let list = items.flatMap { a in a.gradeFiles.map { (GradeFileSource(a.courseId, a.courseName, "ann", a.id, nil, a.title), $0) } }
        let saved = try await process(client, board, list, snapshot.assignments, now)
        if saved.isEmpty { return snapshot }
        var out = snapshot
        out.announcements = snapshot.announcements.map { a in
            let mine = saved.filter { $0.sourceAnnouncementId == a.id }
            if mine.isEmpty { return a }
            var c = a
            c.fileStats = mine
            return c
        }
        return out
    }

    /// 아직 처리하지 않은 파일을 [limit]개까지 처리한다. 새로 저장한 항목을 돌려준다.
    public func process(_ client: EtlClient, _ board: BoardClient?, _ list: [(GradeFileSource, GradeFileRef)], _ assignments: [AssignmentItem],
                        _ now: Date, limit: Int = GradeFileSync.MAX_FILES_PER_RUN, force: Bool = false) async throws -> [ScoreStatEntry] {
        var seen = Set<String>()
        var todo: [(GradeFileSource, GradeFileRef)] = []
        for (s, f) in list {
            let k = GradeFiles.processedKey(s, f)
            if seen.insert(k).inserted && (force || !files.processed(k)) { todo.append((s, f)) }
        }
        todo = Array(todo.prefix(limit))
        if todo.isEmpty { return [] }
        do { try await ids.refreshAuto(client) } catch let e as EtlAuthException { throw e } catch {}
        let me = ids.identity()
        var out: [ScoreStatEntry] = []
        for (src, f) in todo {
            let key = GradeFiles.processedKey(src, f)
            let o: Outcome
            do {
                o = try await run(client, board, src, f, me, assignments, now.epochMilli)
            } catch let e as EtlAuthException {
                throw e
            } catch {
                // 다시 받아도 같은 실패(너무 큼·형식)만 처리 표시를 한다. 연결 실패 등은 다음 확인 때 다시 시도.
                if GradeFiles.permanentFailure(error) { files.markProcessed(key) }
                continue
            }
            files.markProcessed(key)
            out += o.saved
            let r = o.result
            if r.confident && r.identifiable && r.match != .FOUND {
                var keys: [String] = []
                for c in r.columns where !keys.contains(c.key) { keys.append(c.key) }
                files.addPending(GradeFilePending(GradeFiles.pendingKey(src, f), src, f, keys, now.epochMilli))
            }
        }
        return out
    }

    /// 파일 하나: 받기 → 읽기 → 저장 → 지우기. [choose]가 있으면 그 후보 행을 내 행으로 본다. 해석이 애매하면 저장하지 않는다.
    /// [update]면 이미 있는 항목도 내 점수를 고친다(사용자가 학번을 넣었거나 후보를 고름). 지운 항목은 다시 넣지 않는다.
    func run(_ client: EtlClient, _ board: BoardClient?, _ src: GradeFileSource, _ f: GradeFileRef, _ me: GradeSheet.Identity,
             _ assignments: [AssignmentItem], _ nowMs: Int64, choose: GradeSheet.Candidate? = nil, update: Bool = false) async throws -> Outcome {
        let tables = try await download(client, board, src, f)
        let r = choose.map { GradeSheet.choose(tables, $0) } ?? GradeSheet.analyze(tables, me)
        let course = assignments.filter { $0.courseId == src.courseId }.map { ($0.assignmentId, $0.name, $0.points) }
        let entries = GradeFiles.entries(r, src, f, course, nowMs)
        let before = scores.state()
        // 다시 맞춰 볼 때는 내 행을 찾았을 때만 고친다(못 찾았으면 사용자가 직접 넣은 점수를 지우지 않게 그대로 둔다).
        let found = r.match == .FOUND
        if update {
            if found { for e in entries where !before.hidden.contains(e.id) { scores.upsert(e) } }
        } else {
            scores.addNew(entries)
        }
        let saved = entries.filter { e in !before.hidden.contains(e.id) && (update ? found : !before.items.contains { $0.id == e.id }) }
        return Outcome(result: r, saved: saved)
    }

    private var folder: URL { directory ?? AppPaths.directory(EtlDisconnect.GRADE_FILES_DIR) }

    /// 앱 비공개 폴더에 받아 표로 읽고 파일은 곧바로 지운다.
    func download(_ client: EtlClient, _ board: BoardClient?, _ src: GradeFileSource, _ f: GradeFileRef) async throws -> [GradeSheet.Table] {
        if (f.size ?? 0) > GradeFiles.MAX_BYTES { throw EtlException("성적 파일이 너무 커요", kind: "too-big") }
        let fm = FileManager.default
        let dir = folder
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        // 강제 종료로 남은 조각(한 시간 넘은 것)은 지운다.
        if let old = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.contentModificationDateKey]) {
            for u in old where ((try? u.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast) < Date().addingTimeInterval(-3600) {
                try? fm.removeItem(at: u)
            }
        }
        let tmp = dir.appendingPathComponent(UUID().uuidString + ".part")
        defer { try? fm.removeItem(at: tmp) }
        let meta = try await metadata(client, board, src, f)
        if meta.optLong("size", 0) > GradeFiles.MAX_BYTES { throw EtlException("성적 파일이 너무 커요", kind: "too-big") }
        guard let url = meta.str("url") else { throw EtlException("성적 파일의 내려받기 주소가 없어요") }
        _ = try await client.download(url, to: tmp, maxBytes: GradeFiles.MAX_BYTES)
        let shown = meta.optString("display_name")
        let name = shown.kIsBlank ? f.name : shown
        let data = try Data(contentsOf: tmp)
        if XlsxText.hasWorkbook(data) {
            // 받은 내용 그대로를 읽다 난 실패라 다시 받아도 같다(메시지는 그대로, 종류만 "format").
            do { return GradeSheet.fromXlsx(try XlsxText.sheets(data)) } catch let e as EtlException { throw EtlException(e.message, kind: "format") }
        }
        if name.lowercased().hasSuffix(".csv") || f.name.lowercased().hasSuffix(".csv") { return [GradeSheet.csv(data, name: name)] }
        throw EtlException("성적 파일 형식이 아니에요", kind: "format")
    }

    /// 파일 정보(`url` 포함). 파일 단건 → 붙은 곳(공지 첨부, 게시글 첨부) 순으로 찾는다(Android `FileDownloadResolver`의 성적 파일 경로).
    /// 서버가 잠갔다고 하면(`locked_for_user`) 받지 않는다.
    public func metadata(_ client: EtlClient, _ board: BoardClient?, _ src: GradeFileSource, _ f: GradeFileRef) async throws -> JSONObject {
        var last: Error = EtlException("성적 파일을 찾지 못했어요")
        func usable(_ m: JSONObject) throws -> JSONObject? {
            if m.optBoolean("locked_for_user") { throw EtlException(School.current.lms("eTL에서 잠겨 있는 파일이에요")) }
            return m.str("url") == nil ? nil : m
        }
        do {
            if let m = try usable(try await client.getObject("/api/v1/files/\(f.fileId)")) { return m }
        } catch let e as EtlAuthException { throw e } catch { last = error }
        if src.type == "board", let board, let bid = src.boardId {
            do {
                if let m = try usable(try await board.attachmentMetadata(src.courseId, bid, src.sourceId, f.fileId)) { return m }
            } catch let e as EtlAuthException { throw e } catch { last = error }
        } else if src.type == "ann" {
            do {
                let topic = try await client.getObject("/api/v1/courses/\(src.courseId)/discussion_topics/\(src.sourceId)")
                if let arr = topic.optJSONArray("attachments") {
                    for i in 0..<arr.length() {
                        guard let a = arr.optJSONObject(i), a.optLong("id") == f.fileId, let m = BoardLogic.attachmentMetadata(a, f.fileId) else { continue }
                        if let ok = try usable(m) { return ok }
                    }
                }
            } catch let e as EtlAuthException { throw e } catch { last = error }
        }
        throw last
    }

    // ---- 보류 항목 확인(성적 통계 화면·채팅 칩) ----------------------------------------------------------

    public enum Resolve: Hashable, Sendable {
        case found(Int)
        case choose([GradeSheet.Candidate])
        case notFound
        case failed(String)
    }

    /// 학번(+이름)을 넣고 그 파일로 다시 맞춰 본다. 학번은 저장해 다음 파일부터 자동으로 쓴다. [client]가 없으면(eTL 미연결) 실패.
    public func resolve(_ key: String, studentId: String?, name: String?, client: EtlClient?, board: BoardClient?,
                        assignments: [AssignmentItem]) async -> Resolve {
        if !(studentId ?? "").kIsBlank || !(name ?? "").kIsBlank { ids.setManual(studentId ?? ids.manualId, name ?? ids.manualName) }
        return await attempt(key, ids.identity(), nil, quiet: false, client: client, board: board, assignments: assignments)
    }

    public func choose(_ key: String, _ candidate: GradeSheet.Candidate, client: EtlClient?, board: BoardClient?,
                       assignments: [AssignmentItem]) async -> Resolve {
        await attempt(key, GradeSheet.Identity(), candidate, quiet: false, client: client, board: board, assignments: assignments)
    }

    public func dismiss(_ key: String) { files.finish(key) }

    /// 학번을 새로 넣었을 때 다른 보류 항목도 조용히 다시 맞춰 본다(찾은 것만 끝낸다).
    public func retryAll(except: String? = nil, client: EtlClient?, board: BoardClient?, assignments: [AssignmentItem]) async {
        let me = ids.identity()
        if me.isEmpty { return }
        for p in files.pending() where p.key != except {
            _ = await attempt(p.key, me, nil, quiet: true, client: client, board: board, assignments: assignments)
        }
    }

    private func attempt(_ key: String, _ me: GradeSheet.Identity, _ candidate: GradeSheet.Candidate?, quiet: Bool,
                         client: EtlClient?, board: BoardClient?, assignments: [AssignmentItem]) async -> Resolve {
        guard let p = files.pending().first(where: { $0.key == key }) else { return .failed("이미 정리된 항목이에요") }
        guard let client else { return .failed(School.current.lms("eTL에 연결해 주세요")) }
        let o: Outcome
        do {
            o = try await run(client, board, p.source, p.file, me, assignments, Date().epochMilli, choose: candidate, update: true)
        } catch is EtlAuthException {
            return .failed(School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요"))
        } catch let e as EtlException {
            return .failed("파일을 다시 받지 못했어요: \(e.message)")
        } catch {
            return .failed("파일을 읽지 못했어요(\(String(describing: type(of: error))))")
        }
        switch o.result.match {
        case .FOUND:
            files.finish(key)
            return .found(o.saved.filter { $0.myScore != nil }.count)
        case .AMBIGUOUS:
            return quiet ? .notFound : .choose(o.result.candidates)
        default:
            return .notFound
        }
    }
}

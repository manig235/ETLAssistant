import CryptoKit
import Foundation

/// ILOS 요청 하나의 응답. [setCookies]는 `이름=값`(지우는 쿠키는 `이름=; Max-Age=0`).
public struct IlosResponse: Sendable {
    public let code: Int
    public let location: String?
    public let contentType: String?
    public let setCookies: [String]
    /// 글 응답 본문([file]이 있으면 비어 있다).
    public let body: Data
    /// 파일 받기는 본문을 임시 파일에 둔다(부른 쪽이 지운다).
    public let file: URL?
    public init(code: Int, location: String?, contentType: String?, setCookies: [String] = [], body: Data = Data(), file: URL? = nil) {
        self.code = code
        self.location = location
        self.contentType = contentType
        self.setCookies = setCookies
        self.body = body
        self.file = file
    }
}

/// HTTP 자리(시험에서 바꾼다). [url]은 늘 [IlosLogin.ORIGIN] 안이고 리다이렉트는 따라가지 않는다.
public protocol IlosTransport: Sendable {
    func send(_ method: String, _ url: String, cookie: String, form: String?, toFile: Bool) async throws -> IlosResponse
}

/// 서강대학교 eClass(ILOS)를 Canvas 모양으로 돌려주는 응답기(Kotlin `etl/IlosBackend.kt`, 2026-12-19). [EtlClient]가 로그인 세션 쿠키마다 하나 만든다.
/// 앱이 부르는 Canvas 경로(과목·과제·공지·파일)를 ILOS 화면 요청으로 바꾸고, 모양은 [IlosParse]가 맞춘다. 표·규칙은 `docs/sogang.md`.
///
/// - 요청은 [IlosLogin.HOST]에만, 경로·칸은 [POST_ALLOW]/[GET_ALLOW] 표에 있는 것만([allowed]). 이름에 쓰기 낱말이 든 경로와 활동 기록 핑은 표와 상관없이 막는다.
///   ILOS 화면이 읽기에도 POST를 쓰므로 POST는 그 화면이 보내는 칸만 같은 값 모양으로 보낸다(CLAUDE.md 보안 규칙의 서강대 POST 예외).
/// - 쿠키는 이 호스트 요청에만, 리다이렉트는 따라가지 않는다(받기만 같은 호스트 안에서 직접 따라간다). 로그인 화면으로 보내는 응답은 [EtlAuthException].
/// - ILOS는 서버 세션에 "지금 강의실"을 둔다(`eclass_room2.acl`). 그래서 이 세션의 요청은 모두 한 잠금 안에서 차례로 보내고,
///   과목 화면 요청은 그 과목에 들어간 뒤 같은 잠금 안에서 이어 보낸다(동시 도구 호출·알림 확인이 과목을 섞지 않게).
/// - 한 응답기(= 한 [EtlClient])는 [MAX_REQUESTS]번까지만 보낸다(넘으면 오류: 그 과목만 실패로 남고 다음 확인에서 이어 간다).
///   과목 화면 묶음(들어가기·활동·공지)은 [COURSE_TTL] 동안, 과제 마감은 [detailStore]에 하루 넘게 둬서 한 번 확인이 과목당 3번 정도로 끝나게 한다.
/// - 오류 문구에는 경로와 분류만 넣는다(쿠키·서버 글은 넣지 않는다).
public final class IlosBackend: @unchecked Sendable {
    private let session: IlosSession
    private let transport: IlosTransport
    private let now: @Sendable () -> Date
    private let lms = IlosLogin.LMS_NAME
    private let sentLock = NSLock()
    private var sent = 0

    public init(cookie: String, transport: IlosTransport = IlosHttpTransport.shared, now: @escaping @Sendable () -> Date = { Date() }) {
        self.session = IlosBackend.sessionFor(cookie)
        self.transport = transport
        self.now = now
    }

    // MARK: Canvas 경로

    public func get(_ pathAndQuery: String) async throws -> Any {
        let path = pathAndQuery.substringBefore("?")
        guard path.hasPrefix("/api/v1/") else { throw missing(path) }
        var query: [(String, String)] = []
        if pathAndQuery.contains("?") {
            for part in pathAndQuery.substringAfter("?").split(separator: "&") where !part.isEmpty {
                let p = String(part)
                query.append((IlosParse.dec(p.substringBefore("=")), p.contains("=") ? IlosParse.dec(p.substringAfter("=")) : ""))
            }
        }
        let parts = path.dropFirst("/api/v1/".count).split(separator: "/").map(String.init)
        if parts == ["users", "self"] || parts == ["users", "self", "profile"] {
            _ = try await courses() // 세션 확인(메인 화면)
            return JSONObject().put("id", 0).put("name", JSONObject.NULL)
        }
        if parts == ["courses"] { return JSONArray(try await courses().map { IlosParse.course($0) }) }
        if parts == ["announcements"] { return JSONArray(try await announcements(query)) }
        if parts == ["calendar_events"] || parts == ["users", "self", "upcoming_events"] { return JSONArray() }
        if parts.count == 2 && parts[0] == "files" {
            guard let id = Int64(parts[1]) else { throw missing(path) }
            return try await fileById(id, nil)
        }
        guard parts.count >= 2, parts[0] == "courses", let wanted = Int64(parts[1]) else { throw missing(path) }
        guard let course = try await courses().first(where: { IlosParse.stableId($0.kj) == wanted }) else { throw missing(path) }
        let cid = IlosParse.stableId(course.kj)
        let tail = Array(parts.dropFirst(2))
        if tail.isEmpty { return IlosParse.course(course) }
        if tail == ["assignments"] { return JSONArray(try await assignments(course)) }
        if tail.count >= 2 && tail[0] == "assignments" {
            guard let aid = Int64(tail[1]),
                  let act = try await courseData(course).activities.first(where: { $0.isReport && IlosParse.stableId($0.num) == aid }) else { throw missing(path) }
            let a = IlosParse.assignment(act, cid, try await detail(course, act, force: true), nil)
            switch Array(tail.dropFirst(2)) {
            case []: return a
            case ["submissions", "self"]: return a.optJSONObject("submission") ?? JSONObject()
            default: throw missing(path)
            }
        }
        if tail == ["discussion_topics"] { return JSONArray(try await courseNotices(course, nil, nil, IlosBackend.MAX_BODIES)) }
        if tail.count == 2 && tail[0] == "discussion_topics" {
            guard let id = Int64(tail[1]),
                  let row = try await courseData(course).notices.first(where: { IlosParse.stableId($0.num) == id }) else { throw missing(path) }
            return IlosParse.announcement(row, cid, try await noticeView(course, row))
        }
        if tail == ["files"] {
            let term = (query.first { $0.0 == "search_term" }?.1 ?? "").kTrim
            return JSONArray(try await files(course).filter { term.isEmpty || $0.optString("display_name").localizedCaseInsensitiveContains(term) })
        }
        if tail.count == 2 && tail[0] == "files" {
            guard let id = Int64(tail[1]) else { throw missing(path) }
            return try await fileById(id, course)
        }
        if tail == ["folders"] || tail == ["modules"] || tail == ["tabs"] { return JSONArray() }
        throw missing(path)
    }

    private func missing(_ path: String) -> EtlException {
        EtlException("\(lms)에서 지원하지 않는 경로예요: \(EtlClient.pathOnly(path))", kind: "http-404")
    }

    // MARK: 과목

    private func courses() async throws -> [IlosParse.Course] {
        try await session.cached("courses", IlosBackend.COURSE_TTL) { () async throws -> [IlosParse.Course] in
            let html = try await self.request("GET", IlosLogin.MAIN_PATH, nil)
            let list = IlosParse.courses(html)
            if list.isEmpty && !html.contains("eclassRoom") && !html.contains("main_card") {
                throw EtlException("\(self.lms) 메인 화면을 읽지 못했어요", kind: "parse")
            }
            return list
        }
    }

    /// 한 과목의 활동·공지 목록. 들어가기와 두 목록을 한 잠금 안에서 받아 [COURSE_TTL] 동안 쓴다.
    struct CourseData {
        let activities: [IlosParse.Activity]
        let notices: [IlosParse.NoticeRow]
        let noticeError: EtlException?
    }

    private func courseData(_ c: IlosParse.Course) async throws -> CourseData {
        try await session.cached("course:\(c.kj)", IlosBackend.COURSE_TTL) { () async throws -> CourseData in
            try await self.inCourse(c) { () async throws -> CourseData in
                let activities = try await self.listWithForm("/ilos/cls/st/activity/activity_list.acl", IlosBackend.form([("encoding", "utf-8")]),
                                                             "/ilos/cls/st/activity/activity_form.acl", IlosParse.activities)
                // 공지는 따로 실패할 수 있다(과제까지 잃지 않게).
                var notices: [IlosParse.NoticeRow] = []
                var noticeError: EtlException?
                do {
                    notices = try await self.listWithForm("/ilos/cls/st/notice/notice_list.acl",
                                                          IlosBackend.form([("display", "\(IlosBackend.NOTICE_PAGE)"), ("SCH_VALUE", ""), ("ODR", ""), ("encoding", "utf-8")]),
                                                          "/ilos/cls/st/notice/notice_list_form.acl", IlosParse.notices)
                } catch let e as EtlAuthException {
                    throw e
                } catch let e as EtlException {
                    noticeError = e
                }
                return CourseData(activities: activities, notices: notices, noticeError: noticeError)
            }
        }
    }

    /// 목록 조각을 받고, 글도 "비었음" 표시도 없으면 그 목록 화면을 한 번 연 뒤 다시 받는다(화면이 목록 조건을 세션에 두는 경우).
    private func listWithForm<T>(_ path: String, _ form: String, _ formPath: String, _ parse: (String) -> [T]) async throws -> [T] {
        let html = try await request("POST", path, form)
        let items = parse(html)
        if !items.isEmpty || IlosParse.hasEmptyMarker(html) { return items }
        _ = try await request("GET", formPath, nil)
        return parse(try await request("POST", path, form))
    }

    /// [c] 강의실에 들어가 [block]을 같은 잠금 안에서. 1분 안에 같은 과목에 들어갔으면 다시 들어가지 않는다.
    private func inCourse<T>(_ c: IlosParse.Course, _ block: () async throws -> T) async throws -> T {
        try await session.locked { () async throws -> T in
            let t = self.now().epochMilli
            if self.session.currentKj != c.kj || t - self.session.enteredAt > IlosBackend.REENTER_MS {
                self.session.currentKj = nil
                let body = try await self.request("POST", "/ilos/cls/st/co/eclass_room2.acl", IlosBackend.form([
                    ("KJKEY", c.kj), ("returnData", "json"), ("returnURI", "/ilos/cls/st/submain/submain_form.acl"), ("encoding", "utf-8"),
                ]))
                if let e = IlosParse.enterError(body) { throw EtlException("\(self.lms) 강의실에 들어가지 못했어요(\(e))", kind: "forbidden") }
                self.session.currentKj = c.kj
                self.session.enteredAt = t
            }
            do {
                return try await block()
            } catch {
                self.session.currentKj = nil // 도중에 실패하면 다음에는 다시 들어간다
                throw error
            }
        }
    }

    // MARK: 과제

    private func assignments(_ c: IlosParse.Course) async throws -> [JSONObject] {
        let data = try await courseData(c)
        let cid = IlosParse.stableId(c.kj)
        let reports = data.activities.filter { $0.isReport }
        let need = reports.filter { needsDetail($0) }
        var fetched: [String: IlosParse.Detail] = [:]
        if !need.isEmpty {
            fetched = try await inCourse(c) { () async throws -> [String: IlosParse.Detail] in
                var out: [String: IlosParse.Detail] = [:]
                for a in need { out[a.num] = try await self.detail(c, a, force: true) }
                return out
            }
        }
        return reports.map { a in IlosParse.assignment(a, cid, fetched[a.num] ?? session.detail(a.num), storedDue(a.num)) }
    }

    private func record(_ num: String) -> JSONObject? {
        IlosBackend.detailStore?.string(storeKey(num)).flatMap { try? JSONObject($0) }
    }

    /// 마감을 다시 읽을 과제: 기록이 없거나, 하루 넘었고 마감을 모르거나 아직 지나지 않은 것.
    private func needsDetail(_ a: IlosParse.Activity) -> Bool {
        guard let rec = record(a.num) else { return true }
        let t = now().epochMilli
        let due = rec.optLong("due", 0)
        return t - rec.optLong("at") > IlosBackend.DETAIL_TTL_MS && (due == 0 || due > t - 86_400_000)
    }

    private func storedDue(_ num: String) -> Date? {
        guard let due = record(num)?.optLong("due", 0), due > 0 else { return nil }
        return Date(epochMilli: due)
    }

    private func storeKey(_ num: String) -> String { "rt:\(num)" }

    /// 과제 보기 화면(같은 잠금 안, 그 과목에 들어간 뒤). 마감은 [detailStore]에 남긴다.
    private func detail(_ c: IlosParse.Course, _ a: IlosParse.Activity, force: Bool) async throws -> IlosParse.Detail {
        if !force, let d = session.detail(a.num) { return d }
        return try await inCourse(c) { () async throws -> IlosParse.Detail in
            let d = IlosParse.report(try await self.request("GET", "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=\(MoodleLogin.enc(a.num))&encoding=utf-8", nil))
            self.session.setDetail(a.num, d)
            if let store = IlosBackend.detailStore {
                IlosBackend.storePut(store, self.storeKey(a.num),
                                     JSONObject().put("due", d.due?.epochMilli ?? 0).put("at", self.now().epochMilli).toString())
            }
            return d
        }
    }

    /// 과제 마감 기록 넣기. 600개가 넘으면 오래 확인한 것부터 100개 지운다.
    static func storePut(_ store: KeyValueStore, _ key: String, _ value: String) {
        let keys = store.keys()
        if keys.count >= 600 {
            let aged = keys.map { k in (k, store.string(k).flatMap { try? JSONObject($0) }?.optLong("at") ?? 0) }
            for (k, _) in stableSorted(aged, by: { $0.1 < $1.1 }).prefix(100) { store.remove(k) }
        }
        store.set(value, for: key)
    }

    // MARK: 공지

    /// Canvas `announcements?context_codes[]=course_N&start_date&end_date`: 그 과목들의 공지 목록 첫 쪽, 기간 안의 것만. 본문은 새것부터 [MAX_BODIES]개까지만 연다.
    private func announcements(_ query: [(String, String)]) async throws -> [JSONObject] {
        let ids = Set(query.filter { $0.0 == "context_codes[]" }.compactMap { q -> Int64? in
            Int64(q.1.hasPrefix("course_") ? String(q.1.dropFirst("course_".count)) : q.1)
        })
        let start = query.first { $0.0 == "start_date" }.flatMap { DayDate.parse($0.1) }
        let end = query.first { $0.0 == "end_date" }.flatMap { DayDate.parse($0.1) }
        let list = try await courses().filter { ids.isEmpty || ids.contains(IlosParse.stableId($0.kj)) }
        // 지금 들어가 있는 과목부터(다시 들어가기 한 번 아낌).
        let current = session.currentKj
        let ordered = stableSorted(list) { $0.kj == current && $1.kj != current }
        var budget = IlosBackend.MAX_BODIES
        var out: [JSONObject] = []
        for c in ordered {
            let rows = try await courseNotices(c, start, end, budget)
            budget -= rows.filter { $0.optBoolean("body_opened") }.count
            out += rows
        }
        return out
    }

    private func courseNotices(_ c: IlosParse.Course, _ start: DayDate?, _ end: DayDate?, _ bodies: Int) async throws -> [JSONObject] {
        let data = try await courseData(c)
        if let e = data.noticeError { throw e }
        let cid = IlosParse.stableId(c.kj)
        let rows = data.notices.filter { n in
            guard let p = n.postedAt else { return true }
            let d = DayDate(p)
            return (start.map { !(d < $0) } ?? true) && (end.map { !(d > $0) } ?? true)
        }
        let newest = stableSorted(rows) { ($0.postedAt ?? .distantFuture) > ($1.postedAt ?? .distantFuture) }
        let open = Set(newest.filter { session.notice($0.num) == nil }.prefix(max(0, bodies)).map { $0.num })
        if !open.isEmpty {
            try await inCourse(c) { () async throws -> Void in
                for n in rows where open.contains(n.num) { _ = try await self.noticeView(c, n) }
            }
        }
        return rows.map { IlosParse.announcement($0, cid, session.notice($0.num)) }
    }

    /// 공지 본문(같은 잠금 안, 그 과목에 들어간 뒤). 확인 버튼(`notice_confirm.acl`)은 누르지 않는다.
    private func noticeView(_ c: IlosParse.Course, _ n: IlosParse.NoticeRow) async throws -> IlosParse.NoticeView {
        if let v = session.notice(n.num) { return v }
        return try await inCourse(c) { () async throws -> IlosParse.NoticeView in
            let v = IlosParse.notice(try await self.request("POST", "/ilos/cls/st/notice/notice_view_pop.acl",
                                                            IlosBackend.form([("ARTL_NUM", n.num), ("encoding", "utf-8")])))
            self.session.setNotice(n.num, v)
            return v
        }
    }

    // MARK: 파일

    /// 과목 파일: 첨부가 있다고 표시된 활동(최근 주차부터 [MAX_FILE_ITEMS]개)의 보기 화면 → 첨부 목록. 과제는 관찰한 `report_view_form.acl`,
    /// 강의자료는 같은 모양으로 짐작한 [MATERIAL_VIEW](처음 실패하면 이 세션에서는 강의자료를 건너뛴다).
    private func files(_ c: IlosParse.Course) async throws -> [JSONObject] {
        try await session.cached("files:\(c.kj)", IlosBackend.FILES_TTL) { () async throws -> [JSONObject] in
            let items = stableSorted(try await self.courseData(c).activities.filter { $0.attachments > 0 && ($0.isReport || $0.type == "lecture_material") }) {
                ($0.week ?? 0) > ($1.week ?? 0)
            }.prefix(IlosBackend.MAX_FILE_ITEMS)
            let found = try await self.inCourse(c) { () async throws -> [JSONObject] in
                var out: [JSONObject] = []
                for a in items {
                    if !a.isReport && self.session.materialViewBroken { continue }
                    let viewPath = a.isReport ? "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=\(MoodleLogin.enc(a.num))&encoding=utf-8"
                        : "\(IlosBackend.MATERIAL_VIEW)?ARTL_NUM=\(MoodleLogin.enc(a.num))&encoding=utf-8"
                    let view: String
                    do {
                        view = try await self.request("GET", viewPath, nil)
                    } catch let e as EtlAuthException {
                        throw e
                    } catch is EtlException {
                        if !a.isReport { self.session.materialViewBroken = true }
                        continue
                    }
                    guard let params = IlosParse.efileParams(view) else {
                        if !a.isReport { self.session.materialViewBroken = true }
                        continue
                    }
                    let fields: [(String, String)] = IlosParse.EFILE_KEYS.compactMap { k in params.fields[k].map { (k, $0) } } + [("encoding", "utf-8")]
                    let listed = IlosParse.efiles(try await self.request("POST", "/ilos/cls/st/co/efile_list.acl", IlosBackend.form(fields)))
                    for f in listed {
                        let id = IlosParse.stableId(f.fileSeq ?? f.path)
                        self.session.setFileCourse(id, c.kj)
                        let source = (a.isReport ? "과제" : "강의자료") + (a.week.map { " \($0)주차" } ?? "") + ": " + a.title
                        out.append(IlosParse.file(f, id, source))
                    }
                }
                return out
            }
            var seen = Set<Int64>()
            let list = found.filter { seen.insert($0.optLong("id")).inserted }
            for f in list { self.session.setFile(f.optLong("id"), f) }
            return list
        }
    }

    private func fileById(_ id: Int64, _ course: IlosParse.Course?) async throws -> JSONObject {
        if let f = session.file(id) { return f }
        var c = course
        if c == nil, let kj = session.fileCourse(id) { c = try await courses().first { $0.kj == kj } }
        guard let c else {
            throw EtlException("\(lms) 파일 \(id) 을(를) 찾지 못했어요. etl_files로 과목 파일을 먼저 보고 course_id와 함께 넘기세요", kind: "http-404")
        }
        guard let f = try await files(c).first(where: { $0.optLong("id") == id }) else {
            throw EtlException("\(lms) 파일 \(id) 을(를) 찾지 못했어요", kind: "http-404")
        }
        return f
    }

    /// 첨부 받기(`/ilos/co/efile_download.acl?…`, GET). 그 파일의 과목에 들어간 뒤 받고, 같은 호스트 안 리다이렉트만 따라간다.
    public func download(_ rawUrl: String, to destination: URL, maxBytes: Int64) async throws -> EtlClient.Download {
        guard let path = IlosParse.downloadPath(rawUrl) else { throw EtlException("\(lms) 첨부 주소만 받을 수 있어요") }
        var course: IlosParse.Course?
        if let kj = session.fileCourse(forUrl: IlosLogin.ORIGIN + path) { course = try await courses().first { $0.kj == kj } }
        if let course {
            return try await inCourse(course) { () async throws -> EtlClient.Download in try await self.fetchFile(path, destination, maxBytes) }
        }
        return try await session.locked { () async throws -> EtlClient.Download in try await self.fetchFile(path, destination, maxBytes) }
    }

    private func fetchFile(_ start: String, _ destination: URL, _ maxBytes: Int64) async throws -> EtlClient.Download {
        let shown = IlosParse.DOWNLOAD_PATH
        var path = start
        for _ in 0...EtlClient.MAX_REDIRECTS {
            let r = try await open("GET", path, nil, toFile: true)
            defer { if let f = r.file { try? FileManager.default.removeItem(at: f) } }
            if (300...399).contains(r.code) {
                guard let loc = r.location?.kTrim, let next = EtlClient.resolve(IlosLogin.ORIGIN + path, loc), let u = URLComponents(string: next) else {
                    throw EtlException("리다이렉트 위치가 없어요: \(shown)")
                }
                if IlosParse.sessionEnded(code: r.code, location: next, body: nil) { throw ended(path) }
                guard u.scheme?.lowercased() == "https", u.host?.lowercased() == IlosLogin.HOST, u.user == nil, u.password == nil,
                      u.port == nil || u.port == 443 else {
                    throw EtlException("\(lms) 밖으로 넘어가서 받기를 멈췄어요: \(shown)")
                }
                path = (u.percentEncodedPath.isEmpty ? "/" : u.percentEncodedPath) + (u.percentEncodedQuery.map { "?" + $0 } ?? "")
                continue // 다음 요청도 [open]이 허용 표로 다시 거른다
            }
            guard (200...299).contains(r.code) else { throw EtlException("다운로드 실패(\(r.code)): \(shown)", kind: "http-\(r.code)") }
            // 받기 대신 오류 화면(알림 스크립트)이나 로그인 화면이 오면 파일로 저장하지 않는다.
            if r.contentType?.lowercased().hasPrefix("text/html") == true {
                let text = String(decoding: IlosBackend.head(r.file, IlosBackend.MAX_HTML_PEEK), as: UTF8.self)
                if IlosParse.sessionEnded(code: 200, location: nil, body: text) { throw ended(path) }
                if text.contains("alert(") || text.contains("history.back") { throw EtlException("\(lms) 가 이 파일을 내주지 않았어요", kind: "http-403") }
            }
            return try save(r.file, to: destination, maxBytes: maxBytes)
        }
        throw EtlException("리다이렉트가 너무 많아요: \(shown)")
    }

    private static func head(_ file: URL?, _ n: Int) -> Data {
        guard let file, let h = try? FileHandle(forReadingFrom: file) else { return Data() }
        defer { try? h.close() }
        return (try? h.read(upToCount: n)) ?? Data()
    }

    private func save(_ file: URL?, to destination: URL, maxBytes: Int64) throws -> EtlClient.Download {
        let shown = IlosParse.DOWNLOAD_PATH
        let fm = FileManager.default
        let size = (file.flatMap { try? fm.attributesOfItem(atPath: $0.path)[.size] as? NSNumber })?.int64Value ?? 0
        if size > maxBytes { throw EtlException("파일이 \(maxBytes >> 20)MB보다 커요") }
        var hasher = SHA256()
        do {
            try fm.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
            if fm.fileExists(atPath: destination.path) { try fm.removeItem(at: destination) }
            if let file {
                let h = try FileHandle(forReadingFrom: file)
                defer { try? h.close() }
                while let chunk = try h.read(upToCount: 1 << 16), !chunk.isEmpty { hasher.update(data: chunk) }
                try fm.copyItem(at: file, to: destination)
            } else {
                fm.createFile(atPath: destination.path, contents: Data())
            }
        } catch {
            throw EtlException("다운로드 실패: \(shown) (\(EtlClient.errorName(error)))", kind: "network")
        }
        return EtlClient.Download(bytes: size, sha256: hasher.finalize().map { String(format: "%02x", $0) }.joined())
    }

    // MARK: HTTP

    private func ended(_ path: String) -> EtlAuthException {
        EtlAuthException("\(lms) 로그인이 만료됐어요. 앱에서 다시 로그인해야 해요 [\(path.substringBefore("?"))]")
    }

    /// 글로 받는 요청 하나(화면·조각·JSON). 세션 끝이면 [EtlAuthException].
    private func request(_ method: String, _ pathAndQuery: String, _ form: String?) async throws -> String {
        let shown = pathAndQuery.substringBefore("?")
        let r = try await open(method, pathAndQuery, form, toFile: false)
        if (300...399).contains(r.code) {
            if IlosParse.sessionEnded(code: r.code, location: r.location, body: nil) { throw ended(shown) }
            throw EtlException("\(lms) 요청이 다른 곳으로 넘어갔어요: \(shown)", kind: "http-\(r.code)")
        }
        if r.body.count > IlosBackend.MAX_BODY { throw EtlException("\(lms) 응답이 너무 커요: \(shown)", kind: "parse") }
        let text = String(decoding: r.body, as: UTF8.self)
        if IlosParse.sessionEnded(code: r.code, location: nil, body: text) { throw ended(shown) }
        if !(200...299).contains(r.code) { throw EtlException("\(lms) 요청 실패(\(r.code)): \(shown)", kind: "http-\(r.code)") }
        return text
    }

    /// 허용 표 확인 → 이 세션의 잠금 안에서 보낸다. 받은 쿠키는 이 세션에 합친다.
    private func open(_ method: String, _ pathAndQuery: String, _ form: String?, toFile: Bool) async throws -> IlosResponse {
        let shown = pathAndQuery.substringBefore("?")
        let fields = Set((form ?? "").split(separator: "&").filter { !$0.isEmpty }.map { IlosParse.dec(String($0).substringBefore("=")) })
        guard IlosBackend.allowed(method, pathAndQuery, fields) else {
            throw EtlException("\(lms)에 허용하지 않은 요청이에요: \(method) \(shown)", kind: "forbidden")
        }
        return try await session.locked { () async throws -> IlosResponse in
            let over = self.sentLock.withLock { () -> Bool in
                self.sent += 1
                return self.sent > IlosBackend.MAX_REQUESTS
            }
            if over { throw EtlException("\(self.lms) 에 한 번에 보내는 요청이 많아 멈췄어요. 잠시 뒤 다시 시도하세요", kind: "budget") }
            let r: IlosResponse
            do {
                r = try await self.transport.send(method, IlosLogin.ORIGIN + pathAndQuery, cookie: self.session.cookieHeader(), form: form, toFile: toFile)
            } catch let e as EtlException {
                throw e
            } catch {
                if error is CancellationError || Task.isCancelled { throw CancellationError() }
                self.session.currentKj = nil
                throw EtlException("\(self.lms) 연결 실패: \(shown) (\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error))
            }
            self.session.merge(r.setCookies)
            return r
        }
    }

    // MARK: 허용 표

    /// POST 허용 표: 경로 → 보내도 되는 칸(ILOS 화면이 보내는 칸, 2026-12-19 관찰 보고서). 모두 읽기 조각이다.
    /// 할 일(`/ilos/mp/todo_list.acl`)은 관찰한 응답이 빈 목록뿐이라 모양을 몰라 넣지 않았다.
    public static let POST_ALLOW: [String: Set<String>] = [
        "/ilos/cls/st/co/eclass_room2.acl": ["KJKEY", "returnData", "returnURI", "encoding"],
        "/ilos/cls/st/activity/activity_list.acl": ["encoding"],
        "/ilos/cls/st/notice/notice_list.acl": ["display", "SCH_VALUE", "ODR", "encoding"],
        "/ilos/cls/st/notice/notice_view_pop.acl": ["ARTL_NUM", "encoding"],
        "/ilos/cls/st/co/efile_list.acl": ["ud", "ky", "pf_st_flag", "CONTENT_SEQ", "TURNITIN_SEQ", "encoding"],
    ]

    /// 강의자료 보기 화면(짐작: 과제 `report/report_view_form.acl`과 같은 모양, 관찰 전).
    public static let MATERIAL_VIEW = "/ilos/cls/st/lecture_material/lecture_material_view_form.acl"

    /// GET 허용 경로(쿼리는 아무 값이나, 화면·받기만).
    public static let GET_ALLOW: Set<String> = [
        IlosLogin.MAIN_PATH, "/ilos/cls/st/activity/activity_form.acl", "/ilos/cls/st/notice/notice_list_form.acl",
        "/ilos/cls/st/report/report_view_form.acl", MATERIAL_VIEW, IlosParse.DOWNLOAD_PATH,
    ]

    /// 경로 조각에 이 낱말이 들어 있으면 표에 있어도 보내지 않는다(쓰기·읽음 표시·활동 기록·쪽지·로그아웃).
    public static let FORBIDDEN_WORDS = [
        "insert", "update", "delete", "save", "write", "submit", "regist", "upload", "modify", "remove", "confirm", "continue",
        "send", "reply", "fwd", "autosave", "logout", "login", "msg", "message", "cmmt", "mark", "check",
    ]

    /// 활동 기록(머문 시간) 핑. 화면이 보내지만 앱은 보내지 않는다.
    public static let KEEPALIVE = "/ilos/co/activity_continue_update.acl"

    /// 이 요청을 보내도 되는가: 이 호스트 경로, 허용 표의 경로·칸, 쓰기 낱말 없음.
    public static func allowed(_ method: String, _ pathAndQuery: String, _ fields: Set<String>) -> Bool {
        let path = pathAndQuery.substringBefore("?")
        guard path.hasPrefix("/ilos/"), !path.contains(".."), !path.contains("//"), path != KEEPALIVE else { return false }
        let lower = path.lowercased()
        if FORBIDDEN_WORDS.contains(where: { lower.contains($0) }) { return false }
        switch method {
        case "POST": return POST_ALLOW[path].map { fields.isSubset(of: $0) } ?? false
        case "GET": return GET_ALLOW.contains(path) && fields.isEmpty
        default: return false
        }
    }

    public static let MAX_REQUESTS = 40
    public static let COURSE_TTL: Int64 = 5 * 60_000
    public static let FILES_TTL: Int64 = 30 * 60_000
    public static let DETAIL_TTL_MS: Int64 = 24 * 3_600_000
    public static let REENTER_MS: Int64 = 60_000
    public static let MAX_BODIES = 5
    public static let MAX_FILE_ITEMS = 12
    public static let NOTICE_PAGE = 20
    static let MAX_BODY = 4 * 1024 * 1024
    static let MAX_HTML_PEEK = 64 * 1024
    /// 과제 마감 기록 저장소 이름(Android prefs `ilos_cache`와 같은 이름, eTL 연결 해제·학교 바꾸기가 지운다).
    public static let CACHE_NAMESPACE = "ilos_cache"

    /// 과제 마감 기록(`rt:{RT_SEQ}` → `{"due","at"}`). nil이면 프로세스 안에서만 기억한다(시험).
    nonisolated(unsafe) public static var detailStore: KeyValueStore? = UserDefaultsStore(namespace: CACHE_NAMESPACE)

    /// 서버가 세션 쿠키를 바꿨을 때 저장할 곳. 기본은 Keychain의 서강대 자리([SchoolMode.sogangSessionKey]), 단 아직 저장값이 있을 때만
    /// (연결 해제·학교 바꾸기 뒤에 늦게 온 응답이 쿠키를 되살리지 않게). 시험은 바꿔 끼운다.
    nonisolated(unsafe) public static var onCookieChange: (@Sendable (String) -> Void)? = { cookie in
        let keychain = KeychainSecretStore()
        guard !StudyDataProfile.isDemo, keychain.secret(SchoolMode.sogangSessionKey) != nil else { return }
        try? keychain.setSecret(cookie, for: SchoolMode.sogangSessionKey)
    }

    private static let sessionsLock = NSLock()
    nonisolated(unsafe) private static var sessions: [String: IlosSession] = [:]

    /// 쿠키(로그인 세션)마다 하나. 다른 로그인으로 바뀌면 예전 세션을 버린다.
    static func sessionFor(_ cookie: String) -> IlosSession {
        let key = SHA256.hash(data: Data(cookie.utf8)).map { String(format: "%02x", $0) }.joined()
        return sessionsLock.withLock {
            if let s = sessions[key] { return s }
            // 한 프로세스에는 지금 로그인 하나만 둔다(다시 로그인하거나 서버가 쿠키를 바꿔 저장값이 달라지면 새로 시작).
            sessions.removeAll()
            let s = IlosSession(cookie)
            sessions[key] = s
            return s
        }
    }

    /// 로그인을 바꾸거나 끊을 때(시험에서도).
    public static func reset() { sessionsLock.withLock { sessions.removeAll() } }

    /// 폼 본문(URLEncoder와 같은 규칙, 칸 순서 그대로).
    public static func form(_ fields: [(String, String)]) -> String {
        fields.map { MoodleLogin.enc($0.0) + "=" + MoodleLogin.enc($0.1) }.joined(separator: "&")
    }
}

/// 한 로그인 세션(쿠키)의 잠금·지금 강의실·짧은 기억. 같은 프로세스의 응답기들이 나눠 쓴다.
/// 잠금([locked])은 한 번에 한 작업만, 같은 작업 안에서는 다시 잡아도 된다(강의실 들어가기 → 그 과목 요청을 한 덩어리로).
final class IlosSession: @unchecked Sendable {
    @TaskLocal static var holder: ObjectIdentifier? = nil

    private let gate = AsyncSemaphore(1)
    private let mu = NSLock()
    private var jar: [(String, String)] = []
    private var _currentKj: String?
    private var _enteredAt: Int64 = 0
    private var _materialViewBroken = false
    private var details: [String: IlosParse.Detail] = [:]
    private var notices: [String: IlosParse.NoticeView] = [:]
    private var files: [Int64: JSONObject] = [:]
    private var fileCourses: [Int64: String] = [:]
    private var cache: [String: (Int64, Any)] = [:]

    init(_ cookie: String) {
        for part in cookie.split(separator: ";") {
            let p = String(part)
            guard let eq = p.firstIndex(of: "="), eq != p.startIndex else { continue }
            put(String(p[..<eq]).kTrim, String(p[p.index(after: eq)...]).kTrim)
        }
    }

    var currentKj: String? {
        get { mu.withLock { _currentKj } }
        set { mu.withLock { _currentKj = newValue } }
    }
    var enteredAt: Int64 {
        get { mu.withLock { _enteredAt } }
        set { mu.withLock { _enteredAt = newValue } }
    }
    var materialViewBroken: Bool {
        get { mu.withLock { _materialViewBroken } }
        set { mu.withLock { _materialViewBroken = newValue } }
    }

    func detail(_ num: String) -> IlosParse.Detail? { mu.withLock { details[num] } }
    func setDetail(_ num: String, _ d: IlosParse.Detail) { mu.withLock { details[num] = d } }
    func notice(_ num: String) -> IlosParse.NoticeView? { mu.withLock { notices[num] } }
    func setNotice(_ num: String, _ v: IlosParse.NoticeView) { mu.withLock { notices[num] = v } }
    func file(_ id: Int64) -> JSONObject? { mu.withLock { files[id] } }
    func setFile(_ id: Int64, _ f: JSONObject) { mu.withLock { files[id] = f } }
    func fileCourse(_ id: Int64) -> String? { mu.withLock { fileCourses[id] } }
    func setFileCourse(_ id: Int64, _ kj: String) { mu.withLock { fileCourses[id] = kj } }
    /// 받기 주소로 그 파일의 과목.
    func fileCourse(forUrl url: String) -> String? {
        mu.withLock { files.first { $0.value.optString("url") == url }.flatMap { fileCourses[$0.key] } }
    }

    /// 한 번에 한 작업만(같은 작업 안에서 다시 부르면 그대로 실행).
    func locked<T>(_ body: () async throws -> T) async throws -> T {
        let me = ObjectIdentifier(self)
        if IlosSession.holder == me { return try await body() }
        await gate.acquire()
        do {
            let r = try await IlosSession.$holder.withValue(me) { try await body() }
            await gate.release()
            return r
        } catch {
            await gate.release()
            throw error
        }
    }

    func cached<T>(_ key: String, _ ttlMs: Int64, _ load: () async throws -> T) async throws -> T {
        let t = Date().epochMilli
        if let hit = mu.withLock({ cache[key] }), t - hit.0 < ttlMs, let v = hit.1 as? T { return v }
        let v = try await load()
        mu.withLock { cache[key] = (t, v) }
        return v
    }

    private func put(_ name: String, _ value: String) {
        if let i = jar.firstIndex(where: { $0.0 == name }) { jar[i].1 = value } else { jar.append((name, value)) }
    }

    func cookieHeader() -> String { mu.withLock { jar.map { "\($0.0)=\($0.1)" }.joined(separator: "; ") } }

    private static let COOKIE_NAME = KRegex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,100}")
    private static let EXPIRED = KRegex("max-age\\s*=\\s*0\\b|expires\\s*=\\s*thu, 01 jan 1970", .ignoreCase)

    /// 쿠키 값에 쓸 수 있는 글자(0x21~0x7E에서 `;` `,` `\` 뺌), 4096자까지.
    static func cookieValueOk(_ v: String) -> Bool {
        v.unicodeScalars.count <= 4096 && v.unicodeScalars.allSatisfy { (0x21...0x7E).contains($0.value) && $0 != ";" && $0 != "," && $0 != "\\" }
    }

    /// 응답의 `Set-Cookie`를 합친다(세션 쿠키가 바뀌면 다음 요청부터 새 값, 바뀐 것은 [IlosBackend.onCookieChange]로 저장).
    func merge(_ setCookies: [String]) {
        guard !setCookies.isEmpty else { return }
        let changed: String? = mu.withLock { () -> String? in
            var dirty = false
            for sc in setCookies {
                let pair = sc.substringBefore(";")
                guard let eq = pair.firstIndex(of: "="), eq != pair.startIndex else { continue }
                let name = String(pair[..<eq]).kTrim
                let value = String(pair[pair.index(after: eq)...]).kTrim
                guard IlosSession.COOKIE_NAME.matches(name), IlosSession.cookieValueOk(value) else { continue }
                if IlosSession.EXPIRED.containsMatchIn(sc) {
                    if let i = jar.firstIndex(where: { $0.0 == name }) { jar.remove(at: i); dirty = true }
                } else if jar.first(where: { $0.0 == name })?.1 != value {
                    put(name, value)
                    dirty = true
                }
            }
            return dirty ? jar.map { "\($0.0)=\($0.1)" }.joined(separator: "; ") : nil
        }
        if let changed { IlosBackend.onCookieChange?(changed) }
    }
}

/// 실제 HTTP. 리다이렉트를 따라가지 않고, 쿠키 저장소·캐시를 쓰지 않으며, eTL과 같은 시간 제한을 쓴다. 쿠키는 [IlosLogin.ORIGIN] 주소에만 붙인다.
/// 서강대 서버가 빼먹는 중간 인증서는 [IlosTrust]가 보충한다.
public final class IlosHttpTransport: IlosTransport, @unchecked Sendable {
    public static let shared = IlosHttpTransport()

    private let text: URLSession
    private let files: URLSession

    public init() {
        func make(_ timeoutMs: Int) -> URLSession {
            let c = URLSessionConfiguration.ephemeral
            c.timeoutIntervalForRequest = TimeInterval(timeoutMs) / 1000
            c.httpCookieStorage = nil
            c.httpShouldSetCookies = false
            c.urlCache = nil
            c.requestCachePolicy = .reloadIgnoringLocalCacheData
            return URLSession(configuration: c, delegate: IlosSessionDelegate(), delegateQueue: nil)
        }
        text = make(EtlClient.READ_TIMEOUT_MS)
        files = make(EtlClient.DOWNLOAD_READ_TIMEOUT_MS)
    }

    public func send(_ method: String, _ url: String, cookie: String, form: String?, toFile: Bool) async throws -> IlosResponse {
        // 쿠키는 이 호스트에만.
        guard url.hasPrefix(IlosLogin.ORIGIN + "/"), let u = URL(string: url) else { throw EtlException("\(IlosLogin.LMS_NAME) 주소가 아니에요") }
        let timeout = toFile ? EtlClient.DOWNLOAD_READ_TIMEOUT_MS : EtlClient.READ_TIMEOUT_MS
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(timeout) / 1000)
        r.httpMethod = method
        r.httpShouldHandleCookies = false
        if !cookie.isEmpty { r.setValue(cookie, forHTTPHeaderField: "Cookie") }
        if let form {
            r.httpBody = Data(form.utf8)
            r.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
            r.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
        }
        let body: Data
        let resp: URLResponse
        var file: URL?
        if toFile {
            let (tmp, rr) = try await files.download(for: r)
            // 시스템 임시 파일은 돌려준 뒤 지워질 수 있어 우리 임시 위치로 옮긴다.
            let mine = FileManager.default.temporaryDirectory.appendingPathComponent("ilos-\(UUID().uuidString).part")
            try FileManager.default.moveItem(at: tmp, to: mine)
            file = mine
            body = Data()
            resp = rr
        } else {
            (body, resp) = try await text.data(for: r)
        }
        let http = resp as? HTTPURLResponse
        return IlosResponse(code: http?.statusCode ?? 0, location: http?.value(forHTTPHeaderField: "Location"),
                            contentType: http?.value(forHTTPHeaderField: "Content-Type"), setCookies: Self.setCookies(http, u), body: body, file: file)
    }

    /// 응답의 쿠키를 `이름=값`으로(만료된 것은 `이름=; Max-Age=0`). Set-Cookie 여러 줄은 Foundation이 합치므로 HTTPCookie로 나눠 읽는다.
    static func setCookies(_ http: HTTPURLResponse?, _ url: URL) -> [String] {
        guard let http else { return [] }
        var fields: [String: String] = [:]
        for (k, v) in http.allHeaderFields { if let k = k as? String, let v = v as? String { fields[k] = v } }
        let now = Date()
        return HTTPCookie.cookies(withResponseHeaderFields: fields, for: url).map { c in
            if let exp = c.expiresDate, exp <= now { return "\(c.name)=; Max-Age=0" }
            return "\(c.name)=\(c.value)"
        }
    }
}

/// 리다이렉트를 따라가지 않고, 서강대 두 호스트의 서버 신뢰 확인에 중간 인증서를 보충한다.
final class IlosSessionDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }

    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let (disposition, credential) = IlosTrust.evaluate(challenge)
        completionHandler(disposition, credential)
    }
}

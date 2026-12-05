import CryptoKit
import Foundation

/// HTTP 자리(시험에서 바꾼다). 리다이렉트는 따라가지 않는다.
public protocol MoodleTransport: Sendable {
    /// form 본문으로 POST하고 (상태, 본문)을 돌려준다.
    func post(_ url: String, form: String) async throws -> (Int, Data)
    /// GET 하나. 본문은 임시 파일([MoodleResponse.file])에 둔다(부른 쪽이 지운다).
    func get(_ url: String) async throws -> MoodleResponse
}

public struct MoodleResponse: Sendable {
    public let code: Int
    public let location: String?
    public let contentType: String?
    public let file: URL?
    public init(code: Int, location: String?, contentType: String?, file: URL?) {
        self.code = code
        self.location = location
        self.contentType = contentType
        self.file = file
    }
}

/// 학교 Moodle(연세대 LearnUs·KAIST KLMS)을 Canvas 모양으로 돌려주는 응답기(Kotlin `etl/MoodleBackend.kt`). [EtlClient]가 토큰마다 하나 만든다.
/// 앱이 쓰는 Canvas 경로를 Moodle 웹서비스(REST, 읽기 함수만)로 바꾸고, 모양은 [MoodleCanvas]가 맞춘다.
///
/// - 부르는 함수는 [ALLOWED]만, 이름에 쓰기 낱말([FORBIDDEN_WORDS])이 들어 있으면 한 번 더 막는다(요청을 보내기 전).
/// - 토큰은 REST 본문(`wstoken`)과 이 사이트 안의 파일 주소(`token=`)에만 넣는다. 오류 문구에는 함수 이름·경로·분류만.
/// - REST 요청은 eTL과 같은 동시 요청 한도([EtlClient.gated]) 안에서 보낸다.
/// - 공지·일정·모듈 같은 Canvas 경로는 빈 목록, 모르는 경로는 `http-404`. 공지는 [MoodleNotices]가 웹 세션으로 홈·비서에서만 따로 읽는다.
public final class MoodleBackend: @unchecked Sendable {
    private let token: String
    public let site: MoodleLogin.Site
    private let transport: MoodleTransport
    private let lms: String

    private let lock = NSLock()
    private var siteInfoCache: JSONObject?
    private var courseCache: [JSONObject]?
    private var contentsCache: [Int64: Any] = [:]

    public init(token: String, site: MoodleLogin.Site, transport: MoodleTransport = MoodleHttpTransport.shared) {
        self.token = token
        self.site = site
        self.transport = transport
        self.lms = site.lmsName
    }

    // MARK: Canvas 경로

    public func get(_ pathAndQuery: String) async throws -> Any {
        let path = pathAndQuery.substringBefore("?")
        var query: [String: String] = [:]
        if pathAndQuery.contains("?") {
            for part in pathAndQuery.substringAfter("?").split(separator: "&") where !part.isEmpty {
                let p = String(part)
                query[decode(p.substringBefore("="))] = p.contains("=") ? decode(p.substringAfter("=")) : ""
            }
        }
        guard path.hasPrefix("/api/v1/") else { throw missing(path) }
        let parts = path.dropFirst("/api/v1/".count).split(separator: "/").map(String.init)
        if parts == ["users", "self"] || parts == ["users", "self", "profile"] {
            let me = try await siteInfo()
            return JSONObject().put("id", me.optLong("userid")).put("name", MoodleCanvas.s(me, "fullname")).put("short_name", MoodleCanvas.s(me, "firstname"))
        }
        if parts == ["courses"] { return JSONArray(try await courses()) }
        if parts == ["announcements"] || parts == ["calendar_events"] { return JSONArray() }
        if parts.count == 2 && parts[0] == "files" {
            guard let fid = Int64(parts[1]) else { throw missing(path) }
            return try await fileById(fid, nil)
        }
        guard parts.count >= 2, parts[0] == "courses", let cid = Int64(parts[1]), cid > 0 else { throw missing(path) }
        let tail = Array(parts.dropFirst(2))
        if tail.isEmpty {
            guard let c = try await courses().first(where: { $0.optLong("id") == cid }) else { throw missing(path) }
            return c
        }
        if tail == ["assignments"] { return JSONArray(try await assignments(cid)) }
        if tail.count >= 2 && tail[0] == "assignments" {
            guard let a = try await assignments(cid).first(where: { $0.optLong("id") == Int64(tail[1]) }) else { throw missing(path) }
            switch Array(tail.dropFirst(2)) {
            case []: return a
            case ["submissions", "self"]: return a.optJSONObject("submission") ?? JSONObject()
            default: throw missing(path)
            }
        }
        if tail == ["files"] {
            let term = (query["search_term"] ?? "").kTrim
            return JSONArray(try await courseFiles(cid).filter { term.isEmpty || $0.optString("display_name").localizedCaseInsensitiveContains(term) })
        }
        if tail.count == 2 && tail[0] == "files" {
            guard let fid = Int64(tail[1]) else { throw missing(path) }
            return try await fileById(fid, cid)
        }
        if tail == ["folders"] { return JSONArray(MoodleCanvas.folders(try await contents(cid))) }
        if tail == ["grade_items"] {
            let uid = try await userId()
            return MoodleCanvas.gradebook(MoodleCanvas.gradeItems(try await call("gradereport_user_get_grade_items", ("courseid", "\(cid)"), ("userid", "\(uid)"))))
        }
        if tail == ["modules"] || tail == ["tabs"] { return JSONArray() }
        throw missing(path)
    }

    private func missing(_ path: String) -> EtlException {
        EtlException("\(lms)에서 지원하지 않는 경로예요: \(EtlClient.pathOnly(path))", kind: "http-404")
    }

    private func decode(_ s: String) -> String { s.replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? s }

    private func siteInfo() async throws -> JSONObject {
        if let s = lock.withLock({ siteInfoCache }) { return s }
        guard let s = try await call("core_webservice_get_site_info") as? JSONObject else { throw parseError("core_webservice_get_site_info") }
        lock.withLock { siteInfoCache = s }
        return s
    }

    private func userId() async throws -> Int64 {
        let id = try await siteInfo().optLong("userid")
        guard id > 0 else { throw parseError("core_webservice_get_site_info") }
        return id
    }

    private func courses() async throws -> [JSONObject] {
        if let c = lock.withLock({ courseCache }) { return c }
        let uid = try await userId()
        guard let raw = try await call("core_enrol_get_users_courses", ("userid", "\(uid)")) as? JSONArray else {
            throw parseError("core_enrol_get_users_courses")
        }
        let grades = try await soft { MoodleCanvas.overviewGrades(try await self.call("gradereport_overview_get_course_grades")) } ?? [:]
        let list = MoodleCanvas.objects(raw).filter { $0.optLong("id") > 0 }.map { MoodleCanvas.course($0, grades[$0.optLong("id")], site) }
        lock.withLock { courseCache = list }
        return list
    }

    // shortcut: 과제마다 submission_status 조회, 실측이 느리면 action events로 미제출만 거르기
    private func assignments(_ cid: Int64) async throws -> [JSONObject] {
        guard let res = try await call("mod_assign_get_assignments", ("courseids[0]", "\(cid)")) as? JSONObject else { throw parseError("mod_assign_get_assignments") }
        let list = MoodleCanvas.objects(res.optJSONArray("courses")).filter { $0.optLong("id") == cid }
            .flatMap { MoodleCanvas.objects($0.optJSONArray("assignments")) }
        if list.isEmpty { return [] }
        let items = try await soft { () async throws -> [JSONObject] in
            let uid = try await self.userId()
            return MoodleCanvas.gradeItems(try await self.call("gradereport_user_get_grade_items", ("courseid", "\(cid)"), ("userid", "\(uid)")))
        } ?? []
        // 제출 상태를 못 읽은 과제를 미제출로 보면 누락 알림이 잘못 가므로, 실패는 과목 전체 실패로 둔다.
        var out: [JSONObject] = []
        for a in list {
            let status = try await call("mod_assign_get_submission_status", ("assignid", "\(a.optLong("id"))")) as? JSONObject
            out.append(MoodleCanvas.assignment(a, cid, items, status, site))
        }
        return out
    }

    func contents(_ cid: Int64) async throws -> Any {
        if let c = lock.withLock({ contentsCache[cid] }) { return c }
        let c = try await call("core_course_get_contents", ("courseid", "\(cid)"))
        lock.withLock { contentsCache[cid] = c }
        return c
    }

    private func courseFiles(_ cid: Int64) async throws -> [JSONObject] { MoodleCanvas.files(try await contents(cid)) }

    /// 파일 ID(cmid×1000+순번)로 파일 하나. 과목을 모르면 모듈로 과목을 찾는다.
    private func fileById(_ fid: Int64, _ cid: Int64?) async throws -> JSONObject {
        var course = cid
        if course == nil {
            let cm = try await call("core_course_get_course_module", ("cmid", "\(MoodleCanvas.cmidOf(fid))")) as? JSONObject
            course = (cm?.optJSONObject("cm")?.optLong("course")).flatMap { $0 > 0 ? $0 : nil }
        }
        guard let course, let f = try await courseFiles(course).first(where: { $0.optLong("id") == fid }) else {
            throw EtlException("\(lms) 파일 \(fid) 을(를) 찾지 못했어요", kind: "http-404")
        }
        return f
    }

    /// 실패해도 나머지는 만든다(토큰 거부는 그대로 던진다).
    private func soft<T>(_ block: () async throws -> T) async throws -> T? {
        do { return try await block() } catch let e as EtlAuthException { throw e } catch is EtlException { return nil }
    }

    // MARK: REST

    private func parseError(_ function: String) -> EtlException { EtlException("\(lms) 응답을 읽지 못했어요: \(function)", kind: "parse") }

    /// 읽기 함수 하나를 부른다. 허용 목록 밖이거나 쓰기 낱말이 있으면 보내지 않는다.
    public func call(_ function: String, _ args: (String, String)...) async throws -> Any {
        guard Self.allowed(function) else { throw EtlException("\(lms)에서 허용하지 않은 요청이에요: \(function)", kind: "forbidden") }
        let form = ([("wstoken", token), ("wsfunction", function)] + args).map { MoodleLogin.enc($0.0) + "=" + MoodleLogin.enc($0.1) }.joined(separator: "&")
        let code: Int
        let body: Data
        do {
            (code, body) = try await EtlClient.gated { try await transport.post(site.restUrl, form: form) }
        } catch let e as EtlException {
            throw e
        } catch {
            if error is CancellationError { throw error }
            throw EtlException("\(lms) 연결 실패: \(function) (\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error))
        }
        guard (200...299).contains(code) else { throw EtlException("\(lms) 요청 실패(\(code)): \(function)", kind: "http-\(code)") }
        guard body.count <= Self.MAX_JSON_BODY else { throw parseError(function) }
        let text = String(decoding: body, as: UTF8.self).kTrim
        let json: Any
        if text.hasPrefix("[") { guard let a = try? JSONArray(text) else { throw parseError(function) }; json = a }
        else if text.hasPrefix("{") { guard let o = try? JSONObject(text) else { throw parseError(function) }; json = o }
        else { throw parseError(function) }
        if let e = MoodleCanvas.moodleError(json, function, lms) { throw e }
        return json
    }

    // MARK: 파일 받기

    /// 이 사이트의 파일 주소만 받는다. 토큰은 사이트 안 주소에만 붙이고, 사이트 안 리다이렉트는 [EtlClient.MAX_REDIRECTS]번까지
    /// 다시 붙여 따라가며, 사이트 밖으로 가면 멈춘다.
    public func download(_ rawUrl: String, to destination: URL, maxBytes: Int64) async throws -> EtlClient.Download {
        var url = MoodleCanvas.webserviceUrl(rawUrl, site) ?? rawUrl
        guard var shown = site.uri(url)?.percentEncodedPath else { throw EtlException("\(lms) 밖의 파일 주소는 받지 않아요") }
        for _ in 0...EtlClient.MAX_REDIRECTS {
            guard let target = MoodleCanvas.withToken(url, token, site) else { throw EtlException("\(lms) 밖으로 넘어가서 받기를 멈췄어요: \(shown)") }
            let r: MoodleResponse
            do {
                r = try await transport.get(target)
            } catch let e as EtlException {
                throw e
            } catch {
                if error is CancellationError { throw error }
                throw EtlException("다운로드 실패: \(shown) (\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error))
            }
            defer { if let f = r.file { try? FileManager.default.removeItem(at: f) } }
            if (300...399).contains(r.code) {
                guard let loc = r.location?.kTrim, let next = EtlClient.resolve(url, loc) else { throw EtlException("리다이렉트 위치가 없어요: \(shown)") }
                url = MoodleCanvas.webserviceUrl(next, site) ?? next
                guard let p = site.uri(url)?.percentEncodedPath else { throw EtlException("\(lms) 밖으로 넘어가서 받기를 멈췄어요: \(shown)") }
                shown = p
                continue
            }
            if !(200...299).contains(r.code) {
                if let e = errorIn(r.file) { throw e }
                throw EtlException("다운로드 실패(\(r.code)): \(shown)", kind: "http-\(r.code)")
            }
            // 토큰 거부 같은 오류는 200 + JSON으로 오기도 한다. JSON이면 앞부분을 보고 판정한다.
            if r.contentType?.lowercased().hasPrefix("application/json") == true, let e = errorIn(r.file) { throw e }
            return try save(r.file, to: destination, maxBytes: maxBytes, shown: shown)
        }
        throw EtlException("리다이렉트가 너무 많아요: \(shown)")
    }

    private func errorIn(_ file: URL?) -> EtlException? {
        guard let file, let h = try? FileHandle(forReadingFrom: file) else { return nil }
        defer { try? h.close() }
        guard let head = try? h.read(upToCount: Self.MAX_ERROR_BODY + 1), head.count <= Self.MAX_ERROR_BODY else { return nil }
        let text = String(decoding: head, as: UTF8.self).kTrim
        guard text.hasPrefix("{"), let o = try? JSONObject(text) else { return nil }
        return MoodleCanvas.moodleError(o, "file", lms)
    }

    private func save(_ file: URL?, to destination: URL, maxBytes: Int64, shown: String) throws -> EtlClient.Download {
        let fm = FileManager.default
        let size = (file.flatMap { try? fm.attributesOfItem(atPath: $0.path)[.size] as? NSNumber })?.int64Value ?? 0
        if size > maxBytes { throw EtlException("파일이 \(maxBytes >> 20)MB보다 커요: \(shown)") }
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

    // MARK: 허용 목록

    /// 부르는 웹서비스 함수(읽기만).
    public static let ALLOWED: Set<String> = [
        "core_webservice_get_site_info", "core_enrol_get_users_courses", "mod_assign_get_assignments", "mod_assign_get_submission_status",
        "core_course_get_contents", "core_course_get_course_module", "gradereport_overview_get_course_grades", "gradereport_user_get_grade_items",
    ]

    /// 함수 이름의 `_` 조각에 이 낱말이 있으면 허용 목록에 있어도 보내지 않는다(쓰기·읽음 표시).
    public static let FORBIDDEN_WORDS: Set<String> = [
        "save", "submit", "add", "delete", "create", "set", "send", "update", "remove", "view", "trigger", "mark", "start", "process", "copy",
    ]

    public static func allowed(_ function: String) -> Bool {
        ALLOWED.contains(function) && !function.split(separator: "_").contains { FORBIDDEN_WORDS.contains(String($0)) }
    }

    static let MAX_ERROR_BODY = 64 * 1024
    static let MAX_JSON_BODY = 16 * 1024 * 1024
}

/// 실제 HTTP. 리다이렉트를 따라가지 않고, 쿠키·캐시를 쓰지 않으며, eTL과 같은 시간 제한을 쓴다. User-Agent는 기본값 그대로다.
public final class MoodleHttpTransport: MoodleTransport, @unchecked Sendable {
    public static let shared = MoodleHttpTransport()

    private let json: URLSession = EtlClient.jsonSession
    private let files: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = TimeInterval(EtlClient.DOWNLOAD_READ_TIMEOUT_MS) / 1000
        c.httpCookieStorage = nil
        c.httpShouldSetCookies = false
        c.urlCache = nil
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: c, delegate: NoRedirectDelegate(), delegateQueue: nil)
    }()

    public func post(_ url: String, form: String) async throws -> (Int, Data) {
        guard let u = URL(string: url) else { throw EtlException("주소를 해석할 수 없어요") }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(EtlClient.READ_TIMEOUT_MS) / 1000)
        r.httpMethod = "POST"
        r.httpShouldHandleCookies = false
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.httpBody = Data(form.utf8)
        let (data, resp) = try await json.data(for: r)
        return ((resp as? HTTPURLResponse)?.statusCode ?? 0, data)
    }

    // shortcut: 받은 뒤에 크기를 본다(받는 중에 끊지 않음), 큰 파일이 문제되면 delegate로 받으며 센다
    public func get(_ url: String) async throws -> MoodleResponse {
        guard let u = URL(string: url) else { throw EtlException("주소를 해석할 수 없어요") }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(EtlClient.DOWNLOAD_READ_TIMEOUT_MS) / 1000)
        r.httpShouldHandleCookies = false
        let (tmp, resp) = try await files.download(for: r)
        // 시스템 임시 파일은 돌려준 뒤 지워질 수 있어 우리 임시 위치로 옮긴다.
        let mine = FileManager.default.temporaryDirectory.appendingPathComponent("moodle-\(UUID().uuidString).part")
        try FileManager.default.moveItem(at: tmp, to: mine)
        let http = resp as? HTTPURLResponse
        return MoodleResponse(code: http?.statusCode ?? 0, location: http?.value(forHTTPHeaderField: "Location"),
                              contentType: http?.value(forHTTPHeaderField: "Content-Type"), file: mine)
    }
}

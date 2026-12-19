import Foundation
import CryptoKit
import os

private let etlLog = Logger(subsystem: "io.github.manig235.youngmini", category: "etl")

/// eTL 오류. [kind]는 로그·판정용 짧은 분류(`timeout`, `network`, `http-404`, `forbidden`, `auth`, `parse`, `error`)이며
/// 토큰이나 URL을 담지 않는다.
open class EtlException: Error, LocalizedError, CustomStringConvertible, @unchecked Sendable {
    public let message: String
    public let kind: String

    public init(_ message: String, kind: String = "error") {
        self.message = message
        self.kind = kind
    }

    public var errorDescription: String? { message }
    public var description: String { message }
}

/// eTL이 토큰을 거부했다(401, 토큰 문제).
public final class EtlAuthException: EtlException, @unchecked Sendable {
    public init(_ message: String) { super.init(message, kind: "auth") }
}

/// 공정한(FIFO) 비동기 세마포어. 앱 전체 eTL 동시 요청 제한에 쓴다.
public actor AsyncSemaphore {
    private var permits: Int
    private var waiters: [CheckedContinuation<Void, Never>] = []

    public init(_ permits: Int) { self.permits = permits }

    public func acquire() async {
        if permits > 0 {
            permits -= 1
            return
        }
        await withCheckedContinuation { waiters.append($0) }
    }

    public func release() {
        if waiters.isEmpty {
            permits += 1
        } else {
            waiters.removeFirst().resume()
        }
    }
}

/// eTL(Canvas) 읽기 전용 클라이언트. **GET만** 보낸다.
///
/// - 토큰은 [origin]에만 보낸다. 페이지 링크나 리다이렉트가 다른 곳을 가리키면 토큰 없이 처리하거나 중단한다.
/// - 고려대([School.cookieSession])는 토큰 대신 로그인 세션 쿠키를 `Cookie` 헤더로 [origin](`mylms.korea.ac.kr`)에만 보낸다([authHeader]).
/// - 오류 메시지에는 경로(쿼리 제외)와 오류 종류만 넣는다. 토큰이나 서명 URL은 절대 넣지 않는다.
/// - JSON 요청은 앱 전체에서 동시에 [MAX_CONCURRENT]개까지만 보낸다([gate]).
public final class EtlClient: @unchecked Sendable {

    private let tokenValue: String
    public let origin: String
    public let fake: FakeEtl?
    /// Moodle 학교(연세대 LearnUs·KAIST KLMS)면 그 응답기. 이때는 서울대 eTL로 아무 연결도 열지 않는다(Kotlin `EtlClient.lms`).
    public let lms: MoodleBackend?
    /// 서강대 eClass(ILOS)면 그 응답기([tokenValue]가 로그인 세션 쿠키). 이때도 서울대 eTL로 아무 연결도 열지 않는다.
    public let ilos: IlosBackend?
    /// 응답기(Moodle·ILOS)가 Canvas 모양으로 대신 답하는 학교인가.
    public var responder: Bool { lms != nil || ilos != nil }
    /// 고려대: [tokenValue]가 Canvas 로그인 세션의 `Cookie` 헤더 값이다(Authorization 없이 [origin]에만).
    public let cookieAuth: Bool
    private let session: URLSession
    /// 시험용: 다운로드 세션에 끼울 URLProtocol(다운로드는 리다이렉트 검사 때문에 따로 세션을 만든다). 앱에서는 쓰지 않는다.
    var downloadProtocolClasses: [AnyClass]?

    /// 서울대 eTL의 LearningX 게시판이 있는가(가상 eTL은 게시판 쪽이 따로 막는다). Moodle 학교·고려대는 없다.
    public var learningX: Bool { !responder && !cookieAuth }

    /// [token]이 형식에 맞지 않으면 [EtlException](토큰은 메시지에 넣지 않는다).
    /// [session]은 JSON 요청용(기본: 리다이렉트를 따라가지 않는 공용 세션). [lms]·[school]을 주지 않으면 지금 학교([School.current])로 정한다.
    public init(_ token: String, origin: String = EtlClient.BASE_URL, session: URLSession? = nil, fake: FakeEtl? = nil, lms: MoodleBackend? = nil,
                school: School? = nil) throws {
        let fakeEtl = fake ?? ((StudyDataProfile.isDemo || token == FakeEtl.token) ? .shared : nil)
        let school = school ?? School.current
        let cookie = fakeEtl == nil && lms == nil && school.cookieSession
        if !(cookie ? KoreaCanvas.isPlausibleCookie(token) : EtlClient.TOKEN_RE.matches(token)) {
            throw EtlException(cookie ? "\(school.lmsName) 로그인 정보가 없거나 형식이 올바르지 않아요" : "eTL 토큰이 없거나 형식이 올바르지 않아요")
        }
        // 서강대: 쿠키는 Canvas 요청이 아니라 ILOS 응답기가 쓴다(이 클라이언트는 직접 연결을 열지 않는다).
        let ilos = cookie && school == .sogang ? IlosBackend(cookie: token) : nil
        self.tokenValue = token
        self.fake = fakeEtl
        self.cookieAuth = cookie && ilos == nil
        self.ilos = ilos
        self.lms = fakeEtl != nil || cookie ? nil : (lms ?? school.moodle.map { MoodleBackend(token: token, site: $0) })
        self.origin = fakeEtl != nil ? FakeEtl.origin : (self.lms?.site.base ?? (cookie ? school.origin : origin))
        self.session = session ?? EtlClient.jsonSession
    }

    public struct Download: Sendable, Hashable {
        public let bytes: Int64
        public let sha256: String
        public init(bytes: Int64, sha256: String) {
            self.bytes = bytes
            self.sha256 = sha256
        }
    }

    /// `/api/v1/...` 경로 하나를 GET한다. 결과는 [JSONObject] 또는 [JSONArray].
    public func get(_ path: String) async throws -> Any {
        // Moodle 응답기는 REST 요청마다 같은 동시 한도를 쓴다(여기서 또 잡으면 한도 안에서 서로 기다린다).
        if let lms { _ = try resolveApi(path); return try await lms.get(path) }
        if let ilos { _ = try resolveApi(path); return try await ilos.get(path) }
        return try await requestJson(resolveApi(path)).0
    }

    public func getObject(_ path: String) async throws -> JSONObject {
        guard let o = try await get(path) as? JSONObject else { throw EtlException("객체가 아닌 응답: \(EtlClient.pathOnly(path))") }
        return o
    }

    /// Link 헤더의 rel="next"를 따라 최대 [MAX_PAGES]쪽까지 모은다.
    public func getAll(_ path: String) async throws -> [JSONObject] {
        if responder {
            _ = try resolveApi(path)
            let data: Any?
            if let lms { data = try await lms.get(path) } else { data = try await ilos?.get(path) }
            guard let arr = data as? JSONArray else { throw EtlException("목록이 아닌 응답: \(EtlClient.pathOnly(path))") }
            return (0..<arr.length()).compactMap { arr.optJSONObject($0) }
        }
        var out: [JSONObject] = []
        var url = try resolveApi(path)
        for _ in 0..<EtlClient.MAX_PAGES {
            let (data, link) = try await requestJson(url)
            guard let arr = data as? JSONArray else { throw EtlException("목록이 아닌 응답: \(EtlClient.pathOnly(url))") }
            for i in 0..<arr.length() { if let o = arr.optJSONObject(i) { out.append(o) } }
            guard let next = EtlClient.nextLink(link) else { return out }
            guard let abs = EtlClient.resolve(url, next) else { throw EtlException("다음 페이지 링크를 해석할 수 없어요") }
            if !EtlClient.sameOrigin(abs, origin) { throw EtlException("다음 페이지 링크가 eTL 밖을 가리켜요") } // 토큰 유출 방지
            url = abs
        }
        return out
    }

    /// eTL 파일 URL을 [destination] 파일로 내려받는다(있으면 덮어쓴다).
    /// 리다이렉트마다 Authorization은 eTL origin 요청에만 붙인다(서명된 스토리지 URL에는 붙이지 않는다).
    public func download(_ rawUrl: String, to destination: URL, maxBytes: Int64 = EtlClient.MAX_DOWNLOAD) async throws -> Download {
        guard let url = EtlClient.resolve("\(origin)/", rawUrl) else { throw EtlException("eTL 파일 주소를 해석할 수 없어요") }
        if !EtlClient.sameOrigin(url, origin) { throw EtlException("다운로드 주소가 eTL이 아니에요") }
        if let fake { return try fake.download(url, to: destination, maxBytes: maxBytes) }
        if let lms { return try await lms.download(url, to: destination, maxBytes: maxBytes) }
        if let ilos { return try await ilos.download(url, to: destination, maxBytes: maxBytes) }
        let shownPath = URLComponents(string: url)?.percentEncodedPath ?? "?"
        let req = try open(url, withToken: true, json: false, readTimeoutMs: EtlClient.DOWNLOAD_READ_TIMEOUT_MS)
        let delegate = DownloadDelegate(origin: origin, token: tokenValue, cookie: cookieAuth, shownPath: shownPath, destination: destination, maxBytes: maxBytes,
                                        protocolClasses: downloadProtocolClasses)
        return try await delegate.run(req)
    }

    // ---- 내부 ---------------------------------------------------------------

    private func resolveApi(_ path: String) throws -> String {
        if !path.hasPrefix("/api/v1/") { throw EtlException("/api/v1/ 경로만 요청할 수 있어요") }
        return origin + path
    }

    private func open(_ url: String, withToken: Bool, json: Bool, readTimeoutMs: Int = EtlClient.READ_TIMEOUT_MS) throws -> URLRequest {
        // Moodle 학교에서는 서울대 eTL 연결을 열지 않는다(위에서 이미 갈라지지만 마지막 지점에서도 막는다).
        if responder { throw EtlException(EtlClient.LMS_ONLY, kind: "fake-blocked") }
        // 인증을 붙이는 마지막 지점에서도 origin을 확인한다.
        let auth = EtlClient.authHeader(tokenValue, cookie: cookieAuth, url: url, origin: origin)
        if withToken && auth == nil { throw EtlException("eTL 밖으로 인증 정보를 보낼 수 없어요") }
        guard let u = URL(string: url) else { throw EtlException("eTL 주소를 해석할 수 없어요") }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(readTimeoutMs) / 1000)
        r.httpMethod = "GET"
        r.httpShouldHandleCookies = false
        if json { r.setValue("application/json", forHTTPHeaderField: "Accept") }
        if withToken, let auth { r.setValue(auth.value, forHTTPHeaderField: auth.name) }
        return r
    }

    private func requestJson(_ url: String) async throws -> (Any, String?) {
        await EtlClient.gate.acquire()
        do {
            let r = try await requestJsonUngated(url)
            await EtlClient.gate.release()
            return r
        } catch {
            await EtlClient.gate.release()
            throw error
        }
    }

    private func requestJsonUngated(_ url: String) async throws -> (Any, String?) {
        try Task.checkCancellation()
        if let fake { return (try fake.get(url), nil) }
        let path = EtlClient.pathOnly(url)
        let req = try open(url, withToken: true, json: true)
        let data: Data
        let resp: URLResponse
        do {
            (data, resp) = try await session.data(for: req)
        } catch {
            if error is CancellationError || Task.isCancelled { throw CancellationError() }
            etlLog.notice("GET \(path, privacy: .public) -> error \(EtlClient.errorName(error), privacy: .public)")
            throw EtlException("eTL 연결 실패: \(path) (\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error))
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        etlLog.notice("GET \(path, privacy: .public) -> \(code)")
        if cookieAuth {
            // 고려대: 세션이 끝났으면(401 unauthenticated, 로그인 관문으로 리다이렉트) 토큰 거부와 같은 길로 다시 로그인을 안내한다.
            let text = code == 401 ? String(decoding: data.prefix(EtlClient.MAX_ERROR_BODY), as: UTF8.self).lowercased() : ""
            let location = (resp as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location")
            if KoreaCanvas.sessionEnded(code: code, location: location, lowerBody: text, requestUrl: url) {
                throw EtlAuthException(EtlClient.SESSION_ENDED + " [\(path)]")
            }
        }
        if code == 401 { throw EtlClient.unauthorized(data, path) }
        if !(200...299).contains(code) { throw EtlException("eTL 요청 실패(\(code)): \(path)", kind: "http-\(code)") }
        if data.count > EtlClient.MAX_JSON_BODY { throw EtlException("eTL 응답이 너무 커요: \(path)", kind: "parse") }
        let body = String(decoding: data, as: UTF8.self)
        let link = (resp as? HTTPURLResponse)?.value(forHTTPHeaderField: "Link")
        return (try EtlClient.parseBody(body, path), link)
    }

    // ---- companion ----------------------------------------------------------

    public static let BASE_URL = "https://myetl.snu.ac.kr"

    /// 도구 결과·로그에서 가릴 값(Kotlin `EtlClient.secrets`). 쿠키 세션 학교(고려대·서강대)면 쿠키 전체와 각 값(8자 이상)까지.
    public static func secrets(_ secret: String?, cookie: Bool = School.current.cookieSession) -> [String] {
        guard let secret, !secret.isEmpty else { return [] }
        guard cookie else { return [secret] }
        return [secret] + secret.split(separator: ";").map { String($0).contains("=") ? String($0).substringAfter("=").kTrim : "" }.filter { $0.count >= 8 }
    }
    public static let LMS_ONLY = "지금 연결한 학교에서는 쓰지 않는 기능이에요"

    /// 가상 eTL·다른 학교 모드면 [EtlException]. 이 클라이언트를 거치지 않고 서울대 서버로 연결을 여는 곳 바로 앞에서 부른다.
    public static func requireReal() throws {
        if StudyDataProfile.isDemo { throw EtlException("가상 eTL에서는 학교 서버에 연결하지 않아요", kind: "fake-blocked") }
        if School.current != .snu { throw EtlException(LMS_ONLY, kind: "fake-blocked") }
    }

    /// [url] 요청에 붙일 인증 헤더(이름, 값). [origin]과 같은 출처(스킴·호스트·포트, 사용자 정보 없음)일 때만:
    /// 토큰이면 `Authorization: Bearer …`, 쿠키 세션(고려대)이면 `Cookie`(Authorization 없이). 다른 출처(서명된 스토리지·리다이렉트)면 nil.
    public static func authHeader(_ credential: String, cookie: Bool, url: String, origin: String) -> (name: String, value: String)? {
        guard sameOrigin(url, origin) else { return nil }
        return cookie ? ("Cookie", credential) : ("Authorization", "Bearer \(credential)")
    }
    public static let MAX_PAGES = 20
    public static let MAX_REDIRECTS = 5
    /// 연결 대기(URLSession에는 연결만의 시간 제한이 없어 요청 대기 시간으로 함께 다룬다).
    public static let CONNECT_TIMEOUT_MS = 8_000
    public static let READ_TIMEOUT_MS = 10_000
    /// 파일 내려받기는 크고 느릴 수 있어 읽기 대기를 길게 둔다.
    public static let DOWNLOAD_READ_TIMEOUT_MS = 30_000
    /// 앱 전체에서 동시에 보내는 eTL JSON 요청 수.
    public static let MAX_CONCURRENT = 3
    static let gate = AsyncSemaphore(MAX_CONCURRENT)
    public static let MAX_DOWNLOAD: Int64 = 300 << 20
    static let MAX_JSON_BODY = 16 * 1024 * 1024
    static let MAX_ERROR_BODY = 64 * 1024
    static let AUTH_REJECTED = "eTL이 토큰을 거부했어요(401): 만료됐거나 올바르지 않아요"
    static let SESSION_ENDED = "학교 로그인 세션이 끝났어요. 앱 설정에서 다시 로그인해야 해요"
    private static let TOKEN_RE = KRegex("[\\u0021-\\u007e]+")
    private static let XSSI = KRegex("^\\s*while\\(1\\);")

    /// 리다이렉트를 따라가지 않고(3xx는 그대로 응답), 쿠키·캐시를 쓰지 않는 JSON 세션.
    static let jsonSession: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = TimeInterval(READ_TIMEOUT_MS) / 1000
        c.httpCookieStorage = nil
        c.httpShouldSetCookies = false
        c.urlCache = nil
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        c.httpMaximumConnectionsPerHost = MAX_CONCURRENT
        return URLSession(configuration: c, delegate: NoRedirectDelegate(), delegateQueue: nil)
    }()

    /// 같은 동시 요청 한도 안에서 [block]을 실행한다(게시판처럼 이 클라이언트 밖에서 eTL 호스트에 보내는 요청용).
    public static func gated<T>(_ block: () async throws -> T) async rethrows -> T {
        await gate.acquire()
        do {
            let r = try await block()
            await gate.release()
            return r
        } catch {
            await gate.release()
            throw error
        }
    }

    /// 오류 분류: 시간 초과면 "timeout", 그 밖은 "network".
    public static func ioKind(_ e: Error) -> String {
        if let u = e as? URLError, u.code == .timedOut { return "timeout" }
        return "network"
    }

    /// 메시지에 넣는 짧은 오류 이름(URL이나 본문을 담지 않는다).
    static func errorName(_ e: Error) -> String {
        if let u = e as? URLError { return u.code == .timedOut ? "SocketTimeoutException" : "URLError \(u.code.rawValue)" }
        return String(describing: type(of: e))
    }

    /// 401 본문이 "토큰 문제"가 아니라 "이 동작/자원에 대한 권한 없음"인지.
    /// eTL은 오류를 한국어로도 돌려주므로 두 언어를 모두 본다. 본문에 token/토큰이 들어 있으면 토큰 문제로 본다.
    public static func isPermissionDenied(_ lowerBody: String) -> Bool {
        let mentionsToken = lowerBody.contains("token") || lowerBody.contains("토큰")
        let mentionsDenied = lowerBody.contains("not authorized") || lowerBody.contains("권한")
        return mentionsDenied && !mentionsToken
    }

    /// eTL의 401 → 오류. 본문 앞 [MAX_ERROR_BODY]바이트로 "권한 없음"(`forbidden`)과 "토큰 문제"([EtlAuthException])를 나눈다.
    /// JSON 조회와 다운로드가 같은 상한·판정·문구를 쓴다(Android `rejectUnauthorized`).
    /// 서버 본문은 토큰·서명 URL을 반사할 수 있으므로 정해 둔 진단 문구만 사용한다.
    static func unauthorized(_ body: Data, _ path: String) -> EtlException {
        let text = String(decoding: body.prefix(MAX_ERROR_BODY), as: UTF8.self).lowercased()
        let hint = errorHint(text)
        if isPermissionDenied(text) { return EtlException("권한 없음(401): \(path)\(hint)", kind: "forbidden") }
        return EtlAuthException(AUTH_REJECTED + hint + " [\(path)]")
    }

    /// 서버가 반사한 임의의 본문을 모델·로그에 보내지 않고, 알려진 오류 종류만 안내한다.
    public static func errorHint(_ lowerBody: String) -> String {
        if isPermissionDenied(lowerBody) { return " — 서버 메시지: 사용자에게 이 동작을 수행할 권한이 없음" }
        if lowerBody.contains("token") || lowerBody.contains("토큰") { return " — 서버 메시지: 토큰 인증 실패" }
        return ""
    }

    private static func defaultPort(_ scheme: String) -> Int {
        switch scheme.lowercased() {
        case "https": return 443
        case "http": return 80
        default: return -1
        }
    }

    /// 스킴·호스트·포트가 같고 사용자 정보가 없는가.
    public static func sameOrigin(_ rawUrl: String, _ origin: String = BASE_URL) -> Bool {
        guard let url = URLComponents(string: rawUrl), let base = URLComponents(string: origin),
              let scheme = url.scheme, let baseScheme = base.scheme,
              let host = url.host, let baseHost = base.host, !host.isEmpty else { return false }
        if url.user != nil || url.password != nil { return false }
        return scheme.lowercased() == baseScheme.lowercased() && host.lowercased() == baseHost.lowercased() &&
            (url.port ?? defaultPort(scheme)) == (base.port ?? defaultPort(baseScheme))
    }

    /// [relative]를 [base] 기준으로 해석한 절대 URL(`URL(URL(base), relative)`).
    static func resolve(_ base: String, _ relative: String) -> String? {
        guard let b = URL(string: base), let u = URL(string: relative, relativeTo: b), u.absoluteURL.scheme != nil else { return nil }
        return u.absoluteURL.absoluteString
    }

    /// `while(1);` 접두어를 떼고 JSON으로 읽는다. 결과는 [JSONObject] 또는 [JSONArray]. 본문은 오류에 넣지 않는다.
    public static func parseBody(_ body: String, _ path: String) throws -> Any {
        let s = XSSI.replace(body, "").kTrim
        do {
            return s.hasPrefix("[") ? try JSONArray(s) : try JSONObject(s)
        } catch {
            throw EtlException("읽을 수 없는 eTL 응답: \(path)", kind: "parse")
        }
    }

    /// 쿼리를 뺀 경로.
    public static func pathOnly(_ url: String) -> String {
        if url.hasPrefix("/") { return url.substringBefore("?") }
        guard let c = URLComponents(string: url), c.scheme != nil else { return "?" }
        return c.percentEncodedPath
    }

    private static let LINK_PART = KRegex("\\s*<([^>]*)>(.*)")
    private static let REL_NEXT = KRegex("rel\\s*=\\s*\"?([^\";]*\\bnext\\b[^\";]*)\"?", .ignoreCase)

    /// Link 헤더에서 rel="next" 주소를 꺼낸다.
    public static func nextLink(_ header: String?) -> String? {
        guard let header, !header.isEmpty else { return nil }
        for part in header.split(separator: ",", omittingEmptySubsequences: false) {
            guard let m = LINK_PART.find(String(part)) else { continue }
            if REL_NEXT.containsMatchIn(m.groupValues[2]) { return m.groupValues[1] }
        }
        return nil
    }
}

/// 리다이렉트를 따라가지 않는다(3xx를 그대로 응답으로 받는다).
final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

/// 파일 내려받기 하나. 리다이렉트를 검사하고 교차 origin이면 Authorization을 뺀다. 크기 상한을 넘으면 중단한다.
final class DownloadDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let origin: String
    private let token: String
    private let cookie: Bool
    private let shownPath: String
    private let destination: URL
    private let maxBytes: Int64
    private let protocolClasses: [AnyClass]?

    private let lock = NSLock()
    private var redirects = 0
    private var failure: Error?
    private var bytes: Int64 = 0
    private var hasher = SHA256()
    private var handle: FileHandle?
    /// eTL이 401을 줬을 때 모으는 본문 앞부분(nil이면 401이 아님). 다 모이면 [EtlClient.unauthorized]로 판정한다.
    private var unauthorizedBody: Data?
    private var continuation: CheckedContinuation<EtlClient.Download, Error>?

    init(origin: String, token: String, cookie: Bool = false, shownPath: String, destination: URL, maxBytes: Int64, protocolClasses: [AnyClass]? = nil) {
        self.origin = origin
        self.token = token
        self.cookie = cookie
        self.shownPath = shownPath
        self.destination = destination
        self.maxBytes = maxBytes
        self.protocolClasses = protocolClasses
    }

    func run(_ request: URLRequest) async throws -> EtlClient.Download {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = TimeInterval(EtlClient.DOWNLOAD_READ_TIMEOUT_MS) / 1000
        c.httpCookieStorage = nil
        c.httpShouldSetCookies = false
        c.urlCache = nil
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        if let protocolClasses { c.protocolClasses = protocolClasses }
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: c, delegate: self, delegateQueue: queue)
        defer { session.finishTasksAndInvalidate() }
        let task = session.dataTask(with: request)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<EtlClient.Download, Error>) in
                lock.withLock { continuation = cont }
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    private func fail(_ e: Error, _ task: URLSessionTask) {
        lock.withLock { if failure == nil { failure = e } }
        task.cancel()
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        redirects += 1
        if redirects > EtlClient.MAX_REDIRECTS {
            fail(EtlException("리다이렉트가 너무 많아요: \(shownPath)"), task)
            completionHandler(nil)
            return
        }
        guard let next = request.url, next.scheme?.lowercased() == "https",
              let comps = URLComponents(url: next, resolvingAgainstBaseURL: true), comps.user == nil, comps.password == nil else {
            fail(EtlException("안전하지 않은 리다이렉트를 거부했어요: \(shownPath)"), task)
            completionHandler(nil)
            return
        }
        // 고려대: 로그인 관문으로 가면 받은 로그인 화면을 파일로 저장하지 않고 세션 끝으로 본다.
        if cookie && KoreaCanvas.isLoginRedirect(next.absoluteString, from: response.url?.absoluteString ?? origin) {
            fail(EtlAuthException(EtlClient.SESSION_ENDED), task)
            completionHandler(nil)
            return
        }
        var r = request
        // 토큰·세션 쿠키는 eTL origin에만. 서명된 스토리지 URL로 가면 둘 다 뺀다.
        r.setValue(nil, forHTTPHeaderField: "Authorization")
        r.setValue(nil, forHTTPHeaderField: "Cookie")
        if let auth = EtlClient.authHeader(token, cookie: cookie, url: next.absoluteString, origin: origin) {
            r.setValue(auth.value, forHTTPHeaderField: auth.name)
        }
        r.httpShouldHandleCookies = false
        completionHandler(r)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let http = response as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        let onEtl = response.url.map { EtlClient.sameOrigin($0.absoluteString, origin) } ?? false
        if (300...399).contains(code) {
            fail(EtlException("리다이렉트 위치가 없어요: \(shownPath)"), dataTask)
            completionHandler(.cancel)
            return
        }
        if code == 401 && onEtl {
            // 바로 끊지 않고 본문 앞부분을 받아 "권한 없음"(파일 탭 숨김 등)과 "토큰 문제"를 나눈다. 파일은 만들지 않는다.
            unauthorizedBody = Data()
            completionHandler(.allow)
            return
        }
        if !(200...299).contains(code) {
            fail(EtlException("다운로드 실패(\(code)): \(shownPath)", kind: "http-\(code)"), dataTask)
            completionHandler(.cancel)
            return
        }
        do {
            try FileManager.default.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
            FileManager.default.createFile(atPath: destination.path, contents: nil)
            handle = try FileHandle(forWritingTo: destination)
            try handle?.truncate(atOffset: 0)
            completionHandler(.allow)
        } catch {
            fail(EtlException("다운로드 실패: \(shownPath) (\(EtlClient.errorName(error)))", kind: "network"), dataTask)
            completionHandler(.cancel)
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        if lock.withLock({ failure != nil }) { return }
        if var body = unauthorizedBody {
            body.append(data.prefix(EtlClient.MAX_ERROR_BODY - body.count))
            unauthorizedBody = body
            if body.count >= EtlClient.MAX_ERROR_BODY { fail(EtlClient.unauthorized(body, shownPath), dataTask) }
            return
        }
        bytes += Int64(data.count)
        if bytes > maxBytes {
            fail(EtlException("파일이 \(maxBytes >> 20)MB보다 커요: \(shownPath)"), dataTask)
            return
        }
        hasher.update(data: data)
        do {
            try handle?.write(contentsOf: data)
        } catch {
            fail(EtlException("다운로드 실패: \(shownPath) (\(EtlClient.errorName(error)))", kind: "network"), dataTask)
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        try? handle?.close()
        handle = nil
        let (cont, stored) = lock.withLock { () -> (CheckedContinuation<EtlClient.Download, Error>?, Error?) in
            let c = continuation
            continuation = nil
            return (c, failure)
        }
        guard let cont else { return }
        if stored == nil, let body = unauthorizedBody {
            if (error as? URLError)?.code == .cancelled {
                cont.resume(throwing: CancellationError())
            } else {
                // 본문을 읽다 끊겼으면 받은 만큼으로 판정한다.
                cont.resume(throwing: EtlClient.unauthorized(body, shownPath))
            }
        } else if let stored {
            cont.resume(throwing: stored)
        } else if let error {
            if (error as? URLError)?.code == .cancelled {
                cont.resume(throwing: CancellationError())
            } else {
                cont.resume(throwing: EtlException("다운로드 실패: \(shownPath) (\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error)))
            }
        } else {
            let hex = hasher.finalize().map { String(format: "%02x", $0) }.joined()
            cont.resume(returning: EtlClient.Download(bytes: bytes, sha256: hex))
        }
    }
}

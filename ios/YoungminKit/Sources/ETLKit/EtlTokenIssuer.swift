import Foundation
import os

private let issuerLog = Logger(subsystem: "io.github.manig235.youngmini", category: "etl-login")

/// 앱 안 로그인 화면에서 사용자가 방금 로그인한 eTL 세션으로 액세스 토큰 하나를 만든다(Kotlin `etl/EtlTokenIssuer`).
///
/// 앱이 eTL에 보내는 쓰기 요청은 이 [create]의 토큰 만들기 하나뿐이고(CLAUDE.md 보안 규칙 "예외 둘"),
/// 주소는 고정이다(API 경로, 404면 웹 설정 경로). 세션 쿠키는 인자로만 받아 이 요청에만 쓰고 저장하지 않는다. 리다이렉트는 따라가지 않는다.
/// 쿠키·CSRF 값·토큰·응답 본문은 결과의 오류 문구나 로그에 넣지 않는다.
public final class EtlTokenIssuer: @unchecked Sendable {

    public enum Result: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
        /// 만든 토큰. 메모리에만 두고 곧바로 확인·저장한다. [route]는 로그용 경로 분류(`api`/`profile`).
        case issued(token: String, route: String)
        /// 세션이 아직 로그인 상태가 아니다(로그인 중간 단계). 조용히 기다린다. [code]는 로그용.
        case notLoggedIn(code: Int)
        /// 토큰을 만들지 못했다. [code]는 HTTP 상태, 네트워크 오류면 -1, 요청 전에 멈췄으면 0.
        case failed(code: Int, message: String, suggestPaste: Bool, route: String)

        /// 토큰은 문자열로 바꿀 때도 보이지 않는다.
        public var description: String {
            switch self {
            case .issued(_, let route): return "issued(***, \(route))"
            case .notLoggedIn(let code): return "notLoggedIn(\(code))"
            case .failed(let code, _, let paste, let route): return "failed(\(code), paste=\(paste), \(route))"
            }
        }
        public var debugDescription: String { description }
    }

    let session: URLSession

    /// [session]은 테스트용. 기본은 리다이렉트를 따라가지 않고 쿠키·캐시를 쓰지 않는 세션.
    public init(session: URLSession? = nil) {
        self.session = session ?? EtlTokenIssuer.makeSession()
    }

    /// 리다이렉트를 따라가지 않고(3xx를 그대로 응답으로) 쿠키 저장소·캐시를 쓰지 않는 세션. [protocolClasses]는 테스트용.
    static func makeSession(protocolClasses: [AnyClass]? = nil) -> URLSession {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = TimeInterval(EtlClient.READ_TIMEOUT_MS) / 1000
        c.httpCookieStorage = nil
        c.httpShouldSetCookies = false
        c.httpCookieAcceptPolicy = .never
        c.urlCache = nil
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        if let protocolClasses { c.protocolClasses = protocolClasses }
        return URLSession(configuration: c, delegate: NoRedirectDelegate(), delegateQueue: nil)
    }

    /// 세션이 로그인 상태인지 `users/self`로 확인한다(토큰 없이 세션 쿠키만, GET).
    /// - Returns: 로그인 상태면 nil, 아니면 `.notLoggedIn`(네트워크 오류면 `.failed`)
    public func checkSession(cookies: [HTTPCookie]) async -> Result? {
        let r: Resp
        do {
            r = try await send(EtlLoginLogic.SELF_URL, "GET", cookies: cookies, csrf: nil, form: nil)
        } catch {
            return .failed(code: -1, message: EtlLoginLogic.issueErrorMessage(-1), suggestPaste: false, route: "session")
        }
        return r.code == 200 && EtlLoginLogic.isSelf(r.body) ? nil : .notLoggedIn(code: r.code)
    }

    /// 토큰을 하나 만든다. [checkSession]으로 로그인 상태를 확인한 뒤에만 부른다.
    /// [purpose]는 eTL 설정의 토큰 목록에 보일 이름([EtlLoginLogic.tokenPurpose]).
    ///
    /// 먼저 Canvas API(`/api/v1/users/self/tokens`)로 보내고, 그 경로가 없는 Canvas(서울대 eTL, 404 — 아무것도 만들어지지 않음)면
    /// eTL 웹 설정의 "새 액세스 토큰" 버튼이 쓰는 `/profile/tokens`로 한 번 보낸다. 둘 다 고정 주소이고 같은 일(토큰 하나 만들기)이다.
    /// 그 밖의 실패에는 다시 보내지 않는다.
    public func create(cookies: [HTTPCookie], purpose: String) async -> Result {
        guard let csrf = EtlLoginLogic.csrfToken(EtlLoginLogic.cookieHeader(cookies, for: EtlLoginLogic.TOKENS_URL)) else {
            return .failed(code: 0, message: EtlLoginLogic.issueErrorMessage(0), suggestPaste: false, route: "no-csrf")
        }
        let api = await post(EtlLoginLogic.TOKENS_URL, cookies, csrf, EtlLoginLogic.tokenForm(purpose), "api")
        guard case .failed(404, _, _, _) = api else { return api }
        return await post(EtlLoginLogic.PROFILE_TOKENS_URL, cookies, csrf, EtlLoginLogic.profileTokenForm(purpose), "profile")
    }

    private func post(_ url: String, _ cookies: [HTTPCookie], _ csrf: String, _ form: String, _ route: String) async -> Result {
        let r: Resp
        do {
            r = try await send(url, "POST", cookies: cookies, csrf: csrf, form: form)
        } catch {
            return .failed(code: -1, message: EtlLoginLogic.issueErrorMessage(-1), suggestPaste: false, route: route)
        }
        guard (200...299).contains(r.code) else {
            return .failed(code: r.code, message: EtlLoginLogic.issueErrorMessage(r.code),
                           suggestPaste: EtlLoginLogic.suggestsPaste(r.code), route: route)
        }
        guard let token = EtlLoginLogic.parseIssuedToken(r.body) else {
            return .failed(code: r.code, message: EtlLoginLogic.issueErrorMessage(0), suggestPaste: false, route: route + "-parse")
        }
        return .issued(token: token, route: route)
    }

    struct Resp {
        let code: Int
        let body: String
    }

    /// 고정 주소 세 개(세션 확인 GET, 토큰 만들기 POST 둘)에만 보낸다. 혹시 호출 경로가 바뀌어도 eTL 밖으로 쿠키를 보내지 않는다.
    func send(_ url: String, _ method: String, cookies: [HTTPCookie], csrf: String?, form: String?) async throws -> Resp {
        let posts: Set<String> = [EtlLoginLogic.TOKENS_URL, EtlLoginLogic.PROFILE_TOKENS_URL]
        switch method {
        case "GET": guard url == EtlLoginLogic.SELF_URL else { throw EtlException("unexpected get", kind: "login-url") }
        case "POST": guard posts.contains(url) else { throw EtlException("unexpected post", kind: "login-url") }
        default: throw EtlException("unexpected method", kind: "login-url")
        }
        // 가상 eTL에서는 서울대 로그인·토큰 발급을 하지 않는다.
        if StudyDataProfile.isDemo { throw EtlException("가상 eTL에서는 서울대 로그인을 쓰지 않아요", kind: "fake-unsupported") }
        if School.current.moodle != nil { throw EtlException(EtlClient.LMS_ONLY, kind: "fake-unsupported") }
        guard let u = URL(string: url), EtlClient.sameOrigin(url, EtlLoginLogic.ORIGIN) else {
            throw EtlException("unexpected url", kind: "login-url")
        }
        var req = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(EtlClient.READ_TIMEOUT_MS) / 1000)
        req.httpMethod = method
        req.httpShouldHandleCookies = false
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        let cookie = EtlLoginLogic.cookieHeader(cookies, for: url)
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        if let csrf {
            req.setValue(csrf, forHTTPHeaderField: "X-CSRF-Token")
            req.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
        }
        if let form {
            req.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(form.utf8)
        }
        let request = req
        let session = self.session
        let shown = EtlLoginLogic.logUrl(url)
        return try await EtlClient.gated {
            let (bytes, resp) = try await session.bytes(for: request)
            var data = Data()
            for try await b in bytes {
                data.append(b)
                if data.count >= EtlTokenIssuer.MAX_BODY { break }
            }
            bytes.task.cancel()
            guard let http = resp as? HTTPURLResponse else { throw EtlException("no http response", kind: "network") }
            // 리다이렉트를 따라가지 않으므로 응답 주소는 보낸 주소와 같아야 한다. 다르면(따라간 것) 본문을 쓰지 않는다.
            if let landed = http.url?.absoluteString, landed != url {
                issuerLog.notice("\(method, privacy: .public) \(shown, privacy: .public) -> moved")
                return Resp(code: 399, body: "")
            }
            issuerLog.notice("\(method, privacy: .public) \(shown, privacy: .public) -> \(http.statusCode)")
            return Resp(code: http.statusCode, body: String(decoding: data, as: UTF8.self))
        }
    }

    static let MAX_BODY = 256 * 1024
}

/// eTL 토큰을 **실제로 접속해 확인**(`GET /api/v1/users/self`, Bearer)하고, 맞으면 Keychain에 저장한다(Kotlin `etl/EtlTokenCheck`).
/// 첫 실행 안내·설정의 붙여넣기와 "서울대 로그인으로 연결"이 같이 쓴다. 토큰 원문은 결과·오류 문구·로그에 넣지 않는다.
public enum EtlTokenCheck {

    public enum Result: Equatable, Sendable {
        /// 저장됨. [name]은 표시용 이름(없으면 nil).
        case saved(name: String?)
        case error(String)
    }

    public static let BAD_FORMAT = "토큰 모양이 아니에요. 공백 없이 그대로 붙여넣어 주세요"

    /// [session]은 테스트용(기본은 `EtlClient`의 공용 세션).
    public static func verifyAndSave(_ raw: String, tokens: TokenStore, session: URLSession? = nil) async -> Result {
        let token = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard isPlausibleEtlToken(token) else { return .error(BAD_FORMAT) }
        do {
            let me = try await EtlClient(token, session: session).getObject("/api/v1/users/self")
            let name = displayName(me.str("name") ?? me.str("short_name"))
            do {
                try tokens.save(token)
                return .saved(name: name)
            } catch let e as EtlException {
                return .error(e.message)
            }
        } catch is EtlAuthException {
            let school = School.current
            return .error(school.moodle != nil ? "\(school.lmsName)이 로그인을 받아주지 않았어요. 다시 로그인해 주세요" : "eTL이 이 토큰을 받아주지 않았어요. 다시 만들어서 붙여넣어 주세요")
        } catch is EtlException {
            return .error("\(School.current.lmsName)에 연결하지 못했어요. 네트워크를 확인하고 다시 시도해 주세요")
        } catch {
            return .error("확인하지 못했어요(\(type(of: error)))")
        }
    }

    /// eTL 토큰으로 쓸 수 있는 모양인가(공백 없는 ASCII 8자 이상, Kotlin `OnboardingLogic.isPlausibleEtlToken`).
    public static func isPlausibleEtlToken(_ raw: String) -> Bool {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.unicodeScalars.count >= 8 && t.unicodeScalars.allSatisfy { (0x21...0x7E).contains($0.value) }
    }

    /// "홍길동(2021-12345)" → "홍길동". 비면 nil(Kotlin `OnboardingLogic.displayName`).
    public static func displayName(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let name = (raw.split(separator: "(", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? raw)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty || name == "null" ? nil : name
    }
}

import Foundation
import Testing
@testable import ETLKit

/// "서울대 로그인으로 연결"의 순수 규칙(Kotlin `EtlLoginLogicTest`와 같은 사례) + 쿠키 고르기.
@Suite struct EtlLoginLogicTests {
    typealias Nav = EtlLoginLogic.Nav

    @Test func fixedEndpointsAreHttpsOnEtlHost() {
        for u in [EtlLoginLogic.START_URL, EtlLoginLogic.SELF_URL, EtlLoginLogic.TOKENS_URL, EtlLoginLogic.PROFILE_TOKENS_URL] {
            let c = URLComponents(string: u)!
            #expect(c.scheme == "https")
            #expect(c.host == "myetl.snu.ac.kr")
            #expect(c.query == nil)
        }
        #expect(URLComponents(string: EtlLoginLogic.TOKENS_URL)!.path == "/api/v1/users/self/tokens")
        #expect(EtlLoginLogic.PROFILE_TOKENS_URL == "https://myetl.snu.ac.kr/profile/tokens")
    }

    /// 로그인 화면의 이동 규칙 표.
    @Test func navigationPolicyTable() {
        let table: [(String, Nav)] = [
            ("https://myetl.snu.ac.kr/login", .load),
            ("https://etl.snu.ac.kr/xn-sso/gw.php?a=1", .load),
            ("https://nsso.snu.ac.kr/sso/usr/snu/mfa/login/view", .load),
            ("HTTPS://NSSO.SNU.AC.KR/x", .load),
            ("https://snu.ac.kr/", .load),
            // 서울대 밖 https(도움말 등)는 브라우저로.
            ("https://snu.gov-dooray.com/share/pages/x", .browser),
            ("https://evilsnu.ac.kr/", .browser),
            ("https://snu.ac.kr.evil.com/", .browser),
            ("https://apps.apple.com/kr/app/id1", .browser),
            // 사용자 정보가 든 주소, http, 로컬 스킴은 막는다.
            ("https://user:pw@nsso.snu.ac.kr/", .block),
            ("http://devnsso.snu.ac.kr/sso/common/koNotice.jsp", .block),
            ("http://myetl.snu.ac.kr/", .block),
            ("file:///private/var/mobile/x", .block),
            ("content://kr.snu.etlassistant.phase0.files/x", .block),
            ("javascript:alert(1)", .block),
            ("JavaScript:alert(1)", .block),
            ("data:text/html,hi", .block),
            ("blob:https://myetl.snu.ac.kr/abc", .block),
            ("about:blank", .block),
            ("ws://myetl.snu.ac.kr/", .block),
            ("", .block),
            ("noscheme", .block),
            ("1abc://x", .block),
            // 인증 앱 호출은 다른 앱으로.
            ("passnismartloginapp://slnapp/qrlogin?data=abc", .externalApp),
            ("intent://x#Intent;scheme=passni;package=com.example;end", .externalApp),
        ]
        for (url, want) in table {
            #expect(EtlLoginLogic.navigation(url) == want, "\(url)")
        }
    }

    @Test func snuHostMatchesOnlyTheDomainAndSubdomains() {
        #expect(EtlLoginLogic.isSnuHost("snu.ac.kr"))
        #expect(EtlLoginLogic.isSnuHost("myetl.snu.ac.kr"))
        #expect(EtlLoginLogic.isSnuHost("myetl.snu.ac.kr."))
        #expect(EtlLoginLogic.isSnuHost("NSSO.SNU.AC.KR"))
        #expect(!EtlLoginLogic.isSnuHost("notsnu.ac.kr"))
        #expect(!EtlLoginLogic.isSnuHost("snu.ac.kr.example.com"))
    }

    @Test func loggedInCandidateIsEtlPageOutsideLoginSteps() {
        #expect(EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/"))
        #expect(EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr"))
        #expect(EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/?login_success=1"))
        #expect(EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/courses/123"))
        #expect(EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/loginx")) // /login으로 시작하지만 다른 경로
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/login"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/login/canvas"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/learningx/login?x=1"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/logout"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr/passni/sso/spLogin.php"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://etl.snu.ac.kr/"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("http://myetl.snu.ac.kr/"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://myetl.snu.ac.kr:8443/"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("https://a:b@myetl.snu.ac.kr/"))
        #expect(!EtlLoginLogic.isLoggedInCandidate("about:blank"))
        #expect(!EtlLoginLogic.isLoggedInCandidate(nil))
    }

    @Test func csrfTokenIsUrlDecodedCookieValueWithoutPlusToSpace() {
        let header = "log_session_id=abc; _csrf_token=AbC%2Bd%2Fe%3D%3D+x; _normandy_session=zzz"
        #expect(EtlLoginLogic.csrfToken(header) == "AbC+d/e==+x")
        #expect(EtlLoginLogic.cookieValue(header, "log_session_id") == "abc")
        #expect(EtlLoginLogic.csrfToken("a=1; b=2") == nil)
        #expect(EtlLoginLogic.csrfToken(nil) == nil)
        #expect(EtlLoginLogic.csrfToken("_csrf_token=") == nil)
        #expect(EtlLoginLogic.csrfToken("_csrf_token=%ZZ") == nil) // 잘못된 인코딩
        #expect(EtlLoginLogic.csrfToken("_csrf_token=a%0Ab") == nil) // 제어문자는 헤더에 넣지 않는다
        #expect(EtlLoginLogic.csrfToken("_csrf_token=%EC%98%81") == nil) // ASCII 밖
        // 이름이 접두어로만 같은 쿠키는 고르지 않는다.
        #expect(EtlLoginLogic.csrfToken("x_csrf_token=fake; _csrf_token=real") == "real")
    }

    @Test func percentDecodeHandlesUtf8AndRejectsBrokenEscapes() {
        #expect(EtlLoginLogic.percentDecode("%EC%98%81%EB%AF%BC%EC%9D%B4") == "영민이")
        #expect(EtlLoginLogic.percentDecode("a+b") == "a+b")
        #expect(EtlLoginLogic.percentDecode("abc%2") == nil)
        #expect(EtlLoginLogic.percentDecode("%-1") == nil)
    }

    @Test func tokenPurposeNamesDevice() {
        #expect(EtlLoginLogic.tokenPurpose("iPhone17,1") == "영민이 (iPhone17,1)")
        #expect(EtlLoginLogic.tokenPurpose(nil) == "영민이 (iOS)")
        #expect(EtlLoginLogic.tokenPurpose("  \u{0000} ") == "영민이 (iOS)")
        #expect(EtlLoginLogic.tokenPurpose(nil, fallback: "iPad") == "영민이 (iPad)")
        #expect(EtlLoginLogic.tokenPurpose(" Pixel\t9   Pro\n") == "영민이 (Pixel 9 Pro)")
        #expect(EtlLoginLogic.tokenPurpose("a\u{200B}b") == "영민이 (ab)") // 형식 문자 제거
        #expect(EtlLoginLogic.tokenPurpose(String(repeating: "x", count: 100)).count <= "영민이 ()".count + 40)
    }

    @Test func tokenFormIsUrlEncodedPurposeOnly() {
        let form = EtlLoginLogic.tokenForm("영민이 (iPhone17,1)")
        #expect(form.hasPrefix("token%5Bpurpose%5D="))
        #expect(!form.contains("expires"))
        let value = String(form.split(separator: "=", maxSplits: 1)[1])
        #expect(!value.contains("&"))
        #expect(value.replacingOccurrences(of: "+", with: " ").removingPercentEncoding == "영민이 (iPhone17,1)")
        let profile = EtlLoginLogic.profileTokenForm("영민이 (iPhone17,1)")
        #expect(profile.hasPrefix("access_token%5Bpurpose%5D="))
        #expect(profile.hasSuffix(String(value)))
    }

    @Test func parseIssuedTokenTakesFullTokenNotVisibleOne() {
        let full = "1234~" + String(repeating: "a", count: 64)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"id":5,"purpose":"영민이","token":"\#(full)","visible_token":"1234~aaaa"}"#) == full)
        #expect(EtlLoginLogic.parseIssuedToken(#"while(1);{"token":"\#(full)"}"#) == full)
        // 만든 뒤 다시 조회하면 축약본만 온다.
        #expect(EtlLoginLogic.parseIssuedToken(#"{"id":5,"visible_token":"1234~aaaa..."}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"id":5,"visible_token":"1234~aaaa"}"#) == nil) // 짧으면 축약본으로 본다
        // 옛 Canvas 웹 경로(/profile/tokens)는 만들 때만 visible_token에 전체 값을 준다.
        #expect(EtlLoginLogic.parseIssuedToken(#"{"id":5,"app_name":null,"visible_token":"\#(full)"}"#) == full)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"access_token":{"id":5,"visible_token":"\#(full)"}}"#) == full)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":null,"full_token":"\#(full)","visible_token":"1234~aaaa..."}"#) == full)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":"1234~aaaa…"}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":"1234~aaaa...xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"visible_token":"1234~aaaa****************************"}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":"1234~aaaa","visible_token":"1234~aaaa"}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":"has space inside token value that is long enough"}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken(#"{"token":null}"#) == nil)
        #expect(EtlLoginLogic.parseIssuedToken("<html>login</html>") == nil)
        #expect(EtlLoginLogic.parseIssuedToken("") == nil)
        #expect(EtlLoginLogic.parseIssuedToken(nil) == nil)
    }

    @Test func cookieNamesHaveNoValues() {
        #expect(EtlLoginLogic.cookieNames("a=1; _csrf_token=x%2B; _normandy_session=secret") == ["a", "_csrf_token", "_normandy_session"])
        #expect(EtlLoginLogic.cookieNames(nil) == [])
        #expect(!EtlLoginLogic.cookieNames("s=secret-value").joined().contains("secret"))
    }

    @Test func selfResponseNeedsUserId() {
        #expect(EtlLoginLogic.isSelf(#"while(1);{"id":42,"name":"홍길동"}"#))
        #expect(!EtlLoginLogic.isSelf(#"{"errors":[{"message":"user authorization required"}]}"#))
        #expect(!EtlLoginLogic.isSelf("<html></html>"))
        #expect(!EtlLoginLogic.isSelf(nil))
    }

    @Test func issueErrorsAreKoreanAndBlockedSuggestsPaste() {
        #expect(EtlLoginLogic.issueErrorMessage(401) == EtlLoginLogic.BLOCKED)
        #expect(EtlLoginLogic.issueErrorMessage(403) == EtlLoginLogic.BLOCKED)
        #expect(EtlLoginLogic.BLOCKED.hasPrefix("eTL에서 토큰 발급이 막혀 있어요"))
        #expect(EtlLoginLogic.suggestsPaste(403))
        #expect(!EtlLoginLogic.suggestsPaste(500))
        #expect(!EtlLoginLogic.suggestsPaste(-1))
        #expect(EtlLoginLogic.issueErrorMessage(302).contains("다시 로그인"))
        #expect(EtlLoginLogic.issueErrorMessage(-1).contains("네트워크"))
        for code in [-1, 0, 302, 401, 403, 422, 500] {
            let m = EtlLoginLogic.issueErrorMessage(code)
            for jargon in ["CSRF", "POST", "WebView", "HTTP"] { #expect(!m.contains(jargon), "\(m)") }
        }
    }

    @Test func browserFallbackOnlyHttps() {
        let ok = "intent://scan#Intent;scheme=passni;package=com.example.app;S.browser_fallback_url=https%3A%2F%2Fnsso.snu.ac.kr%2Fhelp;end"
        #expect(EtlLoginLogic.browserFallbackUrl(ok) == "https://nsso.snu.ac.kr/help")
        let http = "intent://scan#Intent;scheme=passni;S.browser_fallback_url=http%3A%2F%2Fexample.com;end"
        #expect(EtlLoginLogic.browserFallbackUrl(http) == nil)
        let js = "intent://scan#Intent;scheme=passni;S.browser_fallback_url=javascript%3Aalert(1);end"
        #expect(EtlLoginLogic.browserFallbackUrl(js) == nil)
        #expect(EtlLoginLogic.browserFallbackUrl("passnismartloginapp://slnapp/qrlogin?data=x") == nil)
        #expect(EtlLoginLogic.browserFallbackUrl("intent://scan#Intent;scheme=passni;end") == nil)
    }

    @Test func logUrlDropsQueryFragmentAndUserInfo() {
        #expect(EtlLoginLogic.logUrl("https://etl.snu.ac.kr/xn-sso/gw.php?callback_url=https%3A%2F%2Fmyetl&code=secret#frag") ==
                "https://etl.snu.ac.kr/xn-sso/gw.php")
        #expect(EtlLoginLogic.logUrl("https://u:p@nsso.snu.ac.kr/x") == "https://nsso.snu.ac.kr/x")
        #expect(EtlLoginLogic.logUrl("passnismartloginapp:opaque-data") == "passnismartloginapp:…")
        #expect(EtlLoginLogic.logUrl(nil) == "(null)")
    }

    @Test func cookieDomainAndPathRules() {
        #expect(EtlLoginLogic.domainMatches("myetl.snu.ac.kr", "myetl.snu.ac.kr"))
        #expect(EtlLoginLogic.domainMatches("myetl.snu.ac.kr", "MYETL.snu.ac.kr"))
        #expect(EtlLoginLogic.domainMatches("myetl.snu.ac.kr", ".snu.ac.kr"))
        #expect(EtlLoginLogic.domainMatches("myetl.snu.ac.kr", ".myetl.snu.ac.kr"))
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", "snu.ac.kr")) // 점 없는 도메인은 그 호스트에만
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", "nsso.snu.ac.kr"))
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", ".nsso.snu.ac.kr"))
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", ".ac.kr.evil.example"))
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", "."))
        #expect(!EtlLoginLogic.domainMatches("myetl.snu.ac.kr", ""))
        #expect(EtlLoginLogic.pathMatches("/api/v1/users/self", "/"))
        #expect(EtlLoginLogic.pathMatches("/api/v1/users/self", "/api"))
        #expect(EtlLoginLogic.pathMatches("/api/v1/users/self", "/api/"))
        #expect(EtlLoginLogic.pathMatches("/api/v1/users/self", ""))
        #expect(!EtlLoginLogic.pathMatches("/api/v1/users/self", "/ap"))
        #expect(!EtlLoginLogic.pathMatches("/api/v1/users/self", "/profile"))
    }

    @Test func cookieHeaderPicksOnlyCookiesForTheEtlUrl() {
        let past = Date(timeIntervalSince1970: 1_000_000)
        let cookies = [
            loginCookie("_normandy_session", "sess", domain: "myetl.snu.ac.kr"),
            loginCookie("_csrf_token", "AbC%2Bd", domain: "myetl.snu.ac.kr"),
            loginCookie("pni_token", "p", domain: ".snu.ac.kr"),
            loginCookie("profile_only", "q", domain: "myetl.snu.ac.kr", path: "/profile"),
            loginCookie("sso_only", "s", domain: "nsso.snu.ac.kr"),
            loginCookie("evil", "e", domain: "evil.example"),
            loginCookie("old", "o", domain: "myetl.snu.ac.kr", expires: past),
        ].compactMap { $0 }
        #expect(cookies.count >= 6)
        let api = EtlLoginLogic.cookieHeader(cookies, for: EtlLoginLogic.SELF_URL)
        #expect(api == "_normandy_session=sess; _csrf_token=AbC%2Bd; pni_token=p")
        let profile = EtlLoginLogic.cookieHeader(cookies, for: EtlLoginLogic.PROFILE_TOKENS_URL)
        #expect(profile == "profile_only=q; _normandy_session=sess; _csrf_token=AbC%2Bd; pni_token=p") // 긴 경로 먼저
        #expect(EtlLoginLogic.cookieHeader(cookies, for: "https://evil.example/").contains("evil=e"))
        #expect(!EtlLoginLogic.cookieHeader(cookies, for: "https://evil.example/").contains("sess"))
        // Secure 쿠키는 http 요청에 붙이지 않는다.
        #expect(EtlLoginLogic.cookieHeader(cookies, for: "http://myetl.snu.ac.kr/api/v1/users/self") == "")
        #expect(EtlLoginLogic.cookieHeader([], for: EtlLoginLogic.SELF_URL) == "")
    }
}

/// 시험용 쿠키. 만들지 못하면(예: 이미 만료된 것을 거절) nil이라 목록에서 빠진다.
func loginCookie(_ name: String, _ value: String, domain: String, path: String = "/", secure: Bool = true, expires: Date? = nil) -> HTTPCookie? {
    var p: [HTTPCookiePropertyKey: Any] = [.name: name, .value: value, .domain: domain, .path: path]
    if secure { p[.secure] = "TRUE" }
    if let expires { p[.expires] = expires }
    return HTTPCookie(properties: p)
}

/// 토큰 만들기 요청(URLProtocol로 흉내 낸 eTL). 실제 네트워크는 쓰지 않는다.
@Suite(.serialized) struct EtlTokenIssuerTests {
    static let full = "1234~" + String(repeating: "Z", count: 64)

    let session = EtlTokenIssuer.makeSession(protocolClasses: [EtlLoginStub.self])
    var issuer: EtlTokenIssuer { EtlTokenIssuer(session: session) }

    /// 로그인 화면에 남은 쿠키(서울대 SSO 것 포함).
    let cookies = [
        loginCookie("_normandy_session", "sess", domain: "myetl.snu.ac.kr"),
        loginCookie("_csrf_token", "AbC%2Bd%2Fe%3D%3D", domain: "myetl.snu.ac.kr"),
        loginCookie("pni_token", "p", domain: ".snu.ac.kr"),
        loginCookie("sso_session", "nsso-secret", domain: "nsso.snu.ac.kr"),
        loginCookie("tracker", "t", domain: "evil.example"),
    ].compactMap { $0 }

    @Test func apiRouteIssuesWithOneRequest() async {
        EtlLoginStub.reset { s in
            s.url == EtlLoginLogic.TOKENS_URL ? .respond(200, #"{"id":9,"purpose":"영민이","token":"\#(EtlTokenIssuerTests.full)"}"#) : .respond(500, "")
        }
        let r = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        #expect(r == .issued(token: Self.full, route: "api"))
        #expect(!r.description.contains(Self.full))
        let seen = EtlLoginStub.requests
        #expect(seen.map(\.url) == [EtlLoginLogic.TOKENS_URL])
        guard seen.count == 1 else { return } // 아래 색인이 프로세스를 멈추지 않게
        #expect(seen[0].method == "POST")
        #expect(seen[0].body == EtlLoginLogic.tokenForm("영민이 (iPhone17,1)"))
        #expect(seen[0].contentType == "application/x-www-form-urlencoded; charset=UTF-8")
        #expect(seen[0].csrf == "AbC+d/e==")
        #expect(seen[0].cookie == "_normandy_session=sess; _csrf_token=AbC%2Bd%2Fe%3D%3D; pni_token=p")
        #expect(seen[0].authorization == nil)
    }

    @Test func api404FallsBackToProfileRouteOnce() async {
        EtlLoginStub.reset { s in
            switch s.url {
            case EtlLoginLogic.TOKENS_URL: return .respond(404, #"{"errors":[{"message":"The specified resource does not exist."}]}"#)
            case EtlLoginLogic.PROFILE_TOKENS_URL: return .respond(200, #"{"id":5,"app_name":null,"visible_token":"\#(EtlTokenIssuerTests.full)"}"#)
            default: return .respond(500, "")
            }
        }
        let r = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        #expect(r == .issued(token: Self.full, route: "profile"))
        let seen = EtlLoginStub.requests
        #expect(seen.map(\.url) == [EtlLoginLogic.TOKENS_URL, EtlLoginLogic.PROFILE_TOKENS_URL])
        guard seen.count == 2 else { return }
        #expect(seen.allSatisfy { $0.method == "POST" && $0.csrf == "AbC+d/e==" && $0.authorization == nil })
        #expect(seen[1].body == EtlLoginLogic.profileTokenForm("영민이 (iPhone17,1)"))
        // 서울대 SSO·다른 사이트 쿠키는 eTL 요청에 붙이지 않는다.
        #expect(seen.allSatisfy { !($0.cookie ?? "").contains("nsso-secret") && !($0.cookie ?? "").contains("tracker") })
        #expect(seen.allSatisfy { URL(string: $0.url)?.host == "myetl.snu.ac.kr" })
    }

    @Test func abbreviatedVisibleTokenIsRejected() async {
        EtlLoginStub.reset { s in
            s.url == EtlLoginLogic.TOKENS_URL ? .respond(404, "") : .respond(200, #"{"id":5,"visible_token":"1234~ZZZZ..."}"#)
        }
        let r = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        #expect(r == .failed(code: 200, message: EtlLoginLogic.issueErrorMessage(0), suggestPaste: false, route: "profile-parse"))
        #expect(EtlLoginStub.requests.count == 2)
    }

    @Test func blockedIssueSuggestsPasteAndDoesNotRetry() async {
        EtlLoginStub.reset { _ in .respond(403, #"{"status":"unauthorized"}"#) }
        let r = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        #expect(r == .failed(code: 403, message: EtlLoginLogic.BLOCKED, suggestPaste: true, route: "api"))
        #expect(EtlLoginStub.requests.map(\.url) == [EtlLoginLogic.TOKENS_URL])

        EtlLoginStub.reset { _ in .respond(500, "") }
        let r2 = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        #expect(r2 == .failed(code: 500, message: EtlLoginLogic.issueErrorMessage(500), suggestPaste: false, route: "api"))
        #expect(EtlLoginStub.requests.count == 1)
    }

    @Test func missingCsrfCookieSendsNothing() async {
        EtlLoginStub.reset { _ in .respond(200, #"{"token":"\#(EtlTokenIssuerTests.full)"}"#) }
        let noCsrf = cookies.filter { $0.name != "_csrf_token" }
        let r = await issuer.create(cookies: noCsrf, purpose: "영민이 (iPhone17,1)")
        #expect(r == .failed(code: 0, message: EtlLoginLogic.issueErrorMessage(0), suggestPaste: false, route: "no-csrf"))
        #expect(EtlLoginStub.requests.isEmpty)
    }

    @Test func sessionCheckUsesCookiesOnly() async {
        EtlLoginStub.reset { _ in .respond(200, #"while(1);{"id":42,"name":"홍길동"}"#) }
        #expect(await issuer.checkSession(cookies: cookies) == nil)
        let seen = EtlLoginStub.requests
        #expect(seen.map(\.url) == [EtlLoginLogic.SELF_URL])
        guard seen.count == 1 else { return }
        #expect(seen[0].method == "GET")
        #expect(seen[0].csrf == nil && seen[0].authorization == nil && seen[0].body.isEmpty)
        #expect(seen[0].cookie?.contains("_normandy_session=sess") == true)

        EtlLoginStub.reset { _ in .respond(200, "<html>login</html>") }
        #expect(await issuer.checkSession(cookies: cookies) == .notLoggedIn(code: 200))
        EtlLoginStub.reset { _ in .respond(401, #"{"errors":[{"message":"user authorization required"}]}"#) }
        #expect(await issuer.checkSession(cookies: cookies) == .notLoggedIn(code: 401))
    }

    /// 리다이렉트는 따라가지 않는다: 세션 확인·토큰 만들기 어느 쪽도 다른 곳으로 가지 않고, 토큰을 만들지 않는다.
    @Test func redirectsAreNotFollowed() async {
        EtlLoginStub.reset { s in
            URL(string: s.url)?.host == "myetl.snu.ac.kr" ? .redirect(to: "https://evil.example/steal") : .respond(200, #"{"id":1,"token":"\#(EtlTokenIssuerTests.full)"}"#)
        }
        let session = await issuer.checkSession(cookies: cookies)
        #expect(session != nil)
        let created = await issuer.create(cookies: cookies, purpose: "영민이 (iPhone17,1)")
        if case .issued = created { Issue.record("리다이렉트를 따라가 토큰을 만들었다") }
        let hosts = EtlLoginStub.requests.compactMap { URL(string: $0.url)?.host }
        #expect(!hosts.contains("evil.example"))
        #expect(!EtlLoginStub.requests.map(\.url).contains(EtlLoginLogic.PROFILE_TOKENS_URL)) // 404가 아니면 다시 보내지 않는다
    }

    @Test func noRedirectDelegateRefuses() {
        #expect(issuer.session.delegate is NoRedirectDelegate)
        let s = URLSession(configuration: .ephemeral)
        defer { s.invalidateAndCancel() }
        let task = s.dataTask(with: URL(string: EtlLoginLogic.TOKENS_URL)!)
        let resp = HTTPURLResponse(url: URL(string: EtlLoginLogic.TOKENS_URL)!, statusCode: 302, httpVersion: nil,
                                   headerFields: ["Location": "https://evil.example/"])!
        var handed: URLRequest? = URLRequest(url: URL(string: "https://placeholder.example/")!)
        NoRedirectDelegate().urlSession(s, task: task, willPerformHTTPRedirection: resp,
                                        newRequest: URLRequest(url: URL(string: "https://evil.example/")!)) { handed = $0 }
        #expect(handed == nil)
    }

    /// 고정 주소 세 개 밖으로는 아무것도 보내지 않는다(쿠키가 eTL 밖으로 나가지 않게).
    @Test func nothingIsSentOffTheFixedEndpoints() async {
        EtlLoginStub.reset { _ in .respond(200, "{}") }
        let bad: [(String, String)] = [
            ("https://evil.example/api/v1/users/self", "GET"),
            ("https://myetl.snu.ac.kr.evil.example/api/v1/users/self/tokens", "POST"),
            ("http://myetl.snu.ac.kr/api/v1/users/self", "GET"),
            ("https://myetl.snu.ac.kr/api/v1/courses", "GET"),
            (EtlLoginLogic.SELF_URL, "POST"),
            (EtlLoginLogic.TOKENS_URL, "GET"),
            (EtlLoginLogic.PROFILE_TOKENS_URL, "DELETE"),
            (EtlLoginLogic.START_URL, "GET"),
        ]
        for (url, method) in bad {
            do {
                _ = try await issuer.send(url, method, cookies: cookies, csrf: "x", form: "a=b")
                Issue.record("보냈다: \(method) \(url)")
            } catch {}
        }
        #expect(EtlLoginStub.requests.isEmpty)
    }

    @Test func tokenCheckVerifiesWithBearerThenSaves() async {
        EtlLoginStub.reset { _ in .respond(200, #"{"id":7,"name":"홍길동(2021-12345)"}"#) }
        let store = TokenStore(store: InMemorySecretStore())
        let ok = await EtlTokenCheck.verifyAndSave(" \(Self.full) \n", tokens: store, session: session)
        #expect(ok == .saved(name: "홍길동"))
        #expect(store.load() == Self.full)
        #expect(EtlLoginStub.requests.map(\.url) == [EtlLoginLogic.SELF_URL])
        #expect(EtlLoginStub.requests.first?.cookie == nil)

        EtlLoginStub.reset { _ in .respond(401, #"{"errors":[{"message":"Invalid access token."}]}"#) }
        let rejected = TokenStore(store: InMemorySecretStore())
        let bad = await EtlTokenCheck.verifyAndSave(Self.full, tokens: rejected, session: session)
        #expect(bad == .error("eTL이 이 토큰을 받아주지 않았어요. 다시 만들어서 붙여넣어 주세요"))
        #expect(rejected.load() == nil)

        let shape = await EtlTokenCheck.verifyAndSave("has space", tokens: rejected, session: session)
        #expect(shape == .error(EtlTokenCheck.BAD_FORMAT))
    }

    /// 고려대(Canvas 세션 쿠키): `Cookie` 헤더로 mylms.korea.ac.kr에만 GET(Authorization 없음), 세션 끝(401 unauthenticated,
    /// 로그인 관문 리다이렉트)은 EtlAuthException, 권한 없음 401은 forbidden. 쿠키 값은 오류에 넣지 않는다.
    @Test func koreaClientSendsCookieOnly() async throws {
        let cookie = "_normandy_session=sekret; log_session_id=def"
        EtlLoginStub.reset { _ in .respond(200, #"while(1);{"id":7,"name":"홍길동"}"#) }
        let c = try EtlClient(cookie, session: session, school: .korea)
        #expect(c.origin == KoreaCanvas.ORIGIN && c.cookieAuth && !c.learningX && c.lms == nil)
        let me = try await c.getObject("/api/v1/users/self")
        #expect(me.optLong("id", 0) == 7)
        let seen = EtlLoginStub.requests
        #expect(seen.map(\.url) == [KoreaCanvas.SELF_URL])
        #expect(seen.first?.method == "GET" && seen.first?.cookie == cookie && seen.first?.authorization == nil)

        EtlLoginStub.reset { _ in .respond(401, #"{"status":"unauthenticated","errors":[{"message":"사용자 권한 부여가 필요합니다"}]}"#) }
        await #expect(throws: EtlAuthException.self) { _ = try await c.getObject("/api/v1/users/self") }
        EtlLoginStub.reset { _ in .redirect(to: "https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true") }
        await #expect(throws: EtlAuthException.self) { _ = try await c.getObject("/api/v1/users/self") }
        #expect(EtlLoginStub.requests.allSatisfy { !$0.url.hasPrefix("https://lms.korea.ac.kr") }) // 관문으로 따라가지 않는다

        EtlLoginStub.reset { _ in .respond(401, #"{"status":"unauthorized","errors":[{"message":"user not authorized to perform that action"}]}"#) }
        do {
            _ = try await c.getObject("/api/v1/courses/1")
            Issue.record("예외가 나야 한다")
        } catch is EtlAuthException {
            Issue.record("권한 없음을 세션 끝으로 봤다")
        } catch let e as EtlException {
            #expect(e.kind == "forbidden" && !e.message.contains("sekret"))
        }
        #expect(throws: EtlException.self) { _ = try EtlClient("nocookie", session: session, school: .korea) }
    }

    @Test func displayNameDropsStudentNumber() {
        #expect(EtlTokenCheck.displayName("홍길동(2021-12345)") == "홍길동")
        #expect(EtlTokenCheck.displayName(" null ") == nil)
        #expect(EtlTokenCheck.displayName(nil) == nil)
        #expect(EtlTokenCheck.isPlausibleEtlToken("abc~1234"))
        #expect(!EtlTokenCheck.isPlausibleEtlToken("short"))
        #expect(!EtlTokenCheck.isPlausibleEtlToken("영민이토큰입니다요"))
    }
}

/// 요청을 기록하고 정해 둔 응답을 돌려주는 URLProtocol. 이 파일의 시험만 쓴다(직렬 실행).
final class EtlLoginStub: URLProtocol, @unchecked Sendable {
    struct Seen: Sendable {
        let method: String
        let url: String
        let cookie: String?
        let csrf: String?
        let authorization: String?
        let contentType: String?
        let body: String
    }

    enum Reply: Sendable {
        case respond(Int, String)
        /// 3xx + Location을 알린다. 세션이 거절하면 그 3xx가 최종 응답이 된다.
        case redirect(to: String)
    }

    typealias Handler = @Sendable (Seen) -> Reply
    private static let lock = NSLock()
    nonisolated(unsafe) private static var handler: Handler?
    nonisolated(unsafe) private static var seen: [Seen] = []

    static func reset(_ h: @escaping Handler) { lock.withLock { handler = h; seen = [] } }
    static var requests: [Seen] { lock.withLock { seen } }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let r = request
        let s = Seen(method: r.httpMethod ?? "GET", url: r.url?.absoluteString ?? "",
                     cookie: r.value(forHTTPHeaderField: "Cookie"), csrf: r.value(forHTTPHeaderField: "X-CSRF-Token"),
                     authorization: r.value(forHTTPHeaderField: "Authorization"),
                     contentType: r.value(forHTTPHeaderField: "Content-Type"), body: EtlLoginStub.body(r))
        let h = EtlLoginStub.lock.withLock { () -> Handler? in
            EtlLoginStub.seen.append(s)
            return EtlLoginStub.handler
        }
        guard let h, let url = r.url else {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        switch h(s) {
        case .respond(let code, let text):
            let resp = HTTPURLResponse(url: url, statusCode: code, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(text.utf8))
            client?.urlProtocolDidFinishLoading(self)
        case .redirect(let to):
            let resp = HTTPURLResponse(url: url, statusCode: 302, httpVersion: "HTTP/1.1", headerFields: ["Location": to])!
            var next = URLRequest(url: URL(string: to)!)
            next.httpMethod = "GET"
            client?.urlProtocol(self, wasRedirectedTo: next, redirectResponse: resp)
            client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data())
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    override func stopLoading() {}

    private static func body(_ r: URLRequest) -> String {
        if let d = r.httpBody { return String(decoding: d, as: UTF8.self) }
        guard let stream = r.httpBodyStream else { return "" }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buf = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let n = stream.read(&buf, maxLength: buf.count)
            if n <= 0 { break }
            data.append(buf, count: n)
        }
        return String(decoding: data, as: UTF8.self)
    }
}

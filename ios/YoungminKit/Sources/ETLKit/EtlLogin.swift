import Foundation

/// "서울대 로그인으로 eTL 연결"의 순수 규칙(Kotlin `onboarding/EtlLoginLogic`). UIKit·WebKit을 쓰지 않는다.
///
/// 흐름: 앱 안 로그인 화면(WKWebView, 저장하지 않는 데이터 저장소)에서 사용자가 직접 서울대 SSO로 로그인 → eTL(myetl) 화면에 돌아오면
/// 그 세션 쿠키로 `GET /api/v1/users/self`(세션 확인) → `POST /api/v1/users/self/tokens`(토큰 하나 만들기, 404면 웹 설정 경로)
/// → 그 토큰으로 다시 확인해 Keychain에 저장. POST는 사용자가 연결 버튼을 누르고 방금 로그인한 경우에만, 고정 주소로만 보낸다
/// (CLAUDE.md 보안 규칙 "예외 둘").
public enum EtlLoginLogic {

    public static let ORIGIN = "https://myetl.snu.ac.kr"
    public static let HOST = "myetl.snu.ac.kr"
    public static let START_URL = ORIGIN + "/login"
    public static let SELF_URL = ORIGIN + "/api/v1/users/self"
    public static let TOKENS_URL = ORIGIN + "/api/v1/users/self/tokens"
    /// 토큰 API가 없는 옛 Canvas(서울대 eTL)에서 웹 설정의 "새 액세스 토큰"이 쓰는 경로.
    public static let PROFILE_TOKENS_URL = ORIGIN + "/profile/tokens"
    public static let CSRF_COOKIE = "_csrf_token"

    /// 로그인 화면이 어떤 주소로 이동하려 할 때 할 일.
    public enum Nav: Equatable, Sendable {
        /// 이 화면에서 연다(서울대 https 주소).
        case load
        /// 다른 앱(Pass-Ni 같은 인증 앱)에 넘긴다. 사용자 정의 스킴.
        case externalApp
        /// 브라우저로 연다(서울대 밖 https 도움말 페이지 등). 로그인 화면에는 서울대 주소만 띄운다.
        case browser
        /// 열지 않는다(http, file, javascript, data 등).
        case block
    }

    private static let BLOCKED_SCHEMES: Set<String> = [
        "http", "file", "content", "javascript", "data", "blob", "filesystem", "about", "chrome", "view-source", "ws", "wss", "ftp",
    ]
    private static let SCHEME_RE = KRegex("[a-z][a-z0-9+.-]*")

    /// [inside]는 이 화면에서 열 학교 호스트(기본 서울대, 고려대는 [KoreaCanvas.navigation]).
    public static func navigation(_ rawUrl: String, inside: (String) -> Bool = EtlLoginLogic.isSnuHost) -> Nav {
        let url = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let scheme = (url.firstIndex(of: ":").map { String(url[..<$0]) } ?? "").lowercased()
        if scheme.isEmpty || !SCHEME_RE.matches(scheme) { return .block }
        if scheme == "https" {
            guard let c = URLComponents(string: url), let host = c.host, !host.isEmpty else { return .block }
            if c.user != nil || c.password != nil { return .block }
            return inside(host) ? .load : .browser
        }
        if BLOCKED_SCHEMES.contains(scheme) { return .block }
        return .externalApp
    }

    /// 서울대 주소인가(snu.ac.kr과 그 하위 도메인만).
    public static func isSnuHost(_ host: String) -> Bool {
        var h = host.lowercased()
        while h.hasSuffix(".") { h.removeLast() }
        return h == "snu.ac.kr" || h.hasSuffix(".snu.ac.kr")
    }

    /// 로그인을 마치고 eTL 화면에 돌아온 것 같은 주소인가. eTL 호스트의 https 주소이고 로그인·로그아웃 중간 단계가 아니어야 한다.
    /// 맞아도 실제 로그인 여부는 세션으로 `users/self`를 불러 확인한다.
    public static func isLoggedInCandidate(_ rawUrl: String?) -> Bool {
        guard let rawUrl, let c = URLComponents(string: rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)) else { return false }
        guard c.scheme?.lowercased() == "https", c.host?.lowercased() == HOST, c.user == nil, c.password == nil else { return false }
        if let port = c.port, port != 443 { return false }
        let path = c.percentEncodedPath.lowercased()
        let transient = ["/login", "/learningx/login", "/logout", "/learningx/logout", "/xn-sso", "/passni"]
        return !transient.contains { path == $0 || path.hasPrefix($0 + "/") }
    }

    /// 쿠키 헤더(`a=1; b=2`)에서 [name] 값을 그대로(인코딩된 채로). 없으면 nil.
    public static func cookieValue(_ cookieHeader: String?, _ name: String) -> String? {
        guard let cookieHeader, !cookieHeader.isEmpty else { return nil }
        for part in cookieHeader.split(separator: ";", omittingEmptySubsequences: false) {
            guard let eq = part.firstIndex(of: "="), eq != part.startIndex else { continue }
            if part[..<eq].trimmingCharacters(in: .whitespaces) == name {
                let v = part[part.index(after: eq)...].trimmingCharacters(in: .whitespaces)
                return v.isEmpty ? nil : v
            }
        }
        return nil
    }

    /// 로그용: 쿠키 이름만(값 없이).
    public static func cookieNames(_ cookieHeader: String?) -> [String] {
        (cookieHeader ?? "").split(separator: ";", omittingEmptySubsequences: false).compactMap { p in
            guard let eq = p.firstIndex(of: "=") else { return nil }
            let n = p[..<eq].trimmingCharacters(in: .whitespaces)
            return n.isEmpty || n.count > 64 ? nil : n
        }
    }

    /// Canvas가 GET이 아닌 요청에 요구하는 `X-CSRF-Token` 값: `_csrf_token` 쿠키를 URL 디코딩한 것
    /// (웹 화면의 `decodeURIComponent`와 같게, `+`는 공백으로 바꾸지 않는다). 없거나 이상하면 nil.
    public static func csrfToken(_ cookieHeader: String?) -> String? {
        guard let raw = cookieValue(cookieHeader, CSRF_COOKIE), let decoded = percentDecode(raw) else { return nil }
        guard !decoded.isEmpty, decoded.utf16.count <= 512,
              decoded.unicodeScalars.allSatisfy({ (0x21...0x7E).contains($0.value) }) else { return nil }
        return decoded
    }

    /// `%XX`만 푼다(UTF-8). 잘못된 인코딩이면 nil.
    public static func percentDecode(_ s: String) -> String? {
        var out: [UInt8] = []
        let bytes = Array(s.utf8)
        var i = 0
        while i < bytes.count {
            let b = bytes[i]
            if b == UInt8(ascii: "%") {
                guard i + 2 < bytes.count, let hi = hexValue(bytes[i + 1]), let lo = hexValue(bytes[i + 2]) else { return nil }
                out.append(hi << 4 | lo)
                i += 3
            } else {
                out.append(b)
                i += 1
            }
        }
        return String(decoding: out, as: UTF8.self)
    }

    private static func hexValue(_ b: UInt8) -> UInt8? {
        switch b {
        case UInt8(ascii: "0")...UInt8(ascii: "9"): return b - UInt8(ascii: "0")
        case UInt8(ascii: "a")...UInt8(ascii: "f"): return b - UInt8(ascii: "a") + 10
        case UInt8(ascii: "A")...UInt8(ascii: "F"): return b - UInt8(ascii: "A") + 10
        default: return nil
        }
    }

    private static let SPACES = KRegex("\\s+")
    private static let CONTROL = KRegex("[\\p{Cc}\\p{Cf}]")

    /// eTL 설정의 토큰 목록에 보일 이름. "영민이 (iPhone17,1)". 기기 이름이 이상하면 "영민이 ([fallback])".
    public static func tokenPurpose(_ model: String?, fallback: String = "iOS") -> String {
        let clean = CONTROL.replace(SPACES.replace(model ?? "", " "), "").trimmingCharacters(in: .whitespacesAndNewlines)
        let short = String(clean.prefix(40))
        return "영민이 (\(short.isEmpty ? fallback : short))"
    }

    /// 토큰 만들기 요청 본문(form). 만료일은 넣지 않는다.
    public static func tokenForm(_ purpose: String) -> String { "token%5Bpurpose%5D=" + BoardLogic.urlEncode(purpose) }

    /// 웹 설정 경로([PROFILE_TOKENS_URL])용 본문. 옛 Canvas는 `access_token[...]`로 받는다.
    public static func profileTokenForm(_ purpose: String) -> String { "access_token%5Bpurpose%5D=" + BoardLogic.urlEncode(purpose) }

    private static let XSSI = KRegex("^\\s*while\\(1\\);")

    private static func parseObject(_ body: String?) -> JSONObject? {
        guard let body, !body.kIsBlank else { return nil }
        return try? JSONObject(XSSI.replace(body, "").kTrim)
    }

    /// 토큰 만들기 응답에서 전체 토큰을 꺼낸다. 최신 Canvas API는 만들 때 한 번만 `token`에 전체 값을 준다.
    /// 옛 Canvas 웹 경로는 만들 때만 `visible_token`에 전체 값을 주고, 그 뒤에는 앞부분 + "..." 축약본을 준다.
    /// 그래서 `token` → `full_token` → `visible_token` 순으로 보되 축약본("…", "...")이나 짧은 값은 쓰지 않는다. 없으면 nil.
    public static func parseIssuedToken(_ body: String?) -> String? {
        guard let json = parseObject(body) else { return nil }
        let obj = json.optJSONObject("access_token") ?? json
        for key in ["token", "full_token", "visible_token"] {
            if obj.isNull(key) { continue }
            let v = obj.optString(key, "").kTrim
            if isFullToken(v) { return v }
        }
        return nil
    }

    /// 전체 토큰의 최소 길이. Canvas 토큰은 "숫자~64자"라 이보다 길고, 축약본("1234~abcd")은 이보다 짧다.
    static let MIN_FULL_TOKEN = 32

    private static func isFullToken(_ v: String) -> Bool {
        !v.isEmpty && !v.contains("…") && !v.contains("...") && !v.contains("*") &&
            EtlTokenCheck.isPlausibleEtlToken(v) && (MIN_FULL_TOKEN...512).contains(v.utf16.count)
    }

    /// 세션 확인 응답이 로그인한 사용자인가(`id`가 있음).
    public static func isSelf(_ body: String?) -> Bool {
        guard let json = parseObject(body) else { return false }
        return json.optLong("id", 0) > 0
    }

    /// 토큰 만들기가 실패했을 때 사용자에게 보일 말. [code]는 HTTP 상태(네트워크 오류면 -1).
    public static func issueErrorMessage(_ code: Int) -> String {
        switch code {
        case 401, 403: return BLOCKED
        case 300...399: return "로그인이 풀렸어요. 다시 로그인해 주세요"
        case -1: return "eTL에 연결하지 못했어요. 네트워크를 확인하고 다시 시도해 주세요"
        default: return "eTL에서 토큰을 만들지 못했어요. 다시 시도하거나 직접 발급해서 붙여넣어 주세요"
        }
    }

    /// 이 오류는 다시 해도 안 될 가능성이 커서 붙여넣기를 먼저 권하는가.
    public static func suggestsPaste(_ code: Int) -> Bool { code == 401 || code == 403 }

    public static let BLOCKED = "eTL에서 토큰 발급이 막혀 있어요. 직접 발급해서 붙여넣어 주세요"

    /// `intent:` 주소의 `S.browser_fallback_url` 값(https만). 앱이 없을 때 대신 열 주소. 없거나 https가 아니면 nil.
    public static func browserFallbackUrl(_ intentUri: String) -> String? {
        guard intentUri.lowercased().hasPrefix("intent:"), let r = intentUri.range(of: "#Intent;") else { return nil }
        let extras = intentUri[r.upperBound...]
        if extras.isEmpty { return nil }
        for part in extras.split(separator: ";", omittingEmptySubsequences: false) where part.hasPrefix("S.browser_fallback_url=") {
            guard let eq = part.firstIndex(of: "="), let value = percentDecode(String(part[part.index(after: eq)...])) else { return nil }
            let nav = navigation(value)
            return nav == .load || nav == .browser ? value : nil
        }
        return nil
    }

    /// 로그에 남길 주소: 호스트와 경로만(쿼리·조각·사용자 정보 없이). 해석이 안 되면 스킴만.
    public static func logUrl(_ rawUrl: String?) -> String {
        guard let rawUrl else { return "(null)" }
        let s = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let c = URLComponents(string: s) else {
            return String((s.firstIndex(of: ":").map { String(s[..<$0]) } ?? s).prefix(20)) + ":…"
        }
        guard let host = c.host, !host.isEmpty else { return "\(c.scheme ?? "?"):…" }
        return String("\(c.scheme ?? "?")://\(host)\(c.percentEncodedPath)".prefix(120))
    }

    /// 로그인 화면의 쿠키 가운데 [rawUrl] 요청에 붙을 것만 골라 `Cookie` 헤더 값으로 만든다(브라우저와 같은 규칙: 도메인·경로·Secure·만료).
    /// 점으로 시작하는 도메인은 하위 도메인까지, 아니면 그 호스트에만 붙인다. 없으면 빈 문자열.
    public static func cookieHeader(_ cookies: [HTTPCookie], for rawUrl: String, now: Date = Date()) -> String {
        guard let c = URLComponents(string: rawUrl), let rawHost = c.host, !rawHost.isEmpty else { return "" }
        let host = rawHost.lowercased()
        let https = c.scheme?.lowercased() == "https"
        let path = c.percentEncodedPath.isEmpty ? "/" : c.percentEncodedPath
        let picked = cookies.enumerated().filter { pair in
            let k = pair.element
            if k.name.isEmpty || !headerSafe(k.name) || !headerSafe(k.value) || k.name.contains("=") { return false }
            if let exp = k.expiresDate, exp <= now { return false }
            if k.isSecure && !https { return false }
            return domainMatches(host, k.domain) && pathMatches(path, k.path)
        }
        // 경로가 긴 것부터(같으면 원래 순서), RFC 6265 5.4.
        let sorted = picked.sorted { a, b in
            let la = a.element.path.utf8.count, lb = b.element.path.utf8.count
            return la != lb ? la > lb : a.offset < b.offset
        }
        return sorted.map { "\($0.element.name)=\($0.element.value)" }.joined(separator: "; ")
    }

    private static func headerSafe(_ s: String) -> Bool {
        s.unicodeScalars.allSatisfy { $0.value >= 0x20 && $0.value != 0x7F && $0 != ";" }
    }

    static func domainMatches(_ host: String, _ rawDomain: String) -> Bool {
        let d = rawDomain.lowercased()
        if d.hasPrefix(".") {
            let bare = String(d.dropFirst())
            return !bare.isEmpty && (host == bare || host.hasSuffix(d))
        }
        return !d.isEmpty && host == d
    }

    static func pathMatches(_ requestPath: String, _ rawCookiePath: String) -> Bool {
        let cp = rawCookiePath.isEmpty ? "/" : rawCookiePath
        if requestPath == cp { return true }
        guard requestPath.hasPrefix(cp) else { return false }
        return cp.hasSuffix("/") || requestPath.dropFirst(cp.count).hasPrefix("/")
    }
}

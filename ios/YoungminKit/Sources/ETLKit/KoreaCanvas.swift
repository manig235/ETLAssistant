import Foundation

/// 고려대 LMS(2026-12-06, 디버그 빌드의 학교 고르기에만). 앞 화면은 `lms.korea.ac.kr`(Xinics SSO 관문)이고 실제 LMS는 Canvas `canvas.korea.ac.kr`이다.
/// 토큰을 만들 수 있는지 몰라 앱 안 로그인(학교 SSO)이 남긴 Canvas 세션 쿠키를 Keychain에 두고([SchoolMode.koreaSessionKey]),
/// [EtlClient]가 `Cookie` 헤더로 GET만 보낸다(쿠키는 [HOST]에만, Authorization 없음). 세션이 끝나면([sessionEnded]) 토큰 거부와 같은 길로
/// "고려대학교 LMS에 다시 로그인해 주세요"를 안내하고, 다시 로그인하면 쿠키를 바꾼다. 쿠키는 로그·오류·도구 결과에 넣지 않는다.
public enum KoreaCanvas {
    public static let ORIGIN = "https://canvas.korea.ac.kr"
    public static let HOST = "canvas.korea.ac.kr"
    /// 학교 SSO 관문이 있는 앞 화면.
    public static let FRONT_HOST = "lms.korea.ac.kr"
    public static let START_URL = ORIGIN + "/login"
    public static let SELF_URL = ORIGIN + "/api/v1/users/self"
    public static let LMS_NAME = "고려대학교 LMS"
    /// 로그인 시트 제목·버튼에 쓰는 학교 SSO 이름.
    public static let SSO_NAME = "고려대"

    /// 로그인 시트 이동 규칙: korea.ac.kr https만 이 화면에서, 그 밖 https는 Safari로, 인증 앱 스킴은 그 앱으로(서울대와 같은 규칙, 도메인만 다름).
    public static func navigation(_ rawUrl: String) -> EtlLoginLogic.Nav { EtlLoginLogic.navigation(rawUrl, inside: isKoreaHost) }

    /// 고려대 주소인가(korea.ac.kr과 그 하위 도메인만).
    public static func isKoreaHost(_ host: String) -> Bool {
        var h = host.lowercased()
        while h.hasSuffix(".") { h.removeLast() }
        return h == "korea.ac.kr" || h.hasSuffix(".korea.ac.kr")
    }

    /// 로그인을 마친 것 같은 주소: Canvas 또는 앞 화면의 https 주소(기본 포트, 사용자 정보 없음)이고 로그인·SSO 중간 단계가 아니다.
    /// 맞아도 실제 로그인 여부는 Canvas 쿠키로 `users/self`를 불러 확인한다.
    public static func isLoggedInCandidate(_ rawUrl: String?) -> Bool {
        guard let rawUrl, let c = URLComponents(string: rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)),
              c.scheme?.lowercased() == "https", let host = c.host?.lowercased(), host == HOST || host == FRONT_HOST,
              c.user == nil, c.password == nil, c.port == nil || c.port == 443 else { return false }
        return !isLoginPath(c.percentEncodedPath)
    }

    private static let LOGIN_PATHS = ["/login", "/logout", "/xn-sso", "/learningx/login", "/learningx/logout"]

    static func isLoginPath(_ path: String) -> Bool {
        let p = path.lowercased()
        return LOGIN_PATHS.contains { p == $0 || p.hasPrefix($0 + "/") }
    }

    /// 쿠키 세션 응답이 "세션이 끝났다"는 뜻인가: 401에 Canvas 상태 값 `unauthenticated`(서버 언어와 상관없음), 또는 로그인 관문으로 가는 리다이렉트.
    /// 그 밖의 401(권한 없음 등)은 서울대와 같은 판정을 따른다.
    public static func sessionEnded(code: Int, location: String?, lowerBody: String, requestUrl: String) -> Bool {
        if code == 401 { return lowerBody.contains("unauthenticated") }
        return (300...399).contains(code) && isLoginRedirect(location, from: requestUrl)
    }

    /// 리다이렉트 목적지가 로그인 관문인가: Canvas·앞 화면의 로그인 경로(`/login…`, `/xn-sso…`), 또는 이름에 sso가 든 korea.ac.kr 호스트.
    /// 파일 내려받기가 다른 korea.ac.kr 파일 호스트로 가는 것은 관문이 아니다.
    public static func isLoginRedirect(_ location: String?, from requestUrl: String) -> Bool {
        guard let location, let base = URL(string: requestUrl), let u = URL(string: location, relativeTo: base)?.absoluteURL,
              let host = u.host?.lowercased(), isKoreaHost(host) else { return false }
        if host == HOST || host == FRONT_HOST { return isLoginPath(u.path) }
        return host.split(separator: ".").first?.contains("sso") == true
    }

    /// 저장할 수 있는 `Cookie` 헤더 값인가: 비지 않고 8KB 이하, 앞뒤 공백 없음, 출력 가능한 ASCII(공백 포함)만, `이름=값`이 하나 이상.
    public static func isPlausibleCookie(_ raw: String) -> Bool {
        let n = raw.utf8.count
        return n > 0 && n <= 8192 && raw.contains("=") && raw == raw.trimmingCharacters(in: .whitespaces) &&
            raw.unicodeScalars.allSatisfy { (0x20...0x7E).contains($0.value) }
    }
}

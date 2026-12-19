import Foundation

/// Moodle 학교(연세대 LearnUs·KAIST KLMS) 사이트를 여는 앱 안 브라우저(앱 `SchoolBrowserSheet`)의 순수 규칙.
/// Safari로 열면 다시 로그인해야 하고 로그인 뒤 첫 화면으로 가 버려서, 로그인 때 저장한 웹 세션 쿠키([MoodleNotices])를 넣어 앱 안에서 연다.
public enum MoodleBrowse {

    /// 앱 안 브라우저로 열 주소인가: 지금 학교 사이트 호스트의 https 주소(서울대·가상 eTL이면 [site]가 nil이라 아니다).
    public static func opens(_ raw: String?, _ site: MoodleLogin.Site?) -> Bool { site?.uri(raw) != nil }

    public enum Nav: Equatable, Sendable { case load, safari, externalApp, block }

    /// 웹 화면 이동: 사이트 호스트·학교 SSO 호스트의 https는 안에서, 그 밖의 https는 Safari로, 인증 앱 스킴은 그 앱으로, 나머지는 막는다.
    public static func navigation(_ raw: String, _ site: MoodleLogin.Site) -> Nav {
        let nav = MoodleLogin.navigation(raw, site)
        if nav == .externalApp { return .externalApp }
        guard let u = URLComponents(string: raw.kTrim), u.scheme?.lowercased() == "https", u.user == nil, u.password == nil,
              let host = u.host, !host.isEmpty else { return .block }
        return site.uri(raw) != nil || site.isSso(host) ? .load : .safari
    }

    /// 쿠키 헤더(`a=b; c=d`, [EtlLoginLogic.cookieHeader]로 저장한 것) → 사이트 호스트 전용 https 쿠키.
    public static func cookies(_ header: String?, _ site: MoodleLogin.Site) -> [HTTPCookie] {
        (header ?? "").split(separator: ";").compactMap { part in
            let p = part.trimmingCharacters(in: .whitespaces)
            guard let eq = p.firstIndex(of: "="), eq > p.startIndex else { return nil }
            return HTTPCookie(properties: [.domain: site.host, .path: "/", .name: String(p[..<eq]),
                                           .value: String(p[p.index(after: eq)...]), .secure: "TRUE"])
        }
    }

    /// 세션이 끝나 로그인 화면으로 갔다가, 다시 로그인하고 사이트로 돌아왔는지 본다. 메인 화면 페이지가 끝날 때마다 [pageFinished].
    /// shortcut: 주소만 본다(같은 주소에 로그인 화면이 200으로 뜨는 경우는 못 알아챔). 그런 학교가 있으면 본문 검사(`MoodleBoard.sessionEnded`)를 더한다.
    public struct Relogin: Sendable {
        public enum Step: Equatable, Sendable {
            case none
            /// 로그인 화면이다.
            case login
            /// 로그인하고 사이트로 돌아왔다: 쿠키를 다시 저장하고, [goTo]가 있으면 원래 주소로 한 번 간다.
            case loggedIn(goTo: String?)
        }

        public let target: String
        private var inLogin = false
        private var returned = false

        public init(target: String) { self.target = target }

        public mutating func pageFinished(_ raw: String, _ site: MoodleLogin.Site) -> Step {
            if MoodleBoard.isLoginUrl(raw, site) {
                inLogin = true
                return .login
            }
            // SSO 처리 단계(sso·passni·callback 등)가 아닌 사이트 화면에 와야 로그인을 마친 것이다.
            guard inLogin, MoodleLogin.isLanding(raw, site) else { return .none }
            inLogin = false
            let go = returned || raw.substringBefore("#") == target.substringBefore("#") ? nil : target
            returned = true
            return .loggedIn(goTo: go)
        }
    }
}

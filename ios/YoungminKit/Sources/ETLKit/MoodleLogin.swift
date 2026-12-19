import CryptoKit
import Foundation

/// 학교 Moodle(연세대 LearnUs·KAIST KLMS) 로그인의 순수 규칙(Kotlin `etl/MoodleLogin.kt`).
/// 로그인 화면 → 학교 SSO → 사이트 화면으로 가려는 순간 막고 `launch.php` → `<스킴>://token=`을 가로채 서명 확인.
///
/// 토큰·privatetoken은 로그·오류·description에 넣지 않는다. 로그용 주소는 [logUrl](쿼리 없음).
public enum MoodleLogin {

    /// 학교 사이트. 학교마다 다른 것은 모두 여기 값으로만 둔다.
    /// [domains]는 웹 화면이 여는 도메인(하위 포함), [ssoDomains]는 로그인(SSO)으로 보는 도메인(사이트 호스트 제외).
    public struct Site: Sendable, CustomStringConvertible {
        public let id: String
        public let label: String
        public let base: String
        public let domains: [String]
        public let ssoDomains: [String]
        /// 화면·오류 문구의 LMS 이름(예 "LearnUs").
        public let lmsName: String
        /// 로그인 버튼의 학교 로그인 이름(예 "연세포털").
        public let ssoName: String
        /// 과목 idnumber → [EtlLogic.termRank]가 읽는 학기 이름. 모르면 nil.
        let seasons: [Int: String]
        public let host: String
        public let loginUrl: String

        init(_ id: String, _ label: String, _ base: String, _ domains: [String], _ ssoDomains: [String], _ loginPath: String,
             lmsName: String, ssoName: String, seasons: [Int: String]) {
            self.id = id
            self.label = label
            self.base = base
            self.domains = domains
            self.ssoDomains = ssoDomains
            self.lmsName = lmsName
            self.ssoName = ssoName
            self.seasons = seasons
            self.host = URLComponents(string: base)?.host ?? ""
            self.loginUrl = base + loginPath
        }

        public var publicConfigUrl: String { "\(base)/lib/ajax/service-nologin.php?info=tool_mobile_get_public_config&lang=ko" }
        public var restUrl: String { "\(base)/webservice/rest/server.php?moodlewsrestformat=json" }

        public func termName(_ idnumber: String?) -> String? { MoodleCanvas.yearCodeTerm(idnumber, seasons) }

        public func allows(_ host: String?) -> Bool { MoodleLogin.underDomain(host, domains) }
        public func isSso(_ host: String?) -> Bool {
            MoodleLogin.underDomain(host, ssoDomains) && host?.lowercased() != self.host.lowercased()
        }

        /// https의 이 사이트 호스트(기본 포트, 사용자 정보 없음) 주소면 그 조각들.
        public func uri(_ raw: String?) -> URLComponents? {
            guard let raw = raw?.kTrim, !raw.isEmpty, let u = URLComponents(string: raw) else { return nil }
            guard u.scheme?.lowercased() == "https", u.host?.lowercased() == host.lowercased(),
                  u.user == nil, u.password == nil, u.port == nil || u.port == 443 else { return nil }
            return u
        }

        public var description: String { id }
    }

    /// 연세대: 과목 idnumber 앞이 `YYYY_TT`(TT 10·11·20·21 = 1학기·여름·2학기·겨울).
    public static let YONSEI = Site("yonsei", "연세대 LearnUs", "https://ys.learnus.org", ["yonsei.ac.kr", "learnus.org"], ["yonsei.ac.kr"], "/login.php",
                                    lmsName: "LearnUs", ssoName: "연세포털", seasons: [10: "1학기", 11: "여름학기", 20: "2학기", 21: "겨울학기"])

    /// KAIST KLMS(Moodle 3.9): `/login/ssologin.php` → sso.kaist.ac.kr(2단계 인증) → klms 첫 화면(여기서 막고 launch.php).
    /// 과목 idnumber 앞이 `YYYY_N`. N 1·2·3·4 = 봄·여름·가을·겨울은 공개 자료로 본 추정이다(기기 재확인 필요).
    public static let KAIST = Site("kaist", "KAIST KLMS", "https://klms.kaist.ac.kr", ["kaist.ac.kr"], ["sso.kaist.ac.kr"], "/login/ssologin.php",
                                   lmsName: "KLMS", ssoName: "KAIST 통합인증", seasons: [1: "1학기", 2: "여름학기", 3: "2학기", 4: "겨울학기"])

    static func underDomain(_ host: String?, _ domains: [String]) -> Bool {
        guard var h = host?.lowercased(), !h.isEmpty else { return false }
        while h.hasSuffix(".") { h.removeLast() }
        return domains.contains { h == $0 || h.hasSuffix(".\($0)") }
    }

    public static let PUBLIC_CONFIG_BODY = #"[{"index":0,"methodname":"tool_mobile_get_public_config","args":{}}]"#
    public static let DEFAULT_SCHEME = "moodlemobile"

    /// launch.php에 차례로 넣어 볼 서비스 이름.
    public static let SERVICES = ["moodle_mobile_app", "local_mobile"]

    public static func launchUrl(_ site: Site, service: String, passport: String, scheme: String) -> String {
        "\(site.base)/admin/tool/mobile/launch.php?service=\(enc(service))&passport=\(enc(passport))&urlscheme=\(enc(scheme))"
    }

    // MARK: 웹 화면 이동

    public enum Nav: Equatable, Sendable { case load, token, externalApp, block }

    private static let BLOCKED_SCHEMES: Set<String> = [
        "http", "file", "content", "javascript", "data", "blob", "filesystem", "about", "chrome", "view-source", "ws", "wss", "ftp",
    ]
    private static let SCHEME_RE = KRegex("[a-z][a-z0-9+.-]*")

    private static func scheme(_ url: String) -> String {
        guard let i = url.firstIndex(of: ":") else { return "" }
        return String(url[..<i]).lowercased()
    }

    public static func navigation(_ rawUrl: String, _ site: Site) -> Nav {
        let url = rawUrl.kTrim
        let s = scheme(url)
        if !SCHEME_RE.matches(s) { return .block }
        if s == "https" {
            guard let u = URLComponents(string: url) else { return .block }
            if u.user != nil || u.password != nil { return .block }
            return site.allows(u.host) ? .load : .block
        }
        if BLOCKED_SCHEMES.contains(s) { return .block }
        // launch.php의 `<스킴>://token=<base64>`. 사이트가 스킴을 강제할 수 있어 스킴 이름은 가리지 않는다.
        if url.dropFirst(s.count + 1).hasPrefix("//token=") { return .token }
        return .externalApp
    }

    private static let TRANSIENT = ["login", "logout", "sso", "passni", "auth", "saml", "cas", "callback", "launch.php", "/lib/", "/theme/", "pluginfile"]

    /// SSO를 마치고 사이트 화면(대시보드 등)으로 가려는 주소인가. 로그인·SSO 처리 단계 주소는 아니다.
    /// 이 이동을 막고 곧바로 launch.php를 열어야 Moodle 세션의 "방금 로그인함" 표시가 남아 있다.
    public static func isLanding(_ rawUrl: String, _ site: Site) -> Bool {
        guard let u = site.uri(rawUrl) else { return false }
        let path = u.percentEncodedPath.lowercased()
        return !TRANSIENT.contains { path.contains($0) }
    }

    public static func isLaunchPage(_ rawUrl: String?, _ site: Site) -> Bool {
        (site.uri(rawUrl)?.percentEncodedPath ?? "").hasSuffix("/admin/tool/mobile/launch.php")
    }

    /// 로그용: https면 호스트+경로(쿼리 없이), [hostOnly]면 호스트만, 그 밖은 스킴만. 토큰 주소는 스킴만 남는다.
    public static func logUrl(_ rawUrl: String?, hostOnly: Bool = false) -> String {
        guard let url = rawUrl?.kTrim else { return "(null)" }
        let s = String(scheme(url).prefix(20))
        if s != "https" { return "\(s):…" }
        guard let u = URLComponents(string: url), let host = u.host else { return "https:…" }
        return hostOnly ? "https://\(host)" : String("https://\(host)\(u.percentEncodedPath)".prefix(120))
    }

    // MARK: public config

    /// 토큰 주소에 쓰일 스킴과 서명 확인에 쓸 사이트 주소들.
    public struct PublicConfig: Sendable, Equatable {
        public let scheme: String
        public let siteUrls: [String]
    }

    /// `tool_mobile_get_public_config` 응답에서 스킴·사이트 주소. 읽지 못하면 기본값.
    public static func publicConfig(_ body: String, _ site: Site) -> PublicConfig {
        guard let data = publicConfigData(body) else { return PublicConfig(scheme: DEFAULT_SCHEME, siteUrls: [site.base]) }
        let forced = ["forcedurlscheme", "urlscheme"].lazy.compactMap { data.str($0) }.first { SCHEME_RE.matches($0) }
        let sites = ["wwwroot", "httpswwwroot"].compactMap { data.str($0) }.filter { $0.hasPrefix("https://") }
        var urls: [String] = []
        for u in sites + [site.base] where !urls.contains(u) { urls.append(u) }
        return PublicConfig(scheme: forced ?? DEFAULT_SCHEME, siteUrls: urls)
    }

    /// 성공한 public config 응답의 `data`(오류·다른 모양이면 nil).
    public static func publicConfigData(_ body: String) -> JSONObject? {
        guard let arr = try? JSONArray(body.kTrim), let first = arr.optJSONObject(0), !first.optBoolean("error", true) else { return nil }
        return first.optJSONObject("data")
    }

    // MARK: launch.php 토큰

    public enum Launch: CustomStringConvertible {
        /// [token]은 메모리에만. description에 넣지 않는다. privatetoken은 앱이 쓰지 않아 버리고 있었는지만 남긴다.
        case ok(token: String, hadPrivateToken: Bool, scheme: String)
        case bad(String)

        public var description: String {
            switch self {
            case .ok(_, let p, let scheme): return "Ok(scheme=\(scheme), privatetoken=\(p ? "있었음(버림)" : "없음"))"
            case .bad(let reason): return "Bad(\(reason))"
            }
        }
    }

    private static let TOKEN_RE = KRegex("[A-Za-z0-9]{16,128}")

    /// `<스킴>://token=<base64(md5(siteurl+passport):::token[:::privatetoken])>`를 풀고 앞부분 서명을 확인한다.
    public static func parseLaunch(_ url: String, passport: String, siteUrls: [String]) -> Launch {
        guard let at = url.range(of: "://token="), at.lowerBound > url.startIndex else { return .bad("token= 없음") }
        var b64 = String(url[at.upperBound...]).kTrim
        while b64.hasSuffix("/") || b64.hasSuffix("#") { b64.removeLast() }
        b64 = b64.replacingOccurrences(of: "%3D", with: "=", options: .caseInsensitive)
            .replacingOccurrences(of: "%2B", with: "+", options: .caseInsensitive)
            .replacingOccurrences(of: "%2F", with: "/", options: .caseInsensitive)
        // java.util.Base64는 끝의 '='를 빼도 받는다.
        let padded = b64 + String(repeating: "=", count: (4 - b64.count % 4) % 4)
        guard b64.count % 4 != 1, let raw = Data(base64Encoded: padded) else { return .bad("base64 아님") }
        let parts = String(decoding: raw, as: UTF8.self).components(separatedBy: ":::")
        if parts.count < 2 { return .bad("형식 다름(조각 \(parts.count)개)") }
        if !siteUrls.contains(where: { md5Hex($0 + passport).caseInsensitiveCompare(parts[0]) == .orderedSame }) { return .bad("서명 불일치") }
        if !TOKEN_RE.matches(parts[1]) { return .bad("토큰 모양 다름(길이 \(parts[1].count))") }
        let scheme = String(url[..<at.lowerBound]).lowercased().prefix(40)
        return .ok(token: parts[1], hadPrivateToken: parts.count > 2 && TOKEN_RE.matches(parts[2]), scheme: String(scheme))
    }

    public static func md5Hex(_ s: String) -> String {
        Insecure.MD5.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// `java.net.URLEncoder.encode(s, "UTF-8")`(공백은 `+`).
    public static func enc(_ s: String) -> String {
        var allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-*_")
        allowed.insert(" ")
        return (s.addingPercentEncoding(withAllowedCharacters: allowed) ?? "").replacingOccurrences(of: " ", with: "+")
    }
}

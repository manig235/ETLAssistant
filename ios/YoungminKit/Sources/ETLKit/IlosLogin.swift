import CryptoKit
import Foundation
import Security

/// 서강대학교 eClass(ILOS, 2026-12-19, Kotlin `etl/IlosLogin.kt`) 웹 로그인의 순수 규칙. 로그인 화면은 `cyber.sogang.ac.kr/ilos/main/member/login_form.acl`
/// (익명 GET 200 확인, 양식은 같은 호스트의 `/ilos/lo/login.acl`로 보내고 SAINT(`saint.sogang.ac.kr`) 링크도 있다).
/// 사용자가 앱 안 로그인 시트에서 **직접** 로그인해 메인(`/ilos/main/main_form.acl`)에 오면 그 호스트 쿠키를 잡아 확인·저장한다(고려대와 같은 시트).
///
/// `eclass.sogang.ac.kr`도 같은 서버지만 쿠키는 호스트마다 따로라, 로그인 양식이 보내는 `cyber`만 쓴다(eclass로 착지하면 연결하지 않는다).
/// 규칙 표는 `docs/sogang.md`.
public enum IlosLogin {
    public static let HOST = "cyber.sogang.ac.kr"
    /// 같은 서버의 다른 이름(쿠키는 쓰지 않고, 중간 인증서 보충만 같이 한다).
    public static let ALT_HOST = "eclass.sogang.ac.kr"
    public static let ORIGIN = "https://" + HOST
    public static let START_URL = ORIGIN + "/ilos/main/member/login_form.acl"
    public static let MAIN_PATH = "/ilos/main/main_form.acl"
    /// 로그인 뒤 쿠키를 읽을 주소. `JSESSIONID`는 `Path=/ilos`라 origin만으로는 나오지 않는다.
    public static let MAIN_URL = ORIGIN + MAIN_PATH
    public static let LMS_NAME = "서강대학교 eClass"
    /// 로그인 시트 제목·버튼에 쓰는 학교 이름.
    public static let SSO_NAME = "서강대"

    /// 로그인 시트 이동 규칙: sogang.ac.kr과 그 하위 도메인(SAINT 포함)의 https만 이 화면에서, 그 밖 https는 Safari로, 인증 앱 스킴은 그 앱으로.
    public static func navigation(_ rawUrl: String) -> EtlLoginLogic.Nav { EtlLoginLogic.navigation(rawUrl, inside: isSogangHost) }

    /// 서강대 주소인가(sogang.ac.kr과 그 하위 도메인만).
    public static func isSogangHost(_ host: String) -> Bool {
        var h = host.lowercased()
        while h.hasSuffix(".") { h.removeLast() }
        return h == "sogang.ac.kr" || h.hasSuffix(".sogang.ac.kr")
    }

    /// 로그인을 마치고 eClass 메인에 왔다(https, cyber 호스트, 기본 포트, 사용자 정보 없음, 경로가 메인). 맞아도 실제 로그인 여부는 쿠키로 메인을 다시 읽어 확인한다.
    public static func isLanding(_ rawUrl: String?) -> Bool {
        guard let rawUrl, let c = URLComponents(string: rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)),
              c.scheme?.lowercased() == "https", c.host?.lowercased() == HOST, c.user == nil, c.password == nil,
              c.port == nil || c.port == 443 else { return false }
        return c.percentEncodedPath == MAIN_PATH
    }
}

/// 서강대 두 호스트(cyber·eclass)가 빼먹는 중간 인증서 보충(Android `network_security_config`와 같은 자리).
/// 서버는 `*.sogang.ac.kr` 인증서만 보내고 중간 인증서 **Sectigo Public Server Authentication CA OV R36**을 빼먹는다(`openssl verify` 21).
/// 시스템 판단(AIA로 받아 올 수도 있다)이 먼저이고, 실패할 때만 서버가 준 묶음에 앱에 넣은 중간 인증서를 **더해**(신뢰 기준은 바꾸지 않고, 시스템 루트·
/// 기본 SSL 정책·호스트 이름 확인 그대로) 다시 평가한다. 다른 호스트는 손대지 않는다(기본 처리).
/// 서버 인증서가 다른 중간 CA로 바뀌면 여기를 바꾼다(`docs/sogang.md` TLS).
public enum IlosTrust {
    /// SHA-256 65:42:D1:76:BE:D5:0F:19:3C:0C:E2:97:AE:44:EC:D8:A0:A8:6B:EC:2E:DE:68:27:69:34:40:59:B4:E7:85:30 (2021-03-22 ~ 2036-03-21).
    static let INTERMEDIATE_PEM_BODY = """
MIIGTDCCBDSgAwIBAgIQLBo8dulD3d3/GRsxiQrtcTANBgkqhkiG9w0BAQwFADBf
MQswCQYDVQQGEwJHQjEYMBYGA1UEChMPU2VjdGlnbyBMaW1pdGVkMTYwNAYDVQQD
Ey1TZWN0aWdvIFB1YmxpYyBTZXJ2ZXIgQXV0aGVudGljYXRpb24gUm9vdCBSNDYw
HhcNMjEwMzIyMDAwMDAwWhcNMzYwMzIxMjM1OTU5WjBgMQswCQYDVQQGEwJHQjEY
MBYGA1UEChMPU2VjdGlnbyBMaW1pdGVkMTcwNQYDVQQDEy5TZWN0aWdvIFB1Ymxp
YyBTZXJ2ZXIgQXV0aGVudGljYXRpb24gQ0EgT1YgUjM2MIIBojANBgkqhkiG9w0B
AQEFAAOCAY8AMIIBigKCAYEApkMtJ3R06jo0fceI0M52B7K+TyMeGcv2BQ5AVc3j
lYt76TvHIu/nNe22W/RJXX9rWUD/2GE6GF5x0V4bsY7K3IeJ8E7+KzG/TGboySfD
u+F52jqQBbY62ofhYjMeiAbLI02+FqwHeM8uIrUtcX8b2RCxF358TB0NHVccAXZc
FYgZndZCeXxjuca7pJJ20LLUnXtgXcjAE1vY4WvbReW0W6mkeZyNGdmpTcFs5Y+s
yy6LtE5Zocji9J9NlNnReox2RWVyEXpA1ChZ4gqN+ZpVSIQ0HBorVFbBKyhdZyEX
gZgNSNtBRwxqwIzJePJhYd4ZUhO1vk+/uP3nwDk0p95q/j7naXNCSvESnrHPypaB
WRK066nKfPRPi9m9kIOhMdYfS8giFRTcdgL24Ycilj7ecAK9Trh0VbjwouJ4WH+x
bt47u68ZFCD/ac55I0DNHkCpaPruj6e9Rmr7K46wZDAYXuEAqB7tGG/jd6JAA+H2
O44CV98NRsU213f1kScIZntNAgMBAAGjggGBMIIBfTAfBgNVHSMEGDAWgBRWc1hk
lfmSGrASKgRieaFAFYghSTAdBgNVHQ4EFgQU42Z0u3BojSxdTg6mSo+bNyKcgpIw
DgYDVR0PAQH/BAQDAgGGMBIGA1UdEwEB/wQIMAYBAf8CAQAwHQYDVR0lBBYwFAYI
KwYBBQUHAwEGCCsGAQUFBwMCMBsGA1UdIAQUMBIwBgYEVR0gADAIBgZngQwBAgIw
VAYDVR0fBE0wSzBJoEegRYZDaHR0cDovL2NybC5zZWN0aWdvLmNvbS9TZWN0aWdv
UHVibGljU2VydmVyQXV0aGVudGljYXRpb25Sb290UjQ2LmNybDCBhAYIKwYBBQUH
AQEEeDB2ME8GCCsGAQUFBzAChkNodHRwOi8vY3J0LnNlY3RpZ28uY29tL1NlY3Rp
Z29QdWJsaWNTZXJ2ZXJBdXRoZW50aWNhdGlvblJvb3RSNDYucDdjMCMGCCsGAQUF
BzABhhdodHRwOi8vb2NzcC5zZWN0aWdvLmNvbTANBgkqhkiG9w0BAQwFAAOCAgEA
BZXWDHWC3cubb/e1I1kzi8lPFiK/ZUoH09ufmVOrc5ObYH/XKkWUexSPqRkwKFKr
7r8OuG+p7VNB8rifX6uopqKAgsvZtZsq7iAFw04To6vNcxeBt1Eush3cQ4b8nbQR
MQLChgEAqwhuXp9P48T4QEBSksYav7+aFjNySsLYlPzNqVM3RNwvBdvp6vgDtGwc
xlKQZVuuNVIaoYyls8swhxDeSHKpRdxRauTLZ+pl+wGvy0pnrLEJGSz9mOEmfbod
e/XopR2NGqaHJ6bIjyxPu6UtyQGI26En7UAEozACrHz06Nx2jTAY9E6NeB6XuobE
wLK025ZRmvglcURG1BrV24tGHHTgxCe8M3oGlpUSMTKQ2dkgljZVYt+gKdFtWELZ
MuRdi+X3XsrR8LFz+aLUiDRfQqhmw3RxjIyVKvvu9UPYY1nsvxYmFnUSeM+2q1z/
iPUry+xDY9MC6+IhleKT094VKdFVp7LXH42+wvU+17lRolQ2mK2N/nBLVBwaIhib
QXw4VYKwB86Bc6eS6iqsc94KEgD/U4VsjmgfhK+Xp4NM+VYzTTa3QeV3p8xOM0cw
q1p8oZFA+OBcz3FYWpDIe5j0NWKlw9hXsTyPY/HeZUV59akskSOSRSmDfe8wJDPX
58uB9/7lud0G3x0pxQAcffP0ayKavNwDTw4UfJ34cEw=
"""

    static let intermediateDer: Data? = Data(base64Encoded: INTERMEDIATE_PEM_BODY, options: .ignoreUnknownCharacters)

    static let intermediate: SecCertificate? = intermediateDer.flatMap { SecCertificateCreateWithData(nil, $0 as CFData) }

    /// 보충하는 호스트인가.
    public static func applies(_ host: String) -> Bool {
        var h = host.lowercased()
        while h.hasSuffix(".") { h.removeLast() }
        return h == IlosLogin.HOST || h == IlosLogin.ALT_HOST
    }

    /// 인증 요청 하나에 대한 답(URLSession·WKWebView 대리자 공용). 서버 신뢰 확인이 아니거나 두 호스트가 아니면 기본 처리.
    /// shortcut: 평가가 그 자리에서 돈다(대리자 스레드에서 막을 수 있음), 느리면 SecTrustEvaluateAsyncWithError로
    public static func evaluate(_ challenge: URLAuthenticationChallenge) -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        let space = challenge.protectionSpace
        guard space.authenticationMethod == NSURLAuthenticationMethodServerTrust, applies(space.host),
              let trust = space.serverTrust else { return (.performDefaultHandling, nil) }
        if SecTrustEvaluateWithError(trust, nil) { return (.performDefaultHandling, nil) }
        // 보충한 묶음이 시스템 루트·호스트 이름까지 통과했을 때만 이 서버를 믿는다고 답한다(TN2232의 사용자 신뢰 평가 방식).
        // shortcut: 새로 만든 신뢰 객체가 아니라 서버의 것으로 답한다(URLSession이 받는 모양), WKWebView도 받는지는 실기기 확인 전
        guard withIntermediate(trust, host: space.host) != nil else { return (.cancelAuthenticationChallenge, nil) }
        return (.useCredential, URLCredential(trust: trust))
    }

    /// 서버가 준 인증서 묶음 + 중간 인증서로 새 신뢰 객체를 만들어 기본 SSL 정책(그 호스트 이름)으로 평가한다. 통과하면 그 객체, 아니면 nil.
    static func withIntermediate(_ trust: SecTrust, host: String) -> SecTrust? {
        guard let extra = intermediate, let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate], !chain.isEmpty else { return nil }
        var fixed: SecTrust?
        let policy = SecPolicyCreateSSL(true, host as CFString)
        guard SecTrustCreateWithCertificates((chain + [extra]) as CFArray, policy, &fixed) == errSecSuccess, let fixed,
              SecTrustEvaluateWithError(fixed, nil) else { return nil }
        return fixed
    }

    /// 넣어 둔 인증서의 SHA-256(시험용).
    static var intermediateSha256: String? {
        intermediateDer.map { SHA256.hash(data: $0).map { String(format: "%02X", $0) }.joined(separator: ":") }
    }
}

import Foundation
import Testing
@testable import ETLKit

/// 고려대(Canvas, 로그인 세션 쿠키, 디버그 빌드만): 학교 값, 쿠키는 KU 호스트에만, 로그인 도착 판정, 세션 끝 판정.
/// 실제 요청(쿠키 헤더·세션 끝 → EtlAuthException)은 `EtlTokenIssuerTests.koreaClientSendsCookieOnly`(같은 가짜 HTTP, 직렬 실행).
struct KoreaCanvasTests {
    @Test func schoolValues() {
        let k = School.korea
        #expect(k.moodle == nil && k.cookieSession && !k.meal && k.newFileAlerts)
        #expect(!School.snu.cookieSession && !School.yonsei.cookieSession)
        #expect(k.origin == "https://canvas.korea.ac.kr" && k.lmsName == "고려대학교 LMS" && k.lmsLabel == "고려대학교 LMS")
        #expect(k.emblem == "KU" && k.schoolName == "고려대학교" && School.byId("korea") == .korea)
        #expect(k.hiddenTools == ["etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"])
        #expect(k.tokenSettingsUrl == nil)
        #expect(k.courseUrl(5) == "https://canvas.korea.ac.kr/courses/5")
        #expect(k.ownsUrl("https://canvas.korea.ac.kr/courses/1"))
        #expect(!k.ownsUrl("https://myetl.snu.ac.kr/courses/1") && !k.ownsUrl("http://canvas.korea.ac.kr/courses/1"))
        #expect(k.lms("eTL이 준 분포, 서울대 eTL(Canvas) 도구") == "고려대학교 LMS가 준 분포, 고려대학교 LMS 도구")
        #expect(k.authRejected("원래 문구") == "고려대학교 LMS 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요")
        #expect(k.authNoticeTitle == "고려대학교 LMS에 다시 로그인해 주세요")
        // 고려대는 토큰을 보이지 않는다(웹 로그인, 2026-12-06 사용자 결정). 서울대 문구는 그대로.
        #expect(k.lms("eTL 토큰이 없어요, eTL 토큰, 다른 대화") == "고려대학교 LMS 로그인 정보가 없어요, 고려대학교 LMS 로그인 정보, 다른 대화")
        #expect(School.snu.lms("eTL 토큰, 다른 대화") == "eTL 토큰, 다른 대화")
        #expect(!k.noLoginError.contains("토큰") && !k.authNoticeTitle.contains("토큰") && !k.authNoticeText.contains("토큰"))
        #expect(School.snu.noLoginError == "eTL 토큰이 저장되어 있지 않습니다. 앱에서 토큰을 먼저 저장하세요.")
        #expect(SchoolMode.tokenKey(.korea) == "korea_session_blob")
        #expect(SchoolMode.tokenKey(.snu) == "token_blob" && SchoolMode.tokenKey(.yonsei) == "yonsei_token_blob")
    }

    /// 세션 쿠키는 canvas.korea.ac.kr(https, 기본 포트, 사용자 정보 없음)에만, Authorization 없이. 서울대 토큰은 그대로 Bearer.
    @Test func cookieGoesOnlyToKuHost() {
        let h = EtlClient.authHeader("a=1; b=2", cookie: true, url: "https://canvas.korea.ac.kr/api/v1/users/self", origin: KoreaCanvas.ORIGIN)
        #expect(h?.name == "Cookie" && h?.value == "a=1; b=2")
        for other in ["https://lms.korea.ac.kr/x", "https://canvas.korea.ac.kr:8443/x", "http://canvas.korea.ac.kr/x",
                      "https://u:p@canvas.korea.ac.kr/x", "https://files.korea.ac.kr/f", "https://bucket.s3.amazonaws.com/x",
                      "https://canvas.korea.ac.kr.evil.example/x", "https://myetl.snu.ac.kr/api/v1/x"] {
            #expect(EtlClient.authHeader("a=1", cookie: true, url: other, origin: KoreaCanvas.ORIGIN)?.name == nil, "\(other)")
        }
        let snu = EtlClient.authHeader("tok", cookie: false, url: "https://myetl.snu.ac.kr/api/v1/x", origin: EtlClient.BASE_URL)
        #expect(snu?.name == "Authorization" && snu?.value == "Bearer tok")
        #expect(EtlClient.authHeader("tok", cookie: false, url: "https://bucket.s3.amazonaws.com/x", origin: EtlClient.BASE_URL)?.name == nil)
    }

    @Test func loginSheetNavigation() {
        #expect(KoreaCanvas.navigation("https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true") == .load)
        #expect(KoreaCanvas.navigation("https://canvas.korea.ac.kr/login") == .load)
        #expect(KoreaCanvas.navigation("https://www.google.com/") == .browser)
        #expect(KoreaCanvas.navigation("https://myetl.snu.ac.kr/") == .browser)
        #expect(KoreaCanvas.navigation("http://lms.korea.ac.kr/") == .block)
        #expect(KoreaCanvas.navigation("javascript:alert(1)") == .block)
        #expect(EtlLoginLogic.navigation("https://lms.korea.ac.kr/") == .browser) // 서울대 시트 규칙은 그대로
        #expect(KoreaCanvas.isKoreaHost("korea.ac.kr") && KoreaCanvas.isKoreaHost("Canvas.Korea.ac.kr."))
        #expect(!KoreaCanvas.isKoreaHost("notkorea.ac.kr") && !KoreaCanvas.isKoreaHost("korea.ac.kr.evil.example"))
    }

    /// 로그인을 마치고 Canvas(또는 앞 화면)의 로그인 밖 화면에 오면 후보. 로그인·SSO 중간 단계, 다른 호스트·포트·http는 아니다.
    @Test func loginLandingDetection() {
        for yes in ["https://canvas.korea.ac.kr/", "https://canvas.korea.ac.kr/courses/1", "https://lms.korea.ac.kr/",
                    "https://CANVAS.korea.ac.kr:443/?login_success=1"] {
            #expect(KoreaCanvas.isLoggedInCandidate(yes), "\(yes)")
        }
        for no in [nil, "https://canvas.korea.ac.kr/login", "https://canvas.korea.ac.kr/login/canvas", "https://canvas.korea.ac.kr/logout",
                   "https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true", "https://canvas.korea.ac.kr/xn-sso/callback",
                   "http://canvas.korea.ac.kr/", "https://canvas.korea.ac.kr:8443/", "https://u@canvas.korea.ac.kr/",
                   "https://sso.korea.ac.kr/", "https://canvas.korea.ac.kr.evil.example/", "https://myetl.snu.ac.kr/"] {
            #expect(!KoreaCanvas.isLoggedInCandidate(no), "\(no ?? "nil")")
        }
    }

    /// 세션 끝: 401 unauthenticated(한국어 메시지에 "권한"이 있어도), 로그인 관문으로 가는 리다이렉트. 권한 없음 401·다른 리다이렉트는 아니다.
    @Test func sessionEndedDetection() {
        let req = KoreaCanvas.SELF_URL
        #expect(KoreaCanvas.sessionEnded(code: 401, location: nil, lowerBody: #"{"status":"unauthenticated","errors":[{"message":"사용자 권한 부여가 필요합니다"}]}"#, requestUrl: req))
        #expect(!KoreaCanvas.sessionEnded(code: 401, location: nil, lowerBody: #"{"status":"unauthorized"}"#, requestUrl: req))
        #expect(KoreaCanvas.sessionEnded(code: 302, location: "https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true", lowerBody: "", requestUrl: req))
        #expect(KoreaCanvas.sessionEnded(code: 302, location: "/login", lowerBody: "", requestUrl: req))
        #expect(KoreaCanvas.sessionEnded(code: 303, location: "https://canvas.korea.ac.kr/login/canvas", lowerBody: "", requestUrl: req))
        #expect(!KoreaCanvas.sessionEnded(code: 302, location: "https://canvas.korea.ac.kr/api/v1/users/7", lowerBody: "", requestUrl: req))
        #expect(!KoreaCanvas.sessionEnded(code: 302, location: "https://evil.example/login", lowerBody: "", requestUrl: req))
        #expect(KoreaCanvas.isLoginRedirect("https://sso.korea.ac.kr/auth", from: req))
        #expect(!KoreaCanvas.isLoginRedirect("https://files.korea.ac.kr/f/1?sf_verifier=x", from: req)) // 파일 호스트는 관문이 아니다
        #expect(!KoreaCanvas.isLoginRedirect("https://lms.korea.ac.kr/", from: req))
        #expect(!KoreaCanvas.sessionEnded(code: 302, location: nil, lowerBody: "", requestUrl: req))
        #expect(!KoreaCanvas.sessionEnded(code: 200, location: "https://lms.korea.ac.kr/xn-sso/gw.php", lowerBody: "", requestUrl: req))
        #expect(!KoreaCanvas.sessionEnded(code: 403, location: nil, lowerBody: "unauthenticated", requestUrl: req))
    }

    @Test func cookieShape() {
        #expect(KoreaCanvas.isPlausibleCookie("_normandy_session=abc; log_session_id=def"))
        for bad in ["", "nocookie", " a=1", "a=1 ", "a=1\r\nX-Evil: y", "a=값", String(repeating: "a=1;", count: 3000)] {
            #expect(!KoreaCanvas.isPlausibleCookie(bad), "\(bad.prefix(20))")
        }
    }
}

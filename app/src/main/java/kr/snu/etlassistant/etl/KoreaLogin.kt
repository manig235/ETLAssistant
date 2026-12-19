package kr.snu.etlassistant.etl

import kr.snu.etlassistant.onboarding.EtlLoginLogic

/** 웹 로그인 세션 쿠키로 붙는 학교의 로그인 화면 규칙(고려대 [KoreaLogin], 서강대 [IlosLogin]). `KoreaLoginActivity`가 학교에 맞춰 쓴다. */
interface CookieLoginSite {
    val lmsName: String
    /** 로그인 화면을 처음 여는 주소. */
    val startUrl: String
    /** 로그인 뒤 쿠키를 읽을 주소(`CookieManager.getCookie`는 경로가 맞는 쿠키만 준다: ILOS `JSESSIONID`는 `Path=/ilos`). */
    val cookieUrl: String
    fun navigation(rawUrl: String): EtlLoginLogic.Nav
    fun isLanding(rawUrl: String?): Boolean
}

/**
 * 고려대 LMS(2026-12-06, debug 전용 껍데기)의 순수 규칙. 고려대 LMS는 Canvas(`mylms.korea.ac.kr`, 2026-12-07 실기기: SSO가 여기로 돌아오고 세션 쿠키도 이 호스트; `canvas.korea.ac.kr`은 쿠키가 안 붙음)이고 로그인은 Xinics SSO 게이트웨이
 * (`lms.korea.ac.kr/xn-sso/gw.php`)를 거친다(익명 요청으로 확인, 계정 확인 전).
 *
 * 액세스 토큰을 발급할 수 있는지 몰라 로그인 세션 쿠키를 쓴다(사용자 결정): 앱 안 로그인 화면에서 사용자가 직접 로그인 →
 * Canvas 화면(로그인·SSO 중간 단계가 아닌 곳)에 오면 그 호스트의 쿠키를 잡아 `GET /api/v1/users/self`로 확인 → Keystore에 암호화 저장.
 * 이후 [EtlClient]는 그 쿠키를 [ORIGIN]에만 `Cookie`로 보낸다([EtlClient.cookieAuth]).
 */
object KoreaLogin : CookieLoginSite {
    const val ORIGIN = "https://mylms.korea.ac.kr"
    const val HOST = "mylms.korea.ac.kr"
    const val START_URL = "$ORIGIN/login"
    /** 공개 첫 화면(lms.korea.ac.kr) 제목 "고려대학교 LMS". */
    const val LMS_NAME = "고려대학교 LMS"

    /** 로그인 화면에서 여는 주소: korea.ac.kr과 그 하위 도메인의 https만. */
    fun isKoreaHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == "korea.ac.kr" || h.endsWith(".korea.ac.kr")
    }

    override val lmsName = LMS_NAME
    override val startUrl = START_URL
    override val cookieUrl = ORIGIN

    override fun navigation(rawUrl: String): EtlLoginLogic.Nav = EtlLoginLogic.navigation(rawUrl, ::isKoreaHost)

    /** 로그인을 마치고 Canvas 화면에 돌아온 것 같은 주소(맞아도 실제 로그인 여부는 쿠키로 `users/self`를 불러 확인한다). */
    override fun isLanding(rawUrl: String?): Boolean = EtlLoginLogic.isLoggedInCandidate(rawUrl, HOST)
}

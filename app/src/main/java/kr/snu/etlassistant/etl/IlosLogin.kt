package kr.snu.etlassistant.etl

import kr.snu.etlassistant.onboarding.EtlLoginLogic
import java.net.URI

/**
 * 서강대학교 eClass(ILOS, 2026-12-19) 웹 로그인의 순수 규칙. 로그인 화면은 `cyber.sogang.ac.kr/ilos/main/member/login_form.acl`
 * (익명 GET 200 확인, 양식은 같은 호스트의 `/ilos/lo/login.acl`로 보내고 SAINT(`saint.sogang.ac.kr`) 링크도 있다).
 * 사용자가 앱 안 로그인 화면에서 **직접** 로그인해 메인(`/ilos/main/main_form.acl`)에 오면 그 호스트 쿠키를 잡아 확인·저장한다(고려대와 같은 화면).
 *
 * `eclass.sogang.ac.kr`도 같은 서버지만 쿠키는 호스트마다 따로라, 로그인 양식이 보내는 `cyber`만 쓴다(eclass로 착지하면 연결하지 않는다).
 */
object IlosLogin : CookieLoginSite {
    const val HOST = "cyber.sogang.ac.kr"
    const val ORIGIN = "https://$HOST"
    const val START_URL = "$ORIGIN/ilos/main/member/login_form.acl"
    const val MAIN_PATH = "/ilos/main/main_form.acl"
    const val MAIN_URL = "$ORIGIN$MAIN_PATH"
    const val LMS_NAME = "서강대학교 eClass"

    override val lmsName = LMS_NAME
    override val startUrl = START_URL
    override val cookieUrl = MAIN_URL // JSESSIONID는 Path=/ilos라 origin만으로는 안 나온다

    /** 로그인 화면에서 여는 주소: sogang.ac.kr과 그 하위 도메인(SAINT 포함)의 https만. */
    fun isSogangHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == "sogang.ac.kr" || h.endsWith(".sogang.ac.kr")
    }

    override fun navigation(rawUrl: String): EtlLoginLogic.Nav = EtlLoginLogic.navigation(rawUrl, ::isSogangHost)

    /** 로그인을 마치고 eClass 메인에 왔다(맞아도 실제 로그인 여부는 쿠키로 메인을 다시 읽어 확인한다). */
    override fun isLanding(rawUrl: String?): Boolean {
        val u = runCatching { URI(rawUrl?.trim() ?: return false) }.getOrNull() ?: return false
        return u.scheme.equals("https", true) && u.host.equals(HOST, true) && u.rawUserInfo == null &&
            (u.port == -1 || u.port == 443) && u.rawPath == MAIN_PATH
    }
}

package kr.snu.etlassistant.etl

import java.net.URI
import java.net.URLDecoder

/**
 * 앱 안 학교 화면(`notify/MoodleBrowserActivity`, 2026-12-06)의 순수 규칙. 연세대 LearnUs·KAIST KLMS 링크를 외부 브라우저 대신
 * 저장된 웹 세션 쿠키로 로그인된 채 연다. 로그인 화면으로 가면 그 자리에서 다시 로그인하고, 끝나면 쿠키를 새로 저장하고 원래 글로 한 번 돌아간다.
 */
object MoodleBrowse {

    enum class Go { IN_APP, BROWSER, EXTERNAL_APP, BLOCK }

    /** 이 주소를 앱 안 학교 화면이 맡는가(그 학교 사이트 호스트의 https). 앱의 링크 공통 진입점이 쓴다. */
    fun opens(url: String?, site: MoodleLogin.Site?): Boolean = site != null && site.uri(url) != null

    /**
     * 화면 안 이동: 학교 도메인(사이트·SSO, 로그인 화면과 같은 목록)의 https는 안에서, 그 밖의 https는 시스템 브라우저로,
     * 인증 앱 스킴은 인증 앱으로, 나머지(http·file·javascript·토큰 스킴 등)는 막는다.
     */
    fun go(url: String, site: MoodleLogin.Site): Go = when (MoodleLogin.navigation(url, site)) {
        MoodleLogin.Nav.LOAD -> Go.IN_APP
        MoodleLogin.Nav.EXTERNAL_APP -> Go.EXTERNAL_APP
        MoodleLogin.Nav.TOKEN -> Go.BLOCK
        MoodleLogin.Nav.BLOCK -> if (plainHttps(url)) Go.BROWSER else Go.BLOCK
    }

    private fun plainHttps(url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        return u.scheme.equals("https", true) && !u.host.isNullOrEmpty() && u.rawUserInfo == null
    }

    fun isLoginPage(url: String?, site: MoodleLogin.Site): Boolean {
        val u = runCatching { URI(url?.trim() ?: return false) }.getOrNull() ?: return false
        return u.scheme.equals("https", true) && u.host != null && MoodleBoard.isLogin(u, site)
    }

    enum class After { NONE, LOGIN, SAVE, SAVE_AND_RETURN }

    /**
     * 페이지가 끝났을 때 할 일. 로그인 화면이면 [After.LOGIN](표시). 로그인 화면을 지난 뒤([sawLogin]) 사이트의 일반 화면에 오면 로그인을 마친 것:
     * 쿠키를 저장하고, 아직 돌아간 적 없고([returned]) 지금 화면이 원래 주소가 아니면 원래 주소로 한 번 간다(LearnUs는 로그인 뒤 홈으로 보낸다).
     */
    fun after(url: String, sawLogin: Boolean, returned: Boolean, target: String, site: MoodleLogin.Site): After = when {
        isLoginPage(url, site) -> After.LOGIN
        !sawLogin || !MoodleLogin.isLanding(url, site) -> After.NONE
        returned || url.substringBefore('#') == target.substringBefore('#') -> After.SAVE
        else -> After.SAVE_AND_RETURN
    }

    /** 저장된 쿠키(`a=1; b=2`)를 WebView에 넣을 줄로: 사이트 호스트 전용, 경로 /, Secure. 이상한 조각은 버린다. */
    fun seedCookies(cookie: String?): List<String> = (cookie ?: "").split(';').map { it.trim() }
        .filter { c -> c.indexOf('=') > 0 && c.none { it == '\r' || it == '\n' || it == ',' } }
        .map { "$it; Path=/; Secure" }

    /**
     * 다시 로그인한 뒤 저장할 쿠키: 같은 이름이 여럿이면(넣어 둔 옛 세션과 새 세션) 나중 것만 남긴다
     * (WebView `getCookie`는 같은 경로면 만든 순서대로 준다).
     */
    fun latestPerName(cookie: String?): String? {
        val parts = (cookie ?: "").split(';').map { it.trim() }.filter { it.indexOf('=') > 0 }
        if (parts.isEmpty()) return null
        val byName = LinkedHashMap<String, String>()
        for (p in parts) {
            val name = p.substringBefore('=')
            byName.remove(name)
            byName[name] = p
        }
        return byName.values.joinToString("; ")
    }

    /** 받은 파일 이름: Content-Disposition의 `filename*=UTF-8''…` → `filename="…"`(퍼센트 인코딩이면 풂) → 주소 마지막 조각(확장자 있고 .php 아님). 모르면 null. */
    fun fileName(disposition: String?, url: String): String? {
        if (disposition != null) {
            Regex("""filename\*\s*=\s*([\w-]+)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(disposition)?.let { m ->
                decode(m.groupValues[2].trim().trim('"'), m.groupValues[1])?.takeIf { it.isNotBlank() }?.let { return it }
            }
            Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(disposition)?.let { m ->
                val raw = m.groupValues[1].ifEmpty { m.groupValues[2].trim() }
                (if ('%' in raw) decode(raw, "UTF-8") else raw)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        val last = runCatching { URI(url).rawPath }.getOrNull()?.substringAfterLast('/').orEmpty()
        return decode(last, "UTF-8")?.takeIf { '.' in it && !it.endsWith(".php", true) }
    }

    private fun decode(s: String, charset: String): String? = runCatching { URLDecoder.decode(s.replace("+", "%2B"), charset) }.getOrNull()
}

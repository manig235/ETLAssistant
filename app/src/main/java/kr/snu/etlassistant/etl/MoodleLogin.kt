package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/**
 * 학교 Moodle(연세대 LearnUs) 로그인의 순수 규칙(안드로이드 API 없음, JVM 단위 테스트 대상).
 * 디버그 확인 화면(`debug/LearnUsProbeActivity`)에서 기기로 확인한 흐름을 옮겼다:
 * 로그인 화면 → 학교 SSO → 사이트 화면으로 가려는 순간 막고 `launch.php` → `<스킴>://token=`을 가로채 서명 확인.
 *
 * 토큰·privatetoken은 로그·오류·toString에 넣지 않는다. 로그용 주소는 [logUrl](쿼리 없음).
 */
object MoodleLogin {

    /**
     * 학교 사이트. 학교마다 다른 것은 모두 여기 값으로만 둔다(코드에 학교 가정을 넣지 않는다).
     * [domains]는 WebView가 여는 도메인(하위 포함), [ssoDomains]는 로그인(SSO)으로 보는 도메인(사이트 호스트 제외).
     */
    class Site(
        val id: String, val label: String, val base: String, val domains: List<String>, val ssoDomains: List<String>,
        /** 로그인 첫 화면. launch.php는 로그인하지 않은 새 세션에서 바로 "Plugin not enabled or configured"를 낸다(typeoflogin=1). */
        loginPath: String,
        /** 화면·오류 문구의 LMS 이름(예 "LearnUs"). */
        val lmsName: String = label,
        /** 로그인 버튼의 학교 로그인 이름(예 "연세포털 로그인으로 연결"). */
        val ssoName: String = label,
        /** 과목 idnumber → [EtlLogic.termRank]가 읽는 학기 이름(예 "2026년 2학기"). 모르면 null(그 과목은 이번 학기로 보지 않는다). */
        val termName: (idnumber: String) -> String? = { null },
        /** 학교 공식 LMS 앱 패키지(앱 안 학교 화면의 "앱으로 열기"; 글로 바로 가는 딥링크는 없어 실행만). 매니페스트 `<queries>`에도 넣는다. */
        val appPackage: String? = null,
    ) {
        val host: String = URI(base).host
        val loginUrl = base + loginPath
        val publicConfigUrl = "$base/lib/ajax/service-nologin.php?info=tool_mobile_get_public_config&lang=ko"
        val restUrl = "$base/webservice/rest/server.php?moodlewsrestformat=json"

        fun allows(host: String?) = underDomain(host, domains)
        fun isSso(host: String?) = underDomain(host, ssoDomains) && !host.equals(this.host, true)
        /** https의 이 사이트 호스트(기본 포트, 사용자 정보 없음) 주소면 URI. */
        fun uri(raw: String?): URI? {
            val u = try { URI(raw?.trim() ?: return null) } catch (_: Exception) { return null }
            return u.takeIf { it.scheme.equals("https", true) && it.host.equals(host, true) && it.rawUserInfo == null && it.port in listOf(-1, 443) }
        }
        override fun toString() = id
    }

    /** 연세대: 과목 idnumber 앞이 `YYYY_TT`(TT 10·11·20·21 = 1학기·여름·2학기·겨울, 수강편람과 같음). */
    val YONSEI = Site(
        "yonsei", "연세대 LearnUs", "https://ys.learnus.org", listOf("yonsei.ac.kr", "learnus.org"), listOf("yonsei.ac.kr"), "/login.php",
        lmsName = "LearnUs", ssoName = "연세포털",
        termName = { MoodleCanvas.yearCodeTerm(it, mapOf(10 to "1학기", 11 to "여름학기", 20 to "2학기", 21 to "겨울학기")) },
        appPackage = "kr.coursemos.yonsei",
    )

    /**
     * KAIST KLMS(Moodle 3.9): 로그인은 `/login/ssologin.php` → sso.kaist.ac.kr(2단계 인증) → klms 첫 화면(여기서 막고 launch.php).
     * 과목 idnumber 앞이 `YYYY_N`(예 `2026_3_CS.10001_`). N 1·2·3·4 = 봄·여름·가을·겨울은 공개 자료로 본 추정이다(기기 재확인 필요).
     */
    val KAIST = Site(
        "kaist", "KAIST KLMS", "https://klms.kaist.ac.kr", listOf("kaist.ac.kr"), listOf("sso.kaist.ac.kr"), "/login/ssologin.php",
        lmsName = "KLMS", ssoName = "KAIST 통합인증",
        termName = { MoodleCanvas.yearCodeTerm(it, mapOf(1 to "1학기", 2 to "여름학기", 3 to "2학기", 4 to "겨울학기")) },
        appPackage = "com.kaist.lms",
    )

    private fun underDomain(host: String?, domains: List<String>): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return domains.any { h == it || h.endsWith(".$it") }
    }

    const val PUBLIC_CONFIG_BODY = """[{"index":0,"methodname":"tool_mobile_get_public_config","args":{}}]"""
    const val DEFAULT_SCHEME = "moodlemobile"

    /** launch.php에 차례로 넣어 볼 서비스 이름. public config가 enablemobilewebservice=0이라 첫째가 꺼져 있을 수 있다. */
    val SERVICES = listOf("moodle_mobile_app", "local_mobile")

    fun launchUrl(site: Site, service: String, passport: String, scheme: String): String =
        "${site.base}/admin/tool/mobile/launch.php?service=${enc(service)}&passport=${enc(passport)}&urlscheme=${enc(scheme)}"

    // ---- WebView 이동 ----------------------------------------------------------------

    enum class Nav { LOAD, TOKEN, EXTERNAL_APP, BLOCK }

    private val BLOCKED_SCHEMES = setOf(
        "http", "file", "content", "javascript", "data", "blob", "filesystem", "about", "chrome", "view-source", "ws", "wss", "ftp",
    )
    private val SCHEME_RE = Regex("[a-z][a-z0-9+.-]*")

    fun navigation(rawUrl: String, site: Site): Nav {
        val url = rawUrl.trim()
        val scheme = url.substringBefore(':', "").lowercase()
        if (!SCHEME_RE.matches(scheme)) return Nav.BLOCK
        if (scheme == "https") {
            val uri = try { URI(url) } catch (_: Exception) { return Nav.BLOCK }
            if (uri.rawUserInfo != null) return Nav.BLOCK
            return if (site.allows(uri.host)) Nav.LOAD else Nav.BLOCK
        }
        if (scheme in BLOCKED_SCHEMES) return Nav.BLOCK
        // launch.php의 `<스킴>://token=<base64>`. 사이트가 스킴을 강제할 수 있어 스킴 이름은 가리지 않는다.
        if (url.substringAfter(':').startsWith("//token=")) return Nav.TOKEN
        return Nav.EXTERNAL_APP
    }

    private val TRANSIENT = listOf("login", "logout", "sso", "passni", "auth", "saml", "cas", "callback", "launch.php", "/lib/", "/theme/", "pluginfile")

    /**
     * SSO를 마치고 사이트 화면(대시보드 등)으로 가려는 주소인가. 로그인·SSO 처리 단계 주소는 아니다.
     * 이 이동을 막고 곧바로 launch.php를 열어야 Moodle 세션의 "방금 로그인함" 표시가 남아 있다
     * (typeoflogin=1이면 launch.php는 그 표시가 있을 때만 토큰을 준다. 일반 페이지를 한 번 그리면 지워진다).
     */
    fun isLanding(rawUrl: String, site: Site): Boolean {
        val uri = site.uri(rawUrl) ?: return false
        val path = (uri.rawPath ?: "").lowercase()
        return TRANSIENT.none { it in path }
    }

    fun isLaunchPage(rawUrl: String?, site: Site): Boolean =
        (site.uri(rawUrl)?.rawPath ?: "").endsWith("/admin/tool/mobile/launch.php")

    /** 로그용: https면 호스트+경로(쿼리 없이), [hostOnly]면 호스트만, 그 밖은 스킴만. 토큰 주소는 스킴만 남는다. */
    fun logUrl(rawUrl: String?, hostOnly: Boolean = false): String {
        val url = rawUrl?.trim() ?: return "(null)"
        val scheme = url.substringBefore(':', "").lowercase().take(20)
        if (scheme != "https") return "$scheme:…"
        return try {
            val uri = URI(url)
            if (hostOnly) "https://${uri.host}" else "https://${uri.host}${uri.rawPath ?: ""}".take(120)
        } catch (_: Exception) {
            "https:…"
        }
    }

    // ---- public config ---------------------------------------------------------------

    /** 토큰 주소에 쓰일 스킴과 서명 확인에 쓸 사이트 주소들. */
    class PublicConfig(val scheme: String, val siteUrls: List<String>)

    /** `tool_mobile_get_public_config` 응답에서 스킴·사이트 주소. 읽지 못하면 기본값. */
    fun publicConfig(body: String, site: Site): PublicConfig {
        val data = publicConfigData(body) ?: return PublicConfig(DEFAULT_SCHEME, listOf(site.base))
        val forced = listOf("forcedurlscheme", "urlscheme").firstNotNullOfOrNull { k -> data.optString(k, "").takeIf { SCHEME_RE.matches(it) } }
        val sites = listOf("wwwroot", "httpswwwroot").mapNotNull { k -> data.optString(k, "").takeIf { it.startsWith("https://") } }
        return PublicConfig(forced ?: DEFAULT_SCHEME, (sites + site.base).distinct())
    }

    /** 성공한 public config 응답의 `data`(오류·다른 모양이면 null). */
    fun publicConfigData(body: String): JSONObject? = try {
        (JSONTokener(body.trim()).nextValue() as? JSONArray)?.optJSONObject(0)?.takeIf { !it.optBoolean("error", true) }?.optJSONObject("data")
    } catch (_: JSONException) {
        null
    }

    // ---- launch.php 토큰 --------------------------------------------------------------

    sealed class Launch {
        /**
         * [token]은 메모리에만. toString에 넣지 않는다. privatetoken(웹 세션을 다시 여는 값)은 앱이 쓰지 않아 버리고
         * 있었는지만 남긴다.
         */
        class Ok(val token: String, val hadPrivateToken: Boolean, val scheme: String) : Launch() {
            override fun toString() = "Ok(scheme=$scheme, privatetoken=${if (hadPrivateToken) "있었음(버림)" else "없음"})"
        }
        data class Bad(val reason: String) : Launch()
    }

    private val TOKEN_RE = Regex("[A-Za-z0-9]{16,128}")

    /** `<스킴>://token=<base64(md5(siteurl+passport):::token[:::privatetoken])>`를 풀고 앞부분 서명을 확인한다. */
    fun parseLaunch(url: String, passport: String, siteUrls: Collection<String>): Launch {
        val parts = when (val d = decodeLaunch(url)) {
            is DecodedLaunch.Bad -> return d.bad
            is DecodedLaunch.Parts -> d.parts
        }
        if (siteUrls.none { md5Hex(it + passport).equals(parts[0], ignoreCase = true) }) return Launch.Bad("서명 불일치")
        if (!TOKEN_RE.matches(parts[1])) return Launch.Bad("토큰 모양 다름(길이 ${parts[1].length})")
        return Launch.Ok(parts[1], parts.getOrNull(2)?.let { TOKEN_RE.matches(it) } == true, url.substring(0, url.indexOf("://token=")).lowercase().take(40))
    }

    /** 서명 확인 전의 조각들(디버그 확인 화면이 privatetoken을 꺼낼 때도 쓴다). toString에 값이 없다. */
    sealed class DecodedLaunch {
        class Parts(val parts: List<String>) : DecodedLaunch() { override fun toString() = "Parts(${parts.size})" }
        class Bad(val bad: Launch.Bad) : DecodedLaunch()
    }

    fun decodeLaunch(url: String): DecodedLaunch {
        val at = url.indexOf("://token=")
        if (at <= 0) return DecodedLaunch.Bad(Launch.Bad("token= 없음"))
        val b64 = url.substring(at + 9).trim().trimEnd('/', '#')
            .replace("%3D", "=", true).replace("%2B", "+", true).replace("%2F", "/", true)
        val raw = try { Base64.getDecoder().decode(b64) } catch (_: IllegalArgumentException) { return DecodedLaunch.Bad(Launch.Bad("base64 아님")) }
        val parts = String(raw, Charsets.UTF_8).split(":::")
        if (parts.size < 2) return DecodedLaunch.Bad(Launch.Bad("형식 다름(조각 ${parts.size}개)"))
        return DecodedLaunch.Parts(parts)
    }

    fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    internal fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

package io.github.manig235.lmsprobe

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/**
 * 순수 규칙(안드로이드 API 없음, JVM 단위 시험 대상). etl-android의 `etl/MoodleLogin.kt`·`debug/LearnUsProbeLogic.kt`에서 복사했다(일회용 도구라 중복 허용).
 *
 * 결과 줄에 들어가는 것: HTTP 상태, Moodle errorcode, 함수 이름, 개수, 값의 꼴(9/A/a), 호스트 이름, 경로의 꼴.
 * 과목명·이름·학번·점수·URL 쿼리·토큰 같은 값은 여기서 나가는 문자열에 넣지 않는다.
 */
object ProbeLogic {

    class Site(val id: String, val label: String, val base: String, val domains: List<String>, loginPath: String) {
        val host: String = URI(base).host
        val loginUrl = base + loginPath
        val publicConfigUrl = "$base/lib/ajax/service-nologin.php?info=tool_mobile_get_public_config&lang=ko"
        val restUrl = "$base/webservice/rest/server.php?moodlewsrestformat=json"

        fun allows(host: String?) = underDomain(host, domains)
        /** 사이트 호스트가 아닌 허용 도메인 = 로그인(SSO) 쪽으로 본다. */
        fun isSso(host: String?) = allows(host) && !host.equals(this.host, true)
        fun uri(raw: String?): URI? {
            val u = try { URI(raw?.trim() ?: return null) } catch (_: Exception) { return null }
            return u.takeIf { it.scheme.equals("https", true) && it.host.equals(host, true) && it.rawUserInfo == null && it.port in listOf(-1, 443) }
        }
        override fun toString() = id
    }

    val KAIST = Site("kaist", "KAIST KLMS", "https://klms.kaist.ac.kr", listOf("kaist.ac.kr"), "/login/ssologin.php")
    val YONSEI = Site("yonsei", "연세대 LearnUs", "https://ys.learnus.org", listOf("yonsei.ac.kr", "learnus.org"), "/login.php")

    private fun underDomain(host: String?, domains: List<String>): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return domains.any { h == it || h.endsWith(".$it") }
    }

    const val PUBLIC_CONFIG_BODY = """[{"index":0,"methodname":"tool_mobile_get_public_config","args":{}}]"""
    const val DEFAULT_SCHEME = "moodlemobile"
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
        if (url.substringAfter(':').startsWith("//token=")) return Nav.TOKEN
        return Nav.EXTERNAL_APP
    }

    private val TRANSIENT = listOf("login", "logout", "sso", "passni", "auth", "saml", "cas", "callback", "launch.php", "/lib/", "/theme/", "pluginfile")

    /** SSO를 마치고 사이트 화면(대시보드 등)으로 가려는 주소인가. 이 이동을 막고 곧바로 launch.php를 연다(typeoflogin=1). */
    fun isLanding(rawUrl: String, site: Site): Boolean {
        val path = (site.uri(rawUrl)?.rawPath ?: return false).lowercase()
        return TRANSIENT.none { it in path }
    }

    fun isLaunchPage(rawUrl: String?, site: Site): Boolean =
        (site.uri(rawUrl)?.rawPath ?: "").endsWith("/admin/tool/mobile/launch.php")

    /** 결과용 호스트: https면 `https://호스트`, 그 밖은 스킴만. */
    fun hostOnly(rawUrl: String?): String {
        val url = rawUrl?.trim() ?: return "(null)"
        val scheme = url.substringBefore(':', "").lowercase().filter { it.isLetterOrDigit() || it in "+.-" }.take(20)
        if (scheme != "https") return "$scheme:…"
        return try { "https://${URI(url).host}" } catch (_: Exception) { "https:…" }
    }

    private val SEGMENT_RE = Regex("[A-Za-z0-9_.-]{1,40}")

    /**
     * 결과용 주소 꼴: 호스트 + 경로 조각(숫자만이면 `{n}`, 이상하거나 긴 조각 `{x}`, `;jsessionid=…` 같은 matrix 인자는 뺌). 쿼리는 버린다.
     */
    fun pathShape(rawUrl: String?): String {
        val url = rawUrl?.trim() ?: return "(null)"
        if (!url.startsWith("https:", true)) return hostOnly(url)
        val uri = try { URI(url) } catch (_: Exception) { return "https:…" }
        val segs = (uri.rawPath ?: "").split('/').drop(1).take(8).map { raw ->
            val seg = raw.substringBefore(';')
            when {
                seg.isEmpty() -> ""
                seg.all(Char::isDigit) -> "{n}"
                SEGMENT_RE.matches(seg) && seg.count(Char::isDigit) < 6 -> seg
                else -> "{x}"
            }
        }
        return "https://${uri.host}/" + segs.joinToString("/")
    }

    // ---- launch.php 토큰 --------------------------------------------------------------

    sealed class Launch {
        /** [token]·[privateToken]은 메모리에만. toString에 넣지 않는다. privatetoken은 자동 로그인 키를 받는 데 한 번만 쓴다. */
        class Ok(val token: String, val scheme: String, val privateToken: String? = null) : Launch() {
            override fun toString() = "Ok(scheme=$scheme, privatetoken=${if (privateToken != null) "있음" else "없음"})"
        }
        data class Bad(val reason: String) : Launch()
    }

    private val TOKEN_RE = Regex("[A-Za-z0-9]{16,128}")

    /** `<스킴>://token=<base64(md5(siteurl+passport):::token[:::privatetoken])>`를 풀고 서명을 확인한다. privatetoken은 모양이 맞을 때만 메모리로. */
    fun parseLaunch(url: String, passport: String, siteUrls: Collection<String>): Launch {
        val at = url.indexOf("://token=")
        if (at <= 0) return Launch.Bad("token= 없음")
        val b64 = url.substring(at + 9).trim().trimEnd('/', '#')
            .replace("%3D", "=", true).replace("%2B", "+", true).replace("%2F", "/", true)
        val raw = try { Base64.getDecoder().decode(b64) } catch (_: IllegalArgumentException) { return Launch.Bad("base64 아님") }
        val parts = String(raw, Charsets.UTF_8).split(":::")
        if (parts.size < 2) return Launch.Bad("형식 다름(조각 ${parts.size}개)")
        if (siteUrls.none { md5Hex(it + passport).equals(parts[0], ignoreCase = true) }) return Launch.Bad("서명 불일치")
        if (!TOKEN_RE.matches(parts[1])) return Launch.Bad("토큰 모양 다름(길이 ${parts[1].length})")
        return Launch.Ok(parts[1], url.substring(0, at).lowercase().take(40), parts.getOrNull(2)?.takeIf { TOKEN_RE.matches(it) })
    }

    fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    // ---- public config ---------------------------------------------------------------

    class PublicConfig(val lines: List<String>, val scheme: String, val siteUrls: List<String>)

    fun publicConfig(code: Int, body: String, site: Site): PublicConfig {
        val data = try {
            (JSONTokener(body.trim()).nextValue() as? JSONArray)?.optJSONObject(0)?.takeIf { !it.optBoolean("error", true) }?.optJSONObject("data")
        } catch (_: JSONException) {
            null
        }
        if (data == null) {
            val why = parse(body)?.let { moodleError((it as? JSONArray)?.optJSONObject(0)?.optJSONObject("exception") ?: it) ?: "모양 다름" } ?: nonJson(body)
            return PublicConfig(listOf("public config: HTTP $code $why"), DEFAULT_SCHEME, listOf(site.base))
        }
        val forced = listOf("forcedurlscheme", "urlscheme").firstNotNullOfOrNull { k -> data.optString(k, "").takeIf { SCHEME_RE.matches(it) } }
        val sites = listOf("wwwroot", "httpswwwroot").mapNotNull { k -> data.optString(k, "").takeIf { it.startsWith("https://") } }
        fun v(k: String) = if (data.has(k)) data.opt(k)?.toString().orEmpty().filter { it.isLetterOrDigit() || it in "_,.:-" }.take(120) else "(없음)"
        val lines = listOf(
            "public config: HTTP $code ok",
            "  typeoflogin=${v("typeoflogin")}, enablewebservices=${v("enablewebservices")}, enablemobilewebservice=${v("enablemobilewebservice")}, maintenanceenabled=${v("maintenanceenabled")}",
            "  wwwroot ${if (sites.isEmpty()) "없음" else if (sites.all { it.trimEnd('/') == site.base }) "같음" else "다름"}, launchurl ${if (data.optString("launchurl").isNotEmpty()) "있음" else "없음"}, " +
                "identityproviders ${data.optJSONArray("identityproviders")?.length() ?: 0}개, 스킴 ${forced ?: "기본($DEFAULT_SCHEME)"}",
            "  disabledfeatures=${v("tool_mobile_disabledfeatures").ifEmpty { "(빈 값)" }}",
        )
        return PublicConfig(lines, forced ?: DEFAULT_SCHEME, (sites.map { it.trimEnd('/') } + site.base).distinct())
    }

    // ---- REST 응답 --------------------------------------------------------------------

    /** [data]는 다음 호출에만(메모리), [summary]는 결과용(`ok`·errorcode·JSON 아님). */
    class Outcome(val data: Any?, val summary: String)

    fun rest(code: Int, body: String): Outcome {
        val json = parse(body) ?: return Outcome(null, "HTTP $code ${nonJson(body)}")
        moodleError(json)?.let { return Outcome(null, "HTTP $code $it") }
        return Outcome(json, "HTTP $code ok")
    }

    private val CODE_RE = Regex("[A-Za-z0-9_\\\\.:-]{1,100}")

    /** Moodle 오류면 errorcode·exception만(message·debuginfo는 값이 섞일 수 있어 뺀다). */
    fun moodleError(json: Any?): String? {
        val o = json as? JSONObject ?: return null
        if (!o.has("errorcode") && !o.has("exception")) return null
        fun clean(k: String) = o.optString(k, "").takeIf { CODE_RE.matches(it) } ?: "?"
        return "오류 errorcode=${clean("errorcode")} exception=${clean("exception")}"
    }

    private val TITLE_RE = Regex("(?is)<title[^>]*>(.*?)</title>")

    /** JSON이 아닌 응답(웹 방화벽 등): 길이와 HTML 제목만. */
    fun nonJson(body: String): String = "JSON 아님(${body.length}자" + (title(TITLE_RE.find(body)?.groupValues?.get(1))?.let { ", 제목 '$it'" } ?: "") + ")"

    fun title(raw: String?): String? = raw?.replace(Regex("\\s+"), " ")?.trim()?.filter { !it.isISOControl() }?.take(60)?.ifEmpty { null }

    private fun parse(body: String): Any? = try {
        JSONTokener(body.trim()).nextValue().takeIf { it is JSONObject || it is JSONArray }
    } catch (_: JSONException) {
        null
    }

    // ---- 결과 줄 ----------------------------------------------------------------------

    val INTERESTING = listOf(
        "core_enrol_get_users_courses", "mod_assign_get_assignments", "mod_assign_get_submission_status", "core_course_get_contents",
        "gradereport_overview_get_course_grades", "gradereport_user_get_grade_items", "core_calendar_get_action_events_by_timesort",
        "tool_mobile_get_autologin_key",
    )
    private val NAME_RE = Regex("[a-z0-9_]{1,100}")

    fun siteInfoLines(info: JSONObject): List<String> {
        val arr = info.optJSONArray("functions") ?: JSONArray()
        val names = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> NAME_RE.matches(n) } }.toSet()
        val release = info.optString("release", "").filter { it in ' '..'~' }.take(40).ifEmpty { "?" }
        return listOf("  release=$release, 함수 ${names.size}개") + INTERESTING.map { "  $it: ${if (it in names) "예" else "아니오"}" }
    }

    /** 값의 꼴만: 대문자 A, 소문자 a, 숫자 9, 한글 가, 구분 기호(-_./()[] 공백)는 그대로, 그 밖은 ?. 30자까지. */
    fun shapeOf(v: String): String = v.take(30).map {
        when (it) {
            in 'A'..'Z' -> 'A'
            in 'a'..'z' -> 'a'
            in '0'..'9' -> '9'
            in '가'..'힣' -> '가'
            in "-_./()[] " -> it
            else -> '?'
        }
    }.joinToString("") + if (v.length > 30) "…" else ""

    fun courseLines(courses: JSONArray): List<String> {
        val list = (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }
        fun field(k: String): String {
            val vals = list.map { if (it.isNull(k)) "" else it.optString(k, "").trim() }
            val shapes = vals.filter { it.isNotEmpty() }.groupingBy { shapeOf(it) }.eachCount().entries
                .sortedWith(compareBy({ -it.value }, { it.key })).take(5).joinToString(", ") { "${it.key} ×${it.value}" }
            return "  $k: 빈 값 ${vals.count { it.isEmpty() }}, 꼴 ${shapes.ifEmpty { "(없음)" }}"
        }
        return listOf("  과목 ${list.size}개", field("idnumber"), field("shortname"))
    }

    fun ids(arr: JSONArray?): List<Long> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optLong("id", 0L)?.takeIf { id -> id > 0 } }

    /** startdate가 가장 늦은 과목(같으면 ID 큰 것). 메모리에만. */
    fun latestCourse(courses: JSONArray): Long? =
        (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }.filter { it.optLong("id", 0L) > 0 }
            .maxWithOrNull(compareBy({ it.optLong("startdate", 0L) }, { it.optLong("id") }))?.getLong("id")

    fun assignmentLine(result: Any?): String {
        val courses = (result as? JSONObject)?.optJSONArray("courses") ?: return "  응답 모양 다름"
        val n = (0 until courses.length()).sumOf { courses.optJSONObject(it)?.optJSONArray("assignments")?.length() ?: 0 }
        return "  과목 ${courses.length()}개에서 과제 ${n}개"
    }

    private val MODNAME_RE = Regex("[a-z0-9_]{1,40}")

    fun contentsLine(sections: Any?): String {
        val arr = sections as? JSONArray ?: return "  응답 모양 다름"
        val mods = (0 until arr.length()).flatMap { i ->
            val m = arr.optJSONObject(i)?.optJSONArray("modules") ?: JSONArray()
            (0 until m.length()).mapNotNull { m.optJSONObject(it) }
        }
        val counts = mods.groupingBy { it.optString("modname", "").takeIf { n -> MODNAME_RE.matches(n) } ?: "#" }.eachCount().entries
            .sortedWith(compareBy({ -it.value }, { it.key })).joinToString(", ") { "${it.key}=${it.value}" }
        return "  섹션 ${arr.length()}개, 모듈 ${mods.size}개: ${counts.ifEmpty { "(없음)" }}"
    }

    /** startdate 늦은 과목 순(같으면 ID 큰 것). 메모리에만. */
    fun coursesLatestFirst(courses: JSONArray): List<Long> =
        (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }.filter { it.optLong("id", 0L) > 0 }
            .sortedWith(compareBy<JSONObject>({ -it.optLong("startdate", 0L) }, { -it.optLong("id") })).map { it.getLong("id") }

    /** 과목 내용의 [mod] 모듈 (이름, view.php 주소)(사이트 안만). 둘 다 메모리에만: 이름은 [BoardHtml.isNotice] 판정에만. */
    fun boards(sections: JSONArray, site: Site, mod: String = "courseboard"): List<Pair<String, String>> =
        (0 until sections.length()).flatMap { i ->
            val m = sections.optJSONObject(i)?.optJSONArray("modules") ?: JSONArray()
            (0 until m.length()).mapNotNull { m.optJSONObject(it) }
        }.filter { it.optString("modname") == mod }
            .mapNotNull { m -> m.optString("url", "").takeIf { u -> u.startsWith("${site.base}/mod/$mod/view.php?") }?.let { m.optString("name", "") to it } }

    /** 학교별 게시판 모듈 이름. */
    fun boardMod(site: Site): String = if (site.id == "kaist") "courseboard" else "ubboard"

    /** Moodle HTML 오류 화면의 문서 링크 `error/<component>/<code>`. */
    fun htmlErrorCode(html: String): String? = Regex("""/error/([A-Za-z0-9_]{1,60}/[A-Za-z0-9_]{1,60})""").find(html)?.groupValues?.get(1)

    fun gradesLine(result: Any?): String =
        (result as? JSONObject)?.optJSONArray("grades")?.let { "  과목 성적 ${it.length()}개" } ?: "  응답 모양 다름"

    // ---- 요청 본문 ----------------------------------------------------------------------

    /** REST 인자를 Moodle form 모양으로: `{"courseids":[1,2]}` → `courseids[0]=1&courseids[1]=2`. */
    fun form(args: JSONObject): String {
        val out = mutableListOf<Pair<String, String>>()
        fun flatten(prefix: String, v: Any?) {
            when (v) {
                is JSONObject -> for (k in v.keys()) flatten(if (prefix.isEmpty()) k else "$prefix[$k]", v.opt(k))
                is JSONArray -> for (i in 0 until v.length()) flatten("$prefix[$i]", v.opt(i))
                else -> out += prefix to v.toString()
            }
        }
        flatten("", args)
        return out.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
    }

    fun restBody(token: String, fn: String, args: JSONObject): String =
        "wstoken=${enc(token)}&wsfunction=${enc(fn)}" + form(args).let { if (it.isEmpty()) "" else "&$it" }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

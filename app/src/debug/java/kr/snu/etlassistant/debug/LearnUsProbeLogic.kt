package kr.snu.etlassistant.debug

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kr.snu.etlassistant.etl.MoodleCanvas
import kr.snu.etlassistant.etl.MoodleLogin as M
import java.net.URI
import java.net.URLEncoder

/**
 * 디버그 빌드 전용 "LMS 로그인 확인"(연세대 LearnUs·KAIST KLMS, [LearnUsProbeActivity])의 순수 규칙(JVM 단위 테스트 대상).
 *
 * 로그·화면에 남기는 것은 [summarize]가 만든 **키 이름 구조와 배열 개수**, Moodle errorcode, 함수 이름, 사이트 설정 값,
 * 과목 idnumber 앞의 `연도_학기`, 주소의 꼴([fileUrlShape])뿐이다.
 * 과목명·과제명·점수·이름·학번·파일명·URL 쿼리 값·토큰 같은 값은 여기서 나가는 문자열에 들어가지 않는다.
 */
object LearnUsProbeLogic {


    val YONSEI = M.YONSEI
    val KAIST = M.Site("kaist", "KAIST KLMS", "https://klms.kaist.ac.kr", listOf("kaist.ac.kr"), listOf("kaist.ac.kr"), "/login/ssologin.php")

    /** 인텐트 `site` 값. 없으면 연세대, 모르는 값이면 null. */
    fun site(id: String?): M.Site? = if (id == null) YONSEI else listOf(YONSEI, KAIST).firstOrNull { it.id == id.trim().lowercase() }

    fun ajaxUrl(site: M.Site, sesskey: String, function: String): String =
        "${site.base}/lib/ajax/service.php?sesskey=${enc(sesskey)}&info=${enc(function)}"

    // ---- public config ---------------------------------------------------------------

    class PublicConfig(val lines: List<String>, val scheme: String, val siteUrls: List<String>)

    /** `tool_mobile_get_public_config` 응답에서 로그할 설정 값(개인정보 아님)과 쓸 스킴·사이트 주소([M.publicConfig]). */
    fun publicConfig(body: String, site: M.Site): PublicConfig {
        val cfg = M.publicConfig(body, site)
        val data = M.publicConfigData(body)
            ?: return PublicConfig(listOf("public config: ${summarizeAjax(body).summary}"), cfg.scheme, cfg.siteUrls)
        val keys = data.keys().asSequence().toList().sorted()
        val lines = mutableListOf("public config keys: ${keys.joinToString(",") { safeKey(it) }}")
        for (k in listOf("wwwroot", "httpswwwroot", "launchurl", "typeoflogin", "enablewebservices", "enablemobilewebservice", "authnoneenabled", "maintenanceenabled", "tool_mobile_disabledfeatures")) {
            if (data.has(k)) lines += "  $k=${data.opt(k).toString().take(200)}"
        }
        lines += "  identityproviders=${data.optJSONArray("identityproviders")?.length() ?: "(없음)"}"
        lines += "  forced scheme=${if (cfg.scheme != M.DEFAULT_SCHEME) cfg.scheme else "(없음 → ${M.DEFAULT_SCHEME})"}"
        return PublicConfig(lines, cfg.scheme, cfg.siteUrls)
    }

    // ---- launch.php 토큰 --------------------------------------------------------------

    sealed class Launch {
        /** [token]·[privateToken]은 메모리에만. toString에 넣지 않는다. */
        class Ok(val token: String, val privateToken: String?, val scheme: String) : Launch() {
            val hadPrivateToken get() = privateToken != null
            override fun toString() = "Ok(scheme=$scheme, privatetoken=${if (privateToken != null) "있음(메모리)" else "없음"})"
        }
        data class Bad(val reason: String) : Launch()
    }

    /** [M.parseLaunch]로 서명을 확인하고, 이 확인 화면만 쓰는 privatetoken(자동 로그인 시험)을 메모리로 꺼낸다. */
    fun parseLaunch(url: String, passport: String, siteUrls: Collection<String>): Launch = when (val r = M.parseLaunch(url, passport, siteUrls)) {
        is M.Launch.Bad -> Launch.Bad(r.reason)
        is M.Launch.Ok -> Launch.Ok(r.token, if (r.hadPrivateToken) (M.decodeLaunch(url) as? M.DecodedLaunch.Parts)?.parts?.getOrNull(2) else null, r.scheme)
    }

    // ---- 응답 요약 ---------------------------------------------------------------------

    /** [data]는 다음 호출에 쓸 값(메모리에만), [summary]는 로그·화면용(키 구조·개수·errorcode만). */
    class Outcome(val data: Any?, val summary: String)

    /** REST(server.php) 응답. 오류는 `{"exception","errorcode","message"}`. */
    fun summarizeRest(body: String): Outcome {
        val json = parse(body) ?: return Outcome(null, nonJson(body))
        moodleError(json)?.let { return Outcome(null, it) }
        return Outcome(json, summarize(json))
    }

    /** AJAX(service.php, service-nologin.php) 응답. `[{"error":false,"data":…}]` 또는 `[{"error":true,"exception":{…}}]`. */
    fun summarizeAjax(body: String): Outcome {
        val json = parse(body) ?: return Outcome(null, nonJson(body))
        if (json is JSONObject) return Outcome(null, moodleError(json) ?: "error ${summarize(json)}")
        val first = (json as? JSONArray)?.optJSONObject(0) ?: return Outcome(null, "응답 모양 다름 ${summarize(json)}")
        if (first.optBoolean("error", false)) return Outcome(null, moodleError(first.optJSONObject("exception") ?: first) ?: "error")
        val data = first.opt("data")
        return Outcome(data, summarize(data))
    }

    private val CODE_RE = Regex("[A-Za-z0-9_\\\\.:-]{1,100}")

    /** Moodle 오류면 "error errorcode=… exception=…"(message·debuginfo는 값이 섞일 수 있어 뺀다). */
    fun moodleError(json: Any?): String? {
        val o = json as? JSONObject ?: return null
        if (!o.has("errorcode") && !o.has("exception")) return null
        fun clean(k: String) = o.optString(k, "").takeIf { CODE_RE.matches(it) } ?: "?"
        return "error errorcode=${clean("errorcode")} exception=${clean("exception")}"
    }

    private val TITLE_RE = Regex("(?is)<title[^>]*>(.*?)</title>")

    /** JSON이 아닌 응답(웹 방화벽·오류 화면 등): 길이와 HTML 제목만(60자, 제어 문자 없이). */
    private fun nonJson(body: String): String {
        val title = TITLE_RE.find(body)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.filter { !it.isISOControl() }?.take(60)
        return "JSON 아님(${body.length}자" + (title?.let { ", title='$it'" } ?: "") + ")"
    }

    private fun parse(body: String): Any? = try {
        JSONTokener(body.trim()).nextValue().takeIf { it is JSONObject || it is JSONArray }
    } catch (_: JSONException) {
        null
    }

    private sealed interface Shape
    private data class Obj(val fields: Map<String, Shape>) : Shape
    private data class Arr(val count: Int, val elem: Shape?) : Shape
    private data class Leaf(val types: Set<String>) : Shape

    private val NULL_LEAF = Leaf(setOf("null"))
    private val KEY_RE = Regex("[A-Za-z_][A-Za-z0-9_]{0,48}")

    /** 키 이름이 값처럼 생기면(숫자, 한글, 공백, 너무 김) `#`로 바꾼다. 과목명 같은 값이 키로 쓰인 응답에서 새지 않게. */
    fun safeKey(k: String): String = if (KEY_RE.matches(k)) k else "#"

    /**
     * JSON 값의 **키 구조와 배열 개수만** 문자열로. 값은 타입(str/num/bool/null)으로만 나온다.
     * 배열은 원소들의 구조를 합치고, 같은 자리 배열들의 개수는 더한다: `{courses:[3]{id:num,assignments:[12]{…}}}`.
     */
    fun summarize(v: Any?, maxLen: Int = 12000): String {
        val s = render(shape(v), 0)
        return if (s.length > maxLen) s.take(maxLen) + "…(잘림)" else s
    }

    private fun shape(v: Any?): Shape = when (v) {
        is JSONObject -> {
            val m = sortedMapOf<String, Shape>()
            for (k in v.keys()) {
                val sk = safeKey(k)
                m[sk] = merge(m[sk], shape(v.opt(k)))!!
            }
            Obj(m)
        }
        is JSONArray -> Arr(v.length(), (0 until v.length()).fold(null as Shape?) { acc, i -> merge(acc, shape(v.opt(i))) })
        null, JSONObject.NULL -> NULL_LEAF
        is Boolean -> Leaf(setOf("bool"))
        is Number -> Leaf(setOf("num"))
        is String -> Leaf(setOf("str"))
        else -> Leaf(setOf("?"))
    }

    private fun merge(a: Shape?, b: Shape?): Shape? = when {
        a == null -> b
        b == null -> a
        a == NULL_LEAF && b !is Leaf -> b
        b == NULL_LEAF && a !is Leaf -> a
        a is Obj && b is Obj -> Obj((a.fields.keys + b.fields.keys).associateWith { merge(a.fields[it], b.fields[it])!! }.toSortedMap())
        a is Arr && b is Arr -> Arr(a.count + b.count, merge(a.elem, b.elem))
        a is Leaf && b is Leaf -> Leaf(a.types + b.types)
        else -> Leaf(setOf("mixed"))
    }

    private fun render(s: Shape, depth: Int): String = when (s) {
        is Leaf -> s.types.sorted().joinToString("|")
        is Arr -> "[${s.count}]" + (s.elem?.let { render(it, depth + 1) } ?: "")
        is Obj -> if (depth > 8) "{…}" else s.fields.entries.joinToString(",", "{", "}") { (k, v) -> "$k:${render(v, depth + 1)}" }
    }

    // ---- site_info·결과에서 메모리로 쓰는 값 -------------------------------------------------

    private val FUNCTION_RE = Regex("[a-z0-9_]{1,100}")

    /** site_info `functions[].name`(함수 이름은 개인정보 아님). 이상한 이름은 뺀다. */
    fun functionNames(siteInfo: JSONObject): List<String> {
        val arr = siteInfo.optJSONArray("functions") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> FUNCTION_RE.matches(n) } }
    }

    /** 유비온 커스텀으로 보이는 함수 이름. */
    fun ubionNames(names: List<String>): List<String> =
        names.filter { n -> listOf("ubion", "ubboard", "ubonline", "vod").any { it in n.lowercase() } }

    /** 사이트 Moodle 버전(사이트 값, 개인정보 아님). */
    fun release(siteInfo: JSONObject): String =
        siteInfo.optString("release", "").filter { it in ' '..'~' }.take(40).ifEmpty { "?" }

    /** 배열의 각 원소 `id`(과목 ID 등). 다음 호출 인자로만 쓴다. */
    fun ids(arr: JSONArray?): List<Long> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optLong("id", 0L)?.takeIf { id -> id > 0 } }

    fun newsForumCount(forums: Any?): Int {
        val arr = forums as? JSONArray ?: return 0
        return (0 until arr.length()).count { arr.optJSONObject(it)?.optString("type") == "news" }
    }

    // ---- 2차 확인: 과목 꼴, 모듈 종류, 과제 ----------------------------------------------------

    private val CODE_HEAD = Regex("^[A-Z]{3}\\d{4}-\\d{2}-\\d{2}")
    private val CODE_ANY = Regex("[A-Z]{3,4}\\d{4}")

    /** 값의 꼴만: 대문자 A, 소문자 a, 숫자 9, 한글 가, 구분 기호(-_./()[] 공백)는 그대로, 그 밖은 ?. 30자까지. */
    fun shapeOf(v: String): String = v.take(30).map {
        when (it) {
            in 'A'..'Z' -> 'A'
            in 'a'..'z' -> 'a'
            in '0'..'9' -> '9'
            in '\uAC00'..'\uD7A3' -> '가'
            in "-_./()[] " -> it
            else -> '?'
        }
    }.joinToString("") + if (v.length > 30) "…" else ""

    /** 과목 배열의 idnumber·shortname이 학정번호 꼴인지, startdate·enddate가 비었는지·오늘이 그 안인지를 개수와 꼴로만. */
    fun courseFacts(courses: JSONArray, nowSec: Long): List<String> {
        val list = (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }
        fun field(k: String): String {
            val vals = list.map { if (it.isNull(k)) "" else it.optString(k, "").trim() }
            val head = vals.count { CODE_HEAD.containsMatchIn(it) }
            val inside = vals.count { !CODE_HEAD.containsMatchIn(it) && CODE_ANY.containsMatchIn(it) }
            val empty = vals.count { it.isEmpty() }
            val shapes = vals.filter { it.isNotEmpty() }.groupingBy { shapeOf(it) }.eachCount().entries
                .sortedByDescending { it.value }.take(6).joinToString(", ") { "${it.key}×${it.value}" }
            return "  $k: 앞이 학정번호 꼴 $head, 중간에 학정번호 꼴 $inside, 빈 값 $empty, 그 밖 ${vals.size - head - inside - empty} · 꼴 $shapes"
        }
        val start = list.map { it.optLong("startdate", 0L) }
        val end = list.map { it.optLong("enddate", 0L) }
        val inRange = list.indices.count { start[it] <= nowSec && end[it] > 0 && nowSec <= end[it] }
        val openEnded = list.indices.count { start[it] <= nowSec && end[it] == 0L }
        return listOf(
            "과목 ${list.size}개 꼴:",
            field("idnumber"),
            field("shortname"),
            "  startdate=0 ${start.count { it == 0L }}, enddate=0 ${end.count { it == 0L }}, 오늘이 start~end 안 $inRange, 시작 지났고 end=0 $openEnded",
        )
    }

    private val MODNAME_RE = Regex("[a-z0-9_]{1,40}")

    /** Moodle 3.5 기본 활동 모듈. 이 밖은 유비온 등 추가 모듈로 본다. */
    val STANDARD_MODS = setOf(
        "assign", "assignment", "book", "chat", "choice", "data", "feedback", "folder", "forum", "glossary", "imscp", "label",
        "lesson", "lti", "page", "quiz", "resource", "scorm", "survey", "url", "wiki", "workshop",
    )

    private fun modules(contents: List<JSONArray>): Sequence<JSONObject> = sequence {
        for (sections in contents) for (i in 0 until sections.length()) {
            val mods = sections.optJSONObject(i)?.optJSONArray("modules") ?: continue
            for (j in 0 until mods.length()) mods.optJSONObject(j)?.let { yield(it) }
        }
    }

    private fun modname(m: JSONObject) = m.optString("modname", "").takeIf { MODNAME_RE.matches(it) } ?: "#"

    /** `core_course_get_contents` 결과들의 modname(플러그인 이름)별 개수, 많은 순. */
    fun modCounts(contents: List<JSONArray>): List<Pair<String, Int>> =
        modules(contents).groupingBy { modname(it) }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key to it.value }

    /** 기본 밖 모듈마다 첫 모듈 하나(키 구조 로그용). */
    fun nonStandardSamples(contents: List<JSONArray>): Map<String, JSONObject> =
        modules(contents).filter { modname(it) !in STANDARD_MODS }.groupBy { modname(it) }.mapValues { it.value.first() }.toSortedMap()

    /** [mod] 모듈마다 (이름, view.php 주소)(사이트 안만). 둘 다 메모리에만: 이름은 [BoardHtml.isNotice] 판정에만 쓴다. */
    fun moduleLinks(contents: List<JSONArray>, mod: String, site: M.Site): List<Pair<String, String>> =
        modules(contents).filter { modname(it) == mod }
            .mapNotNull { m -> m.optString("url", "").takeIf { u -> u.startsWith("${site.base}/mod/$mod/view.php?") }?.let { m.optString("name", "") to it } }.toList()

    /** 학교별 게시판 모듈 이름: 연세대 유비온 `ubboard`, KAIST `courseboard`. */
    fun boardMod(site: M.Site): String = if (site.id == "kaist") "courseboard" else "ubboard"

    /** `mod_assign_get_assignments` 결과에서 마감이 있는 첫 과제 ID. */
    fun assignmentWithDue(result: Any?): Long? {
        val courses = (result as? JSONObject)?.optJSONArray("courses") ?: return null
        for (i in 0 until courses.length()) {
            val a = courses.optJSONObject(i)?.optJSONArray("assignments") ?: continue
            for (j in 0 until a.length()) {
                val o = a.optJSONObject(j) ?: continue
                if (o.optLong("duedate", 0L) > 0 && o.optLong("id", 0L) > 0) return o.getLong("id")
            }
        }
        return null
    }

    // ---- 유비온 게시판 HTML 구조 요약 --------------------------------------------------------

    private val HREF_RE = Regex("""\bhref\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
    private val SEGMENT_RE = Regex("[a-z0-9_]{1,30}")
    private val PHP_RE = Regex("[a-z0-9_]{1,40}\\.php")
    private val QKEY_RE = Regex("[A-Za-z_][A-Za-z0-9_\\[\\]]{0,30}")
    private val DATE_DOT = Regex("""\b(19|20)\d{2}\.\s?\d{1,2}\.\s?\d{1,2}\b""")
    private val DATE_DASH = Regex("""\b(19|20)\d{2}-\d{1,2}-\d{1,2}\b""")
    private val UBBOARD_PHP = Regex("""/mod/ubboard/([A-Za-z0-9_/]{1,60}\.php)""")
    /** 따옴표 안의 AMD 모듈 이름만(pluginfile 경로의 `mod_ubboard/attachment` 같은 파일 영역은 빼려고). */
    private val UBBOARD_AMD = Regex("""["'](mod_ubboard/[A-Za-z0-9_]{1,40})["']""")

    /**
     * 링크 주소를 값 없는 꼴로: LearnUs 안이면 경로(숫자 조각 `{n}`, 그 밖 이상한 조각 `{x}`, `.php` 뒤 slash 인자는 `/…`)와 쿼리 키 이름만.
     * 다른 호스트는 `(외부)`, javascript:는 `javascript:`, `#…`은 `#`.
     */
    fun linkPattern(rawHref: String, pageUrl: String): String {
        val href = rawHref.trim().replace("&amp;", "&")
        if (href.isEmpty() || href.startsWith("#")) return "#"
        if (href.startsWith("javascript:", true)) return "javascript:"
        val uri = try { URI(pageUrl).resolve(href.replace(" ", "%20")) } catch (_: Exception) { return "(이상한 주소)" }
        if (!uri.host.equals(URI(pageUrl).host, true)) return "(외부)"
        val segs = mutableListOf<String>()
        for (seg in (uri.rawPath ?: "").split('/').drop(1)) {
            if (segs.lastOrNull()?.endsWith(".php") == true) { segs += "…"; break }
            segs += when {
                seg.isEmpty() -> ""
                seg.all(Char::isDigit) -> "{n}"
                PHP_RE.matches(seg) || SEGMENT_RE.matches(seg) -> seg
                else -> "{x}"
            }
        }
        val keys = (uri.rawQuery ?: "").split('&').filter { it.isNotEmpty() }
            .map { it.substringBefore('=').let { k -> if (QKEY_RE.matches(k)) k else "#" } }.distinct().sorted()
        return "/" + segs.joinToString("/") + if (keys.isEmpty()) "" else "?" + keys.joinToString("&")
    }

    /** 게시판 HTML에서 구조만: 표·행 수, 링크 꼴 상위 10, 날짜 모양 글 수, 쪽 넘김 유무, `/mod/ubboard/` 아래 .php 이름. 글·제목·이름은 없다. */
    fun htmlSummary(html: String, pageUrl: String): List<String> {
        val patterns = HREF_RE.findAll(html).map { linkPattern(it.groupValues[1], pageUrl) }.toList()
        val top = patterns.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).take(10)
        val text = html.replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ").replace(Regex("<[^>]*>"), " ")
        val paging = patterns.count { p -> p.substringAfter('?', "").split('&').any { it == "page" || it == "pg" } }
        return listOf(
            "  HTML ${html.length}자, table ${Regex("(?i)<table\\b").findAll(html).count()}개, tr ${Regex("(?i)<tr\\b").findAll(html).count()}개, form ${Regex("(?i)<form\\b").findAll(html).count()}개",
            "  링크 ${patterns.size}개, 꼴 ${top.size}/${patterns.toSet().size}종:",
        ) + top.map { "    ${it.value} ${it.key}" } + listOf(
            "  날짜 모양 글: yyyy.mm.dd ${DATE_DOT.findAll(text).count()}개, yyyy-mm-dd ${DATE_DASH.findAll(text).count()}개",
            "  쪽 넘김: pagination 클래스 ${if (Regex("(?i)class\\s*=\\s*[\"'][^\"']*(paging|pagination)").containsMatchIn(html)) "있음" else "없음"}, page 쿼리 링크 ${paging}개",
            "  /mod/ubboard/ .php: ${UBBOARD_PHP.findAll(html).map { it.groupValues[1] }.distinct().sorted().joinToString(",").ifEmpty { "(없음)" }}",
            "  AMD mod_ubboard/: ${UBBOARD_AMD.findAll(html).map { it.groupValues[1] }.distinct().sorted().joinToString(",").ifEmpty { "(없음)" }}",
        )
    }

    /** Moodle HTML 오류 화면의 문서 링크 `error/<component>/<code>`. */
    fun htmlErrorCode(html: String): String? = Regex("""/error/([A-Za-z0-9_]{1,60}/[A-Za-z0-9_]{1,60})""").find(html)?.groupValues?.get(1)

    /** 쿠키 이름만(값 없이). */
    fun cookieNames(names: Collection<String>): String = names.map { safeKey(it) }.distinct().sorted().joinToString(",").ifEmpty { "(없음)" }

    // ---- 저장한 토큰으로 다시 확인: 일정, 학기, 파일 받기, vod -------------------------------------

    /** 배열 원소의 [key] 값(플러그인·종류 이름 꼴만, 그 밖은 `#`, 없으면 `(없음)`)별 개수, 많은 순. */
    fun countBy(arr: JSONArray, key: String): String =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .groupingBy { o -> if (o.isNull(key)) "(없음)" else o.optString(key).takeIf { MODNAME_RE.matches(it) } ?: "#" }
            .eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).joinToString(", ") { "${it.key}=${it.value}" }.ifEmpty { "(0개)" }

    /** 연세대 학기 코드 10·11·20·21(수강편람과 같음)이 정규 학기. 80·99 같은 그 밖 코드(비교과 등으로 보임)는 같은 해에서도 뒤로. */
    private fun termRank(year: Int, code: Int) = year * 1000 + (if (code in setOf(10, 11, 20, 21)) 500 else 0) + code

    /** 과목을 `연도_학기`별 과목 ID로, 최신 학기 먼저. 꼴이 아닌 과목은 키 null(맨 뒤). 과목 ID는 메모리에만. */
    fun coursesByTerm(courses: JSONArray): List<Pair<String?, List<Long>>> =
        (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }.filter { it.optLong("id", 0L) > 0 }
            .groupBy({ if (it.isNull("idnumber")) null else MoodleCanvas.term(it.optString("idnumber")) }, { it.getLong("id") })
            .entries.sortedByDescending { (t, _) -> t?.split('_')?.let { termRank(it[0].toInt(), it[1].toInt()) } ?: -1 }
            .map { it.key to it.value }

    /** 받을 파일: 주소(토큰 없이, 메모리에만)와 contents의 filesize. toString에 주소가 없다. */
    class FileRef(val url: String, val size: Long?)

    fun firstModule(contents: JSONArray, mod: String): JSONObject? = modules(listOf(contents)).firstOrNull { modname(it) == mod }

    /** 과목 내용에서 첫 [mod] 모듈 중 `contents[0].fileurl`이 있는 것. */
    fun firstFile(contents: JSONArray, mod: String): FileRef? =
        modules(listOf(contents)).filter { modname(it) == mod }.firstNotNullOfOrNull { m ->
            val f = m.optJSONArray("contents")?.optJSONObject(0)
            f?.optString("fileurl", "")?.takeIf { it.isNotEmpty() }?.let { FileRef(it, f.optLong("filesize", -1L).takeIf { s -> s >= 0 }) }
        }

    /**
     * 로그용 파일 주소 꼴: 사이트 안이면 경로 조각(숫자 `{n}`, `pluginfile.php` 뒤는 component·filearea만 그대로, 그 밖 `{x}`, 마지막 파일명 `<name>`)과
     * 쿼리 키 이름만(값 없이). 사이트 밖이면 호스트만.
     */
    fun fileUrlShape(raw: String?, site: M.Site): String {
        val uri = site.uri(raw) ?: return M.logUrl(raw, hostOnly = true)
        val segs = (uri.rawPath ?: "").split('/').drop(1)
        var after = -1 // pluginfile.php 뒤 몇 번째 조각(1 contextid, 2 component, 3 filearea)
        val out = segs.mapIndexed { i, seg ->
            if (after >= 0) after++
            when {
                seg.isEmpty() -> ""
                seg.all(Char::isDigit) -> "{n}"
                i == segs.lastIndex && !PHP_RE.matches(seg) -> "<name>"
                after < 0 && PHP_RE.matches(seg) -> seg.also { if (it == "pluginfile.php") after = 0 }
                (after < 0 || after in 2..3) && SEGMENT_RE.matches(seg) -> seg
                else -> "{x}"
            }
        }
        val keys = (uri.rawQuery ?: "").split('&').filter { it.isNotEmpty() }
            .map { it.substringBefore('=').let { k -> if (QKEY_RE.matches(k)) k else "#" } }.distinct().sorted()
        return "https://${site.host}/" + out.joinToString("/") + if (keys.isEmpty()) "" else "?" + keys.joinToString("&")
    }

    /** 파일 첫 4바이트로 PDF/ZIP/기타. */
    fun sniff(head: ByteArray): String {
        val h = head.take(4).map { it.toInt() and 0xff }
        return when {
            h == listOf(0x25, 0x50, 0x44, 0x46) -> "PDF"
            h.size == 4 && h[0] == 0x50 && h[1] == 0x4B && h[2] in listOf(3, 5, 7) && h[3] == h[2] + 1 -> "ZIP"
            else -> "기타"
        }
    }

    private val MEDIA_RE = Regex("[a-z0-9.+-]{1,40}/[a-z0-9.+-]{1,80}")

    /** Content-Type의 형식 부분만(`; name=…` 같은 인자는 뺀다). */
    fun mediaType(raw: String?): String =
        raw?.substringBefore(';')?.trim()?.lowercase()?.takeIf { MEDIA_RE.matches(it) } ?: if (raw == null) "Content-Type 없음" else "Content-Type 이상함"

    /** vod 모듈이 기한 필드를 주는지: 모듈 키 구조, customdata(JSON 문자열이면 푼 키 구조), dates의 개수·dataid(필드 이름). */
    fun vodFacts(m: JSONObject): List<String> {
        val custom = when (val v = m.opt("customdata")) {
            null -> "없음"
            is String -> parse(v)?.let { "JSON ${summarize(it)}" } ?: "str(${v.length}자)"
            else -> summarize(v)
        }
        val dates = m.optJSONArray("dates")?.let { d ->
            "${d.length()}개, dataid " + (0 until d.length()).joinToString(",") { d.optJSONObject(it)?.optString("dataid", "")?.takeIf { s -> s.isNotEmpty() }?.let(::safeKey) ?: "(없음)" }
        }
        return listOf("vod 모듈 키 구조: ${summarize(m)}", "  customdata: $custom", "  dates: ${dates ?: "없음"}")
    }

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

    fun ajaxBody(function: String, args: JSONObject): String =
        JSONArray().put(JSONObject().put("index", 0).put("methodname", function).put("args", args)).toString()

    /** Moodle 페이지 HTML의 `M.cfg` 안 sesskey(메모리에만). */
    fun sesskey(html: String): String? = Regex("\"sesskey\"\\s*:\\s*\"([A-Za-z0-9]{6,64})\"").find(html)?.groupValues?.get(1)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

/** 만료 시험용 토큰 저장 자리(Keystore 별칭·prefs). **연세대 값은 바꾸지 말 것**(이미 저장된 토큰을 새 빌드가 읽어야 한다). */
val M.Site.keyAlias: String get() = if (id == "yonsei") "learnus_probe_key" else "${id}_probe_key"
val M.Site.prefs: String get() = if (id == "yonsei") "learnus_probe" else "${id}_probe"

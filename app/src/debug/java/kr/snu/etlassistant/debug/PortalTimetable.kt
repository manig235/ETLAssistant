package kr.snu.etlassistant.debug

import java.net.URI

/**
 * 디버그 확인용: 연세포털 "내 시간표" 화면 찾기·구조 요약(순수, JVM 시험 대상). [BoardHtml]의 작은 HTML 트리를 쓴다.
 *
 * 나가는 줄: 호스트 + 경로 꼴([at]), 표·행·열 개수, 요일 머리글 유무, 교시·시각 칸 개수, 과목코드 꼴·강의실 꼴 개수, 스크립트가 부르는 경로 꼴.
 * 과목명·강의실·교수명·학번 같은 값은 나가지 않는다. 주소는 메모리에만.
 */
object PortalTimetable {

    const val START = "https://portal.yonsei.ac.kr/"

    /** https의 yonsei.ac.kr 하위만(사용자 정보·다른 포트 없음). 이 확인의 GET은 이 주소들에만. */
    fun allowed(raw: String?): Boolean {
        val u = runCatching { URI(raw?.trim() ?: return false) }.getOrNull() ?: return false
        val h = u.host?.lowercase()?.trimEnd('.') ?: return false
        return u.scheme.equals("https", true) && u.rawUserInfo == null && u.port in listOf(-1, 443) && (h == "yonsei.ac.kr" || h.endsWith(".yonsei.ac.kr"))
    }

    /** 로그용: 허용 주소면 `호스트 + 경로 꼴(쿼리 키만)`, 아니면 호스트(또는 스킴)만. */
    fun at(raw: String?): String {
        val url = raw?.trim() ?: return "(null)"
        val u = runCatching { URI(url) }.getOrNull() ?: return "(이상한 주소)"
        if (!allowed(url)) return if (u.scheme.equals("https", true) && u.host != null) "https://${u.host}(허용 밖)" else "${u.scheme ?: "?"}:…"
        val segs = (u.rawPath ?: "").split('/').drop(1).take(10).map { seg ->
            when {
                seg.isEmpty() -> ""
                seg.all(Char::isDigit) -> "{n}"
                SEG.matches(seg) && !LONG_DIGITS.containsMatchIn(seg) -> seg
                else -> "{x}"
            }
        }
        val keys = (u.rawQuery ?: "").split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=').let { k -> if (QKEY.matches(k)) k else "#" } }.distinct().sorted()
        return u.host + "/" + segs.joinToString("/") + if (keys.isEmpty()) "" else "?" + keys.joinToString("&")
    }

    /** 경로 조각: 이름 꼴(엔드포인트 파일 이름 `selectTimetable.do` 포함)만 그대로. */
    private val SEG = Regex("[A-Za-z_][A-Za-z0-9_-]{0,40}(\\.(do|jsp|json|action|php|asp|aspx|html?|js))?")
    private val LONG_DIGITS = Regex("\\d{3,}")
    private val QKEY = Regex("[A-Za-z_][A-Za-z0-9_\\[\\]]{0,30}")

    private val LOGIN_PATH = Regex("(?i)login|logon|lgin|/sso|signin|passni|/auth")

    /** 로그인을 다시 요구하는 화면인가: 비밀번호 칸이 있거나 주소 경로가 로그인 꼴. 이유를 돌려준다(아니면 null). */
    fun loginWall(html: String, url: String): String? {
        val root = BoardHtml.parse(html)
        if (root.elements.any { it.tag == "input" && it.attrs["type"].equals("password", true) }) return "비밀번호 칸"
        val path = runCatching { URI(url).rawPath }.getOrNull().orEmpty()
        return if (LOGIN_PATH.containsMatchIn(path)) "로그인 꼴 경로" else null
    }

    private val SUBMIT = Regex("""\.submit\s*\(""")

    /** 스스로 제출하는 POST 폼(SSO 중계 등)의 action 꼴. 없으면 null. 우리는 제출하지 않는다. */
    fun autoPost(html: String, url: String): String? {
        val root = BoardHtml.parse(html)
        val post = root.elements.firstOrNull { it.tag == "form" && it.attrs["method"].equals("post", true) } ?: return null
        val code = root.elements.filter { it.tag == "script" || it.tag == "body" }.joinToString(" ") { e -> e.kids.filterIsInstance<String>().joinToString("") + " " + e.attrs["onload"].orEmpty() }
        return if (SUBMIT.containsMatchIn(code)) at(resolve(post.attrs["action"] ?: url, url) ?: url) else null
    }

    private val META_REFRESH = Regex("""(?i)url\s*=\s*['"]?([^'">\s]+)""")
    private val JS_GO = Regex("""(?:(?:window\.|top\.|document\.|self\.)?location(?:\.href)?\s*=|location\.replace\s*\()\s*['"]([^'"]{1,300})['"]""")

    /** 메타 새로고침이나 스크립트의 `location.href='…'`로 넘기는 주소(GET). 메모리용. */
    fun softRedirect(html: String, url: String): String? {
        val root = BoardHtml.parse(html)
        root.elements.firstOrNull { it.tag == "meta" && it.attrs["http-equiv"].equals("refresh", true) }?.attrs?.get("content")
            ?.let { META_REFRESH.find(it)?.groupValues?.get(1) }?.let { return resolve(it, url) }
        val code = root.elements.filter { it.tag == "script" }.joinToString("\n") { it.kids.filterIsInstance<String>().joinToString("") }
        return JS_GO.find(code)?.groupValues?.get(1)?.let { resolve(it, url) }
    }

    /** frame·iframe의 주소들(메모리용). */
    fun frames(html: String, url: String): List<String> =
        BoardHtml.parse(html).elements.filter { it.tag == "frame" || it.tag == "iframe" }.mapNotNull { it.attrs["src"]?.let { s -> resolve(s, url) } }.toList()

    class Link(val shape: String, val url: String?) {
        override fun toString() = shape
    }

    /** 글에 "시간표"가 든 링크: 꼴(로그용)과, 바로 열 수 있는 GET 주소(메모리용, 자바스크립트면 null). */
    fun timetableLinks(html: String, url: String): List<Link> =
        BoardHtml.parse(html).elements.filter { it.tag == "a" || it.tag == "button" || it.tag == "li" && it.attrs.containsKey("onclick") }
            .filter { e -> "시간표" in visible(e) || "시간표" in e.attrs["title"].orEmpty() }
            .map { e ->
                val href = e.attrs["href"].orEmpty()
                val js = listOfNotNull(e.attrs["onclick"], href.takeIf { it.startsWith("javascript:", true) })
                val abs = href.takeIf { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("javascript:", true) }?.let { resolve(it, url) }
                when {
                    abs != null -> Link(at(abs), abs.takeIf(::allowed))
                    js.isNotEmpty() -> Link("자바스크립트 " + js.flatMap { CALL.findAll(it).map { m -> m.groupValues[1] }.toList() }.distinct().take(3).joinToString(","), null)
                    else -> Link("주소 없음", null)
                }
            }.distinctBy { it.shape }.toList()

    private val CALL = Regex("""([A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*)\s*\(""")

    private fun visible(e: BoardHtml.Node): String = buildString {
        fun walk(n: BoardHtml.Node) { for (k in n.kids) if (k is BoardHtml.Node) { if (k.tag != "script") walk(k) } else append(k) }
        walk(e)
    }

    private fun resolve(href: String, base: String): String? =
        runCatching { URI(base).resolve(href.trim().replace(" ", "%20")).toString().substringBefore('#') }.getOrNull()

    private val DAYS = listOf("월", "화", "수", "목", "금", "토")
    private val DAYS_EN = listOf("mon", "tue", "wed", "thu", "fri")
    private val PERIOD = Regex("""^\d{1,2}(교시)?$""")
    private val TIME = Regex("""\d{1,2}:\d{2}""")
    private val CODE = Regex("""\b[A-Z]{3,4}\d{4}(-\d{2}(-\d{2})?)?\b""")
    /** 강의실 꼴: "공학관 123", "B039" 같은 건물+숫자. */
    private val ROOM = Regex("""[가-힣]{1,6}관\s?[A-Z]?\d{2,4}|\b[A-Z]{1,2}\d{3,4}\b""") // 과목코드(영문 3~4자)와 안 겹치게
    private val ENDPOINT = Regex("""['"]((?:https?://[^'"\s]+)?/?[A-Za-z0-9_/.-]+\.(?:do|json|jsp|php|ajax|action|asp|aspx)(?:\?[^'"\s]*)?)['"]|['"](/api/[A-Za-z0-9_/.-]{1,80})['"]""")

    /** 시간표 화면의 구조만. */
    fun summary(html: String, url: String): List<String> {
        val root = BoardHtml.parse(html)
        val tables = root.elements.filter { it.tag == "table" }.toList()
        val out = mutableListOf("  시간표 화면: HTML ${html.length}자, table ${tables.size}개, iframe·frame ${root.elements.count { it.tag == "iframe" || it.tag == "frame" }}개, form ${root.elements.count { it.tag == "form" }}개")
        // 안쪽 표가 바깥 표의 행으로 세지지 않게 자기 표의 행만.
        fun rows(t: BoardHtml.Node) = t.elements.filter { it.tag == "tr" && generateSequence(it.parent) { p -> p.parent }.firstOrNull { p -> p.tag == "table" } === t }.toList()
        for ((i, t) in tables.sortedByDescending { rows(it).size }.take(3).withIndex()) {
            val rs = rows(t)
            val cells = rs.map { r -> r.kids.filterIsInstance<BoardHtml.Node>().filter { it.tag == "td" || it.tag == "th" } }
            val texts = cells.flatten().map { visible(it).replace(Regex("\\s+"), " ").trim() }
            val header = texts.filter { it.length <= 6 }.map { it.lowercase() }
            val days = DAYS.count { d -> header.any { it == d || it == "${d}요일" } } + DAYS_EN.count { d -> header.any { it.startsWith(d) } }
            out += "  표 ${i + 1}: ${BoardHtml.path(t, 3)}, 행 ${rs.size}, 열 최대 ${cells.maxOfOrNull { it.size } ?: 0}, 요일 머리글 ${days}개, " +
                "교시 꼴 칸 ${texts.count { PERIOD.matches(it) }}, 시각(99:99) 칸 ${texts.count { TIME.containsMatchIn(it) }}, " +
                "과목코드 꼴 ${texts.sumOf { CODE.findAll(it).count() }}, 강의실 꼴 ${texts.sumOf { ROOM.findAll(it).count() }}, 빈 칸 ${texts.count { it.isEmpty() }}, rowspan 칸 ${cells.flatten().count { it.attrs.containsKey("rowspan") }}"
        }
        if (tables.isEmpty()) {
            val text = visible(root)
            out += "  표 없음: 글 전체의 과목코드 꼴 ${CODE.findAll(text).count()}, 시각 꼴 ${TIME.findAll(text).count()}, 요일 글자(월~금 한 글자 칸)는 셀 없이 못 셈"
        }
        val code = root.elements.filter { it.tag == "script" }.joinToString("\n") { it.kids.filterIsInstance<String>().joinToString("") }
        val eps = ENDPOINT.findAll(code).map { m -> (m.groups[1] ?: m.groups[2])!!.value }.mapNotNull { resolve(it, url) }.map(::at).distinct().sorted().take(12).toList()
        val srcs = root.elements.filter { it.tag == "script" }.mapNotNull { it.attrs["src"] }.mapNotNull { resolve(it, url) }.map(::at).distinct().take(8).toList()
        out += "  스크립트 안 엔드포인트 꼴: ${eps.joinToString(", ").ifEmpty { "(없음)" }}"
        out += "  외부 스크립트 꼴: ${srcs.joinToString(", ").ifEmpty { "(없음)" }}"
        out += "  JSON/AJAX 흔적: " + listOf("XMLHttpRequest", "\$.ajax", "\$.post", "fetch(", "WebSquare", "nexacro", "axios").filter { it in code }.joinToString(", ").ifEmpty { "(없음)" }
        return out
    }
}

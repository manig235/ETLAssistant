package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Moodle 학교의 공지 게시판(연세대 LearnUs `mod/ubboard`, KAIST KLMS `mod/courseboard`, 2026-12-05) 화면을 읽는 순수 규칙
 * (안드로이드 API 없음, JVM 단위 테스트 대상). 네트워크·저장은 [MoodleNotices].
 *
 * 웹 화면뿐이라(REST에 없음) 로그인 때 잡아 둔 웹 세션 쿠키로 GET한다. 이 파일은 그 GET이 갈 수 있는 주소([allowed]),
 * 목록([list])·글([article]) 화면 읽기, 세션 끝 판정([sessionEnded])만 한다.
 * 목록 GET은 조회수를 올리지 않고 글 GET은 1 올린다(기기 확인). 읽음 처리 POST(`action.php`)는 보내지 않는다.
 * KAIST courseboard의 HTML은 확인하지 못해 표 머리글(번호/제목/작성자/날짜/조회)로 열을 찾는다.
 */
object MoodleBoard {

    val MODULES = setOf("ubboard", "courseboard")

    /** 과목의 게시판 모듈 하나. */
    data class Board(val courseId: Long, val cmid: Long, val module: String, val name: String) {
        fun url(site: MoodleLogin.Site) = "${site.base}/mod/$module/view.php?id=$cmid"
    }

    /** 이름에 "공지"·notice·announcement가 들어간 게시판. */
    fun isNotice(name: String): Boolean = name.lowercase().let { n -> "공지" in n || "notice" in n || "announcement" in n }

    /** `core_course_get_contents` 결과에서 공지 게시판(사용자에게 보이는 것만). */
    fun noticeBoards(courseId: Long, contents: Any?): List<Board> {
        val sections = contents as? JSONArray ?: return emptyList()
        return (0 until sections.length()).mapNotNull { sections.optJSONObject(it)?.optJSONArray("modules") }.flatMap { mods ->
            (0 until mods.length()).mapNotNull { mods.optJSONObject(it) }
        }.mapNotNull { m ->
            val mod = m.optString("modname")
            val name = m.optString("name")
            val cmid = m.optLong("id")
            if (mod !in MODULES || cmid <= 0 || !m.optBoolean("uservisible", true) || !isNotice(name)) null
            else Board(courseId, cmid, mod, name)
        }.distinctBy { it.cmid }
    }

    // ---- 보낼 수 있는 주소 -------------------------------------------------------------------

    private val PATH_RE = Regex("^/mod/(ubboard|courseboard)/([a-z_]{1,40}\\.php)$")
    private val COURSEBOARD_ARTICLE = Regex("^(article|content|read|detail)[a-z_]*\\.php$")
    private val FORBIDDEN = listOf("action", "write", "delete", "edit", "modify", "reply", "comment", "save", "submit", "ajax", "upload", "download", "mark")
    /** 쿼리에 올 수 있는 키(값은 숫자만). 그 밖의 키가 있으면 보내지 않는다. */
    private val QUERY_KEYS = setOf("id", "bwid", "aid", "wid", "articleid", "article_id", "postid", "no", "idx", "bid", "boardid", "cmid", "page", "ls")
    private val ID_KEYS = listOf("bwid", "articleid", "article_id", "aid", "wid", "postid", "idx", "no")

    /** 그 학교 사이트 호스트 https의 게시판 목록·글 화면 GET만. 쿼리는 숫자 값의 정해진 키만. */
    fun allowed(raw: String, site: MoodleLogin.Site): Boolean {
        val u = site.uri(raw) ?: return false
        val m = PATH_RE.matchEntire(u.rawPath ?: return false) ?: return false
        val (mod, file) = m.destructured
        val okFile = file == "view.php" || if (mod == "ubboard") file == "article.php"
            else COURSEBOARD_ARTICLE.matches(file) && FORBIDDEN.none { it in file }
        return okFile && query(u).let { q -> q != null && q.all { (k, v) -> k in QUERY_KEYS && v.isNotEmpty() && v.all(Char::isDigit) } }
    }

    private fun query(u: URI): List<Pair<String, String>>? = (u.rawQuery ?: "").split('&').filter { it.isNotEmpty() }
        .map { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
        .takeIf { q -> q.map { it.first }.distinct().size == q.size }

    /** 글 주소면 (절대 주소, 글 번호). [allowed]이고 view.php가 아니며 글 번호 키가 있어야 한다. */
    fun articleRef(rawHref: String?, pageUrl: String, site: MoodleLogin.Site): Pair<String, Long>? {
        val href = rawHref?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("javascript:", true) } ?: return null
        val abs = runCatching { URI(pageUrl).resolve(href.replace(" ", "%20")) }.getOrNull()?.toString()?.substringBefore('#') ?: return null
        if (!allowed(abs, site) || abs.substringBefore('?').endsWith("/view.php")) return null
        val q = query(URI(abs))?.toMap() ?: return null
        val id = ID_KEYS.firstNotNullOfOrNull { q[it]?.toLongOrNull() }?.takeIf { it > 0 } ?: return null
        return abs to id
    }

    // ---- 세션 끝 ------------------------------------------------------------------------

    private val LOGIN_PAGE = Regex(
        """<body[^>]*\bid\s*=\s*["']page-login|<form[^>]*\baction\s*=\s*["'][^"']*/login(/index|/ssologin)?\.php""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 웹 세션이 끝났는가: 로그인 화면·학교 SSO로 가는 리다이렉트, 또는 200인데 로그인 화면(본문 id `page-login…`, 로그인 폼).
     * 그 밖의 리다이렉트·오류는 끝이 아니다(읽지 못함으로 다룬다).
     */
    fun sessionEnded(code: Int, location: String?, body: String?, pageUrl: String, site: MoodleLogin.Site): Boolean {
        if (code in 300..399) {
            val u = location?.trim()?.let { runCatching { URI(pageUrl).resolve(it) }.getOrNull() } ?: return false
            return isLogin(u, site)
        }
        return code in 200..299 && body != null && LOGIN_PAGE.containsMatchIn(body)
    }

    /** 로그인 화면 주소인가: 학교 SSO, 또는 사이트의 `/login/…`·`…/login.php`. 앱 안 학교 화면([MoodleBrowse])도 쓴다. */
    fun isLogin(u: URI, site: MoodleLogin.Site): Boolean {
        if (!u.host.equals(site.host, true)) return site.isSso(u.host)
        val path = (u.rawPath ?: "").lowercase()
        return "/login/" in path || path.endsWith("/login.php")
    }

    // ---- 목록 ---------------------------------------------------------------------------

    /** 목록 한 줄. [date]는 KST 날짜(모르면 null). */
    data class Row(val id: Long, val title: String, val writer: String?, val date: LocalDate?, val url: String)

    enum class Col(val words: List<String>, val exact: Boolean = false) {
        DATE(listOf("날짜", "작성일", "등록일", "게시일", "일자", "date", "posted")),
        VIEWS(listOf("조회", "views", "view", "hits", "hit")),
        FILE(listOf("첨부", "파일", "file", "attach")),
        TITLE(listOf("제목", "title", "subject")),
        WRITER(listOf("작성자", "글쓴이", "writer", "author", "name", "이름")),
        NUM(listOf("번호", "no", "no.", "순번", "#", "num"), exact = true),
    }

    /** 머리글 칸 글의 열 종류(짧은 글만). */
    fun col(text: String): Col? {
        val t = text.lowercase().replace(Regex("[\\s:：|]"), "")
        if (t.isEmpty() || t.length > 12) return null
        return Col.entries.firstOrNull { c -> c.words.any { if (c.exact) t == it else it in t } }
    }

    /** 머리글이 없을 때의 연세대 ubboard 열(기기에서 본 순서). */
    private val UBBOARD_COLS: List<Col?> = listOf(Col.NUM, Col.TITLE, Col.WRITER, Col.DATE, Col.VIEWS)

    /**
     * 목록 화면의 글 줄(1쪽만). 목록 표를 못 찾으면 null(조용히 비우지 않고 "읽지 못했어요"로 다룬다). 글이 없는 게시판은 빈 목록.
     * 표는 머리글에 제목 열이 있는 것, 없으면 `ubboard_table` 클래스(기본 열 순서).
     */
    fun list(html: String, pageUrl: String, site: MoodleLogin.Site, today: LocalDate): List<Row>? {
        val root = Html.parse(html)
        val tables = root.elements.filter { it.tag == "table" }.toList().sortedByDescending { "ubboard_table" in it.classes }
        var found: List<Row>? = null
        for (t in tables) {
            val rows = t.elements.filter { r -> r.tag == "tr" && generateSequence(r.parent) { it.parent }.firstOrNull { it.tag == "table" } === t }.toList()
            val header = rows.firstOrNull { r -> cells(r).any { it.tag == "th" } }
            val cols = header?.let { h -> cells(h).map { col(it.text()) } }?.takeIf { Col.TITLE in it }
                ?: if ("ubboard_table" in t.classes) UBBOARD_COLS else continue
            // 머리글만 맞는 다른 표(글 링크 없음) 뒤에 진짜 목록이 있을 수 있어, 글이 있는 표를 먼저 쓴다.
            val got = rows.filter { it !== header }.mapNotNull { row(it, cols, pageUrl, site, today) }.distinctBy { it.id }
            if (got.isNotEmpty()) return got
            found = found ?: got
        }
        return found
    }

    private fun cells(row: Html.Node): List<Html.Node> = row.kids.filterIsInstance<Html.Node>().filter { it.tag == "td" || it.tag == "th" }

    private fun row(r: Html.Node, cols: List<Col?>, pageUrl: String, site: MoodleLogin.Site, today: LocalDate): Row? {
        val cs = cells(r)
        val at = { c: Col -> cols.indexOf(c).takeIf { it >= 0 }?.let { cs.getOrNull(it) } }
        val titleCell = at(Col.TITLE) ?: r
        val (anchor, ref) = (titleCell.elements + r.elements).filter { it.tag == "a" }
            .firstNotNullOfOrNull { a -> articleRef(a.attrs["href"], pageUrl, site)?.let { a to it } } ?: return null
        val title = anchor.text().ifEmpty { titleCell.text() }.take(300).ifEmpty { "(제목 없음)" }
        val writer = at(Col.WRITER)?.text()?.let(::unlabel)?.take(60)?.takeIf { it.isNotEmpty() }
        return Row(ref.second, title, writer, at(Col.DATE)?.text()?.let { date(it, today) }, ref.first)
    }

    private val YMD = Regex("((?:19|20)?\\d{2})\\s*[-./]\\s*(\\d{1,2})\\s*[-./]\\s*(\\d{1,2})")
    private val MD = Regex("^(\\d{1,2})\\s*[-./]\\s*(\\d{1,2})\\.?$")
    private val HM = Regex("(\\d{1,2}):(\\d{2})")

    /** "2026-12-05", "2026.12.05", "26-12-05", "12-05"(올해, 미래면 작년), "14:30"(오늘). */
    fun date(text: String, today: LocalDate): LocalDate? {
        val t = text.trim()
        YMD.find(t)?.let { m ->
            val y = m.groupValues[1].toInt().let { if (it < 100) 2000 + it else it }
            return runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        MD.matchEntire(t)?.let { m ->
            val d = runCatching { LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull() ?: return null
            return if (d.isAfter(today)) d.minusYears(1) else d
        }
        return if (HM.matches(t)) today else null
    }

    /** 날짜와 시각(KST). 시각이 없으면 null. */
    fun dateTime(text: String, today: LocalDate): Instant? {
        val d = date(text, today) ?: return null
        val hm = HM.find(text) ?: return null
        val time = runCatching { LocalTime.of(hm.groupValues[1].toInt(), hm.groupValues[2].toInt()) }.getOrNull() ?: return null
        return LocalDateTime.of(d, time).atZone(EtlLogic.KST).toInstant()
    }

    private val LABEL = Regex("^(작성자|글쓴이|작성일|등록일|날짜|조회수?|writer|author|date|hits?|views?)\\s*[:：]?\\s*", RegexOption.IGNORE_CASE)
    private fun unlabel(s: String) = LABEL.replace(s.trim(), "").trim()

    // ---- 글 -----------------------------------------------------------------------------

    /** 글 화면의 제목·작성자·게시 시각·본문 글. */
    class Article(val title: String?, val writer: String?, val postedAt: Instant?, val text: String) {
        override fun toString() = "Article(${text.length}자)" // 값이 로그에 섞이지 않게
    }

    private val BODY_CLASSES = listOf("text_to_html", "board_content", "article_content", "view_content", "content")
    private fun Html.Node.has(names: Collection<String>) = classes.any { it.lowercase() in names }

    /** 본문을 못 찾으면 null. 연세대: `div.ubboard_view > div.well` 안 `div.subject`, `div.info > div.writer|div.date`, `div.content > div.text_to_html`. */
    fun article(html: String, today: LocalDate, maxChars: Int = MAX_TEXT): Article? {
        val root = Html.parse(html)
        val view = root.elements.firstOrNull { e -> e.classes.any { it.endsWith("board_view") } }
            ?: root.elements.firstOrNull { it.attrs["role"] == "main" || it.attrs["id"] == "region-main" } ?: root
        val body = BODY_CLASSES.firstNotNullOfOrNull { name -> view.elements.firstOrNull { it.has(listOf(name)) } } ?: return null
        val outside = view.elements.filter { e -> generateSequence(e) { it.parent }.none { it === body } }.toList()
        val pick = { names: List<String> -> outside.firstOrNull { it.has(names) }?.text()?.let(::unlabel)?.takeIf { it.isNotEmpty() } }
        return Article(
            title = pick(listOf("subject", "title"))?.take(300),
            writer = pick(listOf("writer", "author"))?.take(60),
            postedAt = pick(listOf("date"))?.let { dateTime(it, today) },
            text = Html.blockText(body).take(maxChars),
        )
    }

    const val MAX_TEXT = 4000

    // ---- Canvas 모양 ----------------------------------------------------------------------

    /**
     * Canvas 공지 모양(`SnapshotFetcher.mapAnnouncements`·`Queries.announcementRows`가 읽는 키). 본문을 열지 않았으면 message는 빈 글.
     * 게시 시각은 본문을 열었으면 그 시각, 아니면 목록 날짜의 0시(KST), 날짜도 모르면 null.
     */
    fun canvas(row: Row, courseId: Long, body: String?, postedAt: Instant?): JSONObject = JSONObject()
        .put("id", row.id)
        .put("title", row.title)
        .put("message", body.orEmpty())
        .put("posted_at", (postedAt ?: row.date?.atStartOfDay(EtlLogic.KST)?.toInstant())?.toString() ?: JSONObject.NULL)
        .put("context_code", "course_$courseId")
        .put("html_url", row.url)
        .put("author", JSONObject().put("display_name", row.writer ?: JSONObject.NULL))

    // ---- 아주 작은 HTML 트리(debug/BoardHtml과 같은 방식) ------------------------------------------

    object Html {
        class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
            val kids = mutableListOf<Any>() // Node 또는 글(String)
            val classes: List<String> get() = attrs["class"].orEmpty().split(WS).filter { it.isNotEmpty() }
            val elements: Sequence<Node> get() = sequence { yield(this@Node); for (k in kids) if (k is Node) yieldAll(k.elements) }
            /** 보이는 글(공백 하나로). */
            fun text(): String = buildString {
                fun walk(n: Node) { for (k in n.kids) if (k is Node) walk(k) else append(k).append(' ') }
                walk(this@Node)
            }.replace(WS, " ").trim()
            override fun toString() = tag
        }

        private val WS = Regex("\\s+")
        private val TOKEN = Regex("""<!--.*?-->|<(/?)([A-Za-z][A-Za-z0-9-]*)((?:[^>"']|"[^"]*"|'[^']*')*)>|<[!?][^>]*>|[^<]+|<""", RegexOption.DOT_MATCHES_ALL)
        private val ATTR = Regex("""([A-Za-z_:@][-A-Za-z0-9_:.@]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")
        private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
        private val RAW = setOf("script", "style", "textarea", "template", "noscript")
        private val IMPLIED = mapOf(
            "td" to (setOf("td", "th") to setOf("tr", "table")),
            "th" to (setOf("td", "th") to setOf("tr", "table")),
            "tr" to (setOf("tr") to setOf("table", "tbody", "thead", "tfoot")),
            "thead" to (setOf("thead", "tbody", "tfoot") to setOf("table")),
            "tbody" to (setOf("thead", "tbody", "tfoot") to setOf("table")),
            "li" to (setOf("li") to setOf("ul", "ol")),
            "p" to (setOf("p") to setOf("div", "td", "li", "table")),
        )

        /** 스크립트·스타일 본문은 버린다. 닫는 태그가 빠진 td·tr·li·p는 짐작해 닫는다. */
        fun parse(html: String): Node {
            val root = Node("#root", emptyMap(), null)
            var cur = root
            var pos = 0
            while (pos < html.length) {
                val m = TOKEN.find(html, pos) ?: break
                pos = m.range.last + 1
                val tag = m.groupValues[2].lowercase()
                when {
                    tag.isEmpty() -> if (!m.value.startsWith("<")) cur.kids += decode(m.value)
                    m.groupValues[1] == "/" -> {
                        val open = generateSequence(cur) { it.parent }.firstOrNull { it.tag == tag }
                        if (open?.parent != null) cur = open.parent
                    }
                    else -> {
                        IMPLIED[tag]?.let { (targets, stops) ->
                            val hit = generateSequence(cur) { it.parent }.takeWhile { it.tag !in stops }.firstOrNull { it.tag in targets }
                            if (hit?.parent != null) cur = hit.parent
                        }
                        val raw = m.groupValues[3]
                        val node = Node(tag, attrs(raw), cur)
                        cur.kids += node
                        when {
                            tag in RAW -> {
                                val end = html.indexOf("</$tag", pos, ignoreCase = true)
                                pos = if (end < 0) html.length else html.indexOf('>', end).let { if (it < 0) html.length else it + 1 }
                            }
                            tag !in VOID && !raw.trimEnd().endsWith("/") -> cur = node
                        }
                    }
                }
            }
            return root
        }

        private fun attrs(raw: String): Map<String, String> =
            ATTR.findAll(raw).associate { a -> a.groupValues[1].lowercase() to decode(a.groups[2]?.value ?: a.groups[3]?.value ?: a.groups[4]?.value ?: "") }

        private val ENTITY = Regex("&(#[xX]?[0-9A-Fa-f]{1,6}|[A-Za-z]{2,8});")
        private fun decode(s: String): String = ENTITY.replace(s) { e ->
            when (val n = e.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                else -> if (n.startsWith("#")) runCatching { String(Character.toChars(if (n[1] in "xX") n.substring(2).toInt(16) else n.substring(1).toInt())) }.getOrDefault(" ") else " "
            }
        }

        private val BLOCK = setOf("p", "div", "br", "li", "tr", "table", "ul", "ol", "blockquote", "pre", "h1", "h2", "h3", "h4", "h5", "h6", "hr")

        /** 줄 바꿈을 살린 글(블록 태그마다 줄, 빈 줄은 하나까지). */
        fun blockText(n: Node): String {
            val sb = StringBuilder()
            fun walk(x: Node) {
                for (k in x.kids) when {
                    k is Node && k.tag == "br" -> sb.append('\n')
                    k is Node -> { if (k.tag in BLOCK) sb.append('\n'); walk(k); if (k.tag in BLOCK) sb.append('\n') }
                    else -> sb.append(k)
                }
            }
            walk(n)
            return sb.lines().map { it.replace(WS, " ").trim() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
        }
    }
}

package io.github.manig235.lmsprobe

import java.net.URI

/**
 * 디버그 확인용: 유비온 게시판(연세대 LearnUs `mod/ubboard`, KAIST KLMS `mod/courseboard`) 목록·글 HTML의 **구조만** 요약한다(순수, JVM 시험 대상).
 *
 * 나가는 줄에 들어가는 것: 태그·클래스 이름(긴 숫자가 든 이름은 `#`), 머리글 칸을 역할(번호/제목/작성자/날짜/조회/첨부)로 바꾼 것,
 * 개수, 글자 수 구간, 날짜의 꼴(숫자를 9로), 주소의 꼴([shape]: 경로 조각과 쿼리 **키 이름**만, 파일명은 `<name>`), 폼 입력 이름, 스크립트 함수 이름.
 * 제목·이름·본문·날짜 값·조회수 값·파일명·쿼리 값은 나가지 않는다. 글 주소와 조회수 칸 값은 [ListPage] 안 메모리에만 있고 비교 결과는 바뀜/같음뿐.
 *
 * etl-android `app/src/debug/.../debug/BoardHtml.kt`에서 패키지만 바꿔 복사했다(일회용 도구라 중복 허용). 고치면 둘 다.
 */
object BoardHtml {

    // ---- 아주 작은 HTML 트리(스크립트·스타일 본문은 버림, 닫는 태그가 빠진 td/tr/li는 짐작해 닫음) ----------------------

    class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val kids = mutableListOf<Any>() // Node 또는 글(String)
        val classes: List<String> get() = attrs["class"].orEmpty().split(WS).filter { it.isNotEmpty() }
        val elements: Sequence<Node> get() = sequence { yield(this@Node); for (k in kids) if (k is Node) yieldAll(k.elements) }
        fun ownText(): String = kids.filterIsInstance<String>().joinToString(" ").replace(WS, " ").trim()
        override fun toString() = tag // 값이 섞이지 않게
    }

    private val WS = Regex("\\s+")
    private val TOKEN = Regex("""<!--.*?-->|<(/?)([A-Za-z][A-Za-z0-9-]*)((?:[^>"']|"[^"]*"|'[^']*')*)>|<[!?][^>]*>|[^<]+|<""", RegexOption.DOT_MATCHES_ALL)
    private val ATTR = Regex("""([A-Za-z_:@][-A-Za-z0-9_:.@]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
    private val RAW = setOf("script", "style", "textarea", "template")
    /** 열면 앞의 같은 종류를 닫는 태그: 대상 → 거기서 멈출 조상. */
    private val IMPLIED = mapOf(
        "td" to (setOf("td", "th") to setOf("tr", "table")),
        "th" to (setOf("td", "th") to setOf("tr", "table")),
        "tr" to (setOf("tr") to setOf("table", "tbody", "thead", "tfoot")),
        "thead" to (setOf("thead", "tbody", "tfoot") to setOf("table")),
        "tbody" to (setOf("thead", "tbody", "tfoot") to setOf("table")),
        "tfoot" to (setOf("thead", "tbody", "tfoot") to setOf("table")),
        "li" to (setOf("li") to setOf("ul", "ol")),
        "option" to (setOf("option") to setOf("select")),
    )

    fun parse(html: String): Node {
        val root = Node("#root", emptyMap(), null)
        var cur = root
        var pos = 0
        while (pos < html.length) {
            val m = TOKEN.find(html, pos) ?: break
            pos = m.range.last + 1
            val v = m.value
            val tag = m.groupValues[2].lowercase()
            when {
                tag.isEmpty() -> if (!v.startsWith("<")) cur.kids += decode(v)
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
                            if (tag == "script") node.kids += html.substring(pos, if (end < 0) html.length else end) // 읽음 단서 찾기용(글로 세지 않음: visibleText는 script를 건너뜀)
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

    /** 글 노드 모으기에서 script 본문은 뺀다. */
    private fun Node.visibleText(): String = buildString {
        fun walk(n: Node) { for (k in n.kids) if (k is Node) { if (k.tag != "script") walk(k) } else append(k).append(' ') }
        walk(this@visibleText)
    }.replace(WS, " ").trim()

    // ---- 이름·주소 꼴 -------------------------------------------------------------------

    private val NAME_RE = Regex("[A-Za-z_-][A-Za-z0-9_-]{0,40}")
    private val LONG_DIGITS = Regex("\\d{3,}")

    /** 클래스·id 이름: 이름 꼴이고 긴 숫자가 없을 때만, 아니면 `#`. */
    fun safeName(s: String): String = if (NAME_RE.matches(s) && !LONG_DIGITS.containsMatchIn(s)) s else "#"

    fun label(n: Node): String =
        n.tag + (n.attrs["id"]?.takeIf { it.isNotBlank() }?.let { "#" + safeName(it.trim()) } ?: "") + n.classes.take(4).joinToString("") { "." + safeName(it) }

    /** 조상 몇 단계(html·body 빼고)까지의 태그·클래스 경로. */
    fun path(n: Node, depth: Int = 5): String =
        generateSequence(n) { it.parent }.takeWhile { it.tag !in setOf("#root", "html", "body") }.take(depth).toList().reversed().joinToString(" > ") { label(it) }

    private val PHP_RE = Regex("[a-z0-9_]{1,40}\\.php")
    private val SEG_RE = Regex("[a-z0-9_]{1,30}")
    private val QKEY_RE = Regex("[A-Za-z_][A-Za-z0-9_\\[\\]]{0,30}")

    /**
     * 주소 꼴: 같은 호스트면 경로(숫자 `{n}`, 이름 꼴 아닌 조각 `{x}`, `pluginfile.php` 뒤는 component·filearea만 그대로·마지막 파일명 `<name>`)와 쿼리 키 이름만.
     * 다른 호스트 `(외부)`, javascript: `javascript:`, `#…` `#`.
     */
    fun shape(rawHref: String, pageUrl: String): String {
        val href = rawHref.trim()
        if (href.isEmpty() || href.startsWith("#")) return "#"
        if (href.startsWith("javascript:", true)) return "javascript:"
        val uri = resolve(href, pageUrl) ?: return "(이상한 주소)"
        if (!uri.host.equals(URI(pageUrl).host, true)) return "(외부)"
        val segs = (uri.rawPath ?: "").split('/').drop(1)
        var after = -1 // pluginfile.php 뒤 몇 번째 조각(1 contextid, 2 component, 3 filearea)
        val out = segs.mapIndexed { i, seg ->
            if (after >= 0) after++
            when {
                seg.isEmpty() -> ""
                after > 0 && i == segs.lastIndex -> "<name>"
                seg.all(Char::isDigit) -> "{n}"
                after < 0 && PHP_RE.matches(seg) -> seg.also { if (it == "pluginfile.php") after = 0 }
                (after < 0 || after in 2..3) && SEG_RE.matches(seg) -> seg
                else -> "{x}"
            }
        }
        return "/" + out.joinToString("/") + queryKeys(uri).let { if (it.isEmpty()) "" else "?" + it.joinToString("&") }
    }

    private fun queryKeys(uri: URI): List<String> = (uri.rawQuery ?: "").split('&').filter { it.isNotEmpty() }
        .map { it.substringBefore('=').let { k -> if (QKEY_RE.matches(k)) k else "#" } }.distinct().sorted()

    private fun resolve(href: String, pageUrl: String): URI? =
        runCatching { URI(pageUrl).resolve(href.trim().replace(" ", "%20")) }.getOrNull()?.takeIf { it.host != null }

    /** 같은 호스트 https의 `/mod/<모듈>/` 아래 글 보기 주소(파일 이름에 article, 또는 view.php가 아니면서 `bwid`). 메모리용 절대 주소. */
    fun articleUrl(rawHref: String?, pageUrl: String): String? {
        val uri = resolve(rawHref ?: return null, pageUrl) ?: return null
        if (!uri.scheme.equals("https", true) || !uri.host.equals(URI(pageUrl).host, true) || uri.rawUserInfo != null) return null
        val path = uri.rawPath ?: return null
        if (!path.startsWith("/mod/")) return null
        val file = path.substringAfterLast('/')
        val article = "article" in file.lowercase() || (file != "view.php" && "bwid" in queryKeys(uri))
        return if (article) uri.toString().substringBefore('#') else null
    }

    /** 게시판 이름이 공지 게시판으로 보이는지(이름 값은 남기지 않고 이 판정만 쓴다). */
    fun isNotice(name: String): Boolean = name.lowercase().let { n -> listOf("공지", "notice", "announcement").any { it in n } }

    /** 공지 게시판의 자리, 없으면 0. */
    fun noticeIndex(names: List<String>): Int = names.indexOfFirst { isNotice(it) }.coerceAtLeast(0)

    // ---- 역할(머리글·딱지 낱말) ------------------------------------------------------------

    enum class Role(val ko: String, val words: List<String>, val exact: Boolean = false) {
        DATE("날짜", listOf("날짜", "작성일", "등록일", "게시일", "일자", "date", "posted")),
        VIEWS("조회", listOf("조회", "views", "view", "hits", "hit", "read")),
        FILE("첨부", listOf("첨부", "파일", "file", "attach")),
        TITLE("제목", listOf("제목", "title", "subject")),
        WRITER("작성자", listOf("작성자", "글쓴이", "작성", "writer", "author", "name", "이름")),
        NUM("번호", listOf("번호", "no", "no.", "순번", "#", "num"), exact = true),
    }

    /** 짧은 딱지 글(머리글 칸, "작성자 :" 같은 것)만 역할로. 긴 글·값은 null. */
    fun role(text: String): Role? {
        val t = text.lowercase().replace(Regex("[\\s:：|]"), "")
        if (t.isEmpty() || t.length > 12) return null
        return Role.entries.firstOrNull { r -> r.words.any { if (r.exact) t == it else it in t } }
    }

    private val DATE_RE = Regex("""\b((19|20)\d{2}[-./]\s?\d{1,2}[-./]\s?\d{1,2}\.?(\s+\d{1,2}:\d{2}(:\d{2})?)?|\d{1,2}[-./]\d{1,2}(\s+\d{1,2}:\d{2})?|\d{1,2}:\d{2})\b""")

    /** 날짜·시각처럼 생긴 글의 꼴(숫자를 9로). [whole]이 아니면 40자 이하 글 안의 첫 날짜. 아니면 null. */
    fun dateShape(text: String, whole: Boolean = true): String? {
        val t = text.trim()
        val m = (if (whole) DATE_RE.matchEntire(t) else DATE_RE.find(t).takeIf { t.length <= 40 }) ?: return null
        return m.value.replace(Regex("\\d"), "9").replace(WS, " ")
    }

    fun bucket(n: Int): String = when {
        n == 0 -> "0자"
        n <= 50 -> "1~50자"
        n <= 200 -> "51~200자"
        n <= 1000 -> "201~1000자"
        n <= 5000 -> "1001~5000자"
        else -> "5000자 넘음"
    }

    // ---- 목록 화면 ---------------------------------------------------------------------

    /** [lines]는 로그용. 글 주소·조회수 칸 값은 메모리에만(toString에 없음). */
    class ListPage internal constructor(val lines: List<String>, val articleUrls: List<String>, private val views: Map<String, String>, val hasViewCol: Boolean) {
        internal fun views(url: String) = views[url]
        override fun toString() = "ListPage(글 ${articleUrls.size}개)"
    }

    /** 클래스 이름 하나에 맞춘다(ubboard_view·white 같은 이름은 안 걸리게). */
    private val VIEW_CLASS = Regex("(?i)^(hits?|views?|count|readnum|read)$|^hits?[_-]|[_-]hits?$|(view|read|hit)_?c(ou)?nt")
    /** Moodle 바탕의 page-wrapper·pagelayout-… 같은 이름은 안 걸리게. */
    private val PAGER = Regex("(?i)paginat|paging|pager\\b|pagenav|page_nav|page-nav")
    private val JS_WORDS = setOf("if", "return", "function", "while", "for", "switch", "void", "typeof", "new")
    private val CALL = Regex("""([A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*)\s*\(""")

    fun list(html: String, pageUrl: String): ListPage {
        val root = parse(html)
        val anchors = root.elements.filter { it.tag == "a" }.toList()
        val arts = anchors.mapNotNull { a -> articleUrl(a.attrs["href"], pageUrl)?.let { a to it } }
        val rows = arts.map { (a, _) -> rowOf(a) }.distinct()
        val lines = mutableListOf(
            "  목록: HTML ${html.length}자, table ${root.elements.count { it.tag == "table" }}개, form ${root.elements.count { it.tag == "form" }}개",
            "  글 링크 ${arts.size}개, 꼴 " + arts.map { shape(it.first.attrs["href"]!!, pageUrl) }.distinct().take(3).joinToString(", ").ifEmpty { "(없음)" },
            "  글 행 ${rows.size}개, 행 요소 " + rows.map { path(it, 3) }.distinct().take(2).joinToString(" | ").ifEmpty { "(없음)" } +
                ", 행 클래스 " + rows.groupingBy { r -> r.classes.joinToString(".") { safeName(it) }.ifEmpty { "(없음)" } }.eachCount().entries.joinToString(", ") { "${it.key}×${it.value}" }.ifEmpty { "(없음)" },
        )
        // 머리글: 글 행이 든 표의 th 행(없으면 thead의 첫 행).
        val table = rows.firstOrNull()?.let { r -> generateSequence(r) { it.parent }.firstOrNull { it.tag == "table" } }
        val header = table?.elements?.firstOrNull { it.tag == "tr" && it !in rows && cells(it).any { c -> c.tag == "th" } }
            ?: table?.elements?.firstOrNull { it.tag == "thead" }?.elements?.firstOrNull { it.tag == "tr" }
        val roles = header?.let { h -> cells(h).map { role(it.visibleText()) } }
        lines += "  머리글: " + (roles?.mapIndexed { i, r -> "${i + 1}=${r?.ko ?: "?"}" }?.joinToString(", ") ?: "(없음)")
        // 열 꼴: 글 행 칸들의 꼴(숫자/날짜(꼴)/글링크/글/아이콘/빈칸) 중 많은 것.
        val rowCells = rows.map { r -> cells(r).map { c -> cellKind(c, arts.map { it.first }.toSet()) } }
        val width = rowCells.maxOfOrNull { it.size } ?: 0
        if (width > 0) lines += "  열 꼴: " + (0 until width).joinToString(", ") { i ->
            "${i + 1}=" + rowCells.mapNotNull { it.getOrNull(i) }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
        }
        // 조회수 칸: 머리글의 조회 열, 없으면 클래스 이름(hit·views 등)이 붙은 요소.
        val viewCol = roles?.indexOf(Role.VIEWS)?.takeIf { it >= 0 }
        val viewByClass = if (viewCol == null) rows.firstNotNullOfOrNull { r -> r.elements.drop(1).firstOrNull { e -> e.classes.any { VIEW_CLASS.containsMatchIn(it) } } } else null
        lines += "  조회수 칸: " + when {
            viewCol != null -> "머리글 ${viewCol + 1}번째 열"
            viewByClass != null -> "클래스 ${label(viewByClass)}"
            else -> "없음"
        }
        val views = arts.mapNotNull { (a, url) ->
            val r = rowOf(a)
            val cell = if (viewCol != null) cells(r).getOrNull(viewCol) else r.elements.drop(1).firstOrNull { e -> e.classes.any { VIEW_CLASS.containsMatchIn(it) } }
            cell?.let { url to it.visibleText() }
        }.toMap()
        lines += paging(root, anchors, pageUrl)
        lines += forms(root, pageUrl).map { "  $it" }
        return ListPage(lines, arts.map { it.second }.distinct(), views, viewCol != null || viewByClass != null)
    }

    /** 글 링크가 든 행: 가장 가까운 tr·li, 없으면 부모. */
    private fun rowOf(a: Node): Node = generateSequence(a.parent) { it.parent }.firstOrNull { it.tag == "tr" || it.tag == "li" } ?: a.parent ?: a

    private fun cells(row: Node): List<Node> =
        if (row.tag == "tr") row.kids.filterIsInstance<Node>().filter { it.tag == "td" || it.tag == "th" } else row.kids.filterIsInstance<Node>()

    private fun cellKind(c: Node, articleAnchors: Set<Node>): String {
        val t = c.visibleText()
        return when {
            c.elements.any { it in articleAnchors } -> "글링크"
            t.isEmpty() -> if (c.elements.any { it.tag == "img" || it.tag == "i" || it.tag == "svg" }) "아이콘" else "빈칸"
            t.replace(",", "").all(Char::isDigit) -> "숫자"
            else -> dateShape(t)?.let { "날짜($it)" } ?: "글"
        }
    }

    /** 쪽 넘김: `pag…` 클래스·id 요소 안의 링크 종류(쿼리 키·자바스크립트 함수 이름·data- 속성 이름). */
    private fun paging(root: Node, anchors: List<Node>, pageUrl: String): List<String> {
        val boxes = root.elements.filter { n -> n.tag != "#root" && (n.classes + listOfNotNull(n.attrs["id"])).any { PAGER.containsMatchIn(it) } }
            .filter { n -> generateSequence(n.parent) { it.parent }.none { p -> (p.classes + listOfNotNull(p.attrs["id"])).any { PAGER.containsMatchIn(it) } } }.toList()
        val inBox = boxes.flatMap { b -> b.elements.filter { it.tag == "a" || it.tag == "button" }.toList() }
        val pageLinks = anchors.filter { a -> a !in inBox && a.attrs["href"]?.let { h -> shape(h, pageUrl).substringAfter('?', "").split('&').any { it in PAGE_KEYS } } == true }
        val kinds = (inBox + pageLinks).map { linkKind(it, pageUrl) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
        return listOf(
            "  쪽 넘김: 상자 ${boxes.size}개 ${boxes.map { path(it, 2) }.distinct().take(2).joinToString(" | ")}, 링크·버튼 ${inBox.size}개, 상자 밖 page 쿼리 링크 ${pageLinks.size}개",
        ) + kinds.map { "    ${it.value} ${it.key}" }
    }

    private val PAGE_KEYS = setOf("page", "pg", "p", "spage", "cpage", "ls", "perpage", "pageno", "page_no", "curpage")

    private fun linkKind(a: Node, pageUrl: String): String {
        val href = a.attrs["href"].orEmpty()
        val js = listOfNotNull(a.attrs["onclick"], href.takeIf { it.startsWith("javascript:", true) }?.substringAfter(':'))
        val fns = js.flatMap { CALL.findAll(it).map { m -> m.groupValues[1] }.toList() }.filter { it.length <= 40 && it !in JS_WORDS }.distinct()
        val data = a.attrs.keys.filter { it.startsWith("data-") }.map { safeName(it) }.sorted()
        return a.tag + ": " + when {
            fns.isNotEmpty() -> "자바스크립트 ${fns.joinToString(",")}"
            href.isNotEmpty() && !href.startsWith("#") && !href.startsWith("javascript:", true) -> "링크 ${shape(href, pageUrl)}"
            else -> "주소 없음"
        } + if (data.isEmpty()) "" else " data[${data.joinToString(",")}]"
    }

    /** 폼: method, action 꼴, 입력 이름(type)만. 값은 없다. */
    fun forms(root: Node, pageUrl: String): List<String> = root.elements.filter { it.tag == "form" }.take(6).map { f ->
        val method = f.attrs["method"]?.lowercase()?.takeIf { it in setOf("get", "post") } ?: "get(기본)"
        val action = f.attrs["action"]?.let { shape(it, pageUrl) } ?: "(이 주소)"
        val inputs = f.elements.filter { it.tag in setOf("input", "select", "textarea", "button") && it.attrs["name"] != null }
            .map { i -> i.attrs["name"]!!.let { n -> if (QKEY_RE.matches(n)) n else "#" } + "(${i.attrs["type"]?.lowercase()?.takeIf { NAME_RE.matches(it) } ?: i.tag})" }.distinct().take(15)
        "폼 $method ${action}: ${inputs.joinToString(", ").ifEmpty { "(입력 이름 없음)" }}"
    }.toList()

    // ---- 글 화면 -----------------------------------------------------------------------

    private val ROLE_CLASS = linkedMapOf(
        Role.TITLE to Regex("(?i)subject|title|\\btit\\b|headline"),
        Role.WRITER to Regex("(?i)writer|author|user|name|nick"),
        Role.DATE to Regex("(?i)date|time"),
        Role.VIEWS to VIEW_CLASS,
        Role.FILE to Regex("(?i)file|attach|download"),
    )
    private val BODY_CLASS = Regex("(?i)content|body|text|\\bcont\\b|article|desc")

    /** 글 화면에서 제목·작성자·날짜·조회수·본문·첨부가 어느 요소에 있는지. 글은 길이 구간만. */
    fun article(html: String, pageUrl: String): List<String> {
        val root = parse(html)
        val main = root.elements.firstOrNull { it.attrs["role"] == "main" || it.attrs["id"] == "region-main" } ?: root
        val out = mutableListOf("  글: HTML ${html.length}자, 본문 영역 ${if (main === root) "(role=main 없음 → 전체)" else path(main, 3)}")
        val els = main.elements.drop(1).toList()
        for ((r, re) in ROLE_CLASS) {
            val hits = els.filter { e -> (e.classes + listOfNotNull(e.attrs["id"])).any { re.containsMatchIn(it) } }
            out += "  ${r.ko} 클래스 후보 ${hits.size}개" + hits.take(4).joinToString("") { "\n    ${path(it, 4)} (${bucket(it.visibleText().length)})" }
        }
        // "작성자", "조회수" 같은 딱지 글이 있는 요소(그 다음 형제 요소도).
        val labels = els.filter { e -> e.tag != "script" && role(e.ownText()) != null && e.ownText().isNotEmpty() }
        out += "  딱지 글 ${labels.size}개" + labels.take(8).joinToString("") { e ->
            val next = e.parent?.kids?.filterIsInstance<Node>()?.let { s -> s.getOrNull(s.indexOf(e) + 1) }
            "\n    ${role(e.ownText())!!.ko}: ${path(e, 3)}" + (next?.let { " → 다음 ${label(it)}" } ?: "")
        }
        val dates = els.filter { e -> e.tag != "script" && dateShape(e.ownText(), whole = false) != null }
        out += "  날짜 모양 글 ${dates.size}개" + dates.take(4).joinToString("") { "\n    ${path(it, 4)} 꼴 ${dateShape(it.ownText(), whole = false)}" }
        val bodies = els.filter { e -> e.classes.any { BODY_CLASS.containsMatchIn(it) } }.sortedByDescending { d -> generateSequence(d) { it.parent }.count() }
        out += "  본문 클래스 후보 ${bodies.size}개(깊은 것부터)" + bodies.take(5).joinToString("") { "\n    ${path(it, 4)} (${bucket(it.visibleText().length)})" }
        // 글이 몰린 곳: main에서 글의 70% 넘게 가진 자식으로 계속 내려간다.
        var n = main
        while (true) {
            val total = n.visibleText().length
            n = n.kids.filterIsInstance<Node>().filter { it.tag != "script" }.firstOrNull { total > 0 && it.visibleText().length * 10 >= total * 7 } ?: break
        }
        out += "  글이 몰린 요소: ${path(n, 4)} (${bucket(n.visibleText().length)}), 그 안 p ${n.elements.count { it.tag == "p" }}개·img ${n.elements.count { it.tag == "img" }}개·table ${n.elements.count { it.tag == "table" }}개"
        val files = els.filter { it.tag == "a" && it.attrs["href"] != null }.filter { a ->
            val s = shape(a.attrs["href"]!!, pageUrl)
            "pluginfile.php" in s || Regex("(?i)download|attach|file").containsMatchIn(s.substringBefore('?')) || a.attrs.containsKey("download")
        }
        out += "  첨부 링크 ${files.size}개" + files.map { "${shape(it.attrs["href"]!!, pageUrl)} 안 ${path(it.parent ?: it, 2)}" }.groupingBy { it }.eachCount().entries.take(5).joinToString("") { "\n    ${it.value} ${it.key}" }
        val imgs = els.filter { it.tag == "img" }.mapNotNull { it.attrs["src"] }.map { shape(it, pageUrl) }.filter { "pluginfile.php" in it }
        if (imgs.isNotEmpty()) out += "  본문 그림(pluginfile) ${imgs.size}개: ${imgs.distinct().take(3).joinToString(", ")}"
        return out
    }

    private val AJAX = Regex("""\$\.(ajax|post|get|getJSON)\b|\bfetch\s*\(|XMLHttpRequest|core/ajax|navigator\.sendBeacon""")
    private val METHODNAME = Regex("""methodname['"]?\s*:\s*['"]([a-z0-9_]{1,80})['"]""")
    private val SCRIPT_PHP = Regex("""['"]((?:https?://[^'"\s]+)?/?[A-Za-z0-9_/.-]*\.php(?:\?[^'"\s]*)?)['"]""")
    private val AMD = Regex("""['"]((?:mod|local|block|core|theme|tool)_[a-z0-9_]{1,40}/[a-z0-9_]{1,40})['"]""")
    private val POST_TYPE = Regex("""(?i)(type|method)\s*:\s*['"]post['"]""")

    /** 글 화면 안의 읽음 처리 단서: POST 폼, 스크립트가 부르는 .php 경로 꼴, AJAX 흔적, methodname, AMD 모듈 이름. */
    fun readSignals(html: String, pageUrl: String): List<String> {
        val root = parse(html)
        val scripts = root.elements.filter { it.tag == "script" }.toList()
        val code = scripts.joinToString("\n") { it.kids.filterIsInstance<String>().joinToString("") }
        val posts = forms(root, pageUrl).filter { it.startsWith("폼 post") }
        val php = SCRIPT_PHP.findAll(code).map { shape(it.groupValues[1], pageUrl) }.filter { it.startsWith("/") }.distinct().sorted().take(12).toList()
        val srcs = scripts.mapNotNull { it.attrs["src"] }.map { shape(it, pageUrl) }.distinct().take(8)
        val beacons = root.elements.filter { it.tag in setOf("img", "iframe") }.mapNotNull { it.attrs["src"] }.map { shape(it, pageUrl) }
            .filter { ".php" in it && "pluginfile.php" !in it }.distinct().take(5).toList()
        return listOf(
            "  읽음 처리 단서(글 화면):",
            "    POST 폼 ${posts.size}개" + posts.joinToString("") { "\n      $it" },
            "    스크립트 안 .php 경로: ${php.joinToString(", ").ifEmpty { "(없음)" }}",
            "    AJAX 흔적: ${AJAX.findAll(code).map { it.value.take(20) }.distinct().joinToString(", ").ifEmpty { "(없음)" }}, type/method post ${if (POST_TYPE.containsMatchIn(code)) "있음" else "없음"}",
            "    methodname: ${METHODNAME.findAll(code).map { it.groupValues[1] }.distinct().joinToString(",").ifEmpty { "(없음)" }}",
            "    AMD: ${AMD.findAll(code).map { it.groupValues[1] }.distinct().sorted().joinToString(",").ifEmpty { "(없음)" }}",
            "    외부 스크립트 꼴: ${srcs.joinToString(", ").ifEmpty { "(없음)" }}",
            "    .php를 부르는 img·iframe: ${beacons.joinToString(", ").ifEmpty { "(없음)" }}",
        )
    }

    /** 같은 글을 GET하기 전후 목록의 그 글 행 조회수 칸: 바뀜/같음/조회수 칸 없음/글 행을 못 찾음. 값은 내보내지 않는다. */
    fun viewChange(before: ListPage, after: ListPage, articleUrl: String): String {
        if (!before.hasViewCol && !after.hasViewCol) return "조회수 칸 없음"
        val a = before.views(articleUrl)
        val b = after.views(articleUrl)
        return when {
            a == null || b == null -> "글 행을 못 찾음"
            a == b -> "같음"
            else -> "바뀜"
        }
    }
}

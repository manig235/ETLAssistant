package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 서강대학교 eClass(ILOS) 화면 조각을 읽는 순수 규칙(안드로이드 API 없음, JVM 단위 테스트 대상). [IlosBackend]가 쓴다.
 *
 * 근거는 학생 브라우저에서 뜬 화면의 **골격만**(태그·class·속성 이름, 글은 길이만) 담은 보고서 두 개(2026-12-19)다. 실제 글자·값은 본 적이 없어
 * 선택자는 class 이름과 href·id 모양으로 찾고, 날짜는 정규식으로 넓게 읽고, 못 읽은 칸은 빼고 나머지를 돌려준다. 규칙 표는 `docs/sogang.md`.
 * 결과의 [toString]에는 글 내용을 넣지 않는다(로그에 섞이지 않게).
 */
object IlosParse {
    private typealias Node = MoodleBoard.Html.Node

    private fun Node.hasClass(name: String) = classes.any { it == name }
    private fun Node.find(cls: String): Node? = elements.drop(1).firstOrNull { it.hasClass(cls) }
    private fun Node.textOf(cls: String): String? = find(cls)?.text()?.takeIf { it.isNotEmpty() }

    // ---- 세션 ------------------------------------------------------------------------

    /** 화면을 다시 로그인 화면으로 보내는 스크립트(`window.top.location.href="/ilos/main/member/login_form.acl"`, 익명 GET으로 확인). */
    private val LOGIN_SCRIPT = Regex("location\\.href\\s*=\\s*[\"'][^\"']*login_form\\.acl", RegexOption.IGNORE_CASE)

    /**
     * 세션이 끝난 응답인가(→ 다시 로그인). 익명 요청으로 본 세 모양: 화면·조각은 200 + 로그인 화면으로 보내는 짧은 스크립트,
     * JSON 요청은 200 + `{"isError":true,"messageCode":"E_NOSESSION"}`, 그리고 로그인·SAINT로 보내는 리다이렉트(짐작).
     */
    fun sessionEnded(code: Int, location: String?, body: String?): Boolean {
        if (code in 300..399) {
            val loc = location?.lowercase().orEmpty()
            return "login" in loc || "/ilos/lo/" in loc || "saint." in loc || loc.isEmpty()
        }
        val b = body ?: return false
        if (LOGIN_SCRIPT.containsMatchIn(b)) return true
        return jsonMessageCode(b) == "E_NOSESSION"
    }

    /** JSON 응답의 `messageCode`(JSON이 아니면 null). */
    fun jsonMessageCode(body: String): String? = json(body)?.optString("messageCode", "")?.takeIf { it.isNotEmpty() }

    fun json(body: String): JSONObject? = runCatching { JSONTokener(body.trim()).nextValue() as? JSONObject }.getOrNull()

    // ---- 과목(메인 화면) ---------------------------------------------------------------

    class Course(val kj: String, val name: String, val code: String?, val professor: String?, val year: String?, val termCode: String?, val termText: String?) {
        override fun toString() = "Course(kj ${kj.length}자)"
    }

    /**
     * 메인(`/ilos/main/main_form.acl`)의 수강 과목 카드: `a.sub_open[kj][kj_year][kj_term]`(onclick `eclassRoom(…)`) 안 `div.card_title`(과목명, 없으면 a의 title),
     * `div.card_info`(과목 코드로 짐작), `div.card_text`(교수로 짐작). 카드는 `div.term_wrap` 안에 있고 그 `p.container_subtitle`이 학기 글.
     */
    fun courses(html: String): List<Course> {
        val root = MoodleBoard.Html.parse(html)
        return root.elements.filter { it.tag == "a" && !it.attrs["kj"].isNullOrBlank() }.mapNotNull { a ->
            val kj = a.attrs["kj"]!!.trim().takeIf { KJ_RE.matches(it) } ?: return@mapNotNull null
            val name = a.textOf("card_title") ?: a.attrs["title"]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val block = generateSequence(a.parent) { it.parent }.firstOrNull { it.hasClass("term_wrap") }
            Course(kj, name.take(200), a.textOf("card_info")?.take(60), a.textOf("card_text")?.take(60),
                a.attrs["kj_year"]?.trim()?.takeIf { YEAR_RE.matches(it) }, a.attrs["kj_term"]?.trim()?.takeIf { it.isNotEmpty() }?.take(4),
                block?.textOf("container_subtitle")?.take(30))
        }.distinctBy { it.kj }.toList()
    }

    private val KJ_RE = Regex("[A-Za-z0-9_-]{4,40}")
    private val YEAR_RE = Regex("(19|20)\\d{2}")
    private val SEASON_TEXT = Regex("[12]\\s*학기|하계|동계|여름|겨울")

    /** Canvas `term.name`([EtlLogic.termRank]가 읽는 "2026년 2학기"). 화면의 학기 글이 학기 낱말이면 그것, 아니면 kj_term 코드(1·2, 짐작: 3·S 하계, 4·W 동계). */
    fun termName(year: String?, code: String?, text: String?): String? {
        val y = year ?: return null
        SEASON_TEXT.find(text.orEmpty())?.let { return "${y}년 ${it.value.replace(Regex("\\s+"), "")}" }
        val season = when (code?.uppercase()) {
            "1" -> "1학기"; "2" -> "2학기"; "3", "S" -> "하계"; "4", "W" -> "동계"; else -> null
        } ?: return "${y}년"
        return "${y}년 $season"
    }

    // ---- 강의실 들어가기 -------------------------------------------------------------------

    /** `eclass_room2.acl` JSON 응답: 성공이면 null, 실패면 짧은 분류(오류 문구는 서버 글이라 그대로 쓰지 않는다). */
    fun enterError(body: String): String? {
        val o = json(body) ?: return "not-json"
        return if (o.optBoolean("isError", false)) (o.optString("messageCode", "").takeIf { CODE_RE.matches(it) } ?: "error") else null
    }

    private val CODE_RE = Regex("[A-Za-z0-9_]{1,40}")

    // ---- 주차별 활동(과제·강의자료) ---------------------------------------------------------

    class Activity(val type: String, val num: String, val week: Int?, val title: String, val submitted: Boolean, val attachments: Int, val unread: Boolean) {
        val isReport: Boolean get() = type.startsWith("report")
        override fun toString() = "Activity($type, ${num.length}자리)"
    }

    private val ACTIVITY_ID = Regex("^class_menu_([a-z0-9_]+?)_([A-Za-z0-9]+)$")
    private val WEEK_CLASS = Regex("^week_(\\d{1,2})$")
    private val CALL_ARGS = Regex("viewActivityPage\\s*\\(([^)]*)\\)")

    /**
     * `activity_list.acl` 조각의 활동: `a#class_menu_<종류>_<번호>.activity.activity_<종류>.week_N[.not_submit]`.
     * 제출(과제)·완료 여부는 `not_submit` class가 없고 안에 `div.submit_check`가 있을 때만 참(둘 다 아니면 미제출로 본다: 마감 알림을 놓치는 것보다 낫다).
     * 첨부 수는 `div.activity_attach_container div.file`의 숫자. 번호가 숫자가 아니면 onclick `viewActivityPage(…)`의 첫 숫자 인자.
     */
    fun activities(html: String): List<Activity> {
        val root = MoodleBoard.Html.parse(html)
        return root.elements.filter { it.tag == "a" && it.hasClass("activity") }.mapNotNull { a ->
            val m = ACTIVITY_ID.find(a.attrs["id"].orEmpty())
            val type = m?.groupValues?.get(1) ?: a.classes.firstOrNull { it.startsWith("activity_") }?.removePrefix("activity_") ?: return@mapNotNull null
            val num = m?.groupValues?.get(2)?.takeIf { it.all(Char::isDigit) }
                ?: CALL_ARGS.find(a.attrs["onclick"].orEmpty())?.groupValues?.get(1)?.split(',')
                    ?.map { it.trim().trim('\'', '"') }?.firstOrNull { it.isNotEmpty() && it.length <= 18 && it.all(Char::isDigit) }
                ?: return@mapNotNull null
            val title = a.textOf("activity_title") ?: return@mapNotNull null
            val week = a.classes.firstNotNullOfOrNull { WEEK_CLASS.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val done = !a.hasClass("not_submit") && a.find("submit_check") != null
            val files = a.find("activity_attach_container")?.find("file")?.text()?.filter(Char::isDigit)?.take(4)?.toIntOrNull() ?: 0
            Activity(type, num, week, title.take(300), done, files, a.find("activity_title")?.hasClass("unread") == true)
        }.distinctBy { it.type to it.num }.toList()
    }

    // ---- 날짜 ------------------------------------------------------------------------

    private val YMD = Regex("((?:19|20)\\d{2})\\s*[-./년]\\s*(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2})\\s*일?")
    private val HM = Regex("^[\\s.]*(?:\\([^)]{1,6}\\)\\s*)?(오전|오후|AM|PM|am|pm)?\\s*(\\d{1,2})\\s*[:시]\\s*(\\d{2})?(?:\\s*[:분]\\s*\\d{2})?\\s*(초)?\\s*(AM|PM|am|pm)?")

    /** 글 속 날짜(+시각)들을 앞에서부터. "2026.12.10 오후 3:21", "2026-12-10 15:21:30", "2026년 12월 10일 (목) 23:59", "2026.12.10"(시각 없음 → null 시각). */
    fun dateTimes(text: String): List<Pair<LocalDate, LocalTime?>> = YMD.findAll(text).mapNotNull { m ->
        val d = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return@mapNotNull null
        val rest = text.substring(m.range.last + 1).take(24)
        val t = HM.find(rest)?.let { h ->
            var hour = h.groupValues[2].toInt()
            val minute = h.groupValues[3].ifEmpty { "0" }.toInt()
            val ap = (h.groupValues[1].ifEmpty { h.groupValues[5] }).lowercase()
            if ((ap == "오후" || ap == "pm") && hour < 12) hour += 12
            if ((ap == "오전" || ap == "am") && hour == 12) hour = 0
            runCatching { LocalTime.of(hour, minute) }.getOrNull()
        }
        d to t
    }.toList()

    /** 날짜를 KST 시각으로. 시각이 없으면 [endOfDay]면 23:59:59, 아니면 0시. */
    fun instant(d: Pair<LocalDate, LocalTime?>, endOfDay: Boolean): Instant =
        LocalDateTime.of(d.first, d.second ?: if (endOfDay) LocalTime.of(23, 59, 59) else LocalTime.MIDNIGHT).atZone(EtlLogic.KST).toInstant()

    // ---- 보기 화면(과제·공지) ----------------------------------------------------------------

    /** 첨부 목록(`efile_list.acl`)을 부를 때 화면 스크립트가 보내는 칸. CONTENT_SEQ가 없으면 null. */
    class EfileParams(val fields: Map<String, String>) {
        override fun toString() = "EfileParams(${fields.keys})"
    }

    val EFILE_KEYS = listOf("ud", "ky", "pf_st_flag", "CONTENT_SEQ", "TURNITIN_SEQ")

    /**
     * 보기 화면의 첨부 목록 인자: 같은 이름의 hidden input 값, 없으면 스크립트의 `KEY: "값"`/`KEY: 값`(첫 번째).
     * shortcut: 과제 화면에는 내 제출 파일(`tbody_submit_file`)용 호출도 있을 수 있어 첫 호출을 과제 첨부로 본다, 실측으로 다르면 호출 순서·이름으로 가른다.
     */
    fun efileParams(html: String): EfileParams? {
        val root = MoodleBoard.Html.parse(html)
        val out = LinkedHashMap<String, String>()
        for (key in EFILE_KEYS) {
            val input = root.elements.firstOrNull { it.tag == "input" && (it.attrs["name"] == key || it.attrs["id"] == key) }?.attrs?.get("value")
            val value = input ?: Regex("(?<![A-Za-z0-9_])[\"']?${key}[\"']?\\s*:\\s*(?:\"([^\"]*)\"|'([^']*)'|([A-Za-z0-9_-]+))").find(html)
                ?.let { m -> (1..3).map { m.groupValues[it] }.firstOrNull { it.isNotEmpty() } ?: "" }
            if (value != null && value.length <= 200 && VALUE_RE.matches(value)) out[key] = value
        }
        return if (out["CONTENT_SEQ"].isNullOrEmpty()) null else EfileParams(out)
    }

    private val VALUE_RE = Regex("[A-Za-z0-9_.@-]*")

    class Detail(val title: String?, val start: Instant?, val due: Instant?, val points: Double?, val text: String, val efile: EfileParams?) {
        override fun toString() = "Detail(마감 ${due != null}, 본문 ${text.length}자)"
    }

    /** 표(`table.bbsview`)의 `th`→`td` 글. */
    private fun rows(root: Node): List<Pair<String, String>> =
        root.elements.filter { it.tag == "tr" }.mapNotNull { tr ->
            val th = tr.elements.drop(1).firstOrNull { it.tag == "th" } ?: return@mapNotNull null
            val td = tr.elements.drop(1).firstOrNull { it.tag == "td" } ?: return@mapNotNull null
            th.text() to td.text()
        }.toList()

    private fun body(root: Node): String =
        root.elements.firstOrNull { it.hasClass("editor_content") }?.let { MoodleBoard.Html.blockText(it) }.orEmpty().take(MAX_TEXT)

    private val POINTS = Regex("(\\d{1,4}(?:\\.\\d{1,2})?)\\s*점")

    /**
     * 과제 보기(`report_view_form.acl?RT_SEQ=…`): 제목 `div.view_title span`, 표의 칸 이름으로 기간을 읽는다.
     * "마감·종료·기한"이 든 칸의 마지막 날짜 = 마감, "시작" 칸 = 시작, "기간" 칸(지각 칸 제외)에 날짜가 둘 이상이면 앞 = 시작·뒤 = 마감.
     * 배점은 "배점·만점" 칸의 "N점". 본문은 첫 `div.editor_content`(과제 설명, 제출 칸은 뒤에 있다).
     */
    fun report(html: String): Detail {
        val root = MoodleBoard.Html.parse(html)
        var start: Instant? = null
        var due: Instant? = null
        var points: Double? = null
        for ((label, value) in rows(root)) {
            val l = label.replace(Regex("\\s+"), "")
            if ("지각" in l || "late" in l.lowercase()) continue
            val dates = dateTimes(value)
            when {
                Regex("마감|종료|기한|due|deadline", RegexOption.IGNORE_CASE).containsMatchIn(l) -> dates.lastOrNull()?.let { due = instant(it, true) }
                "기간" in l && dates.size >= 2 -> { if (start == null) start = instant(dates[0], false); if (due == null) due = instant(dates[1], true) }
                "시작" in l -> dates.firstOrNull()?.let { start = instant(it, false) }
                "배점" in l || "만점" in l -> points = POINTS.find(value)?.groupValues?.get(1)?.toDoubleOrNull() ?: value.trim().toDoubleOrNull()
            }
        }
        val title = root.elements.firstOrNull { it.hasClass("view_title") }?.text()?.takeIf { it.isNotEmpty() }?.take(300)
        return Detail(title, start, due, points, body(root), efileParams(html))
    }

    class NoticeRow(val num: String, val title: String, val preview: String, val postedAt: Instant?, val unread: Boolean) {
        override fun toString() = "NoticeRow(${num.length}자리)"
    }

    /** 공지 목록(`notice_list.acl`): `button.board_list_wrap[data-num]` 안 `div.board_title`(제목), `div.board_text`(앞부분), `div.reg_info`(게시 시각). */
    fun notices(html: String): List<NoticeRow> {
        val root = MoodleBoard.Html.parse(html)
        return root.elements.filter { it.hasClass("board_list_wrap") }.mapNotNull { b ->
            val num = (b.attrs["data-num"] ?: Regex("noticeViewPop\\s*\\(\\s*['\"]?(\\d{1,18})").find(b.attrs["onclick"].orEmpty())?.groupValues?.get(1))
                ?.trim()?.takeIf { it.isNotEmpty() && it.length <= 18 && it.all(Char::isDigit) } ?: return@mapNotNull null
            val title = b.textOf("board_title") ?: return@mapNotNull null
            NoticeRow(num, title.take(300), b.textOf("board_text").orEmpty().take(400),
                b.textOf("reg_info")?.let { dateTimes(it).firstOrNull() }?.let { instant(it, false) },
                b.elements.any { it.hasClass("is_read") && it.hasClass("unread") })
        }.distinctBy { it.num }.toList()
    }

    /** 목록이 비었다는 표시가 있는가(없는데 글도 없으면 목록 화면을 먼저 열어야 하는 것으로 본다). */
    fun hasEmptyMarker(html: String): Boolean = Regex("class=\"[^\"]*(list_error_msg|list_err_msg|empty_content|no_data|error_message)").containsMatchIn(html)

    class NoticeView(val title: String?, val writer: String?, val postedAt: Instant?, val text: String, val efile: EfileParams?) {
        override fun toString() = "NoticeView(본문 ${text.length}자)"
    }

    /** 공지 보기(`notice_view_pop.acl`): 제목 `div.view_title`, 표 칸 "작성자·등록자", "작성일·등록일·게시일"(없으면 처음 나온 날짜+시각), 본문 `div.editor_content`. */
    fun notice(html: String): NoticeView {
        val root = MoodleBoard.Html.parse(html)
        val rows = rows(root)
        val writer = rows.firstOrNull { (l, _) -> Regex("작성자|등록자|글쓴이|writer|author", RegexOption.IGNORE_CASE).containsMatchIn(l) }?.second?.take(60)
        val dated = rows.firstOrNull { (l, _) -> Regex("작성일|등록일|게시일|date", RegexOption.IGNORE_CASE).containsMatchIn(l) }?.second
            ?: rows.map { it.second }.firstOrNull { v -> dateTimes(v).any { it.second != null } }
        return NoticeView(
            root.elements.firstOrNull { it.hasClass("view_title") }?.text()?.takeIf { it.isNotEmpty() }?.take(300),
            writer?.takeIf { it.isNotEmpty() }, dated?.let { dateTimes(it).firstOrNull() }?.let { instant(it, false) },
            body(root), efileParams(html),
        )
    }

    // ---- 첨부 ------------------------------------------------------------------------

    class EFile(val name: String, val path: String, val sizeText: String?, val fileSeq: String?) {
        override fun toString() = "EFile(${name.length}자)"
    }

    /** 첨부 목록(`efile_list.acl`): `a.file_down[href^=/ilos/co/efile_download.acl]`(이름은 글, 없으면 title), 크기는 같은 칸의 `span.file_size`. 주소는 경로+쿼리만(이 호스트 상대). */
    fun efiles(html: String): List<EFile> {
        val root = MoodleBoard.Html.parse(html)
        // 같은 주소의 받기 아이콘 링크(글 없음)는 이름 링크(a.file_down)와 합친다.
        val links = root.elements.filter { it.tag == "a" && it.attrs["href"]?.contains("efile_download.acl") == true }
            .mapNotNull { a -> downloadPath(a.attrs["href"]!!)?.let { it to a } }.toList()
        return links.groupBy({ it.first }, { it.second }).mapNotNull { (path, anchors) ->
            val a = anchors.firstOrNull { it.hasClass("file_down") } ?: anchors.first()
            val name = a.text().ifEmpty { a.attrs["title"].orEmpty() }.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            EFile(name.take(255), path, a.parent?.textOf("file_size")?.take(20), query(path)["FILE_SEQ"]?.takeIf { it.isNotEmpty() })
        }
    }

    const val DOWNLOAD_PATH = "/ilos/co/efile_download.acl"

    /** 첨부 받기 주소를 이 호스트의 경로+쿼리로(다른 호스트·다른 경로면 null). */
    fun downloadPath(raw: String): String? {
        val u = runCatching { URI(IlosLogin.ORIGIN + "/").resolve(raw.trim()) }.getOrNull() ?: return null
        if (!u.scheme.equals("https", true) || !u.host.equals(IlosLogin.HOST, true) || u.rawUserInfo != null || (u.port != -1 && u.port != 443)) return null
        if (u.rawPath != DOWNLOAD_PATH) return null
        return u.rawPath + (u.rawQuery?.let { "?$it" } ?: "")
    }

    fun query(pathAndQuery: String): Map<String, String> = pathAndQuery.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { p -> dec(p.substringBefore('=')) to dec(p.substringAfter('=', "")) }

    private fun dec(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** "1.2MB", "340 KB", "512B" → 바이트(짐작값이라 크기 확인에는 쓰지 않는다). */
    fun sizeBytes(text: String?): Long? {
        val m = Regex("([\\d.,]+)\\s*([KMG]?B)", RegexOption.IGNORE_CASE).find(text ?: return null) ?: return null
        val n = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2].uppercase()) { "KB" -> 1024.0; "MB" -> 1024.0 * 1024; "GB" -> 1024.0 * 1024 * 1024; else -> 1.0 }
        return (n * mul).toLong()
    }

    // ---- ID ---------------------------------------------------------------------------

    /**
     * 숫자 키(12자리까지)는 그대로, 아니면(KJKEY 등) 10^13 + SHA-256 앞 40비트. 앱의 과목·과제·파일 ID(양수, 기기·실행이 바뀌어도 같은 값).
     * 2^53 아래로 둔다: 비서 도구 호출은 JS(code mode)를 거쳐 그보다 큰 정수는 반올림된다.
     */
    fun stableId(key: String): Long {
        if (key.isNotEmpty() && key.length <= 12 && key.all(Char::isDigit)) return key.toLong().takeIf { it > 0 } ?: 1L
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        var v = 0L
        for (i in 0 until 5) v = (v shl 8) or (d[i].toLong() and 0xff)
        return HASHED_BASE + v
    }

    const val HASHED_BASE = 10_000_000_000_000L

    // ---- Canvas 모양 -------------------------------------------------------------------

    private val NULL = JSONObject.NULL
    private fun iso(i: Instant?): Any = i?.toString() ?: NULL

    fun course(c: Course): JSONObject {
        val o = JSONObject().put("id", stableId(c.kj)).put("name", c.name).put("course_code", c.code ?: NULL)
            .put("workflow_state", "available").put("access_restricted_by_date", false)
            .put("html_url", IlosLogin.MAIN_URL)
            .put("enrollments", JSONArray().put(JSONObject().put("type", "student").put("enrollment_state", "active")
                .put("computed_current_grade", NULL).put("computed_current_score", NULL)))
        c.professor?.let { o.put("teachers", JSONArray().put(JSONObject().put("display_name", it))) }
        termName(c.year, c.termCode, c.termText)?.let { o.put("term", JSONObject().put("name", it)) }
        return o
    }

    /**
     * 과제 활동 + (있으면) 보기 화면 → Canvas 과제. 제출 방식은 알 수 없어 온라인 파일 제출로 본다(누락 판정 대상).
     * 제출 시각·첨부는 모른다: `submitted_at`·`attachments`를 비워 제출 직후 점검이 돌지 않게 한다.
     */
    fun assignment(a: Activity, courseId: Long, d: Detail?, cachedDue: Instant?): JSONObject {
        val due = d?.due ?: cachedDue
        return JSONObject().put("id", stableId(a.num)).put("course_id", courseId).put("name", d?.title ?: a.title)
            .put("published", true).put("locked_for_user", false)
            .put("due_at", iso(due)).put("lock_at", NULL).put("unlock_at", iso(d?.start))
            .put("points_possible", d?.points ?: NULL)
            .put("submission_types", JSONArray().put("online_upload")).put("allowed_extensions", JSONArray())
            .put("description", d?.text ?: NULL)
            .put("html_url", IlosLogin.MAIN_URL)
            .put("submission", JSONObject().put("assignment_id", stableId(a.num))
                .put("workflow_state", if (a.submitted) "submitted" else "unsubmitted")
                .put("submitted_at", NULL).put("late", false).put("missing", false).put("excused", false)
                .put("score", NULL).put("grade", NULL).put("submission_type", NULL)
                .put("submission_comments", JSONArray()).put("submission_history", JSONArray()))
    }

    fun announcement(n: NoticeRow, courseId: Long, view: NoticeView?): JSONObject = JSONObject()
        .put("id", stableId(n.num)).put("title", view?.title ?: n.title)
        .put("message", view?.text?.let(::textHtml) ?: textHtml(n.preview))
        .put("body_opened", view != null)
        .put("posted_at", iso(n.postedAt ?: view?.postedAt))
        .put("context_code", "course_$courseId")
        .put("html_url", IlosLogin.MAIN_URL)
        .put("read_state", if (n.unread) "unread" else "read")
        .put("author", JSONObject().put("display_name", view?.writer ?: NULL))

    /** 글을 `message`(HTML로 읽힘)에: 꺾쇠·& 를 이스케이프하고 줄은 `<br>`. */
    fun textHtml(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")

    fun file(f: EFile, id: Long, source: String): JSONObject = JSONObject()
        .put("id", id).put("display_name", f.name).put("filename", f.name)
        .put("size", NULL).put("size_text", f.sizeText ?: NULL)
        .put("url", IlosLogin.ORIGIN + f.path).put("html_url", IlosLogin.MAIN_URL)
        .put("updated_at", NULL).put("locked_for_user", false).put("hidden_for_user", false)
        .put("source", source)

    const val MAX_TEXT = 8000
}

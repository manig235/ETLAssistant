package kr.snu.etlassistant.schoolnotice

import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.NoticeDates
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.LocalDate

/*
 * 학교 공개 공지 모니터링(2026-12-08, 사용자 요청: 장학금·해외 프로그램·수강신청 공지를 놓치지 않게).
 * 사용자가 고른 공개 게시판의 첫 쪽 목록(번호·제목·날짜·링크)만 읽고 새 글을 알린다. 본문은 받지 않는다(누르면 브라우저로 원문).
 * 이 파일은 `android.*` 없이 쓴다(Windows 백엔드도 컴파일한다): 게시판 표·목록 파서·계획(새 글/기준선/키워드/날짜 줄).
 * 게시판 내용은 신뢰하지 않는 데이터다: 제목은 알림에 넣기 전에 다듬고 자르며, 링크는 그 게시판 호스트의 https만 남긴다.
 */

/** 목록의 글 하나. [date]는 목록에 적힌 등록일(못 읽으면 null). [url]은 그 게시판 호스트의 https 주소. */
data class BoardPost(val id: String, val title: String, val date: LocalDate?, val url: String)

/**
 * 게시판 하나. 새 사이트는 [SchoolNoticeBoards.ALL]에 한 줄(+ 목록 모양이 다르면 [parse]에 새 파서)로 더한다.
 * [group]은 설정 화면의 묶음 이름.
 */
data class NoticeBoard(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    val parse: (String, NoticeBoard) -> List<BoardPost> = SchoolNoticeParser::bbsidx,
) {
    val host: String get() = URI(url).host
}

object SchoolNoticeBoards {
    const val SCHOOL = "학교"
    const val COLLEGE = "단과대학"
    const val DEPT = "학과"

    /**
     * 2026-12-08에 익명 GET으로 첫 쪽 모양을 확인한 게시판. 공대 학과 중 같은 CMS(`…?md=v&bbsidx=N` 글 링크, 표 한 줄에 글 하나)인 곳만 넣었다.
     * 다른 CMS라 뺀 곳: 기계(me, kboard)·재료(mse)·산업(ie, kboard)·에너지자원(ere, gnuboard)·건설환경(cuee, gnuboard)·화학생물(cbe, .do)·
     * 컴퓨터(cse, 스크립트 화면)·건축(스크립트 화면)·전기정보(ee, 연결 시간 초과).
     */
    val ALL: List<NoticeBoard> = listOf(
        NoticeBoard("snu", "서울대 공지", SCHOOL, "https://www.snu.ac.kr/snunow/notice/genernal"),
        NoticeBoard("eng", "공과대학 공지", COLLEGE, "https://eng.snu.ac.kr/communication/notice/notice"),
        NoticeBoard("nucleng", "원자핵공학과", DEPT, "https://nucleng.snu.ac.kr/community/notice"),
        NoticeBoard("naoe", "조선해양공학과", DEPT, "https://naoe.snu.ac.kr/news/notice"),
        NoticeBoard("aerospace", "항공우주공학과", DEPT, "https://aerospace.snu.ac.kr/board/notice"),
    )

    val HOSTS: Set<String> get() = ALL.map { it.host }.toSet()

    fun byId(id: String): NoticeBoard? = ALL.firstOrNull { it.id == id }
}

object SchoolNoticeParser {
    private val ROW = Regex("<tr\\b[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LINK = Regex("<a\\b[^>]*href=\"([^\"]*[?&]bbsidx=(\\d+)[^\"]*)\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TXT_SPAN = Regex("<span\\b[^>]*class=\"txt\"[^>]*>(.*?)</span>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    /** 제목 옆 표시("첨부파일 있음", 새 글 아이콘 글). */
    private val BADGE = Regex("<span\\b[^>]*class=\"[^\"]*(?:icon|blind)[^\"]*\"[^>]*>.*?</span>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val DATE = Regex("(\\d{4})\\s*[.\\-/]\\s*(\\d{1,2})\\s*[.\\-/]\\s*(\\d{1,2})")
    const val TITLE_MAX = 200

    /**
     * 서울대 홈페이지 CMS(본부·공대·학과 공통): 표 한 줄에 `…?md=v&bbsidx=N`(학과에 따라 `bm=v`) 링크 하나.
     * 날짜는 링크를 뺀 나머지 칸에서 찾는다(제목에 든 날짜와 헷갈리지 않게). 고정 공지가 일반 글과 겹치면 하나로.
     */
    fun bbsidx(html: String, board: NoticeBoard): List<BoardPost> = ROW.findAll(html).mapNotNull { row ->
        val r = row.groupValues[1]
        val a = LINK.find(r) ?: return@mapNotNull null
        val inner = TXT_SPAN.find(a.groupValues[3])?.groupValues?.get(1) ?: a.groupValues[3]
        val title = EtlLogic.htmlToText(BADGE.replace(inner, ""), TITLE_MAX).replace(Regex("\\s+"), " ").trim()
        val url = resolve(board, a.groupValues[1].replace("&amp;", "&")) ?: return@mapNotNull null
        if (title.isEmpty()) return@mapNotNull null
        val date = DATE.find(r.removeRange(a.range))?.let { m ->
            runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        BoardPost(a.groupValues[2], title, date, url)
    }.distinctBy { it.id }.toList()

    /** 상대 주소를 게시판 주소 기준으로 풀고, 같은 호스트의 https만 남긴다(목록 쪽 번호 `page=`는 뗀다). */
    fun resolve(board: NoticeBoard, href: String): String? = runCatching {
        val u = URI(board.url).resolve(href.trim())
        if (u.scheme != "https" || u.host != board.host || u.userInfo != null) return null
        val query = u.rawQuery?.split('&')?.filter { it.isNotEmpty() && !it.startsWith("page=") }?.joinToString("&")
        "https://${u.host}${u.rawPath}" + (if (query.isNullOrEmpty()) "" else "?$query")
    }.getOrNull()
}

/** 게시판 하나의 기록. [ready]면 기준선을 잡았다(처음 읽기에 성공한 뒤). [seen]은 최근 것부터 [SchoolNoticePlan.SEEN_MAX]개. */
data class BoardState(val seen: List<String> = emptyList(), val checkedAt: Long = 0L, val ready: Boolean = false)

data class SchoolNoticeState(val boards: Map<String, BoardState> = emptyMap()) {
    fun toJson(): String = JSONObject().put("version", 1).put("boards", JSONObject().also { o ->
        boards.forEach { (id, b) -> o.put(id, JSONObject().put("seen", JSONArray(b.seen)).put("checkedAt", b.checkedAt).put("ready", b.ready)) }
    }).toString()

    companion object {
        fun fromJson(s: String?): SchoolNoticeState = try {
            val o = JSONObject(s ?: return SchoolNoticeState()).optJSONObject("boards") ?: JSONObject()
            SchoolNoticeState(o.keys().asSequence().mapNotNull { id ->
                val b = o.optJSONObject(id) ?: return@mapNotNull null
                val arr = b.optJSONArray("seen") ?: JSONArray()
                id to BoardState((0 until arr.length()).map { arr.optString(it) }, b.optLong("checkedAt"), b.optBoolean("ready"))
            }.toMap())
        } catch (_: Exception) {
            SchoolNoticeState()
        }
    }
}

object SchoolNoticePlan {
    /** 게시판마다 이만큼에 한 번(확인 작업은 15분마다 돈다). */
    const val INTERVAL_MS = 3L * 3600 * 1000
    /** 실패한 게시판은 이만큼 뒤에 다시. */
    const val RETRY_MS = 30L * 60 * 1000
    private const val SLACK_MS = 10L * 60 * 1000
    const val SEEN_MAX = 300
    const val KEYWORDS_MAX = 20

    /** 이번에 읽을 게시판. 시계가 크게 뒤로 갔으면(저장 시각이 미래) 바로. */
    fun due(state: SchoolNoticeState, chosen: List<NoticeBoard>, nowMs: Long): List<NoticeBoard> = chosen.filter { b ->
        val at = state.boards[b.id]?.checkedAt ?: 0L
        at <= 0 || at > nowMs + 60_000 || nowMs - at >= INTERVAL_MS - SLACK_MS
    }

    /** 고르지 않은 게시판 기록은 지운다(다시 고르면 기준선부터: 그동안의 글이 한꺼번에 오지 않게). */
    fun prune(state: SchoolNoticeState, chosen: List<NoticeBoard>): SchoolNoticeState =
        SchoolNoticeState(state.boards.filterKeys { id -> chosen.any { it.id == id } })

    /** 설정의 키워드(쉼표·줄바꿈으로 나눔). 비면 전부 알린다. */
    fun keywords(raw: String?): List<String> =
        raw.orEmpty().split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(KEYWORDS_MAX)

    fun matches(title: String, keywords: List<String>): Boolean = keywords.isEmpty() || keywords.any { title.contains(it, ignoreCase = true) }

    /**
     * 게시판 하나의 읽기 결과를 반영한다. [posts]가 null이거나 비었으면 실패(목록 모양이 바뀌었을 수도 있다): 기록은 그대로, [RETRY_MS] 뒤 다시.
     * 기준선 전(처음 읽기)이면 본 것으로만 남기고 알리지 않는다. 키워드에 안 맞는 새 글도 본 것으로 남긴다(나중에 키워드를 바꿔도 지난 글은 안 옴).
     */
    fun apply(prev: BoardState?, posts: List<BoardPost>?, nowMs: Long, keywords: List<String>): Pair<BoardState, List<BoardPost>> {
        if (posts.isNullOrEmpty()) return (prev ?: BoardState()).copy(checkedAt = nowMs - INTERVAL_MS + RETRY_MS) to emptyList()
        val ids = posts.map { it.id }
        if (prev == null || !prev.ready) return BoardState(ids.distinct().take(SEEN_MAX), nowMs, true) to emptyList()
        val seen = prev.seen.toHashSet()
        val fresh = posts.filter { it.id !in seen && matches(it.title, keywords) }.distinctBy { it.id }
        return BoardState((ids + prev.seen).distinct().take(SEEN_MAX), nowMs, true) to fresh
    }

    private const val WEEKDAYS = "월화수목금토일"
    private val APPLY_WORDS = Regex("신청|모집|접수|선발|지원|마감|기한|등록")

    private fun day(d: LocalDate) = "${d.monthValue}/${d.dayOfMonth}(${WEEKDAYS[d.dayOfWeek.value - 1]})"

    /**
     * 제목에서 찾은 날짜로 만든 한 줄(본문은 보지 않는다). 날짜 둘이면 "12/11(금)~12/28(월)", 하나면 "12/4(금)"(앞에 "~"나 뒤에 "까지"가 있으면 "~12/4(금)"),
     * 셋 이상이면 정하지 못해 null. 신청·모집·접수 같은 말이 있으면 "신청 기간:", 아니면 "일정:". 연도 없는 날짜는 등록일([posted], 모르면 [today]) 기준.
     */
    fun periodLine(title: String, posted: LocalDate?, today: LocalDate): String? {
        val base = (posted ?: today).atStartOfDay(EtlLogic.KST).toInstant()
        val days = NoticeDates.findDays(title, base).sorted()
        val range = when (days.size) {
            2 -> day(days[0]) + "~" + day(days[1])
            1 -> (if (title.contains('~') || title.contains("까지")) "~" else "") + day(days[0])
            else -> return null
        }
        return (if (APPLY_WORDS.containsMatchIn(title)) "신청 기간: " else "일정: ") + range
    }
}

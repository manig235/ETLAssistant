package kr.snu.etlassistant.schoolnotice

import android.content.Context
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.Notice
import kr.snu.etlassistant.notify.NoticeText
import kr.snu.etlassistant.notify.NotificationPoster
import kr.snu.etlassistant.notify.NotifySettings
import kr.snu.etlassistant.phase0.CodexRunner
import java.time.Instant
import java.time.LocalDate

/** 설정(고른 게시판·키워드)과 게시판별 기록. 기본은 아무 게시판도 안 고름 = 요청 없음. */
class SchoolNoticeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("school_notice", Context.MODE_PRIVATE)

    @Synchronized fun boards(): List<NoticeBoard> =
        prefs.getString("boards", "").orEmpty().split(',').mapNotNull { SchoolNoticeBoards.byId(it.trim()) }.distinctBy { it.id }
    /** 끈 게시판 기록도 함께 지운다: 다시 고르면 기준선부터(그동안 쌓인 글이 한꺼번에 오지 않게). */
    @Synchronized fun saveBoards(list: List<NoticeBoard>) {
        prefs.edit().putString("boards", list.joinToString(",") { it.id }).putString("state", SchoolNoticePlan.prune(state(), list).toJson()).apply()
    }
    @Synchronized fun keywords(): String = prefs.getString("keywords", "").orEmpty()
    @Synchronized fun saveKeywords(s: String) { prefs.edit().putString("keywords", s.take(300)).apply() }
    @Synchronized fun state(): SchoolNoticeState = SchoolNoticeState.fromJson(prefs.getString("state", null))
    @Synchronized fun saveState(s: SchoolNoticeState) { prefs.edit().putString("state", s.toJson()).apply() }

    /** 설정 목록의 한 줄 설명. */
    fun summary(): String = boards().let { b -> if (b.isEmpty()) "꺼짐" else b.joinToString(", ") { it.name } }
}

object SchoolNoticeCheck {
    private const val BIG_LINES = 8
    private const val TITLE_MAX = 90

    /** 확인 작업([kr.snu.etlassistant.notify.NotifyRunner.runCheck])에서 부른다. 서울대 모드에서 고른 게시판이 있을 때만. 예외를 던지지 않는다. */
    @Synchronized
    fun run(context: Context, settings: NotifySettings, now: Instant) {
        runCatching {
            if (!School.current.isSnu) return
            val store = SchoolNoticeStore(context)
            val chosen = store.boards()
            if (chosen.isEmpty()) return
            val nowMs = now.toEpochMilli()
            var state = SchoolNoticePlan.prune(store.state(), chosen)
            val due = SchoolNoticePlan.due(state, chosen, nowMs)
            if (due.isEmpty()) return
            val keywords = SchoolNoticePlan.keywords(store.keywords())
            val today = now.atZone(EtlLogic.KST).toLocalDate()
            val notices = mutableListOf<Notice>()
            var failed = 0
            var baseline = 0 // 처음 읽어 기준선만 잡은 게시판(알림 0건과 구분)
            for (b in due) {
                val posts = try { SchoolNoticeClient.fetch(b) } catch (e: Exception) { failed++; log("${b.id} 실패: ${e.message ?: e.javaClass.simpleName}"); null }
                val before = state.boards[b.id]
                val (next, fresh) = SchoolNoticePlan.apply(before, posts, nowMs, keywords)
                if (before?.ready != true && next.ready) baseline++
                state = SchoolNoticeState(state.boards + (b.id to next))
                if (fresh.isNotEmpty()) notices += notice(b, fresh, today)
            }
            store.saveState(state)
            notices.forEach { NotificationPoster.post(context, it, settings) }
            log("게시판 ${due.size}개, 알림 ${notices.size}건" + (if (baseline > 0) ", 기준선 ${baseline}개" else "") + (if (failed > 0) ", 실패 $failed" else ""))
        }.onFailure { log("확인 실패: ${it.javaClass.simpleName}") }
    }

    /**
     * 게시판별 묶음 알림. 글 하나면 본문을 누르면 그 원문, 여럿이면 게시판 목록을 외부 브라우저로 연다.
     * 글 하나이고 제목에서 날짜를 찾았으면 "내 일정에 넣기" 버튼이 채팅 입력창을 채운다(보내지는 않는다).
     */
    fun notice(board: NoticeBoard, posts: List<BoardPost>, today: LocalDate): Notice {
        val titles = posts.map { NoticeText.safe(it.title, TITLE_MAX) }
        val periods = posts.map { SchoolNoticePlan.periodLine(NoticeText.clean(it.title), it.date, today) }
        val single = posts.size == 1
        val prefill = periods.first()?.takeIf { single }?.let { "${board.name} 공지 '${titles.first()}' $it 내 일정에 넣어줘" }
        return Notice(
            channel = Channel.SCHOOL_NOTICE,
            title = NoticeText.cut(if (single) board.name + " 새 공지" else "${board.name} 새 공지 ${posts.size}개", NoticeText.TITLE_MAX),
            text = NoticeText.cut(titles.joinToString(", "), NoticeText.LINE_MAX),
            bigText = NoticeText.joinLimited(titles.indices.map { i ->
                (if (single) "" else "• ") + titles[i] + (periods[i]?.let { "\n" + (if (single) "" else "  ") + it } ?: "")
            }, BIG_LINES),
            tag = "school-notice:${board.id}",
            browserUrl = if (single) posts.first().url else board.url,
            prefill = prefill,
            prefillAction = prefill?.let { "내 일정에 넣기" },
        )
    }

    private fun log(msg: String) {
        runCatching { CodexRunner.log.line("[school-notice] $msg") }
    }
}

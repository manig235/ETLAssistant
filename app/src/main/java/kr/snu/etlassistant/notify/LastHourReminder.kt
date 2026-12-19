package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.EtlLogic
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/**
 * 마감 1시간 전 미제출 다시 알림의 방식(2026-12-08). 저장값 null(아직 묻지 않음)은 [NORMAL]처럼 동작한다.
 * [label]은 설정 칩, [choice]는 묻는 창·첫 실행 안내의 선택지.
 */
enum class LastHourMode(val key: String, val label: String, val choice: String, val desc: String) {
    NORMAL("normal", "일반 알림", "일반 알림으로", "마감 알림처럼 와요. 방해 금지 시간에는 끝난 뒤에 보내요."),
    ALARM("alarm", "알람 소리", "알람 소리로", "알람 소리로 울려요. 방해 금지 시간에도 와요."),
    OFF("off", "끔", "안 받을래요", "1시간 전에 다시 알리지 않아요."),
    ;

    companion object {
        fun fromKey(k: String?): LastHourMode? = values().firstOrNull { it.key == k }
        fun of(s: NotifySettings): LastHourMode = s.lastHour ?: NORMAL
    }
}

/**
 * 마감 1시간 전에 아직 안 낸 과제·내 마감을 한 번 더 알린다(순수, 2026-12-08). 사용자가 고른 기본 시점과 별개이고,
 * 마지막 1시간 안에 마감 알림이 이미 나갔으면(1시간 이하 시점을 골랐거나 더 넓은 시점이 늦게 나감) 보내지 않는다.
 * 제출 여부는 넘겨받은 [Snapshot](확인 작업은 새로 받은 것, 알람은 받아 둔 캐시) 기준이다. 시험은 [MyDeadlines.toItems]가 이미 뺐다.
 */
object LastHourReminder {
    const val TITLE = "마감 1시간 남았어요 · 아직 안 냈어요"
    const val QUESTION = "마감 1시간 전에 아직 안 냈으면 한 번 더 알려 드릴까요?"
    private const val LEAD_MINUTES = 60
    private val LEAD: Duration = Duration.ofMinutes(LEAD_MINUTES.toLong())

    /** 마감 시각(분)을 넣어 마감이 미뤄지면 다시 알린다. */
    fun key(a: AssignmentItem, due: Instant) = "last-hour:${a.courseId}:${a.assignmentId}:${due.epochSecond / 60}"

    private fun eligible(a: AssignmentItem, now: Instant): Boolean =
        a.due?.isAfter(now) == true && !a.submitted && !a.missing && a.online

    /** 마지막 1시간 안에 이 과제의 마감 알림이 이미 나갔는가. */
    private fun covered(state: NotifyState, a: AssignmentItem, due: Instant): Boolean {
        val m = "deadline-m:${a.courseId}:${a.assignmentId}:"
        val h = "deadline:${a.courseId}:${a.assignmentId}:" // 예전 시간 단위 키
        val since = due.minus(LEAD).toEpochMilli()
        return state.fired.any { (k, at) ->
            when {
                k.startsWith(m) -> at >= since || (k.substring(m.length).toIntOrNull() ?: Int.MAX_VALUE) <= LEAD_MINUTES
                k.startsWith(h) -> at >= since || (k.substring(h.length).toIntOrNull() ?: Int.MAX_VALUE) <= LEAD_MINUTES / 60
                else -> false
            }
        }
    }

    private fun pending(a: AssignmentItem, state: NotifyState, now: Instant): Boolean {
        val due = a.due ?: return false
        return eligible(a, now) && !state.fired.containsKey(key(a, due)) && !covered(state, a, due)
    }

    /**
     * 이번 확인에서 보낼 알림. [regular]는 같은 확인에서 나가는 기본 마감 알림(같은 과제면 이것을 보내지 않는다).
     * [quiet]이면 일반 알림은 미루고(기본 마감 알림과 같음) 알람 소리는 그대로 보낸다.
     */
    fun notices(snapshot: Snapshot, state: NotifyState, now: Instant, settings: NotifySettings, quiet: Boolean, regular: List<Notice>): List<Notice> {
        val mode = LastHourMode.of(settings)
        if (!settings.deadlineAlerts || mode == LastHourMode.OFF || (quiet && mode == LastHourMode.NORMAL)) return emptyList()
        val sending = regular.flatMap { it.firedKeys }.filter { it.startsWith("deadline-m:") }.map { it.substringBeforeLast(':') + ":" }.toSet()
        return snapshot.assignments
            .filter { a -> pending(a, state, now) && Duration.between(now, a.due) <= LEAD && "deadline-m:${a.courseId}:${a.assignmentId}:" !in sending }
            .distinctBy { it.courseId to it.assignmentId }
            .map { notice(it, mode, now) }
    }

    /** 다음 1시간 전 시점(알람 예약용). 꺼져 있거나 없으면 null. */
    fun nextAt(snapshot: Snapshot, state: NotifyState, now: Instant, settings: NotifySettings): Instant? {
        if (!settings.deadlineAlerts || LastHourMode.of(settings) == LastHourMode.OFF) return null
        return snapshot.assignments.filter { pending(it, state, now) }
            .mapNotNull { a -> a.due!!.minus(LEAD).takeIf { it.isAfter(now) } }
            .minOrNull()
    }

    /** `{과목} {과제} · 오늘 23:59 마감`(KST). */
    fun body(a: AssignmentItem, now: Instant): String {
        val d = ZonedDateTime.ofInstant(a.due, EtlLogic.KST)
        val day = if (d.toLocalDate() == ZonedDateTime.ofInstant(now, EtlLogic.KST).toLocalDate()) "오늘" else "내일"
        val time = "%02d:%02d".format(d.hour, d.minute)
        return NoticeText.cut("${NoticeText.course(a.courseName)} ${NoticeText.name(a.name)} · $day $time 마감", NoticeText.LINE_MAX)
    }

    private fun notice(a: AssignmentItem, mode: LastHourMode, now: Instant): Notice {
        val mine = a.courseId == MyDeadlines.COURSE_ID
        return Notice(
            channel = if (mode == LastHourMode.ALARM) Channel.DEADLINE_URGENT else Channel.DEADLINE,
            title = TITLE,
            text = body(a, now),
            url = NoticeText.assignmentUrl(a),
            // 같은 과제의 앞선 마감 알림을 이것으로 바꾼다(알림창에 하나만).
            tag = "deadline:${a.courseId}:${a.assignmentId}",
            firedKeys = listOf(key(a, a.due!!)),
            agenda = mine,
            mineItemId = a.assignmentId.takeIf { mine },
            hide = a.takeIf { it.courseId > 0 }?.let { HiddenAssignmentStore.of(it, 0L) },
        )
    }
}

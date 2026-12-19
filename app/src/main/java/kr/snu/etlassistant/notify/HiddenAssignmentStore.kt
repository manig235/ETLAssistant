package kr.snu.etlassistant.notify

import android.content.Context
import kr.snu.etlassistant.etl.HiddenAssignment
import kr.snu.etlassistant.etl.HiddenAssignments

/**
 * 사용자가 숨긴 eTL 과제(2026-11-30, [HiddenAssignments]). 폰 안 SharedPreferences에만 두고 eTL에는 보내지 않는다.
 * 백업·기기 간 이전 제외 규칙(`data_extraction_rules.xml`)은 앱 전체에 적용된다.
 * 바꾸면 일정 위젯·캘린더 넣기·다음 알람 예약을 다시 맞춘다. [CourseFilterStore.load]가 이 목록을 함께 읽어
 * 내 일정·마감 알림·브리핑·위젯·캘린더가 같은 판정을 쓴다.
 */
class HiddenAssignmentStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized fun load(): HiddenAssignments = HiddenAssignments.fromJson(prefs.getString(KEY, null))

    fun hide(item: AssignmentItem, now: Long = System.currentTimeMillis()) = hide(of(item, now))

    @Synchronized fun hide(item: HiddenAssignment) {
        if (item.courseId <= 0) return
        save(load().with(item))
    }

    @Synchronized fun unhide(courseId: Long, assignmentId: Long) = save(load().without(courseId, assignmentId))

    /** 받아 둔 과제로 이름·마감 기록을 맞춘다(바뀐 게 없으면 쓰지 않는다). */
    @Synchronized fun refresh(items: List<AssignmentItem>) {
        val before = load()
        if (before.isEmpty()) return
        val after = before.refresh(items.filter { it.courseId > 0 }.map { of(it, 0L) })
        if (after != before) prefs.edit().putString(KEY, after.toJson()).apply()
    }

    /** 기기 간 연동이 받은 목록을 넣을 때도 이 경로를 쓴다. */
    fun save(h: HiddenAssignments) {
        prefs.edit().putString(KEY, h.toJson()).apply()
        runCatching { kr.snu.etlassistant.widget.HomeWidgets.dataChanged(app) }
        runCatching { kr.snu.etlassistant.calendar.CalendarExport.requestSync(app) }
        // 다음 마감 알람을 다시 고른다(알림 게시·잠금이 있어 화면 스레드에서 돌리지 않는다).
        Thread { runCatching { TimedNotifications.reschedule(app) } }.start()
    }

    companion object {
        const val PREFS = "hidden_assignments"
        private const val KEY = "state"

        fun of(a: AssignmentItem, now: Long) =
            HiddenAssignment(a.courseId, a.assignmentId, a.name, a.courseName, a.due?.toEpochMilli(), now)
    }
}

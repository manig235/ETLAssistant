package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.TimetableLogic
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MorningAlarmCheckTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val tomorrow = LocalDate.of(2026, 12, 9) // 수요일
    private fun at(date: LocalDate, hm: String): Instant {
        val (h, m) = hm.split(':').map { it.toInt() }
        return date.atTime(h, m).atZone(zone).toInstant()
    }
    private val evening = at(tomorrow.minusDays(1), "21:30")
    private val weekly = TimetableLogic.Weekly("1,2", 1, listOf(
        TimetableLogic.CourseMeetings(1, "회로이론", listOf(TimetableLogic.Meeting("수", "9:30", "10:45", "301-101"))),
        TimetableLogic.CourseMeetings(2, "자료구조", listOf(TimetableLogic.Meeting("수", "11:00", "12:15", null))),
        TimetableLogic.CourseMeetings(3, "오후 수업", listOf(TimetableLogic.Meeting("목", "14:00", "15:15", null))),
    ), emptyList())
    private fun day(changes: List<TimetableLogic.Change> = emptyList(), filter: CourseFilter = CourseFilter(), date: LocalDate = tomorrow) =
        filter.timetableDay(TimetableLogic.day(weekly, date, changes))
    private fun judge(alarm: Instant?, d: TimetableLogic.Day = day(), now: Instant = evening) = MorningAlarmCheck.judge(d, alarm, now, zone)

    @Test fun noAlarmIsMissingAndNoticeSuggestsAlarm90MinutesBefore() {
        val r = judge(null)
        assertEquals(MorningAlarmCheck.Verdict.MISSING, r.verdict)
        assertEquals("회로이론", r.first?.course)
        val n = MorningAlarmCheck.notice(r, evening, zone)
        assertEquals("내일 아침 알람이 없어요", n.title)
        assertEquals("내일 9:30 회로이론 · 알람이 꺼져 있거나 수업 뒤에 맞춰져 있어요", n.text)
        assertEquals(listOf("morning-alarm:2026-12-09"), n.firedKeys)
        assertEquals(MorningAlarmCheck.Alarm(8, 0, "영민이: 회로이론"), n.alarm)
    }

    @Test fun alarmBeforeClassIsFine() {
        assertEquals(MorningAlarmCheck.Verdict.HAS_ALARM, judge(at(tomorrow, "07:30")).verdict)
        assertEquals(MorningAlarmCheck.Verdict.HAS_ALARM, judge(at(tomorrow, "04:00")).verdict)
    }

    @Test fun alarmAfterClassStartIsMissing() {
        assertEquals(MorningAlarmCheck.Verdict.MISSING, judge(at(tomorrow, "09:30")).verdict)
        assertEquals(MorningAlarmCheck.Verdict.MISSING, judge(at(tomorrow.plusDays(1), "07:00")).verdict)
    }

    @Test fun tonightAlarmDefersUntilItPasses() {
        val tonight = at(tomorrow.minusDays(1), "23:00")
        val r = judge(tonight)
        assertEquals(MorningAlarmCheck.Verdict.DEFER, r.verdict)
        assertEquals(tonight.plusSeconds(60), r.recheckAt)
        assertEquals(MorningAlarmCheck.Verdict.DEFER, judge(at(tomorrow, "03:59")).verdict)
    }

    @Test fun noMorningClassMeansNothingToCheck() {
        val thursday = day(date = tomorrow.plusDays(1)) // 14:00 수업만
        assertEquals(MorningAlarmCheck.Verdict.NO_CLASS, judge(null, thursday, at(tomorrow, "21:30")).verdict)
    }

    @Test fun cancelledAndHiddenClassesAreSkipped() {
        val cancel = TimetableLogic.Change(1, tomorrow, "휴강", "회로이론", courseId = 1)
        val r = judge(null, day(listOf(cancel)))
        assertEquals("자료구조", r.first?.course) // 남은 오전 수업 기준
        val hidden = CourseFilter().with(CourseRef(1, "회로이론"), CourseMode.HIDE).with(CourseRef(2, "자료구조"), CourseMode.HIDE)
        assertEquals(MorningAlarmCheck.Verdict.NO_CLASS, judge(null, day(filter = hidden)).verdict)
    }

    @Test fun beforeNineWaitsAndAfterFourIsTooLate() {
        val r = judge(null, now = at(tomorrow.minusDays(1), "18:00"))
        assertEquals(MorningAlarmCheck.Verdict.WAIT, r.verdict)
        assertEquals(at(tomorrow.minusDays(1), "21:00"), r.recheckAt)
        assertEquals(MorningAlarmCheck.Verdict.NO_CLASS, judge(null, now = at(tomorrow, "05:00")).verdict)
    }

    @Test fun afterMidnightTargetIsTodayAndSaysToday() {
        val now = at(tomorrow, "01:00")
        assertEquals(tomorrow, MorningAlarmCheck.targetDate(now, zone))
        assertEquals(tomorrow, MorningAlarmCheck.targetDate(evening, zone))
        assertEquals("오늘 아침 알람이 없어요", MorningAlarmCheck.notice(judge(null, now = now), now, zone).title)
    }

    @Test fun nextWindowSkipsDaysWithoutMorningClass() {
        val days = (0L until 8L).map { day(date = tomorrow.plusDays(it)) }
        // 수요일(9일) 다음 오전 수업은 다음 주 수요일(16일) → 15일 21시.
        assertEquals(at(tomorrow.plusDays(6), "21:00"), MorningAlarmCheck.nextWindowAt(days, evening, zone))
    }

    @Test fun timedPlanPostsOnceRespectsQuietAndCancelsAfterAlarmSet() {
        val days = listOf(day())
        val s = NotifySettings()
        fun plan(alarm: Instant?, settings: NotifySettings = s) =
            TimedNotifications.plan(null, emptyList(), emptyList(), NotifyState(), evening, settings, zone = zone, morningDays = days, nextAlarmClock = alarm)
        assertEquals(listOf("morning-alarm:2026-12-09"), plan(null).plan.notices.map { it.tag })
        assertTrue(plan(null, s.copy(quietEnabled = true, quietStartMinutes = 21 * 60, quietEndMinutes = 7 * 60)).plan.notices.isEmpty())
        assertTrue(plan(null, s.copy(morningAlarmCheck = false)).plan.notices.isEmpty())
        val set = plan(at(tomorrow, "07:00"))
        assertTrue(set.plan.notices.isEmpty())
        assertEquals(listOf("morning-alarm:2026-12-09"), set.cancelTags)
    }

    @Test fun nonClockAlarmBeforeClassDefersInsteadOfCountingAsWakeUp() {
        val fmm = at(tomorrow, "06:10") // 삼성 Find My Mobile·캘린더 일정 알림도 setAlarmClock을 쓴다
        val r = MorningAlarmCheck.judge(day(), fmm, evening, zone, nextIsClock = false)
        assertEquals(MorningAlarmCheck.Verdict.DEFER, r.verdict)
        assertEquals(fmm.plusSeconds(60), r.recheckAt)
        assertEquals(MorningAlarmCheck.Verdict.HAS_ALARM, MorningAlarmCheck.judge(day(), fmm, evening, zone, nextIsClock = true).verdict)
        assertEquals(MorningAlarmCheck.Verdict.MISSING, MorningAlarmCheck.judge(day(), at(tomorrow, "10:00"), evening, zone, nextIsClock = false).verdict)
    }

    @Test fun deferredMorningKeepsCheckingUntilClassStarts() {
        val morning = at(tomorrow, "06:11")
        // 미뤄 두지 않은 아침은 04시 뒤에 보지 않는다(울린 알람 뒤에 "없음"으로 오인하지 않게).
        assertEquals(MorningAlarmCheck.Verdict.NO_CLASS, MorningAlarmCheck.judge(day(), null, morning, zone).verdict)
        assertEquals(MorningAlarmCheck.Verdict.MISSING, MorningAlarmCheck.judge(day(), null, morning, zone, waiting = true).verdict)
        assertEquals(MorningAlarmCheck.Verdict.HAS_ALARM, MorningAlarmCheck.judge(day(), at(tomorrow, "07:30"), morning, zone, waiting = true).verdict)
        assertEquals(MorningAlarmCheck.Verdict.NO_CLASS, MorningAlarmCheck.judge(day(), null, at(tomorrow, "09:31"), zone, waiting = true).verdict)
        // 권할 시각(8:00)이 지났으면 알람 버튼을 빼서 내일 알람이 생기지 않게.
        val late = at(tomorrow, "08:11")
        assertNull(MorningAlarmCheck.notice(MorningAlarmCheck.judge(day(), null, late, zone, waiting = true), late, zone).alarm)
        assertEquals("8:00 알람 만들기", MorningAlarmCheck.buttonLabel(MorningAlarmCheck.Alarm(8, 0, "")))
    }

    @Test fun timedPlanFollowsNonClockAlarmIntoTheMorning() {
        val days = listOf(day(date = tomorrow.minusDays(1)), day())
        val s = NotifySettings()
        fun plan(now: Instant, alarm: Instant?, clock: Boolean, state: NotifyState = NotifyState()) =
            TimedNotifications.plan(null, emptyList(), emptyList(), state, now, s, zone = zone, morningDays = days, nextAlarmClock = alarm, nextAlarmIsClock = clock)
        val first = plan(at(tomorrow, "03:30"), at(tomorrow, "04:10"), clock = false)
        assertTrue(first.plan.notices.isEmpty())
        assertEquals(listOf("morning-alarm-wait:2026-12-09"), first.plan.silentKeys)
        assertEquals(at(tomorrow, "04:11"), first.nextAt)
        val state = NotifyState().also { st -> first.plan.silentKeys.forEach { st.fired[it] = 0L } }
        val then = plan(at(tomorrow, "04:11"), at(tomorrow, "11:00"), clock = false, state = state)
        assertEquals(listOf("morning-alarm:2026-12-09"), then.plan.notices.map { it.tag })
        assertEquals("오늘 아침 알람이 없어요", then.plan.notices.single().title)
        val found = plan(at(tomorrow, "04:11"), at(tomorrow, "07:30"), clock = true, state = state)
        assertTrue(found.plan.notices.isEmpty())
        assertEquals(listOf("morning-alarm:2026-12-09"), found.plan.silentKeys) // 찾았으니 그 아침은 끝
        assertTrue(MorningAlarmCheck.isClockApp("com.sec.android.app.clockpackage", emptySet()))
        assertFalse(MorningAlarmCheck.isClockApp("com.samsung.android.fmm", setOf("com.sec.android.app.clockpackage")))
        assertFalse(MorningAlarmCheck.isClockApp(null, emptySet()))
    }
}

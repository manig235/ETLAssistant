package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.HiddenAssignments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** 마감 1시간 전 미제출 다시 알림(2026-12-08). */
class LastHourReminderTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    /** 2026-12-08(화) 23:14 KST: 23:59 마감까지 45분. */
    private val now: Instant = Instant.parse("2026-12-08T14:14:00Z")
    private val due: Instant = Instant.parse("2026-12-08T14:59:00Z")
    /** 기본 시점(24시간·3시간 전). */
    private val settings = NotifySettings()

    private fun asg(id: Long, due: Instant? = this.due, cid: Long = 1, submitted: Boolean = false, online: Boolean = true) =
        AssignmentItem(cid, "자료구조", id, "HW$id", due, online, null, "https://myetl.snu.ac.kr/courses/$cid/assignments/$id", submitted, false)

    /** 3시간·24시간 전 알림은 이미 갔다(마지막 1시간 전에). */
    private fun state(vararg extra: Pair<String, Long>) = NotifyState(
        fired = (listOf(1L, 2L, 3L).flatMap { id ->
            listOf("deadline-m:1:$id:180" to due.minusSeconds(3 * 3600).toEpochMilli(), "deadline-m:1:$id:1440" to due.minusSeconds(3 * 3600).toEpochMilli())
        } + extra).toMap().toMutableMap(),
        announcementBaselineDone = true,
    )

    private fun plan(s: Snapshot, st: NotifyState = state(), set: NotifySettings = settings, at: Instant = now) =
        NotificationPlanner.plan(s, st, at, set, seoul).notices.filter { it.title == LastHourReminder.TITLE }

    @Test fun unsubmittedGetsOneFixedNotice() {
        val n = plan(Snapshot(now, listOf(asg(1)), emptyList())).single()
        assertEquals("자료구조 HW1 · 오늘 23:59 마감", n.text)
        assertEquals(Channel.DEADLINE, n.channel)
        assertEquals("https://myetl.snu.ac.kr/courses/1/assignments/1", n.url)
        assertTrue(n.firedKeys.single().startsWith("last-hour:1:1:"))
        // 한 번 보냈으면 다시 안 보낸다.
        val after = state(n.firedKeys.single() to now.toEpochMilli())
        assertTrue(plan(Snapshot(now, listOf(asg(1)), emptyList()), after, at = now.plusSeconds(600)).isEmpty())
    }

    @Test fun submittedOrOfflineOrFarIsSkipped() {
        assertTrue(plan(Snapshot(now, listOf(asg(1, submitted = true)), emptyList())).isEmpty())
        assertTrue(plan(Snapshot(now, listOf(asg(1, online = false)), emptyList())).isEmpty())
        assertTrue(plan(Snapshot(now, listOf(asg(1)), emptyList()), at = due.minusSeconds(2 * 3600)).isEmpty())
        assertTrue(plan(Snapshot(now, listOf(asg(1)), emptyList()), at = due.plusSeconds(1)).isEmpty())
    }

    @Test fun userChosenOneHourWindowIsNotDoubled() {
        val set = settings.copy(deadlineWindowsMinutes = listOf(1440, 180, 60))
        // 같은 확인에서 사용자 1시간 시점이 나가면 이것은 안 보낸다.
        val all = NotificationPlanner.plan(Snapshot(now, listOf(asg(1)), emptyList()), state(), now, set, seoul).notices
        assertEquals(listOf("마감 임박 · 자료구조"), all.map { it.title })
        // 이미 보냈으면(기록 시각과 무관) 이후 확인에서도 안 보낸다.
        assertTrue(plan(Snapshot(now, listOf(asg(1)), emptyList()), state("deadline-m:1:1:60" to 0L), set).isEmpty())
        // 넓은 시점이 마지막 1시간 안에 늦게 나갔어도 안 보낸다.
        val late = NotifyState(fired = mutableMapOf("deadline-m:1:1:180" to now.toEpochMilli()), announcementBaselineDone = true)
        assertTrue(plan(Snapshot(now, listOf(asg(1)), emptyList()), late).isEmpty())
        // 다음 알람은 1시간 전 시점 하나(사용자 시점과 같은 시각).
        val early = due.minusSeconds(2 * 3600)
        assertEquals(due.minusSeconds(3600), NotificationPlanner.nextDeadlineCheckAt(Snapshot(early, listOf(asg(1)), emptyList()), state(), early, set))
    }

    @Test fun nextCheckIncludesLastHourAndStopsWhenOff() {
        val early = due.minusSeconds(2 * 3600)
        val snap = Snapshot(early, listOf(asg(1)), emptyList())
        assertEquals(due.minusSeconds(3600), NotificationPlanner.nextDeadlineCheckAt(snap, state(), early, settings))
        assertNull(NotificationPlanner.nextDeadlineCheckAt(snap, state(), early, settings.copy(lastHour = LastHourMode.OFF)))
    }

    @Test fun hiddenAndMutedCoursesAreSilent() {
        val snap = Snapshot(now, listOf(asg(1), asg(2, cid = 2), asg(3)), emptyList())
        val st = state("deadline-m:2:2:180" to 0L, "deadline-m:2:2:1440" to 0L)
        val filter = CourseFilter(modes = mapOf(2L to CourseMode.MUTE),
            hiddenItems = HiddenAssignments().with(HiddenAssignmentStore.of(asg(3), 1L)))
        val p = CourseMute.plan(snap, st, now, settings, filter, seoul)
        assertEquals(listOf("last-hour:1:1:"), p.notices.flatMap { it.firedKeys }.map { it.substringBeforeLast(':') + ":" })
        // 끈 과목·숨긴 과제의 키는 조용히 기록돼 다시 켜도 몰려오지 않는다.
        assertTrue(p.silentKeys.any { it.startsWith("last-hour:2:2:") })
        assertTrue(p.silentKeys.any { it.startsWith("last-hour:1:3:") })
    }

    @Test fun myDeadlineIncludedExamExcluded() {
        val mine = listOf(
            MyDeadline(id = 11, title = "장학금 서류", due = due),
            MyDeadline(id = 12, title = "중간고사", due = due, kind = MyKind.EXAM),
            MyDeadline(id = 13, title = "끝낸 것", due = due, done = true),
        )
        val snap = MyDeadlines.merge(Snapshot(now, emptyList(), emptyList()), mine, now)
        // 3시간 전 알림은 이미 갔다.
        val n = plan(snap, NotifyState(fired = mutableMapOf("deadline-m:-1:11:180" to 0L, "deadline-m:-1:11:1440" to 0L), announcementBaselineDone = true)).single()
        assertEquals("내 마감 장학금 서류 · 오늘 23:59 마감", n.text)
        assertTrue(n.agenda)
        assertEquals(11L, n.mineItemId)
        assertNull(n.url)
    }

    @Test fun modesNormalAlarmOff() {
        val snap = Snapshot(now, listOf(asg(1)), emptyList())
        // 23:14는 방해 금지(23:00~07:00) 안.
        val quiet = settings.copy(quietEnabled = true)
        assertEquals(Channel.DEADLINE, plan(snap, set = settings.copy(lastHour = LastHourMode.NORMAL)).single().channel)
        assertEquals(Channel.DEADLINE, plan(snap, set = settings.copy(lastHour = null)).single().channel) // 아직 안 물음 = 일반
        assertTrue(plan(snap, set = quiet).isEmpty()) // 일반 알림은 방해 금지면 미룬다
        assertEquals(Channel.DEADLINE_URGENT, plan(snap, set = quiet.copy(lastHour = LastHourMode.ALARM)).single().channel) // 알람 소리는 그대로
        assertTrue(plan(snap, set = settings.copy(lastHour = LastHourMode.OFF)).isEmpty())
        assertTrue(plan(snap, set = settings.copy(deadlineAlerts = false)).isEmpty())
    }

    @Test fun tomorrowLabelAfterMidnight() {
        val late = Instant.parse("2026-12-08T14:50:00Z") // 23:50 KST
        val d = Instant.parse("2026-12-08T15:30:00Z") // 다음 날 00:30
        assertEquals("자료구조 HW1 · 내일 00:30 마감", LastHourReminder.body(asg(1, due = d), late))
    }
}

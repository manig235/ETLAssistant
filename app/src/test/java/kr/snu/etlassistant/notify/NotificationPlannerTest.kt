package kr.snu.etlassistant.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class NotificationPlannerTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    /** 2026-11-19(목) 12:00 KST */
    private val now: Instant = Instant.parse("2026-11-19T03:00:00Z")
    /** 이 테스트들은 방해 금지 23:00~07:00이 켜진 상태를 기준으로 쓰였다(기본값은 2026-11-21부터 꺼짐). */
    // 시점은 고정해 둔다(기본값이 바뀌어도 계획 로직 시험은 그대로): 3일, 24시간, 3시간, 1시간 전.
    private val settings = NotifySettings(quietEnabled = true, deadlineWindowsMinutes = listOf(4320, 1440, 180, 60))

    private fun asg(
        id: Long,
        due: Instant?,
        course: String = "강의$id",
        name: String = "과제$id",
        cid: Long = 1,
        online: Boolean = true,
        submitted: Boolean = false,
        missing: Boolean = false,
        url: String? = "https://myetl.snu.ac.kr/courses/$cid/assignments/$id",
    ) = AssignmentItem(cid, course, id, name, due, online, null, url, submitted, missing)

    private fun ann(id: Long, hoursAgo: Long = 1, course: String = "강의", title: String = "제목$id", text: String = "본문$id", url: String? = "https://myetl.snu.ac.kr/a/$id") =
        AnnouncementItem(id, 1, course, title, now.minus(Duration.ofHours(hoursAgo)), url, text)

    private fun snap(a: List<AssignmentItem> = emptyList(), n: List<AnnouncementItem> = emptyList()) = Snapshot(now, a, n)
    private fun state(done: Boolean = true, vararg keys: String) =
        NotifyState(fired = keys.associateWith { 0L }.toMutableMap(), announcementBaselineDone = done)

    private fun plan(s: Snapshot, st: NotifyState = state(), set: NotifySettings = settings, at: Instant = now) =
        NotificationPlanner.plan(s, st, at, set, seoul)

    private fun hours(h: Long) = now.plus(Duration.ofHours(h))

    // ---- 마감: 경계 ----------------------------------------------------------

    @Test fun exactlyWindowBoundaryFires() {
        val p = plan(snap(listOf(asg(1, hours(24)))))
        assertEquals(1, p.notices.size)
        assertEquals("deadline-m:1:1:1440", p.notices[0].firedKeys.first())
    }

    @Test fun oneSecondBeyondWindowFiresNextWindow() {
        val p = plan(snap(listOf(asg(1, hours(24).plusSeconds(1)))))
        assertEquals(1, p.notices.size)
        assertEquals(listOf("deadline-m:1:1:4320"), p.notices[0].firedKeys)
    }

    @Test fun beyondMaxWindowDoesNothing() {
        assertTrue(plan(snap(listOf(asg(1, hours(72).plusSeconds(1))))).notices.isEmpty())
        assertEquals(1, plan(snap(listOf(asg(1, hours(72))))).notices.size)
    }

    @Test fun pastDueNowAndNullDueAreIgnored() {
        val list = listOf(asg(1, now), asg(2, now.minusSeconds(1)), asg(3, null))
        assertTrue(plan(snap(list)).notices.isEmpty())
    }

    @Test fun submittedAndMissingAreIgnored() {
        val list = listOf(asg(1, hours(5), submitted = true), asg(2, hours(5), missing = true))
        assertTrue(plan(snap(list)).notices.isEmpty())
    }

    @Test fun oneSecondFromNowFires() {
        assertEquals(1, plan(snap(listOf(asg(1, now.plusSeconds(1))))).notices.size)
    }

    // ---- 마감: 키 --------------------------------------------------------------

    @Test fun firstCheckInside24hRecordsLooserKeysToo() {
        val n = plan(snap(listOf(asg(7, hours(10), cid = 3)))).notices
        assertEquals(1, n.size)
        assertEquals(setOf("deadline-m:3:7:1440", "deadline-m:3:7:4320"), n[0].firedKeys.toSet())
    }

    @Test fun firedKeyIsSkipped() {
        val st = state(true, "deadline-m:1:1:1440")
        assertTrue(plan(snap(listOf(asg(1, hours(10)))), st).notices.isEmpty())
    }

    @Test fun after72hFiredThen24hStillFires() {
        val st = state(true, "deadline-m:1:1:4320")
        val n = plan(snap(listOf(asg(1, hours(10)))), st).notices
        assertEquals(1, n.size)
        assertEquals("deadline-m:1:1:1440", n[0].firedKeys.first())
    }

    @Test fun duplicateAssignmentsInSnapshotCountOnce() {
        val a = asg(1, hours(10))
        val n = plan(snap(listOf(a, a))).notices
        assertEquals(1, n.size)
        assertEquals("deadline:1:1", n[0].tag)
    }

    @Test fun planDoesNotMutateState() {
        val st = state(false, "x")
        plan(snap(listOf(asg(1, hours(5))), listOf(ann(1))), st)
        assertEquals(setOf("x"), st.fired.keys)
        assertFalse(st.announcementBaselineDone)
    }

    @Test fun deadlineAlertsOffAndEmptyWindows() {
        val list = listOf(asg(1, hours(5)))
        assertTrue(plan(snap(list), set = settings.copy(deadlineAlerts = false)).notices.isEmpty())
        assertTrue(plan(snap(list), set = settings.copy(deadlineWindowsMinutes = emptyList())).notices.isEmpty())
    }

    @Test fun customWindowsUnsortedWork() {
        val set = settings.copy(deadlineWindowsMinutes = listOf(360, 2880, 720))
        val n = plan(snap(listOf(asg(1, hours(10)))), set = set).notices
        assertEquals(setOf("deadline-m:1:1:720", "deadline-m:1:1:2880"), n[0].firedKeys.toSet())
    }

    // ---- 마감: 묶음/단일/정렬 -----------------------------------------------------

    @Test fun singleHasSpecificTitleTagAndUrl() {
        val n = plan(snap(listOf(asg(5, hours(30), course = "자료구조", name = "HW1")))).notices.single()
        assertEquals(Channel.DEADLINE, n.channel)
        assertEquals("마감 임박 · 자료구조", n.title)
        assertEquals("deadline:1:5", n.tag)
        assertEquals("https://myetl.snu.ac.kr/courses/1/assignments/5", n.url)
        assertTrue(n.text.contains("HW1"))
        assertTrue(n.bigText!!.startsWith("• 11/20(금) 18:00 · 자료구조 — HW1 (1일 6시간 남음)"))
    }

    @Test fun singleRestoresMissingOrUnsafeAssignmentLinksFromIds() {
        for (url in listOf(null, "", "https://evil.example.com/x", "http://myetl.snu.ac.kr/x",
            "https://myetl.snu.ac.kr.evil.example/x", "https://myetl.snu.ac.kr/x\n" + "bad")) {
            val n = plan(snap(listOf(asg(5, hours(30), url = url)))).notices.single()
            assertEquals("https://myetl.snu.ac.kr/courses/1/assignments/5", n.url)
        }
    }

    @Test fun sameWindowGroupedInto1Notice() {
        val n = plan(snap(listOf(asg(1, hours(20)), asg(2, hours(10)), asg(3, hours(15))))).notices
        assertEquals(1, n.size)
        val g = n[0]
        assertEquals("마감 임박 3건 · 24시간 이내", g.title)
        assertEquals("deadline:wm1440", g.tag)
        assertEquals("https://myetl.snu.ac.kr/courses/1", g.url)
        val lines = g.bigText!!.lines()
        assertEquals(3, lines.size)
        // 마감 오름차순: 10h(2), 15h(3), 20h(1)
        assertTrue(lines[0].contains("과제2"))
        assertTrue(lines[1].contains("과제3"))
        assertTrue(lines[2].contains("과제1"))
        assertTrue(g.text.contains("과제2") && g.text.endsWith("외 2건"))
        assertEquals(3, g.firedKeys.count { it.endsWith(":1440") })
        assertEquals(3, g.firedKeys.count { it.endsWith(":4320") })
    }

    @Test fun window72LabelIs3Days() {
        val n = plan(snap(listOf(asg(1, hours(50)), asg(2, hours(60))))).notices.single()
        assertEquals("마감 임박 2건 · 3일 이내", n.title)
        assertEquals("deadline:wm4320", n.tag)
    }

    @Test fun differentWindowsGiveSeparateNoticesTightestFirst() {
        val n = plan(snap(listOf(asg(1, hours(60)), asg(2, hours(5)), asg(3, hours(70)), asg(4, hours(6))))).notices
        assertEquals(2, n.size)
        assertEquals("deadline:wm1440", n[0].tag)
        assertEquals("deadline:wm4320", n[1].tag)
        assertEquals("마감 임박 2건 · 24시간 이내", n[0].title)
    }

    @Test fun bigTextLimitedTo6LinesWithRemainder() {
        val list = (1L..9L).map { asg(it, hours(it)) }
        // 묶음을 보려는 시험이라 모두 같은 창(24시간)에 들어가게 창을 고정한다.
        val g = plan(snap(list), set = settings.copy(deadlineWindowsMinutes = listOf(4320, 1440))).notices.single()
        val lines = g.bigText!!.lines()
        assertEquals(7, lines.size)
        assertEquals("외 3건", lines.last())
        assertEquals(6, lines.count { it.startsWith("• ") })
        assertEquals(9, g.title.substringAfter("임박 ").substringBefore("건").toInt())
    }

    @Test fun exactlySixLinesHasNoRemainder() {
        val list = (1L..6L).map { asg(it, hours(it)) }
        val lines = plan(snap(list), set = settings.copy(deadlineWindowsMinutes = listOf(4320, 1440))).notices.single().bigText!!.lines()
        assertEquals(6, lines.size)
        assertFalse(lines.any { it.startsWith("외") })
    }

    @Test fun offlineMarked() {
        val n = plan(snap(listOf(asg(1, hours(5), online = false)))).notices.single()
        assertTrue(n.bigText!!.endsWith("(오프라인)"))
        assertTrue(n.text.endsWith("(오프라인)"))
        val online = plan(snap(listOf(asg(1, hours(5))))).notices.single()
        assertFalse(online.bigText!!.contains("오프라인"))
    }

    @Test fun sameDueTimeIsStableAndDoesNotThrow() {
        val list = listOf(asg(2, hours(5), course = "B"), asg(1, hours(5), course = "A"))
        val g = plan(snap(list)).notices.single()
        assertTrue(g.bigText!!.lines()[0].contains("A —"))
    }

    @Test fun emptySnapshotIsEmptyPlan() {
        val p = plan(snap())
        assertTrue(p.notices.isEmpty())
        assertTrue(p.silentKeys.isEmpty())
    }

    // ---- 방해 금지 ----------------------------------------------------------------

    @Test fun quietHoursProduceNothingAndNoKeys() {
        val quiet = Instant.parse("2026-11-19T14:30:00Z") // 23:30 KST
        val p = plan(snap(listOf(asg(1, hours(5))), listOf(ann(1))), state(true), at = quiet)
        assertTrue(p.notices.isEmpty())
        assertTrue(p.silentKeys.isEmpty())
        assertFalse(p.markBaselineDone)
    }

    @Test fun quietAfterMidnightAndBoundaries() {
        val s = snap(listOf(asg(1, hours(30))))
        // 03:00 KST = 18:00Z: 조용
        assertTrue(plan(s, at = Instant.parse("2026-11-18T18:00:00Z")).notices.isEmpty())
        // 06:59 KST 조용 / 07:00 KST 해제
        assertTrue(plan(s, at = Instant.parse("2026-11-18T21:59:00Z")).notices.isEmpty())
        assertEquals(1, plan(s, at = Instant.parse("2026-11-18T22:00:00Z")).notices.size)
        // 22:59 KST 해제 / 23:00 KST 조용
        assertEquals(1, plan(s, at = Instant.parse("2026-11-19T13:59:00Z")).notices.size)
        assertTrue(plan(s, at = Instant.parse("2026-11-19T14:00:00Z")).notices.isEmpty())
    }

    @Test fun quietUsesGivenZoneNotUtc() {
        val s = snap(listOf(asg(1, hours(30))))
        val at = Instant.parse("2026-11-19T03:00:00Z") // KST 12:00(낮), UTC 03:00(조용)
        assertEquals(1, NotificationPlanner.plan(s, state(), at, settings, seoul).notices.size)
        assertTrue(NotificationPlanner.plan(s, state(), at, settings, ZoneId.of("UTC")).notices.isEmpty())
    }

    @Test fun quietDisabledAllowsAlerts() {
        val quiet = Instant.parse("2026-11-19T14:30:00Z")
        val s = snap(listOf(asg(1, quiet.plusSeconds(3600))))
        assertEquals(1, plan(s, set = settings.copy(quietEnabled = false), at = quiet).notices.size)
    }

    @Test fun baselineRecordedEvenInQuietHours() {
        val quiet = Instant.parse("2026-11-19T14:30:00Z")
        val p = plan(snap(n = listOf(ann(1), ann(2))), state(false), at = quiet)
        assertTrue(p.notices.isEmpty())
        assertEquals(listOf("ann:1", "ann:2"), p.silentKeys)
        assertTrue(p.markBaselineDone)
    }

    // ---- 공지 --------------------------------------------------------------------

    @Test fun baselineFirstRunIsSilent() {
        val p = plan(snap(listOf(asg(1, hours(5))), listOf(ann(1), ann(2), ann(3), ann(4, hoursAgo = 100))), state(false))
        assertEquals(setOf("ann:1", "ann:2", "ann:3", "ann:4"), p.silentKeys.toSet())
        assertTrue(p.markBaselineDone)
        // 마감 알림은 기준선과 무관하게 나온다
        assertEquals(1, p.notices.size)
        assertEquals(Channel.DEADLINE, p.notices[0].channel)
    }

    @Test fun baselineAlreadyDoneNotMarkedAgain() {
        val p = plan(snap(n = listOf(ann(1))), state(true))
        assertFalse(p.markBaselineDone)
        assertTrue(p.silentKeys.isEmpty())
        assertEquals(1, p.notices.size)
    }

    @Test fun replayForgetsOnlyDeadlineAndAnnouncementKeys() {
        // 가상 eTL "지금 확인": 이미 알린 마감과 기준선만 잡힌 공지를 다시 알린다. 다른 기록(제출 점검, 내 알림 시각)은 그대로.
        val s = snap(listOf(asg(1, hours(5))), listOf(ann(1)))
        val st = state(false, "deadline-m:1:1:1440", "deadline-m:1:1:4320", "deadline:1:1:24", "ann:1", "submit:1:1:0", "mine-remind:5:60")
        assertTrue(plan(s, st).notices.isEmpty())
        NotificationPlanner.forgetForReplay(st)
        assertEquals(setOf("submit:1:1:0", "mine-remind:5:60"), st.fired.keys)
        assertTrue(st.announcementBaselineDone)
        assertEquals(listOf(Channel.DEADLINE, Channel.ANNOUNCEMENT), plan(s, st).notices.map { it.channel })
    }

    @Test fun announcementAlertsOffMeansNoBaseline() {
        val p = plan(snap(n = listOf(ann(1))), state(false), set = settings.copy(announcementAlerts = false))
        assertTrue(p.notices.isEmpty())
        assertTrue(p.silentKeys.isEmpty())
        assertFalse(p.markBaselineDone)
    }

    @Test fun firedAnnouncementsExcluded() {
        val p = plan(snap(n = listOf(ann(1), ann(2))), state(true, "ann:1"))
        assertEquals(1, p.notices.size)
        assertEquals("ann:2", p.notices[0].tag)
    }

    @Test fun threeAnnouncementsAreIndividualNewestFirst() {
        val n = plan(snap(n = listOf(ann(1, hoursAgo = 5), ann(2, hoursAgo = 1), ann(3, hoursAgo = 3)))).notices
        assertEquals(3, n.size)
        assertEquals(listOf("ann:2", "ann:3", "ann:1"), n.map { it.tag })
        n.forEach {
            assertEquals(Channel.ANNOUNCEMENT, it.channel)
            assertEquals(listOf(it.tag), it.firedKeys)
        }
        assertEquals("강의 · 새 공지", n[0].title)
        assertEquals("제목2", n[0].text)
        assertEquals("본문2", n[0].bigText)
        assertEquals("https://myetl.snu.ac.kr/a/2", n[0].url)
    }

    @Test fun fourAnnouncementsBecomeOneSummary() {
        val list = (1L..4L).map { ann(it, hoursAgo = it, course = "C$it") }
        val n = plan(snap(n = list)).notices.single()
        assertEquals("새 공지 4건", n.title)
        assertEquals("ann:summary", n.tag)
        assertEquals("https://myetl.snu.ac.kr/courses/1", n.url)
        assertEquals(setOf("ann:1", "ann:2", "ann:3", "ann:4"), n.firedKeys.toSet())
        assertEquals(4, n.bigText!!.lines().size)
        assertEquals("• [C1] 제목1", n.bigText!!.lines()[0])
    }

    @Test fun summaryLimitedTo8Lines() {
        val list = (1L..11L).map { ann(it, hoursAgo = it) }
        val n = plan(snap(n = list)).notices.single()
        val lines = n.bigText!!.lines()
        assertEquals(9, lines.size)
        assertEquals("외 3건", lines.last())
        assertEquals(11, n.firedKeys.size)
    }

    @Test fun announcementWithoutBodyHasNullBigText() {
        val n = plan(snap(n = listOf(ann(1, text = "  \n "))), state()).notices.single()
        assertNull(n.bigText)
    }

    // ---- 일정 공지 요약(2026-12-07) -------------------------------------------

    private val examText = "중간고사 일시: 11월 28일 19:00~21:00\n장소: 301동 118호\n지난 학기와 같은 방식으로 봅니다. 문의는 조교에게."

    @Test fun scheduleNoticeShowsLocalSummaryNotBody() {
        val n = plan(snap(n = listOf(ann(1, title = "중간고사 안내", text = examText)))).notices.single()
        assertEquals(listOf("일시: 11/28(토) 19:00~21:00", "장소: 301동 118호"), n.bigText!!.lines())
    }

    @Test fun aiSummaryWinsAndIsMarked() {
        val ai = kr.snu.etlassistant.etl.NoticeSummary(dateTime = "11/28(토) 19:00~21:00", notes = listOf("10분 전 입실"), ai = true)
        val n = plan(snap(n = listOf(ann(1, title = "중간고사 안내", text = examText).copy(summary = ai)))).notices.single()
        assertEquals(listOf("일시: 11/28(토) 19:00~21:00", "유의: 10분 전 입실", kr.snu.etlassistant.etl.NoticeSummaries.AI_MARK), n.bigText!!.lines())
    }

    @Test fun scheduleNoticeWithNothingFoundKeepsBody() {
        val n = plan(snap(n = listOf(ann(1, title = "기말고사 안내", text = "자세한 내용은 추후 공지")))).notices.single()
        assertEquals("자세한 내용은 추후 공지", n.bigText)
    }

    @Test fun summarizeTargetsOnlyIndividualScheduleNotices() {
        val exam = ann(1, title = "중간고사 안내", text = examText)
        val plain = ann(2, title = "자료 업로드", text = "3주차 자료")
        fun targets(list: List<AnnouncementItem>, st: NotifyState = state(), set: NotifySettings = settings, at: Instant = now) =
            NotificationPlanner.announcementsToSummarize(snap(n = list), st, at, set, seoul).map { it.id }
        assertEquals(listOf(1L), targets(listOf(exam, plain)))
        assertEquals(emptyList<Long>(), targets(listOf(exam), state(true, "ann:1")))
        assertEquals(emptyList<Long>(), targets(listOf(exam), state(done = false)))
        assertEquals(emptyList<Long>(), targets(listOf(exam), set = settings.copy(announcementAlerts = false)))
        assertEquals(emptyList<Long>(), targets(listOf(exam), at = Instant.parse("2026-11-19T15:00:00Z"))) // 00:00 KST 방해 금지
        // 묶음 알림(4개 이상)은 제목만 보여 요약하지 않는다.
        assertEquals(emptyList<Long>(), targets(listOf(exam) + (3L..5L).map { ann(it) }))
    }

    @Test fun announcementBodyCutTo300() {
        val n = plan(snap(n = listOf(ann(1, text = "가".repeat(700))))).notices.single()
        assertEquals(300, n.bigText!!.length)
        assertTrue(n.bigText!!.endsWith("…"))
    }

    @Test fun announcementForeignOrMissingUrlRestoredFromIds() {
        for (url in listOf(null, "https://myetl.snu.ac.kr.evil.com/x")) {
            val n = plan(snap(n = listOf(ann(1, url = url)))).notices.single()
            assertEquals("https://myetl.snu.ac.kr/courses/1/discussion_topics/1", n.url)
        }
    }

    @Test fun summaryLinksUseCourseOrHomeButNeverSendPersonalDeadlinesToEtl() {
        val acrossCourses = plan(snap(listOf(asg(1, hours(20)), asg(2, hours(20), cid = 2)))).notices.single()
        assertEquals("https://myetl.snu.ac.kr/", acrossCourses.url)
        val personal = listOf(asg(1, hours(20), cid = -1, url = null), asg(2, hours(20), cid = -1, url = null))
        assertNull(plan(snap(personal)).notices.single().url)
        assertNull(plan(snap(personal.take(1))).notices.single().url)
        val announcements = (1L..4L).map { ann(it).copy(courseId = it) }
        assertEquals("https://myetl.snu.ac.kr/", plan(snap(n = announcements)).notices.single().url)
    }

    @Test fun duplicateAnnouncementIdsCountOnce() {
        val n = plan(snap(n = listOf(ann(1), ann(1)))).notices
        assertEquals(1, n.size)
    }

    // ---- 안전 --------------------------------------------------------------------

    @Test fun controlCharsAndNewlinesAreSanitized() {
        val evil = "A\nB\r\nC\u0000D\u0007E\t\tF‮evil G"
        val n = plan(snap(listOf(asg(1, hours(5), course = evil, name = evil)))).notices.single()
        assertEquals("마감 임박 · A B C D E Fevil G", n.title)
        assertFalse(n.text.contains('\n'))
        assertEquals(1, n.bigText!!.lines().size)
        assertFalse(n.bigText!!.any { it == '\u0000' || it == '‮' || it == '\r' })
    }

    @Test fun longStringsAreTruncated() {
        val long = "가".repeat(500)
        val n = plan(snap(listOf(asg(1, hours(5), course = long, name = long)))).notices.single()
        assertTrue(n.title.length <= 80)
        assertTrue(n.title.endsWith("…"))
        assertTrue(n.text.length <= 140)
        assertTrue(n.bigText!!.length <= 140)
        val a = plan(snap(n = listOf(ann(1, course = long, title = long)))).notices.single()
        assertTrue(a.title.length <= 80)
        assertTrue(a.text.length <= 140)
        assertTrue(a.text.endsWith("…"))
    }

    @Test fun truncationDoesNotSplitSurrogatePairs() {
        val emoji = "😀".repeat(100)
        val n = plan(snap(n = listOf(ann(1, title = emoji)))).notices.single()
        assertTrue(n.text.length <= 140)
        assertFalse(Character.isHighSurrogate(n.text[n.text.length - 2]))
    }

    @Test fun groupLinesStayWithinLimit() {
        val long = "x".repeat(400)
        val g = plan(snap(listOf(asg(1, hours(5), course = long, name = long), asg(2, hours(6), online = false, course = long, name = long)))).notices.single()
        g.bigText!!.lines().forEach { assertTrue(it.length <= 140) }
        assertTrue(g.text.length <= 140)
    }

    @Test fun summaryTitlesSanitized() {
        val list = (1L..5L).map { ann(it, title = "a\nb$it") }
        val n = plan(snap(n = list)).notices.single()
        assertEquals(5, n.bigText!!.lines().size)
        assertFalse(n.text.contains('\n'))
    }

    // ---- 다음 확인 시각(정확한 시각 알람) ----------------------------------------

    private fun next(s: Snapshot, st: NotifyState = state(), set: NotifySettings = settings) =
        NotificationPlanner.nextDeadlineCheckAt(s, st, now, set)

    @Test fun defaultWindowsAre24h3h() {
        assertEquals(listOf(1440, 180), NotifySettings().deadlineWindowsMinutes)
    }

    /** 2026-12-07: 예전 기본값을 그대로 쓰던 사람만 새 기본값으로, 직접 고른 값은 그대로. */
    @Test fun migratesOnlyUntouchedOldDefault() {
        assertEquals(listOf(1440, 180), NotifySettings.migrateWindows(listOf(4320, 1440, 180, 10)))
        assertEquals(listOf(1440, 180), NotifySettings.migrateWindows(listOf(10, 180, 1440, 4320)))
        assertEquals(listOf(4320, 1440, 180), NotifySettings.migrateWindows(listOf(4320, 1440, 180)))
        assertEquals(listOf(4320, 1440, 180, 10, 60), NotifySettings.migrateWindows(listOf(4320, 1440, 180, 10, 60)))
        assertEquals(listOf(60), NotifySettings.migrateWindows(listOf(60)))
    }

    @Test fun nextCheckIsEarliestUnfiredWindow() {
        // 마감 5시간 뒤: 3시간 전(2시간 뒤)이 가장 이르다. 72·24시간 창은 이미 지났다.
        assertEquals(hours(2), next(snap(listOf(asg(1, hours(5))))))
        // 3시간 창을 띄웠으면 1시간 전(4시간 뒤)
        assertEquals(hours(4), next(snap(listOf(asg(1, hours(5)))), state(true, "deadline-m:1:1:180")))
    }

    @Test fun nextCheckAcrossAssignments() {
        val s = snap(listOf(asg(1, hours(30)), asg(2, hours(2))))
        // 과제2의 1시간 전(1시간 뒤)이 과제1의 24시간 전(6시간 뒤)보다 이르다.
        assertEquals(hours(1), next(s))
    }

    @Test fun nextCheckIgnoresSubmittedPastAndAllFired() {
        assertNull(next(snap(listOf(asg(1, hours(5), submitted = true)))))
        assertNull(next(snap(listOf(asg(1, hours(-1))))))
        assertNull(next(snap(listOf(asg(1, hours(5)))), state(true, "deadline-m:1:1:180", "deadline-m:1:1:60")))
        assertNull(next(snap(listOf(asg(1, hours(5)))), set = settings.copy(deadlineAlerts = false)))
    }

    @Test fun oneHourWindowFiresAtBoundary() {
        val p = plan(snap(listOf(asg(1, hours(1)))))
        assertEquals(1, p.notices.size)
        assertEquals("deadline-m:1:1:60", p.notices[0].firedKeys.first())
        assertTrue(p.notices[0].firedKeys.containsAll(listOf("deadline-m:1:1:180", "deadline-m:1:1:1440", "deadline-m:1:1:4320")))
    }

    @Test fun normalizeWindowsKeepsCustomValuesInRange() {
        // 프리셋에 없는 값(30분, 90분)도 남는다. 범위(10분~14일) 밖과 중복은 버린다.
        assertEquals(listOf(4320, 90, 30), NotifySettings.normalizeWindows(listOf(30, 4320, 5, 90, 30, 20_161)))
        assertEquals(NotifySettings.DEFAULT_DEADLINE_WINDOWS, NotifySettings.normalizeWindows(listOf(5)))
        assertEquals(NotifySettings.MAX_WINDOWS, NotifySettings.normalizeWindows((10..40).toList()).size)
    }

    @Test fun windowLabels() {
        assertEquals("30분", NotifySettings.windowLabel(30))
        assertEquals("1시간", NotifySettings.windowLabel(60))
        assertEquals("1시간 30분", NotifySettings.windowLabel(90))
        assertEquals("24시간", NotifySettings.windowLabel(1440))
        assertEquals("2일", NotifySettings.windowLabel(2880))
        assertEquals("36시간", NotifySettings.windowLabel(2160))
        assertEquals("7일", NotifySettings.windowLabel(10080))
    }

    @Test fun customThirtyMinuteWindowFiresAndSchedules() {
        val set = settings.copy(deadlineWindowsMinutes = listOf(1440, 30))
        // 마감 40분 전: 30분 창은 아직, 24시간 창에 해당
        assertEquals(listOf("deadline-m:1:1:1440"), plan(snap(listOf(asg(1, now.plus(Duration.ofMinutes(40))))), set = set).notices.single().firedKeys)
        // 24시간 창은 이미 알렸으면 다음 확인은 30분 전(10분 뒤)
        val st = state(true, "deadline-m:1:1:1440")
        assertEquals(now.plus(Duration.ofMinutes(10)), next(snap(listOf(asg(1, now.plus(Duration.ofMinutes(40))))), st, set))
        // 마감 30분 전: 30분 창
        val p = plan(snap(listOf(asg(1, now.plus(Duration.ofMinutes(30))))), st, set)
        assertEquals("deadline-m:1:1:30", p.notices.single().firedKeys.first())
        assertTrue(p.notices.single().title.isNotEmpty())
    }

    @Test fun legacyHourKeysCountAsFired() {
        // 업데이트 전(시간 단위 키)에 24시간 알림을 띄웠으면 다시 띄우지 않는다.
        val st = state(true, "deadline:1:1:24")
        assertTrue(plan(snap(listOf(asg(1, hours(20)))), st).notices.isEmpty())
        assertEquals(hours(17), next(snap(listOf(asg(1, hours(20)))), st))
    }

    @Test fun groupTitleUsesMinuteLabel() {
        val set = settings.copy(deadlineWindowsMinutes = listOf(90))
        val list = listOf(asg(1, now.plus(Duration.ofMinutes(80))), asg(2, now.plus(Duration.ofMinutes(85))))
        assertTrue(plan(snap(list), set = set).notices.single().title.contains("1시간 30분 이내"))
    }

    // ---- 시험 공지 -------------------------------------------------------------

    @Test fun examAnnouncementGetsBadgeAndRegisterDraft() {
        val n = plan(snap(n = listOf(ann(1, course = "자료구조", title = "중간고사 안내", text = "10/20 10시, 301동 102호")))).notices.single()
        assertEquals("자료구조 · 시험 공지", n.title)
        // 버튼은 "내 일정에 등록" 하나(예전 "일정 정리 부탁"은 등록 창 안의 링크로 합쳤다).
        assertNull(n.prefillAction)
        val d = ScheduleDraft.fromJson(n.draft)!!
        assertEquals(MyKind.EXAM, d.kind)
        assertEquals(1L, d.announcementId)
        assertEquals("자료구조 ‘중간고사 안내’ 공지 보고 시험 일정(날짜·시간·장소·준비물) 내 일정에 넣어줘 (공지 ID 1)", d.prefill)
        // 본문 누르기는 그대로 eTL 원문
        assertEquals("https://myetl.snu.ac.kr/a/1", n.url)
        val plain = plan(snap(n = listOf(ann(2)))).notices.single()
        assertNull(plain.draft)
        assertNull(plain.prefillAction)
    }

    @Test fun summaryDraftUsesFirstExamOrAssignment() {
        val anns = listOf(
            ann(1, title = "기말고사 장소"), ann(2, title = "과제 안내"), ann(3, title = "Quiz 3"), ann(4, title = "중간고사 일정"),
        )
        val n = plan(snap(n = anns)).notices.single()
        assertTrue(n.bigText!!.contains("(시험 공지)"))
        assertTrue(n.bigText!!.contains("(과제 공지)"))
        assertNotNull(ScheduleDraft.fromJson(n.draft))
        assertNull(n.prefillAction)
    }

    @Test fun assignmentAnnouncementGetsBadgeAndDeadlineDraft() {
        val n = plan(snap(n = listOf(ann(5, course = "회로이론", title = "[회로이론] 과제 3 안내", text = "11월 28일(금) 23:59까지 제출하세요")))).notices.single()
        assertEquals("회로이론 · 과제 공지", n.title)
        val d = ScheduleDraft.fromJson(n.draft)!!
        assertEquals(MyKind.DEADLINE, d.kind)
        assertEquals("과제 3 안내", d.title)
        assertTrue(d.prefill.contains("과제 마감(날짜·시간·제출 방법)"))
    }

    @Test fun examAnnouncementShowsSuppliesLine() {
        val n = plan(snap(n = listOf(ann(6, course = "물리", title = "중간고사 안내", text = "일시: 11월 30일 10:00\n준비물: 공학용 계산기, 신분증\n범위: 1~5장")))).notices.single()
        // 2026-12-07부터 일정 공지는 요약 줄(준비물 머리말은 한 번만).
        assertEquals(listOf("일시: 11/30(월) 10:00", "범위: 1~5장", "준비물: 공학용 계산기, 신분증"), n.bigText!!.lines())
    }
}

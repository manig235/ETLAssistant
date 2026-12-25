package kr.snu.etlassistant.chat

import kr.snu.etlassistant.chat.HomeLogic.Section
import kr.snu.etlassistant.etl.FakeEtl
import kr.snu.etlassistant.etl.HiddenAssignment
import kr.snu.etlassistant.etl.HiddenAssignments
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.meal.DayMenu
import kr.snu.etlassistant.meal.Meal
import kr.snu.etlassistant.meal.MealDecision
import kr.snu.etlassistant.meal.MealEntry
import kr.snu.etlassistant.meal.MealSettings
import kr.snu.etlassistant.meal.MenuItem
import kr.snu.etlassistant.meal.RestaurantMenu
import kr.snu.etlassistant.notify.Agenda
import kr.snu.etlassistant.notify.AnnouncementItem
import kr.snu.etlassistant.notify.AssignmentItem
import kr.snu.etlassistant.notify.CachedAnnouncement
import kr.snu.etlassistant.notify.CachedSnapshot
import kr.snu.etlassistant.notify.CourseFilter
import kr.snu.etlassistant.notify.CourseMode
import kr.snu.etlassistant.notify.CourseRef
import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyKind
import kr.snu.etlassistant.notify.SnapshotCacheLogic
import kr.snu.etlassistant.notify.SnapshotFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class HomeLogicTest {
    private val kst = HomeLogic.ZONE
    /** 2026-11-30(월) 09:00 KST. */
    private val now: Instant = LocalDateTime.of(2026, 11, 30, 9, 0).atZone(kst).toInstant()
    private val today = LocalDate.of(2026, 11, 30)
    private fun h(x: Long) = now.plus(Duration.ofHours(x))
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(kst).toInstant()

    private fun asg(cid: Long, aid: Long, due: Instant?, submitted: Boolean = false, missing: Boolean = false, course: String = "2026-2 자료구조 (001)") =
        AssignmentItem(cid, course, aid, "과제$aid", due, true, 10.0, "https://myetl.snu.ac.kr/courses/$cid/assignments/$aid", submitted, missing)

    private fun snap(vararg items: AssignmentItem, notices: List<CachedAnnouncement> = emptyList(), takenAt: Instant = now.minus(Duration.ofMinutes(12))) =
        CachedSnapshot(takenAt.toEpochMilli(), items.toList(), notices)

    private fun build(
        snapshot: CachedSnapshot? = null,
        mine: List<MyDeadline> = emptyList(),
        filter: CourseFilter = CourseFilter(),
        weekly: TimetableLogic.Weekly? = null,
        changes: List<TimetableLogic.Change> = emptyList(),
        hasToken: Boolean = true,
        demo: Boolean = false,
        meal: MealSettings = MealSettings(),
        menus: Map<LocalDate, DayMenu> = emptyMap(),
        at: Instant = now,
    ) = HomeLogic.build(HomeLogic.Input(at, hasToken, demo, snapshot, mine, filter, weekly, changes, meal, menus))

    private fun weekly(vararg courses: TimetableLogic.CourseMeetings) = TimetableLogic.Weekly("1,2", now.toEpochMilli(), courses.toList(), emptyList())
    private fun course(id: Long, name: String, day: String, start: String, end: String, room: String? = "301-101") =
        TimetableLogic.CourseMeetings(id, name, listOf(TimetableLogic.Meeting(day, start, end, room)))

    // ---- 빈 화면 ------------------------------------------------------------------

    @Test fun emptyEverythingKeepsMainSectionsEmptyAndHidesTheRest() {
        val home = build()
        assertEquals(today, home.today)
        assertEquals("11월 30일 (월)", home.dateLabel)
        assertNull("시간표가 없으면 오늘 수업 구역을 숨긴다", home.classes)
        assertTrue(home.urgent.isEmpty())
        assertTrue(home.week.isEmpty())
        assertEquals(0, home.overdue)
        assertTrue(home.exams.isEmpty())
        assertTrue(home.notices.isEmpty())
        assertTrue("토큰이 있으면 공지 구역은 빈 안내로 남는다", home.showNotices)
        assertNull(home.meal)
        assertFalse(home.connectHint)
        assertNull(home.takenAt)
        assertTrue("받아 둔 정보가 없으면 새로 받는다", home.stale)
        assertEquals("아직 eTL 정보를 받지 않았어요", HomeLogic.lastUpdated(home, now, loading = false))
        assertEquals("eTL 정보를 받는 중이에요…", HomeLogic.lastUpdated(home, now, loading = true))
    }

    // ---- 마감 --------------------------------------------------------------------

    @Test fun hiddenCourseAndHiddenAssignmentAreExcluded() {
        val filter = CourseFilter().with(CourseRef(2, "회로이론"), CourseMode.HIDE).copy(
            hiddenItems = HiddenAssignments().with(HiddenAssignment(1, 12, "과제12", "자료구조", h(3).toEpochMilli(), now.toEpochMilli())),
        )
        val home = build(snap(asg(1, 11, h(2)), asg(1, 12, h(3)), asg(2, 21, h(4), course = "2026-2 회로이론 (001)"), asg(1, 13, h(48))), filter = filter)
        assertEquals(listOf("과제11"), home.urgent.map { it.title })
        assertEquals(listOf("과제13"), home.week.map { it.title })
    }

    @Test fun submittedAndDoneAreExcludedEvenWhenFlaggedForAttention() {
        val problem = asg(1, 2, h(5), submitted = true).copy(check = kr.snu.etlassistant.etl.SubmitCheck(false, listOf("첨부 없음"), true))
        val home = build(snap(asg(1, 1, h(3), submitted = true), problem, asg(1, 3, h(30))),
            mine = listOf(MyDeadline(10, "끝낸 일", h(4), done = true), MyDeadline(11, "남은 일", h(6))))
        assertEquals(listOf("남은 일"), home.urgent.map { it.title })
        assertEquals(listOf("과제3"), home.week.map { it.title })
        assertTrue((home.urgent + home.week).none { it.done })
    }

    @Test fun twentyFourHourAndSevenDaySplitUsesKstBoundaries() {
        val lastDayEnd = today.plusDays(7).atStartOfDay(kst).toInstant() // 12/7 00:00 KST
        val home = build(snap(
            asg(1, 1, h(24)),                    // 정확히 24시간: 24시간 안
            asg(1, 2, h(24).plusSeconds(1)),     // 24시간 1초: 7일 쪽
            asg(1, 3, lastDayEnd.minusSeconds(60)), // 12/6 23:59 KST: 7일의 마지막 날
            asg(1, 4, lastDayEnd),               // 12/7 00:00 KST: 7일 밖
            asg(1, 5, h(-1), missing = true),    // 지난 미제출: 마감 지남
        ))
        assertEquals(listOf("과제1"), home.urgent.map { it.title })
        assertEquals(listOf("과제2", "과제3"), home.week.map { it.title })
        assertEquals(1, home.overdue)
        // 24시간 안 항목은 7일 목록에 다시 나오지 않는다.
        assertTrue(home.week.none { r -> home.urgent.any { it.id == r.id } })
    }

    @Test fun examIsListedSeparatelyNotAsDeadline() {
        val exam = MyDeadline(20, "중간고사", h(5), kind = MyKind.EXAM, end = h(7), location = "301동 118호", course = "자료구조")
        val farExam = MyDeadline(21, "기말고사", at(today.plusDays(10), 10), kind = MyKind.EXAM)
        val home = build(snap(asg(1, 1, h(2))), mine = listOf(exam, farExam, MyDeadline(22, "보고서", h(26))))
        assertEquals(listOf("과제1"), home.urgent.map { it.title })
        assertEquals(listOf("보고서"), home.week.map { it.title })
        assertEquals(1, home.exams.size)
        assertEquals(Agenda.Kind.EXAM, home.exams.single().kind)
        assertTrue(home.exams.single().title.contains("중간고사"))
        assertTrue((home.urgent + home.week).none { it.kind == Agenda.Kind.EXAM })
    }

    // ---- 오늘 수업 -------------------------------------------------------------------

    @Test fun cancelledClassIsShownCancelledAndNotPickedAsNext() {
        val w = weekly(course(1, "2026-2 자료구조 (001)", "월", "10:00", "11:15"), course(2, "2026-2 회로이론 (001)", "월", "13:00", "14:15"))
        val off = TimetableLogic.Change(1, today, "휴강", "자료구조", courseId = 1, note = "교수 출장")
        val classes = build(weekly = w, changes = listOf(off)).classes!!
        assertEquals(listOf("자료구조", "회로이론"), classes.map { it.course })
        assertEquals(HomeLogic.ClassState.CANCELLED, classes[0].state)
        assertEquals("휴강", HomeLogic.classBadge(classes[0].state))
        assertEquals("교수 출장", classes[0].note)
        assertEquals(HomeLogic.ClassState.NEXT, classes[1].state)
        assertEquals(1, classes.count { it.highlighted })
    }

    @Test fun classInProgressIsNowAndEarlierOnesAreDone() {
        val w = weekly(course(1, "아침 수업", "월", "08:00", "08:50"), course(2, "지금 수업", "월", "08:30", "10:00"), course(3, "오후 수업", "월", "14:00", "15:00"))
        val classes = build(weekly = w).classes!!
        assertEquals(listOf(HomeLogic.ClassState.DONE, HomeLogic.ClassState.NOW, HomeLogic.ClassState.LATER), classes.map { it.state })
        // 보강도 오늘 수업에 들어간다.
        val makeup = TimetableLogic.Change(2, today, "보강", "오후 수업", courseId = 3, start = "18:00", end = "19:00", room = "302-208")
        val withMakeup = build(weekly = w, changes = listOf(makeup)).classes!!
        assertEquals("보강", withMakeup.last().kind)
        assertEquals("302-208", withMakeup.last().room)
    }

    @Test fun timetableHiddenCourseIsLeftOutAndEmptyDayIsHonest() {
        val w = weekly(course(1, "2026-2 조교 과목 (001)", "월", "10:00", "11:00"), course(2, "2026-2 수요일 과목 (001)", "수", "10:00", "11:00"))
        val filter = CourseFilter().with(CourseRef(1, "조교 과목"), CourseMode.HIDE, hideFromTimetable = true)
        val classes = build(weekly = w, filter = filter).classes
        assertEquals("시간표는 있지만 오늘 보일 수업이 없다", emptyList<HomeLogic.ClassItem>(), classes)
    }

    // ---- 토큰 없음·가상 eTL ------------------------------------------------------------

    @Test fun noTokenShowsOnlyMyDeadlinesAndConnectHint() {
        val home = build(snap(asg(1, 1, h(2)), notices = listOf(notice(1, 1, h(-1)))), mine = listOf(MyDeadline(1, "장학금 서류", h(3))),
            weekly = weekly(course(-5, "직접 넣은 스터디", "월", "19:00", "21:00")), hasToken = false)
        assertTrue(home.connectHint)
        assertEquals(listOf("장학금 서류"), home.urgent.map { it.title })
        assertFalse("받아 둔 eTL 정보는 쓰지 않는다", home.showNotices)
        assertTrue(home.notices.isEmpty())
        assertNull(home.takenAt)
        assertFalse("토큰이 없으면 새로 받지 않는다", home.stale)
        assertNull(HomeLogic.lastUpdated(home, now, loading = false))
        assertEquals("직접 넣은 수업은 그대로 보인다", listOf("직접 넣은 스터디"), home.classes!!.map { it.course })
    }

    @Test fun demoModeUsesFakeEtlDataWithoutConnectHint() {
        val fake = FakeEtl { now }
        val names = mapOf(101L to "[가상] 회로이론", 102L to "[가상] 자료구조", 103L to "[가상] 글쓰기")
        val items = names.flatMap { (cid, name) -> SnapshotFetcher.mapAssignments(cid, name, fake.assignments(cid), now) }
        val anns = SnapshotFetcher.mapAnnouncements(fake.announcements(), names, now, 7)
        val cached = CachedSnapshot(now.toEpochMilli(), items, SnapshotCacheLogic.mergeAnnouncements(emptyList(), anns, now.toEpochMilli()))
        val home = build(cached, weekly = fake.weekly(now.toEpochMilli()), demo = true)
        assertTrue(home.demo)
        assertFalse(home.connectHint)
        assertEquals("마지막 업데이트: 09:00 · 가상 eTL", HomeLogic.lastUpdated(home, now, loading = false))
        // 오늘 마감(힙 구현 연습)은 24시간 안, 1~3일 뒤 마감은 7일, 제출한 에세이 초안은 빠진다.
        assertEquals(listOf("힙 구현 연습"), home.urgent.map { it.title })
        assertEquals(listOf("RC 회로 과제", "그래프 탐색 실습"), home.week.map { it.title })
        assertEquals(1, home.overdue)
        assertEquals(3, home.notices.size)
        assertEquals(Queries.AnnCategory.EXAM, home.notices.first { it.courseId == 101L }.category)
        // 월요일: 회로이론 10:00 수업이 다음 수업.
        assertEquals(HomeLogic.ClassState.NEXT, home.classes!!.single().state)
    }

    // ---- 공지·새로 받기 ------------------------------------------------------------------

    private fun notice(id: Long, cid: Long, at: Instant, cat: Queries.AnnCategory? = null) =
        CachedAnnouncement(id, cid, "2026-2 과목$cid (001)", "공지$id", at.toEpochMilli(), "https://myetl.snu.ac.kr/courses/$cid/discussion_topics/$id", cat?.name)

    @Test fun noticesAreRecentNewestFirstAndSkipHiddenCourses() {
        val filter = CourseFilter().with(CourseRef(9, "숨긴 과목"), CourseMode.HIDE)
        val home = build(snap(notices = listOf(notice(1, 1, h(-2), Queries.AnnCategory.CANCEL), notice(2, 1, h(-1)),
            notice(3, 9, h(-1)), notice(4, 1, h(-24 * 8)), notice(5, 1, h(-3)).copy(url = "https://evil.example/x"))), filter = filter)
        assertEquals(listOf(2L, 1L, 5L), home.notices.map { it.id })
        assertEquals("과목1", home.notices.first().course)
        assertEquals(Queries.AnnCategory.CANCEL, home.notices[1].category)
        assertNull("eTL 밖 주소는 열지 않는다", home.notices[2].url)
    }

    @Test fun refreshRuleMatchesMyAgendaThreeHours() {
        val n = now.toEpochMilli()
        assertFalse(HomeLogic.needsRefresh(true, n - HomeLogic.STALE_MS, n))
        assertTrue(HomeLogic.needsRefresh(true, n - HomeLogic.STALE_MS - 1, n))
        assertTrue("시계가 뒤로 가면 다시 받는다", HomeLogic.needsRefresh(true, n + 60_000, n))
        assertTrue(HomeLogic.needsRefresh(true, null, n))
        assertFalse(HomeLogic.needsRefresh(false, null, n))
    }

    @Test fun moodleNoticesPollOnlyWhileSessionLivesAndGapPassed() {
        val n = now.toEpochMilli()
        val poll = HomeLogic.NOTICE_POLL_MS
        assertTrue(HomeLogic.noticesDue(true, false, false, null, n, poll))
        assertFalse(HomeLogic.noticesDue(true, false, false, n - poll + 1, n, poll))
        assertTrue(HomeLogic.noticesDue(true, false, false, n - poll, n, poll))
        assertTrue("시계가 뒤로 가면 다시 받는다", HomeLogic.noticesDue(true, false, false, n + 60_000, n, poll))
        assertTrue("다시 들어오면 5분 기준", HomeLogic.noticesDue(true, false, false, n - HomeLogic.NOTICE_RESUME_MS, n, HomeLogic.NOTICE_RESUME_MS))
        assertFalse("세션이 끝나면 멈춘다", HomeLogic.noticesDue(true, true, false, null, n, poll))
        assertFalse("서울대는 하지 않는다", HomeLogic.noticesDue(false, false, false, null, n, poll))
        assertFalse("전체 새로 받기에 맡긴다", HomeLogic.noticesDue(true, false, true, null, n, poll))
    }

    @Test fun lastUpdatedShowsKstTimeAndDateWhenNotToday() {
        val home = build(snap(takenAt = now.minus(Duration.ofMinutes(12))))
        assertEquals("마지막 업데이트: 08:48", HomeLogic.lastUpdated(home, now, loading = false))
        assertEquals("마지막 업데이트: 08:48 · 새로 받는 중…", HomeLogic.lastUpdated(home, now, loading = true))
        // 오늘(KST 날짜)이 아니면 날짜를 붙인다. 자정 직후에 본 어제 23:50도 어제다.
        val yesterday = build(snap(takenAt = at(today.minusDays(1), 21, 30)))
        assertEquals("마지막 업데이트: 11/29 21:30", HomeLogic.lastUpdated(yesterday, now, loading = false))
        assertEquals("11/29 23:50", HomeLogic.updatedLabel(at(today.minusDays(1), 23, 50), at(today, 0, 30)))
        assertEquals("00:05", HomeLogic.updatedLabel(at(today, 0, 5), at(today, 23, 59)))
    }

    // ---- 구역 순서 -----------------------------------------------------------------------

    @Test fun countdownChangesAtKoreanMidnight() {
        assertEquals("D-day", HomeLogic.dayLabel(at(today, 23, 59), now))
        assertEquals("D-1", HomeLogic.dayLabel(at(today.plusDays(1), 0), now))
    }

    @Test fun shortcutsAndConversationsComeBeforeDeadlines() {
        val exam = MyDeadline(20, "중간고사", h(30), kind = MyKind.EXAM)
        val w = weekly(course(1, "2026-2 자료구조 (001)", "월", "10:00", "11:15"))
        val s = MealSettings(MealDecision.ON, listOf("student_center"))
        val full = build(snap(asg(1, 1, h(2)), asg(1, 2, h(40)), asg(1, 3, h(-5), missing = true), notices = listOf(notice(1, 1, h(-1)))),
            mine = listOf(exam), weekly = w, meal = s, menus = mapOf(today to menu(today, Meal.LUNCH to "커리")))
        assertEquals(listOf(Section.SHORTCUTS, Section.CONVERSATIONS, Section.URGENT, Section.WEEK, Section.OVERDUE, Section.EXAMS, Section.CLASSES, Section.NOTICES, Section.MEAL),
            HomeLogic.sections(full))
        // 비어 있으면 앞으로 7일(빈 안내)·대화·바로가기만. 시간표가 있으면 오늘 수업은 대화 다음.
        assertEquals(listOf(Section.SHORTCUTS, Section.CONVERSATIONS, Section.WEEK, Section.NOTICES), HomeLogic.sections(build()))
        assertEquals(listOf(Section.SHORTCUTS, Section.CONVERSATIONS, Section.WEEK, Section.CLASSES), HomeLogic.sections(build(weekly = w, hasToken = false)))
    }


    @Test fun semesterSetupCardFollowsDeadlines() {
        val home = HomeLogic.build(HomeLogic.Input(now, true, false, null, emptyList(), CourseFilter(), null, emptyList(), MealSettings(), emptyMap(), semesterSetup = true))
        assertEquals(listOf(Section.SHORTCUTS, Section.CONVERSATIONS, Section.WEEK, Section.SEMESTER_SETUP, Section.NOTICES), HomeLogic.sections(home))
    }

    @Test fun snapshotCacheKeepsRecentAnnouncementsAcrossChecks() {
        fun ann(id: Long, at: Instant, title: String = "공지$id", text: String = "") = AnnouncementItem(id, 1, "자료구조", title, at, "https://myetl.snu.ac.kr/x/$id", text)
        val first = SnapshotCacheLogic.mergeAnnouncements(emptyList(), listOf(ann(1, h(-30), "기말시험 안내"), ann(2, h(-200))), now.toEpochMilli())
        assertEquals(listOf(1L), first.map { it.id }) // 7일 지난 공지는 버린다
        assertEquals(Queries.AnnCategory.EXAM.name, first.single().category)
        // 다음 확인은 최근 이틀만 받아도 받아 둔 공지를 남긴다. 같은 ID는 새 값.
        val second = SnapshotCacheLogic.mergeAnnouncements(first, listOf(ann(3, h(-1)), ann(1, h(-30), "기말시험 안내(수정)")), now.toEpochMilli())
        assertEquals(listOf(3L, 1L), second.map { it.id })
        assertEquals("기말시험 안내(수정)", second.last().title)
        // 저장·읽기 왕복, 예전 저장본(공지 없음)도 그대로 읽힌다.
        val json = SnapshotCacheLogic.toJson(CachedSnapshot(now.toEpochMilli(), listOf(asg(1, 1, h(2))), second))
        assertEquals(second, SnapshotCacheLogic.fromJson(json)!!.announcements)
        val old = """{"version":1,"takenAt":1,"assignments":[]}"""
        assertTrue(SnapshotCacheLogic.fromJson(old)!!.announcements.isEmpty())
    }

    // ---- 학식 --------------------------------------------------------------------------

    private fun menu(date: LocalDate, vararg meals: Pair<Meal, String>) = DayMenu(date, listOf(
        RestaurantMenu("student_center", "학생회관식당", null, meals.associate { (m, item) -> m to MealEntry(listOf(MenuItem(item, 6000)), "11:00~14:30") }),
        RestaurantMenu("dure_midam", "두레미담", null, mapOf(Meal.LUNCH to MealEntry(listOf(MenuItem("비빔밥", 7000))))),
    ), now.toEpochMilli())

    @Test fun mealShowsNextEnabledMealOfChosenRestaurantsFromCacheOnly() {
        val s = MealSettings(MealDecision.ON, listOf("student_center"))
        val menus = mapOf(today to menu(today, Meal.BREAKFAST to "국밥", Meal.LUNCH to "커리", Meal.DINNER to "두루치기"),
            today.plusDays(1) to menu(today.plusDays(1), Meal.LUNCH to "내일 점심"))
        // 09:00: 아침은 꺼져 있으니 점심.
        val lunch = build(meal = s, menus = menus).meal!!
        assertEquals(Meal.LUNCH, lunch.meal)
        assertEquals("오늘", lunch.dayLabel)
        assertEquals(listOf("학생회관식당"), lunch.places.map { it.name })
        assertEquals("커리 6,000원", lunch.places.single().items.single())
        // 21:00: 오늘 끼니가 끝나 내일 점심.
        val late = build(meal = s, menus = menus, at = at(today, 21)).meal!!
        assertEquals(today.plusDays(1), late.date)
        assertEquals("내일", late.dayLabel)
        // 식당을 안 골랐거나 안 받기로 했으면, 받아 둔 메뉴가 없으면 숨긴다.
        assertNull(build(meal = MealSettings(MealDecision.ON), menus = menus).meal)
        assertNull(build(meal = s.copy(decision = MealDecision.DECLINED), menus = menus).meal)
        assertNull(build(meal = s).meal)
    }

    // ---- 대화·들어오는 길 -------------------------------------------------------------------

    @Test fun conversationsListWaitingFirstThenRunning() {
        val chats = listOf(ChatMeta("a", "과제 질문", 1, 1), ChatMeta("b", "시험 정리", 2, 2))
        val list = HomeLogic.conversations(running = linkedSetOf("a", "b", "new"), waiting = setOf("b"), chats = chats)
        assertEquals(listOf("b" to true, "a" to false, "new" to false), list.map { it.chatId to it.waiting })
        assertEquals(listOf("시험 정리", "과제 질문", "새 대화"), list.map { it.title })
    }

    @Test fun conversationEntriesGoToChatAndLauncherGoesHome() {
        val d = HomeLogic::destination
        assertEquals(HomeLogic.Destination.HOME, d(true, true, false, false, false))   // 런처로 새로 열기
        assertEquals(HomeLogic.Destination.HOME, d(true, false, false, false, false))  // 브리핑 알림·내 일정 알림 아래 화면·안내 끝
        assertEquals(HomeLogic.Destination.HOME, d(false, true, false, false, false))  // 떠 있던 앱을 런처로 다시 열기
        assertEquals(HomeLogic.Destination.KEEP, d(false, false, false, false, false))  // 로그인 완료 알림 등
        assertEquals(HomeLogic.Destination.CHAT, d(true, false, true, false, false))   // 답변 완료 알림
        assertEquals(HomeLogic.Destination.CHAT, d(false, false, false, true, false))  // 입력창 채우기
        assertEquals(HomeLogic.Destination.CHAT, d(true, false, false, false, true))   // 공유 → 영민이
    }
}

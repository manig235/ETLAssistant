package kr.snu.etlassistant.chat

import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.meal.DayMenu
import kr.snu.etlassistant.meal.Meal
import kr.snu.etlassistant.meal.MealDecision
import kr.snu.etlassistant.meal.MealSettings
import kr.snu.etlassistant.meal.MealText
import kr.snu.etlassistant.notify.Agenda
import kr.snu.etlassistant.notify.CachedSnapshot
import kr.snu.etlassistant.notify.CourseFilter
import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.NoticeText
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 홈 화면(2026-11-30, Windows 0.4.0 홈을 휴대폰에 맞춘 것)의 구역을 만든다. 안드로이드 API·저장소에 의존하지 않는 순수 함수다.
 * 저장소를 읽는 일은 [HomeData](화면 밖 스레드)가 하고, 여기서는 받아 둔 값과 지금 시각만으로 계산한다(네트워크 없음).
 *
 * - 마감은 "내 일정"과 같은 [Agenda.build](숨긴 과목·하나씩 숨긴 과제 제외, 제출·완료 제외)를 KST로 돌려 24시간 안/앞으로 7일로 나눈다.
 *   시험은 마감에서 빼고 "다가오는 시험"에 따로 둔다.
 * - 오늘 수업은 시간표 화면과 같은 [TimetableLogic.day] + [CourseFilter.timetableDay](시간표에서도 숨긴 과목 제외). 휴강은 휴강으로 보이고
 *   다음 수업으로 고르지 않는다.
 * - eTL 토큰이 없으면 받아 둔 eTL 정보는 쓰지 않는다(내 마감·직접 넣은 수업만).
 * - 구역 순서는 [sections](마감 → 대화 → 오늘 수업 → 공지 → 학식 → 바로가기), 날짜 아래 한 줄은 [lastUpdated].
 */
object HomeLogic {
    val ZONE: ZoneId = EtlLogic.KST
    /** "내 일정"과 같은 기준: 받아 둔 과제가 3시간보다 오래됐으면 뒤에서 새로 받는다. */
    const val STALE_MS = 3 * 3600 * 1000L
    /** 공지는 최근 7일. */
    const val NOTICE_DAYS = 7L
    /** 구역마다 보일 최대 줄 수(나머지는 "외 N개", 제목을 누르면 전체 화면). */
    const val MAX_ROWS = 5
    const val MAX_NOTICES = 5
    const val MAX_MEAL_PLACES = 3
    /** 진행 중인 대화가 확인을 기다릴 때 홈 위쪽 배너. */
    const val APPROVAL_WAITING = "대화에서 확인을 기다려요 · 눌러서 확인하기"
    const val CONNECT_HINT = "eTL을 연결하면 과목의 마감과 공지를 볼 수 있어요."
    /** 연결 안내. "eTL을"의 조사가 학교 이름에 따라 바뀌어 Moodle 학교는 "…에 연결하면"으로 쓴다. */
    fun connectHint(school: kr.snu.etlassistant.etl.School): String =
        if (!school.isSnu) "${school.lmsName}에 연결하면 과목의 마감과 공지를 볼 수 있어요." else CONNECT_HINT

    data class Input(
        val now: Instant,
        val hasToken: Boolean,
        /** 가상 eTL 사용 중(위쪽에 늘 표시). */
        val demo: Boolean = false,
        val snapshot: CachedSnapshot? = null,
        val mine: List<MyDeadline> = emptyList(),
        val filter: CourseFilter = CourseFilter(),
        /** 수강편람 시간표 + 직접 넣은 수업([kr.snu.etlassistant.etl.TimetableStore.load]). */
        val weekly: TimetableLogic.Weekly? = null,
        val changes: List<TimetableLogic.Change> = emptyList(),
        val meal: MealSettings = MealSettings(),
        /** 받아 둔 학식 메뉴(오늘·내일). */
        val menus: Map<LocalDate, DayMenu> = emptyMap(),
        /** "이번 학기 시험 일정 정리하기" 카드를 보일지([SemesterSetup.visible]). */
        val semesterSetup: Boolean = false,
    )

    enum class ClassState { DONE, NOW, NEXT, LATER, CANCELLED }

    data class ClassItem(
        val start: String,
        val end: String,
        val course: String,
        val room: String?,
        /** "정규" | "보강" | "일정". */
        val kind: String,
        val note: String?,
        val state: ClassState,
    ) {
        val highlighted: Boolean get() = state == ClassState.NOW || state == ClassState.NEXT
    }

    data class Notice(
        val id: Long,
        val courseId: Long,
        val course: String,
        val title: String,
        val postedAt: Instant,
        val url: String?,
        val category: Queries.AnnCategory?,
    )

    data class MealPlace(val id: String, val name: String, val hours: String?, val items: List<String>)

    data class MealCard(val date: LocalDate, val meal: Meal, val dayLabel: String, val places: List<MealPlace>, val more: Int)

    data class Home(
        val today: LocalDate,
        /** "11월 30일 (월)". */
        val dateLabel: String,
        /** eTL 토큰이 없고 가상 eTL도 아님: "eTL 연결" 안내. */
        val connectHint: Boolean,
        val demo: Boolean,
        /** 받아 둔 eTL 정보의 시각(토큰이 없으면 null). */
        val takenAt: Instant?,
        /** 뒤에서 새로 받아야 하는가(토큰 있음 + 없거나 3시간보다 오래됨). */
        val stale: Boolean,
        /** 오늘 수업. null이면 시간표가 아예 없어 구역을 숨긴다. 비어 있으면 "오늘은 수업이 없어요". */
        val classes: List<ClassItem>?,
        /** 24시간 안 미완료 마감(시험 제외). */
        val urgent: List<Agenda.Row>,
        /** 오늘~6일 뒤(KST 날짜) 미완료 마감 중 24시간 안에 들지 않은 것(시험 제외). */
        val week: List<Agenda.Row>,
        /** 지난 미완료 마감 수. */
        val overdue: Int,
        /** 7일 안의(보는 중인 것 포함) 시험. */
        val exams: List<Agenda.Row>,
        /** 최근 7일 공지(숨긴 과목 제외), 최신순 전체. 화면은 앞의 [MAX_NOTICES]개. */
        val notices: List<Notice>,
        /** 공지 구역을 보일지(토큰이 있을 때만; 비어 있으면 빈 안내). */
        val showNotices: Boolean,
        val meal: MealCard?,
        val semesterSetup: Boolean = false,
    )

    fun build(input: Input): Home {
        val now = input.now
        val today = now.atZone(ZONE).toLocalDate()
        val snapshot = input.snapshot.takeIf { input.hasToken }
        val assignments = input.filter.visibleAssignments(snapshot?.assignments.orEmpty())
        val schedule = Agenda.build(assignments, input.mine, now, ZONE, Agenda.Filter.ALL, hideDone = true)
        val future = schedule.upcoming.flatMap { it.rows }
        val deadline = { r: Agenda.Row -> (r.kind == Agenda.Kind.ASSIGNMENT || r.kind == Agenda.Kind.MINE) && !r.done }
        val urgent = schedule.urgent.filter(deadline)
        val urgentIds = urgent.map { it.id }.toSet()
        return Home(
            today = today,
            dateLabel = dateLabel(today),
            connectHint = !input.hasToken && !input.demo,
            demo = input.demo,
            takenAt = snapshot?.takenAt?.let(Instant::ofEpochMilli),
            stale = needsRefresh(input.hasToken, snapshot?.takenAt, now.toEpochMilli()),
            classes = classes(input.weekly, input.changes, input.filter, now),
            urgent = urgent,
            week = future.filter { deadline(it) && it.id !in urgentIds },
            overdue = schedule.overdue.count(deadline),
            exams = future.filter { it.kind == Agenda.Kind.EXAM },
            notices = notices(snapshot, input.filter, now),
            showNotices = input.hasToken,
            meal = meal(input.meal, input.menus, now),
            semesterSetup = input.semesterSetup,
        )
    }

    /** `11월 30일 (월)`. */
    fun dateLabel(d: LocalDate): String = "${d.monthValue}월 ${d.dayOfMonth}일 (${"월화수목금토일"[d.dayOfWeek.value - 1]})"

    /** 토큰이 있고, 받아 둔 정보가 없거나 3시간보다 오래됐으면(시계가 뒤로 갔어도) 새로 받는다. */
    fun needsRefresh(hasToken: Boolean, takenAt: Long?, nowMs: Long): Boolean =
        hasToken && (takenAt == null || nowMs - takenAt !in 0..STALE_MS)

    /** Moodle 학교 공지: 채팅 화면이 보이는 동안 이 간격으로 공지만 다시 받는다(웹 세션이 이어진다, 2026-12-05 사용자 결정). */
    const val NOTICE_POLL_MS = 20 * 60 * 1000L
    /** 앱에 다시 들어왔을 때는 마지막으로 받은 지 이만큼 지났으면 바로 받는다. */
    const val NOTICE_RESUME_MS = 5 * 60 * 1000L

    /**
     * Moodle 학교에서 공지만 다시 받을 때인가. 웹 세션이 끝났으면(다시 로그인 표시 중) 같은 실패를 되풀이하지 않게 멈추고,
     * 곧 전체 새로 받기가 돌면([fullRefreshComing]) 그쪽에 맡긴다. 마지막으로 받은 시각이 없거나 [gapMs]가 지났으면(시계가 뒤로 갔어도) 받는다.
     */
    fun noticesDue(moodle: Boolean, sessionEnded: Boolean, fullRefreshComing: Boolean, lastMs: Long?, nowMs: Long, gapMs: Long): Boolean =
        moodle && !sessionEnded && !fullRefreshComing && (lastMs == null || nowMs - lastMs !in 0 until gapMs)

    /**
     * 날짜 아래 한 줄(2026-11-30 사용자 요청): 홈에 쓴 eTL 정보를 받은 시각 "마지막 업데이트: 14:05"(KST, 오늘이 아니면 "11/29 21:30").
     * eTL을 연결하지 않았으면 없음(아래 연결 안내가 말한다). 아직 받은 적이 없으면 그렇다고, 가상 eTL이면 뒤에 "· 가상 eTL",
     * 새로 받는 중이면 뒤에 "· 새로 받는 중…".
     */
    fun lastUpdated(home: Home, now: Instant, loading: Boolean): String? {
        val src = if (home.demo) "가상 eTL" else kr.snu.etlassistant.etl.School.current.lmsName
        val at = home.takenAt
        return when {
            home.connectHint -> null
            at == null -> if (loading) "$src 정보를 받는 중이에요…" else "아직 $src 정보를 받지 않았어요"
            else -> listOfNotNull("마지막 업데이트: " + updatedLabel(at, now), "가상 eTL".takeIf { home.demo }, "새로 받는 중…".takeIf { loading })
                .joinToString(" · ")
        }
    }

    /** `14:05`(오늘, KST) 또는 `11/29 21:30`(다른 날). */
    fun updatedLabel(at: Instant, now: Instant): String {
        val t = at.atZone(ZONE)
        val time = "%02d:%02d".format(t.hour, t.minute)
        return if (t.toLocalDate() == now.atZone(ZONE).toLocalDate()) time else "${t.monthValue}/${t.dayOfMonth} $time"
    }

    // ---- 구역 순서 -------------------------------------------------------------------

    /** 홈의 구역(위쪽 배너·날짜 머리·eTL 연결 안내 아래). */
    enum class Section { URGENT, WEEK, OVERDUE, EXAMS, SEMESTER_SETUP, CONVERSATIONS, CLASSES, NOTICES, MEAL, SHORTCUTS }

    /**
     * 보일 구역을 순서대로(2026-11-30 사용자 요청): 마감(24시간 안 → 앞으로 7일 → 마감 지난 미완료 → 다가오는 시험)이 먼저,
     * 그다음 대화(답하는 중·대화 목록 보기와 "등록할 공지" 같은 칩), 오늘 수업, 공지, 학식, 바로가기.
     * 24시간 안·마감 지남·시험은 있을 때만, 앞으로 7일은 늘(비면 빈 안내). 오늘 수업은 시간표가 있을 때, 공지는 eTL이 연결됐을 때만.
     */
    fun sections(home: Home): List<Section> = buildList {
        if (home.urgent.isNotEmpty()) add(Section.URGENT)
        add(Section.WEEK)
        if (home.overdue > 0) add(Section.OVERDUE)
        if (home.exams.isNotEmpty()) add(Section.EXAMS)
        if (home.semesterSetup) add(Section.SEMESTER_SETUP) // 대화 카드 바로 위(2026-12-08)
        add(Section.CONVERSATIONS)
        if (home.classes != null) add(Section.CLASSES)
        if (home.showNotices) add(Section.NOTICES)
        if (home.meal != null) add(Section.MEAL)
        add(Section.SHORTCUTS)
    }

    // ---- 오늘 수업 -------------------------------------------------------------------

    /**
     * 오늘 수업(정규·보강)과 휴강을 시작순으로. 지금 듣는 수업이 있으면 그것을, 없으면 다음 수업 하나를 강조한다(휴강은 고르지 않는다).
     * 시간표가 아예 없으면(수강편람·직접 넣은 수업 모두 없음, 오늘 보강도 없음) null.
     */
    fun classes(weekly: TimetableLogic.Weekly?, changes: List<TimetableLogic.Change>, filter: CourseFilter, now: Instant): List<ClassItem>? {
        val today = now.atZone(ZONE).toLocalDate()
        val visible = filter.timetableWeekly(weekly)
        // 위젯·브리핑과 같은 판정(TimetableWidgetLogic.nextClass): 그날 수업에서 시간표에서도 숨긴 과목을 뺀다.
        val day = filter.timetableDay(TimetableLogic.day(weekly, today, changes))
        val hasTimetable = visible?.courses?.any { it.meetings.isNotEmpty() } == true
        if (!hasTimetable && day.classes.isEmpty() && day.cancelled.isEmpty()) return null
        val nowTime = now.atZone(ZONE).toLocalTime()
        fun time(s: String): LocalTime? = runCatching { LocalTime.parse(s) }.getOrNull()
        val rows = day.classes.map { it to false } + day.cancelled.map { it to true }
        val sorted = rows.sortedWith(compareBy({ it.first.start }, { it.first.end }))
        // 강조할 수업: 끝나지 않은 첫 수업(휴강 제외).
        val focus = sorted.firstOrNull { (r, off) -> !off && time(r.end)?.isAfter(nowTime) == true }?.first
        return sorted.map { (r, off) ->
            val start = time(r.start)
            val end = time(r.end)
            val state = when {
                off -> ClassState.CANCELLED
                r === focus -> if (start != null && !start.isAfter(nowTime)) ClassState.NOW else ClassState.NEXT
                end != null && !end.isAfter(nowTime) -> ClassState.DONE
                else -> ClassState.LATER
            }
            ClassItem(r.start, r.end, NoticeText.safe(r.course, 40), r.room?.takeUnless { it.isBlank() }, r.kind, r.note?.takeUnless { it.isBlank() }, state)
        }
    }

    /** 수업 줄의 오른쪽 표시. */
    fun classBadge(s: ClassState): String? = when (s) {
        ClassState.NOW -> "진행 중"
        ClassState.NEXT -> "다음 수업"
        ClassState.CANCELLED -> "휴강"
        ClassState.DONE, ClassState.LATER -> null
    }

    // ---- 공지 ------------------------------------------------------------------------

    fun notices(snapshot: CachedSnapshot?, filter: CourseFilter, now: Instant): List<Notice> {
        val from = now.minus(Duration.ofDays(NOTICE_DAYS)).toEpochMilli()
        // 게시 시각이 조금 앞서 있어도(서버·기기 시계 차이) 보인다.
        val to = now.plus(Duration.ofHours(1)).toEpochMilli()
        return snapshot?.announcements.orEmpty()
            .filter { it.postedAt in from..to && !filter.hidden(it.courseId) }
            .sortedByDescending { it.postedAt }
            .map { a ->
                Notice(a.id, a.courseId, NoticeText.course(TimetableLogic.shortName(a.courseName)), NoticeText.safe(a.title, NoticeText.TITLE_MAX),
                    Instant.ofEpochMilli(a.postedAt), NoticeText.safeUrl(a.url),
                    a.category?.let { c -> runCatching { Queries.AnnCategory.valueOf(c) }.getOrNull() })
            }
    }

    // ---- 학식 ------------------------------------------------------------------------

    /** 끼니가 끝났다고 보는 시각(학식 화면의 기본 끼니와 같은 10시·15시, 저녁은 20시). */
    private val MEAL_END = mapOf(Meal.BREAKFAST to LocalTime.of(10, 0), Meal.LUNCH to LocalTime.of(15, 0), Meal.DINNER to LocalTime.of(20, 0))

    /**
     * 고른 식당의 다음 끼니(받아 둔 메뉴만). 식당을 고르지 않았거나 "안 받을래요"면 null.
     * 켠 끼니만 본다(켠 끼니가 없으면 모든 끼니). 오늘 남은 끼니 → 내일 끼니 순으로, 고른 식당 중 메뉴가 있는 첫 끼니.
     */
    fun meal(settings: MealSettings, menus: Map<LocalDate, DayMenu>, now: Instant): MealCard? {
        if (settings.restaurants.isEmpty() || settings.decision == MealDecision.DECLINED) return null
        val local = now.atZone(ZONE)
        val today = local.toLocalDate()
        val meals = Meal.values().filter(settings::isOn).ifEmpty { Meal.values().toList() }
        val slots = meals.filter { MEAL_END.getValue(it).isAfter(local.toLocalTime()) }.map { today to it } +
            meals.map { today.plusDays(1) to it }
        for ((date, meal) in slots) {
            val menu = menus[date] ?: continue
            val shown = settings.restaurants.mapNotNull { id -> menu.restaurant(id)?.let { r -> r.entry(meal)?.let { r to it } } }
            if (shown.isEmpty()) continue
            return MealCard(date, meal, MealText.dayLabel(date, today),
                shown.take(MAX_MEAL_PLACES).map { (r, e) -> MealPlace(r.id, r.name, e.hours, MealText.shortItems(e, r.id).map(MealText::item)) },
                (shown.size - MAX_MEAL_PLACES).coerceAtLeast(0))
        }
        return null
    }

    // ---- 진행 중인 대화 ----------------------------------------------------------------

    data class Conversation(val chatId: String, val title: String, val waiting: Boolean)

    /** 확인을 기다리는 대화가 먼저, 그다음 답하는 대화(시작 순서). 목록에 없는 대화(막 만든 새 대화)는 "새 대화". */
    fun conversations(running: Set<String>, waiting: Set<String>, chats: List<ChatMeta>): List<Conversation> {
        val titles = chats.associate { it.id to it.title }
        fun title(id: String) = titles[id]?.takeIf { it.isNotBlank() } ?: "새 대화"
        return waiting.map { Conversation(it, title(it), true) } + running.filter { it !in waiting }.map { Conversation(it, title(it), false) }
    }

    // ---- 들어오는 길 -----------------------------------------------------------------

    enum class Destination { HOME, CHAT, KEEP }

    /**
     * 화면을 열 때 홈과 채팅 중 어디를 보일지. 대화를 가리키는 진입(답변 완료 알림의 대화, 입력창 채우기, "공유 → 영민이")은 채팅,
     * 새로 만든 화면과 런처 아이콘은 홈, 이미 떠 있는 화면에 온 그 밖의 진입(로그인 완료 알림 등)은 보던 곳 그대로.
     */
    fun destination(fresh: Boolean, launcher: Boolean, openChat: Boolean, prefill: Boolean, share: Boolean): Destination = when {
        openChat || prefill || share -> Destination.CHAT
        fresh || launcher -> Destination.HOME
        else -> Destination.KEEP
    }
}

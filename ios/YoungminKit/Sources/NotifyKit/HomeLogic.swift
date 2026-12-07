import Foundation
import ETLKit

/// 홈 화면(2026-12-01, Android `chat/HomeLogic.kt`, Windows 0.4.0 홈을 휴대폰에 맞춘 것)의 구역을 만든다. 순수 함수다.
/// 저장소를 읽는 일은 앱의 `HomeModel`이 하고, 여기서는 받아 둔 값과 지금 시각만으로 계산한다(네트워크 없음).
///
/// - 마감은 "내 일정"과 같은 [Agenda.build](숨긴 과목·하나씩 숨긴 과제 제외, 제출·완료 제외)를 KST로 돌려 24시간 안/앞으로 7일로 나눈다.
///   시험은 마감에서 빼고 "다가오는 시험"에 따로 둔다.
/// - 오늘 수업은 시간표 화면과 같은 [TimetableLogic.day] + [CourseFilter.timetableDay](시간표에서도 숨긴 과목 제외). 휴강은 휴강으로 보이고
///   다음 수업으로 고르지 않는다.
/// - eTL 토큰이 없으면 받아 둔 eTL 정보는 쓰지 않는다(내 마감·직접 넣은 수업만).
/// - 구역 순서는 [sections](마감 → 대화 → 오늘 수업 → 공지 → 학식 → 바로가기), 날짜 아래 한 줄은 [lastUpdated].
public enum HomeLogic {
    public static let ZONE: TimeZone = EtlLogic.kst
    /// "내 일정"과 같은 기준: 받아 둔 과제가 3시간보다 오래됐으면 뒤에서 새로 받는다.
    public static let STALE_MS: Int64 = 3 * 3600 * 1000
    /// 공지는 최근 7일.
    public static let NOTICE_DAYS: Int64 = 7
    /// 구역마다 보일 최대 줄 수(나머지는 "외 N개", 제목을 누르면 전체 화면).
    public static let MAX_ROWS = 5
    public static let MAX_NOTICES = 5
    public static let MAX_MEAL_PLACES = 3
    /// 진행 중인 대화가 확인을 기다릴 때 홈 위쪽 배너.
    public static let APPROVAL_WAITING = "대화에서 확인을 기다려요 · 눌러서 확인하기"
    public static let CONNECT_HINT = "eTL을 연결하면 과목의 마감과 공지를 볼 수 있어요."

    public struct Input: Hashable, Sendable {
        public var now: Date
        public var hasToken: Bool
        /// 가상 eTL 사용 중.
        public var demo: Bool
        public var snapshot: CachedSnapshot?
        public var mine: [MyDeadline]
        public var filter: CourseFilter
        /// 수강편람 시간표 + 직접 넣은 수업(`TimetableStore.load`).
        public var weekly: TimetableLogic.Weekly?
        public var changes: [TimetableLogic.Change]
        public var meal: MealSettings
        /// 받아 둔 학식 메뉴(오늘·내일).
        public var menus: [DayDate: MealDay]

        public init(now: Date, hasToken: Bool, demo: Bool = false, snapshot: CachedSnapshot? = nil, mine: [MyDeadline] = [],
                    filter: CourseFilter = CourseFilter(), weekly: TimetableLogic.Weekly? = nil, changes: [TimetableLogic.Change] = [],
                    meal: MealSettings = MealSettings(), menus: [DayDate: MealDay] = [:]) {
            self.now = now
            self.hasToken = hasToken
            self.demo = demo
            self.snapshot = snapshot
            self.mine = mine
            self.filter = filter
            self.weekly = weekly
            self.changes = changes
            self.meal = meal
            self.menus = menus
        }
    }

    public enum ClassState: Hashable, Sendable { case DONE, NOW, NEXT, LATER, CANCELLED }

    public struct ClassItem: Hashable, Sendable {
        public var start: String
        public var end: String
        public var course: String
        public var room: String?
        /// "정규" | "보강" | "일정".
        public var kind: String
        public var note: String?
        public var state: ClassState

        public init(start: String, end: String, course: String, room: String?, kind: String, note: String?, state: ClassState) {
            self.start = start
            self.end = end
            self.course = course
            self.room = room
            self.kind = kind
            self.note = note
            self.state = state
        }

        public var highlighted: Bool { state == .NOW || state == .NEXT }
    }

    public struct Notice: Hashable, Sendable {
        public var id: Int64
        public var courseId: Int64
        public var course: String
        public var title: String
        public var postedAt: Date
        public var url: String?
        public var category: Queries.AnnCategory?

        public init(id: Int64, courseId: Int64, course: String, title: String, postedAt: Date, url: String?, category: Queries.AnnCategory?) {
            self.id = id
            self.courseId = courseId
            self.course = course
            self.title = title
            self.postedAt = postedAt
            self.url = url
            self.category = category
        }
    }

    public struct MealPlace: Hashable, Sendable {
        public var id: String
        public var name: String
        public var hours: String?
        public var items: [String]

        public init(id: String, name: String, hours: String?, items: [String]) {
            self.id = id
            self.name = name
            self.hours = hours
            self.items = items
        }
    }

    public struct MealCard: Hashable, Sendable {
        public var date: DayDate
        public var meal: MealKind
        public var dayLabel: String
        public var places: [MealPlace]
        public var more: Int

        public init(date: DayDate, meal: MealKind, dayLabel: String, places: [MealPlace], more: Int) {
            self.date = date
            self.meal = meal
            self.dayLabel = dayLabel
            self.places = places
            self.more = more
        }
    }

    public struct Home: Hashable, Sendable {
        public var today: DayDate
        /// "11월 30일 (월)".
        public var dateLabel: String
        /// eTL 토큰이 없고 가상 eTL도 아님: "eTL 연결" 안내.
        public var connectHint: Bool
        public var demo: Bool
        /// 받아 둔 eTL 정보의 시각(토큰이 없으면 nil).
        public var takenAt: Date?
        /// 뒤에서 새로 받아야 하는가(토큰 있음 + 없거나 3시간보다 오래됨).
        public var stale: Bool
        /// 오늘 수업. nil이면 시간표가 아예 없어 구역을 숨긴다. 비어 있으면 "오늘은 수업이 없어요".
        public var classes: [ClassItem]?
        /// 24시간 안 미완료 마감(시험 제외).
        public var urgent: [Agenda.Row]
        /// 오늘~6일 뒤(KST 날짜) 미완료 마감 중 24시간 안에 들지 않은 것(시험 제외).
        public var week: [Agenda.Row]
        /// 지난 미완료 마감 수.
        public var overdue: Int
        /// 7일 안의(보는 중인 것 포함) 시험.
        public var exams: [Agenda.Row]
        /// 최근 7일 공지(숨긴 과목 제외), 최신순 전체. 화면은 앞의 [MAX_NOTICES]개.
        public var notices: [Notice]
        /// 공지 구역을 보일지(토큰이 있을 때만; 비어 있으면 빈 안내).
        public var showNotices: Bool
        public var meal: MealCard?

        public init(today: DayDate, dateLabel: String, connectHint: Bool, demo: Bool, takenAt: Date?, stale: Bool, classes: [ClassItem]?,
                    urgent: [Agenda.Row], week: [Agenda.Row], overdue: Int, exams: [Agenda.Row], notices: [Notice], showNotices: Bool,
                    meal: MealCard?) {
            self.today = today
            self.dateLabel = dateLabel
            self.connectHint = connectHint
            self.demo = demo
            self.takenAt = takenAt
            self.stale = stale
            self.classes = classes
            self.urgent = urgent
            self.week = week
            self.overdue = overdue
            self.exams = exams
            self.notices = notices
            self.showNotices = showNotices
            self.meal = meal
        }
    }

    /// 마감 줄(eTL 과제·내 마감)이고 끝내지 않았는가.
    private static func isDeadline(_ r: Agenda.Row) -> Bool { (r.kind == .ASSIGNMENT || r.kind == .MINE) && !r.done }

    public static func build(_ input: Input) -> Home {
        let now = input.now
        let today = ZoneClock.localDate(now, ZONE)
        let snapshot = input.hasToken ? input.snapshot : nil
        let assignments = input.filter.visibleAssignments(snapshot?.assignments ?? [])
        let schedule = Agenda.build(assignments, input.mine, now, ZONE, .ALL, hideDone: true)
        let future = schedule.upcoming.flatMap(\.rows)
        let urgent = schedule.urgent.filter(isDeadline)
        let urgentIds = Set(urgent.map(\.id))
        return Home(
            today: today,
            dateLabel: dateLabel(today),
            connectHint: !input.hasToken && !input.demo,
            demo: input.demo,
            takenAt: snapshot.map { Date(epochMilli: $0.takenAt) },
            stale: needsRefresh(input.hasToken, snapshot?.takenAt, now.epochMilli),
            classes: classes(input.weekly, input.changes, input.filter, now),
            urgent: urgent,
            week: future.filter { isDeadline($0) && !urgentIds.contains($0.id) },
            overdue: schedule.overdue.filter(isDeadline).count,
            exams: future.filter { $0.kind == .EXAM },
            notices: notices(snapshot, input.filter, now),
            showNotices: input.hasToken,
            meal: meal(input.meal, input.menus, now)
        )
    }

    /// `11월 30일 (월)`.
    public static func dateLabel(_ d: DayDate) -> String { "\(d.monthValue)월 \(d.dayOfMonth)일 (\(d.dayOfWeek.label))" }

    /// 토큰이 있고, 받아 둔 정보가 없거나 3시간보다 오래됐으면(시계가 뒤로 갔어도) 새로 받는다.
    public static func needsRefresh(_ hasToken: Bool, _ takenAt: Int64?, _ nowMs: Int64) -> Bool {
        guard hasToken else { return false }
        guard let takenAt else { return true }
        let age = nowMs - takenAt
        return age < 0 || age > STALE_MS
    }

    /// Moodle 학교 공지: 채팅 화면이 보이는 동안 이 간격으로 공지만 다시 받는다(웹 세션이 이어진다, 2026-12-05 사용자 결정).
    public static let NOTICE_POLL_MS: Int64 = 20 * 60 * 1000
    /// 앱에 다시 들어왔을 때는 마지막으로 받은 지 이만큼 지났으면 바로 받는다.
    public static let NOTICE_RESUME_MS: Int64 = 5 * 60 * 1000

    /// Moodle 학교에서 공지만 다시 받을 때인가. 웹 세션이 끝났으면(다시 로그인 표시 중) 같은 실패를 되풀이하지 않게 멈추고,
    /// 곧 전체 새로 받기가 돌면([fullRefreshComing]) 그쪽에 맡긴다. 마지막으로 받은 시각이 없거나 [gapMs]가 지났으면(시계가 뒤로 갔어도) 받는다.
    public static func noticesDue(moodle: Bool, sessionEnded: Bool, fullRefreshComing: Bool, lastMs: Int64?, nowMs: Int64, gapMs: Int64) -> Bool {
        guard moodle, !sessionEnded, !fullRefreshComing else { return false }
        guard let lastMs else { return true }
        let age = nowMs - lastMs
        return age < 0 || age >= gapMs
    }

    /// 날짜 아래 한 줄: 홈에 쓴 eTL 정보를 받은 시각 "마지막 업데이트: 14:05"(KST, 오늘이 아니면 "11/29 21:30").
    /// eTL을 연결하지 않았으면 없음(아래 연결 안내가 말한다). 아직 받은 적이 없으면 그렇다고, 가상 eTL이면 뒤에 "· 가상 eTL",
    /// 새로 받는 중이면 뒤에 "· 새로 받는 중…".
    public static func lastUpdated(_ home: Home, _ now: Date, loading: Bool) -> String? {
        let src = home.demo ? "가상 eTL" : School.current.lmsName
        if home.connectHint { return nil }
        guard let at = home.takenAt else { return loading ? "\(src) 정보를 받는 중이에요…" : "아직 \(src) 정보를 받지 않았어요" }
        let parts: [String?] = ["마지막 업데이트: " + updatedLabel(at, now), home.demo ? "가상 eTL" : nil, loading ? "새로 받는 중…" : nil]
        return parts.compactMap { $0 }.joined(separator: " · ")
    }

    /// `14:05`(오늘, KST) 또는 `11/29 21:30`(다른 날).
    public static func updatedLabel(_ at: Date, _ now: Date) -> String {
        let day = ZoneClock.localDate(at, ZONE)
        let time = String(format: "%02d:%02d", ZoneClock.hour(at, ZONE), ZoneClock.minute(at, ZONE))
        return day == ZoneClock.localDate(now, ZONE) ? time : "\(day.monthValue)/\(day.dayOfMonth) \(time)"
    }

    // MARK: - 구역 순서

    /// 홈의 구역(위쪽 배너·날짜 머리·eTL 연결 안내 아래).
    public enum Section: Hashable, Sendable, CaseIterable { case URGENT, WEEK, OVERDUE, EXAMS, CONVERSATIONS, CLASSES, NOTICES, MEAL, SHORTCUTS }

    /// 보일 구역을 순서대로: 마감(24시간 안 → 앞으로 7일 → 마감 지난 미완료 → 다가오는 시험)이 먼저,
    /// 그다음 대화(답하는 중·대화 목록 보기와 "등록할 공지" 같은 칩), 오늘 수업, 공지, 학식, 바로가기.
    /// 24시간 안·마감 지남·시험은 있을 때만, 앞으로 7일은 늘(비면 빈 안내). 오늘 수업은 시간표가 있을 때, 공지는 eTL이 연결됐을 때만.
    public static func sections(_ home: Home) -> [Section] {
        var out: [Section] = []
        if !home.urgent.isEmpty { out.append(.URGENT) }
        out.append(.WEEK)
        if home.overdue > 0 { out.append(.OVERDUE) }
        if !home.exams.isEmpty { out.append(.EXAMS) }
        out.append(.CONVERSATIONS)
        if home.classes != nil { out.append(.CLASSES) }
        if home.showNotices { out.append(.NOTICES) }
        if home.meal != nil { out.append(.MEAL) }
        out.append(.SHORTCUTS)
        return out
    }

    // MARK: - 오늘 수업

    private struct Slot {
        let row: TimetableLogic.ClassRow
        let off: Bool
    }

    /// `LocalTime.parse`의 분(0..1439). 못 읽으면 nil.
    private static func minuteOf(_ s: String) -> Int? { DayTime.parse(s)?.minuteOfDay }

    /// 오늘 수업(정규·보강)과 휴강을 시작순으로. 지금 듣는 수업이 있으면 그것을, 없으면 다음 수업 하나를 강조한다(휴강은 고르지 않는다).
    /// 시간표가 아예 없으면(수강편람·직접 넣은 수업 모두 없음, 오늘 보강도 없음) nil.
    public static func classes(_ weekly: TimetableLogic.Weekly?, _ changes: [TimetableLogic.Change], _ filter: CourseFilter,
                               _ now: Date) -> [ClassItem]? {
        let today = ZoneClock.localDate(now, ZONE)
        let visible = filter.timetableWeekly(weekly)
        // 위젯·브리핑과 같은 판정: 그날 수업에서 시간표에서도 숨긴 과목을 뺀다.
        let day = filter.timetableDay(TimetableLogic.day(weekly, today, changes))
        let hasTimetable = visible?.courses.contains { !$0.meetings.isEmpty } == true
        if !hasTimetable && day.classes.isEmpty && day.cancelled.isEmpty { return nil }
        // 초 단위로 비교한다(Android `LocalTime` 비교와 같은 경계).
        let nowSecond = ZoneClock.secondOfDay(now, ZONE)
        let rows = day.classes.map { Slot(row: $0, off: false) } + day.cancelled.map { Slot(row: $0, off: true) }
        let sorted = stableSorted(rows) { a, b in
            if a.row.start != b.row.start { return a.row.start.kLess(b.row.start) }
            return a.row.end.kLess(b.row.end)
        }
        // 강조할 수업: 끝나지 않은 첫 수업(휴강 제외).
        let focus = sorted.firstIndex { s in
            guard !s.off, let end = minuteOf(s.row.end) else { return false }
            return end * 60 > nowSecond
        }
        return sorted.enumerated().map { pair -> ClassItem in
            let i = pair.offset
            let s = pair.element
            let r = s.row
            let start = minuteOf(r.start)
            let end = minuteOf(r.end)
            let state: ClassState
            if s.off {
                state = .CANCELLED
            } else if i == focus {
                state = start.map { $0 * 60 <= nowSecond } == true ? .NOW : .NEXT
            } else if let end, end * 60 <= nowSecond {
                state = .DONE
            } else {
                state = .LATER
            }
            return ClassItem(start: r.start, end: r.end, course: NoticeText.safe(r.course, 40), room: r.room?.nilIfBlank,
                             kind: r.kind, note: r.note?.nilIfBlank, state: state)
        }
    }

    /// 수업 줄의 오른쪽 표시.
    public static func classBadge(_ s: ClassState) -> String? {
        switch s {
        case .NOW: return "진행 중"
        case .NEXT: return "다음 수업"
        case .CANCELLED: return "휴강"
        case .DONE, .LATER: return nil
        }
    }

    // MARK: - 공지

    public static func notices(_ snapshot: CachedSnapshot?, _ filter: CourseFilter, _ now: Date) -> [Notice] {
        let from = now.epochMilli - NOTICE_DAYS * 86_400_000
        // 게시 시각이 조금 앞서 있어도(서버·기기 시계 차이) 보인다.
        let to = now.epochMilli + 3_600_000
        let recent = (snapshot?.announcements ?? []).filter { $0.postedAt >= from && $0.postedAt <= to && !filter.hidden($0.courseId) }
        return stableSorted(recent) { $0.postedAt > $1.postedAt }.map { a in
            Notice(id: a.id, courseId: a.courseId, course: NoticeText.course(TimetableLogic.shortName(a.courseName)),
                   title: NoticeText.safe(a.title, NoticeText.TITLE_MAX), postedAt: Date(epochMilli: a.postedAt),
                   url: NoticeText.safeUrl(a.url), category: a.category.flatMap { Queries.AnnCategory(rawValue: $0) })
        }
    }

    // MARK: - 학식

    /// 끼니가 끝났다고 보는 시각(분, KST): 학식 화면의 기본 끼니와 같은 10시·15시, 저녁은 20시.
    private static func mealEnd(_ k: MealKind) -> Int {
        switch k {
        case .breakfast: return 10 * 60
        case .lunch: return 15 * 60
        case .dinner: return 20 * 60
        }
    }

    /// 고른 식당의 다음 끼니(받아 둔 메뉴만). 식당을 고르지 않았거나 학식 알림을 껐으면 nil
    /// (Android `MealDecision.DECLINED`에 해당하는 iOS 상태는 설정의 학식 알림 끔 `enabled == false`).
    /// 켠 끼니만 본다(켠 끼니가 없으면 모든 끼니). 오늘 남은 끼니 → 내일 끼니 순으로, 고른 식당 중 메뉴가 있는 첫 끼니.
    public static func meal(_ settings: MealSettings, _ menus: [DayDate: MealDay], _ now: Date) -> MealCard? {
        if settings.restaurants.isEmpty || !settings.enabled { return nil }
        let today = ZoneClock.localDate(now, ZONE)
        let nowSecond = ZoneClock.secondOfDay(now, ZONE)
        let on = MealKind.allCases.filter { settings.isOn($0) }
        let meals = on.isEmpty ? MealKind.allCases : on
        let tomorrow = today.plusDays(1)
        let left: [(date: DayDate, kind: MealKind)] = meals.filter { mealEnd($0) * 60 > nowSecond }.map { (date: today, kind: $0) }
        let next: [(date: DayDate, kind: MealKind)] = meals.map { (date: tomorrow, kind: $0) }
        let slots = left + next
        for slot in slots {
            guard let menu = menus[slot.date] else { continue }
            var shown: [(row: MealRow, cell: MealCell)] = []
            for id in settings.restaurants {
                if let r = menu.row(id), let c = r.cell(slot.kind) { shown.append((row: r, cell: c)) }
            }
            if shown.isEmpty { continue }
            let places = shown.prefix(MAX_MEAL_PLACES).map { p in
                MealPlace(id: p.row.id, name: p.row.id, hours: p.cell.hours, items: MealText.shortItems(p.row, p.cell).map(MealText.item))
            }
            return MealCard(date: slot.date, meal: slot.kind, dayLabel: MealText.dayLabel(slot.date, today), places: Array(places),
                            more: max(0, shown.count - MAX_MEAL_PLACES))
        }
        return nil
    }

    // MARK: - 진행 중인 대화

    public struct Conversation: Hashable, Sendable {
        public var chatId: String
        public var title: String
        public var waiting: Bool

        public init(chatId: String, title: String, waiting: Bool) {
            self.chatId = chatId
            self.title = title
            self.waiting = waiting
        }
    }

    /// 확인을 기다리는 대화가 먼저, 그다음 답하는 대화(시작 순서). 목록에 없는 대화(막 만든 새 대화)는 "새 대화".
    /// [titles]는 대화 ID → 제목(ChatKit `ChatMeta`), [running]·[waiting]은 순서 있는 ID 목록.
    public static func conversations(running: [String], waiting: [String], titles: [String: String]) -> [Conversation] {
        func title(_ id: String) -> String { titles[id]?.nilIfBlank ?? "새 대화" }
        let waitingIds = distinct(waiting)
        let wait = Set(waitingIds)
        return waitingIds.map { Conversation(chatId: $0, title: title($0), waiting: true) } +
            distinct(running).filter { !wait.contains($0) }.map { Conversation(chatId: $0, title: title($0), waiting: false) }
    }

    // MARK: - 들어오는 길

    public enum Destination: Hashable, Sendable { case HOME, CHAT, KEEP }

    /// 화면을 열 때 홈과 채팅 중 어디를 보일지. 대화를 가리키는 진입(답변 완료 알림의 대화, 입력창 채우기, "공유 → 영민이")은 채팅,
    /// 새로 연 앱(첫 화면·안내 끝)과 런처 아이콘은 홈, 이미 떠 있는 화면에 온 그 밖의 진입(내 일정 알림 등)은 보던 곳 그대로.
    public static func destination(fresh: Bool, launcher: Bool, openChat: Bool, prefill: Bool, share: Bool) -> Destination {
        if openChat || prefill || share { return .CHAT }
        if fresh || launcher { return .HOME }
        return .KEEP
    }
}

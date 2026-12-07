import AssistantKit
import ChatKit
import ETLKit
import Foundation
import NotifyKit
import Security
import UIKit
import UserNotifications

// MARK: - 비서 도구·쓰기 승인 (AssistantKit → 앱 계약)

extension Toolbox: AssistantToolbox {}

/// AssistantKit의 쓰기 승인 게이트를 채팅 화면의 승인 UI에 잇는다.
final class AssistantWriteApprovals: WriteApprovalSource, @unchecked Sendable {
    let gate: WriteApprovalGate
    init(_ gate: WriteApprovalGate = AiWriteApproval.gate) { self.gate = gate }
    func attachHost() -> String { gate.attachHost() }
    func detachHost(_ hostId: String) { gate.detachHost(hostId) }
    func pending() -> [WriteApprovalRequest] {
        gate.pending().map { WriteApprovalRequest(id: $0.id, operation: $0.operation, details: $0.details, destructive: $0.destructive, origin: $0.origin) }
    }
    @discardableResult
    func decide(hostId: String, requestId: String, approved: Bool) -> Bool { gate.decide(hostId: hostId, requestId: requestId, approved: approved) }
    func cancelAll() { gate.cancelAll() }
    func cancel(origin: String?) { gate.cancel(origin: origin) }
    func beginTurn(origin: String) { gate.beginTurn(origin: origin) }
    func endTurn(origin: String?) { gate.endTurn(origin: origin) }
    func setChangeHandler(_ handler: (@Sendable () -> Void)?) { gate.setChangeHandler(handler) }
}

enum AppWiring {
    /// iOS는 앱을 지워도 Keychain 항목을 남겨 두어, 다시 설치하면 eTL 토큰·ChatGPT 로그인·API 키가 되살아난다.
    /// 안드로이드처럼 앱 삭제 = 로그인 정보 삭제가 되도록, 설치 후 첫 실행(UserDefaults 표시가 없을 때) Keychain을 비운다.
    /// UserDefaults는 앱을 지우면 함께 지워지고 업데이트로는 유지되므로, 업데이트한 사용자는 영향이 없다.
    static func wipeKeychainAfterReinstall() {
        let marker = "app.installMarker"
        guard !UserDefaults.standard.bool(forKey: marker) else { return }
        SecItemDelete([kSecClass as String: kSecClassGenericPassword] as CFDictionary)
        SecItemDelete([kSecClass as String: kSecClassInternetPassword] as CFDictionary)
        UserDefaults.standard.set(true, forKey: marker)
    }

    /// 화면들이 쓰는 저장소와 같은 인스턴스(바뀌면 알림 예약을 다시 맞춘다).
    static let notifyStores = NotifyStores(settings: SchedStores.settings, mine: SchedStores.mine, courses: SchedStores.courses,
                                           snapshot: SchedStores.snapshot, history: SchedStores.history,
                                           timetable: SchedStores.timetable, timetableChanges: SchedStores.changes,
                                           scores: SchedStores.scoreStats, gradeFiles: SchedStores.gradeFiles, studentIds: SchedStores.studentIds)

    @MainActor static func makeAppState() -> AppState {
        wipeKeychainAfterReinstall()
        // 답변 속 지금 학교 LMS 링크에는 목적지 호스트를 덧붙이지 않는다(eTL과 같게). 학교는 안내 중에 바뀔 수 있어 부를 때마다 읽는다.
        MarkdownLite.schoolLinkHost = { School.current == .snu ? nil : URLComponents(string: School.current.origin)?.host }
        let toolbox = Toolbox(tokens: { AppStores.tokens.load() },
                              myDeadlines: SchedStores.mine,
                              timetableStore: SchedStores.timetable,
                              timetableChanges: SchedStores.changes,
                              meals: MealSync.service,
                              mealSettings: { MealSync.settings.load() },
                              scoreStats: SchedStores.scoreStats,
                              snapshot: SchedStores.snapshot)
        return AppState(toolbox: toolbox, approvals: AssistantWriteApprovals())
    }

    /// 앱 시작 때 한 번: 알림 예약 갱신 고리, 백그라운드 확인, 알림 탭 처리.
    @MainActor
    static func start(app: AppState) {
        guard !started else { return }
        started = true
        AnnouncementSummaryService.auth = app.auth
        SchedStores.mine.onChanged = { Task { await NotificationSync.replan() } }
        SchedStores.courses.onChanged = { Task { await NotificationSync.replan() } }
        SettingsHooks.notifySettingsChanged = { Task { await NotificationSync.replan() } }
        SettingsHooks.etlTokenChanged = { connected in
            Task {
                if !connected { await NotificationSync.clearEtl() }
                _ = await NotificationSync.check()
            }
        }
        SettingsHooks.checkNow = { Task { _ = await NotificationSync.check() } }
        dataChangedSubscription = EtlEvents.subscribe { event in
            if case .dataChanged = event { Task { await NotificationSync.replan() } }
        }
        BackgroundRefresh.nextBriefAt = { NotificationSync.briefSlotToPrefetch() }
        LocalNotifications.shared.onOpen = { info, action in NotificationSync.open(info, action: action, app: app) }
        // 앱이 앞에 있을 때 뜬 예약 알림도 알림 기록에 남긴다.
        LocalNotifications.shared.onPresent = { Task { await NotificationSync.reconcile() } }
        SettingsHooks.briefNow = { await NotificationSync.briefNow() }
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
            let due = NotificationSync.checkDue()
            let task = Task { await NotificationSync.onActivate() }
            // 확인을 돌릴 차례면 홈·내 일정이 이것을 기다리도록 바로(화면이 판정하기 전에) 적어 둔다.
            if due { NotificationSync.activationCheck = task }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            BackgroundRefresh.schedule()
        }
        NotificationCenter.default.addObserver(forName: .NSSystemTimeZoneDidChange, object: nil, queue: .main) { _ in
            Task { await NotificationSync.replan() }
        }
        // 홈 화면 위젯 사본(App Group)·위젯 완료 반영·공유 받기(작업 B, YoungminShared/AppOnly/HomeWidgetBridge.swift).
        HomeWidgetBridge.start(app: app)
        // 캘린더 연동: 내 마감·과목 필터 변경·캘린더 변경(EKEventStoreChanged, 5초)·앞으로 올 때 맞춘다(작업 A, Services/CalendarSyncService.swift).
        CalendarSyncService.start()
        if StudyDataProfile.isDemo {
            Task {
                if let client = try? EtlClient(FakeEtl.token),
                   let snapshot = try? await SnapshotFetcher.fetch(client, Date()) {
                    SchedStores.snapshot.save(snapshot)
                    _ = try? await Timetable.weekly(client, SchedStores.timetable)
                    EtlEvents.dataChanged()
                }
            }
        }
    }

    private static var dataChangedSubscription: EtlEvents.Subscription?
    @MainActor private static var started = false
}


// MARK: - 알림 예약 (안드로이드 DeadlineAlarm + WorkManager + BriefWorker 대신)

/// NotifyKit이 계획한 알림을 iOS 로컬 알림으로 게시·예약한다.
/// iOS는 정해진 시각에 앱을 깨울 수 없어서 앞으로 7일의 제시간 알림과 이틀 치 브리핑을 미리 예약한다(대기 알림 64개 한도).
/// 예약한 알림은 장부(`ScheduledNotices`)에 적어 두고, 다음에 앱이 돌 때 이미 뜬 것을 알림 기록·중복 방지 키에 옮긴다.
enum NotificationSync {
    static let timedPrefix = "timed:"
    static let briefPrefix = "brief:"
    /// 학식 메뉴 알림(`MealPlanner.tag`: `meal:YYYY-MM-DD:lunch`).
    static let mealPrefix = "meal:"
    /// 브리핑 시각이 이만큼 안으로 다가왔을 때 앱·백그라운드 갱신이 돌면 eTL을 새로 받아 예약 브리핑을 바꾼다.
    static let briefRefreshLead: TimeInterval = 60 * 60

    /// 예약 장부(`ledger`)와 미리 받아 둔 브리핑(`freshBrief`).
    private static let prefs = UserDefaultsStore(namespace: "ios_notify_schedule")
    private static let serial = SerialRunner()

    static var casual: Bool { ChatSettings(AppStores.appSettings).casualTone }
    private static var stores: NotifyStores { AppWiring.notifyStores }

    static func isGranted() async -> Bool {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .authorized
    }

    /// 다음 브리핑 예정 시각(백그라운드 갱신을 그 전에 요청한다).
    static func nextBriefSlot(now: Date = Date()) -> Date? {
        BriefForecast.upcomingSlots(stores.settings.load(), now, .current).first
    }

    /// 백그라운드 갱신을 앞당겨 요청할 브리핑 시각. 그 시각의 브리핑을 이미 새로 받아 뒀으면 nil(평소 1시간 규칙):
    /// 브리핑 30분 전부터 매 갱신이 60초 뒤를 다시 요청해 eTL을 되풀이해 조회하지 않게 한다.
    static func briefSlotToPrefetch(now: Date = Date()) -> Date? {
        guard let slot = nextBriefSlot(now: now) else { return nil }
        return freshBrief()?.at == slot.epochMilli ? nil : slot
    }

    // MARK: 예약해 둔 알림 정리

    /// 예약해 둔 알림 중 이미 뜬 것을 알림 기록에 남기고 중복 방지 키·마지막 브리핑 시각을 기록한다.
    static func reconcile(now: Date = Date()) async {
        await serial.run { await reconcileNow(now) }
    }

    private static func reconcileNow(_ now: Date) async {
        let ledger = ScheduledNotices.fromJson(prefs.string("ledger"))
        if ledger.isEmpty { return }
        let pendingIds = Set(await UNUserNotificationCenter.current().pendingNotificationRequests().map(\.identifier))
        let r = ScheduledNotices.resolve(ledger, pendingIds: pendingIds, nowMs: now.epochMilli)
        guard !r.fired.isEmpty else { return }
        stores.state.update { ScheduledNotices.apply(r.fired, to: &$0) }
        for e in r.fired { stores.history.record(e.notice, nowMs: e.at) }
        prefs.set(ScheduledNotices.toJson(r.keep), for: "ledger")
        DiagLog.logger.notice("notify: reconciled delivered=\(r.fired.count)")
    }

    // MARK: 다시 계획

    /// 지금 보낼 제시간 알림을 보내고, 앞으로 7일 것과 이틀 치 브리핑을 다시 예약한다.
    static func replan(now: Date = Date()) async {
        await serial.run { await replanNow(now) }
    }

    private static func replanNow(_ now: Date) async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        guard status == .authorized else { DiagLog.logger.notice("notify: replan skipped, authorization=\(status.rawValue)"); return }
        await reconcileNow(now)
        var due: [Notice] = []
        _ = TimedNotifications.deliver(stores, now, casual: casual) { notice in due.append(notice); return true }
        for n in due { await post(n, at: nil) }
        let until = now.addingTimeInterval(7 * 86_400)
        let inputs = TimedNotifications.Inputs.read(stores, now, casual: casual, through: until)
        let upcoming = TimedNotifications.forecast(inputs, stores.state.load(), from: now, until: until)
        let center = UNUserNotificationCenter.current()
        let pending = await center.pendingNotificationRequests()
        let ours = pending.map(\.identifier).filter { $0.hasPrefix(timedPrefix) || $0.hasPrefix(briefPrefix) || $0.hasPrefix(mealPrefix) }
        center.removePendingNotificationRequests(withIdentifiers: ours)
        var room = max(0, LocalNotifications.pendingLimit - 8 - (pending.count - ours.count))
        var ledger: [ScheduledNotices.Entry] = []
        // 브리핑(많아야 하루 몇 개 × 이틀)을 먼저, 남은 자리에 제시간 알림을 가까운 것부터.
        for (at, notice) in briefPlan(now).prefix(room) {
            let id = briefPrefix + String(at.epochMilli)
            if await post(notice, at: at, id: id) { ledger.append(.init(id, at.epochMilli, notice)) }
        }
        room = max(0, room - ledger.count)
        // 학식 메뉴(끼니 시각, 받아 둔 메뉴가 있는 날만, 많아야 3일 × 3끼).
        var meals = 0
        for (at, notice) in MealSync.plan(now: now, until: until).prefix(room) {
            if await post(notice, at: at, id: notice.tag) {
                ledger.append(.init(notice.tag, at.epochMilli, notice))
                meals += 1
            }
        }
        room = max(0, room - meals)
        let scheduled = Array(upcoming.sorted(by: { $0.at < $1.at }).prefix(room))
        for item in scheduled {
            let entry = ScheduledNotices.timedEntry(item.notice, at: item.at)
            if await post(entry.notice, at: item.at, id: entry.id) { ledger.append(entry) }
        }
        prefs.set(ScheduledNotices.toJson(ledger), for: "ledger")
        let f = DateFormatter(); f.dateFormat = "MM-dd HH:mm:ss"
        DiagLog.logger.notice("notify: replan posted-now=\(due.count) scheduled=\(ledger.count) meals=\(meals) first=\(scheduled.first.map { f.string(from: $0.at) + " " + $0.notice.channel.id } ?? "-", privacy: .public)")
    }

    /// 앞으로 이틀의 브리핑: 그 시각을 위해 새로 받아 둔 브리핑이 있으면 그것, 없으면 받아 둔 정보로 만든 것.
    private static func briefPlan(_ now: Date) -> [(Date, Notice)] {
        let slots = BriefForecast.upcomingSlots(stores.settings.load(), now, .current)
        if slots.isEmpty { return [] }
        let hasToken = AppStores.tokens.hasToken()
        let fresh = freshBrief()
        return slots.compactMap { t in
            if let fresh, fresh.at == t.epochMilli { return (t, fresh.notice) }
            return BriefForecast.offline(stores, at: t, hasToken: hasToken).map { (t, $0) }
        }
    }

    private static func freshBrief() -> (at: Int64, fetchedAt: Int64, notice: Notice)? {
        guard let s = prefs.string("freshBrief"), let o = try? JSONObject(s),
              let n = o.optJSONObject("notice").flatMap(NoticeCodec.fromObject) else { return nil }
        return (o.optLong("at"), o.optLong("fetchedAt"), n)
    }

    /// 다음 브리핑이 [briefRefreshLead] 안이면 eTL을 새로 받아 그 시각의 예약 브리핑 내용을 만든다(지금 보내지 않음).
    /// 실제 상태(마지막 브리핑 시각 등)는 바꾸지 않도록 메모리 상태 저장소로 `runBrief`를 돌린다.
    private static func prefetchBrief(now: Date, token: String?) async {
        guard let token, !token.isEmpty, let slot = nextBriefSlot(now: now),
              slot.timeIntervalSince(now) <= briefRefreshLead else { return }
        if let f = freshBrief(), f.at == slot.epochMilli, now.epochMilli - f.fetchedAt < 15 * 60 * 1000 { return }
        var temp = stores
        temp.state = NotifyStateStore(InMemoryStore())
        let env = NotifyRunner.Environment(stores: temp, token: token, casual: casual, canPost: true,
                                           todayEvents: { CalendarSyncService.todayLines(slot) })
        let r = await NotifyRunner.runBrief(env, now: now)
        guard r.outcome == .SUCCESS, let brief = r.notices.first(where: { $0.channel == .BRIEF }) else { return }
        prefs.set(JSONObject().put("at", slot.epochMilli).put("fetchedAt", now.epochMilli).put("notice", NoticeCodec.toObject(brief)).toString(),
                  for: "freshBrief")
        DiagLog.logger.notice("notify: brief prefetched for slot in \(Int(slot.timeIntervalSince(now) / 60))m")
    }

    // MARK: 확인·브리핑

    /// eTL을 조회해 새 공지·과제·성적·마감 알림을 보낸다(앱 열 때·백그라운드 갱신·"지금 확인").
    /// 공지 중 시험·과제·보강/휴강은 `NotifyRunner`가 "등록 안 한 공지"(`PendingNoticeStore`)로 남긴다(안드로이드와 같다).
    @discardableResult
    static func check(now: Date = Date()) async -> Bool {
        let task = Task { await runCheck(now) }
        let id = await checks.add(task)
        let ok = await withTaskCancellationHandler { await task.value } onCancel: { task.cancel() }
        await checks.remove(id)
        return ok
    }

    /// 돌고 있는 확인(학교 바꾸기가 멈추고 끝나기를 기다린다).
    private static let checks = RunningChecks()

    /// 학교 바꾸기: 돌고 있는 확인을 취소하고(학교 요청이 취소로 끝난다) 끝나기를 기다린다. 그 뒤 지우면 확인이 쓴 것도 함께 지워진다.
    static func cancelChecks() async { await checks.cancelAndWait() }

    private static func runCheck(_ now: Date) async -> Bool {
        // 예약 브리핑이 이미 떴으면 마지막 브리핑 시각에 먼저 반영한다(같은 브리핑을 또 보내지 않게).
        await reconcile(now: now)
        let granted = await isGranted()
        let settings = stores.settings.load()
        let brief = NotifySchedule.dueBriefSlot(settings, lastBriefAtMillis: stores.state.load().lastBriefAt, now, .current)
        let token = AppStores.tokens.load()
        var env = NotifyRunner.Environment(stores: stores, token: token, casual: casual, canPost: granted,
                                           todayEvents: { CalendarSyncService.todayLines() })
        // 일정 공지 AI 요약(동의했을 때만, 새 일정 공지가 있을 때만 불린다). 화면 없이 돈 확인(백그라운드 갱신, 약 30초)은
        // 확인을 시작한 때부터 25초 안에 끝내고 남은 시간에 게시·예약한다. 앞에 있으면 20초까지 기다린다.
        if AnnouncementSummaryService.enabled {
            let startedAt = Date()
            let background = await MainActor.run { UIApplication.shared.applicationState == .background }
            env.summarize = { items in
                let budget = background ? min(20, 25 - Date().timeIntervalSince(startedAt)) : 20
                return await AnnouncementSummaryService.summarize(items, budget: budget)
            }
        }
        let result = await NotifyRunner.runCheck(env, now: now, briefDueAt: brief)
        FilesCleanupService.runIfDue() // 받은 파일·작업 폴더 정리(하루 한 번, 네트워크 없음)
        for n in result.notices { await post(n, at: nil) }
        // 캘린더로 내보내기(켜져 있을 때만, 네트워크 없음, 작업 A).
        await CalendarSyncService.syncAfterCheck()
        // 등록 안 한 공지가 새로 남았을 수 있다(채팅 화면 칩·시트 다시 읽기).
        await MainActor.run { NotificationCenter.default.post(name: .pendingNoticesChanged, object: nil) }
        if granted { await prefetchBrief(now: Date(), token: token) }
        await MealSync.refreshIfNeeded()
        await replan(now: Date())
        // 위젯 사본을 바로 쓴다(백그라운드 갱신이 끝나기 전에).
        await MainActor.run { HomeWidgetBridge.publish() }
        return result.outcome != .RETRY
    }

    /// 앱이 앞으로 올 때: 마지막 확인이 1시간(안드로이드 주기)보다 오래됐으면 확인(백그라운드 갱신은 iOS가 미루거나 건너뛸 수 있다),
    /// 아니면 브리핑이 가까울 때 새 브리핑을 받아 두고 예약을 다시 맞춘다.
    static func onActivate(now: Date = Date()) async {
        if checkDue(now: now) {
            await check(now: now)
            return
        }
        let token = AppStores.tokens.load()
        if await isGranted() { await prefetchBrief(now: now, token: token) }
        await MealSync.refreshIfNeeded(now: now)
        await replan(now: now)
    }

    /// 앱이 앞으로 올 때 확인을 돌릴 차례인가(마지막 확인이 1시간보다 오래됨).
    static func checkDue(now: Date = Date()) -> Bool {
        guard stores.settings.load().needsPeriodicCheck, let token = AppStores.tokens.load(), !token.isEmpty else { return false }
        return now.epochMilli - stores.state.load().lastCheckAt >= Int64(NotifySettings.CHECK_INTERVAL_HOURS) * 3_600_000
    }

    /// 앱이 앞으로 올 때 시작한 확인(`onActivate`, 확인할 차례였을 때만). 홈·내 일정은 같은 eTL 조회를 또 보내지 않고
    /// 이것이 끝나기를 기다린 뒤 그래도 오래됐으면 직접 받는다. 끝난 뒤에도 지우지 않는다(기다리면 바로 끝난다).
    /// 메인 스레드에서만 읽고 쓴다(활성화 관찰자·화면 모델).
    nonisolated(unsafe) static var activationCheck: Task<Void, Never>?

    /// 설정의 "브리핑 미리 보내기"(안드로이드 `BriefWorker` 1회 실행).
    static func briefNow() async {
        let env = NotifyRunner.Environment(stores: stores, token: AppStores.tokens.load(), casual: casual, canPost: await isGranted(),
                                           todayEvents: { CalendarSyncService.todayLines() })
        let result = await NotifyRunner.runBrief(env)
        for n in result.notices { await post(n, at: nil) }
        DiagLog.logger.notice("notify: brief now outcome=\(String(describing: result.outcome), privacy: .public)")
    }

    static func clearEtl() async {
        let center = UNUserNotificationCenter.current()
        let pending = await center.pendingNotificationRequests()
        // 내 마감·학식 알림은 eTL과 무관하므로 남긴다.
        let removed = pending.map(\.identifier).filter { !$0.contains("mine") && !$0.hasPrefix(mealPrefix) }
        center.removePendingNotificationRequests(withIdentifiers: removed)
        await serial.run {
            let gone = Set(removed)
            prefs.set(ScheduledNotices.toJson(ScheduledNotices.fromJson(prefs.string("ledger")).filter { !gone.contains($0.id) }), for: "ledger")
            prefs.remove("freshBrief")
        }
    }

    // MARK: 게시

    /// 알림 하나를 게시(at이 nil이거나 1초 안이면 바로, 아니면 그 시각에)한다. 바로 보낸 것은 알림 기록에 남긴다.
    /// - Returns: 예약했으면 true(장부에 적을 것).
    @discardableResult
    static func post(_ n: Notice, at: Date?, id: String? = nil) async -> Bool {
        // Moodle 학교면 알림·기록의 "eTL"을 그 학교 LMS 이름으로(서울대는 그대로, Kotlin `School.lms`).
        var n = n
        n.title = School.current.lms(n.title)
        n.text = School.current.lms(n.text)
        n.bigText = n.bigText.map(School.current.lms)
        let content = UNMutableNotificationContent()
        content.title = n.title
        content.body = n.bigText ?? n.text
        content.threadIdentifier = n.channel.id
        switch NotificationPoster.importance(n.channel) {
        case .high: content.interruptionLevel = .timeSensitive; content.sound = .default
        case .normal: content.interruptionLevel = .active; content.sound = .default
        case .low: content.interruptionLevel = .passive
        }
        var info: [String: Any] = ["channel": n.channel.id, "tag": n.tag, "notice": NoticeCodec.toJson(n)]
        if let u = n.url { info["url"] = u }
        if let p = n.prefill { info["prefill"] = p }
        if let a = n.prefillAction { info["prefillAction"] = a }
        if let d = n.draft { info["draft"] = d }
        if n.agenda { info["agenda"] = true }
        if let m = n.mineItemId { info["mineItemId"] = m }
        content.userInfo = info
        let hide = stores.settings.load().hideContentOnLockScreen
        if let category = await LocalNotifications.shared.category(for: NotificationPoster.actions(n), hideOnLockScreen: hide) {
            content.categoryIdentifier = category
        }
        var trigger: UNNotificationTrigger?
        if let at, at.timeIntervalSinceNow > 1 {
            trigger = UNTimeIntervalNotificationTrigger(timeInterval: at.timeIntervalSinceNow, repeats: false)
        }
        let center = UNUserNotificationCenter.current()
        if trigger == nil && n.channel == .BRIEF {
            // 새 브리핑은 이미 떠 있는 예약 브리핑을 대신한다(안드로이드는 같은 tag로 교체).
            let delivered = await center.deliveredNotifications().map(\.request.identifier).filter { $0.hasPrefix(briefPrefix) }
            center.removeDeliveredNotifications(withIdentifiers: delivered)
        }
        do {
            try await center.add(UNNotificationRequest(identifier: id ?? n.tag, content: content, trigger: trigger))
        } catch {
            DiagLog.logger.error("notify: add failed \(error.localizedDescription, privacy: .public)")
            return false
        }
        if trigger == nil { stores.history.record(n) }
        return trigger != nil
    }

    // MARK: 알림 탭

    /// 알림 본문·버튼(안드로이드 PendingIntent들): 초안 창, 채팅 입력창 채우기, eTL(LearningX/웹), 내 일정.
    @MainActor
    static func open(_ info: [AnyHashable: Any], action: String, app: AppState) {
        // 답변 완료 알림: 그 대화를 연다(LocalNotifications.postAnswerDone).
        if let chat = info[LocalNotifications.answerChatKey] as? String {
            app.openChat(chat)
            return
        }
        let notice = NoticeCodec.fromJson(info["notice"] as? String) ?? legacyNotice(info)
        // 학식 메뉴 알림: 메뉴 화면을 연다.
        if notice.channel == .MEAL {
            app.openFromNotification(prefill: nil, route: .mealMenu)
            return
        }
        let target = NoticeOpen.resolve(notice, action: action)
        DiagLog.logger.notice("notify: opened channel=\(notice.channel.id, privacy: .public) action=\(action, privacy: .public) target=\(String(describing: target).prefix(12), privacy: .public)")
        switch target {
        case .draft(let json):
            app.openFromNotification(prefill: nil, route: AppRoute.draft(json))
        case .chat(let prefill):
            app.openFromNotification(prefill: prefill, route: nil)
        case .agenda(let id):
            app.openFromNotification(prefill: nil, route: id.map { .myScheduleItem($0) } ?? .mySchedule)
        case .hide(let cid, let aid):
            // 나와 관계없는 eTL 과제 숨기기(2026-11-30): 기기 안에서만. 받아 둔 과제로 이름·마감을 채운다(목록 표시용).
            let item = SchedStores.snapshot.load()?.assignments.first { $0.courseId == cid && $0.assignmentId == aid }
            SchedStores.courses.hideAssignment(item.map { HiddenAssignment($0, hiddenAt: Date().epochMilli) }
                ?? HiddenAssignment(cid, aid, "", "", nil, Date().epochMilli))
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [notice.tag])
        case .etl(let urlString):
            guard let url = URL(string: urlString) else { return }
            if SchoolBrowser.open(url) { return } // Moodle 학교 사이트는 앱 안 학교 브라우저로
            UIApplication.shared.open(LearningXLink.fromWebUrl(urlString).flatMap(URL.init(string:)) ?? url) { ok in
                if !ok { UIApplication.shared.open(url) }
            }
        }
    }

    /// 이 버전 전에 게시한 알림(`notice` 키 없음).
    private static func legacyNotice(_ info: [AnyHashable: Any]) -> Notice {
        Notice(Channel(rawValue: info["channel"] as? String ?? "") ?? .DEADLINE, "", "", url: info["url"] as? String, tag: info["tag"] as? String ?? "",
               prefill: info["prefill"] as? String, prefillAction: info["prefillAction"] as? String, draft: info["draft"] as? String,
               agenda: (info["agenda"] as? Bool) == true, mineItemId: (info["mineItemId"] as? NSNumber)?.int64Value)
    }
}

extension Notification.Name {
    /// 알림 확인이 끝나 등록 안 한 공지 목록이 바뀌었을 수 있을 때.
    static let pendingNoticesChanged = Notification.Name("ym.pendingNoticesChanged")
}

/// 돌고 있는 eTL 확인(`NotificationSync.check`). 학교 바꾸기가 취소하고 끝나기를 기다린다.
actor RunningChecks {
    private var tasks: [UUID: Task<Bool, Never>] = [:]

    func add(_ task: Task<Bool, Never>) -> UUID {
        let id = UUID()
        tasks[id] = task
        return id
    }

    func remove(_ id: UUID) { tasks[id] = nil }

    func cancelAndWait() async {
        let running = Array(tasks.values)
        for t in running { t.cancel() }
        for t in running { _ = await t.value }
    }
}

/// 비동기 작업을 하나씩 차례로 돌린다(예약 장부를 여러 곳이 동시에 고치지 않게).
actor SerialRunner {
    private var tail: Task<Void, Never>?

    func run(_ op: @escaping @Sendable () async -> Void) async {
        let previous = tail
        let task = Task { await previous?.value; await op() }
        tail = task
        await task.value
    }
}

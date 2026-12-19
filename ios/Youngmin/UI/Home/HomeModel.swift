import ETLKit
import NotifyKit
import SwiftUI

/// 홈이 쓰는 값(Kotlin `HomeData`): 폰 안 저장소에서 읽고(네트워크 없음), 받아 둔 eTL 정보가 오래됐으면 eTL에서 새로 받는다.
/// 계산은 NotifyKit `HomeLogic`이 한다. 채팅 화면(`ChatView`)이 하나 들고 있어 홈과 대화를 오가도 입력 중인 글이 남는다.
@MainActor
@Observable
final class HomeModel {
    /// 저장소에서 읽은 값. 읽기 전이면 nil.
    private(set) var input: HomeLogic.Input?
    /// [input]과 [now]로 계산한 홈.
    private(set) var home: HomeLogic.Home?
    /// 홈을 계산한 시각(보이는 동안 30초마다 올린다).
    private(set) var now = Date()
    private(set) var loading = false
    private(set) var error: String?
    /// "영민이에게 물어보기" 입력(보내기를 눌러야 새 대화로 간다).
    var ask = ""
    /// Moodle 학교에서 공지를 보려면 다시 로그인해야 한다(웹 세션이 없거나 끝남).
    private(set) var noticeLogin = false
    private(set) var noticesLoading = false
    /// 마지막으로 공지만 새로 받은 시각(Moodle 학교).
    @ObservationIgnored private var noticesAt: Int64?

    /// 받아 둔 값만 다시 읽는다(디스크, 네트워크 없음).
    func reload(now: Date = Date()) {
        #if DEBUG
        // 샘플 데이터로 둘러보기: 내 일정·시간표 화면과 같은 시연 자료를 홈에도 심는다.
        DemoScheduleSeed.seed(.schedule)
        DemoScheduleSeed.seed(.timetable)
        #endif
        let today = ZoneClock.localDate(now, HomeLogic.ZONE)
        let input = HomeLogic.Input(
            now: now,
            hasToken: SchedStores.hasToken || DemoScheduleSeed.isActive,
            demo: StudyDataProfile.isDemo,
            snapshot: SchedStores.snapshot.load(),
            mine: SchedStores.mine.load(),
            filter: SchedStores.courses.load(),
            weekly: SchedStores.timetable.load(),
            changes: SchedStores.changes.load(),
            meal: School.current.meal ? MealSync.settings.load() : MealSettings(),
            menus: MealSync.service.cached([today, today.plusDays(1)])
        )
        self.input = input
        self.now = now
        home = HomeLogic.build(input)
        noticeLogin = MoodleNotices.needsLogin(hasToken: input.hasToken)
    }

    /// Moodle 학교: 마지막으로 공지를 받은 지 [gapMs]가 지났으면 공지만 뒤에서 새로 받는다(판정은 `HomeLogic.noticesDue`).
    /// 웹 세션이 끝났으면(다시 로그인 표시) 멈추고, 다시 로그인하면 표시가 내려가 다시 돈다. 백그라운드에서는 하지 않는다.
    func maybeRefreshNotices(_ gapMs: Int64) {
        guard !loading, !noticesLoading else { return }
        let nowMs = Date().epochMilli
        let last = [noticesAt, input?.snapshot?.takenAt].compactMap { $0 }.max()
        guard HomeLogic.noticesDue(moodle: MoodleNotices.site() != nil, sessionEnded: noticeLogin, fullRefreshComing: input == nil,
                                   lastMs: last, nowMs: nowMs, gapMs: gapMs),
              let token = SchedStores.token(), let client = try? EtlClient(token) else { return }
        noticesLoading = true
        Task {
            let msg = await MoodleHomeNotices.refresh(token: token, client: client, cache: SchedStores.snapshot, pending: AppWiring.notifyStores.pending)
            noticesLoading = false
            noticesAt = Date().epochMilli
            if let msg { error = msg }
            reload()
            NotificationCenter.default.post(name: .pendingNoticesChanged, object: nil)
        }
    }

    /// 공지용 다시 로그인이 끝났다: 표시를 내리고 새로 받는다.
    func noticeLoginFinished() {
        noticeLogin = false
        refresh()
    }

    /// 받아 둔 eTL 정보가 없거나 3시간보다 오래됐으면 뒤에서 새로 받는다("내 일정"과 같은 기준).
    /// 앱을 열 때 알림 확인이 돌고 있으면 같은 조회를 또 보내지 않고 끝나기를 기다린 뒤, 그래도 오래됐으면
    /// (알림 권한 없음·조회 실패 등) 직접 받는다. 확인은 공지를 이틀 치만 받으므로(`NotifyRunner.runCheck`),
    /// 그 전에 받은 지 이틀이 넘었으면 "새 공지"(7일)를 채우려고 직접 받는다.
    func refreshIfStale() {
        guard !loading, !DemoScheduleSeed.isActive, let input,
              HomeLogic.needsRefresh(input.hasToken, input.snapshot?.takenAt, Date().epochMilli) else { return }
        let before = input.snapshot?.takenAt
        loading = true
        error = nil
        Task {
            // 여기(다음 차례)에서 읽어 같은 때 활성화 관찰자가 적은 확인도 기다린다. 없거나 끝났으면 바로 넘어간다.
            _ = await NotificationSync.activationCheck?.value
            loading = false
            reload()
            let nowMs = Date().epochMilli
            let gap = before.map { nowMs - $0 > 2 * 86_400_000 } ?? true
            if let latest = self.input, gap || HomeLogic.needsRefresh(latest.hasToken, latest.snapshot?.takenAt, nowMs) { refresh() }
        }
    }

    /// eTL 과제·공지(7일)를 새로 받아 "내 일정"과 같은 캐시에 저장한다. 시간표 캐시가 하루보다 오래됐으면 함께 받는다.
    /// 토큰이 없거나 샘플 데이터 모드면 아무것도 하지 않는다.
    func refresh() {
        if loading || DemoScheduleSeed.isActive { return }
        guard let token = SchedStores.token() else { return }
        loading = true
        error = nil
        Task {
            let msg: String?
            do {
                let etl = try EtlClient(token)
                let fetchedAt = Date()
                let fetched = try await SnapshotFetcher.fetch(etl, fetchedAt, announcementDays: Int(HomeLogic.NOTICE_DAYS))
                // Moodle 학교는 공지를 웹 세션으로 따로 읽어 붙인다(서울대는 그대로). 읽지 못했으면 그 문구를 보인다.
                let (snapshot, noticeError) = try await MoodleHomeNotices.attach(token: token, fetched, now: fetchedAt, days: Int(HomeLogic.NOTICE_DAYS),
                                                                                 pending: AppWiring.notifyStores.pending)
                SchedStores.snapshot.save(snapshot)
                // 받은 7일 공지 중 시험·과제·보강·휴강 공지는 "등록할 공지"에도 더한다(요청을 늘리지 않음).
                if etl.lms == nil { AppWiring.notifyStores.pending.record(snapshot.announcements, fetchedAt) }
                noticesAt = fetchedAt.epochMilli
                let nowMs = fetchedAt.epochMilli
                let catalog = SchedStores.timetable.loadCatalog()
                if let c = catalog, c.metadataVersion >= 3, nowMs - c.fetchedAt >= 0, nowMs - c.fetchedAt < Timetable.CACHE_MS {
                    // 시간표는 하루 안에 받은 것이 있다.
                } else {
                    // 시간표는 받지 못해도 과제·공지는 이미 저장했다(다음에 다시 시도).
                    _ = try? await Timetable.weekly(etl, SchedStores.timetable, nowMs: nowMs)
                }
                msg = noticeError
            } catch is EtlAuthException {
                msg = School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 토큰을 다시 저장하세요")
            } catch let e as EtlException {
                msg = "\(School.current.lmsName) 정보를 새로 받지 못했어요: \(e.message)"
            } catch {
                msg = "\(School.current.lmsName) 정보를 새로 받지 못했어요(\(type(of: error)))"
            }
            loading = false
            error = msg
            reload()
            // 새로 받은 일정 공지(Moodle 학교는 여기서만 받는다)를 "등록할 공지" 칩에 바로 보인다.
            NotificationCenter.default.post(name: .pendingNoticesChanged, object: nil)
        }
    }
}

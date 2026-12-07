import ETLKit
import NotifyKit
import SwiftUI
import UserNotifications

/// eTL 토큰 확인 상태(Kotlin `TokenState`).
enum TokenState: Equatable {
    case idle
    case checking
    /// 저장됨. `name`은 방금 확인한 이름(이미 저장돼 있던 토큰이면 nil).
    case saved(name: String?)
    case error(String)
}

/// 첫 실행 안내의 화면 상태(Kotlin `OnboardingViewModel`). 네트워크 확인과 설정 저장도 여기서 한다.
@MainActor
@Observable
final class OnboardingModel {
    var step: OnboardingStep = .welcome

    // eTL 토큰
    var tokenInput = ""
    var tokenState: TokenState

    // 알림
    var notifyStatus: UNAuthorizationStatus = .notDetermined
    var deadlineAlerts = true
    var announcementAlerts = true
    var briefEnabled = true
    var briefMinutes = OnboardingLogic.briefTimeChoices[1]
    /// 방해 금지: 기본 꺼짐. 켜면 23:00~07:00(바꿀 수 있음).
    var quietEnabled = false
    var quietStart = 23 * 60
    var quietEnd = 7 * 60
    /// 일정 공지 AI 요약(2026-12-07): 기본 끔. "다음"을 누르면 고른 값으로 동의 여부를 저장한다(그 뒤 채팅에서 다시 묻지 않음).
    var annAiSummary = AnnSummaryConsent.enabled(AppStores.notifySettings)
    /// 마감 알림 시점(안내에서는 보여 주기만 한다).
    let deadlineWindows: [Int]

    // 학식 알림: 자주 가는 식당(안내를 다시 볼 때는 저장된 선택).
    var mealSelected: [String] = MealSync.settings.load().restaurants

    private let tokens = AppStores.tokens
    private let notifyStore = AppStores.notifySettings

    init() {
        pickedSchool = canChooseSchool ? SchoolMode.stored : nil
        tokenState = AppStores.tokens.hasToken() ? .saved(name: nil) : .idle
        deadlineWindows = NotifyPrefs.deadlineWindows(AppStores.notifySettings)
        // 기존 사용자가 안내를 다시 볼 때는 저장된 알림 설정을 그대로 보여 준다.
        if AppStores.tokens.hasToken() {
            let s = notifyStore
            deadlineAlerts = s.bool("deadlineAlerts", default: true)
            announcementAlerts = s.bool("announcementAlerts", default: true)
            briefEnabled = s.bool("briefEnabled", default: false)
            briefMinutes = NotifyPrefs.ints(s, "briefMinutesOfDay").first ?? briefMinutes
            quietEnabled = s.bool("quietEnabled", default: false)
            quietStart = min(max(s.int("quietStartMinutes", default: quietStart), 0), 1439)
            quietEnd = min(max(s.int("quietEndMinutes", default: quietEnd), 0), 1439)
        }
    }

    var tokenSaved: Bool { if case .saved = tokenState { return true } else { return false } }
    var hasStoredToken: Bool { tokens.hasToken() }

    func goNext() {
        withAnimation(.easeOut(duration: 0.22)) {
            step = OnboardingLogic.next(step, skipMeal: !school.meal, school: canChooseSchool, schoolLocked: tokenSaved,
                                       schoolPicked: pickedSchool != nil)
        }
    }
    func goBack() {
        withAnimation(.easeOut(duration: 0.22)) {
            step = OnboardingLogic.previous(step, skipMeal: !school.meal, school: canChooseSchool, schoolLocked: tokenSaved)
        }
    }

    var progress: Double { OnboardingLogic.progress(step, skipMeal: !school.meal, school: canChooseSchool) }
    var stepCount: Int { OnboardingLogic.steps(skipMeal: !school.meal, school: canChooseSchool).count }
    var stepIndex: Int { (OnboardingLogic.steps(skipMeal: !school.meal, school: canChooseSchool).firstIndex(of: step) ?? 0) + 1 }

    // MARK: 학교(2026-12-05, 2026-12-06부터 모든 판): 새로 깐 폰은 첫 화면에서 고르고, 학교 바꾸기 뒤에는 이 안내의 "학교 고르기" 단계에서 고른다

    /// 이 안내에 학교 고르기 단계가 있는가: 아직 쓰기 전이면(토큰 저장 전) 항상. 첫 화면에서 이미 골랐으면
    /// 앞으로 갈 때는 건너뛰고 뒤로 가기로만 닿는다(잘못 고른 학교를 로그인 전에 바꿀 수 있게, 2026-12-06).
    let canChooseSchool = SchoolMode.canChoose()
    private(set) var school = School.current
    /// 고른 학교. 기본 선택 없음(첫 화면이나 이번 안내에서 이미 골랐으면 그 학교).
    private(set) var pickedSchool: School?

    /// 고르는 순간 저장·적용한다. 토큰을 저장한 뒤에는 바꾸지 않는다(학교와 토큰 저장소가 어긋나지 않게).
    func chooseSchool(_ s: School) {
        guard canChooseSchool, !tokenSaved else { return }
        SchoolMode.choose(s)
        school = s
        pickedSchool = s
        tokenState = tokens.hasToken() ? .saved(name: nil) : .idle
        showPaste = false
    }

    /// "시작하기": 학교 고르기 단계가 없으면 아직 안 골랐을 때 서울대로 저장한다.
    func startFromWelcome() {
        if !canChooseSchool && SchoolMode.stored == nil && !StudyDataProfile.isDemo { SchoolMode.choose(.snu) }
        goNext()
    }

    // MARK: eTL 토큰

    /// 직접 붙여넣기 칸을 보이는가(기본은 "서울대 로그인으로 연결"만, Kotlin `showPaste`). 가상 eTL에서는 서울대 로그인을 쓰지 않는다.
    var showPaste = StudyDataProfile.isDemo

    /// "서울대 로그인으로 연결"을 보일 수 있는가(가상 eTL에서는 숨긴다).
    var canUseSnuLogin: Bool { !StudyDataProfile.isDemo && school == .snu }

    /// 입력한 토큰으로 eTL에 실제로 접속해 확인하고(`GET /api/v1/users/self`), 맞으면 Keychain에 저장한다(`EtlTokenCheck`).
    func checkAndSaveToken() {
        let token = tokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard OnboardingLogic.isPlausibleEtlToken(token) else {
            tokenState = .error(EtlTokenCheck.BAD_FORMAT)
            return
        }
        tokenState = .checking
        let store = tokens
        Task {
            let result: TokenState
            switch await EtlTokenCheck.verifyAndSave(token, tokens: store) {
            case .saved(let name): result = .saved(name: name)
            case .error(let message): result = .error(message)
            }
            tokenState = result
            if case .saved = result { tokenInput = "" }
        }
    }

    /// "서울대 로그인으로 연결"이 토큰을 만들어 확인·저장하고 돌아왔다(`name`은 표시용 이름, Kotlin `onLoginConnected`).
    func onLoginConnected(name: String?) {
        tokenState = .saved(name: name)
        tokenInput = ""
        showPaste = false
    }

    func replaceToken() {
        tokenState = .idle
        tokenInput = ""
    }

    func keepExistingToken() {
        if hasStoredToken {
            tokenState = .saved(name: nil)
            tokenInput = ""
        }
    }

    var tokenErrorMessage: String? {
        if case .error(let m) = tokenState { return m }
        return nil
    }

    // MARK: 알림

    func refreshNotifyStatus() async {
        notifyStatus = await LocalNotifications.shared.authorizationStatus()
    }

    var notifyGranted: Bool {
        notifyStatus == .authorized || notifyStatus == .provisional || notifyStatus == .ephemeral
    }

    /// "알림 허용하기": 처음이면 시스템 권한 창, 거절한 뒤면 설정 앱의 알림 화면.
    func requestNotifications(openURL: OpenURLAction) async {
        if notifyStatus == .notDetermined {
            _ = await LocalNotifications.shared.requestAuthorization()
            await refreshNotifyStatus()
        } else if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
            openURL(url)
        }
    }

    /// 알림 선택(방해 금지 포함)을 저장한다. 다른 알림 설정은 기존 값을 유지한다(Kotlin `applyNotificationChoices`).
    func applyNotificationChoices() {
        let s = notifyStore
        s.set(deadlineAlerts, for: "deadlineAlerts")
        s.set(announcementAlerts, for: "announcementAlerts")
        s.set(briefEnabled, for: "briefEnabled")
        s.set("[\(briefMinutes)]", for: "briefMinutesOfDay")
        s.set(quietEnabled, for: "quietEnabled")
        s.set(quietStart, for: "quietStartMinutes")
        s.set(quietEnd, for: "quietEndMinutes")
        if AnnouncementSummaryService.available && announcementAlerts { AnnSummaryConsent.set(s, annAiSummary) }
        // 다음 확인을 예약한다(첫 확인은 NotifyKit이 연결되면 앱을 열 때 돈다).
        if deadlineAlerts || announcementAlerts { BackgroundRefresh.schedule(after: 15 * 60) }
    }

    // MARK: 학식

    /// "다음": 고른 식당이 있으면 학식 알림을 켠다. 하나도 안 골랐으면 건너뛰기와 같다.
    func applyMealChoice() {
        if mealSelected.isEmpty {
            skipMeal()
            return
        }
        MealSync.settings.choose(mealSelected)
        MealSync.settingsChanged()
    }

    /// "건너뛰기": 채팅에서 다시 묻지 않는다(설정 → 학식 알림에서 켤 수 있다). 이미 켜 둔 알림은 그대로 둔다.
    func skipMeal() {
        if MealSync.settings.promptState != .chosen { MealSync.settings.decline() }
    }

    /// "{창 요약} (설정에서 바꿀 수 있어요)" — 기본이면 "24시간, 3시간 전에 알려줘요 (설정에서 바꿀 수 있어요)".
    var deadlineSummary: String {
        deadlineWindows.map(NotifyPrefs.windowLabel).joined(separator: ", ") + " 전에 알려줘요 (설정에서 바꿀 수 있어요)"
    }
}

/// `notify_settings` 저장 형식 도우미(Kotlin `NotifySettingsStore`의 키와 같다). NotifyKit 저장소가 생기면 그것으로 바꾼다.
enum NotifyPrefs {
    static func ints(_ s: KeyValueStore, _ key: String) -> [Int] {
        guard let raw = s.string(key), let data = raw.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [Any] else { return [] }
        return arr.compactMap { ($0 as? NSNumber)?.intValue }
    }

    /// 저장된 마감 알림 시점(옛 기본값 옮기기 포함, `NotifySettingsStore`).
    static func deadlineWindows(_ s: KeyValueStore) -> [Int] {
        NotifySettingsStore(s).load().deadlineWindowsMinutes
    }

    /// Kotlin `NotifySettings.windowLabel`.
    static func windowLabel(_ minutes: Int) -> String {
        if minutes < 60 { return "\(minutes)분" }
        if minutes % 60 != 0 { return "\(minutes / 60)시간 \(minutes % 60)분" }
        if minutes >= 2 * 24 * 60 && minutes % (24 * 60) == 0 { return "\(minutes / (24 * 60))일" }
        return "\(minutes / 60)시간"
    }

    /// 켠 알림이 쓰는 채널(배너 판정용): 마감 → deadline, 공지 → announcement_v2, 브리핑 → brief.
    static func usedChannels(_ s: KeyValueStore) -> [String] {
        var out: [String] = []
        if s.bool("deadlineAlerts", default: true) { out.append("deadline") }
        if s.bool("announcementAlerts", default: true) { out.append("announcement_v2") }
        if s.bool("briefEnabled", default: false) { out.append("brief") }
        return out
    }

    /// "오전 7:00" / "오후 8:00"(12시간제, Kotlin `NotifyUiFormat.time`의 12시간 분기).
    static func timeLabel(_ minutes: Int) -> String {
        let h = (minutes / 60) % 24, m = minutes % 60
        let ampm = h < 12 ? "오전" : "오후"
        let h12 = h % 12 == 0 ? 12 : h % 12
        return String(format: "%@ %d:%02d", ampm, h12, m)
    }
}

import Foundation

/// 어느 학교 LMS에 붙는가(Kotlin `etl/School.kt`, 2026-12-05). 기본은 서울대 eTL이고, 연세대 LearnUs·KAIST KLMS는
/// TestFlight 빌드의 첫 실행 안내에서만 고른다([SchoolMode.showsChoice]). App Store 판에는 고르는 곳이 없어 늘 서울대다.
///
/// Moodle 학교는 [EtlClient]가 [MoodleBackend]로만 가서 Canvas 모양 응답을 만든다. 그래서 과제·알림·위젯 코드는 그대로 돈다.
public enum School: String, CaseIterable, Sendable {
    case snu, yonsei, kaist

    public var id: String { rawValue }

    /// Moodle 사이트(주소·도메인·로그인 경로·학기 규칙). 서울대(Canvas)는 nil.
    public var moodle: MoodleLogin.Site? {
        switch self {
        case .snu: return nil
        case .yonsei: return MoodleLogin.YONSEI
        case .kaist: return MoodleLogin.KAIST
        }
    }

    /// 화면 문구에 쓰는 LMS 이름.
    public var lmsName: String { moodle?.lmsName ?? "eTL" }

    /// LMS 주소(링크 판정·대체 링크).
    public var origin: String { moodle?.base ?? EtlClient.BASE_URL }

    /// 이 학교에서 비서에게 보이지 않는 도구(Kotlin `School.hiddenTools`). 공지는 Moodle에서도 웹 세션으로 읽는다([MoodleNotices]).
    public var hiddenTools: Set<String> {
        moodle == nil ? [] : ["etl_get", "etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"]
    }

    /// 서울대 생협 학식 알림·화면.
    public var meal: Bool { moodle == nil }

    /// 새 강의자료 알림.
    public var newFileAlerts: Bool { moodle == nil }

    /// 학교 고르기 타일의 엠블럼 글자. 공식 로고·교표 대신 앱이 그린 이니셜이다(상표).
    public var emblem: String {
        switch self {
        case .snu: return "SNU"
        case .yonsei: return "Y"
        case .kaist: return "KAIST"
        }
    }

    /// 학교 고르기 타일의 이름(LMS 이름 없이 학교만).
    public var schoolName: String {
        switch self {
        case .snu: return "서울대학교"
        case .yonsei: return "연세대학교"
        case .kaist: return "KAIST"
        }
    }

    /// 과목 첫 화면 주소.
    public func courseUrl(_ courseId: Int64) -> String {
        moodle != nil ? "\(origin)/course/view.php?id=\(courseId)" : "\(origin)/courses/\(courseId)"
    }

    /// 화면의 토큰 거부 문구. 서울대는 그 화면의 원래 문구 그대로.
    public func authRejected(_ snuText: String) -> String {
        moodle != nil ? "\(lmsName) 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요" : snuText
    }

    public var authNoticeTitle: String { moodle != nil ? "\(lmsName)에 다시 로그인해 주세요" : "eTL 토큰을 확인해 주세요" }
    public var authNoticeText: String {
        moodle != nil ? "\(lmsName) 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요." : "토큰이 만료됐거나 올바르지 않아요. 설정에서 다시 저장해 주세요."
    }

    /// 토큰을 새로 만드는 웹 화면(서울대만).
    public var tokenSettingsUrl: String? { moodle != nil ? nil : "\(origin)/profile/settings" }

    /// 이 주소가 이 학교 LMS 사이트(https, 사용자 정보·다른 포트 없음) 안인가.
    public func ownsUrl(_ raw: String?) -> Bool {
        guard let raw else { return false }
        if let site = moodle { return site.uri(raw) != nil }
        return EtlClient.sameOrigin(raw, EtlClient.BASE_URL) && raw.lowercased().hasPrefix("https://")
    }

    public static func byId(_ id: String?) -> School? { id.flatMap { School(rawValue: $0) } }

    /// 저장된 학교. 저장값이 있으면 그것, 없으면 이미 쓰던 사람(안내를 마쳤거나 서울대 토큰)은 서울대, 새 폰은 nil
    /// (미선택: 서울대처럼 동작하고 첫 실행 안내에서 고른다).
    public static func decide(stored: String?, existingUser: Bool) -> School? {
        byId(stored) ?? (existingUser ? .snu : nil)
    }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var resolved: School?

    /// 이 프로세스의 학교. 처음 읽을 때 [SchoolMode.resolve]가 정하고(미선택이면 서울대처럼), 고르기([SchoolMode.choose])만 바꾼다.
    /// 가상 eTL은 늘 서울대다.
    public static var current: School {
        get {
            if let s = lock.withLock({ resolved }) { return s }
            let s = SchoolMode.resolve()
            return lock.withLock {
                if resolved == nil { resolved = s }
                return resolved!
            }
        }
        set { lock.withLock { resolved = newValue } }
    }
}

/// TestFlight 판정(순수). App Store 판의 영수증 파일 이름은 `receipt`, TestFlight·개발 서명 판은 `sandboxReceipt`다.
/// 시뮬레이터도 `sandboxReceipt`라서 빼고(UI 시험이 학교 고르기 없이 지나가게), [override]("show"|"hide", UI 시험·확인용 실행 인자)가 있으면 그것을 따른다.
public enum SchoolChoice {
    public static func visible(receiptName: String?, simulator: Bool, override: String?) -> Bool {
        switch override {
        case "show": return true
        case "hide": return false
        default: return receiptName == "sandboxReceipt" && !simulator
        }
    }

    /// 지금 앱이 TestFlight(또는 기기에 직접 깐 개발) 빌드인가.
    public static var currentBuild: Bool {
        #if targetEnvironment(simulator)
        let simulator = true
        #else
        let simulator = false
        #endif
        return visible(receiptName: Bundle.main.appStoreReceiptURL?.lastPathComponent, simulator: simulator,
                       override: UserDefaults.standard.string(forKey: SchoolMode.choiceOverrideKey))
    }
}

/// 학교 저장·적용·전환(Kotlin `SchoolMode`). 값과 판정은 [School].
///
/// UserDefaults.standard(실제 eTL 저장소): `school.id`(snu|yonsei|kaist), `school.switchTo`(다음 실행에 바꿀 학교).
/// - 고르기([choose]): 첫 실행 안내의 "학교 고르기" 단계(TestFlight, 환영 다음·계정 연결 전)에서, 아직 쓰기 전([canChoose])에만. 같은 프로세스에서 바로 적용한다.
/// - 바꾸기([scheduleSwitch], 설정·TestFlight): 표시만 남기고 앱을 다시 열면 앱의 `SchoolSwitch.prepareLaunch`가 학교 데이터를 지운 뒤 [finishSwitch]로 적용한다.
public enum SchoolMode {
    public static let idKey = "school.id"
    public static let switchKey = "school.switchTo"
    /// 학교 고르기 단계를 강제로 보이거나 숨긴다(실행 인자 `-school.choiceOverride show`).
    public static let choiceOverrideKey = "school.choiceOverride"

    private static var defaults: UserDefaults { .standard }

    /// 서울대 eTL 토큰 원 저장 키(학교와 상관없이). **이름을 바꾸지 말 것.**
    public static let snuTokenKey = "token_blob"
    /// 학교 Moodle 토큰 저장 키(사이트 ID별: 연세대 `yonsei_token_blob`). **이름을 바꾸지 말 것.**
    public static func moodleTokenKey(_ site: MoodleLogin.Site) -> String { "\(site.id)_token_blob" }

    /// 이 프로세스의 학교를 정한다(가상 eTL은 서울대). 저장값이 없고 이미 쓰던 사람이면 서울대로 저장한다.
    static func resolve(keychain: SecretStore = KeychainSecretStore()) -> School {
        if StudyDataProfile.isDemo { return .snu }
        let stored = defaults.string(forKey: idKey)
        let existing = stored == nil && (UserDefaultsStore(namespace: "onboarding", defaults: defaults).bool("completed", default: false)
            || keychain.secret(snuTokenKey) != nil)
        let school = School.decide(stored: stored, existingUser: existing)
        if stored == nil, let school { defaults.set(school.id, forKey: idKey) }
        return school ?? .snu
    }

    /// 저장된 학교(없으면 nil = 미선택).
    public static var stored: School? { School.byId(defaults.string(forKey: idKey)) }

    /// 학교를 고를 수 있는가: 가상 eTL 아님, 안내 미완료, 어느 학교 토큰도 없음.
    public static func canChoose(keychain: SecretStore = KeychainSecretStore()) -> Bool {
        if StudyDataProfile.isDemo { return false }
        if UserDefaultsStore(namespace: "onboarding", defaults: defaults).bool("completed", default: false) { return false }
        let keys = [snuTokenKey] + School.allCases.compactMap(\.moodle).map(moodleTokenKey)
        return keys.allSatisfy { keychain.secret($0) == nil }
    }

    /// 첫 실행 안내에 학교 고르기 단계를 넣는가(TestFlight + 아직 쓰기 전).
    public static func showsChoice() -> Bool { SchoolChoice.currentBuild && canChoose() }

    /// 저장하고 이 프로세스에 바로 적용한다(쓰기 전이라 지울 것이 없을 때만 부른다).
    public static func choose(_ school: School) {
        defaults.set(school.id, forKey: idKey)
        School.current = school
    }

    /// 설정(TestFlight)의 "학교 바꾸기": 다음에 앱을 열 때 학교 데이터를 지우고 [to]로 바꾼다.
    public static func scheduleSwitch(to: School) { defaults.set(to.id, forKey: switchKey) }

    /// 다음 실행에 바꾸기로 한 학교(없으면 nil).
    public static var pendingSwitch: School? { School.byId(defaults.string(forKey: switchKey)) }

    /// 지우기를 마친 뒤: 새 학교를 저장하고 표시를 지운다. 이 프로세스에도 적용한다.
    public static func finishSwitch(_ school: School) {
        defaults.set(school.id, forKey: idKey)
        defaults.removeObject(forKey: switchKey)
        School.current = school
    }
}

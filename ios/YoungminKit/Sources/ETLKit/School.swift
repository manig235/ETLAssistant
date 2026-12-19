import Foundation

/// 어느 학교 LMS에 붙는가(Kotlin `etl/School.kt`, 2026-12-05). 기본은 서울대 eTL이고, 연세대 LearnUs·KAIST KLMS는
/// 새로 깐 폰의 첫 화면(데이터 고르기 앞)이나 학교 바꾸기 뒤 첫 실행 안내에서 고른다(2026-12-06부터 App Store 판도). 이미 쓰던 사람은 서울대 고정.
///
/// Moodle 학교는 [EtlClient]가 [MoodleBackend]로만 가서 Canvas 모양 응답을 만든다. 그래서 과제·알림·위젯 코드는 그대로 돈다.
/// 고려대(2026-12-06, 디버그 빌드의 학교 고르기에만)는 서울대처럼 Canvas지만 토큰 대신 앱 안 로그인의 세션 쿠키로 붙는다([KoreaCanvas]).
/// 서강대학교 eClass(ILOS, 2026-12-19)는 REST API가 없어 [IlosBackend]가 화면을 읽어 Canvas 모양으로 답하고, 고려대처럼 웹 로그인 세션 쿠키로 붙는다([IlosLogin]).
/// 서울대 전용 기능(학식·수강편람·LearningX 게시판·토큰 발급)은 `self == .snu`로, Canvas API를 그대로 쓰는 학교(서울대·고려대)는 [canvasApi]로 가른다.
public enum School: String, CaseIterable, Sendable {
    case snu, yonsei, kaist, korea, sogang

    public var id: String { rawValue }

    /// Moodle 사이트(주소·도메인·로그인 경로·학기 규칙). 서울대(Canvas)는 nil.
    public var moodle: MoodleLogin.Site? {
        switch self {
        case .snu, .korea, .sogang: return nil
        case .yonsei: return MoodleLogin.YONSEI
        case .kaist: return MoodleLogin.KAIST
        }
    }

    /// 화면 문구에 쓰는 LMS 이름.
    public var lmsName: String {
        moodle?.lmsName ?? (self == .korea ? KoreaCanvas.LMS_NAME : self == .sogang ? IlosLogin.LMS_NAME : "eTL")
    }

    /// 학교 이름을 붙인 LMS 이름("연세대 LearnUs", "고려대학교 LMS", "서울대 eTL").
    public var lmsLabel: String {
        moodle?.label ?? (self == .korea ? KoreaCanvas.LMS_NAME : self == .sogang ? IlosLogin.LMS_NAME : "서울대 eTL")
    }

    /// LMS 주소(링크 판정·대체 링크, Canvas API).
    public var origin: String {
        moodle?.base ?? (self == .korea ? KoreaCanvas.ORIGIN : self == .sogang ? IlosLogin.ORIGIN : EtlClient.BASE_URL)
    }

    /// 토큰 대신 앱 안 웹 로그인의 세션 쿠키로 붙는가(고려대·서강대).
    public var cookieSession: Bool { self == .korea || self == .sogang }

    /// Canvas API를 그대로 쓰는 학교(서울대·고려대). Moodle·ILOS 학교는 응답기가 Canvas 모양을 흉내 내므로
    /// Canvas 전용 경로(활동 스트림·공지 경로 링크·지난 공지 채우기 등)를 쓰지 않는다.
    public var canvasApi: Bool { self == .snu || self == .korea }

    /// 웹 로그인 시트 제목·버튼에 쓰는 학교 이름(쿠키 세션 학교).
    public var cookieSsoName: String { self == .sogang ? IlosLogin.SSO_NAME : KoreaCanvas.SSO_NAME }

    /// 이 학교에서 비서에게 보이지 않는 도구(Kotlin `School.hiddenTools`). 공지는 Moodle에서도 웹 세션으로 읽는다([MoodleNotices]).
    /// 고려대는 Canvas라 `etl_get`은 남기고 서울대 전용(LearningX 게시판·수강편람 계획서·학식)만 뺀다.
    public var hiddenTools: Set<String> {
        switch self {
        case .snu: return []
        case .korea: return ["etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"]
        case .yonsei, .kaist, .sogang: return ["etl_get", "etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"]
        }
    }

    /// 서울대 생협 학식 알림·화면.
    public var meal: Bool { self == .snu }

    /// 새 강의자료 알림. 서강대는 파일 목록이 비싸서 끈다(과목마다 활동 수×2 요청).
    public var newFileAlerts: Bool { canvasApi }

    /// 학교 고르기 타일의 엠블럼 글자. 공식 로고·교표 대신 앱이 그린 이니셜이다(상표).
    public var emblem: String {
        switch self {
        case .snu: return "SNU"
        case .yonsei: return "Y"
        case .kaist: return "KAIST"
        case .korea: return "KU"
        case .sogang: return "SG"
        }
    }

    /// 학교 고르기 타일의 이름(LMS 이름 없이 학교만).
    public var schoolName: String {
        switch self {
        case .snu: return "서울대학교"
        case .yonsei: return "연세대학교"
        case .kaist: return "KAIST"
        case .korea: return "고려대학교"
        case .sogang: return "서강대학교"
        }
    }

    /// 과목 첫 화면 주소.
    public func courseUrl(_ courseId: Int64) -> String {
        if moodle != nil { return "\(origin)/course/view.php?id=\(courseId)" }
        if self == .sogang { return IlosLogin.MAIN_URL } // ILOS는 강의실 주소가 없다(세션에 과목을 넣는 POST로 들어간다)
        return "\(origin)/courses/\(courseId)"
    }

    /// 서울대 문구의 "eTL"을 이 학교 LMS 이름으로 바꾼다(서울대는 그대로, Kotlin `School.lms`). "서울대 eTL(Canvas)"·"서울대 eTL"은 학교 이름째 바꾸고,
    /// 뒤 조사(이/은/을/과/으로/이라)는 받침 없는 이름에 맞춘다. "eTL 토큰"은 "(LMS 이름) 로그인 정보"로 쓴다(다른 학교는 토큰을 보이지 않는다, 2026-12-06 사용자 결정). shortcut: 지금 학교 LMS 이름(LearnUs·KLMS·고려대학교 LMS)이 모두 받침 없이 읽힌다는 가정, 받침 있는 이름이 생기면 학교별로.
    public func lms(_ snuText: String) -> String {
        guard self != .snu else { return snuText }
        var t = snuText
        for (from, to) in Self.particles { t = t.replacingOccurrences(of: "eTL 토큰" + from, with: lmsName + " 로그인 정보" + to) } // "토큰"도 받침 있고 "정보"는 없어 같은 조사 표
        t = t.replacingOccurrences(of: "eTL 토큰", with: lmsName + " 로그인 정보").replacingOccurrences(of: "서울대 eTL(Canvas)", with: lmsLabel).replacingOccurrences(of: "서울대 eTL", with: lmsName)
        for (from, to) in Self.particles { t = t.replacingOccurrences(of: "eTL" + from, with: lmsName + to) }
        return t.replacingOccurrences(of: "eTL", with: lmsName)
    }

    /// "eTL"(받침 ㄹ) 뒤 조사 → 받침 없는 이름 뒤 조사. 긴 것부터.
    private static let particles = [("이라", "라"), ("으로", "로"), ("이", "가"), ("은", "는"), ("을", "를"), ("과", "와")]

    /// 화면의 토큰 거부 문구. 서울대는 그 화면의 원래 문구 그대로.
    public func authRejected(_ snuText: String) -> String {
        self != .snu ? "\(lmsName) 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요" : snuText
    }

    public var authNoticeTitle: String { self != .snu ? "\(lmsName)에 다시 로그인해 주세요" : "eTL 토큰을 확인해 주세요" }
    public var authNoticeText: String {
        self != .snu ? "\(lmsName) 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요." : "토큰이 만료됐거나 올바르지 않아요. 설정에서 다시 저장해 주세요."
    }

    /// 저장된 연결이 없을 때 비서 도구가 돌려주는 오류(Kotlin `School.noLoginError`).
    public var noLoginError: String {
        self != .snu ? "\(lmsName)에 로그인돼 있지 않습니다. 앱에서 먼저 로그인하세요." : "eTL 토큰이 저장되어 있지 않습니다. 앱에서 토큰을 먼저 저장하세요."
    }

    /// 토큰을 새로 만드는 웹 화면(서울대만).
    public var tokenSettingsUrl: String? { self == .snu ? "\(origin)/profile/settings" : nil }

    /// 이 주소가 이 학교 LMS 사이트(https, 사용자 정보·다른 포트 없음) 안인가.
    public func ownsUrl(_ raw: String?) -> Bool {
        guard let raw else { return false }
        if let site = moodle { return site.uri(raw) != nil }
        return EtlClient.sameOrigin(raw, origin) && raw.lowercased().hasPrefix("https://")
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

/// 학교 저장·적용·전환(Kotlin `SchoolMode`). 값과 판정은 [School].
///
/// UserDefaults.standard(실제 eTL 저장소): `school.id`(snu|yonsei|kaist), `school.switchTo`(다음 실행에 학교 데이터를 지운다는 표시).
/// - 고르기([choose]): 새로 깐 폰의 첫 화면(앱 `StudyDataChoiceView`, 서울대를 고를 때만 가상 eTL을 고를 수 있다)이나,
///   첫 실행 안내 "학교 고르기" 단계(토큰 저장 전이면 뒤로 가기로 닿는다)에서, 아직 쓰기 전([canChoose])에만. 같은 프로세스에서 바로 적용한다.
/// - 바꾸기([scheduleSwitch], 설정 "학교 바꾸기", 모든 판): 표시를 먼저 남기고 앱의 `SchoolSwitch.switchNow`가 그 자리에서 학교 데이터를 지운 뒤
///   [finishSwitch]가 학교 선택을 지운다 → 첫 실행 안내가 학교 고르기부터 다시 안내한다(Kotlin `SchoolMode.switchAndRestart`).
///   도중에 앱이 죽으면 다음 실행의 `SchoolSwitch.prepareLaunch`가 마저 지운다.
public enum SchoolMode {
    public static let idKey = "school.id"
    public static let switchKey = "school.switchTo"

    private static var defaults: UserDefaults { .standard }

    /// 서울대 eTL 토큰 원 저장 키(학교와 상관없이). **이름을 바꾸지 말 것.**
    public static let snuTokenKey = "token_blob"
    /// 학교 Moodle 토큰 저장 키(사이트 ID별: 연세대 `yonsei_token_blob`). **이름을 바꾸지 말 것.**
    public static func moodleTokenKey(_ site: MoodleLogin.Site) -> String { "\(site.id)_token_blob" }
    /// 고려대 Canvas 로그인 세션 쿠키(`Cookie` 헤더 값) 저장 키.
    public static let koreaSessionKey = "korea_session_blob"
    /// 서강대 eClass 로그인 세션 쿠키(`Cookie` 헤더 값) 저장 키. **이름을 바꾸지 말 것.**
    public static let sogangSessionKey = "sogang_session_blob"

    /// 그 학교의 로그인 정보(토큰 또는 세션 쿠키) 저장 키.
    public static func tokenKey(_ school: School) -> String {
        school.moodle.map(moodleTokenKey) ?? (school == .korea ? koreaSessionKey : school == .sogang ? sogangSessionKey : snuTokenKey)
    }

    /// 이 프로세스의 학교를 정한다(가상 eTL은 서울대). 저장값이 없고 이미 쓰던 사람이면 서울대로 저장한다.
    static func resolve(keychain: SecretStore = KeychainSecretStore(), defaults: UserDefaults = .standard,
                        demo: Bool = StudyDataProfile.isDemo) -> School {
        if demo { return .snu }
        let stored = defaults.string(forKey: idKey)
        let existing = stored == nil && (UserDefaultsStore(namespace: "onboarding", defaults: defaults).bool("completed", default: false)
            || keychain.secret(snuTokenKey) != nil)
        let school = School.decide(stored: stored, existingUser: existing)
        if stored == nil, let school { defaults.set(school.id, forKey: idKey) }
        return school ?? .snu
    }

    /// 저장된 학교(없으면 nil = 미선택).
    public static var stored: School? { School.byId(defaults.string(forKey: idKey)) }

    /// 실제 데이터가 있다고 보는 저장소(Kotlin `DemoWipe.USER_DATA_PREFS`). 만든 PDF 기록(`generated_files`)은 학교 바꾸기가 남기고
    /// 학교와 상관없어 넣지 않는다.
    public static let userDataNamespaces = [
        "etl_snapshot", "my_deadlines", "timetable", "timetable_changes", "course_filter", ScoreStatsStore.NAMESPACE,
        "notify_history", "calendar_export", "calendar_read", "calendar_undo",
    ]

    /// 실제 데이터가 있는가: [userDataNamespaces] 중 하나라도 값이 있거나, 대화(`chats/`)에 "[]"보다 큰 파일이 있다.
    public static func hasUserData(defaults: UserDefaults = .standard, root: URL = AppPaths.root) -> Bool {
        if userDataNamespaces.contains(where: { !UserDefaultsStore(namespace: $0, defaults: defaults).keys().isEmpty }) { return true }
        let chats = (try? FileManager.default.contentsOfDirectory(at: root.appendingPathComponent("chats", isDirectory: true),
                                                                  includingPropertiesForKeys: [.fileSizeKey])) ?? []
        return chats.contains { ((try? $0.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0) > 2 }
    }

    /// 학교를 고를 수 있는가: 가상 eTL 아님, 안내 미완료, 어느 학교 토큰도 없음, 실제 데이터 없음(Kotlin `SchoolMode.canChoose`).
    /// 다시 깐 폰에 남은 Keychain 항목(학교 토큰·웹 세션)은 앱 시작 맨 앞에서 `AppWiring.wipeKeychainAfterReinstall`이 지운다
    /// (UserDefaults의 설치 표시가 없을 때, 서울대 토큰도 원래 규칙대로 함께).
    public static func canChoose(keychain: SecretStore = KeychainSecretStore(), defaults: UserDefaults = .standard,
                                 demo: Bool = StudyDataProfile.isDemo, hasUserData: (() -> Bool)? = nil) -> Bool {
        if demo { return false }
        if UserDefaultsStore(namespace: "onboarding", defaults: defaults).bool("completed", default: false) { return false }
        let keys = School.allCases.map(tokenKey)
        guard keys.allSatisfy({ keychain.secret($0) == nil }) else { return false }
        return !(hasUserData ?? { Self.hasUserData(defaults: defaults) })()
    }

    /// 저장하고 이 프로세스에 바로 적용한다(쓰기 전이라 지울 것이 없을 때만 부른다).
    public static func choose(_ school: School) {
        defaults.set(school.id, forKey: idKey)
        School.current = school
    }

    /// 설정의 "학교 바꾸기": 학교 데이터를 지운다는 표시(지우기를 마치면 [finishSwitch]가 지운다).
    public static func scheduleSwitch() { defaults.set("pending", forKey: switchKey) }

    /// 다음 실행에 학교 데이터를 지우기로 했는가.
    public static var switchPending: Bool { defaults.string(forKey: switchKey) != nil }

    /// 지우기를 마친 뒤: 학교 선택과 표시를 지운다(미선택 → 서울대처럼 동작하고 첫 실행 안내에서 고른다).
    public static func finishSwitch() {
        defaults.removeObject(forKey: idKey)
        defaults.removeObject(forKey: switchKey)
        School.current = .snu
    }
}

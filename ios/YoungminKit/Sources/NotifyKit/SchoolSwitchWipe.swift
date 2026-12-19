import ETLKit
import Foundation

/// 학교 바꾸기가 지우는 UserDefaults 범위(Kotlin `DemoWipe.SWITCH_CLEAR_PREFS`). 토큰·캐시·파일·위젯은 앱의 `SchoolSwitch.prepareLaunch`(설정에서 그 자리에서 바꿀 때는 `switchNow`가 부른다)가 따로 지운다.
/// 남기는 것: 알림·화면·말투·쓰기 권한 설정(`notify_settings`·`app_settings`의 설정·`ui`), 만든 PDF 기록(`generated_files`), ChatGPT 로그인.
public enum SchoolSwitchWipe {
    /// 통째로 비우는 저장소(namespace).
    public static let namespaces = [
        "my_deadlines", "timetable", "timetable_changes", "course_filter", "score_stats_ui",
        "notify_state", "notify_history", "pending_notices", "ios_notify_schedule",
        "calendar_export", "calendar_read", "calendar_undo", "calendar_ids",
        MealSettingsStore.NAMESPACE, MealMenuStore.NAMESPACE,
    ]

    /// [namespaces]를 비우고 지금 대화 표시와 첫 실행 안내 완료 표시를 지운다.
    public static func clearPrefs(_ defaults: UserDefaults) {
        for name in namespaces {
            let s = UserDefaultsStore(namespace: name, defaults: defaults)
            for k in s.keys() { s.remove(k) }
        }
        let app = UserDefaultsStore(namespace: "app_settings", defaults: defaults)
        app.remove("currentChatId")
        app.remove("threadId")
        UserDefaultsStore(namespace: "onboarding", defaults: defaults).remove("completed")
    }
}

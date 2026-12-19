import ETLKit
import Foundation
import Testing
@testable import NotifyKit

/// 학교 바꾸기가 지우는 범위(Kotlin `DemoWipe.SWITCH_CLEAR_PREFS`): 학교 데이터는 지우고 설정·만든 PDF 기록은 남긴다.
struct SchoolSwitchWipeTests {
    @Test func clearsSchoolDataKeepsSettings() {
        let name = "switch-wipe-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        func store(_ ns: String) -> UserDefaultsStore { UserDefaultsStore(namespace: ns, defaults: d) }

        let wiped = ["my_deadlines", "timetable", "timetable_changes", "course_filter", "notify_history", "notify_state",
                     "pending_notices", "calendar_export", "calendar_ids", "meal_settings", "meal_menu"]
        for ns in wiped { store(ns).set("x", for: "k") }
        store("app_settings").set("chat-1", for: "currentChatId")
        store("app_settings").set("dark", for: "appearance")
        store("onboarding").set(true, for: "completed")
        store("notify_settings").set(true, for: "deadlineAlerts")
        store("generated_files").set("[1]", for: "uris")

        SchoolSwitchWipe.clearPrefs(d)

        for ns in wiped { #expect(store(ns).keys().isEmpty, "\(ns) must be cleared") }
        #expect(SchoolSwitchWipe.namespaces.contains("calendar_ids"))
        #expect(store("app_settings").string("currentChatId") == nil)
        #expect(store("app_settings").string("appearance") == "dark")
        #expect(store("onboarding").string("completed") == nil)
        #expect(store("notify_settings").bool("deadlineAlerts", default: false))
        #expect(store("generated_files").string("uris") == "[1]")
        // 지운 뒤에는 실제 데이터가 없어 학교 고르기를 막지 않는다.
        #expect(!SchoolMode.userDataNamespaces.contains { !store($0).keys().isEmpty })
    }
}

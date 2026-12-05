import ETLKit
import Foundation
import NotifyKit

/// 학교 바꾸기(Kotlin `SchoolMode.switchAndRestart`·`wipe`, TestFlight만). iOS 앱은 스스로 다시 시작할 수 없어
/// 설정에서 예약하고([schedule]) 사용자가 앱을 완전히 닫았다 열면 다른 저장소가 뜨기 전([prepareLaunch])에 지운다.
///
/// 지우는 것: 모든 학교의 로그인(토큰·웹 세션), eTL 캐시(`EtlDisconnect`), 대화(`chats`·`threads`, 엔진 쪽 기록은 지우기 대기열로),
/// 비서 작업 폴더, 내 마감·시간표(직접 넣은 수업, 보강·휴강)·과목별 알림·숨김·알림 기록·중복 방지 기록·등록할 공지, 학식 설정·메뉴, 캘린더 연동 기록.
/// 남기는 것: `Documents/etl`에 받은 파일과 만든 PDF, ChatGPT 로그인, 알림·화면·말투 설정.
enum SchoolSwitch {
    /// 통째로 비우는 저장소(UserDefaults namespace). Android `DemoWipe.SWITCH_CLEAR_PREFS`에 해당한다.
    static let clearNamespaces = [
        "my_deadlines", "timetable", "timetable_changes", "course_filter", "score_stats_ui",
        "notify_state", "notify_history", "pending_notices", "ios_notify_schedule",
        "calendar_export", "calendar_read", "calendar_undo",
        MealSettingsStore.NAMESPACE, MealMenuStore.NAMESPACE,
    ]

    /// 설정의 "학교 바꾸기": 캘린더 연동을 끄고(앱이 넣은 일정을 지운다) 다음 실행에 바꾸도록 표시한다.
    static func schedule(to school: School) {
        _ = CalendarSyncService.export.disable()
        SchoolMode.scheduleSwitch(to: school)
    }

    /// 앱 시작 맨 앞(실제 eTL 저장소일 때): 바꾸기로 했으면 지우고 새 학교를 적용한다. 바꿨으면 true.
    @discardableResult
    static func prepareLaunch() -> Bool {
        guard !StudyDataProfile.isDemo, let to = SchoolMode.pendingSwitch else { return false }
        TokenStore().clearAllSchools()
        MoodleNotices.clear()
        EtlDisconnect.clearCaches()
        for name in clearNamespaces {
            let s = UserDefaultsStore(namespace: name)
            for k in s.keys() { s.remove(k) }
        }
        let app = UserDefaultsStore(namespace: "app_settings")
        app.remove("currentChatId")
        app.remove("threadId")
        UserDefaultsStore(namespace: "onboarding").remove("completed")
        // 대화 기록: 엔진 쪽 스레드는 지우기 대기열에 넣고(채팅이 켜지면 지운다) 앱 쪽 파일을 지운다.
        let root = AppPaths.root
        StudyDataProfile.demoNativeThreadDeletes = StudyDataProfile.demoNativeThreadDeletes
            .union(StudyDataProfile.nativeThreadIDs(in: root.appendingPathComponent("threads")))
        for dir in ["chats", "threads", EtlDownloads.DIR, "generated_images", EtlDisconnect.GRADE_FILES_DIR] {
            try? FileManager.default.removeItem(at: root.appendingPathComponent(dir, isDirectory: true))
        }
        SchoolMode.finishSwitch(to)
        return true
    }
}

/// 학교 바꾸기 화면 문구.
enum SchoolSwitchText {
    static func label(_ s: School) -> String { s.moodle?.label ?? "서울대 \(s.lmsName)" }
    static let warning = "이 폰에서 지워요: 모든 학교의 로그인, 받아 둔 과제·성적 캐시, 대화, 내 마감·시험, 직접 넣은 수업과 보강·휴강, 알림 기록, 과목별 알림·숨김, 학식 설정. " +
        "캘린더 연동도 꺼요.\n\n남겨요: 파일 앱에 받은 파일과 만든 PDF, ChatGPT 로그인, 알림·화면 설정. 앱을 완전히 닫았다 다시 열면 첫 안내부터 진행해요."
}

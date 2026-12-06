import ETLKit
import Foundation
import NotifyKit
import UserNotifications
import WidgetKit

/// 학교 바꾸기(Kotlin `SchoolMode.switchAndRestart`·`wipe`, 모든 판). iOS 앱은 스스로 끄지 않는다(Apple 지침): 설정에서 확인하면
/// 그 자리에서([switchNow]) 답변·확인을 멈추고 지운 뒤 학교 선택을 지워 첫 실행 안내가 학교 고르기부터 다시 안내한다(2026-12-06).
/// 표시([schedule])를 먼저 남기므로 도중에 앱이 죽으면 다음 실행의 [prepareLaunch]가 다른 저장소가 뜨기 전에 마저 지운다.
/// 가상 eTL에서는 하지 않는다("가상 데이터 초기화"로).
///
/// 지우는 것: 모든 학교의 로그인(토큰·웹 세션·고려대 세션 쿠키)과 공지 본문 캐시, eTL 캐시(`EtlDisconnect`: 과제·공지·시간표·성적 통계·학번),
/// 대화(`chats`·`threads`, 엔진 쪽 기록은 지우기 대기열로), 비서 작업 폴더, 위젯 자료 사본,
/// 내 마감·시간표(직접 넣은 수업, 보강·휴강)·과목별 알림·숨긴 과제·알림 기록·중복 방지 기록·등록할 공지, 학식 설정·메뉴, 캘린더 연동 기록([SchoolSwitchWipe]).
/// 남기는 것: `Documents/etl`에 받은 파일과 만든 PDF, ChatGPT 로그인, 알림·화면·말투 설정.
enum SchoolSwitch {
    /// 설정의 "학교 바꾸기": 캘린더 연동을 끄고(앱이 넣은 일정을 지운다) 다음 실행에 지우도록 표시한다.
    static func schedule() {
        guard !StudyDataProfile.isDemo else { return }
        _ = CalendarSyncService.export.disable()
        SchoolMode.scheduleSwitch()
    }

    /// 설정의 "지우고 바꾸기": 표시를 남기고 그 자리에서 지운 뒤 첫 실행 안내(학교 고르기)로 간다. 앱 안 Codex 엔진은 끄지 않는다
    /// (같은 실행에서 다시 켤 수 없어 ChatGPT 로그인을 잇지 못한다) — 답변 중인 턴만 멈춘다.
    @MainActor
    static func switchNow(app: AppState) async {
        schedule()
        guard SchoolMode.switchPending else { return }
        // 지우는 동안 새로 시작한 확인이 지난 학교에 요청하지 않게 토큰부터 지운다(지우기에서 한 번 더 지운다).
        TokenStore().clearAllSchools()
        await app.chat?.shutdown()
        NotificationSync.activationCheck?.cancel()
        await NotificationSync.cancelChecks()
        prepareLaunch()
        // 다음 실행 경로(YoungminApp.init)와 같게: 예약·표시된 알림은 모두 지난 학교 자료로 만든 것이다.
        UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        SuggestionQuestions.shared.reset()
        app.restartAfterSchoolSwitch()
    }

    /// 앱 시작 맨 앞(실제 eTL 저장소일 때)과 [switchNow]: 바꾸기로 했으면 지우고 학교 선택을 지운다. 지웠으면 true.
    @discardableResult
    static func prepareLaunch() -> Bool {
        guard !StudyDataProfile.isDemo, SchoolMode.switchPending else { return false }
        TokenStore().clearAllSchools()
        BoardSession.clear()
        MoodleNotices.clear()
        EtlDisconnect.clearCaches()
        SchoolSwitchWipe.clearPrefs(.standard)
        // 대화 기록: 엔진 쪽 스레드는 지우기 대기열에 넣고(채팅이 켜지면 지운다) 앱 쪽 파일을 지운다.
        let root = AppPaths.root
        StudyDataProfile.demoNativeThreadDeletes = StudyDataProfile.demoNativeThreadDeletes
            .union(StudyDataProfile.nativeThreadIDs(in: root.appendingPathComponent("threads")))
        for dir in ["chats", "threads", EtlDownloads.DIR, "generated_images", EtlDisconnect.GRADE_FILES_DIR] {
            try? FileManager.default.removeItem(at: root.appendingPathComponent(dir, isDirectory: true))
        }
        // 위젯에 남은 지난 학교의 마감·시간표.
        if let url = WidgetFiles.snapshotURL { try? FileManager.default.removeItem(at: url) }
        WidgetCenter.shared.reloadAllTimelines()
        SchoolMode.finishSwitch()
        return true
    }
}

/// 학교 바꾸기 확인 창 문구(Kotlin `SchoolSwitchDialog`).
enum SchoolSwitchText {
    static let title = "학교를 바꿀까요?"
    static let confirm = "지우고 바꾸기"

    static func message(_ current: School) -> String {
        let login = current.moodle != nil ? "\(current.lmsName) 로그인(연결 키·웹 세션)" : current.cookieSession ? "\(current.lmsName) 로그인 세션" : "eTL 토큰"
        return "이 폰에서 지워요: \(login), 받아 둔 과제·공지·시간표·성적 통계와 학번, 모든 대화, 내 마감·시험, " +
            "직접 넣은 수업과 보강·휴강, 알림 기록, 과목별 알림·숨긴 과제" + (current.meal ? ", 학식 설정" : "") +
            ". 캘린더 연동도 끄고 영민이가 캘린더에 넣은 일정을 지워요.\n\n" +
            "남겨요: 파일 앱에 받은 파일과 만든 PDF, ChatGPT 로그인, 알림·화면 설정.\n\n" +
            (current == .snu ? "eTL 웹사이트에 만든 토큰은 eTL에 그대로 남아요. 필요 없으면 eTL 설정에서 지워 주세요.\n\n" : "") +
            "지우고 나면 학교 고르기부터 다시 안내해요. 지운 것은 되돌릴 수 없어요."
    }

    static let working = "지우는 중이에요…"
}

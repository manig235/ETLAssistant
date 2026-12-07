import AssistantKit
import ChatKit
import ETLKit
import Foundation
import NotifyKit
import UIKit

/// 일정 공지(시험·과제·동영상 강의·보강·휴강) 알림의 AI 요약(2026-12-07). 요약 턴 자체는 `AnnouncementSummaryAI`(도구 없음).
///
/// 엔진을 언제 켜고 끄는가:
/// - 동의(`AnnSummaryConsent`, 키 없음 = 끔)하고 ChatGPT로 로그인한 앱 안 엔진 빌드에서만. API 키 모드·가상 eTL(체험용 비서 포함)은 쓰지 않는다.
/// - 확인 작업(`NotifyRunner.runCheck`)이 새로 알릴 일정 공지를 찾았을 때만 부른다(2026-12-01 "백그라운드 갱신 때 켜지 않음"은 쓸 일이
///   없어서였다: 요약할 공지가 없으면 지금도 켜지 않는다).
/// - 채팅 엔진(`AssistantAuth.codex`)이 이미 켜져 있거나 앱이 앞에 있으면(첫 활성화가 어차피 켠다) 그 엔진을 같이 쓰고 끄지 않는다.
/// - 엔진이 꺼진 채 화면 없이 돈 확인(백그라운드 갱신)이면 요약만 쓰는 엔진을 따로 켜고 끝나면 바로 끈다. 채팅 클라이언트는 한 번 끄면
///   같은 실행에서 다시 켤 수 없어(전송 흐름이 닫힘) 그것을 켰다 끄지 않는다.
/// - 시간 상한은 부르는 쪽이 정한다(백그라운드 갱신 약 30초 예산 안, `NotificationSync`). 넘기면 버리고 기기 안 요약.
enum AnnouncementSummaryService {
    /// 채팅이 쓰는 인증 상태(앱 안 Codex 클라이언트를 같이 쓰려고). `AppWiring.start`가 채운다.
    @MainActor static weak var auth: AssistantAuth?

    /// 이 빌드·자료에서 쓸 수 있는가(앱 안 엔진 빌드, 가상 eTL 아님).
    static var available: Bool {
        #if YOUNGMIN_NATIVE_CODEX
        return !StudyDataProfile.isDemo
        #else
        return false
        #endif
    }

    /// 켜져 있는가(동의함 + 쓸 수 있음 + API 키 모드 아님).
    static var enabled: Bool {
        available && AnnSummaryConsent.enabled(AppStores.notifySettings)
            && ChatSettings(AppStores.appSettings).authMode != ChatSettings.AUTH_API_KEY
    }

    /// 기존 사용자에게 한 번 물을 차례인가: 아직 안 물었고, ChatGPT로 로그인했고, 공지 알림이 켜져 있을 때.
    @MainActor static func shouldAsk(_ auth: AssistantAuth) -> Bool {
        available && AnnSummaryConsent.state(AppStores.notifySettings) == nil && !auth.trial && auth.usesNativeCodex
            && auth.account.kind == .chatgpt && SchedStores.settings.load().announcementAlerts
    }

    /// 묻는 창·첫 실행 안내·설정에 같이 쓰는 문구.
    static let QUESTION = "일정 공지를 AI로 요약할까요?"
    static let DESC = "시험·과제·보강·휴강처럼 일정이 있는 공지 알림을 일시·장소·범위·준비물·유의사항만 짧게 정리해 보여 드려요. "
        + AnnSummaryConsent.DISCLOSURE

    /// [budget]초 안에 요약을 받는다. 못 받으면 빈 결과(그 공지는 기기 안 요약).
    static func summarize(_ items: [AnnouncementItem], budget: TimeInterval) async -> [Int64: AnnSummary] {
        guard enabled, !items.isEmpty else { return [:] }
        guard budget >= 5 else {
            DiagLog.logger.notice("ann-summary: skipped, budget \(Int(budget))s")
            return [:]
        }
        #if YOUNGMIN_NATIVE_CODEX
        let (shared, trial, foreground) = await MainActor.run {
            (auth?.codex, auth?.trial ?? false, UIApplication.shared.applicationState != .background)
        }
        if trial { return [:] }
        let started = Date()
        if let shared {
            let running = await shared.isConnected
            if running || foreground {
                let r = await AnnouncementSummaryAI.summarize(shared, items, timeout: budget, exclusive: false)
                DiagLog.logger.notice("ann-summary: shared engine \(r.count)/\(items.count) in \(Int(Date().timeIntervalSince(started)))s")
                return r
            }
        }
        // 잠긴 폰이면 엔진이 Keychain 로그인을 못 읽고 바뀐 refresh token도 못 남긴다. 엔진 켜기까지 남은 시간이 짧아도 건너뛴다(다음 확인 때 다시).
        let protectedData = await MainActor.run { UIApplication.shared.isProtectedDataAvailable }
        guard protectedData, budget >= 10 else {
            DiagLog.logger.notice("ann-summary: own engine skipped, locked \(!protectedData), budget \(Int(budget))s")
            return [:]
        }
        // 엔진이 꺼져 있다: 요약만 쓰는 엔진을 켜고 끝나면 끈다. 끄는 데 쓸 1~2초를 남긴다.
        let own = CodexClient(transport: NativeCodexTransport())
        let r = await AnnouncementSummaryAI.summarize(own, items, timeout: max(1, budget - 2), exclusive: true)
        await own.shutdown()
        DiagLog.logger.notice("ann-summary: own engine \(r.count)/\(items.count) in \(Int(Date().timeIntervalSince(started)))s")
        return r
        #else
        return [:]
        #endif
    }
}

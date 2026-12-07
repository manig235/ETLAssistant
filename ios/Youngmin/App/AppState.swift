import ChatKit
import ETLKit
import NotifyKit
import SwiftUI

/// 앱 최상위 상태: 시작 화면 → 첫 실행 안내 또는 채팅. 비서 도구·승인 게이트를 끼우는 곳.
@MainActor
@Observable
final class AppState {
    enum Phase: Equatable { case splash, onboarding, chat }

    private(set) var phase: Phase = .splash
    let auth: AssistantAuth
    let toolbox: AssistantToolbox
    let approvals: WriteApprovalSource
    /// 채팅 화면 상태. 앱이 살아 있는 동안 하나.
    private(set) var chat: ChatController?
    /// 알림을 눌렀을 때 채팅 화면이 열 경로(nil이면 채팅 뿌리). 값이 바뀔 때마다 `openRequest`가 늘어난다.
    private(set) var openRoute: AppRoute?
    private(set) var openRequest = 0

    /// 알림 탭: 채팅 입력창을 채우고(보내지 않음) 채팅 뿌리 또는 지정한 화면으로 간다.
    /// 입력창을 채우면 대화를 보이고, 그 밖(내 일정·초안·학식 화면)은 홈/대화 중 보던 곳 위에 연다(`HomeLogic.destination`).
    /// [chat]이면 채울 글이 없어도 대화를 보인다("공유 → 영민이"로 파일만 받은 경우).
    func openFromNotification(prefill: String?, route: AppRoute?, chat: Bool = false) {
        let c = chatController()
        let filled = prefill.map { !$0.isEmpty } ?? false
        if filled, let prefill { c.input = prefill }
        if HomeLogic.destination(fresh: false, launcher: false, openChat: false, prefill: filled, share: chat) == .CHAT { c.showChat() }
        openRoute = route
        openRequest += 1
    }
    /// 답변 완료 알림: 그 대화를 열고 채팅 뿌리로 간다.
    func openChat(_ id: String) {
        let c = chatController()
        c.openConversation(id)
        c.showChat()
        openRoute = nil
        openRequest += 1
    }
    /// eTL 토큰 저장 여부(배너·온보딩 분기). 토큰을 바꾸는 화면은 `refreshTokenState()`를 부른다.
    private(set) var hasEtlToken: Bool

    /// - Parameters:
    ///   - toolbox: AssistantKit의 도구·지침. 기본은 도구 없음.
    ///   - approvals: AssistantKit의 쓰기 승인 게이트. 기본은 요청 없음.
    init(toolbox: AssistantToolbox = EmptyAssistantToolbox(), approvals: WriteApprovalSource = NoWriteApprovals()) {
        self.toolbox = toolbox
        self.approvals = approvals
        self.auth = AssistantAuth()
        self.hasEtlToken = AppStores.tokens.hasToken()
    }

    var onboardingCompleted: Bool {
        get { AppStores.onboarding.bool("completed", default: false) }
        set { AppStores.onboarding.set(newValue, for: "completed") }
    }

    func refreshTokenState() {
        hasEtlToken = AppStores.tokens.hasToken()
    }

    /// 첫 프레임 뒤 한 번: `OnboardingLogic.shouldSkip(completed, hasEtlToken)`이면 채팅, 아니면 안내.
    func leaveSplash() {
        guard phase == .splash else { return }
        refreshTokenState()
        withAnimation(.easeOut(duration: 0.25)) {
            phase = OnboardingLogic.shouldSkip(completed: onboardingCompleted, hasEtlToken: hasEtlToken) ? .chat : .onboarding
        }
        if phase == .chat { _ = chatController() }
    }

    /// 채팅 상태를 만들거나 돌려준다.
    func chatController() -> ChatController {
        if let chat { return chat }
        let c = ChatController(auth: auth, toolbox: toolbox, approvals: approvals)
        chat = c
        return c
    }

    /// 안내 완료(Android `OnboardingActivity.finish`): 추천 질문을 골랐으면 입력창에 채운 채 대화로(자동 전송 안 함), 아니면 홈으로.
    func finishOnboarding(prefill: String?, newChat: Bool = true) {
        onboardingCompleted = true
        refreshTokenState()
        let c = chatController()
        if newChat { c.newConversation() }
        if let prefill { c.input = prefill }
        switch HomeLogic.destination(fresh: true, launcher: false, openChat: false, prefill: prefill != nil, share: false) {
        case .CHAT: c.showChat()
        case .HOME: c.showHome()
        case .KEEP: break
        }
        withAnimation(.easeOut(duration: 0.25)) { phase = .chat }
    }

    /// 학교 바꾸기를 그 자리에서 마친 뒤(`SchoolSwitch.switchNow`): 지난 학교의 채팅 상태(대화 목록·홈·초안)를 버리고 첫 실행 안내로 간다.
    /// 인증(`auth`, ChatGPT 로그인·앱 안 Codex 엔진)은 그대로 둔다. 채팅 상태는 안내를 마칠 때 지운 저장소에서 새로 만든다.
    func restartAfterSchoolSwitch() {
        chat = nil
        openRoute = nil
        refreshTokenState()
        withAnimation(.easeOut(duration: 0.25)) { phase = .onboarding }
    }

    /// 설정의 "첫 실행 안내 다시 보기" 등에서 쓴다.
    func showOnboarding() {
        withAnimation(.easeOut(duration: 0.25)) { phase = .onboarding }
    }
}

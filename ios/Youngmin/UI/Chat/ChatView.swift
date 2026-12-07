import ChatKit
import ETLKit
import NotifyKit
import PhotosUI
import QuickLook
import SwiftUI

/// 채팅 화면(Kotlin `ChatRoot`/`ChatScreen`). NavigationStack 뿌리이고, 뿌리 자리에 홈(`HomeView`, 2026-12-01) 또는 대화를 보인다.
/// 앱을 열면 홈, 대화를 가리키는 진입(답변 완료 알림·입력창 채우기·공유)은 대화. 같은 화면 안이라 홈으로 가도 대화·초안·첨부·답변이 남는다.
/// 대화 구조: 상단바 → 칩 줄 → 배너 → 메시지 영역 → 활동 줄 → 보낼 첨부 줄 → 입력 바. 서랍은 전체를 덮는 커스텀 오버레이.
/// 가로 폭이 regular(iPad 전체 화면·넓은 Split View)이면 서랍 대신 대화 목록을 왼쪽에 붙이고(상단 메뉴 버튼으로 숨기기/보이기),
/// 본문은 가운데 읽기 좋은 폭으로 모은다. compact 폭(아이폰, iPad Slide Over·좁은 Split View)은 원래 오버레이 서랍 그대로다.
struct ChatView: View {
    @Bindable var controller: ChatController
    @Environment(AppState.self) private var app
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.displayScale) private var displayScale

    @State private var path: [AppRoute] = []
    @State private var drawerOpen = false
    @State private var showModelPicker = false
    @State private var showPendingNotices = false
    @State private var showPhotoPicker = false
    @State private var showFileImporter = false
    @State private var photoItems: [PhotosPickerItem] = []
    @State private var previewURL: URL?
    /// 등록 안 한 공지(시트·칩). 시트에서 고른 동작은 시트가 닫힌 뒤 처리한다.
    @State private var pendingNotices: [PendingNotice] = []
    @State private var pendingChoice: PendingNoticeChoice?
    @State private var showCamera = false
    @State private var handledOpenRequest = 0
    /// 이번 실행에 알림 권한 창을 띄웠으면 공지 시트를 자동으로 띄우지 않는다(다음 실행에).
    @State private var pendingAutoBlocked = false
    /// 첫 불러오기(알림 권한 창 뒤)를 마쳤는가. 그 전의 화면 복귀 이벤트로는 시트를 띄우지 않는다.
    @State private var pendingLoaded = false
    /// 받은 파일 정리 기간 묻기(`chat-cleanup-prompt`). "저장" 없이 닫으면 닫은 횟수를 센다.
    @State private var showCleanupPrompt = false
    @State private var cleanupSaved = false
    /// 기존 사용자에게 학식 알림 식당을 묻는 창(`MealPromptSheet`). 버튼 없이 닫으면 "나중에"로 친다.
    @State private var showMealPrompt = false
    @State private var mealDecided = false
    /// 기존 사용자에게 일정 공지 AI 요약을 한 번 묻는 창(2026-12-07). 두 버튼 모두 답으로 저장한다.
    @State private var showSummaryPrompt = false
    /// regular 폭에서 옆 대화 목록을 보이는가(창마다 기억).
    @SceneStorage("chat.sidebarVisible") private var sidebarVisible = true
    /// 입력 칸 포커스(키보드). 서랍·시트·다른 화면이 채팅을 가리거나 메시지 영역을 누르면 내린다.
    @FocusState private var inputFocused: Bool
    /// 홈의 "영민이에게 물어보기" 포커스.
    @FocusState private var homeFocused: Bool
    /// 홈이 읽어 둔 값과 입력 중인 글(홈과 대화를 오가도 남는다).
    @State private var home = HomeModel()

    /// 옆에 붙는 대화 목록을 쓰는 폭인가(regular). 아이폰은 항상 아니다.
    private var wide: Bool { sizeClass == .regular }

    var body: some View {
        // 옆 목록이 생기고 없어져도 NavigationStack이 같은 자리에 있어 열어 둔 화면(path)이 유지된다.
        HStack(spacing: 0) {
            if wide && sidebarVisible {
                ChatDrawer(controller: controller, isOpen: .constant(true), sidebar: true, navigate: { route in
                    // 옆 목록에서 고르면 지금 열린 화면을 바꾼다(쌓지 않음).
                    path = [route]
                }, showChat: { path = [] })
                .frame(width: YMLayout.sidebarWidth)
                .background(YMColor.background.ignoresSafeArea())
                .transition(.move(edge: .leading))
                Rectangle()
                    .fill(YMColor.line)
                    .frame(width: 1 / displayScale)
                    .ignoresSafeArea()
            }
            navigationStack
        }
        .animation(.easeOut(duration: 0.25), value: wide && sidebarVisible)
        .onChange(of: wide) { _, isWide in
            // 폭이 바뀌면(멀티태스킹 창 크기 변경) 열려 있던 오버레이 서랍을 닫는다.
            if isWide { drawerOpen = false }
        }
    }

    private var navigationStack: some View {
        NavigationStack(path: $path) {
            ChatDrawerContainer(isOpen: $drawerOpen, overlayEnabled: !wide, onDragOpen: { inputFocused = false; homeFocused = false }) {
                content
            } drawer: {
                ChatDrawer(controller: controller, isOpen: $drawerOpen) { route in
                    path.append(route)
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .onChange(of: app.openRequest) { _, _ in
                drawerOpen = false
                showPendingNotices = false
                handledOpenRequest = app.openRequest
                path = app.openRoute.map { [$0] } ?? []
            }
            .navigationDestination(for: AppRoute.self) { route in
                // 초안 창의 "✨ 비서가 공지 읽고 채우기": 새 대화를 열고 입력창만 채운다(보내지 않음, 2026-12-01).
                // 보던 대화의 입력창 글·첨부와 답하는 중인 답변은 그대로 남는다.
                route.destination.environment(\.schedOpenChat) { prefill in
                    controller.openNewConversation(prefill: prefill)
                    path = []
                }
            }
        }
        .sheet(isPresented: $showModelPicker) {
            ChatModelPicker(controller: controller)
        }
        .sheet(isPresented: $showCleanupPrompt, onDismiss: {
            if !cleanupSaved { FilesCleanupService.cleanup.markAsked() }
        }) {
            ChatCleanupPrompt {
                cleanupSaved = true
                showCleanupPrompt = false
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationCornerRadius(24)
        }
        .sheet(isPresented: $showMealPrompt, onDismiss: {
            if !mealDecided { MealSync.settings.snooze(nowMs: Date().epochMilli) }
        }) {
            MealPromptSheet {
                mealDecided = true
                showMealPrompt = false
            }
            .presentationDetents([.large])
            .presentationDragIndicator(.visible)
            .presentationCornerRadius(24)
        }
        .sheet(isPresented: $showPendingNotices, onDismiss: applyPendingChoice) {
            // Android 하단 시트처럼 내용만큼(반 화면)으로 열고, 공지가 많으면 끌어 올려 본다.
            PendingNoticesSheet(notices: $pendingNotices) { pendingChoice = $0 }
                .presentationDetents(pendingNotices.count <= 2 ? [.medium, .large] : [.large])
                .presentationDragIndicator(.visible)
                .presentationCornerRadius(24)
        }
        .onChange(of: pendingNotices.count) { _, n in controller.pendingNoticeCount = n }
        // 채팅을 가리는 것이 뜨면 키보드를 먼저 내린다. 포커스를 남겨 두면 키보드가 서랍·시트 위에 남거나
        // 시트를 닫을 때 SwiftUI가 포커스를 되살려 키보드가 다시 올라온다.
        .onChange(of: chatCovered) { _, covered in
            if covered {
                inputFocused = false
                homeFocused = false
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .pendingNoticesChanged)) { _ in
            // 대화 중에 갑자기 뜨지 않게 목록·칩만 바꾼다(자동 표시는 다음에 채팅을 열 때).
            if path.isEmpty, !showPendingNotices { loadPendingNotices(otherPrompt: true) }
        }
        .alert(controller.approval?.operation ?? "", isPresented: approvalBinding, presenting: controller.approval) { _ in
            Button("취소", role: .cancel) { controller.decideApproval(false) }
            Button("변경 승인") { controller.decideApproval(true) }
        } message: { req in
            Text(req.details + "\n\n이 변경을 적용할까요? 취소하면 변경하지 않아요.")
        }
        .alert(AnnouncementSummaryService.QUESTION, isPresented: $showSummaryPrompt) {
            Button("안 쓸래요", role: .cancel) { AnnSummaryConsent.set(AppStores.notifySettings, false) }
            Button("요약할게요") {
                AnnSummaryConsent.set(AppStores.notifySettings, true)
                ToastCenter.shared.show("일정 공지를 AI로 요약해요")
            }
        } message: {
            Text(AnnouncementSummaryService.DESC + " 설정 → 알림에서 언제든 바꿀 수 있어요.")
        }
        .quickLookPreview($previewURL)
        .task {
            // 앱이 꺼져 있을 때 알림을 눌렀으면 그 화면을 연다.
            if app.openRequest != handledOpenRequest {
                handledOpenRequest = app.openRequest
                path = app.openRoute.map { [$0] } ?? []
            }
            controller.attachApprovals()
            await controller.refreshEnvironment()
            // Android 13+처럼 채팅을 처음 열 때 한 번만 알림 권한을 묻는다(`chat-notify-permission`).
            var askedPermission = false
            if controller.notifyStatus == .notDetermined, !controller.demoMode, !StudyDataProfile.isDemo,
               !AppStores.ui.bool("notifyPermissionAsked", default: false) {
                AppStores.ui.set(true, for: "notifyPermissionAsked")
                askedPermission = true
                pendingAutoBlocked = true
                _ = await LocalNotifications.shared.requestAuthorization()
                await controller.refreshEnvironment()
            }
            ChatMathRender.warmUp()
            FilesCleanupService.runIfDue()
            // 받은 파일 정리 기간을 아직 고르지 않은 기존 사용자에게 한 번 묻는다(알림 권한 창을 띄운 실행에는 다음에).
            if !askedPermission, !controller.demoMode, !StudyDataProfile.isDemo, ChatCleanupPrompt.pending {
                pendingAutoBlocked = true
                showCleanupPrompt = true
            } else if !askedPermission, !controller.demoMode, !StudyDataProfile.isDemo, School.current.meal, MealPromptSheet.pending {
                // 학식 알림 식당 고르기(기존 사용자에게 한 번, "나중에"면 3일 뒤). 다른 자동 창과 같은 실행에는 띄우지 않는다.
                pendingAutoBlocked = true
                showMealPrompt = true
            } else if !askedPermission, !controller.demoMode, AnnouncementSummaryService.shouldAsk(app.auth) {
                // 일정 공지 AI 요약(기존 사용자에게 한 번, 2026-12-07). 다른 자동 창과 같은 실행에는 띄우지 않는다.
                pendingAutoBlocked = true
                showSummaryPrompt = true
            }
            // 채팅을 열 때 뜨는 창은 한 번에 하나: 알림 권한 창을 띄운 실행에는 공지 시트를 다음 기회로 미룬다.
            pendingLoaded = true
            loadPendingNotices(otherPrompt: askedPermission)
            if controller.models.isEmpty { await controller.loadModels() }
        }
        .task {
            // Moodle 학교: 채팅 화면(홈·대화)이 실제로 보이는 동안 20분마다 공지만 새로 받아 웹 세션을 이어 간다.
            // 서울대·백그라운드·설정 등 다른 화면이 위에 있을 때는 하지 않는다(Android: 채팅 액티비티 onResume~onPause만).
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                if Task.isCancelled { break }
                if scenePhase == .active && path.isEmpty { home.maybeRefreshNotices(HomeLogic.NOTICE_POLL_MS) }
            }
        }
        .onChange(of: scenePhase) { _, phase in
            // 채팅 화면이 안 보이면(앱이 뒤로 감) 끝난 답변을 기기 알림으로 알린다.
            controller.chatScreenVisible = phase != .background && path.isEmpty
            switch phase {
            case .active:
                // 다시 들어왔을 때 Moodle 학교 공지: 마지막으로 받은 지 5분이 지났으면 공지만.
                if path.isEmpty { home.maybeRefreshNotices(HomeLogic.NOTICE_RESUME_MS) }
                FilesCleanupService.runIfDue()
                controller.attachApprovals()
                Task { await controller.refreshEnvironment() }
                if path.isEmpty { loadPendingNotices(otherPrompt: false) }
            case .background:
                controller.detachApprovals()
            default:
                break
            }
        }
        .onChange(of: path) { _, newPath in
            controller.chatScreenVisible = scenePhase != .background && newPath.isEmpty
            // 화면을 떠나면(설정 등으로 push) 승인 창을 닫는다(Android onPause와 같음). 돌아오면 다시 붙인다.
            if newPath.isEmpty {
                // 설정 등에서 돌아왔을 때도 다시 들어온 것처럼 5분 기준으로 공지만.
                if scenePhase == .active { home.maybeRefreshNotices(HomeLogic.NOTICE_RESUME_MS) }
                controller.attachApprovals()
                Task { await controller.refreshEnvironment() }
                loadPendingNotices(otherPrompt: false)
            } else {
                controller.detachApprovals()
            }
        }
    }

    /// 서랍(compact)·시트·사진/파일/카메라 창·미리보기·다른 화면이 채팅 위에 떠 있는가.
    private var chatCovered: Bool {
        drawerOpen || showModelPicker || showPendingNotices || showCleanupPrompt || showMealPrompt || showSummaryPrompt || showPhotoPicker
            || showFileImporter || showCamera || previewURL != nil || !path.isEmpty
    }

    private var approvalBinding: Binding<Bool> {
        // 닫힘은 두 버튼으로만 일어난다(iOS 알림창은 바깥 탭으로 닫히지 않는다). 버튼 동작이 결정을 알린다.
        Binding(get: { controller.approval != nil }, set: { _ in })
    }

    /// 상단 메뉴 버튼: 아이폰은 서랍을 열고, regular 폭은 옆 목록을 숨기거나 보인다.
    private func openMenu() {
        if wide {
            sidebarVisible.toggle()
        } else {
            inputFocused = false
            homeFocused = false
            withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) { drawerOpen = true }
        }
    }

    private var menuSymbol: String { wide ? "sidebar.left" : "line.3.horizontal" }
    private var menuLabel: String { wide ? (sidebarVisible ? "대화 목록 숨기기" : "대화 목록 보기") : "대화 목록" }

    /// 뿌리 자리: 홈 또는 대화.
    @ViewBuilder
    private var content: some View {
        if controller.homeShown {
            HomeView(controller: controller, model: home, focused: $homeFocused, menuSymbol: menuSymbol, menuLabel: menuLabel,
                     onMenu: openMenu,
                     onChatList: {
                         // 홈의 "대화 목록 보기"는 넓은 화면에서 옆 목록을 숨기지 않고 보이게만 한다.
                         if wide { sidebarVisible = true } else { openMenu() }
                     },
                     onSettings: { path.append(.settings) },
                     navigate: { path.append($0) },
                     onPendingNotices: { showPendingNotices = true })
        } else {
            chatContent
        }
    }

    private var chatContent: some View {
        VStack(spacing: 0) {
            ChatTopBar(
                onMenu: openMenu,
                onNewChat: { controller.newConversation() },
                onSettings: { path.append(.settings) },
                menuSymbol: menuSymbol,
                menuLabel: menuLabel,
                onHome: {
                    inputFocused = false
                    controller.showHome()
                }
            )
            chipRow
                .ymReadableWidth(YMLayout.chatWidth)
            if let banner = controller.banner {
                ChatBanner(spec: banner, onTap: { handleBanner(banner) }, onDismiss: { controller.snoozeNotifyBanner() })
                    .ymReadableWidth(YMLayout.chatWidth)
            }
            if let other = controller.approvalElsewhere {
                // 다른 대화의 쓰기 확인: 누르면 그 대화로 옮겨 확인 창을 띄운다.
                ChatBanner(spec: BannerSpec(TurnLogic.APPROVAL_ELSEWHERE, .openChat), onTap: { controller.openConversation(other) }, onDismiss: {})
                    .ymReadableWidth(YMLayout.chatWidth)
            }
            Group {
                if controller.items.isEmpty {
                    ChatEmptyState(trial: controller.auth.trial) { q in controller.send(q) }
                } else {
                    ChatMessageList(controller: controller, onOpen: open, onLink: { openURL($0) })
                }
            }
            // 메시지 영역(빈 곳 포함)을 누르면 키보드를 내린다. 함께 인식되는 탭이라 버튼·첨부·링크·글 선택은 그대로 동작한다.
            .contentShape(Rectangle())
            .simultaneousGesture(TapGesture().onEnded { inputFocused = false })
            if let bar = controller.finishBar {
                ChatFinishBar(text: bar.text, onOpen: {
                    controller.finishBar = nil
                    controller.openConversation(bar.chatId)
                }, onDismiss: { controller.finishBar = nil })
                .ymReadableWidth(YMLayout.chatWidth)
                .task(id: bar.id) {
                    try? await Task.sleep(nanoseconds: 8_000_000_000)
                    if controller.finishBar?.id == bar.id { controller.finishBar = nil }
                }
            }
            if let activity = controller.activity {
                ChatActivityLine(text: activity)
                    .ymReadableWidth(YMLayout.chatWidth)
            }
            if !controller.pending.isEmpty || controller.importing > 0 {
                ChatPendingAttachments(controller: controller, onOpen: open)
                    .ymReadableWidth(YMLayout.chatWidth)
            }
            ChatInputBar(
                controller: controller,
                onPickPhotos: { showPhotoPicker = true },
                onPickFiles: { showFileImporter = true },
                onTakePhoto: ChatCameraPicker.isAvailable ? { showCamera = true } : nil,
                focused: $inputFocused
            )
            .ymReadableWidth(YMLayout.chatWidth)
        }
        .background(YMColor.background.ignoresSafeArea())
        .photosPicker(isPresented: $showPhotoPicker, selection: $photoItems,
                      maxSelectionCount: max(1, controller.remainingSlots), matching: .images)
        .onChange(of: photoItems) { _, items in
            guard !items.isEmpty else { return }
            photoItems = []
            Task { await controller.importPhotos(items) }
        }
        .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            controller.importFiles(result)
        }
        .fullScreenCover(isPresented: $showCamera) {
            ChatCameraPicker { controller.importCameraImage($0) }
                .ignoresSafeArea()
        }
    }

    /// 칩이 화면보다 길어지면(모델·등록할 공지·성적 파일) 가로로 밀어 본다.
    private var chipRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            chipRowContent
        }
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
    }

    private var chipRowContent: some View {
        HStack(spacing: 8) {
            // 체험 중에는 모델을 고를 일이 없다(답은 기기 안 예시).
            if !controller.auth.trial { ChatModelChip(label: controller.choiceLabel) { showModelPicker = true } }
            if controller.pendingNoticeCount > 0 {
                YMChip("등록할 공지 \(controller.pendingNoticeCount)개") { showPendingNotices = true }
                    .accessibilityLabel("등록 안 한 공지 \(controller.pendingNoticeCount)개 보기")
            }
            if controller.gradePendingCount > 0 {
                YMChip("내 점수 확인할 성적 파일 \(controller.gradePendingCount)개") { path.append(.scoreStatsResolve("first")) }
                    .accessibilityLabel("내 점수 확인할 성적 파일 \(controller.gradePendingCount)개 보기")
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }

    /// 등록 안 한 공지(받아 둔 것만, 네트워크 없음). 새 공지가 있을 때만 시트를 자동으로 연다(Kotlin `loadPendingNotices`).
    private func loadPendingNotices(otherPrompt: Bool) {
        // 내 점수를 못 찾은 성적 파일(받아 둔 것만, 네트워크 없음): 칩·서랍 점.
        controller.gradePendingCount = ScoreStatsModel.pendingCount()
        if controller.demoMode || !pendingLoaded { return }
        let (list, auto) = PendingNoticesLoader.load(otherPrompt: otherPrompt || pendingAutoBlocked || controller.approval != nil)
        pendingNotices = list
        controller.pendingNoticeCount = list.count
        if list.isEmpty { showPendingNotices = false } else if auto, path.isEmpty { showPendingNotices = true }
    }

    /// 시트가 닫힌 뒤: 초안 창을 열거나 입력창을 채운다(보내지 않음).
    private func applyPendingChoice() {
        guard let choice = pendingChoice else { return }
        pendingChoice = nil
        switch choice {
        case .open(let route): path.append(route)
        // 일정 등록을 비서에게 맡기기: 새 대화에 채운다(보내지 않음). 보던 대화의 초안·답변은 그대로.
        case .prefill(let text): controller.openNewConversation(prefill: text)
        }
    }

    private func handleBanner(_ banner: BannerSpec) {
        switch banner.action {
        case .settings: path.append(.settings)
        case .notifications:
            Task {
                if controller.notifyStatus == .notDetermined {
                    _ = await LocalNotifications.shared.requestAuthorization()
                    await controller.refreshEnvironment()
                } else if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                    openURL(url)
                }
            }
        case .retry: Task { await controller.refreshEnvironment() }
        case .openChat, .none: break
        }
    }

    /// 사진·파일 열기(Android 외부 뷰어 → iOS QuickLook).
    private func open(_ a: Attachment) {
        // 안드로이드처럼 사용자에게 보이는 폰 사본(파일 앱 영민이/etl)을 먼저 연다. 없으면 앱 작업 폴더 사본.
        let candidates = [ContainerPath.resolveFileURL(a.uri), a.path.flatMap(ContainerPath.resolve).map { URL(fileURLWithPath: $0) }].compactMap { $0 }
        guard let url = candidates.first else {
            ToastCenter.shared.show("파일이 정리되어 더는 없어요")
            return
        }
        previewURL = url
    }
}

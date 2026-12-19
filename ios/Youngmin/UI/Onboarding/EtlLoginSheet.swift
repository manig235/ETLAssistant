import ETLKit
import SwiftUI
import UIKit
import WebKit
import os

private let loginLog = Logger(subsystem: "io.github.manig235.youngmini", category: "etl-login")

/// "서울대 로그인으로 연결"의 결과(Kotlin `EtlLoginActivity.Outcome`): 연결됨(표시용 이름) / 붙여넣기로 하겠다 / 그냥 닫음.
enum EtlLoginOutcome: Equatable {
    case connected(name: String?)
    case paste
    case canceled
}

/// "서울대 로그인으로 연결"(Kotlin `onboarding/EtlLoginActivity`): 서울대 SSO 로그인 페이지를 앱 안 시트에 띄우고, 사용자가 **직접** 로그인해
/// eTL 화면에 돌아오면 그 세션으로 eTL 액세스 토큰 하나("영민이 (기기 모델)")를 만들어 확인·저장한다.
///
/// - 웹 화면은 `WKWebsiteDataStore.nonPersistent()`(메모리에만, 시트마다 새것)를 써서 이전 로그인이 없고 디스크에 남지 않는다.
///   끝날 때(성공·실패·취소·닫기)는 저장소의 모든 자료를 지우고 웹 화면을 버린다. 앱이 강제로 끝나도 남는 것이 없다.
/// - 비밀번호는 서울대 페이지에만 입력된다. 앱은 입력값을 읽지 않는다(스크립트 메시지 처리기·주입 스크립트 없음).
/// - 서울대(snu.ac.kr) https만 이 화면에서 열고, 그 밖의 https는 Safari로, 인증 앱 스킴(Pass-Ni 등)은 그 앱으로, 나머지는 막는다.
/// - 토큰은 메모리에만 두고 곧바로 `EtlTokenCheck.verifyAndSave`로 확인해 Keychain에 저장한다. 결과는 표시용 이름만 돌려준다.
/// - 로그에는 주소의 호스트·경로, 쿠키 이름, 결과 분류(`ok`, `http 403`)만 남긴다.
///
/// 고려대(Canvas, 디버그 빌드만, [School.cookieSession])도 이 시트를 쓴다: `mylms.korea.ac.kr/login`에서 시작해 korea.ac.kr https만 열고,
/// 로그인을 마친 Canvas 화면에 오면 그 호스트의 쿠키로 `users/self`(GET)를 확인한 뒤 **토큰을 만들지 않고** `Cookie` 헤더 값을 Keychain에 저장한다
/// ([KoreaCanvas]). 붙여넣기 길은 없다.
/// 서강대 eClass(ILOS, [IlosLogin])도 같다: `cyber.sogang.ac.kr` 로그인 화면에서 시작해 sogang.ac.kr https만 열고, eClass 메인에 오면 그 호스트 쿠키로
/// 메인 화면을 다시 읽어(GET, [IlosBackend]) 로그인을 확인한 뒤 `Cookie` 헤더 값을 저장한다. 서강대 두 호스트는 서버가 빼먹는 중간 인증서를
/// [IlosTrust]로 보충한다(웹 화면 쪽은 실기기 확인 전).
struct EtlLoginSheet: View {
    let onOutcome: (EtlLoginOutcome) -> Void

    @State private var controller = EtlLoginController()
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                Button { controller.cancel() } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(YMColor.label)
                        .frame(width: 48, height: 48)
                        .contentShape(Rectangle())
                }
                .buttonStyle(YMPressStyle())
                .accessibilityLabel("닫기")
                Text(controller.title)
                    .font(YMFont.headline1Bold)
                    .foregroundStyle(YMColor.label)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 8)
            .frame(height: 56)
            if controller.loading && controller.phase == .browsing {
                YMLinearProgress(value: min(max(controller.progress, 0.05), 1))
                    .padding(.horizontal, 16)
            } else {
                Color.clear.frame(height: 4)
            }
            Text(controller.hint)
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            ZStack {
                if let web = controller.webView {
                    EtlLoginWebView(webView: web)
                        .id(controller.generation)
                        .accessibilityIdentifier("etl-login-web")
                }
                switch controller.phase {
                case .browsing:
                    EmptyView()
                case .connecting:
                    overlay {
                        ProgressView().controlSize(.large)
                        Text("연결하는 중…")
                            .font(YMFont.headline2Bold)
                            .foregroundStyle(YMColor.label)
                            .padding(.top, 16)
                        Text(controller.korea ? "로그인을 확인하고 있어요" : "eTL에 영민이 토큰을 만들고 있어요")
                            .font(YMFont.body2Regular)
                            .foregroundStyle(YMColor.labelSecondary)
                            .multilineTextAlignment(.center)
                            .padding(.top, 6)
                    }
                case .error(let message, let suggestPaste):
                    overlay {
                        Text("연결하지 못했어요")
                            .font(YMFont.headline2Bold)
                            .foregroundStyle(YMColor.label)
                        Text(message)
                            .font(YMFont.body2Regular)
                            .foregroundStyle(YMColor.labelSecondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.top, 8)
                        VStack(spacing: 8) {
                            if controller.korea {
                                YMPrimaryButton("다시 로그인하기") { controller.retry() }
                            } else if suggestPaste {
                                YMPrimaryButton("직접 붙여넣기로 하기") { controller.choosePaste() }
                                YMOutlineButton("다시 로그인하기") { controller.retry() }
                            } else {
                                YMPrimaryButton("다시 로그인하기") { controller.retry() }
                                YMOutlineButton("직접 붙여넣기로 하기") { controller.choosePaste() }
                            }
                        }
                        .padding(.top, 20)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(YMColor.background.ignoresSafeArea())
        .toastOverlay()
        .interactiveDismissDisabled(controller.phase == .connecting)
        .alert(controller.dialog?.title ?? "", isPresented: Binding(get: { controller.dialog != nil }, set: { _ in }),
               presenting: controller.dialog) { d in
            if d.confirm {
                Button("취소", role: .cancel) { controller.answerDialog(false) }
                Button("확인") { controller.answerDialog(true) }
            } else {
                Button("확인") { controller.answerDialog(true) }
            }
        } message: { d in
            Text(d.message)
        }
        .onAppear {
            controller.onOutcome = { outcome in onOutcome(outcome) }
            controller.requestDismiss = { dismiss() }
            controller.start()
        }
        .onDisappear { controller.close() }
    }

    /// 로그인 화면을 덮는 판(아래 웹 화면이 눌리지 않게 막는다).
    private func overlay<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        ZStack {
            YMColor.background
            VStack(spacing: 0) { content() }
                .frame(maxWidth: 420)
                .padding(24)
                .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
                .padding(24)
        }
        .contentShape(Rectangle())
        .onTapGesture {}
    }
}

/// 컨트롤러가 가진 WKWebView를 그대로 붙인다. 다시 로그인할 때는 새 웹 화면이 생기고 `generation`이 바뀌어 새로 붙는다.
private struct EtlLoginWebView: UIViewRepresentable {
    let webView: WKWebView
    func makeUIView(context: Context) -> WKWebView { webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

/// 로그인 시트의 상태와 동작(Kotlin `EtlLoginActivity`의 연결 부분).
@MainActor
@Observable
final class EtlLoginController {
    enum Phase: Equatable {
        case browsing
        case connecting
        case error(message: String, suggestPaste: Bool)
    }

    /// 페이지가 띄운 alert/confirm(Safari처럼 페이지 호스트를 제목으로).
    struct Dialog: Identifiable {
        let id = UUID()
        let title: String
        let message: String
        let confirm: Bool
    }

    private(set) var phase: Phase = .browsing
    private(set) var progress: Double = 0
    private(set) var loading = true
    /// 새 웹 화면을 만들 때마다 늘린다(SwiftUI가 웹 화면을 새로 붙이게).
    private(set) var generation = 0
    private(set) var dialog: Dialog?

    /// 관찰한다: 처음 그릴 때는 nil이라 `generation`을 읽지 않으므로, 이것이 바뀌어야 웹 화면이 붙는다(빈 창 문제).
    private(set) var webView: WKWebView?
    @ObservationIgnored private var bridge: EtlLoginWebBridge?
    @ObservationIgnored private var progressWatch: NSKeyValueObservation?
    @ObservationIgnored private var dialogReply: (@MainActor (Bool) -> Void)?
    /// 세션 확인이 돌고 있다(같은 페이지 완료가 여러 번 와도 한 번만).
    @ObservationIgnored private var checking = false
    /// 이번 로그인으로 토큰 만들기를 이미 보냈다(자동으로 두 번 만들지 않는다).
    @ObservationIgnored private var issued = false
    @ObservationIgnored private var wiped = true
    /// 이 웹 화면에 한 번이라도 페이지가 열렸다(첫 페이지가 안 열렸을 때만 오류 판을 띄운다).
    @ObservationIgnored private var hasPage = false
    @ObservationIgnored private var delivered = false
    @ObservationIgnored var onOutcome: ((EtlLoginOutcome) -> Void)?
    @ObservationIgnored var requestDismiss: (() -> Void)?

    private let issuer = EtlTokenIssuer()
    /// 고려대(Canvas 세션 쿠키로 연결). 시트를 만들 때의 학교로 정한다.
    let korea = School.current.cookieSession
    /// 시트를 만들 때의 학교(쿠키 세션 학교의 로그인 규칙을 고른다).
    let school = School.current
    private var sogang: Bool { school == .sogang }

    static let HINT = "로그인하면 자동으로 연결돼요. 비밀번호는 서울대 페이지에만 입력되고 앱에 저장되지 않아요."
    /// "서울대 로그인으로 연결" 버튼 아래 안내(첫 실행 안내와 설정이 같이 쓴다, Kotlin `SNU_LOGIN_NOTE`).
    static let NOTE = "서울대 로그인 화면에서 로그인하면 영민이가 eTL 토큰을 만들어 저장해요. 비밀번호는 앱에 저장되지 않아요."
    private static let NO_APP = "인증 앱을 열지 못했어요. 앱이 설치돼 있는지 확인해 주세요"

    var title: String { korea ? "\(school.cookieSsoName) 로그인" : "서울대 로그인" }
    var hint: String {
        korea ? "로그인하면 자동으로 연결돼요. 비밀번호는 \(school.cookieSsoName) 페이지에만 입력되고 앱에 저장되지 않아요." : Self.HINT
    }

    /// 이 화면에서 열 학교 주소 규칙(서울대 snu.ac.kr, 고려대 korea.ac.kr, 서강대 sogang.ac.kr).
    private func navigation(_ raw: String) -> EtlLoginLogic.Nav {
        sogang ? IlosLogin.navigation(raw) : korea ? KoreaCanvas.navigation(raw) : EtlLoginLogic.navigation(raw)
    }

    // MARK: 시작·끝

    func start() {
        guard webView == nil, !delivered else { return }
        // 가상 eTL에서는 서울대 로그인 화면을 열지 않는다(버튼도 숨기지만 여기서도 막는다).
        if StudyDataProfile.isDemo {
            ToastCenter.shared.show("가상 eTL에서는 서울대 로그인으로 연결하지 않아요", long: true)
            deliver(.canceled)
            return
        }
        startFresh()
    }

    /// 빈 저장소(nonPersistent)의 새 웹 화면을 만들어 로그인 첫 페이지를 연다.
    private func startFresh() {
        wipe()
        discardWebView()
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        // 스크립트 메시지 처리기·주입 스크립트 없음(앱은 페이지 내용을 읽지 않는다).
        config.userContentController = WKUserContentController()
        config.defaultWebpagePreferences.allowsContentJavaScript = true // 서울대 SSO가 스크립트로 동작한다
        // window.open은 같은 화면에서 연다(새 창을 만들지 않음, `webView(_:createWebViewWith:…)`).
        config.preferences.javaScriptCanOpenWindowsAutomatically = true
        config.dataDetectorTypes = []
        let w = WKWebView(frame: .zero, configuration: config)
        w.allowsLinkPreview = false
        w.allowsBackForwardNavigationGestures = true
        let b = EtlLoginWebBridge(owner: self)
        w.navigationDelegate = b
        w.uiDelegate = b
        progressWatch = w.observe(\.estimatedProgress, options: [.new]) { [weak self] _, change in
            guard let value = change.newValue else { return }
            Task { @MainActor [weak self] in self?.progress = value }
        }
        bridge = b
        webView = w
        phase = .browsing
        checking = false
        issued = false
        wiped = false
        hasPage = false
        loading = true
        progress = 0
        generation += 1
        log("start")
        if let url = URL(string: sogang ? IlosLogin.START_URL : korea ? KoreaCanvas.START_URL : EtlLoginLogic.START_URL) {
            w.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData))
        }
    }

    func retry() {
        guard !delivered else { return }
        startFresh()
    }

    func cancel() { deliver(.canceled) }

    func choosePaste() { deliver(.paste) }

    /// 시트가 사라질 때(닫기 버튼, 아래로 쓸어 닫기, 화면 전환). 흔적을 지우고, 아직 결과를 안 줬으면 "닫음"으로 알린다.
    func close() {
        answerDialog(false)
        wipe()
        discardWebView()
        if !delivered {
            delivered = true
            onOutcome?(.canceled)
        }
    }

    private func deliver(_ outcome: EtlLoginOutcome) {
        guard !delivered else { return }
        delivered = true
        answerDialog(false)
        wipe()
        onOutcome?(outcome)
        requestDismiss?()
    }

    /// 로그인 흔적(쿠키, 웹 저장소, 캐시)을 지운다. 여러 번 불러도 된다.
    private func wipe() {
        guard !wiped else { return }
        wiped = true
        if let w = webView {
            w.stopLoading()
            w.configuration.websiteDataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {}
            // 로그인한 eTL 화면이 덮개 아래 남지 않게 비운다(대리자를 먼저 떼어 이동 규칙에 걸리지 않게).
            w.navigationDelegate = nil
            w.uiDelegate = nil
            w.loadHTMLString("", baseURL: nil)
        }
        log("wiped")
    }

    private func discardWebView() {
        progressWatch?.invalidate()
        progressWatch = nil
        if let w = webView {
            w.stopLoading()
            w.navigationDelegate = nil
            w.uiDelegate = nil
        }
        webView = nil
        bridge = nil
        loading = false
    }

    // MARK: 웹 화면 알림(EtlLoginWebBridge가 부른다)

    func isCurrent(_ w: WKWebView) -> Bool { w === webView && !wiped }

    /// 이동 규칙(Kotlin `shouldOverrideUrlLoading`).
    func policy(for action: WKNavigationAction, in w: WKWebView) -> WKNavigationActionPolicy {
        guard isCurrent(w), let url = action.request.url else { return .cancel }
        let raw = url.absoluteString
        let nav = navigation(raw)
        if let frame = action.targetFrame, !frame.isMainFrame {
            // 하위 프레임: https·빈 페이지만 그대로, 앱 호출은 사용자가 누른 경우만.
            if nav == .load || nav == .browser || raw.lowercased().hasPrefix("about:") { return .allow }
            if nav == .externalApp && action.navigationType == .linkActivated { openExternalApp(url) }
            return .cancel
        }
        switch nav {
        case .load:
            if action.targetFrame == nil {
                // 새 창(target=_blank)은 같은 화면에서 연다.
                w.load(action.request)
                return .cancel
            }
            return .allow
        case .browser:
            openBrowser(url)
        case .externalApp:
            openExternalApp(url)
        case .block:
            log("blocked: \(EtlLoginLogic.logUrl(raw))")
            ToastCenter.shared.show("이 화면에서는 열 수 없는 주소예요")
        }
        return .cancel
    }

    /// window.open: 새 창을 만들지 않고 같은 규칙으로 이 화면(또는 Safari·인증 앱)에서 연다.
    func openNewWindow(_ action: WKNavigationAction, in w: WKWebView) {
        guard isCurrent(w), let url = action.request.url, !url.absoluteString.isEmpty else { return }
        switch navigation(url.absoluteString) {
        case .load: w.load(action.request)
        case .browser: openBrowser(url)
        case .externalApp: openExternalApp(url)
        case .block:
            log("blocked: \(EtlLoginLogic.logUrl(url.absoluteString))")
            ToastCenter.shared.show("이 화면에서는 열 수 없는 주소예요")
        }
    }

    func responseAllowed(_ response: WKNavigationResponse, in w: WKWebView) -> Bool {
        guard isCurrent(w) else { return false }
        if response.canShowMIMEType { return true }
        if response.isForMainFrame { ToastCenter.shared.show("이 화면에서는 파일을 받을 수 없어요") }
        return false
    }

    func pageStarted(_ w: WKWebView) {
        guard isCurrent(w) else { return }
        loading = true
    }

    func pageCommitted(_ w: WKWebView) {
        guard isCurrent(w) else { return }
        hasPage = true
    }

    func pageFinished(_ w: WKWebView) {
        guard isCurrent(w) else { return }
        loading = false
        log("page: \(EtlLoginLogic.logUrl(w.url?.absoluteString))")
        maybeConnect(w)
    }

    /// 첫 화면부터 열리지 않았다(네트워크 등). 정책으로 멈춘 이동(-999, WebKit 102)은 오류가 아니다.
    func pageFailed(_ w: WKWebView, _ error: Error) {
        guard isCurrent(w) else { return }
        loading = false
        let e = error as NSError
        if e.domain == NSURLErrorDomain && e.code == NSURLErrorCancelled { return }
        if e.domain == "WebKitErrorDomain" && (e.code == 102 || e.code == 101) { return }
        log("page failed: \(e.domain) \(e.code)")
        if phase == .browsing, !issued, !hasPage {
            phase = .error(message: School.current.lms(EtlLoginLogic.issueErrorMessage(-1)), suggestPaste: false)
        }
    }

    func rendererGone(_ w: WKWebView) {
        guard w === webView else { return }
        log("renderer gone")
        // 이 웹 화면은 더 쓸 수 없다. 흔적을 지우고 닫는다(다시 누르면 새로 연다).
        ToastCenter.shared.show("로그인 화면이 멈췄어요. 다시 시도해 주세요")
        cancel()
    }

    func showDialog(title: String, message: String, confirm: Bool, reply: @escaping @MainActor (Bool) -> Void) {
        guard !wiped, dialog == nil else {
            reply(false)
            return
        }
        dialogReply = reply
        dialog = Dialog(title: title, message: String(message.prefix(1000)), confirm: confirm)
    }

    func answerDialog(_ ok: Bool) {
        let reply = dialogReply
        dialogReply = nil
        dialog = nil
        reply?(ok)
    }

    // MARK: 연결

    private func maybeConnect(_ w: WKWebView) {
        guard phase == .browsing, !checking, !issued else { return }
        if korea {
            let landed = sogang ? IlosLogin.isLanding(w.url?.absoluteString) : KoreaCanvas.isLoggedInCandidate(w.url?.absoluteString)
            guard landed else { return }
            checking = true
            let cookieStore = w.configuration.websiteDataStore.httpCookieStore
            Task { [weak self] in
                let cookies = await cookieStore.allCookies()
                await self?.connectWithSession(w, cookies)
            }
            return
        }
        guard EtlLoginLogic.isLoggedInCandidate(w.url?.absoluteString) else { return }
        checking = true
        let cookieStore = w.configuration.websiteDataStore.httpCookieStore
        Task { [weak self] in
            let cookies = await cookieStore.allCookies()
            guard let self else { return }
            guard self.isCurrent(w), !EtlLoginLogic.cookieHeader(cookies, for: EtlLoginLogic.SELF_URL).isEmpty else {
                self.checking = false
                return
            }
            let session = await self.issuer.checkSession(cookies: cookies)
            self.checking = false
            if let session {
                // 아직 로그인 중간 단계이거나 연결이 잠깐 안 됨: 조용히 다음 페이지를 기다린다.
                switch session {
                case .notLoggedIn(let code): self.log("session: http \(code)")
                case .failed: self.log("session: network")
                case .issued: self.log("session: ?")
                }
                return
            }
            guard self.phase == .browsing, !self.issued, self.isCurrent(w) else { return }
            self.issued = true
            self.phase = .connecting
            let header = EtlLoginLogic.cookieHeader(cookies, for: EtlLoginLogic.TOKENS_URL)
            self.log("session: ok, cookies=\(EtlLoginLogic.cookieNames(header).joined(separator: ",")), csrf=\(EtlLoginLogic.csrfToken(header) != nil)")
            let purpose = EtlLoginLogic.tokenPurpose(DeviceModel.identifier, fallback: UIDevice.current.model)
            let created = await self.issuer.create(cookies: cookies, purpose: purpose)
            // 세션은 더 쓰지 않는다. 성공·실패와 관계없이 바로 지운다.
            self.wipe()
            switch created {
            case .issued(let token, let route):
                self.log("token issue: ok (\(route))")
                switch await EtlTokenCheck.verifyAndSave(token, tokens: AppStores.tokens) {
                case .saved(let name):
                    self.log("token check: ok")
                    self.deliver(.connected(name: name))
                case .error(let message):
                    self.log("token check: error")
                    if !self.delivered { self.phase = .error(message: message, suggestPaste: false) }
                }
            case .failed(let code, let message, let suggestPaste, let route):
                self.log(code < 0 ? "token issue: network (\(route))" : "token issue: http \(code) (\(route))")
                if !self.delivered { self.phase = .error(message: message, suggestPaste: suggestPaste) }
            case .notLoggedIn:
                self.log("token issue: not logged in")
                if !self.delivered { self.phase = .error(message: EtlLoginLogic.issueErrorMessage(302), suggestPaste: false) }
            }
        }
    }

    /// 고려대·서강대: Canvas(서강대는 eClass) 호스트의 쿠키만 `Cookie` 헤더로 만들어 `users/self`(GET)로 확인하고, 맞으면 그 값을 Keychain에 저장한다(토큰은 만들지 않는다).
    /// 아직 로그인 중간이거나(세션 없음·401) 연결이 잠깐 안 되면 조용히 다음 페이지를 기다린다.
    private func connectWithSession(_ w: WKWebView, _ cookies: [HTTPCookie]) async {
        let header = EtlLoginLogic.cookieHeader(cookies, for: sogang ? IlosLogin.MAIN_URL : KoreaCanvas.SELF_URL)
        guard isCurrent(w), !header.isEmpty else {
            checking = false
            return
        }
        let me: JSONObject
        do {
            me = try await EtlClient(header, school: school).getObject("/api/v1/users/self")
        } catch {
            checking = false
            log("session: \((error as? EtlException)?.kind ?? "error")")
            return
        }
        checking = false
        guard phase == .browsing, !issued, isCurrent(w) else { return }
        issued = true
        log("session: ok, cookies=\(EtlLoginLogic.cookieNames(header).joined(separator: ","))")
        wipe() // 웹 세션은 더 쓰지 않는다(저장한 쿠키 값만 남는다)
        do {
            try AppStores.tokens.save(header)
            deliver(.connected(name: EtlTokenCheck.displayName(me.str("name") ?? me.str("short_name"))))
        } catch {
            if !delivered { phase = .error(message: (error as? EtlException)?.message ?? "로그인 정보를 저장하지 못했어요", suggestPaste: false) }
        }
    }

    // MARK: 다른 앱·브라우저

    /// 인증 앱(Pass-Ni 등)으로 넘긴다. `intent:`(안드로이드용 주소)면 대신 열 https 주소만 쓴다.
    private func openExternalApp(_ url: URL) {
        let raw = url.absoluteString
        log("external app: \(String((url.scheme ?? "?").prefix(30)))")
        if raw.lowercased().hasPrefix("intent:") {
            if let fallback = EtlLoginLogic.browserFallbackUrl(raw), let f = URL(string: fallback) {
                if navigation(fallback) == .load, let w = webView { w.load(URLRequest(url: f)) } else { openBrowser(f) }
            } else {
                ToastCenter.shared.show(Self.NO_APP)
            }
            return
        }
        UIApplication.shared.open(url, options: [:]) { ok in
            if !ok { ToastCenter.shared.show(EtlLoginController.NO_APP) }
        }
    }

    private func openBrowser(_ url: URL) {
        log("browser: \(EtlLoginLogic.logUrl(url.absoluteString))")
        UIApplication.shared.open(url, options: [:]) { ok in
            if !ok { ToastCenter.shared.show("링크를 열 앱이 없어요") }
        }
    }

    private func log(_ message: String) {
        loginLog.notice("[eTL 로그인] \(message, privacy: .public)")
    }
}

/// WKWebView 대리자. 모든 판단은 [EtlLoginController]가 한다(약한 참조).
/// 선택자를 직접 적어, SDK가 클로저 속성(@MainActor/@Sendable)을 바꿔도 WebKit이 이 메서드들을 그대로 부르게 한다.
@MainActor
final class EtlLoginWebBridge: NSObject, WKNavigationDelegate, WKUIDelegate {
    private weak var owner: EtlLoginController?

    init(owner: EtlLoginController) {
        self.owner = owner
        super.init()
    }

    @objc(webView:decidePolicyForNavigationAction:decisionHandler:)
    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping @MainActor @Sendable (WKNavigationActionPolicy) -> Void) {
        decisionHandler(owner?.policy(for: navigationAction, in: webView) ?? .cancel)
    }

    @objc(webView:decidePolicyForNavigationResponse:decisionHandler:)
    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping @MainActor @Sendable (WKNavigationResponsePolicy) -> Void) {
        decisionHandler(owner?.responseAllowed(navigationResponse, in: webView) == true ? .allow : .cancel)
    }

    @objc(webView:didStartProvisionalNavigation:)
    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        owner?.pageStarted(webView)
    }

    @objc(webView:didCommitNavigation:)
    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        owner?.pageCommitted(webView)
    }

    @objc(webView:didFinishNavigation:)
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        owner?.pageFinished(webView)
    }

    @objc(webView:didFailProvisionalNavigation:withError:)
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        owner?.pageFailed(webView, error)
    }

    @objc(webView:didFailNavigation:withError:)
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        owner?.pageFailed(webView, error)
    }

    /// 서강대 두 호스트만 서버가 빼먹는 중간 인증서를 보충한다([IlosTrust]). 다른 호스트·다른 인증은 기본 처리.
    @objc(webView:didReceiveAuthenticationChallenge:completionHandler:)
    func webView(_ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
                 completionHandler: @escaping @MainActor @Sendable (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let (disposition, credential) = IlosTrust.evaluate(challenge)
        completionHandler(disposition, credential)
    }

    @objc(webViewWebContentProcessDidTerminate:)
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        owner?.rendererGone(webView)
    }

    @objc(webView:createWebViewWithConfiguration:forNavigationAction:windowFeatures:)
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        owner?.openNewWindow(navigationAction, in: webView)
        return nil
    }

    @objc(webView:runJavaScriptAlertPanelWithMessage:initiatedByFrame:completionHandler:)
    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor @Sendable () -> Void) {
        guard let owner else {
            completionHandler()
            return
        }
        owner.showDialog(title: Self.title(frame, owner), message: message, confirm: false) { _ in completionHandler() }
    }

    @objc(webView:runJavaScriptConfirmPanelWithMessage:initiatedByFrame:completionHandler:)
    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor @Sendable (Bool) -> Void) {
        guard let owner else {
            completionHandler(false)
            return
        }
        owner.showDialog(title: Self.title(frame, owner), message: message, confirm: true) { ok in completionHandler(ok) }
    }

    private static func title(_ frame: WKFrameInfo, _ owner: EtlLoginController) -> String {
        frame.securityOrigin.host.isEmpty ? owner.title : frame.securityOrigin.host
    }
}

/// 기기 모델 식별자("iPhone17,1"). eTL 토큰 이름에만 쓴다(Android `Build.MODEL`과 같은 자리).
enum DeviceModel {
    static var identifier: String? {
        #if targetEnvironment(simulator)
        if let sim = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"], !sim.isEmpty { return sim }
        #endif
        var info = utsname()
        uname(&info)
        let id = withUnsafeBytes(of: &info.machine) { raw in
            String(decoding: raw.prefix { $0 != 0 }, as: UTF8.self)
        }
        return id.isEmpty ? nil : id
    }
}

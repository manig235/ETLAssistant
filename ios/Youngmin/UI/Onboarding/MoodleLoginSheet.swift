import ETLKit
import SwiftUI
import UIKit
import WebKit
import os

private let moodleLog = Logger(subsystem: "io.github.manig235.youngmini", category: "lms-login")

/// Moodle 학교(연세대 LearnUs·KAIST KLMS) 로그인으로 연결(Kotlin `onboarding/MoodleLoginActivity`):
/// 사이트 로그인 화면 → 학교 SSO(사용자가 **직접** 로그인) → 사이트 화면으로 가려는 순간 막고 `launch.php` →
/// `<스킴>://token=`을 가로채 서명을 확인 → `EtlTokenCheck.verifyAndSave`(site_info로 확인 후 그 학교 저장 키에 저장).
///
/// - 토큰 확인 뒤 그 사이트의 웹 세션 쿠키만 `MoodleNotices.saveSession`으로 Keychain에 저장한다(공지 게시판 읽기용, 약 3시간 유효).
///   공지를 보려고 다시 로그인할 때도 이 시트를 그대로 쓴다(토큰은 새로 받아 바꾼다).
/// - 웹 화면은 `WKWebsiteDataStore.nonPersistent()`(메모리에만, 시트마다 새것). 끝날 때(성공·실패·취소·닫기) 저장소를 지우고 웹 화면을 버린다.
/// - 토큰은 메모리에만, privatetoken은 버린다(`MoodleLogin.parseLaunch`). 로그에는 호스트·경로·분류만.
/// - 그 학교 도메인의 https만 열고(그 밖 https·http·file 등은 막음), 인증 앱 스킴은 그 앱으로 넘긴다. 스크립트 메시지 처리기·주입 스크립트 없음.
struct MoodleLoginSheet: View {
    let onOutcome: (EtlLoginOutcome) -> Void

    @State private var controller = MoodleLoginController()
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
                Text("\(School.current.moodle?.label ?? School.current.lmsName) 로그인")
                    .font(YMFont.headline1Bold)
                    .foregroundStyle(YMColor.label)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 8)
            .frame(height: 56)
            Text("로그인하면 자동으로 연결돼요. 비밀번호는 학교 페이지에만 입력되고 앱에 저장되지 않아요.")
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            ZStack {
                if let web = controller.webView {
                    MoodleLoginWebView(webView: web)
                        .id(controller.generation)
                        .accessibilityIdentifier("lms-login-web")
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
                    }
                case .error(let message):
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
                        YMPrimaryButton("다시 로그인하기") { controller.retry() }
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
            controller.onOutcome = { onOutcome($0) }
            controller.requestDismiss = { dismiss() }
            controller.start()
        }
        .onDisappear { controller.close() }
    }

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

/// 공개 설정 요청은 리다이렉트를 따라가지 않는다.
private final class MoodleNoFollow: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

private struct MoodleLoginWebView: UIViewRepresentable {
    let webView: WKWebView
    func makeUIView(context: Context) -> WKWebView { webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

@MainActor
@Observable
final class MoodleLoginController {
    enum Phase: Equatable {
        case browsing
        case connecting
        case error(String)
    }

    /// 페이지가 띄운 alert/confirm(페이지 호스트를 제목으로).
    struct Dialog: Identifiable {
        let id = UUID()
        let title: String
        let message: String
        let confirm: Bool
    }

    private(set) var phase: Phase = .browsing
    private(set) var generation = 0
    private(set) var dialog: Dialog?
    @ObservationIgnored private var dialogReply: (@MainActor (Bool) -> Void)?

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

    /// 관찰한다: 처음 그릴 때는 nil이라 `generation`을 읽지 않으므로, 이것이 바뀌어야 웹 화면이 붙는다(빈 창 문제).
    private(set) var webView: WKWebView?
    @ObservationIgnored private var bridge: MoodleLoginBridge?
    @ObservationIgnored private var site: MoodleLogin.Site?
    @ObservationIgnored private var scheme = MoodleLogin.DEFAULT_SCHEME
    @ObservationIgnored private var siteUrls: [String] = []
    @ObservationIgnored private var passport = ""
    @ObservationIgnored private var serviceIndex = 0
    /// 이번 로그인에서 학교 SSO 화면을 지나갔다(그 뒤 사이트 화면으로 가면 로그인을 마친 것으로 본다).
    @ObservationIgnored private var sawSso = false
    @ObservationIgnored private var launching = false
    @ObservationIgnored private var wiped = true
    @ObservationIgnored private var delivered = false
    @ObservationIgnored var onOutcome: ((EtlLoginOutcome) -> Void)?
    @ObservationIgnored var requestDismiss: (() -> Void)?

    func start() {
        guard webView == nil, !delivered else { return }
        guard !StudyDataProfile.isDemo, let s = School.current.moodle else {
            deliver(.canceled)
            return
        }
        site = s
        startFresh()
    }

    func retry() {
        guard !delivered else { return }
        startFresh()
    }

    func cancel() { deliver(.canceled) }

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

    private func startFresh() {
        guard let site else { return }
        wipe()
        discardWebView()
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController = WKUserContentController()
        config.defaultWebpagePreferences.allowsContentJavaScript = true // 학교 SSO가 스크립트로 동작한다
        config.preferences.javaScriptCanOpenWindowsAutomatically = true
        config.dataDetectorTypes = []
        let w = WKWebView(frame: .zero, configuration: config)
        w.allowsLinkPreview = false
        w.allowsBackForwardNavigationGestures = true
        let b = MoodleLoginBridge(owner: self)
        w.navigationDelegate = b
        w.uiDelegate = b
        bridge = b
        webView = w
        phase = .browsing
        passport = (0..<12).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
        serviceIndex = 0
        sawSso = false
        launching = false
        wiped = false
        generation += 1
        Task { [weak self] in
            let cfg = MoodleLogin.publicConfig(await Self.publicConfigBody(site) ?? "", site)
            guard let self, self.webView === w, !self.wiped else { return }
            self.scheme = cfg.scheme
            self.siteUrls = cfg.siteUrls
            self.log("start")
            if let url = URL(string: site.loginUrl) { w.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)) }
        }
    }

    /// 공개 설정(토큰 스킴·서명 확인용 사이트 주소). 실패하면 nil(기본값을 쓴다). 쿠키·토큰 없음, 리다이렉트 안 따라감.
    nonisolated private static func publicConfigBody(_ site: MoodleLogin.Site) async -> String? {
        guard let u = URL(string: site.publicConfigUrl) else { return nil }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        r.httpMethod = "POST"
        r.httpShouldHandleCookies = false
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(MoodleLogin.PUBLIC_CONFIG_BODY.utf8)
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieStorage = nil
        c.urlCache = nil
        let session = URLSession(configuration: c, delegate: MoodleNoFollow(), delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        guard let (data, resp) = try? await session.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200, data.count <= 256 * 1024 else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    /// 로그인 흔적(쿠키, 웹 저장소, 캐시)을 지운다. 여러 번 불러도 된다.
    private func wipe() {
        guard !wiped else { return }
        wiped = true
        if let w = webView {
            w.stopLoading()
            w.configuration.websiteDataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {}
            w.navigationDelegate = nil
            w.uiDelegate = nil
            w.loadHTMLString("", baseURL: nil)
        }
        log("wiped")
    }

    private func discardWebView() {
        if let w = webView {
            w.stopLoading()
            w.navigationDelegate = nil
            w.uiDelegate = nil
        }
        webView = nil
        bridge = nil
    }

    // MARK: 웹 화면 알림

    func isCurrent(_ w: WKWebView) -> Bool { w === webView && !wiped }

    func policy(for action: WKNavigationAction, in w: WKWebView) -> WKNavigationActionPolicy {
        guard isCurrent(w), let site, let url = action.request.url else { return .cancel }
        let raw = url.absoluteString
        let nav = MoodleLogin.navigation(raw, site)
        if nav == .token {
            onToken(raw, w)
            return .cancel
        }
        if let frame = action.targetFrame, !frame.isMainFrame {
            if nav == .load || raw.lowercased().hasPrefix("about:") { return .allow }
            if nav == .externalApp && action.navigationType == .linkActivated { openExternalApp(url) }
            return .cancel
        }
        switch nav {
        case .load:
            if site.isSso(url.host) { sawSso = true }
            if maybeLaunch(raw) { return .cancel }
            if action.targetFrame == nil {
                w.load(action.request) // 새 창은 같은 화면에서
                return .cancel
            }
            return .allow
        case .externalApp:
            openExternalApp(url)
        case .block, .token:
            log("blocked: \(MoodleLogin.logUrl(raw, hostOnly: true))")
            ToastCenter.shared.show("이 화면에서는 열 수 없는 주소예요")
        }
        return .cancel
    }

    func responseAllowed(_ response: WKNavigationResponse, in w: WKWebView) -> Bool {
        guard isCurrent(w) else { return false }
        if response.canShowMIMEType { return true }
        if response.isForMainFrame { ToastCenter.shared.show("이 화면에서는 파일을 받을 수 없어요") }
        return false
    }

    func pageStarted(_ w: WKWebView) {
        guard isCurrent(w), let site, let url = w.url, url.scheme == "https" else { return }
        if site.isSso(url.host) { sawSso = true }
    }

    func pageFinished(_ w: WKWebView) {
        guard isCurrent(w), phase == .browsing, let site, let raw = w.url?.absoluteString, !raw.hasPrefix("about:") else { return }
        if MoodleLogin.navigation(raw, site) == .token { onToken(raw, w); return }
        log("page: \(MoodleLogin.logUrl(raw))")
        // launch.php는 성공하면 스킴 주소로 넘어가 페이지가 끝나지 않는다. 여기 오면 오류 화면이다.
        if launching && MoodleLogin.isLaunchPage(raw, site) {
            if serviceIndex + 1 < MoodleLogin.SERVICES.count {
                serviceIndex += 1
                launch()
            } else {
                log("launch: failed")
                fail("\(School.current.lmsName)가 앱 로그인을 받아 주지 않았어요. 잠시 뒤 다시 시도해 주세요")
            }
        } else {
            _ = maybeLaunch(raw) // 이동을 못 막고 사이트 화면이 떴으면 그래도 연다
        }
    }

    func pageFailed(_ w: WKWebView, _ error: Error) {
        guard isCurrent(w) else { return }
        let e = error as NSError
        if e.domain == NSURLErrorDomain && e.code == NSURLErrorCancelled { return }
        if e.domain == "WebKitErrorDomain" && (e.code == 102 || e.code == 101) { return }
        log("page failed: \(e.domain) \(e.code)")
    }

    func rendererGone(_ w: WKWebView) {
        guard w === webView else { return }
        ToastCenter.shared.show("로그인 화면이 멈췄어요. 다시 시도해 주세요")
        cancel()
    }

    // MARK: 연결

    /// 학교 SSO를 지나 사이트 화면으로 왔으면 launch.php를 연다. 열었으면 true(원래 이동은 막는다).
    private func maybeLaunch(_ raw: String) -> Bool {
        guard let site, !launching, phase == .browsing, sawSso, MoodleLogin.isLanding(raw, site) else { return false }
        log("landing: \(MoodleLogin.logUrl(raw)) -> launch.php")
        launching = true
        launch()
        return true
    }

    private func launch() {
        guard let site, let w = webView else { return }
        log("launch service=\(MoodleLogin.SERVICES[serviceIndex])")
        if let u = URL(string: MoodleLogin.launchUrl(site, service: MoodleLogin.SERVICES[serviceIndex], passport: passport, scheme: scheme)) {
            w.load(URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData))
        }
    }

    private func onToken(_ url: String, _ w: WKWebView) {
        guard phase == .browsing, !wiped, let site else { return }
        let r = MoodleLogin.parseLaunch(url, passport: passport, siteUrls: siteUrls.isEmpty ? [site.base] : siteUrls)
        guard case .ok(let token, _, _) = r else {
            log("token: \(r)")
            fail("로그인 확인에 실패했어요. 다시 로그인해 주세요")
            return
        }
        log("token: ok, \(r)")
        phase = .connecting
        let cookieStore = w.configuration.websiteDataStore.httpCookieStore
        Task { [weak self] in
            // 공지 게시판은 웹 화면뿐이라 그 사이트의 웹 세션 쿠키만 지우기 전에 메모리로 잡아 두고, 토큰 확인이 끝나면 Keychain에 저장한다.
            let cookie = EtlLoginLogic.cookieHeader(await cookieStore.allCookies(), for: site.base + "/")
            guard let self else { return }
            self.wipe() // 웹 세션은 더 쓰지 않는다
            switch await EtlTokenCheck.verifyAndSave(token, tokens: AppStores.tokens) {
            case .saved(let name):
                MoodleNotices.saveSession(site, cookie)
                self.log("token check: ok, web session \(cookie.isEmpty ? "없음" : "저장")")
                self.deliver(.connected(name: name))
            case .error(let message):
                self.log("token check: error")
                if !self.delivered { self.phase = .error(message) }
            }
        }
    }

    private func fail(_ message: String) {
        wipe()
        phase = .error(message)
    }

    private func openExternalApp(_ url: URL) {
        log("external app: \(String((url.scheme ?? "?").prefix(30)))")
        UIApplication.shared.open(url, options: [:]) { ok in
            if !ok { ToastCenter.shared.show("인증 앱을 열지 못했어요") }
        }
    }

    private func log(_ message: String) {
        moodleLog.notice("[LMS 로그인] \(message, privacy: .public)")
    }
}

/// WKWebView 대리자. 모든 판단은 [MoodleLoginController]가 한다(약한 참조).
@MainActor
final class MoodleLoginBridge: NSObject, WKNavigationDelegate, WKUIDelegate {
    private weak var owner: MoodleLoginController?

    init(owner: MoodleLoginController) {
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

    @objc(webViewWebContentProcessDidTerminate:)
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        owner?.rendererGone(webView)
    }

    @objc(webView:createWebViewWithConfiguration:forNavigationAction:windowFeatures:)
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let url = navigationAction.request.url, owner?.isCurrent(webView) == true {
            webView.load(URLRequest(url: url)) // 새 창은 같은 화면에서(이동 규칙은 위 정책이 다시 본다)
        }
        return nil
    }

    @objc(webView:runJavaScriptAlertPanelWithMessage:initiatedByFrame:completionHandler:)
    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor @Sendable () -> Void) {
        guard let owner else { completionHandler(); return }
        owner.showDialog(title: Self.title(frame), message: message, confirm: false) { _ in completionHandler() }
    }

    @objc(webView:runJavaScriptConfirmPanelWithMessage:initiatedByFrame:completionHandler:)
    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor @Sendable (Bool) -> Void) {
        guard let owner else { completionHandler(false); return }
        owner.showDialog(title: Self.title(frame), message: message, confirm: true) { ok in completionHandler(ok) }
    }

    private static func title(_ frame: WKFrameInfo) -> String {
        frame.securityOrigin.host.isEmpty ? "학교 로그인" : frame.securityOrigin.host
    }
}

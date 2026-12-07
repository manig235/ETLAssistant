import ETLKit
import QuickLook
import SwiftUI
import UIKit
import WebKit
import os

private let browserLog = Logger(subsystem: "io.github.manig235.youngmini", category: "school-browser")

/// Moodle 학교(연세대 LearnUs·KAIST KLMS) 사이트 주소를 여는 앱 안 브라우저(2026-12-06).
/// Safari로 열면 다시 로그인해야 하고 로그인 뒤 첫 화면으로 가 버려서(연세대 학생 제보), 로그인 때 저장한 웹 세션 쿠키를 넣어 앱 안에서 연다.
/// 공식 LearnUs 앱은 페이지로 바로 가는 링크가 없어 쓰지 않는다. 서울대 eTL·가상 eTL은 원래대로다(규칙은 ETLKit `MoodleBrowse`).
///
/// - 웹 화면은 `WKWebsiteDataStore.nonPersistent()`(메모리에만, 열 때마다 새것)에 저장한 쿠키를 그 사이트 호스트 전용으로 넣고 연다. 닫으면 지우고 버린다.
/// - 세션이 끝나 로그인 화면으로 가면 그 자리에서 로그인하고, 사이트로 돌아오면 쿠키를 `MoodleLoginSheet`처럼 읽어 다시 저장한 뒤 원래 주소로 한 번 간다.
///   REST 토큰은 건드리지 않는다.
/// - 사이트·학교 SSO 호스트의 https만 안에서, 그 밖의 https는 Safari로, 인증 앱 스킴은 그 앱으로, 나머지는 막는다.
/// - 사이트 첨부는 파일 앱 영민이 폴더(`EtlDownloads.userDirectory`)에 받아 Quick Look으로 연다.
/// - 로그에는 호스트·경로만(쿠키·쿼리 없음).
@MainActor
enum SchoolBrowser {
    /// 지금 학교 사이트 주소면 앱 안 브라우저로 열고 true. 서울대·가상 eTL·다른 주소는 false(부른 쪽이 원래대로 연다).
    @discardableResult
    static func open(_ url: URL) -> Bool {
        guard let site = MoodleNotices.site(), MoodleBrowse.opens(url.absoluteString, site) else { return false }
        present(site, url, tries: 20)
        return true
    }

    /// 꺼진 앱을 알림으로 열면 화면이 붙기 전에 불릴 수 있어 잠깐(최대 약 3초) 기다렸다 띄운다. 끝내 화면이 없으면 Safari로(2026-12-08).
    private static func present(_ site: MoodleLogin.Site, _ url: URL, tries: Int) {
        guard case let (_, top)? = YMShareSheet.topViewController(), top.view.window != nil else {
            if tries > 0 {
                Task { @MainActor in
                    try? await Task.sleep(for: .milliseconds(150))
                    present(site, url, tries: tries - 1)
                }
            } else { UIApplication.shared.open(url) }
            return
        }
        let controller = SchoolBrowserController(site: site, target: url)
        let host = SchoolBrowserHost(rootView: SchoolBrowserSheet(controller: controller))
        controller.requestDismiss = { [weak host] in host?.dismiss(animated: true) }
        top.present(host, animated: true)
        return true
    }
}

/// 닫힐 때(닫기·아래로 쓸기) 웹 저장소를 지운다. Quick Look이 위에 뜰 때는 닫힌 것이 아니다.
final class SchoolBrowserHost: UIHostingController<SchoolBrowserSheet> {
    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if isBeingDismissed || presentingViewController == nil || presentingViewController?.isBeingDismissed == true {
            rootView.controller.close()
        }
    }
}

struct SchoolBrowserSheet: View {
    @Bindable var controller: SchoolBrowserController
    @State private var appearance = AppAppearanceStore.shared

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                barButton("xmark", "닫기") { controller.requestDismiss?() }
                Text(controller.title)
                    .font(YMFont.headline1Bold)
                    .foregroundStyle(YMColor.label)
                    .lineLimit(1)
                Spacer(minLength: 0)
                barButton("safari", "Safari로 열기") { controller.openInSafari() }
            }
            .padding(.horizontal, 8)
            .frame(height: 56)
            ProgressView(value: controller.progress)
                .progressViewStyle(.linear)
                .opacity(controller.loading ? 1 : 0)
                .accessibilityHidden(!controller.loading)
            ZStack {
                if let web = controller.webView {
                    SchoolBrowserWebView(webView: web)
                        .accessibilityIdentifier("school-browser-web")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            Divider()
            HStack {
                barButton("chevron.backward", "뒤로", enabled: controller.canGoBack) { controller.webView?.goBack() }
                Spacer()
                barButton("chevron.forward", "앞으로", enabled: controller.canGoForward) { controller.webView?.goForward() }
                Spacer()
                barButton(controller.loading ? "xmark" : "arrow.clockwise", controller.loading ? "그만 불러오기" : "새로고침") {
                    controller.reloadOrStop()
                }
            }
            .padding(.horizontal, 24)
            .frame(height: 48)
        }
        .background(YMColor.background.ignoresSafeArea())
        .toastOverlay()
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
        .quickLookPreview($controller.previewURL)
        .preferredColorScheme(appearance.mode.colorScheme)
        .tint(YMColor.brandPrimary)
        .onAppear { controller.start() }
    }

    private func barButton(_ symbol: String, _ label: String, enabled: Bool = true, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(enabled ? YMColor.label : YMColor.labelTertiary)
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(YMPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

private struct SchoolBrowserWebView: UIViewRepresentable {
    let webView: WKWebView
    func makeUIView(context: Context) -> WKWebView { webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

@MainActor
@Observable
final class SchoolBrowserController {
    /// 관찰한다: 처음 그릴 때는 nil이라, 이것이 바뀌어야 웹 화면이 붙는다(`MoodleLoginController`와 같은 이유).
    private(set) var webView: WKWebView?
    private(set) var title: String
    private(set) var progress = 0.0
    private(set) var loading = false
    private(set) var canGoBack = false
    private(set) var canGoForward = false
    private(set) var dialog: MoodleLoginController.Dialog?
    var previewURL: URL?

    @ObservationIgnored let site: MoodleLogin.Site
    @ObservationIgnored let target: URL
    @ObservationIgnored private var relogin: MoodleBrowse.Relogin
    @ObservationIgnored private var dialogReply: (@MainActor (Bool) -> Void)?
    @ObservationIgnored private var bridge: SchoolBrowserBridge?
    @ObservationIgnored private var observations: [NSKeyValueObservation] = []
    /// 받는 중인 첨부와 저장할 곳(끝나지 않고 닫히면 지운다).
    @ObservationIgnored private var downloads: [ObjectIdentifier: (WKDownload, URL?)] = [:]
    @ObservationIgnored private var closed = false
    @ObservationIgnored var requestDismiss: (() -> Void)?

    init(site: MoodleLogin.Site, target: URL) {
        self.site = site
        self.target = target
        self.title = site.lmsName
        self.relogin = MoodleBrowse.Relogin(target: target.absoluteString)
    }

    func start() {
        guard webView == nil, !closed else { return }
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController = WKUserContentController()
        config.defaultWebpagePreferences.allowsContentJavaScript = true // 학교 사이트·SSO가 스크립트로 동작한다
        config.preferences.javaScriptCanOpenWindowsAutomatically = true
        config.dataDetectorTypes = []
        let w = WKWebView(frame: .zero, configuration: config)
        w.allowsLinkPreview = false
        w.allowsBackForwardNavigationGestures = true
        let b = SchoolBrowserBridge(owner: self)
        w.navigationDelegate = b
        w.uiDelegate = b
        bridge = b
        observations = [
            w.observe(\.estimatedProgress) { [weak self] _, _ in MainActor.assumeIsolated { self?.sync() } },
            w.observe(\.isLoading) { [weak self] _, _ in MainActor.assumeIsolated { self?.sync() } },
            w.observe(\.canGoBack) { [weak self] _, _ in MainActor.assumeIsolated { self?.sync() } },
            w.observe(\.canGoForward) { [weak self] _, _ in MainActor.assumeIsolated { self?.sync() } },
            w.observe(\.title) { [weak self] _, _ in MainActor.assumeIsolated { self?.sync() } },
        ]
        webView = w
        let cookies = MoodleBrowse.cookies(MoodleNotices.sessionSlot(site).load(), site)
        Task { [weak self] in
            for c in cookies { await w.configuration.websiteDataStore.httpCookieStore.setCookie(c) }
            guard let self, self.webView === w, !self.closed else { return }
            self.log("open: \(MoodleLogin.logUrl(self.target.absoluteString)), web session \(cookies.isEmpty ? "없음" : "있음")")
            w.load(URLRequest(url: self.target))
        }
    }

    private func sync() {
        guard let w = webView else { return }
        progress = w.estimatedProgress
        loading = w.isLoading
        canGoBack = w.canGoBack
        canGoForward = w.canGoForward
        title = w.title.flatMap { $0.isEmpty ? nil : $0 } ?? site.lmsName
    }

    func reloadOrStop() {
        guard let w = webView else { return }
        if w.isLoading {
            w.stopLoading()
        } else if w.url == nil {
            w.load(URLRequest(url: target)) // 처음 열기가 실패했으면 reload할 페이지가 없다
        } else {
            w.reload()
        }
    }

    func openInSafari() {
        let url = webView?.url.flatMap { $0.scheme == "https" ? $0 : nil } ?? target
        UIApplication.shared.open(url) // SwiftUI openURL은 이 브라우저로 다시 오므로 쓰지 않는다
    }

    /// 닫혔다: 받는 중인 첨부를 멈추고 웹 저장소(쿠키 포함)를 지운 뒤 웹 화면을 버린다.
    func close() {
        guard !closed else { return }
        closed = true
        answerDialog(false)
        for (d, file) in downloads.values {
            d.cancel { _ in }
            if let file { try? FileManager.default.removeItem(at: file) }
        }
        downloads = [:]
        observations = []
        if let w = webView {
            w.stopLoading()
            w.configuration.websiteDataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {}
            w.navigationDelegate = nil
            w.uiDelegate = nil
        }
        webView = nil
        bridge = nil
        log("closed")
    }

    // MARK: 페이지 대화상자

    func showDialog(title: String, message: String, confirm: Bool, reply: @escaping @MainActor (Bool) -> Void) {
        guard !closed, dialog == nil else {
            reply(false)
            return
        }
        dialogReply = reply
        dialog = MoodleLoginController.Dialog(title: title, message: String(message.prefix(1000)), confirm: confirm)
    }

    func answerDialog(_ ok: Bool) {
        let reply = dialogReply
        dialogReply = nil
        dialog = nil
        reply?(ok)
    }

    // MARK: 웹 화면 알림

    func isCurrent(_ w: WKWebView) -> Bool { w === webView && !closed }

    func policy(for action: WKNavigationAction, in w: WKWebView) -> WKNavigationActionPolicy {
        guard isCurrent(w), let url = action.request.url else { return .cancel }
        let raw = url.absoluteString
        let nav = MoodleBrowse.navigation(raw, site)
        if let frame = action.targetFrame, !frame.isMainFrame {
            // 페이지 안 틀(동영상·문서 보기)은 https면 그대로 둔다. 쿠키는 사이트 호스트 전용이라 다른 호스트로 가지 않는다.
            return url.scheme?.lowercased() == "https" || raw.lowercased().hasPrefix("about:") ? .allow : .cancel
        }
        switch nav {
        case .load:
            if action.shouldPerformDownload && MoodleBrowse.opens(raw, site) { return .download }
            if action.targetFrame == nil {
                w.load(action.request) // 새 창은 같은 화면에서
                return .cancel
            }
            return .allow
        case .safari:
            // 페이지가 스스로 다른 사이트로 보내는 것은 따르지 않고, 누른 링크·새 창만 Safari로 연다.
            if action.navigationType == .linkActivated || action.targetFrame == nil { openOutside(url) } else { blocked(raw) }
        case .externalApp:
            openExternalApp(url)
        case .block:
            blocked(raw)
        }
        return .cancel
    }

    func responsePolicy(_ response: WKNavigationResponse, in w: WKWebView) -> WKNavigationResponsePolicy {
        guard isCurrent(w) else { return .cancel }
        let disposition = (response.response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Disposition") ?? ""
        if response.canShowMIMEType && !disposition.lowercased().hasPrefix("attachment") { return .allow }
        guard response.isForMainFrame else { return .cancel }
        if MoodleBrowse.opens(response.response.url?.absoluteString, site) { return .download }
        ToastCenter.shared.show("이 화면에서는 파일을 받을 수 없어요")
        return .cancel
    }

    /// 새 창 요청: 사이트 안이면 같은 화면에서, 밖의 https면 Safari로(이동 규칙은 [policy]가 다시 본다).
    func openWindow(_ url: URL, in w: WKWebView) {
        guard isCurrent(w) else { return }
        if MoodleBrowse.navigation(url.absoluteString, site) == .safari { openOutside(url) } else { w.load(URLRequest(url: url)) }
    }

    func pageFinished(_ w: WKWebView) {
        guard isCurrent(w), let raw = w.url?.absoluteString else { return }
        log("page: \(MoodleLogin.logUrl(raw))")
        guard case .loggedIn(let goTo) = relogin.pageFinished(raw, site) else { return }
        // 그 자리에서 다시 로그인했다: 로그인 시트처럼 그 사이트 쿠키만 읽어 웹 세션을 새로 저장한다(홈의 "다시 로그인" 표시가 내려간다).
        let store = w.configuration.websiteDataStore.httpCookieStore
        let site = self.site
        Task { [weak self] in
            let cookie = EtlLoginLogic.cookieHeader(await store.allCookies(), for: site.base + "/")
            if !cookie.isEmpty {
                MoodleNotices.saveSession(site, cookie)
                NotificationCenter.default.post(name: .pendingNoticesChanged, object: nil)
            }
            self?.log("relogin: web session \(cookie.isEmpty ? "없음" : "저장")")
        }
        if let goTo, let u = URL(string: goTo) {
            log("relogin: back to \(MoodleLogin.logUrl(goTo))")
            w.load(URLRequest(url: u))
        }
    }

    func pageFailed(_ w: WKWebView, _ error: Error) {
        guard isCurrent(w) else { return }
        let e = error as NSError
        if e.domain == NSURLErrorDomain && e.code == NSURLErrorCancelled { return }
        if e.domain == "WebKitErrorDomain" && (e.code == 102 || e.code == 101) { return } // 받기로 바뀜·막은 이동
        log("page failed: \(e.domain) \(e.code)")
        if e.domain == NSURLErrorDomain { ToastCenter.shared.show("페이지를 열지 못했어요. 연결을 확인하고 새로고침해 주세요") }
    }

    func rendererGone(_ w: WKWebView) {
        guard isCurrent(w) else { return }
        w.reload()
    }

    // MARK: 첨부 받기

    func downloadStarted(_ d: WKDownload, delegate: WKDownloadDelegate) {
        guard !closed else { d.cancel { _ in }; return }
        d.delegate = delegate
        downloads[ObjectIdentifier(d)] = (d, nil)
    }

    func destination(_ d: WKDownload, _ response: URLResponse, _ suggested: String) -> URL? {
        guard !closed, downloads[ObjectIdentifier(d)] != nil else { return nil }
        if response.expectedContentLength > EtlClient.MAX_DOWNLOAD {
            downloads[ObjectIdentifier(d)] = nil
            ToastCenter.shared.show("300MB보다 큰 파일은 받을 수 없어요")
            return nil
        }
        let name = EtlDownloads.fitName(EtlLogic.safeName(suggested, "download"))
        let file = EtlDownloads.uniqueFile(in: EtlDownloads.userDirectory, name: name)
        downloads[ObjectIdentifier(d)] = (d, file)
        log("download: \(MoodleLogin.logUrl(d.originalRequest?.url?.absoluteString, hostOnly: true))")
        ToastCenter.shared.show("받는 중…")
        return file
    }

    func downloadFinished(_ d: WKDownload) {
        guard case let (_, file?)? = downloads.removeValue(forKey: ObjectIdentifier(d)), !closed else { return }
        ToastCenter.shared.show("\(EtlDownloads.userFolderLabel)에 저장했어요")
        previewURL = file
    }

    func downloadFailed(_ d: WKDownload) {
        guard case let (_, file)? = downloads.removeValue(forKey: ObjectIdentifier(d)) else { return }
        if let file { try? FileManager.default.removeItem(at: file) }
        log("download failed")
        if !closed { ToastCenter.shared.show("파일을 받지 못했어요") }
    }

    // MARK: 밖으로

    private func blocked(_ raw: String) {
        log("blocked: \(MoodleLogin.logUrl(raw, hostOnly: true))")
        ToastCenter.shared.show("이 화면에서는 열 수 없는 주소예요")
    }

    private func openOutside(_ url: URL) {
        log("safari: \(MoodleLogin.logUrl(url.absoluteString, hostOnly: true))")
        UIApplication.shared.open(url)
    }

    private func openExternalApp(_ url: URL) {
        log("external app: \(String((url.scheme ?? "?").prefix(30)))")
        UIApplication.shared.open(url, options: [:]) { ok in
            if !ok { ToastCenter.shared.show("인증 앱을 열지 못했어요") }
        }
    }

    private func log(_ message: String) {
        browserLog.notice("[학교 브라우저] \(message, privacy: .public)")
    }
}

/// WKWebView·WKDownload 대리자. 모든 판단은 [SchoolBrowserController]가 한다(약한 참조).
@MainActor
final class SchoolBrowserBridge: NSObject, WKNavigationDelegate, WKUIDelegate, WKDownloadDelegate {
    private weak var owner: SchoolBrowserController?

    init(owner: SchoolBrowserController) {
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
        decisionHandler(owner?.responsePolicy(navigationResponse, in: webView) ?? .cancel)
    }

    @objc(webView:navigationAction:didBecomeDownload:)
    func webView(_ webView: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {
        if let owner { owner.downloadStarted(download, delegate: self) } else { download.cancel { _ in } }
    }

    @objc(webView:navigationResponse:didBecomeDownload:)
    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {
        if let owner { owner.downloadStarted(download, delegate: self) } else { download.cancel { _ in } }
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
        if let url = navigationAction.request.url { owner?.openWindow(url, in: webView) }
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

    // MARK: WKDownloadDelegate

    func download(_ download: WKDownload, decideDestinationUsing response: URLResponse, suggestedFilename: String) async -> URL? {
        owner?.destination(download, response, suggestedFilename)
    }

    func downloadDidFinish(_ download: WKDownload) {
        owner?.downloadFinished(download)
    }

    func download(_ download: WKDownload, didFailWithError error: Error, resumeData: Data?) {
        owner?.downloadFailed(download)
    }

    private static func title(_ frame: WKFrameInfo) -> String {
        frame.securityOrigin.host.isEmpty ? (School.current.moodle?.lmsName ?? "학교 사이트") : frame.securityOrigin.host
    }
}

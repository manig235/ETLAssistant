import ChatKit
import SwiftUI
import UIKit

/// 메시지 목록(Kotlin `LazyColumn(reverseLayout = true)`): 맨 아래가 최신. 맨 아래를 보고 있으면 스트리밍 중에도 따라 내려가고,
/// 위로 올려 보는 중이면 위치를 지킨다. 새 메시지·대화 전환·화면 복귀 때 맨 아래로.
struct ChatMessageList: View {
    let controller: ChatController
    let onOpen: (Attachment) -> Void
    let onLink: (URL) -> Void
    @State private var atBottom = true
    /// 사용자가 목록을 끌고 있는가. 그동안은 스트리밍으로 맨 아래 따라가기를 멈춘다(끌어서 키보드 내리기와 다투지 않게).
    @State private var dragging = false
    /// 신고 시트를 연 답변(Kotlin `ChatViewModel.reportTarget`).
    @State private var reportTarget: AnswerReport.Target?
    /// 메일을 열 수 없어 신고 글을 복사함: 시트가 닫힌 뒤 안내 창을 띄운다.
    @State private var fallbackAfterSheet = false
    @State private var reportFallback = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        GeometryReader { geo in
            // 넓은 화면(iPad)에서는 말풍선 줄을 가운데 [YMLayout.chatWidth] 폭으로 모은다. 스크롤은 화면 전체 폭에서 된다.
            let column = min(geo.size.width, YMLayout.chatWidth)
            let maxBubble = max(120, (column - 32) * 0.86)
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(controller.items) { item in
                            ChatMessageRow(item: item, maxWidth: maxBubble, onOpen: onOpen,
                                           onRedownload: { controller.input = $0 },
                                           onReport: { reportTarget = controller.reportTarget(item.id) })
                        }
                        Color.clear
                            .frame(height: 1)
                            .id(Self.bottomId)
                            .onAppear { atBottom = true }
                            .onDisappear { atBottom = false }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .ymReadableWidth(YMLayout.chatWidth)
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .modifier(ScrollDragTracker(dragging: $dragging))
                .onChange(of: controller.scrollToBottomToken) { _, _ in
                    proxy.scrollTo(Self.bottomId, anchor: .bottom)
                }
                .onChange(of: controller.items) { _, _ in
                    if atBottom && !dragging { proxy.scrollTo(Self.bottomId, anchor: .bottom) }
                }
            }
        }
        .sheet(item: $reportTarget, onDismiss: {
            if fallbackAfterSheet {
                fallbackAfterSheet = false
                reportFallback = true
            }
        }) { target in
            AnswerReportSheet(target: target, onDismiss: { reportTarget = nil }) { how in
                controller.markReported(target)
                switch how {
                case .mailApp: ToastCenter.shared.show("메일 앱에서 보내기를 누르면 신고가 전달돼요", long: true)
                case .copied: fallbackAfterSheet = true
                case .composer: break
                }
                reportTarget = nil
            }
        }
        .alert("메일 앱을 찾지 못했어요", isPresented: $reportFallback) {
            Button("닫기", role: .cancel) {}
            Button("오픈채팅 열기") {
                if let url = URL(string: DevContact.OPEN_CHAT_URL) {
                    openURL(url) { ok in if !ok { ToastCenter.shared.show("링크를 열 앱이 없어요: \(DevContact.OPEN_CHAT_URL)", long: true) } }
                }
            }
        } message: {
            Text("신고 내용을 복사했어요. 다른 메일 서비스에서 아래 주소로 붙여 넣어 보내 주세요. 오픈채팅에 붙여 넣어도 돼요.\n\n\(DevContact.EMAIL)")
        }
    }

    private static let bottomId = "chat-bottom"
}

/// 목록을 손으로 끌거나 그 관성으로 움직이는 중인지 알린다(iOS 18+). iOS 17에서는 늘 false라 예전처럼 따라간다.
private struct ScrollDragTracker: ViewModifier {
    @Binding var dragging: Bool

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.onScrollPhaseChange { _, phase in
                dragging = phase == .interacting || phase == .decelerating
            }
        } else {
            content
        }
    }
}

/// 메시지 한 줄(Kotlin `MessageRow`).
struct ChatMessageRow: View {
    let item: ChatItem
    let maxWidth: CGFloat
    let onOpen: (Attachment) -> Void
    let onRedownload: (String) -> Void
    /// 비서 답변 신고(완료된 답에만 아이콘을 둔다).
    var onReport: () -> Void = {}
    @Environment(\.colorScheme) private var colorScheme

    /// 끝난 비서 답변(복사·신고 아이콘을 둔다).
    private var done: Bool { !item.streaming && !item.text.isEmpty }

    var body: some View {
        switch item.role {
        case .user:
            VStack(alignment: .trailing, spacing: 6) {
                if !item.attachments.isEmpty {
                    ChatAttachmentGroup(attachments: item.attachments, isUser: true, maxWidth: maxWidth,
                                        onOpen: onOpen, onRedownload: onRedownload)
                }
                if !item.text.isEmpty { userBubble }
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
        case .assistant:
            VStack(alignment: .leading, spacing: 0) {
                if let label = item.label {
                    // 체험용 비서의 예시 답변 표시(Android 같은 자리: 말풍선 위 caption1Medium tertiary).
                    Text(label)
                        .font(YMFont.caption1Medium)
                        .foregroundStyle(YMColor.labelTertiary)
                        .padding(.leading, 4)
                        .padding(.bottom, 4)
                }
                assistantBubble
                    .accessibilityActions { if done { Button("답변 신고", action: onReport) } }
                if done {
                    HStack(spacing: 0) {
                        Button {
                            UIPasteboard.general.string = item.text
                            ToastCenter.shared.show("복사했어요")
                        } label: {
                            Image(systemName: "doc.on.doc")
                                .font(.system(size: 15))
                                .foregroundStyle(YMColor.labelTertiary)
                                .frame(width: 44, height: 40)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(YMPressStyle())
                        .accessibilityLabel("답변 전체 복사")
                        // 답변 신고(App Store·Play AI 생성 콘텐츠 정책): 앱 안 시트에서 사유를 고르고 메일로 보낸다(AnswerReportSheet).
                        Button(action: onReport) {
                            Image(systemName: "flag")
                                .font(.system(size: 15))
                                .foregroundStyle(YMColor.labelTertiary)
                                .frame(width: 44, height: 40)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(YMPressStyle())
                        .accessibilityLabel("답변 신고")
                        if item.reported {
                            Text("신고했어요").font(YMFont.caption1Regular).foregroundStyle(YMColor.labelTertiary)
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        case .notice:
            Text(item.text)
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelTertiary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
        case .files:
            ChatAttachmentGroup(attachments: item.attachments, isUser: false, maxWidth: maxWidth,
                                onOpen: onOpen, onRedownload: onRedownload)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var userBubble: some View {
        YMCapWidth(maxWidth: maxWidth) {
            YMSelectableText(text: ChatTextCache.user(item.text), tint: YMUIColor.userSelection)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20,
                                                   bottomTrailingRadius: 6, topTrailingRadius: 20)
                    .fill(YMColor.bubbleUser))
        }
        .accessibilityAction(named: "전체 복사") {
            UIPasteboard.general.string = item.text
            ToastCenter.shared.show("복사했어요")
        }
    }

    private var assistantBubble: some View {
        let width = maxWidth - 28
        let segments = ChatTextCache.assistantSegments(item.text.isEmpty ? "…" : item.text, width: width, dark: colorScheme == .dark)
        return YMCapWidth(maxWidth: maxWidth) {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(segments.enumerated()), id: \.offset) { _, seg in
                    switch seg {
                    case .text(let t): YMSelectableText(text: t)
                    case .wideMath(let img, let raw): YMWideMathView(image: img, raw: raw, width: width)
                    }
                }
            }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 6,
                                                   bottomTrailingRadius: 20, topTrailingRadius: 20)
                    .fill(YMColor.surfaceSecondary))
        }
    }
}

/// 말풍선 본문 변환 결과를 재사용한다(스트리밍 중 다른 줄을 다시 해석하지 않도록).
enum ChatTextCache {
    private static let cache: NSCache<NSString, NSAttributedString> = {
        let c = NSCache<NSString, NSAttributedString>()
        c.countLimit = 400
        return c
    }()

    /// [width]는 말풍선 안 글 폭(넓은 블록 수식 맞춤), [dark]는 수식 그림 색을 정한다.
    static func assistant(_ text: String, width: CGFloat, dark: Bool) -> NSAttributedString {
        let key = "A\(Int(width))|\(dark ? 1 : 0)|\(text)" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        var style = YMMarkdown.Style()
        style.maxWidth = width
        style.mathColor = style.color.resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
        let v = YMMarkdown.attributed(text, style: style)
        cache.setObject(v, forKey: key)
        return v
    }

    private final class SegmentsBox {
        let value: [YMMarkdown.Segment]
        init(_ value: [YMMarkdown.Segment]) { self.value = value }
    }
    private static let segmentCache: NSCache<NSString, SegmentsBox> = {
        let c = NSCache<NSString, SegmentsBox>()
        c.countLimit = 400
        return c
    }()

    /// 넓은 블록 수식에서 나눈 말풍선 본문 조각(`YMMarkdown.segments`).
    static func assistantSegments(_ text: String, width: CGFloat, dark: Bool) -> [YMMarkdown.Segment] {
        let key = "S\(Int(width))|\(dark ? 1 : 0)|\(text)" as NSString
        if let hit = segmentCache.object(forKey: key) { return hit.value }
        let v = YMMarkdown.segments(assistant(text, width: width, dark: dark))
        segmentCache.setObject(SegmentsBox(v), forKey: key)
        return v
    }

    static func user(_ text: String) -> NSAttributedString {
        let key = ("U" + text) as NSString
        if let hit = cache.object(forKey: key) { return hit }
        var style = YMMarkdown.Style()
        style.color = .white
        let v = YMMarkdown.plain(text, style: style)
        cache.setObject(v, forKey: key)
        return v
    }
}

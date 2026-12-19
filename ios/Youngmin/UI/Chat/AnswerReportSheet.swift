import ChatKit
import ETLKit
import MessageUI
import SwiftUI
import UIKit

/// 답변 신고 시트(Kotlin `AnswerReportUi.kt` `AnswerReportSheet`). 사유 칩·메모·"내 질문도 함께 보내기"(기본 끔)를 고르면 아래 미리보기가
/// 바로 바뀌고, "메일로 보내기"는 미리보기와 같은 내용을 메일 작성 화면에 채운다(앱이 직접 보내지 않는다).
/// 기기에 메일 계정이 있으면 앱 안 작성 화면(`MFMailComposeViewController`), 없으면 `mailto:`로 메일 앱을 열고,
/// 둘 다 안 되면 같은 글을 클립보드에 복사한다. 어느 쪽이든 부르는 쪽이 말풍선에 "신고했어요"를 남긴다.
struct AnswerReportSheet: View {
    enum Sent { case composer, mailApp, copied }

    let target: AnswerReport.Target
    let onDismiss: () -> Void
    let onSent: (Sent) -> Void

    @Environment(\.openURL) private var openURL
    @State private var reason: AnswerReport.Reason?
    @State private var memo = ""
    @State private var includeQuestion = false
    /// 미리보기와 보내는 내용의 시각이 같도록 시트를 연 순간으로 고정한다.
    @State private var openedAt = Date()
    /// 본문에서 가릴 지금 eTL 토큰·API 키. 읽기 전에는 보내기를 막는다.
    @State private var secrets: [String]?
    @State private var composing = false

    private var mail: DevContact.Mail {
        AnswerReport.build(AnswerReport.Input(target: target, reason: reason, memo: memo, includeQuestion: includeQuestion,
                                              appVersion: Self.version, dist: "iOS", at: openedAt, secrets: secrets ?? [],
                                              tokenLabel: School.current.lms("eTL 토큰")))
    }

    private var hasQuestion: Bool { !(target.question ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || target.questionAttachments > 0 }

    var body: some View {
        let mail = self.mail
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Text("답변 신고").font(YMFont.headline2Bold).foregroundStyle(YMColor.label).accessibilityAddTraits(.isHeader)
                    caption("불쾌하거나 문제가 있는 답변을 개발자에게 알려 주세요. 아래 내용을 메일 앱에 채워 드리고, 메일 앱에서 보내기를 누르면 전달돼요. 답변은 그대로 남아요.")
                        .padding(.top, 4)
                    Text("무엇이 문제인가요?").font(YMFont.body2Medium).foregroundStyle(YMColor.label).padding(.top, 16)
                    YMFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach(AnswerReport.Reason.allCases, id: \.self) { r in
                            // 하나만 고르는 칩이라 접근성에 선택 상태를 알린다.
                            YMChip(r.label, isActive: reason == r) { reason = r }
                                .accessibilityAddTraits(reason == r ? .isSelected : [])
                        }
                    }
                    .padding(.top, 8)
                    TextField("", text: $memo, prompt: Text("자세한 내용 (선택)").foregroundStyle(YMColor.labelQuaternary), axis: .vertical)
                        .font(YMFont.body1Regular)
                        .foregroundStyle(YMColor.label)
                        .lineLimit(3...6)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(YMColor.line, lineWidth: 1))
                        .padding(.top, 12)
                        .onChange(of: memo) { _, v in
                            if v.count > AnswerReport.MEMO_LIMIT { memo = String(v.prefix(AnswerReport.MEMO_LIMIT)) }
                        }
                    Text("\(memo.count)/\(AnswerReport.MEMO_LIMIT)")
                        .font(YMFont.caption1Regular).foregroundStyle(YMColor.labelTertiary)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .padding(.top, 4)
                    if hasQuestion {
                        // 원본처럼 체크 상자(문구가 "체크하지 마세요"라서 스위치 대신).
                        Button { includeQuestion.toggle() } label: {
                            HStack(alignment: .top, spacing: 8) {
                                Image(systemName: includeQuestion ? "checkmark.square.fill" : "square")
                                    .font(.system(size: 20))
                                    .foregroundStyle(includeQuestion ? YMColor.brandPrimary : YMColor.labelTertiary)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("내 질문도 함께 보내기").font(YMFont.body2Regular).foregroundStyle(YMColor.label)
                                    caption("질문에 이름·학번 같은 개인정보가 있으면 체크하지 마세요. 첨부 파일은 보내지 않아요.")
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.vertical, 6)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(YMPressStyle())
                        .accessibilityElement(children: .combine)
                        .accessibilityAddTraits(.isToggle)
                        .accessibilityValue(includeQuestion ? "선택됨" : "선택 안 됨")
                        .padding(.top, 8)
                    }
                    Text("보낼 내용").font(YMFont.body2Medium).foregroundStyle(YMColor.label).padding(.top, 16)
                    caption("받는 사람: \(mail.to)").padding(.top, 4)
                    ScrollView {
                        Text("제목: \(mail.subject)\n\n\(mail.body)")
                            .font(YMFont.caption1Regular)
                            .foregroundStyle(YMColor.label)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                    }
                    .frame(maxHeight: 280)
                    .background(RoundedRectangle(cornerRadius: 12).fill(YMColor.surfaceSecondary))
                    .padding(.top, 6)
                    caption(School.current.lms("eTL 토큰") + ", 다른 대화, 첨부 파일, 계정 정보는 넣지 않아요. 메일 앱에서 보내기 전에 고치거나 지울 수 있어요.", color: YMColor.labelTertiary)
                        .padding(.top, 6)
                    if reason == nil {
                        caption("문제 종류를 고르면 보낼 수 있어요.").padding(.top, 12)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.top, 24)
                .padding(.bottom, 8)
            }
            .scrollDismissesKeyboard(.interactively)
            HStack(spacing: 8) {
                Spacer(minLength: 0)
                YMTextButton("취소", action: onDismiss)
                Button("메일로 보내기") { send(mail) }
                    .buttonStyle(YMSolidButtonStyle(small: true))
                    .disabled(reason == nil || secrets == nil)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
        .background(YMColor.background.ignoresSafeArea())
        .presentationDetents([.large])
        .onAppear {
            if secrets == nil {
                secrets = [AppStores.tokens.load(), AppStores.keychain.secret(APIKeyAuthProvider.SECRET_KEY)].compactMap { $0 }
            }
        }
        .sheet(isPresented: $composing) {
            MailComposer(mail: mail) { result in
                composing = false
                switch result {
                case .sent, .saved: onSent(.composer)
                case .failed: copy(mail)
                default: break // 취소: 신고 시트로 돌아온다.
                }
            }
            .ignoresSafeArea()
        }
    }

    private func caption(_ text: String, color: Color = YMColor.labelSecondary) -> some View {
        Text(text).font(YMFont.caption1Regular).foregroundStyle(color).fixedSize(horizontal: false, vertical: true)
    }

    private func send(_ mail: DevContact.Mail) {
        if MFMailComposeViewController.canSendMail() {
            composing = true
            return
        }
        guard let url = URL(string: mail.mailtoUri()) else { copy(mail); return }
        openURL(url) { accepted in
            if accepted { onSent(.mailApp) } else { copy(mail) }
        }
    }

    private func copy(_ mail: DevContact.Mail) {
        UIPasteboard.general.string = mail.asText()
        onSent(.copied)
    }

    static var version: String {
        (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "?"
    }
}

/// 앱 안 메일 작성 화면. 받는 사람·제목·본문을 채워 열 뿐 보내기는 이용자가 누른다.
struct MailComposer: UIViewControllerRepresentable {
    let mail: DevContact.Mail
    let onFinish: (MFMailComposeResult) -> Void

    func makeUIViewController(context: Context) -> MFMailComposeViewController {
        let vc = MFMailComposeViewController()
        vc.mailComposeDelegate = context.coordinator
        vc.setToRecipients([mail.to])
        vc.setSubject(mail.subject)
        vc.setMessageBody(mail.body, isHTML: false)
        return vc
    }

    func updateUIViewController(_ uiViewController: MFMailComposeViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onFinish) }

    final class Coordinator: NSObject, MFMailComposeViewControllerDelegate {
        let onFinish: (MFMailComposeResult) -> Void
        init(_ onFinish: @escaping (MFMailComposeResult) -> Void) { self.onFinish = onFinish }

        func mailComposeController(_ controller: MFMailComposeViewController, didFinishWith result: MFMailComposeResult, error: Error?) {
            onFinish(result)
        }
    }
}

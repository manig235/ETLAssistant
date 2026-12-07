import Foundation
import Testing
@testable import ChatKit

/// Kotlin `AnswerReportTest` 이식. iOS는 배포 경로 이름을 글로 받는다(Android "Google Play"/"GitHub APK").
@Suite struct AnswerReportTests {
    private let at = Date(timeIntervalSince1970: 1_796_101_380) // 2026-12-01T05:03:00Z = 14:03 KST

    private func target(answer: String = "이번 주 마감은 2개예요.", question: String? = "이번 주 마감 알려줘", files: Int = 0,
                        model: String? = "gpt-6.1-sol") -> AnswerReport.Target {
        AnswerReport.Target(chatId: "chat-1", messageId: 7, answer: answer, question: question, questionAttachments: files, model: model)
    }

    private func input(_ t: AnswerReport.Target? = nil, reason: AnswerReport.Reason? = .harmful, memo: String = "",
                       includeQuestion: Bool = false, dist: String = "Google Play", secrets: [String] = []) -> AnswerReport.Input {
        AnswerReport.Input(target: t ?? target(), reason: reason, memo: memo, includeQuestion: includeQuestion,
                           appVersion: "0.4.0", dist: dist, at: at, secrets: secrets)
    }

    @Test func buildsSubjectBodyAndAddress() {
        let mail = AnswerReport.build(input(memo: "  말투가 무례해요  "))
        #expect(mail.to == "parkym235@gmail.com")
        #expect(mail.to == DevContact.EMAIL)
        #expect(mail.subject == "[영민이] AI 답변 신고: 불쾌하거나 해로움")
        let b = mail.body
        #expect(b.contains("사유: 불쾌하거나 해로움\n"))
        #expect(b.contains("메모: 말투가 무례해요\n"))
        #expect(b.contains("앱 버전: 0.4.0 (Google Play)\n"))
        #expect(b.contains("AI 모델: gpt-6.1-sol\n"))
        #expect(b.contains("신고 시각: 2026-12-01 14:03 (KST)\n"))
        #expect(b.contains("[답변]\n이번 주 마감은 2개예요.\n"))
        #expect(!b.contains("이번 주 마감 알려줘"), "질문은 체크해야 넣는다")
        #expect(!b.contains("[내 질문]"))
    }

    @Test func iosDistAndUnknownModelAndEmptyMemo() {
        let b = AnswerReport.build(input(target(model: nil), dist: "iOS")).body
        #expect(b.contains("앱 버전: 0.4.0 (iOS)\n"))
        #expect(b.contains("AI 모델: 자동 선택(이름 모름)\n"))
        #expect(b.contains("메모: (없음)\n"))
        #expect(AnswerReport.build(input(target(model: "  "))).body.contains("AI 모델: 자동 선택(이름 모름)\n"))
    }

    @Test func reasonNotChosenYetStillPreviews() {
        let mail = AnswerReport.build(input(reason: nil))
        #expect(mail.subject == "[영민이] AI 답변 신고")
        #expect(mail.body.contains("사유: (고르지 않음)\n"))
    }

    @Test func everyReasonHasItsLabel() {
        #expect(AnswerReport.Reason.allCases.map(\.label) == ["불쾌하거나 해로움", "위험한 안내", "개인정보가 보임", "사실과 다름", "기타"])
        for r in AnswerReport.Reason.allCases { #expect(AnswerReport.build(input(reason: r)).subject.hasSuffix(r.label)) }
    }

    @Test func questionOnlyWhenChecked() {
        let b = AnswerReport.build(input(target(files: 2), includeQuestion: true)).body
        #expect(b.contains("[내 질문]\n이번 주 마감 알려줘\n(첨부 2개는 보내지 않았어요)\n"))
        // 질문이 없으면 체크해도 질문 칸이 없다
        let none = AnswerReport.build(input(target(question: nil), includeQuestion: true)).body
        #expect(!none.contains("[내 질문]"))
    }

    @Test func longAnswerIsClippedWithTotal() {
        let long = String(repeating: "가", count: 2000)
        let b = AnswerReport.build(input(target(answer: long))).body
        #expect(b.contains("[답변 앞부분 1500자 / 전체 2000자]\n"))
        #expect(b.contains(String(repeating: "가", count: 1500) + "…"))
        #expect(!b.contains(String(repeating: "가", count: 1501)))
        let q = AnswerReport.build(input(target(question: String(repeating: "나", count: 800)), includeQuestion: true)).body
        #expect(q.contains(String(repeating: "나", count: 500) + "…"))
        #expect(!q.contains(String(repeating: "나", count: 501)))
        let memo = AnswerReport.build(input(memo: String(repeating: "다", count: 900))).body
        #expect(memo.contains(String(repeating: "다", count: AnswerReport.MEMO_LIMIT)))
        #expect(!memo.contains(String(repeating: "다", count: AnswerReport.MEMO_LIMIT + 1)))
    }

    @Test func clipDoesNotSplitSurrogatePair() {
        let s = "aaaa😀b"
        #expect(AnswerReport.clip(s, 5) == "aaaa…")
        #expect(AnswerReport.clip(s, 100) == s)
    }

    @Test func redactsTokensPathsAndKnownSecrets() {
        let etlToken = "SECRETTOKEN-1234567890"
        let text = "토큰 \(etlToken), canvas 1234~AbCdEfGhIjKlMnOpQrStUvWxYz0123, 키 sk-abcdefghijklmnopqrstuv, " +
            "Bearer abcdefgh12345678, 링크 https://myetl.snu.ac.kr/files/1/download?verifier=xyz, " +
            "파일 /data/user/0/kr.snu.etlassistant.phase0/files/workspace/etl-files/12/강의1.pdf 와 " +
            "/storage/emulated/0/Download/etl/hw.pdf 와 " +
            "/private/var/mobile/Containers/Data/Application/0A1B/Library/Application Support/Youngmin/etl-files/12/요약.pdf 와 " +
            "file:///var/mobile/Containers/Data/Application/0A1B/Documents/etl/보고서.pdf"
        let r = AnswerReport.redact(text, [etlToken, "short"])
        for leaked in [etlToken, "AbCdEfGhIjKlMnOpQrStUvWxYz0123", "sk-abcdefghijklmnopqrstuv", "abcdefgh12345678", "verifier=xyz",
                       "/data/user/0", "/storage/emulated", "/var/mobile", "Containers/Data"] {
            #expect(!r.contains(leaked), "\(leaked) in \(r)")
        }
        #expect(r.contains("…/강의1.pdf"))
        #expect(r.contains("…/hw.pdf"))
        #expect(r.contains("…/보고서.pdf"))
        #expect(r.contains("https://myetl.snu.ac.kr/files/1/download"))
        // 짧은 값은 비밀로 보지 않는다(일반 글자를 지우지 않게)
        #expect(AnswerReport.redact("short story", ["short"]) == "short story")
        // 보통 답변은 그대로
        #expect(AnswerReport.redact("회로이론 HW5가 내일 23:59까지예요.") == "회로이론 HW5가 내일 23:59까지예요.")
    }

    @Test func buildRedactsAnswerQuestionAndMemo() {
        let secret = "9999~ZZZZZZZZZZZZZZZZZZZZZZZZ"
        let mail = AnswerReport.build(input(target(answer: "답 \(secret)", question: "질문 \(secret)"), memo: "메모 \(secret)",
                                            includeQuestion: true, secrets: [secret]))
        #expect(!mail.body.contains("ZZZZZZZZ"))
    }

    @Test func logRedactCoversTheSamePatternsAsAndroid() {
        #expect(LogRedact.redact("http://user:pass@127.0.0.1:8080/x") == "http://***@127.0.0.1:8080/x")
        #expect(LogRedact.redact("eyJhbGciOi.eyJzdWIiOjE.sig") == "eyJ***")
        #expect(LogRedact.redact("code=abc&state=xyz") == "code=***&state=***")
        #expect(LogRedact.redact(#"{"user_code":"ABCD-1234"}"#) == #"{"user_code":"***"}"#)
        #expect(LogRedact.redact("코드 ABCD-12345") == "코드 ****-****")
        #expect(LogRedact.redact("2026-1127") == "2026-1127")
    }

    @Test func targetPicksNearestQuestionAndModel() {
        let m = ChatModel(nil)
        m.addUser("첫 질문")
        m.finishAssistant("a1", "첫 답")
        m.addUser("둘째 질문", [Attachment("x.pdf", "application/pdf", 3, "/w/x.pdf")])
        m.finishAssistant("a2", "중간 설명", model: "gpt-6.1-sol")
        m.finishAssistant("a3", "둘째 답")
        let msgs = m.messages
        let t = AnswerReport.target(chatId: "c", messages: msgs, index: 3)
        #expect(t?.answer == "중간 설명")
        #expect(t?.question == "둘째 질문")
        #expect(t?.questionAttachments == 1)
        #expect(t?.model == "gpt-6.1-sol")
        #expect(t?.messageId == msgs[3].id)
        #expect(AnswerReport.target(chatId: "c", messages: msgs, index: 4)?.question == "둘째 질문")
        #expect(AnswerReport.target(chatId: "c", messages: msgs, index: 0) == nil) // 사용자 말은 신고 대상이 아님
        #expect(AnswerReport.target(chatId: "c", messages: msgs, index: 99) == nil)
    }

    @Test func mailtoEncodesKoreanSpacesAndNewlines() {
        let mail = DevContact.Mail(to: DevContact.EMAIL, subject: "신고 a+b", body: "첫 줄\n둘째 & 셋째?")
        let uri = mail.mailtoUri()
        #expect(uri.hasPrefix("mailto:parkym235@gmail.com?subject="))
        #expect(!uri.contains(" "))
        #expect(!uri.contains("+"))
        #expect(uri.contains("%0A"))
        #expect(uri.contains("%20"))
        let query = Dictionary(uniqueKeysWithValues: uri.split(separator: "?", maxSplits: 1)[1].split(separator: "&").map {
            (String($0.split(separator: "=", maxSplits: 1)[0]), String($0.split(separator: "=", maxSplits: 1)[1]))
        })
        #expect(Set(query.keys) == ["subject", "body"])
        #expect(query["subject"]?.removingPercentEncoding == "신고 a+b")
        #expect(query["body"]?.removingPercentEncoding == "첫 줄\n둘째 & 셋째?")
        #expect(DevContact.encode("-._~AZaz09") == "-._~AZaz09")
        #expect(URL(string: uri) != nil)
    }

    @Test func clipboardTextAndFeedbackMail() {
        let mail = AnswerReport.build(input())
        #expect(mail.asText().hasPrefix("받는 사람: parkym235@gmail.com\n제목: [영민이] AI 답변 신고: 불쾌하거나 해로움\n\n"))
        let fb = DevContact.feedbackMail(version: "0.4.0", dist: "iOS")
        #expect(fb.to == DevContact.EMAIL)
        #expect(fb.body.hasPrefix("앱 버전: 0.4.0 (iOS)\n"))
        #expect(fb.subject == "[영민이] 건의사항 · 오류 제보")
    }

    @Test func reportedFlagAndModelPersist() {
        let f = tempFile("reported")
        defer { try? FileManager.default.removeItem(at: f) }
        let m = ChatModel(f)
        m.addUser("질문")
        m.finishAssistant("a1", "답", model: "gpt-6.1-sol")
        let id = m.messages[1].id
        #expect(m.markReported(id))
        #expect(!m.markReported(m.messages[0].id), "사용자 말은 표시하지 않는다")
        #expect(!m.markReported(12345))
        let loaded = ChatModel(f)
        loaded.load()
        #expect(loaded.messages[1].reported)
        #expect(loaded.messages[1].model == "gpt-6.1-sol")
        #expect(!loaded.messages[0].reported)
        #expect(loaded.messages[0].model == nil)
        // 표시해도 답은 그대로 남는다
        #expect(loaded.messages[1].text == "답")
    }

    /// Moodle 로그인 값과 웹 세션 쿠키(연세대 LearnUs·KAIST KLMS, 2026-12-05).
    @Test func redactsMoodleSecrets() {
        let r = AnswerReport.redact("x wstoken=abc123secret&privatetoken=PRIVxyz cookie MoodleSession=s3cr3tv4lue; MOODLEID1_=abcXYZ; other=1 passport=pp99 sesskey=SK1")
        for secret in ["abc123secret", "PRIVxyz", "s3cr3tv4lue", "abcXYZ", "pp99", "SK1"] { #expect(!r.contains(secret), "\(secret)") }
        #expect(r.contains("MoodleSession=***"))
        let h = AnswerReport.redact("Cookie: MoodleSession=zzz; lang=ko")
        #expect(!h.contains("zzz") && !h.contains("lang=ko") && h.hasPrefix("Cookie: ***"))
    }
}

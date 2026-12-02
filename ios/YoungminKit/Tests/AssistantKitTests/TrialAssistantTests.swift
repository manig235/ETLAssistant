import Foundation
import Testing
import ETLKit
import NotifyKit
@testable import AssistantKit

/// 체험용 비서(2026-12-02, Kotlin `TrialAssistantTest`): 질문 맞추기, 시나리오마다 도구 순서·인자, 답이 도구 결과(가상 eTL)로 채워지는지.
/// iOS 가상 eTL 자료는 Android와 조금 다르다(과제 1022 없음, 시험 공지에 끝 시각 없음) → 기대값만 그에 맞췄다.
@Suite struct TrialAssistantTests {
    /// 2026-12-02(수) 10:00 KST.
    let now = ISO8601DateFormatter().date(from: "2026-12-02T01:00:00Z")!

    struct UnexpectedTool: Error { let name: String }

    /// 부른 도구를 기록하고, eTL 읽기 도구는 진짜 도구 상자로 가상 eTL에서 답한다. 나머지는 [stub].
    final class Recorder: @unchecked Sendable {
        var calls: [(name: String, args: JSONObject)] = []
        private let box: Toolbox
        private let stub: (String, JSONObject) throws -> JSONObject

        init(now: Date, stub: @escaping (String, JSONObject) throws -> JSONObject = { n, _ in throw UnexpectedTool(name: n) }) {
            let fake = FakeEtl(now: now)
            box = Toolbox(tokens: { FakeEtl.token }, makeClient: { try EtlClient($0, fake: fake) },
                          approvals: WriteApprovalGate(), myDeadlines: MyDeadlineStore(InMemoryStore()),
                          timetableStore: TimetableStore(InMemoryStore()), timetableChanges: TimetableChangeStore(InMemoryStore()), clock: { now })
            self.stub = stub
        }

        func call(_ name: String, _ args: JSONObject) async throws -> JSONObject {
            calls.append((name: name, args: args))
            switch name {
            case "etl_courses", "etl_assignments", "etl_announcements":
                let r = parsed(await box.run(name: name, argumentsJSON: args.toString()).text)
                if let e = r.str("error") { throw TrialAssistant.ToolError(e) }
                return r
            default:
                return try stub(name, args)
            }
        }

        var names: [String] { calls.map(\.name) }
        var tools: TrialAssistant.Tools { { try await self.call($0, $1) } }
    }

    @Test func matchesTheFourQuestionsAndVariants() {
        for s in TrialAssistant.Scenario.allCases { #expect(TrialAssistant.match(s.question) == s) }
        #expect(TrialAssistant.QUESTIONS.count == 4)
        #expect(TrialAssistant.match("이번주 과제 뭐 있어?") == .DEADLINES)
        #expect(TrialAssistant.match("회로이론 강의자료 요약해줘") == .MATERIAL)
        #expect(TrialAssistant.match("강의 파일 받아줘") == .MATERIAL)
        #expect(TrialAssistant.match("시험 공지 일정에 등록해줘") == .EXAM_NOTICE)
        #expect(TrialAssistant.match("모의고사 만들어줘") == .MOCK_EXAM)
        #expect(TrialAssistant.match("시험 대비 문제 PDF로") == .MOCK_EXAM)
        #expect(TrialAssistant.match("") == nil)
        #expect(TrialAssistant.match("  ") == nil)
        #expect(TrialAssistant.match("안녕") == nil)
        #expect(TrialAssistant.match("학식 메뉴 알려줘") == nil)
    }

    @Test func unsupportedListsTheQuestionsWithoutCallingTools() async throws {
        let r = Recorder(now: now)
        let text = try await TrialAssistant.answer(nil, tools: r.tools, now: now)
        #expect(text.hasPrefix("체험 모드에서는 아래 질문만 답할 수 있어요"))
        for q in TrialAssistant.QUESTIONS { #expect(text.contains("- \(q)"), "\(q)") }
        #expect(r.calls.isEmpty)
    }

    @Test func chunksKeepTheTextAndEmoji() {
        let text = "가나다라마바사아자차카타파하 📝 끝"
        let parts = TrialAssistant.chunks(text, size: 6)
        #expect(parts.joined() == text)
        #expect(parts.allSatisfy { $0.count <= 6 })
        #expect(parts.contains { $0.contains("📝") }) // 이모지가 두 조각으로 갈리지 않는다
    }

    @Test func deadlinesComeFromTheFakeAssignments() async throws {
        let r = Recorder(now: now)
        let text = try await TrialAssistant.answer(.DEADLINES, tools: r.tools, now: now)
        #expect(r.names == ["etl_assignments"])
        #expect(r.calls[0].args.optString("range") == "this_week")
        // 이번 주(11/30 월 ~ 12/6 일): 1012(월, 누락) 1011(목) 1031(금, 제출) 1021(토). iOS 가상 eTL에는 Android의 1022가 없다.
        #expect(text.hasPrefix("이번 주(11/30(월)~12/6(일)) 마감인 과제는 4개예요. 아직 안 낸 과제는 2개예요."), "\(text)")
        #expect(text.contains("[가상] 회로이론** 지난 주 복습") && text.contains("마감 지남 · 안 냈어요"), "\(text)")
        #expect(text.contains("에세이 초안") && text.contains("제출함"), "\(text)")
        #expect(text.contains("RC 회로 과제: 12/3(목)"), "\(text)")
        #expect(!text.contains("기초 회로 연습"), "\(text)") // 지난 주 마감
        #expect(text.contains("가장 급한 건 [가상] 회로이론 ‘RC 회로 과제’"), "\(text)")
    }

    @Test func materialDownloadsTheFakePdfThenReadsIt() async throws {
        let r = Recorder(now: now) { name, args in
            switch name {
            case "etl_files":
                return JSONObject().put("files", JSONArray([
                    JSONObject().put("id", 5102).put("name", "fake-submission-guide.txt").put("content_type", "text/plain"),
                    JSONObject().put("id", 5101).put("name", "fake-rc-lecture.pdf").put("content_type", "application/pdf"),
                ]))
            case "etl_download":
                return JSONObject().put("name", "fake-rc-lecture.pdf").put("workspace_path", "etl-files/5101-fake-rc-lecture.pdf")
                    .put("saved_to", "Download/etl/fake-rc-lecture.pdf")
            case "etl_read_file":
                return JSONObject().put("path", args.optString("path")).put("kind", "pdf").put("pages", 1)
            default:
                throw UnexpectedTool(name: name)
            }
        }
        let text = try await TrialAssistant.answer(.MATERIAL, tools: r.tools, now: now)
        #expect(r.names == ["etl_courses", "etl_files", "etl_download", "etl_read_file"])
        #expect(r.calls[1].args.optLong("course_id") == 101)
        #expect(r.calls[2].args.optString("file_id_or_url") == "5101")
        #expect(r.calls[2].args.optLong("course_id") == 101)
        #expect(r.calls[3].args.optString("path") == "etl-files/5101-fake-rc-lecture.pdf")
        #expect(text.hasPrefix("[가상] 회로이론의 강의자료 ‘fake-rc-lecture.pdf’(1쪽)를 받았어요. 폰의 Download/etl/fake-rc-lecture.pdf에 저장했고"), "\(text)")
        #expect(text.contains("\\tau = RC"))
    }

    @Test func materialToolErrorBecomesTheAnswer() async throws {
        let r = Recorder(now: now) { name, _ in
            if name == "etl_files" { throw TrialAssistant.ToolError("권한 없음") }
            throw UnexpectedTool(name: name)
        }
        #expect(try await TrialAssistant.answer(.MATERIAL, tools: r.tools, now: now) == "회로이론 강의자료를 받지 못했어요: 권한 없음")
    }

    @Test func examNoticeAddsTheExamFromTheAnnouncement() async throws {
        let r = Recorder(now: now) { name, args in
            switch name {
            case "my_deadlines":
                return JSONObject().put("items", JSONArray())
            case "my_deadline_add":
                // ToolboxWrites.deadlineJson과 같은 모양(iOS 가상 공지에는 끝 시각이 없다)
                return JSONObject().put("ok", true).put("id", "7").put("kind", "exam").put("title", args.optString("title"))
                    .put("start_kst", "12-09(수) 14:00").put("location", args.optString("location"))
                    .put("course", args.optString("course")).put("supplies", args.optString("supplies"))
                    .put("reminders_kst", JSONArray(["12-08(화) 20:00", "12-09(수) 12:00"]))
            default:
                throw UnexpectedTool(name: name)
            }
        }
        let text = try await TrialAssistant.answer(.EXAM_NOTICE, tools: r.tools, now: now)
        #expect(r.names == ["etl_announcements", "my_deadlines", "my_deadline_add"])
        let a = try #require(r.calls.last?.args)
        #expect(a.optString("kind") == "exam")
        #expect(a.optString("title") == "기말시험")
        #expect(a.optString("start") == "2026-12-09 14:00") // 가상 공지: 오늘 + 7일 오후 2시
        #expect(!a.has("end")) // iOS 가상 공지는 "오후 2시부터 4시까지"라 끝 시각을 잡지 않는다
        #expect(a.optString("location") == "301동 101호")
        #expect(a.optString("supplies") == "계산기")
        #expect(a.optString("course") == "[가상] 회로이론")
        #expect(a.optLong("source_announcement_id") == 1010)
        #expect(a.optString("memo").contains("/courses/101/discussion_topics/1010"))
        #expect(text.hasPrefix("[가상] 회로이론 ‘[가상] 기말시험 안내’ 공지를 보고 내 일정에 시험을 넣었어요."), "\(text)")
        #expect(text.contains("- **시각**: 12/9(수) 14:00\n"), "\(text)")
        #expect(text.contains("- **알림**: 12/8(화) 20:00, 12/9(수) 12:00"), "\(text)")
    }

    @Test func examNoticeDoesNotAddTwice() async throws {
        let r = Recorder(now: now) { name, _ in
            guard name == "my_deadlines" else { throw UnexpectedTool(name: name) }
            return JSONObject().put("items", JSONArray([JSONObject().put("kind", "exam").put("title", "기말시험")
                .put("start_kst", "12-09(수) 14:00").put("course", "[가상] 회로이론")]))
        }
        let text = try await TrialAssistant.answer(.EXAM_NOTICE, tools: r.tools, now: now)
        #expect(r.names == ["etl_announcements", "my_deadlines"])
        #expect(text.contains("이미 내 일정에 있어요"), "\(text)")
    }

    @Test func examNoticeReportsARefusedWrite() async throws {
        let r = Recorder(now: now) { name, _ in
            switch name {
            case "my_deadlines": return JSONObject().put("items", JSONArray())
            case "my_deadline_add": throw TrialAssistant.ToolError("변경을 승인하지 않아 실행하지 않았어요.")
            default: throw UnexpectedTool(name: name)
            }
        }
        let text = try await TrialAssistant.answer(.EXAM_NOTICE, tools: r.tools, now: now)
        #expect(text.hasSuffix("하지 못했어요: 변경을 승인하지 않아 실행하지 않았어요."), "\(text)")
    }

    @Test func mockExamMakesThePdf() async throws {
        let r = Recorder(now: now) { name, _ in
            guard name == "make_pdf" else { throw UnexpectedTool(name: name) }
            return JSONObject().put("name", "x.pdf").put("saved_to", "Download/etl/영민이가 만든 파일/x.pdf").put("pages", 2)
        }
        let text = try await TrialAssistant.answer(.MOCK_EXAM, tools: r.tools, now: now)
        #expect(r.names == ["make_pdf"])
        #expect(r.calls[0].args.optString("title") == TrialAssistant.MOCK_TITLE)
        #expect(text.hasPrefix("회로이론 모의고사를 PDF로 만들었어요(2쪽). 폰의 Download/etl/영민이가 만든 파일/x.pdf에 저장했고"), "\(text)")
        // 미리 쓴 문서가 PDF 마크다운으로 읽힌다(제목·문제·풀이·수식 블록).
        #expect(PdfMarkdown.parse(TrialAssistant.MOCK_MARKDOWN).count >= 6)
        #expect(TrialAssistant.MOCK_MARKDOWN.contains("## 풀이"))
        #expect(!TrialAssistant.MOCK_MARKDOWN.hasPrefix(" ")) // 여러 줄 글의 들여쓰기가 빠졌는지
    }

    @Test func cancellationIsNotSwallowed() async {
        let r = Recorder(now: now) { _, _ in throw CancellationError() }
        await #expect(throws: CancellationError.self) { try await TrialAssistant.answer(.MOCK_EXAM, tools: r.tools, now: now) }
    }
}

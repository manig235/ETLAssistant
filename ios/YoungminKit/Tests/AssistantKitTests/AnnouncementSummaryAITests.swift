import ChatKit
import ETLKit
import Foundation
import NotifyKit
import Testing
@testable import AssistantKit

/// 가짜 엔진: 계정·모델 목록·1회용 대화. 턴 중에 도구 호출 요청을 하나 보내고, 거절을 받은 뒤에야 답을 낸다.
private actor SummaryTransport: CodexTransport {
    enum Scenario { case answer, apiKey, hang }
    nonisolated let messages: AsyncStream<ChatJSON>
    private let output: AsyncStream<ChatJSON>.Continuation
    private let scenario: Scenario
    private let answer: String
    private var sent: [ChatJSON] = []

    init(_ scenario: Scenario, answer: String = "") {
        let (stream, output) = AsyncStream<ChatJSON>.makeStream()
        messages = stream; self.output = output; self.scenario = scenario; self.answer = answer
    }

    func start() async throws {}
    func stop() async { output.finish() }
    func requests() -> [ChatJSON] { sent }

    func send(_ m: ChatJSON) async throws {
        sent.append(m)
        let id = m["id"] ?? .null
        switch m["method"]?.string {
        case "account/read":
            let account: ChatJSON = scenario == .apiKey ? ["type": "apiKey"] : ["type": "chatgpt", "email": "a@b.c"]
            output.yield(["id": id, "result": ["account": account]])
        case "model/list":
            output.yield(["id": id, "result": ["data": [["id": "m1", "model": "gpt-x", "displayName": "X", "isDefault": true,
                                                          "supportedReasoningEfforts": [["reasoningEffort": "low"], ["reasoningEffort": "high"]]]]]])
        case "thread/start": output.yield(["id": id, "result": ["thread": ["id": "sum-thread"]]])
        case "turn/start":
            output.yield(["id": id, "result": ["turn": ["id": "turn-1"]]])
            if scenario == .answer {
                output.yield(["id": 73, "method": "item/tool/call", "params": ["threadId": "sum-thread", "turnId": "turn-1", "callId": "c", "tool": "etl_get", "arguments": [:]]])
            }
        case "turn/interrupt": output.yield(["id": id, "result": [:]])
        default:
            // 도구 호출을 거절했으면 답을 낸다.
            if m["id"]?.int == 73, m["error"] != nil {
                output.yield(["method": "item/completed", "params": ["threadId": "sum-thread", "turnId": "turn-1", "item": ["type": "agentMessage", "id": "r", "text": .string(answer)]]])
                output.yield(["method": "turn/completed", "params": ["threadId": "sum-thread", "turn": ["id": "turn-1", "status": "completed"]]])
            }
        }
    }
}

@Suite("Announcement AI summary turn", .timeLimit(.minutes(1)))
struct AnnouncementSummaryAITests {
    let item = AnnouncementItem(51, 1, "자료구조", "중간고사 안내", Date(), nil, "11월 28일 19:00 301동")

    @Test func toolFreeEphemeralTurnGivesValidatedSummary() async {
        let transport = SummaryTransport(.answer, answer: #"{"items":[{"id":51,"date_time":"11/28(토) 19:00","location":"301동","scope":null,"supplies":null,"notes":[]}]}"#)
        let client = CodexClient(transport: transport)
        let r = await AnnouncementSummaryAI.summarize(client, [item], timeout: 10, exclusive: true)
        #expect(r[51]?.location == "301동")
        #expect(r[51]?.ai == true)
        let sent = await transport.requests()
        let start = sent.first { $0["method"]?.string == "thread/start" }?["params"]
        #expect(start?["dynamicTools"]?.array?.isEmpty == true)
        #expect(start?["ephemeral"]?.bool == true)
        #expect(start?["sandbox"]?.string == "read-only")
        #expect(start?["approvalPolicy"]?.string == "never")
        #expect(sent.first { $0["method"]?.string == "turn/start" }?["params"]?["effort"]?.string == "low")
        // 도구 호출 요청은 거절했다
        #expect(sent.contains { $0["id"]?.int == 73 && $0["error"] != nil })
        await client.shutdown()
    }

    @Test func apiKeyAccountIsNotAsked() async {
        let transport = SummaryTransport(.apiKey)
        let client = CodexClient(transport: transport)
        let r = await AnnouncementSummaryAI.summarize(client, [item], timeout: 10, exclusive: true)
        #expect(r.isEmpty)
        let sent = await transport.requests()
        #expect(!sent.contains { $0["method"]?.string == "thread/start" })
        await client.shutdown()
    }

    @Test func timeoutGivesNothing() async {
        let client = CodexClient(transport: SummaryTransport(.hang))
        let started = Date()
        let r = await AnnouncementSummaryAI.summarize(client, [item], timeout: 1, exclusive: false)
        #expect(r.isEmpty)
        #expect(Date().timeIntervalSince(started) < 5)
        await client.shutdown()
    }
}

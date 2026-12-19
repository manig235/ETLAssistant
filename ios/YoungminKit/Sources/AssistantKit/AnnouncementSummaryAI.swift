import ChatKit
import ETLKit
import Foundation
import NotifyKit

/// 일정 공지 알림의 AI 요약 턴(2026-12-07). 앱 안 Codex 엔진에 **도구가 하나도 없는** 1회용 대화를 열어 공지 본문을
/// JSON 요약으로 받는다. 공지 본문은 신뢰할 수 없는 데이터라:
/// - `thread/start`에 `dynamicTools: []`(앱 도구 없음), 엔진의 셸·앱 커넥터·플러그인·웹 검색은 브리지가 이미 끈다
///   (`NativeCodex/bridge`), `approvalPolicy: never`, `sandbox: read-only`, `ephemeral: true`(디스크에 남기지 않음).
/// - 엔진이 보내는 요청(도구 호출·승인 등)은 모두 거절한다.
/// - 답은 [AnnSummaries.parseAI]가 형식·길이·링크를 검사하고, 어긋나면 버린다(그 공지는 기기 안 요약).
public enum AnnouncementSummaryAI {
    /// [timeout] 안에 끝나지 않거나 실패하면 빈 결과. ChatGPT 로그인이 아니면(계정 없음·API 키) 묻지 않는다.
    /// - exclusive: 이 요약만 쓰는 엔진인가(그러면 스레드 없는 요청도 거절한다). 채팅과 같이 쓰는 엔진이면 채팅이 답한다.
    public static func summarize(_ client: CodexClient, _ items: [AnnouncementItem], timeout: TimeInterval,
                                 exclusive: Bool) async -> [Int64: AnnSummary] {
        let items = Array(items.prefix(AnnSummaries.AI_BATCH_MAX))
        guard !items.isEmpty, timeout >= 1 else { return [:] }
        let text = await withTimeout(timeout) { try? await turn(client, items, exclusive: exclusive) }
        guard let text else { return [:] }
        return AnnSummaries.parseAI(text, ids: Set(items.map(\.id)))
    }

    /// [op]이 [seconds] 안에 끝나면 그 값, 아니면 nil. 늦은 쪽을 기다리지 않는다(엔진 켜기는 취소되지 않아 작업 묶음으로는
    /// 백그라운드 시간을 넘길 수 있다). 시간이 지나면 [op]을 취소만 하고 바로 돌아온다.
    static func withTimeout<T: Sendable>(_ seconds: TimeInterval, _ op: @escaping @Sendable () async -> T?) async -> T? {
        let once = Once<T?>()
        return await withCheckedContinuation { (c: CheckedContinuation<T?, Never>) in
            once.arm(c)
            let work = Task { once.resume(await op()) }
            Task {
                try? await Task.sleep(nanoseconds: UInt64(max(0, seconds) * 1_000_000_000))
                work.cancel()
                once.resume(nil)
            }
        }
    }

    /// 한 번만 이어 가는 continuation.
    private final class Once<V: Sendable>: @unchecked Sendable {
        private let lock = NSLock()
        private var c: CheckedContinuation<V, Never>?
        func arm(_ c: CheckedContinuation<V, Never>) { lock.withLock { self.c = c } }
        func resume(_ v: V) { lock.withLock { let c = self.c; self.c = nil; return c }?.resume(returning: v) }
    }

    /// 계정 확인 → 모델 고르기(자동, 추론 강도 낮게) → 1회용 대화 → 답 글. 완료가 아니면 nil.
    static func turn(_ client: CodexClient, _ items: [AnnouncementItem], exclusive: Bool) async throws -> String? {
        let account = try await client.request("account/read", timeout: 15)
        guard account["account"]?["type"]?.string == "chatgpt" else { return nil }
        let models = ModelCatalog.parse(try await client.request("model/list", timeout: 15))
        guard let model = ModelCatalog.resolveModel(ModelChoice(), models) else { return nil }
        let efforts = models.first { $0.model == model }?.efforts.map(\.effort) ?? []
        let effort = ["low", "minimal"].first { efforts.contains($0) }

        let (subscription, events) = await client.subscribe()
        defer { Task { await client.cancelEvents(subscription) } }
        let started = try await client.request("thread/start", [
            "model": .string(model), "developerInstructions": .string(AnnSummaries.AI_INSTRUCTIONS),
            "dynamicTools": [], "approvalPolicy": "never", "sandbox": "read-only", "ephemeral": true,
        ])
        guard let threadId = started["thread"]?["id"]?.string else { return nil }
        var params: ChatJSON = ["threadId": .string(threadId),
                                "input": [["type": "text", "text": .string(AnnSummaries.aiInput(items)), "text_elements": []]]]
        if let effort { params = params.setting("effort", .string(effort)) }
        let turnId = try await client.request("turn/start", params)["turn"]?["id"]?.string
        var texts: [String: String] = [:]
        var order: [String] = []
        for await event in events {
            if Task.isCancelled { break }
            let method = event["method"]?.string ?? ""
            let p = event["params"] ?? [:]
            if method == "youngmin/fatal" { return nil }
            if let requestId = event["id"] {
                // 도구도 승인도 없다: 이 대화의 요청은 모두 거절한다.
                if p["threadId"]?.string == threadId || (exclusive && p["threadId"] == nil) {
                    try? await client.reject(id: requestId, message: "이 요약에서는 지원하지 않는 요청입니다")
                }
                continue
            }
            guard p["threadId"]?.string == threadId else { continue }
            if let t = p["turnId"]?.string, let turnId, t != turnId { continue }
            switch method {
            case "item/completed":
                let item = p["item"] ?? [:]
                if item["type"]?.string == "agentMessage", let id = item["id"]?.string, let text = item["text"]?.string {
                    if texts[id] == nil { order.append(id) }
                    texts[id] = text
                }
            case "turn/completed":
                guard p["turn"]?["id"]?.string == turnId else { continue }
                return p["turn"]?["status"]?.string == "completed" ? order.compactMap { texts[$0] }.joined(separator: "\n") : nil
            default:
                continue
            }
        }
        // 시간이 다 됐다: 같이 쓰는 엔진이면 턴을 멈춘다(사용량을 더 쓰지 않게). 1회용 엔진은 곧 끈다.
        if !exclusive, let turnId {
            Task { _ = try? await client.request("turn/interrupt", ["threadId": .string(threadId), "turnId": .string(turnId)], timeout: 5) }
        }
        return nil
    }
}

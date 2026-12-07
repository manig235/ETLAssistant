#if YOUNGMIN_NATIVE_CODEX
import ChatKit
import ETLKit
import Foundation

/// Only the application target links Rust. The pure Swift package stays portable.
actor NativeCodexTransport: CodexTransport {
    nonisolated let messages: AsyncStream<ChatJSON>
    private let continuation: AsyncStream<ChatJSON>.Continuation
    private var handle: UInt64 = 0
    private var polling: Task<Void, Never>?
    /// 비어 있으면 20ms → 최대 250ms로 늘리고, 10초 넘게 비면 1초(예전에는 늘 20ms, `CodexPollBackoff`).
    private var backoff = CodexPollBackoff()

    init() {
        let (stream, continuation) = AsyncStream<ChatJSON>.makeStream()
        messages = stream
        self.continuation = continuation
    }

    func start() async throws {
        guard handle == 0 else { return }
        // 엔진(채팅·요약 모두 여기로 켠다)이 Keychain 로그인을 읽기 전에: 바뀐 컨테이너 경로의 항목을 옮기고 잠금 중에도 읽게 한다.
        let outcome = CodexKeychain.migrate(codexHome: AppPaths.codexHome)
        DiagLog.logger.notice("codex keychain: \(outcome, privacy: .public)")
        let home = AppPaths.codexHome.path
        handle = home.withCString { home in AppPaths.root.path.withCString { ym_codex_start(home, $0) } }
        guard handle != 0 else { throw CodexError("앱 내부 Codex를 시작하지 못했어요") }
        polling = Task { [weak self] in
            while !Task.isCancelled {
                // 전송기가 사라지면 끝낸다(예전에는 self가 nil이어도 20ms마다 계속 돌았다).
                guard let delay = await self?.drainAndNextDelay() else { return }
                do { try await Task.sleep(nanoseconds: delay) } catch { return }
            }
        }
    }

    private func drainAndNextDelay() -> UInt64 {
        backoff.next(received: drain())
    }

    /// 받은 메시지가 있었는지.
    private func drain() -> Bool {
        guard handle != 0 else { return false }
        var received = false
        // Limit each batch so stop/send can run even during a fast stream.
        for _ in 0..<128 {
            guard let pointer = ym_codex_poll(handle) else { return received }
            received = true
            let text = String(cString: pointer)
            ym_codex_free_string(pointer)
            if let message = try? ChatJSON(parsing: text) { continuation.yield(message) }
        }
        return received
    }

    func send(_ message: ChatJSON) async throws {
        guard handle != 0 else { throw CodexError("Codex 연결이 종료됐어요") }
        backoff.reset()
        let result = message.jsonString.withCString { ym_codex_send(handle, $0) }
        guard result == 0 else { throw CodexError(result == 1 ? "Codex가 요청을 처리하는 중이에요. 잠시 뒤 다시 시도해 주세요" : "Codex 연결이 종료됐어요") }
    }

    func stop() async {
        polling?.cancel(); polling = nil
        if handle != 0 { ym_codex_stop(handle); handle = 0 }
        continuation.finish()
    }
}
#endif

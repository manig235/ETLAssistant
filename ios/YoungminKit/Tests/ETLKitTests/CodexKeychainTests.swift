import Foundation
import Testing
@testable import ETLKit

/// 앱 안 Codex의 ChatGPT 로그인 Keychain 계정 키와 옮기기 판정(Keychain 호출 자체는 기기에서만).
struct CodexKeychainTests {
    @Test func accountMatchesCodex() {
        // Codex storage_tests.rs `keyring_auth_storage_compute_store_key_for_home_directory`의 값.
        #expect(CodexKeychain.account(canonicalPath: "~/.codex") == "cli|940db7b1d0e4eb40")
    }

    @Test func canonicalPathResolvesSymlinks() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("ck-\(UUID().uuidString)")
        let real = base.appendingPathComponent("real")
        let link = base.appendingPathComponent("link")
        try FileManager.default.createDirectory(at: real, withIntermediateDirectories: true)
        try FileManager.default.createSymbolicLink(at: link, withDestinationURL: real)
        defer { try? FileManager.default.removeItem(at: base) }
        #expect(CodexKeychain.canonicalPath(link.path) == CodexKeychain.canonicalPath(real.path))
        #expect(CodexKeychain.canonicalPath("/no/such/dir") == "/no/such/dir")
    }

    @Test func plan() {
        let cur = "cli|aaaaaaaaaaaaaaaa"
        #expect(CodexKeychain.plan(current: cur, accounts: []) == .nothing)
        #expect(CodexKeychain.plan(current: cur, accounts: ["other"]) == .nothing)
        #expect(CodexKeychain.plan(current: cur, accounts: [cur, "cli|bbbbbbbbbbbbbbbb"]) == .keep)
        #expect(CodexKeychain.plan(current: cur, accounts: ["cli|bbbbbbbbbbbbbbbb", "x"]) == .move(from: "cli|bbbbbbbbbbbbbbbb"))
        #expect(CodexKeychain.plan(current: cur, accounts: ["cli|b", "cli|c"]) == .ambiguous(2))
    }
}

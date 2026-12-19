import CryptoKit
import Foundation
import Security

/// 앱 안 Codex 엔진(TestFlight 빌드)이 ChatGPT 로그인을 넣는 Keychain 항목(keyring: 서비스 "Codex Auth", 계정 "cli|" + 정규 경로 sha256 앞 16자).
/// 앱 업데이트로 데이터 컨테이너 경로(UUID)가 바뀌면 계정 키도 바뀌어 로그인이 사라진 것처럼 보이고, 기본 접근성(WhenUnlocked)이라
/// 잠긴 폰의 백그라운드 엔진이 새 refresh token을 못 써 로그인이 풀렸다(2026-12-08). 엔진을 켜기 전에 `migrate`로 옮기고 접근성을 맞춘다.
public enum CodexKeychain {
    public static let service = "Codex Auth"
    public static let prefix = "cli|"

    /// Codex `compute_store_key`(login/src/auth/storage.rs)와 같다: 정규 경로 문자열 UTF-8의 sha256 소문자 hex 앞 16자.
    public static func account(canonicalPath: String) -> String {
        let hex = SHA256.hash(data: Data(canonicalPath.utf8)).map { String(format: "%02x", $0) }.joined()
        return prefix + String(hex.prefix(16))
    }

    /// Rust `canonicalize`(= realpath)처럼 심볼릭 링크를 푼 경로(/var → /private/var). 못 풀면 그대로(Codex도 그렇다).
    public static func canonicalPath(_ path: String) -> String {
        guard let resolved = realpath(path, nil) else { return path }
        defer { free(resolved) }
        return String(cString: resolved)
    }

    public enum Plan: Equatable {
        /// 지금 키 항목이 있다(접근성만 맞춘다).
        case keep
        /// 지금 키 항목이 없고 다른 "cli|" 항목이 하나뿐: 그것을 옮긴다.
        case move(from: String)
        /// 옮길 것이 없다.
        case nothing
        /// 다른 "cli|" 항목이 여럿: 고르지 않는다.
        case ambiguous(Int)
    }

    public static func plan(current: String, accounts: [String]) -> Plan {
        let cli = accounts.filter { $0.hasPrefix(prefix) }
        if cli.contains(current) { return .keep }
        if cli.isEmpty { return .nothing }
        if cli.count == 1 { return .move(from: cli[0]) }
        return .ambiguous(cli.count)
    }

    private static func item(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    /// 결과만 돌려준다(로그용, 토큰·계정 키 없음): migrated / accessibility-updated / none / ambiguous N / … failed 코드.
    public static func migrate(codexHome: URL) -> String {
        try? FileManager.default.createDirectory(at: codexHome, withIntermediateDirectories: true)
        let current = account(canonicalPath: canonicalPath(codexHome.path))
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: service,
                                    kSecMatchLimit as String: kSecMatchLimitAll,
                                    kSecReturnAttributes as String: true]
        var out: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &out)
        if status == errSecItemNotFound { return "none" }
        guard status == errSecSuccess, let rows = out as? [[String: Any]] else { return "query failed \(status)" }
        let accounts = rows.compactMap { $0[kSecAttrAccount as String] as? String }
        let afterFirstUnlock = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String
        switch plan(current: current, accounts: accounts) {
        case .nothing:
            return "none"
        case .ambiguous(let n):
            return "ambiguous \(n)"
        case .keep:
            let row = rows.first { ($0[kSecAttrAccount as String] as? String) == current }
            if (row?[kSecAttrAccessible as String] as? String) == afterFirstUnlock { return "none" }
            let s = SecItemUpdate(item(current) as CFDictionary, [kSecAttrAccessible as String: afterFirstUnlock] as CFDictionary)
            return s == errSecSuccess ? "accessibility-updated" : "accessibility failed \(s)"
        case .move(let old):
            // MatchLimitAll과 ReturnData는 같이 못 쓴다: 옮길 항목 하나만 다시 읽는다.
            var read = item(old)
            read[kSecReturnData as String] = true
            read[kSecMatchLimit as String] = kSecMatchLimitOne
            var data: CFTypeRef?
            let r = SecItemCopyMatching(read as CFDictionary, &data)
            guard r == errSecSuccess, let value = data as? Data else { return "read failed \(r)" }
            var add = item(current)
            add[kSecValueData as String] = value
            add[kSecAttrAccessible as String] = afterFirstUnlock
            let a = SecItemAdd(add as CFDictionary, nil)
            guard a == errSecSuccess else { return "add failed \(a)" }
            SecItemDelete(item(old) as CFDictionary)
            return "migrated"
        }
    }
}

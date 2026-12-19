import Foundation

/// 비밀값 하나(Kotlin `SecretStore` 클래스). 안드로이드는 Keystore AES-GCM으로 암호화해 prefs에 두었고,
/// iOS는 [SecretStore](기본 Keychain, 이 기기에만)에 둔다. 원문은 로그, 오류 메시지에 남기지 않는다.
/// **기존 값의 저장 키는 바꾸지 말 것**(이미 저장된 값을 읽지 못하게 된다).
open class SecretSlot: @unchecked Sendable {
    public let store: SecretStore
    public let blobKey: String

    public init(store: SecretStore, blobKey: String) {
        self.store = store
        self.blobKey = blobKey
    }

    public func has() -> Bool { store.secret(blobKey) != nil }

    /// 저장한다. 실패하면 "암호화한 로그인 정보를 저장하지 못했어요".
    public func save(_ value: String) throws {
        do {
            try store.setSecret(value, for: blobKey)
        } catch {
            throw EtlException("암호화한 로그인 정보를 저장하지 못했어요")
        }
    }

    /// 저장된 값. 없거나 읽지 못하면 nil.
    public func load() -> String? { store.secret(blobKey) }

    /// 지운다. 실패하면 "로그인 정보를 지우지 못했어요".
    public func clear() throws {
        do {
            try store.setSecret(nil, for: blobKey)
        } catch {
            throw EtlException("로그인 정보를 지우지 못했어요")
        }
    }
}

/// eTL 액세스 토큰. 학교가 Moodle(연세대 LearnUs·KAIST KLMS)인 동안은 그 학교 토큰(Moodle wstoken) 저장 키(`yonsei_token_blob` 등)를,
/// 고려대인 동안은 Canvas 로그인 세션 쿠키(`Cookie` 헤더 값, `korea_session_blob`)를 읽고 쓴다([SchoolMode.tokenKey]).
/// 학교는 첫 실행 안내에서 같은 프로세스 안에 정해질 수 있어 부를 때마다 [School.current]를 본다.
public final class TokenStore: SecretSlot, @unchecked Sendable {
    private let demo: Bool
    public init(store: SecretStore = KeychainSecretStore()) {
        demo = StudyDataProfile.isDemo
        if demo {
            let local = InMemorySecretStore()
            try? local.setSecret(FakeEtl.token, for: SchoolMode.snuTokenKey)
            super.init(store: local, blobKey: SchoolMode.snuTokenKey)
        } else { super.init(store: store, blobKey: SchoolMode.snuTokenKey) }
    }
    /// 지금 학교의 저장 키(가상 eTL은 늘 서울대 자리).
    private var key: String { demo ? blobKey : SchoolMode.tokenKey(School.current) }
    public func hasToken() -> Bool { has() }
    public override func has() -> Bool { store.secret(key) != nil }
    public override func load() -> String? { store.secret(key) }
    public override func save(_ value: String) throws {
        do { try store.setSecret(value, for: key) } catch { throw EtlException("암호화한 로그인 정보를 저장하지 못했어요") }
    }
    public override func clear() throws {
        do { try store.setSecret(nil, for: key) } catch { throw EtlException("로그인 정보를 지우지 못했어요") }
    }
    /// 모든 학교의 토큰을 지운다(학교 바꾸기).
    public func clearAllSchools() {
        guard !demo else { return }
        for k in School.allCases.map(SchoolMode.tokenKey) { try? store.setSecret(nil, for: k) }
    }
}

/// 사용자가 직접 넣는 OpenAI API 키(고급 옵션).
public final class ApiKeyStore: SecretSlot, @unchecked Sendable {
    public init(store: SecretStore = KeychainSecretStore()) { super.init(store: store, blobKey: "apikey_blob") }
}

/// 앱이 관리하는 ChatGPT OAuth grant.
public final class ChatGptSecretStore: SecretSlot, @unchecked Sendable {
    public init(store: SecretStore = KeychainSecretStore()) { super.init(store: store, blobKey: "chatgpt_oauth_blob") }
}

package kr.snu.etlassistant.etl

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * eTL 토큰과 API 키 같은 비밀값을 Android Keystore의 AES-GCM 키로 암호화해 앱 내부 저장소에 둔다.
 * 원문은 로그, 예외 메시지, 크래시 리포트에 남기지 않는다.
 *
 * 값마다 Keystore 키 별칭과 저장 키가 다르다. **기존 값의 별칭과 저장 키는 바꾸지 말 것**(이미 저장된 값을 읽지 못하게 된다).
 */
open class SecretStore(context: Context, private val alias: String, private val blobKey: String, prefsName: String = "etl_secure") {

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    open fun has(): Boolean = prefs.contains(blobKey)

    open fun save(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val blob = cipher.iv + ct
        if (!prefs.edit().putString(blobKey, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()) {
            throw java.io.IOException("암호화한 로그인 정보를 저장하지 못했어요")
        }
    }

    /** 저장된 토큰. 없거나 복호화에 실패하면 null(키가 바뀐 경우 등). */
    open fun load(): String? {
        val b64 = prefs.getString(blobKey, null) ?: return null
        return try {
            val blob = Base64.decode(b64, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, IV_LEN)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(blob, IV_LEN, blob.size - IV_LEN), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    open fun clear() {
        // Destroy the decryption key too: even a failed preferences commit cannot revive a logged-out secret.
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null); deleteEntry(alias) }
        if (!prefs.edit().remove(blobKey).commit()) throw java.io.IOException("로그인 정보를 지우지 못했어요")
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LEN = 12
        const val TAG_BITS = 128
    }
}

/**
 * eTL 액세스 토큰.
 *
 * 가상 eTL 모드([EtlClient.demo])에서는 **저장소를 읽지도 쓰지도 않는다**: 자리 표시 토큰([EtlClient.DEMO_TOKEN])만 돌려주고
 * 저장·삭제는 하지 않는다. 그 토큰으로 만든 [EtlClient]는 가상 응답기로만 간다.
 */
class TokenStore(context: Context) : SecretStore(context, "etl_token_key", "token_blob") {
    private val app = context.applicationContext
    /** 서울대가 아닌 학교인 동안은 그 학교 저장소(Moodle wstoken, 고려대 로그인 세션 쿠키)를 읽고 쓴다. */
    private val lmsStore: SecretStore? get() = schoolStore(app, School.current)

    fun hasToken(): Boolean = has()
    override fun has(): Boolean = EtlClient.demo != null || lmsStore?.has() ?: super.has()
    override fun load(): String? = if (EtlClient.demo != null) EtlClient.DEMO_TOKEN else lmsStore.let { if (it != null) it.load() else super.load() }
    override fun save(token: String) {
        if (EtlClient.demo != null) throw java.io.IOException("가상 eTL 사용 중에는 토큰을 저장하지 않아요")
        lmsStore.let { if (it != null) it.save(token) else super.save(token) }
    }
    override fun clear() {
        if (EtlClient.demo != null) return
        lmsStore.let { if (it != null) it.clear() else super.clear() }
    }

    companion object {
        /** 서울대 eTL 토큰 원 저장소(학교와 상관없이). */
        fun snuStore(context: Context) = SecretStore(context, "etl_token_key", "token_blob")
        /** 학교 Moodle 토큰 저장소(사이트 ID별: 연세대 `yonsei_token_key`). **이미 저장된 값이 있으면 이름을 바꾸지 말 것.** */
        fun moodleStore(context: Context, site: MoodleLogin.Site) = SecretStore(context, "${site.id}_token_key", "${site.id}_token_blob")
        /** 서울대가 아닌 학교의 저장소(서울대는 null). 고려대는 Canvas 로그인 세션 쿠키 헤더 값. **이미 저장된 값이 있으면 이름을 바꾸지 말 것.** */
        fun schoolStore(context: Context, school: School): SecretStore? = school.moodle?.let { moodleStore(context, it) }
            ?: if (school.cookieLogin) SecretStore(context, "${school.id}_cookie_key", "${school.id}_cookie_blob") else null
        /** 서울대 밖 모든 학교의 저장소(학교 바꾸기가 지운다). */
        fun schoolStores(context: Context) = School.entries.mapNotNull { schoolStore(context, it) }
    }
}

/** 사용자가 직접 넣는 OpenAI API 키(고급 옵션). Codex에는 환경변수로만 넘기고 auth.json에는 남기지 않는다. */
class ApiKeyStore(context: Context) : SecretStore(context, "openai_api_key_key", "apikey_blob")

/** 앱이 관리하는 ChatGPT OAuth grant. Codex에는 access token만 메모리로 전달한다. */
class ChatGptSecretStore(context: Context) : SecretStore(context, "chatgpt_oauth_key", "chatgpt_oauth_blob")

package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * eTL 오류. [kind]는 로그·판정용 짧은 분류(`timeout`, `network`, `http-404`, `forbidden`, `auth`, `parse`, `error`)이며
 * 토큰이나 URL을 담지 않는다.
 */
open class EtlException(message: String, val kind: String = "error") : Exception(message)

class EtlAuthException(message: String) : EtlException(message, "auth")

/**
 * 가상 eTL(심사·체험용, 2026-11-30)이 [EtlClient]의 네트워크를 대신하는 자리. [EtlClient.demo]에 꽂혀 있는 동안
 * 이 프로세스의 모든 [EtlClient]는 여기로만 묻고 **실제 서버로는 연결을 열지 않는다**(없는 경로는 오류, 대체 요청 없음).
 */
interface EtlBackend {
    /** `/api/v1/...` 경로(쿼리 포함)의 응답(JSONObject 또는 JSONArray). 없는 경로는 [EtlException]. */
    fun get(pathAndQuery: String): Any

    /** 파일 주소의 내용을 [out]에 쓴다. 없는 파일은 [EtlException]. */
    fun download(rawUrl: String, out: OutputStream, maxBytes: Long): EtlClient.Download
}

/**
 * eTL(Canvas) 읽기 전용 클라이언트. **GET만** 보낸다.
 *
 * - 토큰은 [origin]에만 보낸다. 페이지 링크나 리다이렉트가 다른 곳을 가리키면 토큰 없이 처리하거나 중단한다.
 * - 오류 메시지에는 경로(쿼리 제외)와 예외 클래스 이름만 넣는다. 토큰이나 서명 URL은 절대 넣지 않는다.
 * - JSON 요청은 앱 전체에서 동시에 [MAX_CONCURRENT]개까지만 보낸다([gate]). 비서가 여러 조회를 한꺼번에 보내거나
 *   알림 확인과 겹쳐도 eTL에 몰리지 않게 한다(동시 6개가 모두 20초 타임아웃으로 실패한 일이 있었다).
 */
class EtlClient(token: String, private val origin: String = canvasOrigin) {

    private val tokenValue: String

    /** 토큰 대신 로그인 세션 쿠키를 [origin]에만 보낸다(고려대, [cookieAuth]). 만들 때 한 번 정한다. */
    private val cookie: Boolean = cookieAuth

    /** 가상 eTL·다른 학교 LMS면 그 응답기. null이면 실제 eTL. 만들 때 한 번 정하고 바꾸지 않는다. */
    private val fake: EtlBackend?

    init {
        if (!(if (cookie) isPlausibleCookie(token) else TOKEN_RE.matches(token))) throw EtlException(if (cookie) "${School.current.lmsName} 로그인 정보가 없거나 형식이 올바르지 않아요" else "eTL 토큰이 없거나 형식이 올바르지 않아요")
        fake = backendFor(token, demo) ?: lms?.invoke(token)
        tokenValue = token
    }

    data class Download(val bytes: Long, val sha256: String)

    /** `/api/v1/...` 경로 하나를 GET한다. 결과는 JSONObject 또는 JSONArray. */
    fun get(path: String): Any {
        val url = resolveApi(path)
        fake?.let { return it.get(path) }
        return requestJson(url).first
    }

    fun getObject(path: String): JSONObject =
        get(path) as? JSONObject ?: throw EtlException("객체가 아닌 응답: ${pathOnly(path)}")

    /** Link 헤더의 rel="next"를 따라 최대 [MAX_PAGES]쪽까지 모은다. */
    fun getAll(path: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var url = resolveApi(path)
        fake?.let { backend ->
            val arr = backend.get(path) as? JSONArray ?: throw EtlException("목록이 아닌 응답: ${pathOnly(path)}")
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out += it }
            return out
        }
        repeat(MAX_PAGES) {
            val (data, link) = requestJson(url)
            val arr = data as? JSONArray ?: throw EtlException("목록이 아닌 응답: ${pathOnly(url)}")
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out += it }
            val next = nextLink(link) ?: return out
            val abs = try {
                URL(URL(url), next).toString()
            } catch (_: Exception) {
                throw EtlException("다음 페이지 링크를 해석할 수 없어요")
            }
            if (!sameOrigin(abs, origin)) throw EtlException("다음 페이지 링크가 eTL 밖을 가리켜요") // 토큰 유출 방지
            url = abs
        }
        return out
    }

    /**
     * eTL 파일 URL을 [out]으로 내려받는다. 리다이렉트는 직접 따라가며,
     * Authorization은 eTL origin 요청에만 붙인다(서명된 스토리지 URL에는 붙이지 않는다).
     */
    fun download(rawUrl: String, out: OutputStream, maxBytes: Long = MAX_DOWNLOAD): Download {
        fake?.let { return it.download(rawUrl, out, maxBytes) }
        var url = resolveUrl("$origin/", rawUrl)
        if (!sameOrigin(url, origin)) throw EtlException("다운로드 주소가 eTL이 아니에요")
        val shownPath = URL(url).path
        repeat(MAX_REDIRECTS + 1) {
            val onEtl = sameOrigin(url, origin)
            val c = open(url, withToken = onEtl, json = false, readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS)
            try {
                val code = try {
                    c.responseCode
                } catch (e: IOException) {
                    throw EtlException("다운로드 실패: $shownPath (${e.javaClass.simpleName})", ioKind(e))
                }
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw EtlException("리다이렉트 위치가 없어요: $shownPath")
                    val next = resolveUrl(url, loc)
                    if (cookie && isLoginRedirect(next)) throw EtlAuthException(SESSION_ENDED + " [$shownPath]")
                    if (!URL(next).protocol.equals("https", true) || URL(next).userInfo != null) throw EtlException("안전하지 않은 리다이렉트를 거부했어요: $shownPath")
                    url = next
                    return@repeat
                }
                if (code == 401 && onEtl) rejectUnauthorized(c, shownPath)
                if (code !in 200..299) throw EtlException("다운로드 실패($code): $shownPath", "http-$code")
                val md = MessageDigest.getInstance("SHA-256")
                var n = 0L
                try {
                    c.inputStream.use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            n += r
                            if (n > maxBytes) throw EtlException("파일이 ${maxBytes shr 20}MB보다 커요: $shownPath")
                            md.update(buf, 0, r)
                            out.write(buf, 0, r)
                        }
                    }
                } catch (e: IOException) {
                    throw EtlException("다운로드 실패: $shownPath (${e.javaClass.simpleName})", ioKind(e))
                }
                return Download(n, md.digest().joinToString("") { "%02x".format(it) })
            } finally {
                c.disconnect()
            }
        }
        throw EtlException("리다이렉트가 너무 많아요: $shownPath")
    }

    // ---- 내부 ---------------------------------------------------------------

    private fun resolveApi(path: String): String {
        if (!path.startsWith("/api/v1/")) throw EtlException("/api/v1/ 경로만 요청할 수 있어요")
        return origin + path
    }

    private fun open(url: String, withToken: Boolean, json: Boolean, readTimeoutMs: Int = READ_TIMEOUT_MS): HttpURLConnection {
        // 가상 eTL·다른 학교에서는 eTL 연결을 열지 않는다(위에서 이미 갈라지지만 마지막 지점에서도 막는다).
        if (fake != null || demo != null || lms != null) throw EtlException(if (lms != null && demo == null) LMS_ONLY else DEMO_NO_NETWORK, "fake-blocked")
        // 인증을 붙이는 마지막 지점에서도 origin을 확인한다. 리다이렉트는 호출자가 직접 처리한다.
        if (withToken && !sameOrigin(url, origin)) throw EtlException("eTL 밖으로 인증 정보를 보낼 수 없어요")
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = CONNECT_TIMEOUT_MS
        c.readTimeout = readTimeoutMs
        c.requestMethod = "GET"
        if (json) c.setRequestProperty("Accept", "application/json")
        if (withToken) authHeader(url, origin, tokenValue, cookie)?.let { (k, v) -> c.setRequestProperty(k, v) }
        return c
    }

    private fun requestJson(url: String): Pair<Any, String?> {
        gate.acquire()
        try {
            return requestJsonUngated(url)
        } finally {
            gate.release()
        }
    }

    private fun requestJsonUngated(url: String): Pair<Any, String?> {
        val path = pathOnly(url)
        val c = open(url, withToken = true, json = true)
        try {
            val code = try {
                c.responseCode
            } catch (e: IOException) {
                throw EtlException("eTL 연결 실패: $path (${e.javaClass.simpleName})", ioKind(e))
            }
            if (code == 401) rejectUnauthorized(c, path)
            // 쿠키 세션이 끝나면 API도 로그인 화면으로 보낼 수 있다(따라가지 않는다).
            if (cookie && code in 300..399 && isLoginRedirect(resolveUrl(url, c.getHeaderField("Location") ?: ""))) throw EtlAuthException(SESSION_ENDED + " [$path]")
            if (code !in 200..299) throw EtlException("eTL 요청 실패($code): $path", "http-$code")
            val body = try {
                c.inputStream.use {
                    val bytes = it.readNBytesCompat(MAX_JSON_BODY + 1)
                    if (bytes.size > MAX_JSON_BODY) throw EtlException("eTL 응답이 너무 커요: $path", "parse")
                    bytes.toString(Charsets.UTF_8)
                }
            } catch (e: IOException) {
                throw EtlException("eTL 응답 읽기 실패: $path (${e.javaClass.simpleName})", ioKind(e))
            }
            val link = c.headerFields.entries
                .firstOrNull { it.key.equals("Link", ignoreCase = true) }?.value?.joinToString(",")
            return parseBody(body, path) to link
        } finally {
            c.disconnect()
        }
    }

    /** JSON 조회와 다운로드가 같은 상한·권한 판정·안전한 문구를 쓴다. */
    private fun rejectUnauthorized(c: HttpURLConnection, path: String): Nothing {
        val text = try {
            c.errorStream?.use { it.readNBytesCompat(MAX_ERROR_BODY).toString(Charsets.UTF_8) }.orEmpty().lowercase()
        } catch (_: IOException) { "" }
        val hint = errorHint(text)
        // 쿠키 세션: Canvas는 로그인이 끝나면 `{"status":"unauthenticated"}`를 준다(한국어 문구에 "권한"이 섞여도 권한 없음으로 보지 않는다).
        if (cookie) throw if ("unauthenticated" in text || !isPermissionDenied(text)) EtlAuthException(SESSION_ENDED + " [$path]") else EtlException("권한 없음(401): $path$hint", "forbidden")
        if (isPermissionDenied(text)) throw EtlException("권한 없음(401): $path$hint", "forbidden")
        throw EtlAuthException(AUTH_REJECTED + hint + " [$path]")
    }

    companion object {
        const val BASE_URL = "https://myetl.snu.ac.kr"

        /** 이 프로세스의 Canvas 주소. 서울대·Moodle 학교는 [BASE_URL], 고려대는 `https://canvas.korea.ac.kr`(앱 시작 때 `SchoolMode`가 정한다). */
        @Volatile var canvasOrigin: String = BASE_URL

        /** true면 [canvasOrigin]에 토큰 대신 저장한 로그인 세션 쿠키를 `Cookie`로 보낸다(고려대, 2026-12-06). */
        @Volatile var cookieAuth: Boolean = false
        const val SESSION_ENDED = "로그인이 만료됐어요(401). 앱에서 학교 LMS에 다시 로그인해야 해요"

        /** 서울대 eTL이 아닌 학교(Moodle 학교·고려대). 서울대 전용 서버(게시판·수강편람·토큰 발급)로 나가지 않는다. */
        val otherSchool: Boolean get() = lms != null || canvasOrigin != BASE_URL

        /** 인증을 붙일 헤더. [origin] 밖이면 null(쿠키·토큰 모두 그 호스트에만). */
        internal fun authHeader(url: String, origin: String, secret: String, cookie: Boolean): Pair<String, String>? = when {
            !sameOrigin(url, origin) -> null
            cookie -> "Cookie" to secret
            else -> "Authorization" to "Bearer $secret"
        }

        /** 쿠키 헤더 모양인가: 출력 가능한 ASCII(공백 포함, 줄바꿈 없음), `이름=값`이 하나 이상, 8KB 이하. */
        fun isPlausibleCookie(raw: String): Boolean =
            raw.length in 3..8192 && COOKIE_RE.matches(raw) && raw.split(';').any { it.trim().indexOf('=') > 0 }

        /** 이 리다이렉트가 로그인 화면(Canvas `/login`, Xinics SSO 게이트웨이 `/xn-sso/…`)으로 보내는가 = 쿠키 세션이 끝났다. */
        internal fun isLoginRedirect(url: String): Boolean {
            val p = runCatching { URL(url).path.lowercase() }.getOrNull() ?: return false
            return p == "/login" || p.startsWith("/login/") || p == "/xn-sso" || p.startsWith("/xn-sso/")
        }

        /** 도구 결과·로그에서 가릴 값. 쿠키 모드면 쿠키 전체와 각 값(8자 이상)까지. */
        fun secrets(secret: String?): List<String> {
            if (secret.isNullOrEmpty()) return emptyList()
            if (!cookieAuth) return listOf(secret)
            return listOf(secret) + secret.split(';').map { it.substringAfter('=', "").trim() }.filter { it.length >= 8 }
        }
        private val COOKIE_RE = Regex("[\\u0020-\\u007e]+")

        /** 가상 eTL의 자리 표시 토큰. 실제 서버로는 절대 보내지 않는다([backendFor]). */
        const val DEMO_TOKEN = "youngmin-fake-etl-local-only"
        const val DEMO_NO_NETWORK = "가상 eTL 사용 중에는 실제 eTL에 연결하지 않아요"

        /**
         * 가상 eTL 응답기. null이 아니면 이 프로세스는 가상 eTL 모드다(앱 시작 때와 가상 eTL에 들어갈 때만 정한다).
         * 게시판·수강편람·토큰 발급처럼 이 클라이언트 밖에서 학교 서버로 나가는 코드도 이 값을 보고 멈춘다([requireReal]).
         */
        @Volatile var demo: EtlBackend? = null

        /**
         * 이 토큰으로 만든 클라이언트가 쓸 응답기(null = 실제 eTL). 모드와 토큰이 어긋나면 만들지 않는다:
         * 가상 모드에서 실제 토큰(실제 서버로 나갈 수 있음), 실제 모드에서 가상 토큰(자리 표시 값을 서버로 보내게 됨).
         */
        internal fun backendFor(token: String, demo: EtlBackend?): EtlBackend? {
            if ((token == DEMO_TOKEN) != (demo != null)) throw EtlException(if (demo != null) DEMO_NO_NETWORK else "가상 eTL이 꺼져 있어요. eTL에 다시 연결해 주세요", "fake-blocked")
            return demo
        }

        /**
         * 다른 학교 LMS 응답기를 만드는 것(토큰 → 응답기). null이 아니면 이 프로세스의 [EtlClient]는 서울대 eTL 대신 그 응답기로만 간다
         * (연세대 LearnUs 등 Moodle 학교, 앱 시작 때 `SchoolMode`가 정한다). 서울대 서버로 나가는 길은 [requireReal]이 막는다.
         */
        @Volatile var lms: ((String) -> EtlBackend)? = null
        const val LMS_ONLY = "지금 연결한 학교에서는 쓰지 않는 기능이에요"

        /** 가상 eTL·다른 학교 모드면 [EtlException]. 이 클라이언트를 거치지 않고 학교 서버로 연결을 여는 곳 바로 앞에서 부른다. */
        fun requireReal() {
            if (demo != null) throw EtlException(DEMO_NO_NETWORK, "fake-blocked")
            if (otherSchool) throw EtlException(LMS_ONLY, "fake-blocked")
        }
        const val MAX_PAGES = 20
        const val MAX_REDIRECTS = 5
        /** 연결·응답 대기. 응답 없는 요청을 20초씩 기다리던 것을 줄였다(비서의 답이 그만큼 늦어진다). */
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 10_000
        /** 파일 내려받기는 크고 느릴 수 있어 읽기 대기를 길게 둔다. */
        const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
        /** 앱 전체에서 동시에 보내는 eTL JSON 요청 수. */
        const val MAX_CONCURRENT = 3
        private val gate = java.util.concurrent.Semaphore(MAX_CONCURRENT, true)

        /** 같은 동시 요청 한도 안에서 [block]을 실행한다(게시판처럼 이 클라이언트 밖에서 eTL 호스트에 보내는 요청용). */
        fun <T> gated(block: () -> T): T {
            gate.acquire()
            try {
                return block()
            } finally {
                gate.release()
            }
        }

        fun ioKind(e: IOException): String = if (e is java.net.SocketTimeoutException) "timeout" else "network"
        const val MAX_DOWNLOAD = 300L shl 20
        private const val MAX_JSON_BODY = 16 * 1024 * 1024
        private const val MAX_ERROR_BODY = 64 * 1024
        private const val AUTH_REJECTED = "eTL이 토큰을 거부했어요(401): 만료됐거나 올바르지 않아요"
        private val TOKEN_RE = Regex("[\\u0021-\\u007e]+")
        private val XSSI = Regex("^\\s*while\\(1\\);")

        /**
         * 401 본문이 "토큰 문제"가 아니라 "이 동작/자원에 대한 권한 없음"인지.
         * eTL은 오류를 한국어로도 돌려주므로(예: "사용자에게 이 동작을 수행할 권한이 없음") 두 언어를 모두 본다.
         * 본문에 token/토큰이 들어 있으면 토큰 문제로 본다.
         */
        fun isPermissionDenied(lowerBody: String): Boolean {
            val mentionsToken = "token" in lowerBody || "토큰" in lowerBody
            val mentionsDenied = "not authorized" in lowerBody || "권한" in lowerBody
            return mentionsDenied && !mentionsToken
        }

        /** 서버가 반사한 임의의 본문을 모델·로그에 보내지 않고, 알려진 오류 종류만 안내한다. */
        fun errorHint(lowerBody: String): String {
            return when {
                isPermissionDenied(lowerBody) -> " — 서버 메시지: 사용자에게 이 동작을 수행할 권한이 없음"
                "token" in lowerBody || "토큰" in lowerBody -> " — 서버 메시지: 토큰 인증 실패"
                else -> ""
            }
        }

        internal fun sameOrigin(rawUrl: String, origin: String = canvasOrigin): Boolean = try {
            val url = URL(rawUrl)
            val base = URL(origin)
            url.userInfo == null && url.protocol.equals(base.protocol, true) && url.host.equals(base.host, true) &&
                (if (url.port < 0) url.defaultPort else url.port) == (if (base.port < 0) base.defaultPort else base.port)
        } catch (_: Exception) { false }

        private fun resolveUrl(base: String, relative: String): String = try {
            URL(URL(base), relative).toString()
        } catch (_: Exception) {
            throw EtlException("eTL 파일 주소를 해석할 수 없어요")
        }

        fun parseBody(body: String, path: String): Any {
            val s = XSSI.replace(body, "").trim()
            try {
                return if (s.startsWith("[")) JSONArray(s) else JSONObject(s)
            } catch (_: JSONException) {
                throw EtlException("읽을 수 없는 eTL 응답: $path", "parse")
            }
        }

        fun pathOnly(url: String): String = try {
            if (url.startsWith("/")) url.substringBefore('?') else URL(url).path
        } catch (_: Exception) {
            "?"
        }

        /** Link 헤더에서 rel="next" 주소를 꺼낸다. */
        fun nextLink(header: String?): String? {
            if (header.isNullOrEmpty()) return null
            for (part in header.split(",")) {
                val m = Regex("\\s*<([^>]*)>(.*)").find(part) ?: continue
                if (Regex("rel\\s*=\\s*\"?([^\";]*\\bnext\\b[^\";]*)\"?", RegexOption.IGNORE_CASE).containsMatchIn(m.groupValues[2])) {
                    return m.groupValues[1]
                }
            }
            return null
        }
    }
}

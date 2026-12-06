package kr.snu.etlassistant.etl

import kr.snu.etlassistant.onboarding.EtlLoginLogic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

/** 고려대 LMS 껍데기(2026-12-06): 쿠키는 고려대 Canvas에만, 로그인 착지 판정, 세션 끝 판정, 학교 값. */
class KoreaSchoolTest {

    @After fun reset() {
        EtlClient.canvasOrigin = EtlClient.BASE_URL
        EtlClient.cookieAuth = false
    }

    @Test fun schoolValues() {
        val k = School.KOREA
        assertEquals(k, School.byId("korea"))
        assertEquals("https://canvas.korea.ac.kr", k.origin)
        assertEquals("고려대학교 LMS", k.lmsName)
        assertEquals("https://canvas.korea.ac.kr/courses/5", k.courseUrl(5))
        assertTrue(k.cookieLogin && !k.isSnu)
        assertNull(k.moodle)
        assertNull(k.tokenSettingsUrl)
        assertFalse(k.meal)
        assertTrue(k.newFileAlerts)
        assertEquals(setOf("etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"), k.hiddenTools)
        assertTrue("고려대학교 LMS" in k.authNoticeTitle && "고려대학교 LMS" in k.authRejected("원래 문구"))
        // 받침 없는 "LMS"라 조사 바꾸기가 맞다.
        assertEquals("고려대학교 LMS가 준 분포, 고려대학교 LMS를 연결", k.lms("eTL이 준 분포, eTL을 연결"))
        assertEquals("고려대학교 LMS 읽기", k.lms("서울대 eTL(Canvas) 읽기"))
        // 고려대는 토큰을 보이지 않는다(웹 로그인, 2026-12-06 사용자 결정). 서울대 문구는 그대로.
        assertEquals("고려대학교 LMS 로그인 정보가 없어요, 고려대학교 LMS 로그인 정보, 다른 대화", k.lms("eTL 토큰이 없어요, eTL 토큰, 다른 대화"))
        assertEquals("eTL 토큰, 다른 대화", School.SNU.lms("eTL 토큰, 다른 대화"))
        assertFalse("토큰" in k.noLoginError || "토큰" in k.authNoticeTitle || "토큰" in k.authNoticeText)
        assertEquals("eTL 토큰이 저장되어 있지 않습니다. 앱에서 토큰을 먼저 저장하세요.", School.SNU.noLoginError)
        // 비서 지침: 서울대 전용 절과 숨긴 도구 항목을 빼고 학교 안내를 붙인다(eTL API 경로 절은 남긴다).
        val agents = AgentsMoodle.derive("# eTL 비서\n\n## 게시판\n- etl_boards 쓰기\n\n## eTL API 경로\n- /api/v1/courses\n- etl_syllabus 보기\n", k)
        assertTrue(agents.contains("canvas.korea.ac.kr") && agents.contains("## eTL API 경로") && agents.contains("/api/v1/courses"))
        assertFalse(agents.contains("## 게시판") || agents.contains("etl_syllabus 보기"))
    }

    @Test fun authHeaderGoesOnlyToTheCanvasHost() {
        val o = KoreaLogin.ORIGIN
        assertEquals("Cookie" to "a=1; b=2", EtlClient.authHeader("$o/api/v1/users/self", o, "a=1; b=2", cookie = true))
        assertEquals("Authorization" to "Bearer t", EtlClient.authHeader("${EtlClient.BASE_URL}/api/v1/x", EtlClient.BASE_URL, "t", cookie = false))
        for (url in listOf("https://lms.korea.ac.kr/x", "http://canvas.korea.ac.kr/x", "https://canvas.korea.ac.kr.evil.com/x",
            "https://u:p@canvas.korea.ac.kr/x", "https://canvas.korea.ac.kr:8443/x", "https://storage.example.com/signed")) {
            assertNull(url, EtlClient.authHeader(url, o, "a=1", cookie = true))
        }
    }

    @Test fun cookieShape() {
        assertTrue(EtlClient.isPlausibleCookie("_normandy_session=abc; _csrf_token=x%2By"))
        assertFalse(EtlClient.isPlausibleCookie("a=1\r\nX-Evil: 1"))
        assertFalse(EtlClient.isPlausibleCookie("noequals"))
        assertFalse(EtlClient.isPlausibleCookie(""))
        assertFalse(EtlClient.isPlausibleCookie("a=" + "x".repeat(9000)))
    }

    @Test fun secretsIncludeCookieValuesOnlyInCookieMode() {
        assertEquals(listOf("tok"), EtlClient.secrets("tok"))
        EtlClient.cookieAuth = true
        assertEquals(listOf("s=abcdefgh12; c=short", "abcdefgh12"), EtlClient.secrets("s=abcdefgh12; c=short"))
        assertEquals(emptyList<String>(), EtlClient.secrets(null))
    }

    @Test fun loginLandingDetection() {
        assertTrue(KoreaLogin.isLanding("https://canvas.korea.ac.kr/"))
        assertTrue(KoreaLogin.isLanding("https://canvas.korea.ac.kr/courses/1"))
        for (url in listOf("https://canvas.korea.ac.kr/login", "https://canvas.korea.ac.kr/login/canvas", "https://canvas.korea.ac.kr/logout",
            "https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true", "https://lms.korea.ac.kr/", "http://canvas.korea.ac.kr/",
            "https://canvas.korea.ac.kr/xn-sso/x", "https://canvas.korea.ac.kr.evil.com/", null)) {
            assertFalse(url.toString(), KoreaLogin.isLanding(url))
        }
        assertEquals(EtlLoginLogic.Nav.LOAD, KoreaLogin.navigation("https://lms.korea.ac.kr/xn-sso/gw.php"))
        assertEquals(EtlLoginLogic.Nav.LOAD, KoreaLogin.navigation("https://korea.ac.kr/"))
        assertEquals(EtlLoginLogic.Nav.BROWSER, KoreaLogin.navigation("https://myetl.snu.ac.kr/"))
        assertEquals(EtlLoginLogic.Nav.BROWSER, KoreaLogin.navigation("https://evilkorea.ac.kr/"))
        assertEquals(EtlLoginLogic.Nav.BLOCK, KoreaLogin.navigation("http://lms.korea.ac.kr/"))
        assertEquals(EtlLoginLogic.Nav.BLOCK, KoreaLogin.navigation("javascript:alert(1)"))
        assertEquals(EtlLoginLogic.Nav.EXTERNAL_APP, KoreaLogin.navigation("intent://x#Intent;scheme=kuauth;end"))
        // 서울대 규칙은 그대로.
        assertEquals(EtlLoginLogic.Nav.LOAD, EtlLoginLogic.navigation("https://nsso.snu.ac.kr/"))
        assertEquals(EtlLoginLogic.Nav.BROWSER, EtlLoginLogic.navigation("https://lms.korea.ac.kr/"))
    }

    @Test fun loginRedirectMeansSessionEnded() {
        assertTrue(EtlClient.isLoginRedirect("https://canvas.korea.ac.kr/login"))
        assertTrue(EtlClient.isLoginRedirect("https://canvas.korea.ac.kr/login/canvas"))
        assertTrue(EtlClient.isLoginRedirect("https://lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true"))
        assertFalse(EtlClient.isLoginRedirect("https://canvas.korea.ac.kr/files/1/download"))
        assertFalse(EtlClient.isLoginRedirect("https://storage.example.com/login-report.pdf"))
        assertFalse(EtlClient.isLoginRedirect("not a url"))
    }

    /** 실제 연결: 쿠키만(Authorization 없음), 401 unauthenticated와 로그인 화면 리다이렉트는 로그인 만료. */
    @Test fun cookieClientAgainstLocalServer() {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val origin = "http://127.0.0.1:${server.localPort}"
        val seen = java.util.concurrent.ConcurrentHashMap<String, String>()
        val thread = Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    val path = reader.readLine().orEmpty().split(' ').getOrElse(1) { "/" }
                    seen.clear()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        seen[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                    }
                    val (status, extra, body) = when (path) {
                        "/api/v1/users/self" -> Triple("200 OK", "", "while(1);{\"id\":7,\"name\":\"학생\"}")
                        "/api/v1/expired" -> Triple("401 Unauthorized", "", "{\"status\":\"unauthenticated\",\"errors\":[{\"message\":\"사용자 권한 필요\"}]}")
                        "/api/v1/forbidden" -> Triple("401 Unauthorized", "", "{\"status\":\"unauthorized\",\"errors\":[{\"message\":\"user not authorized to perform that action\"}]}")
                        "/api/v1/redirect" -> Triple("302 Found", "Location: $origin/login\r\n", "")
                        else -> Triple("404 Not Found", "", "{}")
                    }
                    val bytes = body.toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\n${extra}Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            EtlClient.cookieAuth = true
            val c = EtlClient("_normandy_session=abc123; log_session_id=zz", origin)
            assertEquals(7L, c.getObject("/api/v1/users/self").getLong("id"))
            assertEquals("_normandy_session=abc123; log_session_id=zz", seen["cookie"])
            assertNull(seen["authorization"])
            for (p in listOf("/api/v1/expired", "/api/v1/redirect")) {
                try { c.get(p); fail(p) } catch (e: EtlAuthException) { assertFalse(e.message!!.contains("abc123")) }
            }
            try { c.get("/api/v1/forbidden"); fail() } catch (e: EtlException) { assertEquals("forbidden", e.kind) }
            // 서울대(토큰)는 그대로 Bearer.
            EtlClient.cookieAuth = false
            EtlClient("tok-123", origin).get("/api/v1/users/self")
            assertEquals("Bearer tok-123", seen["authorization"])
            assertNull(seen["cookie"])
        } finally {
            server.close()
            thread.join(2000)
        }
    }
}

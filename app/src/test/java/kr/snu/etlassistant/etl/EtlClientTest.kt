package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EtlClientTest {

    @Test fun xssiPrefixIsStripped() {
        val obj = EtlClient.parseBody("while(1);{\"id\":1}", "/api/v1/x")
        assertEquals(1, (obj as JSONObject).getInt("id"))
        val arr = EtlClient.parseBody("  while(1);\n[{\"id\":1},{\"id\":2}]", "/api/v1/x")
        assertEquals(2, (arr as JSONArray).length())
        assertEquals(3, (EtlClient.parseBody("{\"id\":3}", "/api/v1/x") as JSONObject).getInt("id"))
    }

    @Test fun garbageBodyThrowsWithoutEchoingBody() {
        try {
            EtlClient.parseBody("<html>SECRET-ish</html>", "/api/v1/x")
            fail()
        } catch (e: EtlException) {
            assertTrue(e.message!!.contains("/api/v1/x"))
            assertTrue(!e.message!!.contains("SECRET"))
        }
    }

    @Test fun nextLinkParsing() {
        val h = "<https://myetl.snu.ac.kr/api/v1/courses?page=1&per_page=100>; rel=\"current\"," +
            "<https://myetl.snu.ac.kr/api/v1/courses?page=2&per_page=100>; rel=\"next\"," +
            "<https://myetl.snu.ac.kr/api/v1/courses?page=9&per_page=100>; rel=\"last\""
        assertEquals("https://myetl.snu.ac.kr/api/v1/courses?page=2&per_page=100", EtlClient.nextLink(h))
        assertNull(EtlClient.nextLink("<https://x/y?page=1>; rel=\"current\", <https://x/y?page=3>; rel=\"last\""))
        assertNull(EtlClient.nextLink(null))
        assertNull(EtlClient.nextLink(""))
    }

    @Test fun malformedTokenRejectedAndNotEchoed() {
        for (bad in listOf("", "has space", "탈취", "a\nb")) {
            try {
                EtlClient(bad)
                fail("accepted: $bad")
            } catch (e: EtlException) {
                assertTrue(!e.message!!.contains(bad) || bad.isEmpty())
            }
        }
        EtlClient("abc~123-OK") // 정상 형식
    }

    @Test fun onlyApiPathsAreRequested() {
        val c = EtlClient("tok-123")
        for (bad in listOf("https://evil.example/api/v1/x", "/login", "api/v1/x", "/api/v2/x")) {
            try {
                c.get(bad)
                fail("accepted: $bad")
            } catch (e: EtlException) {
                assertTrue(!e.message!!.contains("tok-123"))
            }
        }
    }

    @Test fun permissionVersusTokenFor401() {
        // 권한 없음(토큰은 유효): 영어와 한국어 모두
        assertTrue(EtlClient.isPermissionDenied("""{"status":"unauthorized","errors":[{"message":"user not authorized to perform that action"}]}"""))
        assertTrue(EtlClient.isPermissionDenied("""{"errors":[{"message":"사용자에게 이 동작을 수행할 권한이 없음"}]}"""))
        // 토큰 문제
        assertTrue(!EtlClient.isPermissionDenied("""{"errors":[{"message":"invalid access token."}]}"""))
        assertTrue(!EtlClient.isPermissionDenied("""{"errors":[{"message":"유효하지 않은 액세스 토큰입니다"}]}"""))
        assertTrue(!EtlClient.isPermissionDenied(""))
        assertTrue(!EtlClient.isPermissionDenied("unauthorized"))
    }

    @Test fun errorHintExtractsMessageOnly() {
        assertEquals(" — 서버 메시지: 사용자에게 이 동작을 수행할 권한이 없음",
            EtlClient.errorHint("""{"errors":[{"message":"사용자에게 이 동작을 수행할 권한이 없음"}]}"""))
        assertEquals("", EtlClient.errorHint("<html>x</html>"))
        assertEquals("", EtlClient.errorHint(""))
    }

    @Test fun errorHintsNeverReflectTokensOrSignedUrls() {
        for (body in listOf(
            """{"message":"invalid token Bearer SECRET-ETL-TOKEN"}""",
            """{"message":"not authorized https://myetl.snu.ac.kr/files/1?verifier=SECRET"}""",
            "SECRET-ETL-TOKEN https://storage.example/file?session_token=SECRET"
        )) {
            val hint = EtlClient.errorHint(body.lowercase())
            assertTrue(!hint.contains("secret", ignoreCase = true))
            assertTrue(!hint.contains("https://"))
            assertTrue(!hint.contains("verifier="))
        }
    }

    @Test fun originCheckUsesSchemeHostAndPortAndRejectsUserInfo() {
        assertTrue(EtlClient.sameOrigin("https://myetl.snu.ac.kr/api/v1/courses"))
        assertTrue(EtlClient.sameOrigin("https://MYETL.SNU.AC.KR:443/files/1"))
        for (url in listOf(
            "http://myetl.snu.ac.kr/api/v1/courses", "https://myetl.snu.ac.kr:8443/files/1",
            "https://myetl.snu.ac.kr.evil.example/files/1", "https://myetl.snu.ac.kr@evil.example/files/1",
            "https://attacker@myetl.snu.ac.kr/files/1", "https://evil.example/myetl.snu.ac.kr/files/1", "bad url"
        )) assertTrue(url, !EtlClient.sameOrigin(url))
    }

    @Test fun pathOnlyDropsQuery() {
        assertEquals("/files/1/download", EtlClient.pathOnly("https://myetl.snu.ac.kr/files/1/download?verifier=SECRET"))
        assertEquals("/api/v1/x", EtlClient.pathOnly("/api/v1/x?a=b"))
    }

    /** 다른 학교 LMS 응답기(연세대 LearnUs)가 꽂히면 그것으로만 가고 eTL 연결·학교 밖 연결은 막힌다. 빼면 그대로. */
    @Test fun lmsBackendTakesOverAndBlocksSchoolNetwork() {
        val seen = mutableListOf<String>()
        val backend = object : EtlBackend {
            override fun get(pathAndQuery: String): Any { seen += pathAndQuery; return JSONArray().put(JSONObject().put("id", 7)) }
            override fun download(rawUrl: String, out: java.io.OutputStream, maxBytes: Long): EtlClient.Download {
                seen += "dl"; return EtlClient.Download(0, "x")
            }
        }
        val tokens = mutableListOf<String>()
        EtlClient.lms = { tokens += it; backend }
        try {
            val c = EtlClient("learnus0123456789")
            assertEquals(listOf("learnus0123456789"), tokens)
            assertEquals(7L, c.getAll("/api/v1/courses?per_page=100").single().optLong("id"))
            c.download("https://ys.learnus.org/webservice/pluginfile.php/1/a.pdf", java.io.ByteArrayOutputStream())
            assertEquals(listOf("/api/v1/courses?per_page=100", "dl"), seen)
            try { c.get("/login"); fail() } catch (_: EtlException) {}
            try { EtlClient.requireReal(); fail() } catch (e: EtlException) { assertEquals("fake-blocked", e.kind) }
            // 가상 eTL 자리 토큰은 가상 모드가 아니면 여전히 거절된다.
            try { EtlClient(EtlClient.DEMO_TOKEN); fail() } catch (e: EtlException) { assertEquals("fake-blocked", e.kind) }
        } finally {
            EtlClient.lms = null
        }
        EtlClient.requireReal() // 빼면 원래대로
        assertNull(EtlClient.backendFor("tok-123", null))
    }
}

package kr.snu.etlassistant.etl

import kr.snu.etlassistant.etl.MoodleLogin as M
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** 연세대 LearnUs 로그인 규칙(디버그 확인 화면에서 옮김). */
class MoodleLoginTest {

    private val Y = M.YONSEI

    private val passport = "a1b2c3"
    private val token = "0123456789abcdef0123456789abcdef"
    private val priv = "PRIVATEprivate0123456789"

    private fun launchUrl(sig: String, scheme: String = "moodlemobile", withPrivate: Boolean = true): String {
        val payload = "$sig:::$token" + if (withPrivate) ":::$priv" else ""
        return "$scheme://token=" + Base64.getEncoder().encodeToString(payload.toByteArray())
    }

    @Test fun launchTokenKeepsNoPrivateToken() {
        val r = M.parseLaunch(launchUrl(M.md5Hex(Y.base + passport)), passport, listOf(Y.base))
        assertTrue(r is M.Launch.Ok)
        r as M.Launch.Ok
        assertEquals(token, r.token)
        assertTrue(r.hadPrivateToken)
        assertEquals("moodlemobile", r.scheme)
        // 결과에 privatetoken 값을 담는 자리가 없고, 로그 모양에 토큰·privatetoken이 없다.
        assertFalse(r::class.java.declaredFields.any { it.name.contains("private", ignoreCase = true) && it.type == String::class.java })
        assertFalse(token in r.toString())
        assertFalse(priv in r.toString())
        val noPriv = M.parseLaunch(launchUrl(M.md5Hex(Y.base + passport), withPrivate = false), passport, listOf(Y.base)) as M.Launch.Ok
        assertFalse(noPriv.hadPrivateToken)
    }

    @Test fun publicConfigSchemeAndSites() {
        val cfg = M.publicConfig("""[{"error":false,"data":{"wwwroot":"https://ys.learnus.org","forcedurlscheme":"ysapp","typeoflogin":1}}]""", Y)
        assertEquals("ysapp", cfg.scheme)
        assertEquals(listOf(Y.base), cfg.siteUrls)
        val bad = M.publicConfig("<html>", Y)
        assertEquals(M.DEFAULT_SCHEME, bad.scheme)
        assertEquals(listOf(Y.base), bad.siteUrls)
        assertTrue(M.launchUrl(Y, "moodle_mobile_app", passport, "moodlemobile").startsWith("https://ys.learnus.org/admin/tool/mobile/launch.php?service=moodle_mobile_app&passport="))
    }

    @Test fun launchTokenRejectsBadSignatureWithoutLeakingToken() {
        val r = M.parseLaunch(launchUrl(M.md5Hex("https://evil.example$passport")), passport, listOf(Y.base))
        assertEquals(M.Launch.Bad("서명 불일치"), r)
        assertFalse(token in r.toString())
        assertTrue(M.parseLaunch("moodlemobile://token=%%%", passport, listOf(Y.base)) is M.Launch.Bad)
        // 퍼센트 인코딩·끝 슬래시가 붙어도 푼다.
        val encoded = launchUrl(M.md5Hex(Y.base + passport), withPrivate = false).replace("=", "%3D").replaceFirst("token%3D", "token=") + "/"
        assertTrue(M.parseLaunch(encoded, passport, listOf(Y.base)) is M.Launch.Ok)
    }

    @Test fun navigation() {
        assertEquals(M.Nav.LOAD, M.navigation("https://ys.learnus.org/login.php", Y))
        assertEquals(M.Nav.LOAD, M.navigation("https://infra.yonsei.ac.kr/sso/x", Y))
        assertEquals(M.Nav.BLOCK, M.navigation("https://evil-yonsei.ac.kr/", Y))
        assertEquals(M.Nav.BLOCK, M.navigation("https://www.google.com/", Y))
        assertEquals(M.Nav.BLOCK, M.navigation("http://ys.learnus.org/", Y))
        assertEquals(M.Nav.BLOCK, M.navigation("javascript:alert(1)", Y))
        assertEquals(M.Nav.TOKEN, M.navigation("moodlemobile://token=abc", Y))
        assertEquals(M.Nav.TOKEN, M.navigation("customscheme://token=abc", Y))
        assertEquals(M.Nav.EXTERNAL_APP, M.navigation("intent://x#Intent;scheme=y;end", Y))
        assertEquals("moodlemobile:…", M.logUrl("moodlemobile://token=abc"))
        assertEquals("https://ys.learnus.org/my/", M.logUrl("https://ys.learnus.org/my/?id=1"))
        assertEquals("https://www.google.com", M.logUrl("https://www.google.com/search?q=1", hostOnly = true))
    }

    @Test fun landing() {
        assertTrue(M.isLanding("https://ys.learnus.org/", Y))
        assertTrue(M.isLanding("https://ys.learnus.org/my/", Y))
        assertFalse(M.isLanding("https://ys.learnus.org/login.php", Y))
        assertFalse(M.isLanding("https://ys.learnus.org/passni/sso/spLogin2.php", Y))
        assertFalse(M.isLanding("https://ys.learnus.org/admin/tool/mobile/launch.php?service=x", Y))
        assertFalse(M.isLanding("https://infra.yonsei.ac.kr/", Y))
        assertTrue(M.isLaunchPage("https://ys.learnus.org/admin/tool/mobile/launch.php?service=x", Y))
    }
}

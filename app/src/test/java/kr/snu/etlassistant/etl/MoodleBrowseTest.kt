package kr.snu.etlassistant.etl

import kr.snu.etlassistant.etl.MoodleBrowse.After
import kr.snu.etlassistant.etl.MoodleBrowse.Go
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodleBrowseTest {
    private val ys = MoodleLogin.YONSEI
    private val kaist = MoodleLogin.KAIST
    private val target = "https://ys.learnus.org/mod/ubboard/article.php?id=1&bwid=2"

    @Test fun routesOnlySiteHostHttps() {
        assertTrue(MoodleBrowse.opens(target, ys))
        assertFalse(MoodleBrowse.opens("http://ys.learnus.org/mod/ubboard/article.php?id=1", ys))
        assertFalse(MoodleBrowse.opens("https://www.yonsei.ac.kr/", ys)) // 학교 도메인이어도 사이트 호스트가 아니면 브라우저
        assertFalse(MoodleBrowse.opens("https://user@ys.learnus.org/", ys))
        assertFalse(MoodleBrowse.opens(target, kaist))
        assertFalse(MoodleBrowse.opens(target, null)) // 서울대·가상 eTL
    }

    @Test fun navigationRules() {
        assertEquals(Go.IN_APP, MoodleBrowse.go(target, ys))
        assertEquals(Go.IN_APP, MoodleBrowse.go("https://infra.yonsei.ac.kr/sso/login", ys))
        assertEquals(Go.BROWSER, MoodleBrowse.go("https://www.youtube.com/watch?v=x", ys))
        assertEquals(Go.BLOCK, MoodleBrowse.go("http://ys.learnus.org/", ys))
        assertEquals(Go.BLOCK, MoodleBrowse.go("https://a@evil.example/", ys))
        assertEquals(Go.BLOCK, MoodleBrowse.go("javascript:alert(1)", ys))
        assertEquals(Go.BLOCK, MoodleBrowse.go("file:///sdcard/x", ys))
        assertEquals(Go.BLOCK, MoodleBrowse.go("moodlemobile://token=abc", ys))
        assertEquals(Go.EXTERNAL_APP, MoodleBrowse.go("intent://auth#Intent;scheme=passni;end", ys))
    }

    @Test fun loginPages() {
        assertTrue(MoodleBrowse.isLoginPage("https://ys.learnus.org/login.php", ys))
        assertTrue(MoodleBrowse.isLoginPage("https://ys.learnus.org/login/index.php", ys))
        assertTrue(MoodleBrowse.isLoginPage("https://infra.yonsei.ac.kr/sso/PmSSOService", ys))
        assertTrue(MoodleBrowse.isLoginPage("https://klms.kaist.ac.kr/login/ssologin.php", kaist))
        assertFalse(MoodleBrowse.isLoginPage(target, ys))
        assertFalse(MoodleBrowse.isLoginPage("https://www.youtube.com/login.php", ys))
    }

    @Test fun afterLoginReturnsToTargetOnce() {
        val home = "https://ys.learnus.org/"
        assertEquals(After.NONE, MoodleBrowse.after(target, sawLogin = false, returned = false, target = target, site = ys)) // 로그인된 채 열림
        assertEquals(After.LOGIN, MoodleBrowse.after("https://ys.learnus.org/login.php", false, false, target, ys))
        assertEquals(After.SAVE_AND_RETURN, MoodleBrowse.after(home, sawLogin = true, returned = false, target = target, site = ys))
        assertEquals(After.SAVE, MoodleBrowse.after(home, sawLogin = true, returned = true, target = target, site = ys))
        assertEquals(After.SAVE, MoodleBrowse.after("$target#c", sawLogin = true, returned = false, target = target, site = ys)) // 원래 글로 왔으면 다시 열지 않음
        assertEquals(After.NONE, MoodleBrowse.after("https://ys.learnus.org/local/sso/callback.php", true, false, target, ys)) // SSO 처리 단계
        assertEquals(After.NONE, MoodleBrowse.after("https://www.youtube.com/", true, false, target, ys))
    }

    @Test fun cookies() {
        assertEquals(listOf("MoodleSession=abc; Path=/; Secure", "x=1; Path=/; Secure"), MoodleBrowse.seedCookies("MoodleSession=abc; x=1; junk; =v"))
        assertEquals(emptyList<String>(), MoodleBrowse.seedCookies(null))
        assertEquals("x=1; MoodleSession=new", MoodleBrowse.latestPerName("MoodleSession=old; x=1; MoodleSession=new"))
        assertEquals(null, MoodleBrowse.latestPerName(""))
    }

    @Test fun fileNames() {
        assertEquals("강의 1.pdf", MoodleBrowse.fileName("attachment; filename*=UTF-8''%EA%B0%95%EC%9D%98%201.pdf", "https://ys.learnus.org/x.php"))
        assertEquals("강의.pdf", MoodleBrowse.fileName("attachment; filename=\"%EA%B0%95%EC%9D%98.pdf\"", "https://ys.learnus.org/x.php"))
        assertEquals("a+b.hwp", MoodleBrowse.fileName("attachment; filename=\"a+b.hwp\"", "https://ys.learnus.org/x.php"))
        assertEquals("과제.docx", MoodleBrowse.fileName(null, "https://ys.learnus.org/pluginfile.php/1/mod_ubboard/attachment/2/%EA%B3%BC%EC%A0%9C.docx?forcedownload=1"))
        assertEquals(null, MoodleBrowse.fileName(null, "https://ys.learnus.org/mod/ubboard/download.php?id=3"))
    }
}

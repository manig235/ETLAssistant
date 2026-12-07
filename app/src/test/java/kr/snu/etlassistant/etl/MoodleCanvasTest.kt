package kr.snu.etlassistant.etl

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moodle → Canvas 모양 순수 규칙. */
class MoodleCanvasTest {

    private val Y = MoodleLogin.YONSEI
    private val OTHER = MoodleLogin.Site("kaist", "KAIST", "https://klms.kaist.ac.kr", listOf("kaist.ac.kr"), listOf("kaist.ac.kr"), "/login/index.php")

    @Test fun termNames() {
        assertEquals("2026_20", MoodleCanvas.term(" 2026_20_X"))
        assertEquals(null, MoodleCanvas.term("2026-20"))
        assertEquals("2026년 1학기", Y.termName("2026_10_YCA1001_01"))
        assertEquals("2026년 여름학기", Y.termName("2026_11_X"))
        assertEquals("2026년 2학기", Y.termName("2026_20_X"))
        assertEquals("2026년 겨울학기", Y.termName("2026_21_X"))
        assertEquals(null, Y.termName("2026_99_X"))
        assertEquals(null, MoodleCanvas.yearCodeTerm(null, mapOf(10 to "1학기")))
        // 규칙이 없는 사이트는 학기를 모른다.
        assertEquals(null, OTHER.termName("2026_20_X"))
        // 앱의 학기 순위가 그대로 읽는다.
        val ranks = listOf("2026_10", "2026_11", "2026_20", "2026_21").map { EtlLogic.termRank(Y.termName(it)) }
        assertEquals(listOf(20261, 20262, 20263, 20264), ranks)
    }

    @Test fun downloadUrlAddsTokenOnlyInsideSite() {
        val tk = "0123456789abcdef0123456789abcdef"
        val u = "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf?forcedownload=1&token=old"
        assertEquals(
            "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf?forcedownload=1&token=$tk",
            MoodleCanvas.withToken(u, tk, Y),
        )
        assertEquals("https://ys.learnus.org/x.php?token=$tk", MoodleCanvas.withToken("https://ys.learnus.org/x.php#frag", tk, Y))
        for (bad in listOf(
            "https://cdn.example.com/a.pdf", "http://ys.learnus.org/a.pdf", "https://ys.learnus.org.evil.com/a.pdf",
            "https://user@ys.learnus.org/a.pdf", "https://ys.learnus.org:8443/a.pdf", "https://klms.kaist.ac.kr/a.pdf", "not a url",
        )) assertEquals(bad, null, MoodleCanvas.withToken(bad, tk, Y))
        assertEquals("https://klms.kaist.ac.kr/a.pdf?token=$tk", MoodleCanvas.withToken("https://klms.kaist.ac.kr/a.pdf", tk, OTHER))

        assertEquals(
            "https://ys.learnus.org/webservice/pluginfile.php/5/mod_ubfile/content/0/a.pdf?forcedownload=1",
            MoodleCanvas.webserviceUrl("https://ys.learnus.org/pluginfile.php/5/mod_ubfile/content/0/a.pdf?forcedownload=1", Y),
        )
        assertEquals(null, MoodleCanvas.webserviceUrl(u, Y))
        assertEquals(null, MoodleCanvas.webserviceUrl("https://evil.example/pluginfile.php/5/a.pdf", Y))
    }

    @Test fun moodleErrorsMapToAppErrors() {
        fun err(code: String, msg: String = "홍길동 secret token=abc") = MoodleCanvas.moodleError(JSONObject().put("exception", "x").put("errorcode", code).put("message", msg), "core_x", "LearnUs")
        assertTrue(err("invalidtoken") is EtlAuthException)
        assertTrue(err("accessexception", "Invalid token - token expired") is EtlAuthException)
        assertEquals("forbidden", err("accessexception", "Access control exception")!!.kind)
        assertEquals("forbidden", err("nopermissions")!!.kind)
        assertEquals("forbidden", err("requireloginerror")!!.kind)
        assertEquals("http-404", err("invalidrecord")!!.kind)
        assertEquals("http-404", err("invalidparameter")!!.kind)
        assertEquals("error", err("weird code!")!!.kind)
        for (e in listOf(err("invalidtoken"), err("nopermissions"), err("weird code!"))) {
            assertFalse(e!!.message, "홍길동" in e.message!! || "abc" in e.message!!)
            assertTrue(e.message, "core_x" in e.message!! && "LearnUs" in e.message!!)
        }
        assertEquals(null, MoodleCanvas.moodleError(JSONObject().put("courses", 1), "f", "LearnUs"))
        assertEquals(null, MoodleCanvas.moodleError(org.json.JSONArray(), "f", "LearnUs"))
    }

    /** KAIST idnumber `YYYY_N_과목코드_분반`(N 1·2·3·4 = 봄·여름·가을·겨울, 추정). */
    @Test fun kaistTermsAndLatestCourses() {
        val k = MoodleLogin.KAIST
        assertEquals("2026년 2학기", k.termName("2026_3_CS.10001_"))
        assertEquals("2026년 1학기", k.termName("2026_1_MAS.10001_A"))
        assertEquals("2025년 2학기", k.termName("2025_3_EE.20001_AB"))
        assertEquals("2026년 여름학기", k.termName("2026_2_X"))
        assertEquals("2026년 겨울학기", k.termName("2026_4_X"))
        assertEquals(null, k.termName("2026_5_X"))
        assertEquals(null, k.termName("CS.10001_2026_3")) // shortname 꼴은 학기로 읽지 않는다
        // 연세대 코드는 KAIST 표에 없다(서로 섞이지 않는다).
        assertEquals(null, k.termName("2026_20_X"))
        assertEquals(null, MoodleLogin.YONSEI.termName("2026_3_CS.10001_"))
        // 앱의 학기 순위 → 최신 학기 과목만.
        fun c(id: Long, idnumber: String) = MoodleCanvas.course(JSONObject().put("id", id).put("fullname", "과목$id").put("idnumber", idnumber), null, k)
        val now = EtlLogic.currentCourses(listOf(c(1, "2026_1_MAS.10001_A"), c(2, "2026_3_CS.10001_"), c(3, "2025_3_EE.20001_AB"), c(4, "2026_3_EE.20001_AB")))
        assertEquals(listOf(2L, 4L), now.map { it.optLong("id") })
        assertEquals("https://klms.kaist.ac.kr/course/view.php?id=2", now[0].optString("html_url"))
    }
}

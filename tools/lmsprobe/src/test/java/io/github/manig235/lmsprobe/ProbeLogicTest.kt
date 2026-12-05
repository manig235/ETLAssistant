package io.github.manig235.lmsprobe

import io.github.manig235.lmsprobe.ProbeLogic as P
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ProbeLogicTest {

    private val K = P.KAIST
    private val passport = "a1b2c3"
    private val token = "0123456789abcdef0123456789abcdef"
    private val priv = "PRIVATEprivate0123456789"

    private fun launchUrl(sig: String, scheme: String = "moodlemobile") =
        "$scheme://token=" + Base64.getEncoder().encodeToString("$sig:::$token:::$priv".toByteArray())

    @Test fun launchTokenSignature() {
        val ok = P.parseLaunch(launchUrl(P.md5Hex(K.base + passport)), passport, listOf(K.base))
        assertTrue(ok is P.Launch.Ok)
        assertEquals(token, (ok as P.Launch.Ok).token)
        assertEquals(priv, ok.privateToken)
        assertFalse(token in ok.toString())
        assertFalse(priv in ok.toString())
        assertEquals(P.Launch.Bad("서명 불일치"), P.parseLaunch(launchUrl(P.md5Hex("https://evil.example" + passport)), passport, listOf(K.base)))
        assertEquals(P.Launch.Bad("base64 아님"), P.parseLaunch("moodlemobile://token=@@@", passport, listOf(K.base)))
        assertEquals(P.Nav.TOKEN, P.navigation(launchUrl("x"), K))
    }

    @Test fun boardsFromContents() {
        val sections = JSONArray().put(JSONObject().put("modules", JSONArray()
            .put(JSONObject().put("modname", "courseboard").put("name", "Q&A").put("url", "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=1"))
            .put(JSONObject().put("modname", "courseboard").put("name", "공지").put("url", "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=2"))
            .put(JSONObject().put("modname", "courseboard").put("name", "x").put("url", "https://evil.example/mod/courseboard/view.php?id=3"))
            .put(JSONObject().put("modname", "forum").put("name", "News").put("url", "https://klms.kaist.ac.kr/mod/forum/view.php?id=4"))))
        val b = P.boards(sections, K)
        assertEquals(2, b.size)
        assertEquals("https://klms.kaist.ac.kr/mod/courseboard/view.php?id=2", b[BoardHtml.noticeIndex(b.map { it.first })].second)
        val courses = JSONArray().put(JSONObject().put("id", 5).put("startdate", 100)).put(JSONObject().put("id", 6).put("startdate", 200))
        assertEquals(listOf(6L, 5L), P.coursesLatestFirst(courses))
    }

    @Test fun navigationPerSchool() {
        assertEquals(P.Nav.LOAD, P.navigation("https://sso.kaist.ac.kr/auth/login", K))
        assertEquals(P.Nav.BLOCK, P.navigation("https://ys.learnus.org/", K))
        assertEquals(P.Nav.BLOCK, P.navigation("http://klms.kaist.ac.kr/", K))
        assertEquals(P.Nav.BLOCK, P.navigation("https://kaist.ac.kr.evil.com/", K))
        assertEquals(P.Nav.EXTERNAL_APP, P.navigation("intent://x#Intent;scheme=foo;end", K))
        assertTrue(K.isSso("sso.kaist.ac.kr"))
        assertFalse(K.isSso("klms.kaist.ac.kr"))
        assertTrue(P.isLanding("https://klms.kaist.ac.kr/my/", K))
        assertFalse(P.isLanding("https://klms.kaist.ac.kr/login/ssologin.php", K))
        assertEquals(P.Nav.LOAD, P.navigation("https://infra.yonsei.ac.kr/sso", P.YONSEI))
    }

    @Test fun pathShapeDropsQueryAndIds() {
        assertEquals("https://sso.kaist.ac.kr/auth/{n}/login", P.pathShape("https://sso.kaist.ac.kr/auth/123/login;jsessionid=ABCDEF?user=hong&t=999"))
        assertEquals("https://x.kaist.ac.kr/{x}", P.pathShape("https://x.kaist.ac.kr/abc123456def"))
        assertEquals("intent:…", P.pathShape("intent://foo"))
    }

    @Test fun shapeOf() {
        assertEquals("AAA9999-99-99", P.shapeOf("CSE1234-01-26"))
        assertEquals("aa가?", P.shapeOf("ab회!"))
    }

    @Test fun publicConfigBlockedAndOk() {
        val blocked = P.publicConfig(403, "<html><title> Request Blocked </title>secret</html>", K)
        assertEquals(listOf("public config: HTTP 403 JSON 아님(51자, 제목 'Request Blocked')"), blocked.lines)
        val ok = P.publicConfig(200, """[{"error":false,"data":{"wwwroot":"https://klms.kaist.ac.kr","typeoflogin":1,"launchurl":"https://klms.kaist.ac.kr/x","enablemobilewebservice":1,"identityproviders":[{"name":"KAIST SSO"}]}}]""", K)
        val text = ok.lines.joinToString("\n")
        assertTrue(text, "typeoflogin=1" in text && "wwwroot 같음" in text && "identityproviders 1개" in text)
        assertFalse(text, "KAIST SSO" in text)
        assertEquals(listOf(K.base), ok.siteUrls)
    }

    @Test fun resultLinesHaveNoValues() {
        val secrets = listOf("홍길동", "20231234", "회로이론", "CSE1234", "과제1", "87.5", "https://klms.kaist.ac.kr/mod", "hong@kaist.ac.kr", "1700000000", "secretmsg")
        val err = P.rest(200, """{"exception":"moodle_exception","errorcode":"invalidtoken","message":"홍길동 secretmsg"}""")
        assertEquals("HTTP 200 오류 errorcode=invalidtoken exception=moodle_exception", err.summary)
        val info = P.rest(200, """{"release":"4.1 (Build: 1)","fullname":"홍길동","username":"20231234","userid":5,
            "functions":[{"name":"core_course_get_contents"},{"name":"mod_assign_get_assignments"}]}""")
        val courses = JSONArray("""[{"id":11,"fullname":"회로이론","shortname":"CSE1234","idnumber":"20231234","startdate":1700000000},
            {"id":12,"fullname":"x","shortname":"CSE1234_2","idnumber":null,"startdate":1}]""")
        val assigns = JSONObject("""{"courses":[{"id":11,"assignments":[{"id":1,"name":"과제1","intro":"https://klms.kaist.ac.kr/mod"}]}]}""")
        val contents = JSONArray("""[{"name":"회로이론","modules":[{"modname":"resource","name":"과제1","url":"https://klms.kaist.ac.kr/mod"},{"modname":"assign"},{"modname":"resource"}]}]""")
        val grades = JSONObject("""{"grades":[{"courseid":11,"grade":"87.5","rawgrade":"87.5"}]}""")
        val out = (P.siteInfoLines(info.data as JSONObject) + P.courseLines(courses) +
            listOf(P.assignmentLine(assigns), P.contentsLine(contents), P.gradesLine(grades), err.summary)).joinToString("\n")
        for (s in secrets) assertFalse("값이 결과에 나옴: $s\n$out", s in out)
        assertTrue(out, "release=4.1 (Build: 1), 함수 2개" in out)
        assertTrue(out, "core_course_get_contents: 예" in out && "gradereport_overview_get_course_grades: 아니오" in out)
        assertTrue(out, "AAA9999 ×1" in out && "99999999 ×1" in out && "빈 값 1" in out)
        assertTrue(out, "과제 1개" in out && "모듈 3개: resource=2, assign=1" in out && "과목 성적 1개" in out)
        assertEquals(11L, P.latestCourse(courses))
    }

    @Test fun formBody() {
        val f = P.restBody("tok", "mod_assign_get_assignments", JSONObject().put("courseids", JSONArray(listOf(1L, 2L))))
        assertEquals("wstoken=tok&wsfunction=mod_assign_get_assignments&courseids%5B0%5D=1&courseids%5B1%5D=2", f)
    }
}

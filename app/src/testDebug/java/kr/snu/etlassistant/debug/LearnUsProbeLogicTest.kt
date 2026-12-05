package kr.snu.etlassistant.debug

import kr.snu.etlassistant.debug.LearnUsProbeLogic as L
import kr.snu.etlassistant.etl.MoodleCanvas
import kr.snu.etlassistant.etl.MoodleLogin as M
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

// 디버그 소스셋 클래스라 testDebug에 둔다(app/src/test에 두면 release 단위 테스트 컴파일이 깨진다).
class LearnUsProbeLogicTest {

    private val Y = L.YONSEI
    private val K = L.KAIST

    private val passport = "a1b2c3"
    private val token = "0123456789abcdef0123456789abcdef"
    private val priv = "PRIVATEprivate0123456789"

    private fun launchUrl(sig: String, scheme: String = "moodlemobile", withPrivate: Boolean = true): String {
        val payload = "$sig:::$token" + if (withPrivate) ":::$priv" else ""
        return "$scheme://token=" + Base64.getEncoder().encodeToString(payload.toByteArray())
    }

    @Test fun launchTokenWithValidSignature() {
        val r = L.parseLaunch(launchUrl(M.md5Hex(Y.base + passport)), passport, listOf(Y.base))
        assertTrue(r is L.Launch.Ok)
        r as L.Launch.Ok
        assertEquals(token, r.token)
        assertEquals(priv, r.privateToken)
        assertTrue(r.hadPrivateToken)
        assertEquals("moodlemobile", r.scheme)
        // 로그에 찍히는 모양에 토큰·privatetoken이 없다.
        assertFalse(token in r.toString())
        assertFalse(priv in r.toString())
    }

    @Test fun summaryKeepsKeysAndCountsButNoValues() {
        val body = """{"courses":[
            {"id":12345,"fullname":"회로이론","shortname":"EEE2001","assignments":[{"id":1,"name":"과제1","grade":87.5,"intro":"https://ys.learnus.org/x"}]},
            {"id":67890,"fullname":"자료구조","assignments":[{"id":2,"name":"과제2","grade":null},{"id":3,"name":"과제3","duedate":1700000000}]}
          ],"byname":{"홍길동":{"studentid":"2021123456"},"2021987654":1},"ok":true}"""
        val s = L.summarizeRest(body).summary
        for (v in listOf("12345", "회로이론", "EEE2001", "과제1", "87.5", "https", "홍길동", "2021123456", "2021987654", "1700000000")) {
            assertFalse("값이 요약에 나옴: $v / $s", v in s)
        }
        assertTrue(s, "courses:[2]{" in s)
        assertTrue(s, "assignments:[3]{" in s)
        assertTrue(s, "fullname:str" in s)
        assertTrue(s, "grade:null|num" in s)
        assertTrue(s, "duedate:num" in s)
        assertTrue(s, "byname:{#:" in s)
        assertTrue(s, "ok:bool" in s)
    }

    @Test fun errorsShowOnlyCodes() {
        val rest = L.summarizeRest("""{"exception":"moodle_exception","errorcode":"invalidtoken","message":"홍길동 secret","debuginfo":"x"}""")
        assertEquals(null, rest.data)
        assertEquals("error errorcode=invalidtoken exception=moodle_exception", rest.summary)
        val ajax = L.summarizeAjax("""[{"error":true,"exception":{"errorcode":"servicenotavailable","message":"m"}}]""")
        assertEquals("error errorcode=servicenotavailable exception=?", ajax.summary)
        val ok = L.summarizeAjax("""[{"error":false,"data":{"courses":[{"id":5,"fullname":"과목"}]}}]""")
        assertEquals("{courses:[1]{fullname:str,id:num}}", ok.summary)
        assertEquals(listOf(5L), L.ids((ok.data as JSONObject).getJSONArray("courses")))
        assertEquals("JSON 아님(6자)", L.summarizeRest("<html>").summary)
    }

    @Test fun publicConfigAndSiteInfo() {
        val cfg = L.publicConfig(
            """[{"error":false,"data":{"wwwroot":"https://ys.learnus.org","httpswwwroot":"https://ys.learnus.org","typeoflogin":1,
            "launchurl":"https://ys.learnus.org/admin/tool/mobile/launch.php","enablemobilewebservice":0,"warnings":[]}}]""",
            Y,
        )
        assertEquals(M.DEFAULT_SCHEME, cfg.scheme)
        assertEquals(listOf(Y.base), cfg.siteUrls)
        assertTrue(cfg.lines.joinToString("\n"), cfg.lines.any { "typeoflogin=1" in it })
        assertTrue(cfg.lines.any { "identityproviders=(없음)" in it })

        val info = JSONObject("""{"release":"3.9.4 (Build: 1)","fullname":"홍길동","functions":[{"name":"core_course_get_contents"},{"name":"local_ubion_course_get_vods"},{"name":"bad name"}]}""")
        val names = L.functionNames(info)
        assertEquals(listOf("core_course_get_contents", "local_ubion_course_get_vods"), names)
        assertEquals(listOf("local_ubion_course_get_vods"), L.ubionNames(names))
        assertEquals("3.9.4 (Build: 1)", L.release(info))
    }

    @Test fun formAndSesskey() {
        val args = JSONObject().put("courseids", org.json.JSONArray(listOf(1L, 2L))).put("courseid", 7)
        val f = L.form(args).split("&").toSet()
        assertEquals(setOf("courseids%5B0%5D=1", "courseids%5B1%5D=2", "courseid=7"), f)
        assertEquals("AbC123xyz", L.sesskey("""M.cfg = {"wwwroot":"x","sesskey":"AbC123xyz","x":1};"""))
        assertEquals(null, L.sesskey("<html></html>"))
    }

    // ---- 2차 확인 ----

    @Test fun courseFactsCountOnly() {
        val now = 1_780_000_000L
        val courses = JSONArray(
            """[
            {"id":1,"idnumber":"YCA1001-01-00","shortname":"회로이론(01)","startdate":${now - 100},"enddate":${now + 100}},
            {"id":2,"idnumber":"2026-2-EEE3101-02-00","shortname":"EEE3101-02-00","startdate":0,"enddate":0},
            {"id":3,"idnumber":"","shortname":"secret course","startdate":${now - 10},"enddate":0},
            {"id":4,"idnumber":null,"shortname":"MAT2001-01-00","startdate":${now + 50},"enddate":${now + 500}}
            ]"""
        )
        val out = L.courseFacts(courses, now).joinToString("\n")
        for (v in listOf("YCA1001", "EEE3101", "회로이론", "secret", "MAT2001", "2026")) assertFalse("값이 나옴: $v\n$out", v in out)
        assertTrue(out, "idnumber: 앞이 학정번호 꼴 1, 중간에 학정번호 꼴 1, 빈 값 2, 그 밖 0" in out)
        assertTrue(out, "shortname: 앞이 학정번호 꼴 2, 중간에 학정번호 꼴 0, 빈 값 0, 그 밖 2" in out)
        assertTrue(out, "AAA9999-99-99×1" in out)
        assertTrue(out, "가가가가(99)×1" in out)
        assertTrue(out, "startdate=0 1, enddate=0 2, 오늘이 start~end 안 1, 시작 지났고 end=0 2" in out)
    }

    private val contents = listOf(
        JSONArray(
            """[{"id":0,"name":"일반","modules":[
                {"id":11,"modname":"ubboard","name":"공지사항","url":"https://ys.learnus.org/mod/ubboard/view.php?id=11","instance":5},
                {"id":12,"modname":"resource","name":"강의자료1.pdf","url":"https://ys.learnus.org/mod/resource/view.php?id=12"}]},
              {"id":1,"name":"1주차","modules":[
                {"id":13,"modname":"vod","name":"1강 영상","url":"https://ys.learnus.org/mod/vod/view.php?id=13","customdata":"{}"},
                {"id":14,"modname":"resource","name":"강의자료2.pdf"}]}]"""
        ),
        JSONArray("""[{"id":0,"modules":[{"id":21,"modname":"ubboard","name":"Q&A","url":"https://ys.learnus.org/mod/ubboard/view.php?id=21"},{"id":22,"modname":"Bad Name!"}]}]"""),
    )

    @Test fun moduleCounts() {
        assertEquals(listOf("resource" to 2, "ubboard" to 2, "#" to 1, "vod" to 1), L.modCounts(contents))
        val samples = L.nonStandardSamples(contents)
        assertEquals(setOf("#", "ubboard", "vod"), samples.keys)
        val shape = L.summarize(samples.getValue("vod"))
        assertEquals("{customdata:str,id:num,modname:str,name:str,url:str}", shape)
        assertEquals("https://ys.learnus.org/mod/ubboard/view.php?id=11", L.moduleLinks(contents, "ubboard", Y).firstOrNull()?.second)
        assertEquals(null, L.moduleLinks(contents, "forum", Y).firstOrNull()?.second)
    }

    @Test fun assignmentWithDue() {
        val r = JSONObject("""{"courses":[{"id":1,"assignments":[{"id":7,"duedate":0}]},{"id":2,"assignments":[{"id":8,"duedate":1700000000},{"id":9,"duedate":1}]}]}""")
        assertEquals(8L, L.assignmentWithDue(r))
        assertEquals(null, L.assignmentWithDue(JSONObject("""{"courses":[]}""")))
        assertEquals(null, L.assignmentWithDue(null))
    }

    @Test fun linkPatternKeepsOnlyPathAndQueryKeys() {
        val page = "https://ys.learnus.org/mod/ubboard/view.php?id=11"
        assertEquals("/mod/ubboard/article.php?bwid&id", L.linkPattern("article.php?id=11&amp;bwid=98765", page))
        assertEquals("/mod/ubboard/view.php?id&page", L.linkPattern("/mod/ubboard/view.php?id=11&page=2#top", page))
        assertEquals("/pluginfile.php/…", L.linkPattern("https://ys.learnus.org/pluginfile.php/123/mod_ubboard/attachment/9/홍길동_성적.xlsx", page))
        assertEquals("/user/{n}/{x}", L.linkPattern("/user/2021123456/Kim.Name", page))
        assertEquals("(외부)", L.linkPattern("https://evil.example/a?token=1", page))
        assertEquals("javascript:", L.linkPattern("javascript:void(0)", page))
        assertEquals("#", L.linkPattern("#", page))
        assertEquals("/", L.linkPattern("https://ys.learnus.org/", page))
    }

    @Test fun htmlSummaryHasNoValues() {
        val html = """<html><head><title>회로이론: 공지사항</title>
            <script>require(['mod_ubboard/list'], function(){}); var u="/mod/ubboard/action.php"; var name="홍길동";</script></head><body>
            <h2>공지사항 SECRETBOARD</h2>
            <table class="table"><thead><tr><th>번호</th><th>제목</th></tr></thead><tbody>
            <tr><td>3</td><td><a href="article.php?id=11&amp;bwid=98765">중간고사 안내 MIDTERM</a></td><td>김교수</td><td>2026.10.01</td></tr>
            <tr><td>2</td><td><a href="article.php?id=11&amp;bwid=98764">과제 공지</a></td><td>조교</td><td>2026-09-20</td></tr>
            </tbody></table>
            <ul class="pagination"><li><a href="view.php?id=11&page=2">2</a></li></ul>
            <a href="https://ys.learnus.org/pluginfile.php/1/mod_ubboard/attachment/98765/score_2021123456.xlsx">첨부</a>
            </body></html>"""
        val out = L.htmlSummary(html, "https://ys.learnus.org/mod/ubboard/view.php?id=11").joinToString("\n")
        for (v in listOf("회로이론", "공지사항", "SECRETBOARD", "MIDTERM", "중간고사", "김교수", "조교", "홍길동", "98765", "2021123456", "score_", "2026.10.01", "2026-09-20")) {
            assertFalse("값이 나옴: $v\n$out", v in out)
        }
        assertTrue(out, "table 1개, tr 3개" in out)
        assertTrue(out, "2 /mod/ubboard/article.php?bwid&id" in out)
        assertTrue(out, "yyyy.mm.dd 1개, yyyy-mm-dd 1개" in out)
        assertTrue(out, "pagination 클래스 있음, page 쿼리 링크 1개" in out)
        assertTrue(out, "/mod/ubboard/ .php: action.php" in out)
        assertTrue(out, "AMD mod_ubboard/: mod_ubboard/list" in out)
        assertEquals("tool_mobile/autologinkeygenerationlockout", L.htmlErrorCode("""<a href="https://docs.moodle.org/35/en/error/tool_mobile/autologinkeygenerationlockout">"""))
        assertEquals("#,MOODLEID1_,MoodleSession", L.cookieNames(listOf("MoodleSession", "MOODLEID1_", "weird=value", "MoodleSession")))
    }

    // ---- 학교별 사이트 ----

    @Test fun siteHostsPerSchool() {
        assertEquals(Y, L.site(null))
        assertEquals(K, L.site("kaist"))
        assertEquals(Y, L.site("yonsei"))
        assertEquals(null, L.site("snu"))
        assertEquals("klms.kaist.ac.kr", K.host)
        // KLMS 진입점은 SSO 로그인 시작 경로(sso.kaist.ac.kr로 넘어감, kaist.ac.kr 하위라 허용).
        assertEquals("https://klms.kaist.ac.kr/login/ssologin.php", K.loginUrl)
        assertEquals(M.Nav.LOAD, M.navigation("https://sso.kaist.ac.kr/auth/login", K))
        assertTrue(K.isSso("sso.kaist.ac.kr"))
        assertFalse(M.isLanding(K.loginUrl, K))
        assertEquals("https://klms.kaist.ac.kr/webservice/rest/server.php?moodlewsrestformat=json", K.restUrl)
        // 연세대 저장 자리는 그대로(이미 저장한 토큰), KAIST는 따로.
        assertEquals("learnus_probe_key" to "learnus_probe", Y.keyAlias to Y.prefs)
        assertTrue(K.keyAlias != Y.keyAlias && K.prefs != Y.prefs)

        assertEquals(M.Nav.LOAD, M.navigation("https://klms.kaist.ac.kr/login/index.php", K))
        assertEquals(M.Nav.LOAD, M.navigation("https://iam2.kaist.ac.kr/", K))
        assertEquals(M.Nav.BLOCK, M.navigation("https://ys.learnus.org/", K))
        assertEquals(M.Nav.BLOCK, M.navigation("https://evilkaist.ac.kr/", K))
        assertEquals(M.Nav.BLOCK, M.navigation("https://klms.kaist.ac.kr.evil.com/", K))
        assertEquals(M.Nav.BLOCK, M.navigation("https://klms.kaist.ac.kr/", Y))
        assertTrue(K.isSso("iam2.kaist.ac.kr"))
        assertFalse(K.isSso("klms.kaist.ac.kr"))
        assertTrue(Y.isSso("infra.yonsei.ac.kr"))
        assertFalse(Y.isSso("ys.learnus.org"))
        assertTrue(M.isLanding("https://klms.kaist.ac.kr/my/", K))
        assertFalse(M.isLanding("https://klms.kaist.ac.kr/login/index.php", K))
        assertFalse(M.isLanding("https://ys.learnus.org/my/", K))
        assertFalse(M.isLanding("https://klms.kaist.ac.kr:8443/my/", K))
        assertTrue(M.isLaunchPage("https://klms.kaist.ac.kr/admin/tool/mobile/launch.php?x=1", K))
        assertFalse(M.isLaunchPage("https://ys.learnus.org/admin/tool/mobile/launch.php", K))
        assertEquals(listOf(K.base), L.publicConfig("<html>", K).siteUrls)
    }

    @Test fun blockedPageShowsTitleOnly() {
        val waf = L.summarizeAjax("""<html><head><title>Request Blocked</title></head><body>id 123456 홍길동</body></html>""").summary
        assertTrue(waf, "title='Request Blocked'" in waf)
        assertFalse(waf, "123456" in waf || "홍길동" in waf)
    }

    // ---- 저장한 토큰으로 다시 확인 ----

    @Test fun eventCountsOnlyNames() {
        val ev = JSONArray(
            """[{"name":"1강 영상 시청 기한","modulename":"vod","eventtype":"close","url":"https://ys.learnus.org/x"},
               {"name":"과제1 마감","modulename":"assign","eventtype":"due"},{"modulename":"vod","eventtype":"close"},
               {"modulename":"Bad Name","eventtype":null}]"""
        )
        val m = L.countBy(ev, "modulename")
        assertEquals("vod=2, #=1, assign=1", m)
        assertEquals("close=2, (없음)=1, due=1", L.countBy(ev, "eventtype"))
        assertEquals("(0개)", L.countBy(JSONArray(), "eventtype"))
    }

    @Test fun coursesGroupedByTermLatestFirst() {
        val courses = JSONArray(
            """[{"id":1,"idnumber":"2026_10_YCA1001_01","fullname":"회로이론"},{"id":2,"idnumber":"2026_20_EEE3101_02"},
               {"id":3,"idnumber":"2025_20_MAT2001"},{"id":4,"idnumber":"2026_20_CSI2100"},{"id":5,"idnumber":""},
               {"id":6,"idnumber":null},{"id":7,"idnumber":"YCA1001-01-00"},{"id":8,"idnumber":"2026_201"},{"id":0,"idnumber":"2027_10"},
               {"id":9,"idnumber":"2026_99_X"}]"""
        )
        val g = L.coursesByTerm(courses)
        assertEquals(listOf("2026_20", "2026_10", "2026_99", "2025_20", null), g.map { it.first })
        assertEquals(listOf(2L, 4L), g[0].second)
        assertEquals(listOf(5L, 6L, 7L, 8L), g.last().second)
        // 로그에 나가는 키는 연도_학기뿐.
        val keys = g.joinToString { "${it.first}=${it.second.size}" }
        for (v in listOf("YCA1001", "EEE3101", "MAT2001", "CSI2100", "회로이론")) assertFalse(keys, v in keys)
        assertEquals("2026_20", MoodleCanvas.term(" 2026_20_X"))
        assertEquals(null, MoodleCanvas.term("2026-20"))
    }

    private val fileContents = JSONArray(
        """[{"modules":[{"id":1,"modname":"ubfile","name":"no file","contents":[]}]},
           {"modules":[{"id":2,"modname":"vod","name":"1강"},
             {"id":3,"modname":"ubfile","name":"1주차 자료","contents":[{"filename":"홍길동_hw1.pdf","filesize":1234,
               "fileurl":"https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/week3/%ED%99%8D_hw1.pdf?forcedownload=1"}]}]}]"""
    )

    @Test fun firstFileAndVod() {
        val f = L.firstFile(fileContents, "ubfile")!!
        assertTrue(f.url.endsWith("forcedownload=1"))
        assertEquals(1234L, f.size)
        assertFalse(f.toString().contains("pluginfile"))
        assertEquals(2L, L.firstModule(fileContents, "vod")!!.getLong("id"))
        assertEquals(null, L.firstFile(fileContents, "resource"))
    }

    @Test fun fileUrlShapeHidesValues() {
        val tk = "0123456789abcdef0123456789abcdef"
        val raw = "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/week3/%ED%99%8D_hw1.pdf?forcedownload=1&token=$tk"
        val s = L.fileUrlShape(raw, Y)
        assertEquals("https://ys.learnus.org/webservice/pluginfile.php/{n}/mod_ubfile/content/{n}/{x}/<name>?forcedownload&token", s)
        for (v in listOf(tk, "555", "week3", "hw1", "%ED")) assertFalse("값이 나옴: $v / $s", v in s)
        assertEquals("https://ys.learnus.org/login/index.php", L.fileUrlShape("https://ys.learnus.org/login/index.php", Y))
        assertEquals("https://cdn.example.com", L.fileUrlShape("https://cdn.example.com/a/secret.pdf?sig=$tk", Y))
        assertEquals("moodlemobile:…", L.fileUrlShape("moodlemobile://token=$tk", Y))
    }

    @Test fun sniffAndMediaType() {
        assertEquals("PDF", L.sniff("%PDF-1.7".toByteArray()))
        assertEquals("ZIP", L.sniff(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14)))
        assertEquals("기타", L.sniff("<htm".toByteArray()))
        assertEquals("기타", L.sniff(byteArrayOf(0x25, 0x50)))
        assertEquals("application/pdf", L.mediaType("application/pdf; name=\"홍길동_hw1.pdf\""))
        assertEquals("text/html", L.mediaType("Text/HTML;charset=utf-8"))
        assertEquals("Content-Type 없음", L.mediaType(null))
        assertEquals("Content-Type 이상함", L.mediaType("홍길동"))
    }

    @Test fun vodFactsKeysOnly() {
        val vod = JSONObject(
            """{"id":2,"modname":"vod","name":"1강 홍길동 교수","url":"https://ys.learnus.org/mod/vod/view.php?id=2",
               "customdata":"{\"timeclose\":1780000000,\"progress\":\"95%\"}",
               "dates":[{"label":"마감:","timestamp":1780000000,"dataid":"timeclose"},{"label":"열림:","timestamp":1}]}"""
        )
        val out = L.vodFacts(vod).joinToString("\n")
        for (v in listOf("홍길동", "1780000000", "95%", "마감", "열림", "view.php")) assertFalse("값이 나옴: $v\n$out", v in out)
        assertTrue(out, "customdata: JSON {progress:str,timeclose:num}" in out)
        assertTrue(out, "dates: 2개, dataid timeclose,(없음)" in out)
        assertTrue(L.vodFacts(JSONObject("""{"modname":"vod"}""")).joinToString().contains("customdata: 없음"))
    }
}

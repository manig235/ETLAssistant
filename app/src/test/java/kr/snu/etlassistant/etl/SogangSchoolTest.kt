package kr.snu.etlassistant.etl

import kr.snu.etlassistant.onboarding.EtlLoginLogic
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * 서강대학교 eClass(ILOS, 2026-12-19): 학교 값, 로그인 착지, 요청 허용 표, 세션 끝 판정, 화면 조각 읽기, Canvas 경로 바꾸기.
 * 조각은 학생 브라우저 골격 보고서(`docs/sogang.md`)의 태그·class 구조를 따라 손으로 만든 것이다(실제 글은 본 적 없음).
 */
class SogangSchoolTest {

    @Before @After fun reset() {
        IlosBackend.reset()
        IlosBackend.detailStore = null
        IlosBackend.onCookieChange = null
        EtlClient.cookieAuth = false
    }

    // ---- 학교 값·로그인 -------------------------------------------------------------------

    @Test fun schoolValues() {
        val s = School.SOGANG
        assertEquals(s, School.byId("sogang"))
        assertEquals("서강대학교 eClass", s.lmsName)
        assertEquals("https://cyber.sogang.ac.kr", s.origin)
        assertEquals(IlosLogin.MAIN_URL, s.courseUrl(5))
        assertTrue(s.cookieLogin && !s.isSnu && !s.canvasApi)
        assertTrue(School.SNU.canvasApi && School.KOREA.canvasApi && !School.YONSEI.canvasApi)
        assertEquals(IlosLogin, s.cookieSite)
        assertEquals(KoreaLogin, School.KOREA.cookieSite)
        assertNull(School.SNU.cookieSite)
        assertFalse(s.meal || s.newFileAlerts)
        assertTrue("etl_get" in s.hiddenTools && "etl_syllabus" in s.hiddenTools && "etl_boards" in s.hiddenTools && "snu_menu" in s.hiddenTools)
        assertEquals("서강대", s.ssoName)
        assertEquals("SG", s.emblem)
        assertEquals("서강대학교", s.schoolName)
        // "eClass"는 받침 없이 읽힌다.
        assertEquals("서강대학교 eClass가 준 분포, 서강대학교 eClass 로그인 정보를 확인", s.lms("eTL이 준 분포, eTL 토큰을 확인"))
        assertFalse("토큰" in s.noLoginError || "토큰" in s.authNoticeTitle)
        // 비서 지침: 서울대 전용 절과 eTL API 경로 절(범용 GET 숨김)을 빼고 ILOS 안내를 붙인다.
        val agents = AgentsMoodle.derive("# eTL 비서\n\n## 게시판\n- etl_boards 쓰기\n\n## eTL API 경로\n- /api/v1/courses\n\n## 말투\n- 해요체\n", s)
        assertTrue(agents.contains("ILOS") && agents.contains("cyber.sogang.ac.kr") && agents.contains("## 말투"))
        assertFalse(agents.contains("## 게시판") || agents.contains("## eTL API 경로"))
    }

    @Test fun loginNavigationAndLanding() {
        assertEquals(EtlLoginLogic.Nav.LOAD, IlosLogin.navigation(IlosLogin.START_URL))
        assertEquals(EtlLoginLogic.Nav.LOAD, IlosLogin.navigation("https://saint.sogang.ac.kr/irj/portal"))
        assertEquals(EtlLoginLogic.Nav.BROWSER, IlosLogin.navigation("https://www.google.com/"))
        assertEquals(EtlLoginLogic.Nav.BROWSER, IlosLogin.navigation("https://sogang.ac.kr.evil.com/"))
        assertEquals(EtlLoginLogic.Nav.BLOCK, IlosLogin.navigation("http://cyber.sogang.ac.kr/ilos/main/main_form.acl"))
        assertEquals(EtlLoginLogic.Nav.BLOCK, IlosLogin.navigation("javascript:alert(1)"))
        assertTrue(IlosLogin.isLanding("https://cyber.sogang.ac.kr/ilos/main/main_form.acl"))
        assertTrue(IlosLogin.isLanding("https://cyber.sogang.ac.kr/ilos/main/main_form.acl?x=1"))
        for (u in listOf(IlosLogin.START_URL, "https://eclass.sogang.ac.kr/ilos/main/main_form.acl", "http://cyber.sogang.ac.kr/ilos/main/main_form.acl",
            "https://u:p@cyber.sogang.ac.kr/ilos/main/main_form.acl", "https://cyber.sogang.ac.kr:8443/ilos/main/main_form.acl", null)) {
            assertFalse("$u", IlosLogin.isLanding(u))
        }
        // JSESSIONID는 Path=/ilos라 쿠키는 /ilos 아래 주소로 읽는다.
        assertTrue(IlosLogin.cookieUrl.startsWith("https://cyber.sogang.ac.kr/ilos/"))
    }

    @Test fun cookieValuesAreRedacted() {
        EtlClient.cookieAuth = true
        val cookie = "JSESSIONID=ABCDEF0123456789; fromSaint=Y; SCOUTER=x7s2h7p97ah7ds"
        assertTrue(EtlClient.isPlausibleCookie(cookie))
        val secrets = EtlClient.secrets(cookie)
        assertTrue(cookie in secrets && "ABCDEF0123456789" in secrets && "x7s2h7p97ah7ds" in secrets)
    }

    // ---- 허용 표 -------------------------------------------------------------------------

    @Test fun allowList() {
        val ok = IlosBackend::allowed
        assertTrue(ok("POST", "/ilos/cls/st/co/eclass_room2.acl", setOf("KJKEY", "returnData", "returnURI", "encoding")))
        assertTrue(ok("POST", "/ilos/cls/st/notice/notice_list.acl", setOf("display", "SCH_VALUE", "ODR", "encoding")))
        assertTrue(ok("POST", "/ilos/cls/st/co/efile_list.acl", setOf("ud", "ky", "pf_st_flag", "CONTENT_SEQ", "encoding")))
        assertTrue(ok("GET", "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=1&encoding=utf-8", emptySet()))
        assertTrue(ok("GET", "/ilos/co/efile_download.acl?FILE_SEQ=1&CONTENT_SEQ=2", emptySet()))
        // 표에 없는 칸, 다른 방식, 표에 없는 경로
        assertFalse(ok("POST", "/ilos/cls/st/notice/notice_list.acl", setOf("display", "BRD_ID")))
        assertFalse(ok("GET", "/ilos/cls/st/co/eclass_room2.acl", emptySet()))
        assertFalse(ok("POST", "/ilos/main/main_form.acl", setOf("encoding")))
        assertFalse(ok("PUT", "/ilos/cls/st/activity/activity_list.acl", emptySet()))
        // 쓰기·읽음 표시·활동 핑·쪽지·로그아웃은 막는다.
        for (p in listOf("/ilos/co/activity_continue_update.acl", "/ilos/cls/st/notice/notice_confirm.acl", "/ilos/cls/st/co/cmmt_insert.acl",
            "/ilos/cls/st/report/report_delete.acl", "/ilos/cls/st/report/report_submit_check.acl", "/ilos/co/artl_autosave.acl",
            "/ilos/message/msg_send_form.acl", "/ilos/lo/logout.acl", "/ilos/cls/st/board/open_material_insert_pop.acl",
            "/ilos/cls/st/qna/qna_update_pop.acl", "/ilos/co/../cls/st/co/eclass_room2.acl", "/other/eclass_room2.acl")) {
            assertFalse(p, ok("POST", p, setOf("encoding")))
            assertFalse(p, ok("GET", p, emptySet()))
        }
        // 표의 모든 경로가 쓰기 낱말 검사를 통과한다(표에 실수로 넣어도 걸러진다는 뜻이기도 하다).
        for (p in IlosBackend.POST_ALLOW.keys) assertTrue(p, ok("POST", p, IlosBackend.POST_ALLOW[p]!!))
        for (p in IlosBackend.GET_ALLOW) assertTrue(p, ok("GET", p, emptySet()))
    }

    // ---- 세션 끝 -------------------------------------------------------------------------

    @Test fun sessionEnded() {
        // 익명 GET /ilos/main/main_form.acl 응답(2026-12-19, 공개 문구).
        val script = """<script type="text/javascript">
alert("접속이 종료 되었습니다. 다시 로그인 하세요.");
try {
  window.top.location.href="/ilos/main/member/login_form.acl";
} catch (e) {
  window.top.location.href="/ilos/main/member/login_form.acl";
}
</script>"""
        assertTrue(IlosParse.sessionEnded(200, null, script))
        // 익명 POST eclass_room2.acl 응답 모양.
        assertTrue(IlosParse.sessionEnded(200, null, "\n\n{\"isError\":true,\"message\":\"Session has been disconnected.\",\"messageCode\":\"E_NOSESSION\",\"count\":0}"))
        assertTrue(IlosParse.sessionEnded(302, "https://cyber.sogang.ac.kr/ilos/main/member/login_form.acl", null))
        assertTrue(IlosParse.sessionEnded(302, "https://saint.sogang.ac.kr/", null))
        assertFalse(IlosParse.sessionEnded(200, null, MAIN))
        assertFalse(IlosParse.sessionEnded(200, null, "{\"isError\":false,\"lectType\":\"1\",\"returnURL\":\"/ilos/cls/st/submain/submain_form.acl\"}"))
    }

    // ---- 화면 조각 -----------------------------------------------------------------------

    @Test fun parseCourses() {
        val cs = IlosParse.courses(MAIN)
        assertEquals(2, cs.size)
        assertEquals("KJ0000000000001A", cs[0].kj)
        assertEquals("회로이론", cs[0].name)
        assertEquals("EEE2001-01", cs[0].code)
        assertEquals("2026년 2학기", IlosParse.termName(cs[0].year, cs[0].termCode, cs[0].termText))
        assertEquals("Intro to CS", cs[1].name) // card_title 없으면 title
        assertEquals("2026년 1학기", IlosParse.termName("2026", "1", null))
        assertEquals("2026년 동계", IlosParse.termName("2026", "W", "계절"))
        assertEquals("2026년", IlosParse.termName("2026", "9", null))
        assertNull(IlosParse.termName(null, "2", null))
        assertEquals(EtlLogic.termRank("2026년 2학기"), EtlLogic.termRank(IlosParse.termName("2026", "2", null)))
    }

    @Test fun parseActivities() {
        val acts = IlosParse.activities(ACTIVITIES)
        assertEquals(listOf("lecture_material", "report", "report", "zoom"), acts.map { it.type })
        val material = acts[0]
        assertEquals("501", material.num)
        assertEquals(2, material.attachments)
        assertEquals(1, material.week)
        val done = acts[1]
        assertTrue(done.isReport && done.submitted)
        assertEquals("7001", done.num)
        assertEquals("과제 1", done.title)
        val todo = acts[2]
        assertFalse(todo.submitted) // not_submit
        assertEquals("7002", todo.num) // id가 숫자가 아니면 onclick 인자
        assertTrue(todo.unread)
        assertFalse(acts[3].submitted) // submit_check도 not_submit도 없으면 미제출
    }

    @Test fun parseDates() {
        val d = LocalDate.of(2026, 12, 10)
        assertEquals(listOf(d to LocalTime.of(15, 21)), IlosParse.dateTimes("2026.12.10 오후 3:21"))
        assertEquals(listOf(d to LocalTime.of(15, 21)), IlosParse.dateTimes("2026-12-10 15:21:30"))
        assertEquals(listOf(d to LocalTime.of(0, 5)), IlosParse.dateTimes("2026.12.10 오전 12:05"))
        assertEquals(listOf(d to LocalTime.of(23, 59)), IlosParse.dateTimes("2026년 12월 10일 (목) 23:59"))
        assertEquals(listOf(d to null), IlosParse.dateTimes("2026.12.10"))
        assertEquals(2, IlosParse.dateTimes("2026.12.01 09:00 ~ 2026.12.10 23:59").size)
        assertEquals(Instant.parse("2026-12-10T14:59:59Z"), IlosParse.instant(d to null, endOfDay = true))
    }

    @Test fun parseReport() {
        val r = IlosParse.report(REPORT)
        assertEquals("과제 1 보고서", r.title)
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), r.start) // 09:00 KST
        assertEquals(Instant.parse("2026-12-10T14:59:00Z"), r.due) // 23:59 KST, 지각 칸은 무시
        assertEquals(20.0, r.points)
        assertTrue(r.text.startsWith("설명 첫 줄") && "둘째 줄" in r.text && "제출 내용" !in r.text)
        assertEquals(mapOf("ud" to "stu01", "ky" to "KJ0000000000001A", "pf_st_flag" to "2", "CONTENT_SEQ" to "88001"), r.efile!!.fields)
        // 마감 칸이 따로 있으면 그 값.
        val explicit = IlosParse.report("""<table class="bbsview"><tr><th>마감일</th><td>2026.11.30 오후 6:00</td></tr></table>""")
        assertEquals(Instant.parse("2026-11-30T09:00:00Z"), explicit.due)
        assertNull(explicit.efile)
    }

    @Test fun parseNotices() {
        val rows = IlosParse.notices(NOTICES)
        assertEquals(2, rows.size)
        assertEquals("1234567", rows[0].num)
        assertEquals("중간고사 안내", rows[0].title)
        assertTrue(rows[0].unread && !rows[1].unread)
        assertEquals(Instant.parse("2026-12-09T06:21:00Z"), rows[0].postedAt)
        assertFalse(IlosParse.hasEmptyMarker(NOTICES))
        assertTrue(IlosParse.hasEmptyMarker("""<div class="empty_content list_error_msg font_headline5">등록된 글이 없습니다</div>"""))
        val v = IlosParse.notice(NOTICE_VIEW)
        assertEquals("중간고사 안내", v.title)
        assertEquals("김교수", v.writer)
        assertEquals(Instant.parse("2026-12-09T06:21:00Z"), v.postedAt)
        assertTrue(v.text.contains("12월 15일") && v.text.contains("\n"))
        assertEquals("99001", v.efile!!.fields["CONTENT_SEQ"])
    }

    @Test fun parseFiles() {
        val files = IlosParse.efiles(EFILES)
        assertEquals(1, files.size) // 이름 링크와 받기 아이콘은 같은 파일
        assertEquals("1주차 강의자료.pdf", files[0].name)
        assertEquals("2.1MB", files[0].sizeText)
        assertEquals("5551", files[0].fileSeq)
        assertTrue(files[0].path.startsWith("/ilos/co/efile_download.acl?FILE_SEQ=5551"))
        assertNull(IlosParse.downloadPath("https://evil.example.com/ilos/co/efile_download.acl?x"))
        assertNull(IlosParse.downloadPath("/ilos/co/other.acl"))
        assertEquals(2202009L, IlosParse.sizeBytes("2.1MB"))
    }

    @Test fun stableIds() {
        assertEquals(7001L, IlosParse.stableId("7001"))
        val kj = IlosParse.stableId("KJ0000000000001A")
        assertEquals(kj, IlosParse.stableId("KJ0000000000001A"))
        assertTrue(kj >= IlosParse.HASHED_BASE && kj < (1L shl 53)) // JS 정수 안
        assertTrue(IlosParse.stableId("1234567890123") >= IlosParse.HASHED_BASE) // 13자리 숫자는 해시
    }

    // ---- 응답기 ---------------------------------------------------------------------------

    private class Fake(val routes: (String, String, String?) -> Pair<Int, String>) : IlosBackend.Transport {
        val log = mutableListOf<String>()
        val cookies = mutableListOf<String>()
        var setCookie: List<String> = emptyList()
        override fun send(method: String, url: String, cookie: String, form: String?): IlosBackend.Response {
            assertTrue(url.startsWith("https://cyber.sogang.ac.kr/ilos/"))
            val path = url.removePrefix(IlosLogin.ORIGIN)
            log += "$method ${path.substringBefore('?')}"
            cookies += cookie
            val (code, body) = routes(method, path, form)
            val sc = setCookie.also { setCookie = emptyList() }
            val type = if (path.startsWith(IlosParse.DOWNLOAD_PATH) && code == 200 && !body.startsWith("<")) "application/pdf" else "text/html;charset=utf-8"
            return IlosBackend.Response(code, if (code in 300..399) body else null, type, sc, ByteArrayInputStream(body.toByteArray()))
        }
    }

    private fun site(method: String, path: String, form: String?): Pair<Int, String> {
        val p = path.substringBefore('?')
        return when {
            method == "GET" && p == IlosLogin.MAIN_PATH -> 200 to MAIN
            p == "/ilos/cls/st/co/eclass_room2.acl" -> 200 to "{\"isError\":false,\"lectType\":\"1\",\"returnURL\":\"/ilos/cls/st/submain/submain_form.acl\"}"
            p == "/ilos/cls/st/activity/activity_list.acl" -> 200 to ACTIVITIES
            p == "/ilos/cls/st/notice/notice_list.acl" -> 200 to NOTICES
            p == "/ilos/cls/st/notice/notice_view_pop.acl" -> 200 to NOTICE_VIEW
            p == "/ilos/cls/st/report/report_view_form.acl" -> 200 to REPORT
            p == IlosBackend.MATERIAL_VIEW -> 200 to REPORT.replace("88001", "88002")
            p == "/ilos/cls/st/co/efile_list.acl" -> 200 to EFILES
            p == IlosParse.DOWNLOAD_PATH -> 200 to "%PDF-1.4 hello"
            else -> 404 to ""
        }
    }

    private val cookie = "JSESSIONID=SECRETSESSION0001; fromSaint=Y"
    private val kjId get() = IlosParse.stableId("KJ0000000000001A")

    @Test fun canvasPaths() {
        val t = Fake(::site)
        val b = IlosBackend(cookie, t)
        val courses = b.get("/api/v1/courses?enrollment_state=active&include[]=term&per_page=100") as JSONArray
        assertEquals(2, courses.length())
        assertEquals(kjId, courses.getJSONObject(0).getLong("id"))
        assertEquals("2026년 2학기", courses.getJSONObject(0).getJSONObject("term").getString("name"))
        assertEquals(1, EtlLogic.currentCourses((0 until courses.length()).map { courses.getJSONObject(it) }).size) // 1학기 과목은 지난 학기

        val assigns = b.get("/api/v1/courses/$kjId/assignments?include[]=submission&order_by=due_at&per_page=100") as JSONArray
        assertEquals(2, assigns.length())
        val a = assigns.getJSONObject(0)
        assertEquals(7001L, a.getLong("id"))
        assertEquals("2026-12-10T14:59:00Z", a.getString("due_at"))
        assertTrue(EtlLogic.isSubmitted(a))
        assertFalse(EtlLogic.isSubmitted(assigns.getJSONObject(1)))
        // 과목 화면 요청은 강의실에 들어간 다음에만.
        val enter = t.log.indexOf("POST /ilos/cls/st/co/eclass_room2.acl")
        assertTrue(enter >= 0 && enter < t.log.indexOf("POST /ilos/cls/st/activity/activity_list.acl"))
        assertTrue(t.log.indexOf("GET /ilos/cls/st/report/report_view_form.acl") > enter)
        assertTrue(t.cookies.all { it == cookie })

        // 공지는 같은 과목 묶음에서 이미 받아 둔 목록 + 본문. 기간 밖은 뺀다.
        val before = t.log.size
        val anns = b.get("/api/v1/announcements?context_codes[]=course_$kjId&start_date=2026-12-01&end_date=2026-12-20&per_page=50") as JSONArray
        assertEquals(1, anns.length())
        val n = anns.getJSONObject(0)
        assertEquals("course_$kjId", n.getString("context_code"))
        assertTrue(n.getBoolean("body_opened") && n.getString("message").contains("12월 15일"))
        assertEquals("김교수", n.getJSONObject("author").getString("display_name"))
        assertFalse(t.log.drop(before).contains("POST /ilos/cls/st/notice/notice_list.acl")) // 5분 안이면 목록을 다시 받지 않는다

        // 파일: 첨부가 있는 활동의 보기 화면 → 첨부 목록 → 받기.
        val files = b.get("/api/v1/courses/$kjId/files?per_page=100") as JSONArray
        assertEquals(1, files.length())
        val f = files.getJSONObject(0)
        assertEquals(5551L, f.getLong("id"))
        assertEquals(f.toString(), (b.get("/api/v1/files/5551") as JSONObject).toString())
        val out = ByteArrayOutputStream()
        val d = b.download(f.getString("url"), out, 1L shl 20)
        assertEquals("%PDF-1.4 hello", out.toString())
        assertEquals(14L, d.bytes)
        // 모르는 경로는 404(다른 호스트로 넘기지 않음), 밖 주소는 받지 않는다.
        assertEquals("http-404", runCatching { b.get("/api/v1/users/self/activity_stream") }.exceptionOrNull().let { (it as EtlException).kind })
        assertTrue(runCatching { b.download("https://evil.example.com/ilos/co/efile_download.acl?FILE_SEQ=1", out, 100) }.isFailure)
    }

    @Test fun sessionEndBecomesAuthErrorWithoutCookie() {
        val t = Fake { m, p, f -> if (p.startsWith(IlosLogin.MAIN_PATH)) 200 to "<script>window.top.location.href=\"/ilos/main/member/login_form.acl\";</script>" else site(m, p, f) }
        try {
            IlosBackend(cookie, t).get("/api/v1/users/self")
            fail()
        } catch (e: EtlAuthException) {
            assertFalse(e.message!!.contains("SECRETSESSION0001"))
            assertTrue(e.message!!.contains("다시 로그인"))
        }
        // 강의실 들어가기 JSON의 E_NOSESSION도.
        IlosBackend.reset()
        val t2 = Fake { m, p, f -> if (p.startsWith("/ilos/cls/st/co/eclass_room2.acl")) 200 to "{\"isError\":true,\"messageCode\":\"E_NOSESSION\"}" else site(m, p, f) }
        assertTrue(runCatching { IlosBackend(cookie, t2).get("/api/v1/courses/$kjId/assignments") }.exceptionOrNull() is EtlAuthException)
    }

    @Test fun enterFailureIsNotAuth() {
        val t = Fake { m, p, f -> if (p.startsWith("/ilos/cls/st/co/eclass_room2.acl")) 200 to "{\"isError\":true,\"messageCode\":\"E_NOAUTH\"}" else site(m, p, f) }
        val e = runCatching { IlosBackend(cookie, t).get("/api/v1/courses/$kjId/assignments") }.exceptionOrNull()
        assertTrue(e is EtlException && e !is EtlAuthException && e.kind == "forbidden")
    }

    @Test fun downloadRefusesErrorPagesAndOffsiteRedirects() {
        val f = Fake { m, p, form -> if (p.startsWith(IlosParse.DOWNLOAD_PATH)) 200 to "<script>alert('권한이 없습니다');history.back();</script>" else site(m, p, form) }
        val url = IlosLogin.ORIGIN + "/ilos/co/efile_download.acl?FILE_SEQ=1&CONTENT_SEQ=2"
        val e = runCatching { IlosBackend(cookie, f).download(url, ByteArrayOutputStream(), 100) }.exceptionOrNull()
        assertTrue(e is EtlException && (e as EtlException).kind == "http-403")
        IlosBackend.reset()
        val r = Fake { m, p, form -> if (p.startsWith(IlosParse.DOWNLOAD_PATH)) 302 to "https://files.example.com/x.pdf" else site(m, p, form) }
        val e2 = runCatching { IlosBackend(cookie, r).download(url, ByteArrayOutputStream(), 100) }.exceptionOrNull()
        assertTrue(e2 is EtlException && "밖" in e2.message!!)
        assertEquals(1, r.log.size) // 밖 주소로는 요청하지 않았다
    }

    @Test fun requestBudget() {
        val t = Fake(::site)
        val b = IlosBackend(cookie, t)
        var budget: EtlException? = null
        for (i in 0..IlosBackend.MAX_REQUESTS) {
            // 과제 하나는 부를 때마다 보기 화면을 새로 연다(요청 1번).
            budget = runCatching { b.get("/api/v1/courses/$kjId/assignments/7001") }.exceptionOrNull() as? EtlException
            if (budget != null) break
        }
        assertEquals("budget", budget?.kind)
        assertEquals(IlosBackend.MAX_REQUESTS, t.log.size)
    }

    @Test fun detailStoreSkipsRecentReports() {
        val mem = HashMap<String, String>()
        IlosBackend.detailStore = object : IlosBackend.DetailStore {
            override fun get(key: String) = mem[key]
            override fun put(key: String, value: String) { mem[key] = value }
        }
        val t = Fake(::site)
        IlosBackend(cookie, t).get("/api/v1/courses/$kjId/assignments")
        assertEquals(2, t.log.count { it == "GET /ilos/cls/st/report/report_view_form.acl" })
        assertNotNull(mem["rt:7001"])
        // 새 프로세스(메모리 기억 없음): 하루 안에 읽은 과제는 다시 열지 않고 남긴 마감을 쓴다.
        IlosBackend.reset()
        val t2 = Fake(::site)
        val list = IlosBackend(cookie, t2).get("/api/v1/courses/$kjId/assignments") as JSONArray
        assertEquals(0, t2.log.count { it.contains("report_view_form") })
        assertEquals("2026-12-10T14:59:00Z", list.getJSONObject(0).getString("due_at"))
    }

    @Test fun rotatedCookieIsMergedAndReported() {
        var saved: String? = null
        IlosBackend.onCookieChange = { saved = it }
        val t = Fake(::site)
        t.setCookie = listOf("JSESSIONID=NEWSESSION0002; Path=/ilos; HttpOnly")
        val b = IlosBackend(cookie, t)
        b.get("/api/v1/courses")
        b.get("/api/v1/courses/$kjId/assignments")
        assertTrue(t.cookies.last().contains("JSESSIONID=NEWSESSION0002") && !t.cookies.last().contains("SECRETSESSION0001"))
        assertEquals("JSESSIONID=NEWSESSION0002; fromSaint=Y", saved)
    }

    companion object {
        val MAIN = """<html><body><section class="body"><div class="term_wrap"><p class="font_subtitle1 container_subtitle">2학기</p>
<ul class="main_card_list">
<li><a id="kj_1" class="sub_open" href="javascript:void(0);" onclick="eclassRoom('KJ0000000000001A'); return false;" title="회로이론(EEE2001-01)" kj="KJ0000000000001A" kj_year="2026" kj_term="2" kj_auth="S" target="_self">
<div class="card_top"><div class="top_text_wrap"><div class="card_title font_subtitle1">회로이론</div><div class="card_info font_caption3">EEE2001-01</div><div class="card_text font_subtitle5">김교수</div></div></div>
<div class="card_bottom"><div class="progress_bottom"><script>lectureProgressView(1);</script></div></div></a></li>
</ul></div>
<div class="term_wrap"><p class="container_subtitle">지난 학기</p><ul><li><a id="kj_2" class="sub_open" title="Intro to CS" kj="KJ0000000000002B" kj_year="2026" kj_term="1" kj_auth="S">
<div class="card_info">CSE1001</div></a></li></ul></div></section></body></html>"""

        val ACTIVITIES = """<html><body><div class="error_message font_subtitle2">등록된 활동이 없습니다.</div>
<div id="activity_week_1" class="activity_week font_subtitle5" data-week="1">1주차</div>
<a id="class_menu_lecture_material_501" class="activity activity_lecture_material week_1 status_3" href="#" onclick="viewActivityPage('lecture_material','501','1', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon lecture_material">자료</span><div class="submit_check_outer"><div class="submit_check"></div></div></div>
<div class="activity_title font_subtitle2">Lecture 1</div></div><div class="activity_attach_container"><div class="font_subtitle5 file">2</div></div></a>
<a id="class_menu_report_7001" class="activity activity_report1 week_2 status_3" href="#" onclick="viewActivityPage('report','7001','2', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon report1">과제</span><div class="submit_check_outer"><div class="submit_check"></div></div></div>
<div class="activity_title font_subtitle2">과제 1</div></div><div class="activity_info_container"><div class="activity_info"><div class="activity_info_title">마감</div><div class="activity_info_text">종료</div></div></div></a>
<a id="class_menu_report_x" class="activity activity_report1 week_3 status_2 not_submit" href="#" onclick="viewActivityPage('report', '7002', '3', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon report1">과제</span><div class="submit_check_outer"></div></div>
<div class="activity_title font_subtitle2 unread">과제 2</div></div></a>
<a id="class_menu_zoom_9" class="activity activity_zoom week_3 status_3" href="#" onclick="viewActivityPage('zoom','9','3', event);">
<div class="activity_top"><div class="activity_title font_subtitle2">Zoom</div></div></a>
</body></html>"""

        val REPORT = """<html><head><script>
function fileList(){ ${'$'}.ajax({url:"/ilos/cls/st/co/efile_list.acl", type:"POST", data:{ ud : "stu01", ky : "KJ0000000000001A", pf_st_flag : "2", CONTENT_SEQ : "88001", encoding : "utf-8" }}); }
</script></head><body><section class="container"><article class="article"><div class="view_header"><div class="view_title_wrap"><div class="view_title"><span class="font_headline2">과제 1 보고서</span></div></div></div>
<div class="view_body"><table class="bbsview"><caption>과제 정보</caption><tbody>
<tr><th scope="row">제출방식</th><td class="font_body2">파일</td></tr>
<tr><th scope="row">배점</th><td class="font_body2">20점</td></tr>
<tr><th scope="row">제출기간</th><td><div class="font_body2">2026.12.01 09:00 ~ 2026.12.10 23:59</div></td></tr>
<tr><th scope="row">지각제출기간</th><td><div class="font_body2">2026.12.10 23:59 ~ 2026.12.12 23:59</div></td></tr>
<tr><td class="textviewer font_body1" colspan="2"><div class="editor_content"><p>설명 첫 줄</p><p>둘째 줄</p></div><div id="tbody_file" class="attach_container"></div></td></tr>
</tbody></table></div>
<div class="view_body" id="submit_form"><div class="inner_content_wrap"><div class="font_body2 content editor_content"><p>제출 내용</p></div></div></div></article></section></body></html>"""

        val NOTICES = """<html><body>
<button class="board_list_wrap" type="button" onclick="noticeViewPop('1234567');" data-num="1234567"><div class="is_read unread"></div>
<div class="board_list"><div class="board_list_top"><div class="board_title"><div class="font_subtitle1">중간고사 안내</div></div><div class="board_text font_body1">시험은 12월 15일 ...</div></div></div>
<div class="board_list_bottom"><div class="board_list_bottom_left"><div class="board_list_info"><div class="board_list_title">조회</div><div class="board_list_text">12</div></div></div>
<div class="board_list_bottom_right"><div class="reg_info font_caption1">2026.12.09 오후 3:21</div></div></div></button>
<button class="board_list_wrap" type="button" onclick="noticeViewPop('1234500');" data-num="1234500"><div class="is_read"></div>
<div class="board_list"><div class="board_title"><div class="font_subtitle1">개강 안내</div></div><div class="board_text">첫 수업</div></div>
<div class="reg_info">2026-09-01 10:00:00</div></button>
<div class="file_paging"><button class="paging_num_btn on">1</button></div></body></html>"""

        val NOTICE_VIEW = """<html><head><script>${'$'}.ajax({url:"/ilos/cls/st/co/efile_list.acl", data:{ud:'stu01', ky:'KJ0000000000001A', pf_st_flag:'2', CONTENT_SEQ:'99001', encoding:'utf-8'}});</script></head><body>
<header class="dialog_header"><div class="view_title_wrap"><div class="view_title"><span class="font_headline2">중간고사 안내</span></div></div></header>
<article class="dialog_contents"><table class="bbsview"><tbody>
<tr><th scope="row">작성자</th><td>김교수</td></tr><tr><th scope="row">작성일</th><td>2026.12.09 오후 3:21</td></tr>
<tr><th scope="row">공지종료일</th><td><div>2026.12.31</div></td></tr><tr><th scope="row">조회수</th><td class="count"><span class="view">12</span></td></tr>
<tr><td class="textviewer font_body2" colspan="2"><div class="editor_content"><p>시험은<br>12월 15일 10시입니다.</p></div></td></tr>
</tbody></table></article></body></html>"""

        val EFILES = """<html><body><div class="attach_title font_subtitle2">첨부파일</div><ul class="attach_list"><li><div class="file_icon icon_PDF"></div>
<div class="file_info_wrap"><div class="file_info"><div class="file_title">
<a class="font_subtitle3 file_down" href="/ilos/co/efile_download.acl?FILE_SEQ=5551&amp;CONTENT_SEQ=88001&amp;ky=KJ0000000000001A&amp;ud=stu01&amp;pf_st_flag=2" target="file_down" title="파일 다운로드">1주차 강의자료.pdf</a>
<span class="font_caption1 file_size">2.1MB</span></div>
<div class="attach_button_wrap"><a class="icon_download attach_button_icon" href="/ilos/co/efile_download.acl?FILE_SEQ=5551&amp;CONTENT_SEQ=88001&amp;ky=KJ0000000000001A&amp;ud=stu01&amp;pf_st_flag=2" title="파일 다운로드"><span class="hidden_txt">파일 다운로드</span></a></div>
</div></div></li></ul><iframe name="file_down"></iframe></body></html>"""
    }
}

package kr.snu.etlassistant.etl

import kr.snu.etlassistant.notify.SnapshotFetcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.time.Instant

/** Moodle(연세대 LearnUs) → Canvas 모양 응답기. 키 이름은 디버그 확인 화면의 키 구조 로그와 같은 모양. */
class MoodleBackendTest {

    private val site = MoodleLogin.YONSEI
    private val tk = "0123456789abcdef0123456789abcdef"
    private val now = Instant.parse("2026-11-20T03:00:00Z")
    private fun sec(iso: String) = Instant.parse(iso).epochSecond

    /** 가짜 HTTP: 함수 이름 → 응답. 부른 함수와 받은 주소를 기록한다. */
    private inner class Fake : MoodleBackend.Transport {
        val calls = mutableListOf<String>()
        val forms = mutableListOf<Map<String, String>>()
        val gets = mutableListOf<String>()
        val rest = mutableMapOf<String, (Map<String, String>) -> Any>()
        val files = mutableMapOf<String, MoodleBackend.Response>()

        override fun post(url: String, form: String): Pair<Int, String> {
            assertEquals(site.restUrl, url)
            val args = form.split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val fn = args.getValue("wsfunction")
            calls += fn
            forms += args
            return 200 to (rest[fn]?.invoke(args) ?: JSONObject().put("exception", "x").put("errorcode", "invalidparameter")).toString()
        }

        override fun get(url: String): MoodleBackend.Response {
            gets += url
            return files[url.substringBefore('?')] ?: MoodleBackend.Response(404, null, "text/html", ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun fixture(): Fake = Fake().apply {
        rest["core_webservice_get_site_info"] = { JSONObject().put("userid", 77).put("fullname", "홍 길동").put("firstname", "길동").put("sitename", "LearnUs") }
        rest["core_enrol_get_users_courses"] = {
            JSONArray()
                .put(JSONObject().put("id", 11).put("fullname", "자료구조").put("shortname", "CSI2103-01").put("idnumber", "2026_20_CSI2103_01"))
                .put(JSONObject().put("id", 12).put("fullname", "선형대수").put("shortname", "MAT2001-02").put("idnumber", "2026_20_MAT2001_02"))
                .put(JSONObject().put("id", 5).put("fullname", "지난 학기").put("shortname", "X").put("idnumber", "2026_10_X"))
                .put(JSONObject().put("id", 6).put("fullname", "비교과").put("shortname", "Y").put("idnumber", "2026_99_Y"))
        }
        rest["gradereport_overview_get_course_grades"] = { JSONObject().put("grades", JSONArray().put(JSONObject().put("courseid", 11).put("grade", "88.00"))) }
        rest["mod_assign_get_assignments"] = { a ->
            val cid = a.getValue("courseids[0]").toLong()
            val list = if (cid != 11L) JSONArray() else JSONArray()
                // 제출함(늦게), 파일 제한
                .put(assign(101, 9101, "과제1", sec("2026-11-18T14:59:00Z"), configs = listOf(
                    cfg("file", "enabled", "1"), cfg("file", "filetypeslist", ".pdf, .hwp document"), cfg("onlinetext", "enabled", "0"))))
                // 초안 → 미제출(마감 지남 → 누락)
                .put(assign(102, 9102, "과제2", sec("2026-11-19T14:59:00Z")))
                // 채점됨
                .put(assign(103, 9103, "과제3", sec("2026-11-10T14:59:00Z")))
                // 마감 없음, 제출 없음 과제
                .put(assign(104, 9104, "읽기", 0, nosub = true))
            JSONObject().put("courses", JSONArray().put(JSONObject().put("id", cid).put("assignments", list))).put("warnings", JSONArray())
        }
        rest["gradereport_user_get_grade_items"] = {
            JSONObject().put("usergrades", JSONArray().put(JSONObject().put("gradeitems", JSONArray()
                .put(JSONObject().put("itemname", "과제3").put("itemtype", "mod").put("itemmodule", "assign").put("iteminstance", 103).put("cmid", 9103)
                    .put("graderaw", 9.5).put("gradeformatted", "9.50").put("grademax", 10))
                .put(JSONObject().put("itemname", "과제1").put("itemtype", "mod").put("itemmodule", "assign").put("iteminstance", 101).put("cmid", 9101)
                    .put("graderaw", JSONObject.NULL).put("gradeformatted", "-").put("grademax", 100))
                .put(JSONObject().put("itemname", JSONObject.NULL).put("itemtype", "course").put("graderaw", 9.5).put("gradeformatted", "9.50").put("grademax", 110)))))
        }
        rest["mod_assign_get_submission_status"] = { a ->
            val sub = when (a.getValue("assignid")) {
                "101" -> JSONObject().put("status", "submitted").put("timemodified", sec("2026-11-19T01:00:00Z")).put("plugins", JSONArray()
                    .put(JSONObject().put("type", "file").put("fileareas", JSONArray().put(JSONObject().put("area", "submission_files")
                        .put("files", JSONArray().put(JSONObject().put("filename", "report.pdf").put("filesize", 0).put("mimetype", "application/pdf")
                            .put("fileurl", "https://ys.learnus.org/webservice/pluginfile.php/1/assignsubmission_file/submission_files/5/report.pdf")))))))
                "102" -> JSONObject().put("status", "draft").put("timemodified", sec("2026-11-19T00:00:00Z"))
                "103" -> JSONObject().put("status", "submitted").put("timemodified", sec("2026-11-09T00:00:00Z"))
                else -> JSONObject().put("status", "new").put("timemodified", 0)
            }
            JSONObject().put("lastattempt", JSONObject().put("submission", sub))
        }
        rest["core_course_get_contents"] = { a ->
            if (a.getValue("courseid") != "11") JSONArray() else JSONArray().put(JSONObject().put("id", 300).put("name", "1주차").put("modules", JSONArray()
                .put(JSONObject().put("id", 7001).put("modname", "ubfile").put("url", "https://ys.learnus.org/mod/ubfile/view.php?id=7001").put("uservisible", true)
                    .put("contents", JSONArray().put(JSONObject().put("type", "file").put("filename", "강의1.pdf").put("filesize", 5).put("mimetype", "application/pdf")
                        .put("timemodified", sec("2026-11-01T00:00:00Z"))
                        .put("fileurl", "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf?forcedownload=1"))))
                .put(JSONObject().put("id", 7002).put("modname", "folder").put("uservisible", false)
                    .put("contents", JSONArray().put(JSONObject().put("type", "url").put("filename", "x"))
                        .put(JSONObject().put("type", "file").put("filename", "풀이.zip").put("filesize", 9).put("fileurl", "https://ys.learnus.org/pluginfile.php/9/b.zip"))))
                .put(JSONObject().put("id", 7003).put("modname", "vod").put("contents", JSONArray().put(JSONObject().put("type", "file").put("filename", "v.mp4"))))))
        }
        rest["core_course_get_course_module"] = { a -> JSONObject().put("cm", JSONObject().put("id", a.getValue("cmid").toLong()).put("course", 11)) }
    }

    private fun cfg(plugin: String, name: String, value: String) =
        JSONObject().put("plugin", plugin).put("subtype", "assignsubmission").put("name", name).put("value", value)

    private fun assign(id: Long, cmid: Long, name: String, due: Long, nosub: Boolean = false, configs: List<JSONObject> = listOf(cfg("file", "enabled", "1"))) =
        JSONObject().put("id", id).put("cmid", cmid).put("course", 11).put("name", name).put("duedate", due).put("cutoffdate", 0)
            .put("allowsubmissionsfromdate", 0).put("grade", if (id == 103L) 10 else 100).put("timemodified", sec("2026-11-01T00:00:00Z"))
            .put("nosubmissions", if (nosub) 1 else 0).put("intro", "<p>설명</p>").put("configs", JSONArray(configs))

    private fun client(f: Fake): EtlClient {
        EtlClient.lms = { MoodleBackend(it, site, f) }
        return EtlClient(tk)
    }

    private fun using(f: Fake, block: (EtlClient) -> Unit) = try { block(client(f)) } finally { EtlClient.lms = null }

    @Test fun snapshotOfCurrentTerm() = using(fixture()) { c ->
        val courses = CourseAssignments.currentCourses(c)
        assertEquals(listOf(11L, 12L), courses.map { it.optLong("id") })
        assertEquals("2026년 2학기", courses[0].getJSONObject("term").getString("name"))
        val results = CourseAssignments.fetch(c, courses)
        assertTrue(results.all { it.error == null })
        val items = SnapshotFetcher.mapAssignments(11, "자료구조", results[0].assignments, now).associateBy { it.assignmentId }
        val a1 = items.getValue(101)
        assertTrue(a1.submitted && !a1.missing)
        assertEquals("https://ys.learnus.org/mod/assign/view.php?id=9101", a1.url)
        // 0바이트 파일·늦음이 제출 점검에 걸린다.
        assertTrue(a1.check!!.late)
        assertTrue(a1.check!!.problems.isNotEmpty())
        val a2 = items.getValue(102)
        assertTrue(!a2.submitted && a2.missing) // 초안은 미제출
        val a3 = items.getValue(103)
        assertTrue(a3.submitted)
        assertEquals(9.5, a3.score!!, 0.0)
        assertEquals(10.0, a3.points!!, 0.0)
        val a4 = items.getValue(104)
        assertTrue(a4.due == null && !a4.online && !a4.missing)
        assertTrue(results[1].assignments.isEmpty())
    }

    @Test fun assignmentShape() = using(fixture()) { c ->
        val a = c.getObject("/api/v1/courses/11/assignments/101?include[]=submission")
        assertEquals("[\"online_upload\"]", a.getJSONArray("submission_types").toString())
        assertEquals(JSONArray().put("pdf").put("hwp").toString(), a.getJSONArray("allowed_extensions").toString())
        val s = c.getObject("/api/v1/courses/11/assignments/101/submissions/self?include[]=submission_comments")
        assertEquals("submitted", s.getString("workflow_state"))
        assertEquals("online_upload", s.getString("submission_type"))
        assertEquals("report.pdf", s.getJSONArray("attachments").getJSONObject(0).getString("display_name"))
        assertFalse(s.getJSONArray("attachments").toString().contains(tk))
        try { c.getObject("/api/v1/courses/11/assignments/999"); fail() } catch (e: EtlException) { assertEquals("http-404", e.kind) }
    }

    @Test fun coursesResultAndGradebook() = using(fixture()) { c ->
        val rows = Queries.coursesResult(c.getAll(CourseAssignments.COURSES_PATH)).getJSONArray("courses")
        val first = rows.getJSONObject(0)
        assertEquals(11L, first.getLong("course_id"))
        assertTrue(first.getBoolean("current"))
        assertEquals("88.00", first.getString("current_grade"))
        assertFalse(rows.getJSONObject(rows.length() - 1).getBoolean("current"))
        val gb = c.get("/api/v1/courses/11/grade_items") as JSONArray
        assertEquals("과목 합계", gb.getJSONObject(2).getString("name"))
        assertEquals("9.50", gb.getJSONObject(0).getString("grade"))
    }

    @Test fun filesListSearchAndSingle() = using(fixture()) { c ->
        val files = c.getAll("/api/v1/courses/11/files?per_page=100")
        assertEquals(listOf(7001_000L, 7002_001L), files.map { it.optLong("id") }) // 동영상 모듈·url 항목은 빼고, 순번은 contents 자리
        assertTrue(files[1].getBoolean("locked_for_user"))
        assertEquals(300L, files[0].getLong("folder_id"))
        assertEquals("1주차", c.getAll("/api/v1/courses/11/folders?per_page=100").single().getString("name"))
        assertEquals(listOf(7002_001L), c.getAll("/api/v1/courses/11/files?search_term=%ED%92%80%EC%9D%B4&per_page=50").map { it.optLong("id") })
        assertEquals("강의1.pdf", c.getObject("/api/v1/courses/11/files/7001000").getString("display_name"))
        // 과목을 모르면 모듈로 과목을 찾는다.
        assertEquals("강의1.pdf", c.getObject("/api/v1/files/7001000").getString("display_name"))
        for (p in listOf("/api/v1/courses/11/modules?include[]=items", "/api/v1/announcements?context_codes[]=course_11", "/api/v1/calendar_events?type=event")) {
            assertEquals(p, 0, (c.get(p) as JSONArray).length())
        }
        try { c.get("/api/v1/users/self/todo"); fail() } catch (e: EtlException) { assertEquals("http-404", e.kind) }
        try { c.getObject("/api/v1/courses/11/files/1"); fail() } catch (e: EtlException) { assertEquals("http-404", e.kind) }
    }

    @Test fun downloadAddsTokenOnlyInsideSite() {
        val f = fixture()
        val body = "hello".toByteArray()
        val start = "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf"
        val moved = "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/b.pdf"
        f.files[start] = MoodleBackend.Response(303, "/pluginfile.php/555/mod_ubfile/content/0/b.pdf", null, ByteArrayInputStream(ByteArray(0)))
        f.files[moved] = MoodleBackend.Response(200, null, "application/pdf", ByteArrayInputStream(body))
        using(f) { c ->
            val out = ByteArrayOutputStream()
            val d = c.download("$start?forcedownload=1", out)
            assertEquals(5L, d.bytes)
            assertEquals("hello", out.toString("UTF-8"))
            // 사이트 안 리다이렉트도 토큰을 다시 붙이고, /pluginfile.php는 webservice 경로로 바꾼다.
            assertEquals(listOf("$start?forcedownload=1&token=$tk", "$moved?token=$tk"), f.gets)
        }
    }

    @Test fun downloadStopsOutsideSiteAndHidesToken() {
        val f = fixture()
        val start = "https://ys.learnus.org/webservice/pluginfile.php/1/a.pdf"
        f.files[start] = MoodleBackend.Response(302, "https://cdn.example.com/a.pdf?sig=1", null, ByteArrayInputStream(ByteArray(0)))
        using(f) { c ->
            try { c.download(start, ByteArrayOutputStream()); fail() } catch (e: EtlException) { assertFalse(e.message!!.contains(tk)) }
            assertEquals(1, f.gets.size) // 밖으로는 요청하지 않는다
            try { c.download("https://evil.example/a.pdf?x", ByteArrayOutputStream()); fail() } catch (_: EtlException) {}
            assertEquals(1, f.gets.size)
        }
        // 토큰 거부가 200 + JSON으로 오면 토큰 오류
        val g = fixture()
        g.files[start] = MoodleBackend.Response(200, null, "application/json", ByteArrayInputStream(
            JSONObject().put("error", "Invalid token").put("errorcode", "invalidtoken").put("exception", "moodle_exception").toString().toByteArray()))
        using(g) { c -> try { c.download(start, ByteArrayOutputStream()); fail() } catch (e: EtlAuthException) { assertFalse(e.message!!.contains(tk)) } }
    }

    @Test fun onlyAllowedReadFunctionsAreSent() {
        assertTrue(MoodleBackend.ALLOWED.all { MoodleBackend.allowed(it) }) // gradereport_overview의 "overview"는 view가 아니다
        for (fn in listOf("mod_assign_save_submission", "mod_assign_submit_for_grading", "core_course_view_course", "mod_forum_get_forum_discussions", "core_message_send_instant_messages")) {
            assertFalse(fn, MoodleBackend.allowed(fn))
        }
        val f = fixture()
        val backend = MoodleBackend(tk, site, f)
        try { backend.call("mod_assign_save_submission"); fail() } catch (e: EtlException) { assertEquals("forbidden", e.kind) }
        assertTrue(f.calls.isEmpty())
        // 토큰은 본문에만
        backend.call("core_webservice_get_site_info")
        assertEquals(tk, f.forms.single()["wstoken"])
    }

    @Test fun moodleErrorsBecomeAppErrors() {
        val f = fixture()
        f.rest["core_webservice_get_site_info"] = { JSONObject().put("exception", "moodle_exception").put("errorcode", "invalidtoken").put("message", "Invalid token $tk") }
        using(f) { c ->
            try { c.getObject("/api/v1/users/self"); fail() } catch (e: EtlAuthException) { assertFalse(e.message!!.contains(tk)) }
        }
        val g = fixture()
        g.rest["core_webservice_get_site_info"] = { JSONObject().put("exception", "webservice_access_exception").put("errorcode", "accessexception").put("message", "Invalid token - token expired") }
        using(g) { c -> try { c.getAll(CourseAssignments.COURSES_PATH); fail() } catch (_: EtlAuthException) {} }
        // 성적 개요만 실패하면 과목은 그대로(성적 없음)
        val h = fixture()
        h.rest["gradereport_overview_get_course_grades"] = { JSONObject().put("exception", "x").put("errorcode", "nopermissions") }
        using(h) { c ->
            val first = c.getAll(CourseAssignments.COURSES_PATH).first()
            assertTrue(first.getJSONArray("enrollments").getJSONObject(0).isNull("computed_current_grade"))
        }
    }

    @Test fun siteInfoAndCoursesCachedPerClient() {
        val f = fixture()
        using(f) { c ->
            assertEquals("홍 길동", c.getObject("/api/v1/users/self").getString("name"))
            c.getAll(CourseAssignments.COURSES_PATH)
            c.getAll(CourseAssignments.COURSES_PATH)
            c.getObject("/api/v1/users/self/profile")
            assertEquals(1, f.calls.count { it == "core_webservice_get_site_info" })
            assertEquals(1, f.calls.count { it == "core_enrol_get_users_courses" })
        }
        assertNull(EtlClient.lms)
    }

    @Test fun termRuleComesFromSite() {
        val other = MoodleLogin.Site("x", "X", "https://lms.example.ac.kr", listOf("example.ac.kr"), listOf("example.ac.kr"), "/login/index.php")
        // 학기 규칙이 없는 사이트는 term을 넣지 않는다(그러면 앱은 과목을 모두 이번 학기로 본다).
        assertFalse(MoodleCanvas.course(JSONObject().put("id", 1).put("fullname", "a").put("idnumber", "2026_20_X"), null, other).has("term"))
        assertEquals("https://lms.example.ac.kr/course/view.php?id=1",
            MoodleCanvas.course(JSONObject().put("id", 1).put("fullname", "a"), null, other).getString("html_url"))
    }

    // ---- etl_download에 온 사이트 주소(2026-12-05 기기 재현: etl_files의 모듈 페이지 주소·모듈 번호를 그대로 넘김) ----

    @Test fun downloadRefsFromSiteAddresses() {
        val f = fixture()
        f.files["https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf"] =
            MoodleBackend.Response(200, null, "application/pdf", ByteArrayInputStream("hello".toByteArray()))
        using(f) { c ->
            fun id(ref: String, cid: Long? = 11) = MoodleCanvas.siteFileId(ref, site, cid) { c.getAll("/api/v1/courses/11/files?per_page=100") }
            // 재현: 모듈 페이지 주소 + course_id → 파일 id → 실제로 받힌다
            val (fid, note) = id("https://ys.learnus.org/mod/ubfile/view.php?id=7001")!!
            assertEquals(7001_000L, fid)
            assertNull(note)
            val got = FileDownloadResolver(c::getObject, c::getAll, boardTools = false) { _, _, _, _ -> error("board") }
                .retrieve(fid, FileDownloadResolver.Context(11)) { meta -> ByteArrayOutputStream().also { c.download(meta.getString("url"), it) }.toString("UTF-8") }
            assertEquals("hello", got)
            // 모듈 번호(view.php?id 값)를 숫자로 넘겨도 그 모듈의 파일
            assertEquals(7001_000L, id("7001")!!.first)
            // 진짜 파일 id·모르는 숫자·과목 없는 숫자는 원래 규칙으로
            assertNull(id("7001000"))
            assertNull(id("9999"))
            assertNull(id("7001", null))
            // 폴더: 0번 자리가 파일이 아니어도 목록에서 찾는다
            assertEquals(7002_001L, id("https://ys.learnus.org/mod/folder/view.php?id=7002")!!.first)
            // 파일 주소: webservice 유무, 토큰·쿼리는 보지 않는다
            assertEquals(7001_000L, id("https://ys.learnus.org/pluginfile.php/555/mod_ubfile/content/0/a.pdf?token=zzz")!!.first)
            assertEquals(7002_001L, id("https://ys.learnus.org/webservice/pluginfile.php/9/b.zip")!!.first)
            // 과목을 모르면 모듈은 0번 자리, 파일 주소는 거절
            assertEquals(7001_000L, id("https://ys.learnus.org/mod/ubfile/view.php?id=7001", null)!!.first)
            try { id("https://ys.learnus.org/pluginfile.php/9/b.zip", null); fail() } catch (_: EtlException) {}
            try { id("https://ys.learnus.org/mod/ubfile/view.php?id=9999"); fail() } catch (e: EtlException) { assertEquals("http-404", e.kind) }
            // 다른 호스트·http·다른 모양은 손대지 않고, 원래 규칙이 거절한다
            for (ref in listOf("https://evil.example/mod/ubfile/view.php?id=7001", "http://ys.learnus.org/mod/ubfile/view.php?id=7001",
                "https://evil.example/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf", "https://ys.learnus.org/course/view.php?id=11")) {
                assertNull(ref, id(ref))
                try { EtlLogic.fileId(ref); fail(ref) } catch (_: EtlException) {}
            }
        }
    }

    @Test fun moduleWithSeveralFilesTakesFirstAndSaysSo() {
        val f = fixture()
        val base = f.rest.getValue("core_course_get_contents")
        fun file(name: String, path: String) = JSONObject().put("type", "file").put("filename", name).put("filesize", 3).put("fileurl", "https://ys.learnus.org/webservice/pluginfile.php/$path")
        f.rest["core_course_get_contents"] = { a ->
            (base(a) as JSONArray).also { arr ->
                arr.optJSONObject(0)?.getJSONArray("modules")?.put(JSONObject().put("id", 7004).put("modname", "resource").put("uservisible", true)
                    .put("contents", JSONArray().put(file("슬라이드.pdf", "70/s.pdf")).put(file("부록.pdf", "70/b.pdf"))))
            }
        }
        using(f) { c ->
            val (fid, note) = MoodleCanvas.siteFileId("https://ys.learnus.org/mod/resource/view.php?id=7004", site, 11) { c.getAll("/api/v1/courses/11/files?per_page=100") }!!
            assertEquals(7004_000L, fid)
            assertTrue(note!!.contains("2개") && note.contains("etl_files"))
            // 파일 주소로는 그 파일 하나를 정확히
            assertEquals(7004_001L, MoodleCanvas.siteFileId("https://ys.learnus.org/pluginfile.php/70/b.pdf", site, 11) { c.getAll("/api/v1/courses/11/files?per_page=100") }!!.first)
        }
    }

    @Test fun filesResultCarriesDownloadArgsAndPageUrl() = using(fixture()) { c ->
        val raw = Queries.filesResult(11, "자료구조", c.getAll("/api/v1/courses/11/files?per_page=100"), emptyList(), emptyList(), emptyList(), emptyMap(), emptySet(), emptyList())
        val rows = MoodleCanvas.filesForAssistant(raw, 11).getJSONArray("files").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals(2, rows.size)
        for (row in rows) {
            val args = row.getJSONObject("download_args")
            assertEquals(setOf("file_id_or_url", "course_id"), args.keys().asSequence().toSet())
            assertEquals(row.getLong("id").toString(), args.getString("file_id_or_url"))
            assertEquals(11L, args.getLong("course_id"))
            assertFalse(row.has("url")) // 모듈 페이지는 파일 주소처럼 보이지 않게
        }
        assertEquals("https://ys.learnus.org/mod/ubfile/view.php?id=7001", rows.first { it.getLong("id") == 7001_000L }.getString("page_url"))
    }
}

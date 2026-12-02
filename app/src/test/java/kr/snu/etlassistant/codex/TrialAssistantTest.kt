package kr.snu.etlassistant.codex

import kr.snu.etlassistant.codex.TrialAssistant.Scenario
import kr.snu.etlassistant.etl.AssignmentQuery
import kr.snu.etlassistant.etl.CourseAssignments
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.FakeEtl
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.pdf.PdfMarkdown
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/** 체험용 비서(2026-12-02): 질문 맞추기, 시나리오마다 도구 순서·인자, 답이 도구 결과(가상 eTL)로 채워지는지. */
class TrialAssistantTest {

    /** 2026-12-02(수) 10:00 KST. */
    private val now: Instant = Instant.parse("2026-12-02T01:00:00Z")

    @Before fun enterDemo() { EtlClient.demo = FakeEtl { now } }
    @After fun leaveDemo() { EtlClient.demo = null }

    /** 부른 도구를 기록하고, eTL 읽기 도구는 EtlTools와 같은 공용 함수로 가상 eTL에서 답한다. 나머지는 [stub]. */
    private class Recorder(private val now: Instant, private val stub: (String, JSONObject) -> JSONObject = { n, _ -> error("예상 못 한 도구 $n") }) : TrialAssistant.Tools {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        private val client = EtlClient(EtlClient.DEMO_TOKEN)
        override fun call(name: String, args: JSONObject): JSONObject {
            calls += name to args
            return when (name) {
                "etl_courses" -> Queries.coursesResult(client.getAll(CourseAssignments.COURSES_PATH))
                "etl_assignments" -> {
                    val window = AssignmentQuery.window(AssignmentQuery.Range.parse(args.optString("range")), now, 7)
                    val rows = AssignmentQuery.select(CourseAssignments.fetch(client, CourseAssignments.currentCourses(client)), window, true, now)
                    JSONObject().put("start", EtlLogic.fmtKst(window.start)).put("end", EtlLogic.fmtKst(window.endExclusive.minusSeconds(60)))
                        .put("count", rows.size).put("assignments", JSONArray(rows))
                }
                "etl_announcements" -> {
                    val courses = CourseAssignments.currentCourses(client)
                    val ctx = courses.joinToString("&") { "context_codes[]=course_${it.optLong("id")}" }
                    val raw = client.getAll("/api/v1/announcements?$ctx&start_date=2026-11-18&end_date=2026-12-03&per_page=50")
                    JSONObject().put("announcements", Queries.announcementRows(raw, courses.associate { it.optLong("id") to it.optString("name") }))
                }
                else -> stub(name, args)
            }
        }
        fun names() = calls.map { it.first }
    }

    @Test fun matchesTheFourQuestionsAndVariants() {
        Scenario.entries.forEach { assertEquals(it, TrialAssistant.match(it.question)) }
        assertEquals(4, TrialAssistant.QUESTIONS.size)
        assertEquals(Scenario.DEADLINES, TrialAssistant.match("이번주 과제 뭐 있어?"))
        assertEquals(Scenario.MATERIAL, TrialAssistant.match("회로이론 강의자료 요약해줘"))
        assertEquals(Scenario.MATERIAL, TrialAssistant.match("강의 파일 받아줘"))
        assertEquals(Scenario.EXAM_NOTICE, TrialAssistant.match("시험 공지 일정에 등록해줘"))
        assertEquals(Scenario.MOCK_EXAM, TrialAssistant.match("모의고사 만들어줘"))
        assertEquals(Scenario.MOCK_EXAM, TrialAssistant.match("시험 대비 문제 PDF로"))
        assertNull(TrialAssistant.match(""))
        assertNull(TrialAssistant.match("  "))
        assertNull(TrialAssistant.match("안녕"))
        assertNull(TrialAssistant.match("학식 메뉴 알려줘"))
    }

    @Test fun unsupportedListsTheQuestionsWithoutCallingTools() {
        val r = Recorder(now)
        val text = TrialAssistant.answer(null, r, now)
        assertTrue(text.startsWith("체험 모드에서는 아래 질문만 답할 수 있어요"))
        TrialAssistant.QUESTIONS.forEach { assertTrue(it, text.contains("- $it")) }
        assertTrue(r.calls.isEmpty())
    }

    @Test fun chunksKeepTheTextAndSurrogatePairs() {
        val text = "가나다라마바사아자차카타파하 📝 끝"
        val parts = TrialAssistant.chunks(text, 6)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.none { it.isNotEmpty() && Character.isHighSurrogate(it.last()) })
    }

    @Test fun deadlinesComeFromTheFakeAssignments() {
        val r = Recorder(now)
        val text = TrialAssistant.answer(Scenario.DEADLINES, r, now)
        assertEquals(listOf("etl_assignments"), r.names())
        assertEquals("this_week", r.calls[0].second.getString("range"))
        // 이번 주(11/30 월 ~ 12/6 일): 1012(월, 누락) 1022(수) 1011(목) 1031(금, 제출) 1021(토)
        assertTrue(text, text.startsWith("이번 주(11/30(월)~12/6(일)) 마감인 과제는 5개예요. 아직 안 낸 과제는 3개예요."))
        assertTrue(text, text.contains("[가상] 회로이론** 지난 주 복습") && text.contains("마감 지남 · 안 냈어요"))
        assertTrue(text, text.contains("에세이 초안") && text.contains("제출함"))
        assertTrue(text, text.contains("RC 회로 과제: 12/3(목)"))
        assertFalse(text, text.contains("기초 회로 연습")) // 지난 주 마감
        assertTrue(text, text.contains("가장 급한 건 [가상] 자료구조 ‘힙 구현 연습’"))
    }

    @Test fun materialDownloadsTheFakePdfThenReadsIt() {
        val r = Recorder(now) { name, args ->
            when (name) {
                "etl_files" -> JSONObject().put("files", JSONArray()
                    .put(JSONObject().put("id", 5102).put("name", "fake-submission-guide.txt").put("content_type", "text/plain"))
                    .put(JSONObject().put("id", 5101).put("name", "fake-rc-lecture.pdf").put("content_type", "application/pdf")))
                "etl_download" -> JSONObject().put("name", "fake-rc-lecture.pdf").put("workspace_path", "etl-files/5101-fake-rc-lecture.pdf")
                    .put("saved_to", "Download/etl/fake-rc-lecture.pdf")
                "etl_read_file" -> JSONObject().put("path", args.getString("path")).put("kind", "pdf").put("pages", 1)
                else -> error(name)
            }
        }
        val text = TrialAssistant.answer(Scenario.MATERIAL, r, now)
        assertEquals(listOf("etl_courses", "etl_files", "etl_download", "etl_read_file"), r.names())
        assertEquals(101L, r.calls[1].second.getLong("course_id"))
        assertEquals("5101", r.calls[2].second.getString("file_id_or_url"))
        assertEquals(101L, r.calls[2].second.getLong("course_id"))
        assertEquals("etl-files/5101-fake-rc-lecture.pdf", r.calls[3].second.getString("path"))
        assertTrue(text, text.startsWith("[가상] 회로이론의 강의자료 ‘fake-rc-lecture.pdf’(1쪽)를 받았어요. 폰의 Download/etl/fake-rc-lecture.pdf에 저장했고"))
        assertTrue(text, text.contains("\\tau = RC"))
    }

    @Test fun materialToolErrorBecomesTheAnswer() {
        val r = Recorder(now) { name, _ -> if (name == "etl_files") throw TrialAssistant.ToolError("권한 없음") else error(name) }
        assertEquals("회로이론 강의자료를 받지 못했어요: 권한 없음", TrialAssistant.answer(Scenario.MATERIAL, r, now))
    }

    @Test fun examNoticeAddsTheExamFromTheAnnouncement() {
        var added: JSONObject? = null
        val r = Recorder(now) { name, args ->
            when (name) {
                "my_deadlines" -> JSONObject().put("items", JSONArray())
                "my_deadline_add" -> {
                    added = args
                    // EtlTools.deadlineJson과 같은 모양
                    JSONObject().put("ok", true).put("id", 7).put("kind", "exam").put("title", args.getString("title"))
                        .put("start_kst", "12-09(수) 14:00").put("end_kst", "12-09(수) 16:00").put("location", args.getString("location"))
                        .put("course", args.getString("course")).put("supplies", args.getString("supplies"))
                        .put("reminders_kst", JSONArray().put("12-08(화) 20:00").put("12-09(수) 12:00"))
                }
                else -> error(name)
            }
        }
        val text = TrialAssistant.answer(Scenario.EXAM_NOTICE, r, now)
        assertEquals(listOf("etl_announcements", "my_deadlines", "my_deadline_add"), r.names())
        val a = added!!
        assertEquals("exam", a.getString("kind"))
        assertEquals("기말시험", a.getString("title"))
        assertEquals("2026-12-09 14:00", a.getString("start")) // 가상 공지: 오늘 + 7일
        assertEquals("2026-12-09 16:00", a.getString("end"))
        assertEquals("301동 101호", a.getString("location"))
        assertEquals("계산기", a.getString("supplies"))
        assertEquals("[가상] 회로이론", a.getString("course"))
        assertEquals(1010L, a.getLong("source_announcement_id"))
        assertTrue(a.getString("memo").contains("/courses/101/discussion_topics/1010"))
        assertTrue(text, text.startsWith("[가상] 회로이론 ‘[가상] 기말시험 안내’ 공지를 보고 내 일정에 시험을 넣었어요."))
        assertTrue(text, text.contains("- **시각**: 12/9(수) 14:00~16:00"))
        assertTrue(text, text.contains("- **알림**: 12/8(화) 20:00, 12/9(수) 12:00"))
    }

    @Test fun examNoticeDoesNotAddTwice() {
        val r = Recorder(now) { name, _ ->
            when (name) {
                "my_deadlines" -> JSONObject().put("items", JSONArray().put(JSONObject().put("kind", "exam").put("title", "기말시험")
                    .put("start_kst", "12-09(수) 14:00").put("course", "[가상] 회로이론")))
                else -> error(name)
            }
        }
        val text = TrialAssistant.answer(Scenario.EXAM_NOTICE, r, now)
        assertEquals(listOf("etl_announcements", "my_deadlines"), r.names())
        assertTrue(text, text.contains("이미 내 일정에 있어요"))
    }

    @Test fun examNoticeReportsARefusedWrite() {
        val r = Recorder(now) { name, _ ->
            when (name) {
                "my_deadlines" -> JSONObject().put("items", JSONArray())
                "my_deadline_add" -> throw TrialAssistant.ToolError("변경을 승인하지 않아 실행하지 않았어요.")
                else -> error(name)
            }
        }
        val text = TrialAssistant.answer(Scenario.EXAM_NOTICE, r, now)
        assertTrue(text, text.endsWith("하지 못했어요: 변경을 승인하지 않아 실행하지 않았어요."))
    }

    @Test fun mockExamMakesThePdf() {
        val r = Recorder(now) { name, args ->
            assertEquals("make_pdf", name)
            JSONObject().put("name", "x.pdf").put("saved_to", "Download/etl/영민이가 만든 파일/x.pdf").put("pages", 2)
        }
        val text = TrialAssistant.answer(Scenario.MOCK_EXAM, r, now)
        assertEquals(listOf("make_pdf"), r.names())
        assertEquals(TrialAssistant.MOCK_TITLE, r.calls[0].second.getString("title"))
        assertTrue(text, text.startsWith("회로이론 모의고사를 PDF로 만들었어요(2쪽). 폰의 Download/etl/영민이가 만든 파일/x.pdf에 저장했고"))
        // 미리 쓴 문서가 PDF 마크다운으로 읽힌다(제목·문제·풀이·수식 블록).
        val blocks = PdfMarkdown.parse(TrialAssistant.MOCK_MARKDOWN)
        assertTrue(blocks.size >= 6)
        assertTrue(TrialAssistant.MOCK_MARKDOWN.contains("## 풀이"))
    }
}

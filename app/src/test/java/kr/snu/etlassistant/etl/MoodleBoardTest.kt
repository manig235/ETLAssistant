package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MoodleBoardTest {
    private val y = MoodleLogin.YONSEI
    private val k = MoodleLogin.KAIST
    private val today = LocalDate.of(2026, 12, 5)
    private val listUrl = "https://ys.learnus.org/mod/ubboard/view.php?id=77"

    @Test fun allowedPaths() {
        for (ok in listOf(
            "https://ys.learnus.org/mod/ubboard/view.php?id=77",
            "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=12345",
        )) assertTrue(ok, MoodleBoard.allowed(ok, y))
        for (bad in listOf(
            "http://ys.learnus.org/mod/ubboard/view.php?id=77", // http
            "https://evil.org/mod/ubboard/view.php?id=77", // 다른 호스트
            "https://klms.kaist.ac.kr/mod/ubboard/view.php?id=77", // 다른 학교
            "https://u:p@ys.learnus.org/mod/ubboard/view.php?id=77",
            "https://ys.learnus.org:8443/mod/ubboard/view.php?id=77",
            "https://ys.learnus.org/mod/ubboard/action.php?id=77&bwid=1", // 읽음 처리
            "https://ys.learnus.org/mod/ubboard/write.php?id=77",
            "https://ys.learnus.org/mod/ubboard/view.php?id=77&action=delete", // 모르는 키
            "https://ys.learnus.org/mod/ubboard/view.php?id=abc",
            "https://ys.learnus.org/mod/ubboard/view.php?id=1&id=2",
            "https://ys.learnus.org/mod/ubboard/../../login/index.php",
            "https://ys.learnus.org/mod/ubboard/%2e%2e/view.php?id=1",
            "https://ys.learnus.org/mod/forum/view.php?id=77",
            "https://ys.learnus.org/pluginfile.php/1/mod_ubboard/attachment/2/a.pdf",
            "https://ys.learnus.org/mod/ubboard/view.php?id=77".replace("https", "javascript"),
        )) assertFalse(bad, MoodleBoard.allowed(bad, y))
        // KAIST courseboard: 목록·글 모양만, 쓰기 이름은 막는다.
        assertTrue(MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/view.php?id=5", k))
        assertTrue(MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/article.php?id=5&bwid=9", k))
        assertFalse(MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/article_delete.php?id=5&bwid=9", k))
        assertFalse(MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/action.php?id=5", k))
        assertFalse(MoodleBoard.allowed("https://ys.learnus.org/mod/courseboard/view.php?id=5", k))
    }

    @Test fun noticeBoardsFromContents() {
        val mods = JSONArray()
            .put(JSONObject().put("id", 10).put("modname", "ubboard").put("name", "공지사항"))
            .put(JSONObject().put("id", 11).put("modname", "ubboard").put("name", "질문 게시판"))
            .put(JSONObject().put("id", 12).put("modname", "courseboard").put("name", "Notice"))
            .put(JSONObject().put("id", 13).put("modname", "forum").put("name", "Announcements"))
            .put(JSONObject().put("id", 14).put("modname", "ubboard").put("name", "공지(숨김)").put("uservisible", false))
        val contents = JSONArray().put(JSONObject().put("modules", mods))
        val b = MoodleBoard.noticeBoards(5, contents)
        assertEquals(listOf(10L, 12L), b.map { it.cmid })
        assertEquals("https://ys.learnus.org/mod/ubboard/view.php?id=10", b[0].url(y))
        assertTrue(MoodleBoard.allowed(b[0].url(y), y))
        assertTrue(MoodleBoard.noticeBoards(5, JSONObject()).isEmpty())
    }

    /** 연세대 ubboard 목록(기기에서 본 구조): 번호·제목·작성자·날짜·조회. */
    private val ubList = """
        <html><body><div role="main"><table class="table ubboard_table">
        <thead><tr><th>번호</th><th>제목</th><th>작성자</th><th>날짜</th><th>조회</th></tr></thead>
        <tbody>
        <tr><td>공지</td><td class="tal"><a href="https://ys.learnus.org/mod/ubboard/article.php?id=77&amp;bwid=501">중간고사 시험 안내</a></td><td>홍길동</td><td>2026-12-04</td><td>31</td></tr>
        <tr><td>2</td><td class="tal"><a href="/mod/ubboard/article.php?id=77&bwid=502">강의자료 &amp; 참고</a> <span class="new">N</span></td><td>김교수</td><td>2026-11-20</td><td>5</td></tr>
        <tr><td>1</td><td><a href="javascript:void(0)">숨은 글</a></td><td>x</td><td>2026-11-01</td><td>1</td></tr>
        </tbody></table>
        <div class="pagination"><a href="#" onclick="go(2)">2</a></div></div></body></html>
    """.trimIndent()

    @Test fun ubboardList() {
        val rows = MoodleBoard.list(ubList, listUrl, y, today)!!
        assertEquals(listOf(501L, 502L), rows.map { it.id })
        assertEquals("중간고사 시험 안내", rows[0].title)
        assertEquals("홍길동", rows[0].writer)
        assertEquals(LocalDate.of(2026, 12, 4), rows[0].date)
        assertEquals("https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=501", rows[0].url)
        assertEquals("강의자료 & 참고", rows[1].title)
        assertEquals("https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=502", rows[1].url)
        rows.forEach { assertTrue(MoodleBoard.allowed(it.url, y)) }
    }

    @Test fun emptyBoardAndUnreadablePage() {
        val empty = """<table class="ubboard_table"><thead><tr><th>번호</th><th>제목</th><th>작성자</th><th>날짜</th><th>조회</th></tr></thead>
            <tbody><tr><td colspan="5">등록된 글이 없습니다.</td></tr></tbody></table>"""
        assertEquals(emptyList<MoodleBoard.Row>(), MoodleBoard.list(empty, listUrl, y, today))
        // 머리글 없는 ubboard_table은 기본 열 순서.
        val noHead = """<table class="ubboard_table"><tr><td>1</td><td><a href="article.php?id=77&bwid=9">제목</a></td><td>나</td><td>2026.12.01</td><td>0</td></tr></table>"""
        val r = MoodleBoard.list(noHead, listUrl, y, today)!!.single()
        assertEquals(9L, r.id)
        assertEquals(LocalDate.of(2026, 12, 1), r.date)
        assertEquals("나", r.writer)
        // 목록 표가 없으면 null(조용히 비우지 않는다).
        assertNull(MoodleBoard.list("<html><body><p>점검 중</p></body></html>", listUrl, y, today))
        assertNull(MoodleBoard.list("<table><tr><th>이름</th><th>값</th></tr><tr><td>a</td><td>b</td></tr></table>", listUrl, y, today))
    }

    /** KAIST courseboard(구조 미확인): 영문 머리글·다른 열 순서·다른 글 번호 키도 읽는다. */
    @Test fun tolerantEnglishHeaders() {
        val html = """<div><table class="layout"><tr><th>Title</th></tr><tr><td>menu</td></tr></table>
            <table class="board-list"><thead><tr><th>No</th><th>Writer</th><th>Title</th><th>Hit</th><th>Date</th></tr></thead><tbody>
            <tr><td>3</td><td>Prof. Lee</td><td><a href="/mod/courseboard/article.php?id=5&amp;aid=77">Midterm exam room</a></td><td>10</td><td>12-03</td></tr>
            </tbody></table></div>"""
        val r = MoodleBoard.list(html, "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=5", k, today)!!.single()
        assertEquals(77L, r.id)
        assertEquals("Prof. Lee", r.writer)
        assertEquals("Midterm exam room", r.title)
        assertEquals(LocalDate.of(2026, 12, 3), r.date)
    }

    @Test fun dates() {
        assertEquals(LocalDate.of(2026, 12, 4), MoodleBoard.date("2026-12-04", today))
        assertEquals(LocalDate.of(2026, 12, 4), MoodleBoard.date("26.12.04", today))
        assertEquals(LocalDate.of(2025, 12, 31), MoodleBoard.date("12-31", today)) // 미래 월일은 작년
        assertEquals(today, MoodleBoard.date("14:05", today))
        assertNull(MoodleBoard.date("어제", today))
        assertEquals("2026-12-04T05:30:00Z", MoodleBoard.dateTime("2026-12-04 14:30", today).toString())
        assertNull(MoodleBoard.dateTime("2026-12-04", today))
    }

    @Test fun article() {
        val html = """<html><body><div class="ubboard_view"><div class="well">
            <div class="subject">중간고사 시험 안내</div>
            <div class="info"><div class="writer">작성자 : 홍길동</div><div class="date">2026-12-04 14:30</div><div class="hit">조회 31</div></div>
            <div class="content"><div class="text_to_html"><p>시험은 12월 10일(수) 19:00</p><p>장소: 공학관 101<br>계산기 지참</p><script>var x = 1;</script></div></div>
            </div><form method="post" action="/mod/ubboard/action.php"><input type="hidden" name="sesskey" value="S"></form></div></body></html>"""
        val a = MoodleBoard.article(html, today)!!
        assertEquals("중간고사 시험 안내", a.title)
        assertEquals("홍길동", a.writer)
        assertEquals("2026-12-04T05:30:00Z", a.postedAt.toString())
        assertEquals("시험은 12월 10일(수) 19:00\n\n장소: 공학관 101\n계산기 지참", a.text)
        assertFalse("var x" in a.text || "sesskey" in a.text)
        assertFalse(a.toString().contains("시험")) // 값이 로그에 섞이지 않게
        assertNull(MoodleBoard.article("<html><body><div>로그인하세요</div></body></html>", today))
        // 본문 클래스만 있는 다른 모양(KAIST 추정)
        val other = """<div id="region-main"><h3 class="title">휴강 안내</h3><span class="date">2026.12.05 09:00</span><div class="board_content">내일 휴강</div></div>"""
        val b = MoodleBoard.article(other, today)!!
        assertEquals("휴강 안내", b.title)
        assertEquals("내일 휴강", b.text)
        assertNotNull(b.postedAt)
    }

    @Test fun sessionEnded() {
        val art = "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=1"
        assertTrue(MoodleBoard.sessionEnded(303, "https://ys.learnus.org/login/index.php", null, art, y))
        assertTrue(MoodleBoard.sessionEnded(302, "/login.php", null, art, y))
        assertTrue(MoodleBoard.sessionEnded(302, "https://infra.yonsei.ac.kr/sso/login", null, art, y))
        assertTrue(MoodleBoard.sessionEnded(303, "https://klms.kaist.ac.kr/login/ssologin.php", null, "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=5", k))
        assertTrue(MoodleBoard.sessionEnded(200, null, """<html><body id="page-login-index" class="x">""", art, y))
        assertTrue(MoodleBoard.sessionEnded(200, null, """<form class="login" action="https://ys.learnus.org/login/index.php" method="post">""", art, y))
        // 끝이 아님: 다른 화면으로의 리다이렉트, 오류, 보통 글
        assertFalse(MoodleBoard.sessionEnded(303, "https://ys.learnus.org/course/view.php?id=3", null, art, y))
        assertFalse(MoodleBoard.sessionEnded(302, null, null, art, y))
        assertFalse(MoodleBoard.sessionEnded(404, null, null, art, y))
        assertFalse(MoodleBoard.sessionEnded(200, null, ubList, listUrl, y))
    }

    @Test fun canvasShapeFeedsExistingMapping() {
        val row = MoodleBoard.Row(501, "중간고사 시험 안내", "홍길동", LocalDate.of(2026, 12, 4), "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=501")
        val c = MoodleBoard.canvas(row, 3, null, null)
        assertEquals("course_3", c.getString("context_code"))
        assertEquals("2026-12-03T15:00:00Z", c.getString("posted_at")) // 목록 날짜의 KST 0시
        assertEquals("", c.getString("message"))
        val now = java.time.Instant.parse("2026-12-05T03:00:00Z")
        val a = kr.snu.etlassistant.notify.SnapshotFetcher.mapAnnouncements(listOf(MoodleBoard.canvas(row, 3, "12월 10일 19:00 시험", null)), mapOf(3L to "회로이론"), now, 7).single()
        assertEquals(501L, a.id)
        assertEquals("회로이론", a.courseName)
        assertEquals(Queries.AnnCategory.EXAM, Queries.announcementCategory(a.title, null)) // 제목만으로 일정 공지 → 본문 자동 열기
        assertNotNull(kr.snu.etlassistant.notify.ScheduleDrafts.fromAnnouncement(a))
        val rows = Queries.announcementRows(listOf(MoodleBoard.canvas(row, 3, null, null)), mapOf(3L to "회로이론"))
        assertEquals("홍길동", rows.getJSONObject(0).getString("author"))
    }
}

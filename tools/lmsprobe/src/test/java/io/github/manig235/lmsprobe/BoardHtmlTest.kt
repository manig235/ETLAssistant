package io.github.manig235.lmsprobe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardHtmlTest {

    private val listUrl = "https://ys.learnus.org/mod/ubboard/view.php?id=11"
    private val artUrl = "https://ys.learnus.org/mod/ubboard/article.php?id=11&bwid=98765"

    private fun listHtml(views: String) = """<html><head><title>회로이론: 공지사항</title></head>
        <body id="page-mod-ubboard-view" class="pagelayout-incourse"><div id="page-wrapper"><div role="main">
        <h2>공지사항 SECRETBOARD</h2>
        <form method="get" action="view.php"><input type="hidden" name="id" value="11"><input name="keyword" value="중간고사"><select name="type"><option value="title">제목</select></form>
        <table class="ubboard_table"><thead><tr><th>번호</th><th>제목</th><th>작성자</th><th>작성일</th><th>조회수</th></tr></thead><tbody>
        <tr class="notice"><td>공지<td><a href="article.php?id=11&amp;bwid=98765">MIDTERM 중간고사 안내</a><td>김교수<td>2026-10-01<td>$views</tr>
        <tr><td>4</td><td><a href="article.php?id=11&amp;bwid=98764">과제 공지</a></td><td>조교</td><td>2026-09-20</td><td>37</td></tr>
        </tbody></table>
        <ul class="pagination"><li class="active"><a href="#" onclick="return goPage(1);" data-page="1">1</a></li><li><a href="view.php?id=11&amp;page=2">2</a></li></ul>
        </div></div></body></html>"""

    private val articleHtml = """<html><head><script>require(['mod_ubboard/ubboard'], function(amd){amd.init({"bwid":98765,"name":"홍길동"});});
        ${'$'}.ajax({url: M.cfg.wwwroot + "/mod/ubboard/action.php?type=read&bwid=98765", type: 'POST'});</script></head><body>
        <div role="main"><div class="ubboard_view">
          <div class="subject"><h3>MIDTERM 중간고사 안내</h3></div>
          <div class="info"><span class="writer">김교수</span><span class="date">2026-10-01 10:30</span><span>조회수 : 42</span></div>
          <div class="content"><p>시험 범위는 1~5장입니다. 학번 2021123456 홍길동 학생은 연락 바랍니다.</p></div>
          <div class="files"><a href="https://ys.learnus.org/pluginfile.php/123/mod_ubboard/attachment/98765/홍길동_성적.xlsx?forcedownload=1">홍길동_성적.xlsx</a></div>
          <form method="post" action="comment.php"><input type="hidden" name="sesskey" value="SESSKEYVALUE"><textarea name="content">비밀 댓글</textarea></form>
        </div></div></body></html>"""

    private val secrets = listOf(
        "회로이론", "공지사항", "SECRETBOARD", "MIDTERM", "중간고사", "김교수", "조교", "홍길동", "98765", "98764", "2021123456",
        "2026-10-01", "2026-09-20", "10:30", "성적", "SESSKEYVALUE", "비밀", "시험 범위",
    )

    private fun assertNoValues(out: String) {
        for (v in secrets) assertFalse("값이 나옴: $v\n$out", v in out)
    }

    @Test fun listSummaryFindsStructureWithoutValues() {
        val p = BoardHtml.list(listHtml("42"), listUrl)
        val out = p.lines.joinToString("\n")
        assertNoValues(out)
        assertFalse(out, "98765" in p.toString())
        assertTrue(out, "글 링크 2개" in out)
        assertTrue(out, "/mod/ubboard/article.php?bwid&id" in out)
        assertTrue(out, "글 행 2개" in out)
        assertTrue(out, "머리글: 1=번호, 2=제목, 3=작성자, 4=날짜, 5=조회" in out)
        assertTrue(out, "열 꼴: 1=" in out && "2=글링크" in out && "4=날짜(9999-99-99)" in out && "5=숫자" in out)
        assertTrue(out, "조회수 칸: 머리글 5번째 열" in out)
        assertTrue(out, "자바스크립트 goPage" in out && "data[data-page]" in out)
        assertTrue(out, "링크 /mod/ubboard/view.php?id&page" in out)
        assertTrue(out, "폼 get /mod/ubboard/view.php: id(hidden), keyword(" in out)
        // Moodle 바탕의 page-wrapper·pagelayout-… 는 쪽 넘김 상자가 아니다.
        assertTrue(out, "상자 1개" in out)
        assertEquals(listOf(artUrl, "https://ys.learnus.org/mod/ubboard/article.php?id=11&bwid=98764"), p.articleUrls)
    }

    @Test fun viewChangeComparesOnlyInMemory() {
        val a = BoardHtml.list(listHtml("42"), listUrl)
        assertEquals("같음", BoardHtml.viewChange(a, BoardHtml.list(listHtml("42"), listUrl), artUrl))
        assertEquals("바뀜", BoardHtml.viewChange(a, BoardHtml.list(listHtml("43"), listUrl), artUrl))
        assertEquals("글 행을 못 찾음", BoardHtml.viewChange(a, a, "https://ys.learnus.org/mod/ubboard/article.php?id=11&bwid=1"))
        val noViews = "<table><tr><th>제목</th></tr><tr><td><a href='article.php?id=11&bwid=98765'>x</a></td></tr></table>"
        val n = BoardHtml.list(noViews, listUrl)
        assertEquals("조회수 칸 없음", BoardHtml.viewChange(n, n, artUrl))
    }

    @Test fun articleSummaryPointsAtElementsWithoutValues() {
        val out = (BoardHtml.article(articleHtml, artUrl) + BoardHtml.readSignals(articleHtml, artUrl)).joinToString("\n")
        assertNoValues(out)
        assertTrue(out, "div.subject" in out)
        assertTrue(out, "span.writer" in out)
        assertTrue(out, "span.date" in out && "꼴 9999-99-99 99:99" in out)
        assertTrue(out, "조회: " in out) // "조회수 : 42" 딱지가 있는 요소
        assertTrue(out, "조회 클래스 후보 0개" in out) // ubboard_view는 조회수 칸이 아니다
        assertTrue(out, "div.content (1~50자)" in out)
        assertTrue(out, "/pluginfile.php/{n}/mod_ubboard/attachment/{n}/<name>?forcedownload" in out)
        // 읽음 처리 단서: 스크립트의 .php 경로 꼴, AJAX, POST, AMD, POST 폼(입력 이름만).
        assertTrue(out, "/mod/ubboard/action.php?bwid&type" in out)
        assertTrue(out, "\$.ajax" in out && "type/method post 있음" in out)
        assertTrue(out, "AMD: mod_ubboard/ubboard" in out)
        assertTrue(out, "POST 폼 1개" in out && "content(textarea)" in out && "sesskey(hidden)" in out)
    }

    @Test fun shapeHidesFileNamesAndQueryValues() {
        assertEquals("/pluginfile.php/{n}/mod_ubboard/attachment/{n}/<name>", BoardHtml.shape("/pluginfile.php/1/mod_ubboard/attachment/2/notes", artUrl))
        assertEquals("/pluginfile.php/{n}/mod_courseboard/attachment/{n}/<name>", BoardHtml.shape("/pluginfile.php/1/mod_courseboard/attachment/2/a%20b.pdf", artUrl))
        assertEquals("/mod/ubboard/download.php?bwid&fid", BoardHtml.shape("download.php?bwid=5&fid=9", artUrl))
        assertEquals("(외부)", BoardHtml.shape("https://evil.example/x?token=1", artUrl))
        assertEquals("/user/{n}/{x}", BoardHtml.shape("/user/2021123456/Kim", artUrl))
    }

    @Test fun articleLinksOnlyOnSiteUnderMod() {
        assertEquals(null, BoardHtml.articleUrl("https://evil.example/mod/ubboard/article.php?bwid=1", listUrl))
        assertEquals(null, BoardHtml.articleUrl("http://ys.learnus.org/mod/ubboard/article.php?bwid=1", listUrl))
        assertEquals(null, BoardHtml.articleUrl("view.php?id=11&page=2", listUrl))
        assertEquals("https://klms.kaist.ac.kr/mod/courseboard/article.php?id=3&bwid=7",
            BoardHtml.articleUrl("article.php?id=3&bwid=7#c", "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=3"))
    }

    @Test fun noticeNames() {
        assertTrue(BoardHtml.isNotice("공지사항"))
        assertTrue(BoardHtml.isNotice("Course Notice"))
        assertFalse(BoardHtml.isNotice("Q&A"))
        assertEquals(1, BoardHtml.noticeIndex(listOf("Q&A", "Announcements")))
        assertEquals(0, BoardHtml.noticeIndex(listOf("Q&A", "자료실")))
    }

    @Test fun safeNamesDropNumbersAndOddNames() {
        assertEquals("ubboard_table", BoardHtml.safeName("ubboard_table"))
        assertEquals("#", BoardHtml.safeName("user-2021123456"))
        assertEquals("#", BoardHtml.safeName("홍길동"))
    }
}

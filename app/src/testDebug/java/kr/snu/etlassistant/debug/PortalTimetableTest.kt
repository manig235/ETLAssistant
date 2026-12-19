package kr.snu.etlassistant.debug

import kr.snu.etlassistant.debug.PortalTimetable as P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalTimetableTest {

    private val main = "https://portal.yonsei.ac.kr/main/index.jsp"

    @Test fun onlyYonseiHttps() {
        assertTrue(P.allowed("https://portal.yonsei.ac.kr/x"))
        assertTrue(P.allowed("https://underwood1.yonsei.ac.kr/a.do"))
        assertFalse(P.allowed("http://portal.yonsei.ac.kr/"))
        assertFalse(P.allowed("https://yonsei.ac.kr.evil.com/"))
        assertFalse(P.allowed("https://u:p@portal.yonsei.ac.kr/"))
        assertFalse(P.allowed("https://portal.yonsei.ac.kr:8443/"))
        assertEquals("portal.yonsei.ac.kr/main/index.jsp?sid", P.at("https://portal.yonsei.ac.kr/main/index.jsp?sid=2021123456"))
        assertEquals("portal.yonsei.ac.kr/user/{n}/{x}", P.at("https://portal.yonsei.ac.kr/user/2021123456/a%20b"))
        assertFalse("2021123456" in P.at("https://portal.yonsei.ac.kr/main/index.jsp?sid=2021123456"))
        assertEquals("https://evil.example(허용 밖)", P.at("https://evil.example/a?token=1"))
    }

    @Test fun timetableLinksKeepShapesOnly() {
        val html = """<ul><li><a href="/main/menu.jsp?menuId=123&amp;stdNo=2021123456">내 시간표</a></li>
            <li><a href="#" onclick="openMenu('TT', '2021123456')">강의시간표 조회</a></li>
            <li><a href="https://evil.example/tt">시간표</a></li><li><a href="/x.jsp">공지</a></li></ul>"""
        val links = P.timetableLinks(html, main)
        val shapes = links.joinToString(" | ")
        assertFalse(shapes, "2021123456" in shapes)
        assertTrue(shapes, "portal.yonsei.ac.kr/main/menu.jsp?menuId&stdNo" in shapes)
        assertTrue(shapes, "자바스크립트 openMenu" in shapes)
        assertTrue(shapes, "(허용 밖)" in shapes)
        assertEquals(3, links.size)
        assertEquals("https://portal.yonsei.ac.kr/main/menu.jsp?menuId=123&stdNo=2021123456", links.firstNotNullOf { it.url })
    }

    @Test fun stopsAtLoginAndAutoPost() {
        assertEquals("비밀번호 칸", P.loginWall("<form><input type=password name=pw></form>", main))
        assertEquals("로그인 꼴 경로", P.loginWall("<p>x</p>", "https://infra.yonsei.ac.kr/sso/login.do"))
        assertNull(P.loginWall("<table></table>", main))
        val relay = """<body onload="document.forms[0].submit()"><form method="post" action="https://portal.yonsei.ac.kr/sso/acs.do"><input type=hidden name=SAMLResponse value="SECRET"></form></body>"""
        assertEquals("portal.yonsei.ac.kr/sso/acs.do", P.autoPost(relay, main))
        assertNull(P.autoPost("<form method=post action=a.do></form>", main))
        assertEquals("https://portal.yonsei.ac.kr/main/main.jsp", P.softRedirect("<script>location.href='/main/main.jsp';</script>", main))
        assertEquals("https://portal.yonsei.ac.kr/a.jsp", P.softRedirect("<meta http-equiv=\"refresh\" content=\"0; url=/a.jsp\">", main))
    }

    @Test fun summaryCountsShapesNotValues() {
        val html = """<table id="tt"><tr><th></th><th>월</th><th>화</th><th>수</th><th>목</th><th>금</th></tr>
            <tr><td>1</td><td>EEE2001-01-00<br>회로이론<br>공학관 B039</td><td></td><td rowspan="2">CSI2103 자료구조 IBK 101</td><td></td><td></td></tr>
            <tr><td>2</td><td>09:00</td><td></td><td></td><td>김교수</td></tr></table>
            <script>${'$'}.ajax({url:"/sch/tt/selectTimetable.do?stdNo=2021123456"});</script>"""
        val out = P.summary(html, "https://underwood1.yonsei.ac.kr/sch/tt.jsp").joinToString("\n")
        for (v in listOf("회로이론", "자료구조", "공학관", "B039", "IBK", "EEE2001", "CSI2103", "김교수", "2021123456", "09:00")) assertFalse("값이 나옴: $v\n$out", v in out)
        assertTrue(out, "행 3, 열 최대 6, 요일 머리글 5개, 교시 꼴 칸 2, 시각(99:99) 칸 1, 과목코드 꼴 2" in out)
        assertTrue(out, "강의실 꼴 1" in out) // "공학관 B039"(IBK 101은 띄어 써서 안 셈)
        assertTrue(out, "rowspan 칸 1" in out)
        assertTrue(out, "underwood1.yonsei.ac.kr/sch/tt/selectTimetable.do?stdNo" in out)
        assertTrue(out, "\$.ajax" in out)
    }
}

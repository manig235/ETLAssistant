package kr.snu.etlassistant.schoolnotice

import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.NoticeRouting
import kr.snu.etlassistant.notify.NoticeTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SchoolNoticeCheckTest {
    private val board = SchoolNoticeBoards.byId("aerospace")!!
    private val today = LocalDate.of(2026, 12, 8)
    private val posts = board.parse(SchoolNoticeFixture.AEROSPACE, board)

    @Test fun singlePostOpensOriginalAndOffersAgenda() {
        val n = SchoolNoticeCheck.notice(board, posts.take(1), today)
        assertEquals(Channel.SCHOOL_NOTICE, n.channel)
        assertEquals("항공우주공학과 새 공지", n.title)
        assertEquals("https://aerospace.snu.ac.kr/board/notice?bm=v&bbsidx=31608", n.browserUrl)
        assertEquals(NoticeTap.BROWSER, NoticeRouting.tap(n))
        assertTrue(n.bigText!!.endsWith("\n일정: 12/11(금)~12/28(월)"))
        assertEquals("내 일정에 넣기", n.prefillAction)
        assertTrue(n.prefill!!.contains("일정: 12/11(금)~12/28(월)"))
    }

    @Test fun bundleOpensBoardList() {
        val n = SchoolNoticeCheck.notice(board, posts, today)
        assertEquals("항공우주공학과 새 공지 2개", n.title)
        assertEquals(board.url, n.browserUrl)
        assertNull(n.prefill)
        assertEquals("school-notice:aerospace", n.tag)
        assertTrue(n.bigText!!.startsWith("• 2026학년도 2학기 강의평가"))
    }
}

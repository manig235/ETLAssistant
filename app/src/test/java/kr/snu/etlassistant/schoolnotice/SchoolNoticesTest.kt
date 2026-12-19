package kr.snu.etlassistant.schoolnotice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SchoolNoticesTest {
    private fun board(id: String) = SchoolNoticeBoards.byId(id)!!
    private fun parse(id: String, html: String) = board(id).let { it.parse(html, it) }

    @Test fun parsesSnuMainBoard() {
        val posts = parse("snu", SchoolNoticeFixture.SNU)
        assertEquals(listOf("180455", "179675", "178199"), posts.map { it.id })
        assertEquals("개인정보 처리방침 개정 고지(2026년 12월 8일자)", posts[0].title) // "첨부파일 있음" 표시는 빠진다
        assertEquals(LocalDate.of(2026, 12, 2), posts[0].date) // 제목 속 날짜가 아니라 등록일 칸
        assertEquals("https://www.snu.ac.kr/snunow/notice/genernal?md=v&bbsidx=180455", posts[0].url)
    }

    @Test fun parsesEngineeringBoardWithEntitiesAndPinnedRows() {
        val posts = parse("eng", SchoolNoticeFixture.ENG)
        assertEquals(listOf("8576", "8574", "8589", "8587"), posts.map { it.id })
        assertEquals("[서울대 공대 정보화지원실] 신규 GPU 플랫폼(Mondrian AI 'Runyour Cloud') 오프라인 사용자 교육 안내 (12/17)", posts[1].title)
        assertEquals(LocalDate.of(2026, 12, 8), posts[2].date)
        assertEquals("https://eng.snu.ac.kr/communication/notice/notice?md=v&bbsidx=8589", posts[2].url)
    }

    @Test fun parsesDepartmentBoardsAndDropsPageParam() {
        val aero = parse("aerospace", SchoolNoticeFixture.AEROSPACE)
        assertEquals(listOf("31608", "31609"), aero.map { it.id })
        assertEquals("https://aerospace.snu.ac.kr/board/notice?bm=v&bbsidx=31608", aero[0].url)
        assertEquals(LocalDate.of(2026, 12, 7), aero[0].date)
        val naoe = parse("naoe", SchoolNoticeFixture.NAOE)
        assertEquals(listOf("21653", "21642"), naoe.map { it.id })
        assertEquals(LocalDate.of(2026, 11, 30), naoe[1].date) // 제목의 "2026. 12. 2."가 아니라 등록일
        // 원자핵공학과는 조선해양공학과와 같은 모양이다.
        assertEquals(listOf("21653", "21642"), parse("nucleng", SchoolNoticeFixture.NAOE.replace("/news/notice", "/community/notice")).map { it.id })
    }

    @Test fun linksToOtherHostsOrHttpAreDropped() {
        val b = board("eng")
        assertNull(SchoolNoticeParser.resolve(b, "https://evil.example/x?md=v&bbsidx=1"))
        assertNull(SchoolNoticeParser.resolve(b, "http://eng.snu.ac.kr/x?md=v&bbsidx=1"))
        assertNull(SchoolNoticeParser.resolve(b, "javascript:alert(1)"))
        assertTrue(parse("eng", "<tr><td><a href=\"https://evil.example/a?md=v&bbsidx=9\">x</a></td></tr>").isEmpty())
    }

    @Test fun boardsTableIsHttpsWithUniqueIds() {
        assertEquals(SchoolNoticeBoards.ALL.size, SchoolNoticeBoards.ALL.map { it.id }.toSet().size)
        assertTrue(SchoolNoticeBoards.ALL.all { it.url.startsWith("https://") && it.host.endsWith(".snu.ac.kr") })
    }

    private fun post(id: String, title: String = "글 $id") = BoardPost(id, title, null, "https://eng.snu.ac.kr/x?md=v&bbsidx=$id")
    private val now = 10_000_000_000L

    @Test fun firstReadIsBaselineThenOnlyNewPosts() {
        val (base, none) = SchoolNoticePlan.apply(null, listOf(post("3"), post("2")), now, emptyList())
        assertTrue(none.isEmpty())
        assertTrue(base.ready)
        val (next, fresh) = SchoolNoticePlan.apply(base, listOf(post("4"), post("3"), post("2")), now + 1, emptyList())
        assertEquals(listOf("4"), fresh.map { it.id })
        assertEquals(listOf("4", "3", "2"), next.seen)
    }

    @Test fun failureKeepsRecordAndRetriesSooner() {
        val (s, fresh) = SchoolNoticePlan.apply(null, emptyList(), now, emptyList())
        assertTrue(fresh.isEmpty())
        assertTrue(!s.ready)
        val chosen = listOf(board("eng"))
        val state = SchoolNoticeState(mapOf("eng" to s))
        assertTrue(SchoolNoticePlan.due(state, chosen, now + SchoolNoticePlan.RETRY_MS - 11 * 60_000).isEmpty())
        assertEquals(chosen, SchoolNoticePlan.due(state, chosen, now + SchoolNoticePlan.RETRY_MS))
        // 실패 뒤 처음 성공한 읽기도 기준선(알리지 않음).
        val (_, after) = SchoolNoticePlan.apply(s, listOf(post("1")), now, emptyList())
        assertTrue(after.isEmpty())
    }

    @Test fun dueEveryThreeHoursPerBoardAndPrunesUnchosen() {
        val chosen = listOf(board("eng"), board("snu"))
        val state = SchoolNoticeState(mapOf("eng" to BoardState(listOf("1"), now, true), "naoe" to BoardState(listOf("1"), now, true)))
        assertEquals(listOf("snu"), SchoolNoticePlan.due(state, chosen, now + 60_000).map { it.id })
        assertEquals(listOf("eng", "snu"), SchoolNoticePlan.due(state, chosen, now + SchoolNoticePlan.INTERVAL_MS).map { it.id })
        assertEquals(setOf("eng"), SchoolNoticePlan.prune(state, chosen).boards.keys)
    }

    @Test fun keywordsFilterButStillMarkSeen() {
        val kws = SchoolNoticePlan.keywords(" 장학, 교환학생 ,,수강신청，장학 ")
        assertEquals(listOf("장학", "교환학생", "수강신청"), kws)
        val base = BoardState(listOf("1"), now, true)
        val (next, fresh) = SchoolNoticePlan.apply(base, listOf(post("3", "중국 정부초청 장학생 선발"), post("2", "식당 휴무 안내"), post("1")), now, kws)
        assertEquals(listOf("3"), fresh.map { it.id })
        assertEquals(listOf("3", "2", "1"), next.seen)
        assertTrue(SchoolNoticePlan.keywords("").isEmpty())
    }

    @Test fun seenIsCapped() {
        val base = BoardState((1..300).map { "$it" }, now, true)
        val (next, _) = SchoolNoticePlan.apply(base, listOf(post("new")), now, emptyList())
        assertEquals(SchoolNoticePlan.SEEN_MAX, next.seen.size)
        assertEquals("new", next.seen.first())
    }

    @Test fun stateRoundTrips() {
        val s = SchoolNoticeState(mapOf("eng" to BoardState(listOf("2", "1"), now, true)))
        assertEquals(s, SchoolNoticeState.fromJson(s.toJson()))
        assertEquals(SchoolNoticeState(), SchoolNoticeState.fromJson("broken"))
    }

    @Test fun periodLineFromTitleOnly() {
        val today = LocalDate.of(2026, 12, 8)
        assertEquals("일정: 12/11(금)~12/28(월)", SchoolNoticePlan.periodLine("2026학년도 2학기 강의평가 실시 안내(12/11(금)~12/28(월))", LocalDate.of(2026, 12, 7), today))
        assertEquals("신청 기간: ~12/4(금)", SchoolNoticePlan.periodLine("김태완 교수 기념 강연 신청 안내(~12/4(금) 까지)", LocalDate.of(2026, 11, 30), today))
        assertEquals("일정: 12/2(수)", SchoolNoticePlan.periodLine("[2026-2 박사학위논문 공개발표] 2026. 12. 2.(수) 선박저항성능연구실", null, today))
        assertNull(SchoolNoticePlan.periodLine("2027학년도 1학기 국가근로장학사업 1차 학생 신청 기간 안내", null, today))
        assertNull(SchoolNoticePlan.periodLine("2027-2028 중국 정부초청 장학생 선발 안내", null, today))
    }
}

package kr.snu.etlassistant.etl

import org.junit.Assert.*
import org.junit.Test

class ScoreSummaryTest {
    private fun row(id: String, cid: Long?, course: String, title: String, at: Long, stats: ScoreStatistics, my: Double?) =
        ScoreRow(ScoreStatEntry(id, ScoreSource.MANUAL, cid, course, null, title, stats, my, null, at), listOf(id), listOf(ScoreSource.MANUAL))

    private val rows = listOf(
        row("a", 1, "2026-2 선형대수(001)", "기말고사", 300, ScoreStatistics(min = 0.0, max = 100.0, count = 10, mean = 60.0, exact = ExactRank(80.0, 1, 1)), 80.0),
        row("b", 1, "2026-2 선형대수(001)", "중간고사", 100, ScoreStatistics(min = 0.0, q1 = 40.0, median = 50.0, q3 = 70.0, max = 100.0, mean = 52.0), 75.0),
        row("c", 1, "2026-2 선형대수(001)", "퀴즈 1", 200, ScoreStatistics(mean = 8.0, max = 10.0), 7.0),
        row("d", 1, "2026-2 선형대수(001)", "퀴즈 2", 250, ScoreStatistics(mean = 6.0), null),
        row("e", 2, "2026-2 일반물리", "중간고사", 150, ScoreStatistics(mean = 50.0), 50.0),
        row("f", null, "직접 넣은 과목", "시험", 10, ScoreStatistics(mean = 1.0), null),
    )

    @Test fun coursesAndSelection() {
        val courses = ScoreSummary.courses(rows)
        assertEquals(listOf("id:1", "id:2", "name:직접 넣은 과목"), courses.map { it.key })
        assertEquals("id:2", ScoreSummary.selected("id:2", courses))
        assertEquals(ScoreSummary.ALL, ScoreSummary.selected("id:9", courses)) // 사라진 과목은 전체로
        assertEquals(ScoreSummary.ALL, ScoreSummary.selected(null, courses))
        assertEquals(rows, ScoreSummary.rowsOf(rows, ScoreSummary.ALL))
        assertEquals(listOf("중간고사", "퀴즈 1", "퀴즈 2", "기말고사"), ScoreSummary.rowsOf(rows, "id:1").map { it.entry.title })
    }

    @Test fun chipsListRecognizedCoursesWithoutStats() {
        // 이번 학기 eTL 과목(통계 없는 기계공학개론 포함)과 시간표에 직접 추가한 수업(음수 ID). 통계가 있는 과목은 한 번만, 저장된 이름이 먼저.
        val known = listOf(
            ScoreSummary.Course(ScoreSummary.idKey(1), "2026-2 선형대수 (바뀐 이름)"),
            ScoreSummary.Course(ScoreSummary.idKey(3), "2026-2 기계공학개론(001)"),
            ScoreSummary.Course(ScoreSummary.idKey(-2), "기계공학 실습"),
            ScoreSummary.Course(ScoreSummary.idKey(-2), "기계공학 실습"),
            ScoreSummary.Course(ScoreSummary.idKey(4), ""),
        )
        val courses = ScoreSummary.courses(rows, known)
        assertEquals(listOf("id:3", "id:1", "id:2", "id:-2", "name:직접 넣은 과목"), courses.map { it.key })
        assertEquals("2026-2 선형대수(001)", courses.single { it.key == "id:1" }.name)
        // 통계 없는 과목을 골라 둔 것도 기억한다(칩에 있으면).
        assertEquals("id:3", ScoreSummary.selected("id:3", courses))
        assertTrue(ScoreSummary.rowsOf(rows, "id:3").isEmpty())
        // 통계가 하나도 없어도 칩은 보인다.
        assertEquals(listOf("id:3", "id:-2"), ScoreSummary.courses(emptyList(), known.drop(1)).map { it.key })
        assertEquals(-2L, ScoreSummary.courseId("id:-2"))
        assertEquals(1L, ScoreSummary.courseId(ScoreSummary.idKey(1)))
        assertNull(ScoreSummary.courseId("name:직접 넣은 과목"))
        assertNull(ScoreSummary.courseId(ScoreSummary.ALL))
        // 예전처럼 부르면(인식한 과목 없이) 그대로.
        assertEquals(ScoreSummary.courses(rows), ScoreSummary.courses(rows, emptyList()))
    }

    @Test fun summaryUsesOnlyKnownValuesInDateOrder() {
        val s = ScoreSummary.of(ScoreSummary.rowsOf(rows, "id:1"), pending = 2)
        assertEquals(4, s.count)
        assertEquals(2, s.pending)
        // 내 점수와 평균이 둘 다 있는 항목만.
        assertEquals(listOf("중간고사" to "+23점", "퀴즈 1" to "−1점", "기말고사" to "+20점"), s.diffs.map { it.title to it.label })
        // 위치: 사분위 어림(범위) → 평균만 있는 퀴즈는 % 모름이라 뺌 → 파일로 센 정확한 값.
        assertEquals(listOf("중간고사", "기말고사"), s.trend.map { it.title })
        assertFalse(s.trend[0].exact)
        assertTrue(s.trend[0].label.startsWith("상위 약"))
        assertEquals("상위 20%", s.trend[1].label)
        assertTrue(s.trend[1].exact)
        assertEquals("평균과 같음", ScoreSummary.of(ScoreSummary.rowsOf(rows, "id:2"), 0).diffs.single().label)
        assertTrue(ScoreSummary.of(ScoreSummary.rowsOf(rows, "id:2"), 0).trend.isEmpty())
    }
}

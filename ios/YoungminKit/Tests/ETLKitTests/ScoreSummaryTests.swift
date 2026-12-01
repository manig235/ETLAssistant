import Foundation
import Testing
@testable import ETLKit

/// 성적 통계 과목별 보기(Kotlin `ScoreSummaryTest`).
struct ScoreSummaryTests {
    private func row(_ id: String, _ cid: Int64?, _ course: String, _ title: String, _ at: Int64, _ stats: ScoreStatistics, _ my: Double?) -> ScoreRow {
        ScoreRow(ScoreStatEntry(id, .MANUAL, cid, course, nil, title, stats, my, nil, at), [id], [.MANUAL])
    }

    private var rows: [ScoreRow] {
        [
            row("a", 1, "2026-2 선형대수(001)", "기말고사", 300, ScoreStatistics(min: 0, max: 100, mean: 60, count: 10, exact: ExactRank(80, 1, 1)), 80),
            row("b", 1, "2026-2 선형대수(001)", "중간고사", 100, ScoreStatistics(min: 0, max: 100, mean: 52, q1: 40, median: 50, q3: 70), 75),
            row("c", 1, "2026-2 선형대수(001)", "퀴즈 1", 200, ScoreStatistics(max: 10, mean: 8), 7),
            row("d", 1, "2026-2 선형대수(001)", "퀴즈 2", 250, ScoreStatistics(mean: 6), nil),
            row("e", 2, "2026-2 일반물리", "중간고사", 150, ScoreStatistics(mean: 50), 50),
            row("f", nil, "직접 넣은 과목", "시험", 10, ScoreStatistics(mean: 1), nil),
        ]
    }

    @Test func coursesAndSelection() {
        let courses = ScoreSummary.courses(rows)
        #expect(courses.map(\.key) == ["id:1", "id:2", "name:직접 넣은 과목"])
        #expect(ScoreSummary.selected("id:2", courses) == "id:2")
        #expect(ScoreSummary.selected("id:9", courses) == ScoreSummary.ALL) // 사라진 과목은 전체로
        #expect(ScoreSummary.selected(nil, courses) == ScoreSummary.ALL)
        #expect(ScoreSummary.rowsOf(rows, ScoreSummary.ALL) == rows)
        #expect(ScoreSummary.rowsOf(rows, "id:1").map(\.entry.title) == ["중간고사", "퀴즈 1", "퀴즈 2", "기말고사"])
    }

    @Test func knownCoursesWithoutStatsBecomeChips() {
        let courses = ScoreSummary.courses(rows, known: [(id: 2, name: "2026-2 일반물리"), (id: 3, name: "2026-2 글쓰기"), (id: -5, name: "직접 넣은 수업")])
        #expect(courses.map(\.key) == ["id:3", "id:1", "id:2", "name:직접 넣은 과목", "id:-5"])
        #expect(ScoreSummary.rowsOf(rows, "id:3").isEmpty)
        #expect(ScoreSummary.selected("id:3", courses) == "id:3")
    }

    @Test func summaryUsesOnlyKnownValuesInDateOrder() throws {
        let s = ScoreSummary.of(ScoreSummary.rowsOf(rows, "id:1"), pending: 2)
        #expect(s.count == 4)
        #expect(s.pending == 2)
        // 내 점수와 평균이 둘 다 있는 항목만.
        #expect(s.diffs.map { "\($0.title) \($0.label)" } == ["중간고사 +23점", "퀴즈 1 −1점", "기말고사 +20점"])
        // 위치: 사분위 어림(범위) → 평균만 있는 퀴즈는 % 모름이라 뺌 → 파일로 센 정확한 값.
        #expect(s.trend.map(\.title) == ["중간고사", "기말고사"])
        #expect(s.trend.count == 2)
        #expect(!s.trend[0].exact)
        #expect(s.trend[0].label.hasPrefix("상위 약"))
        #expect(s.trend[1].label == "상위 20%")
        #expect(s.trend[1].exact)
        let physics = ScoreSummary.of(ScoreSummary.rowsOf(rows, "id:2"), pending: 0)
        #expect(physics.diffs.single?.label == "평균과 같음")
        #expect(physics.trend.isEmpty)
    }
}

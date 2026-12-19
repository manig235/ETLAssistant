import Foundation
import Testing
@testable import ETLKit

/// 성적 공지 본문 → 점수 분포(Kotlin `ScoreStatsParserTest`). 여러 형식, 여러 시험·분반, 날짜·시각 무시, 애매하면 저장하지 않기.
struct ScoreStatsParserTests {
    private func parse(_ title: String, _ body: String) -> ScoreStatsParser.Result { ScoreStatsParser.parse(title, body) }

    private func one(_ title: String, _ body: String) throws -> ScoreStatsParser.Item {
        let r = parse(title, body)
        #expect(r.confident, "confident 아님: \(r.reason ?? "") \(r.items)")
        #expect(r.items.count == 1, "\(r.items)")
        return try #require(r.items.first)
    }

    @Test func koreanSentence() throws {
        let it = try one("중간고사 결과 공지", "중간고사 평균 62.4점, 표준편차 15.1, 최고점 98점, 최저점 12점입니다. (100점 만점)")
        #expect(it.label == "중간고사")
        #expect(it.key == "mid")
        #expect(it.stats.mean == 62.4)
        #expect(it.stats.stddev == 15.1)
        #expect(it.stats.max == 98)
        #expect(it.stats.min == 12)
        #expect(it.points == 100)
    }

    @Test func englishLinesWithQuartiles() throws {
        let it = try one("Midterm Grades", "Midterm scores are now available.\nMean: 62.4 / Std: 15.1\nMax: 98, Min: 12\nQ1 48, Q2 63, Q3 77")
        #expect(it.key == "mid")
        #expect(it.stats.q1 == 48)
        #expect(it.stats.median == 63)
        #expect(it.stats.q3 == 77)
        #expect(it.stats.stddev == 15.1)
    }

    @Test func outOfAndTitleExamNumber() throws {
        let it = try one("[I2EP] Exam1 성적 공개 및 클레임 공지", "Exam 1 statistics: average 71.3 out of 100, median 73, standard deviation 12.4. Claims until Dec 3.")
        #expect(it.key == "exam1")
        #expect(it.stats.mean == 71.3)
        #expect(it.stats.median == 73)
        #expect(it.stats.stddev == 12.4)
        #expect(it.points == 100)
    }

    @Test func slashPointsAndParenPoints() throws {
        let it = try one("Quiz 2 results", "Average 62.4/100, highest 98/100, lowest 20/100")
        #expect(it.key == "quiz2")
        #expect(it.points == 100)
        let k = try one("중간고사 성적", "평균 62.4점(100점 만점), 최고 95점")
        #expect(k.points == 100)
        #expect(k.stats.mean == 62.4)
    }

    @Test func koreanQuartileWords() throws {
        let it = try one("기말고사 점수 공개", "기말고사\n- 평균: 58.2\n- 1사분위: 45, 중앙값: 60, 3사분위: 72\n- 최고 96 / 최저 8")
        #expect(it.key == "final")
        #expect(it.stats.q1 == 45)
        #expect(it.stats.median == 60)
        #expect(it.stats.q3 == 72)
        let h = try one("중간고사 성적", "하위 25% 41점, 중간값 55점, 상위 25% 70점, 평균 54.9점")
        #expect(h.stats.q1 == 41)
        #expect(h.stats.q3 == 70)
    }

    @Test func multipleExamsInOnePost() {
        let r = parse("시험 성적 안내", "중간고사: 평균 62, 최고 95\n기말고사: 평균 58, 최고 92, 표준편차 14")
        #expect(r.confident, "\(r.reason ?? "")")
        #expect(r.items.map(\.key) == ["mid", "final"])
        #expect(r.items.count == 2 && r.items[1].stats.mean == 58)
        let inline = parse("성적 통계", "중간 평균 62, 최고 95 / 기말 평균 58, 최고 92")
        #expect(inline.confident, "\(inline.reason ?? "")")
        #expect(inline.items.map(\.key) == ["mid", "final"])
    }

    @Test func sectionsBecomeSeparateItems() {
        let r = parse("중간고사 성적 공지", "1분반 평균 60.2, 표준편차 14\n2분반 평균 63.5, 표준편차 13")
        #expect(r.confident, "\(r.reason ?? "")")
        #expect(r.items.map(\.section) == [1, 2])
        #expect(r.items.allSatisfy { $0.key == "mid" })
    }

    @Test func htmlTableColumnsAreFields() throws {
        let html = "<p>중간고사 통계입니다.</p><table><tr><th>구분</th><th>평균</th><th>표준편차</th><th>최고</th><th>최저</th></tr>" +
            "<tr><td>중간고사</td><td>62.4</td><td>15.1</td><td>98</td><td>12</td></tr></table><p>이의신청: 11월 30일 18:00까지</p>"
        let it = try one("중간고사 성적", ScoreStatsParser.textFromHtml(html))
        #expect(it.stats.mean == 62.4)
        #expect(it.stats.min == 12)
    }

    @Test func htmlTableRowsAreFieldsColumnsAreExams() {
        let html = "<table><tr><th></th><th>중간고사</th><th>기말고사</th></tr><tr><td>평균</td><td>62</td><td>58</td></tr>" +
            "<tr><td>최고점</td><td>95</td><td>92</td></tr></table>"
        let r = parse("성적 공개", ScoreStatsParser.textFromHtml(html))
        #expect(r.confident, "\(r.reason ?? "")")
        #expect(r.items.map(\.key) == ["mid", "final"])
        #expect(r.items.count == 2 && r.items[1].stats.max == 92)
    }

    @Test func markdownAndPlainTables() throws {
        let md = try one("중간고사 결과", "| 구분 | 평균 | 표준편차 |\n|---|---|---|\n| 중간 | 62.4 | 15.1 |")
        #expect(md.key == "mid")
        #expect(md.stats.stddev == 15.1)
        let plain = try one("Quiz 2 결과", "평균 표준편차 최고점 최저점\n62.4 15.1 98 12")
        #expect(plain.key == "quiz2")
        #expect(plain.stats.max == 98)
    }

    @Test func datesTimesRoomsAreIgnored() throws {
        let it = try one("중간고사 성적 공개", "시험일: 10월 23일 15:30, 301동 118호\n평균 62.4점, 최고 98점\n이의신청은 11월 30일까지 조교실(302동 310호)로")
        #expect(it.stats.mean == 62.4)
        #expect(it.stats.max == 98)
        #expect(it.stats.min == nil)
        #expect(it.points == nil)
    }

    @Test func countWithPeople() throws {
        let it = try one("Exam 2 grades", "응시 인원 45명, 평균 61.2, 최고 97")
        #expect(it.stats.count == 45)
        #expect(it.key == "exam2")
    }

    @Test func proseMiddleDoesNotSwitchExam() throws {
        #expect(try one("기말고사 성적", "수업 중간에 말씀드린 대로 평균 58, 최고 92입니다.").key == "final")
    }

    @Test func ambiguousCasesAreNotConfident() {
        #expect(!parse("중간고사 성적", "평균과 표준편차는 각각 62.4, 15.1입니다").confident)
        #expect(!parse("중간고사 성적", "히스토그램은 첨부 그림을 참고하세요.").confident)
        #expect(!parse("중간고사 성적", "평균 62점, 최고 95점. 정정합니다: 평균 65점").confident)
        #expect(!parse("중간고사 성적", "평균 62%, 최고 95%").confident)
        #expect(!parse("중간고사 성적", "평균 62점입니다.").confident)
        #expect(!parse("중간고사 성적", "평균(100점 만점 기준) 62.4").confident)
        #expect(!parse("성적", "평균 62, 최고 95\n평균 70, 최고 99").confident)
        // 순서가 맞지 않는 값(최저 > 최고).
        #expect(!parse("중간고사 성적", "평균 50, 최고 40, 최저 60").confident)
    }

    @Test func comparisonSentencesAreSkipped() {
        let r = parse("중간고사 성적", "지난 학기보다 평균이 5점 올랐습니다. 평균 62, 최고 95")
        #expect(r.confident, "\(r.reason ?? "")")
        #expect(r.items.single?.stats.mean == 62)
    }

    /// S22 실측 공지 형식(숫자는 바꿈): 평균 / 만점, 표준편차, 이름과 값을 "/"로 묶은 줄.
    @Test func slashGroupedFiveNumberSummary() throws {
        let body = "Dear class,\nThe midterm exam results are now available.\nMidterm Exam Statistics\n- \nAverage: 61.3 / 80\n- \nStandard Deviation: 9.8\n- \n" +
            "Min/Q1/Q2/Q3/Max: 30 / 55 / 62 / 70 / 79\nYou can check your scores by following the steps below.\nEnter your Student ID (ex. 2026-12345)."
        let it = try one("Midterm Grades", body)
        #expect(it.key == "mid")
        #expect(it.stats.mean == 61.3)
        #expect(it.points == 80)
        #expect(it.stats.stddev == 9.8)
        #expect(it.stats.min == 30)
        #expect(it.stats.q1 == 55)
        #expect(it.stats.median == 62)
        #expect(it.stats.q3 == 70)
        #expect(it.stats.max == 79)
        let ko = try one("중간고사 성적", "평균/표준편차/최고/최저: 62.4/15.1/98/12")
        #expect(ko.stats.stddev == 15.1)
        #expect(ko.stats.min == 12)
    }

    /// S22 실측 형식: "Q0: 105점" … "Q4: 140점"(다섯 수 요약), 뒤에 클레임 일정(날짜·시각·강의실)이 있다.
    @Test func q0ToQ4LinesWithClaimSchedule() throws {
        let body = "Exam1 성적이 공개되었습니다.\n-\nQ1: 105점\n-\nQ2: 118점\n-\nQ3: 127점\n-\nQ4: 140점\n클레임은 아래 시간에 진행됩니다.\n" +
            "11-24(월) 18:00 - 19:00 301동 118호\n11-25(화) 18:00 - 19:00 301동 118호\n해당 시간에 참여하지 못하는 학생은 메일로 연락바랍니다."
        let it = try one("[I2EP] Exam1 성적 공개 및 클레임 공지", body)
        #expect(it.key == "exam1")
        #expect(it.stats.q1 == 105)
        #expect(it.stats.median == 118)
        #expect(it.stats.q3 == 127)
        #expect(it.stats.max == 140)
        #expect(it.stats.mean == nil)
        #expect(it.fieldCount == 4)
    }

    @Test func examKeysForAssignmentNames() {
        #expect(ScoreStatsParser.examKey("I2EP_Exam_1")?.first == "exam1")
        #expect(ScoreStatsParser.examKey("중간고사")?.first == "mid")
        #expect(ScoreStatsParser.examKey("Midterm Exam")?.first == "mid")
        #expect(ScoreStatsParser.examKey("HW 3")?.first == "hw3")
        #expect(ScoreStatsParser.examKey("2차 퀴즈")?.first == "quiz2")
        #expect(ScoreStatsParser.examKey("기말고사 (온라인)")?.first == "final")
        #expect(ScoreStatsParser.examKey("Example problems")?.first == nil)
        #expect(ScoreStatsParser.examKey("출석") == nil)
    }

    @Test func scoreStatsAnnouncementWords() {
        #expect(Queries.isScoreStatsAnnouncement("중간고사 성적 공개", "평균 62점"))
        #expect(!Queries.isScoreStatsAnnouncement("과제 3 안내", "평균 소요 시간은 3시간"))
        #expect(Queries.mayHaveScoreStats("HW 3", "mean 60, median 62"))
        #expect(!Queries.mayHaveScoreStats("HW 3", "평균 소요 시간은 3시간"))
        // 시험 일정 공지("Exam 1")는 성적 공지로 보지 않는다.
        #expect(!Queries.mayHaveScoreStats("Exam 1", "mean 60, median 62"))
    }
}

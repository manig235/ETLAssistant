import Foundation
import Testing
import ETLKit
@testable import NotifyKit

/// 성적 통계의 알림 쪽(Kotlin `ScoreStatsNotifyTest`): 성적 알림 한 줄, "성적 통계" 알림과 기준선, 공지 자동 저장·맞추기·알림 줄, "통계 저장" 버튼.
struct ScoreStatsNotifyTests {
    private let now = instant("2026-11-19T03:00:00Z")
    private let stats = ScoreStatistics(min: 10, max: 95, mean: 71)
    private var due: Int64 { now.addingTimeInterval(-3 * 86_400).epochMilli }

    private func graded(_ score: Double?, st: ScoreStatistics?? = .none, name: String = "중간고사", aid: Int64 = 7, cid: Int64 = 5,
                        points: Double? = 100) -> AssignmentItem {
        AssignmentItem(courseId: cid, courseName: "2026-2 제어공학개론 (001)", assignmentId: aid, name: name, due: now.addingTimeInterval(-3 * 86_400),
                       online: true, points: points, url: "https://myetl.snu.ac.kr/courses/\(cid)/assignments/\(aid)", submitted: true,
                       missing: false, score: score, stats: st ?? stats)
    }

    private func snap(_ a: AssignmentItem..., ann: [AnnouncementItem] = []) -> Snapshot { Snapshot(now, a, ann) }

    // ---- 성적 알림 ----------------------------------------------------------------

    @Test func gradeAlertGetsStatsLine() throws {
        let prev = WatchState(true, ["5:7": WatchRecord("중간고사", "c", due, nil)], submitInitialized: true, statsInitialized: true)
        let (_, notices) = AssignmentWatch.diff(prev, snap(graded(78)), now)
        let n = try #require(notices.single)
        #expect(n.title.hasPrefix("성적"))
        #expect(n.text == "중간고사 · 78 / 100")
        #expect(n.bigText == "중간고사 · 78 / 100\n평균 71 · 내 점수 78 · 평균보다 7점 높아요")
    }

    @Test func statsAppearingLaterGetOwnAlertOnceAndBaselineAfterUpdate() throws {
        // 업데이트 뒤 첫 확인(statsInitialized=false): 이미 채점된 과제에 분포가 있어도 알리지 않고 기록만.
        let old = WatchState(true, ["5:7": WatchRecord("중간고사", "c", due, 78)], submitInitialized: true)
        let (s1, n1) = AssignmentWatch.diff(old, snap(graded(78)), now)
        #expect(n1.isEmpty)
        #expect(s1.statsInitialized)
        #expect(s1.records["5:7"]?.statsSeen == true)
        // 기준선 뒤: 점수는 그대로인데 분포가 처음 보이면 "성적 통계" 한 번.
        let before = WatchState(true, ["5:7": WatchRecord("중간고사", "c", due, 78)], submitInitialized: true, statsInitialized: true)
        let (s2, n2) = AssignmentWatch.diff(before, snap(graded(78)), now)
        #expect(n2.single?.title == "성적 통계 · 2026-2 제어공학개론 (001)")
        #expect(n2.single?.text == "중간고사 · 평균 71 · 내 점수 78 · 평균보다 7점 높아요")
        // 다음 확인에서는 다시 알리지 않는다. 받아 둔 옛 저장본(분포 없음)이 와도 본 적 있음은 유지.
        #expect(AssignmentWatch.diff(s2, snap(graded(78)), now).1.isEmpty)
        let (s3, _) = AssignmentWatch.diff(s2, snap(graded(78, st: .some(nil))), now)
        #expect(s3.records["5:7"]?.statsSeen == true)
    }

    @Test func mutedCourseAndChangesOffSuppressStatsAlert() {
        let before = WatchState(true, ["5:7": WatchRecord("중간고사", "c", due, 78)], submitInitialized: true, statsInitialized: true)
        #expect(AssignmentWatch.diff(before, snap(graded(78)), now, { $0 == 5 }).1.isEmpty)
        #expect(AssignmentWatch.diff(before, snap(graded(78)), now, changes: false).1.isEmpty)
    }

    @Test func watchStateRoundTripKeepsStatsFlags() {
        let s = WatchState(true, ["5:7": WatchRecord("n", "c", 1, 2, 3, statsSeen: true)], submitInitialized: true, statsInitialized: true)
        #expect(WatchState.fromJson(s.toJson()) == s)
        let legacy = WatchState.fromJson(JSONObject().put("initialized", true).put("records", JSONObject().put("1:2", JSONObject().put("name", "x"))).toString())
        #expect(!legacy.statsInitialized)
        #expect(legacy.records["1:2"]?.statsSeen == false)
    }

    @Test func snapshotFetcherParsesScoreStatistics() throws {
        let a = JSONObject().put("id", 7).put("name", "중간고사").put("submission_types", JSONArray(["on_paper"]))
            .put("submission", JSONObject().put("workflow_state", "graded").put("score", 78))
            .put("score_statistics", JSONObject().put("min", 10).put("max", 95).put("mean", 71))
        let item = try #require(SnapshotFetcher.mapAssignments(5, "c", [a], now).single)
        #expect(item.stats?.mean == 71)
        #expect(item.score == 78)
        #expect(SnapshotFetcher.mapAssignments(5, "c", [JSONObject().put("id", 8).put("name", "x")], now).single?.stats == nil)
    }

    // ---- 공지 자동 저장 ------------------------------------------------------------

    private func ann(_ title: String, _ html: String, id: Int64 = 99, cid: Int64 = 5, course: String = "2026-2 제어공학개론 (001)",
                     attachments: JSONArray? = nil) -> AnnouncementItem {
        let o = JSONObject().put("id", id).put("title", title).put("message", html).put("context_code", "course_\(cid)")
            .put("posted_at", "2026-11-19T02:00:00Z")
        if let attachments { o.put("attachments", attachments) }
        return SnapshotFetcher.mapAnnouncements([o], [cid: course], now, 2)[0]
    }

    @Test func announcementParsedAndMatchedToEtlAssignment() throws {
        let a = ann("중간고사 성적 공개", "<p>중간고사 평균 62.4점, 표준편차 15.1, 최고 98점, 최저 12점 (100점 만점)</p><p>Q1 50, Q2 63, Q3 75</p>")
        #expect(a.scoreStats)
        #expect(a.parsedStats?.confident == true)
        let entries = ScoreStatsAuto.entries(a, [graded(71, st: .some(nil), name: "Midterm Exam")], now.epochMilli)
        let e = try #require(entries.single)
        #expect(e.id == "ann:99:mid:0")
        #expect(e.assignmentId == 7)
        #expect(e.myScore == 71)
        #expect(e.sourceAnnouncementId == 99)
        #expect(e.title == "중간고사")
        let line = try #require(ScoreStatsAuto.lines(entries).single)
        #expect(line.hasPrefix("통계 저장됨 · 평균 62.4 · 내 점수 71 · 상위 약"), "\(line)")
    }

    @Test func noMatchOrDifferentScaleLeavesMyScoreEmpty() {
        let a = ann("중간고사 성적", "평균 31.2 / 50, 최고 49 / 50")
        #expect(ScoreStatsAuto.entries(a, [graded(71, name: "중간고사", points: 100)], 0).single?.myScore == nil)
        #expect(ScoreStatsAuto.entries(a, [graded(71, name: "기말고사")], 0).single?.assignmentId == nil)
        #expect(ScoreStatsAuto.lines(ScoreStatsAuto.entries(a, [], 0)).single == "통계 저장됨 · 평균 31.2 · 내 점수를 넣으면 위치를 알려 드려요")
    }

    @Test func sectionsKeepOnlyMySection() {
        let a = ann("중간고사 성적", "1분반 평균 60.2, 최고 95\n2분반 평균 63.5, 최고 97", course: "2026-2 제어공학개론 (002)")
        let e = ScoreStatsAuto.entries(a, [graded(70)], 0)
        #expect(e.map(\.title) == ["중간고사 (2분반)"])
        #expect(e.single?.myScore == 70)
        // 내 분반을 모르면 모두 남기고 점수는 붙이지 않는다.
        let other = ann("중간고사 성적", "1분반 평균 60.2, 최고 95\n2분반 평균 63.5, 최고 97", course: "공학수학")
        let all = ScoreStatsAuto.entries(other, [graded(70)], 0)
        #expect(all.count == 2)
        #expect(all.allSatisfy { $0.myScore == nil })
    }

    @Test func unclearAnnouncementIsNotSavedAndGetsButton() throws {
        let a = ann("중간고사 성적 공개", "<p>히스토그램은 아래 그림을 참고하세요.</p><img src='x.png'>")
        #expect(a.scoreStats)
        #expect(a.parsedStats?.confident == false)
        #expect(ScoreStatsAuto.entries(a, [], 0).isEmpty)
        let n = try #require(NotificationPlanner.plan(Snapshot(now, [], [a]), NotifyState(announcementBaselineDone: true), now, NotifySettings(), seoul)
            .notices.single)
        #expect(n.prefillAction == NotificationPlanner.SCORE_STATS_ACTION)
        #expect(n.prefill?.hasSuffix("(공지 ID 99)") == true)
        #expect(NoticeRouting.tap(n) == .ETL)
        #expect(NotificationPoster.actions(n).contains(.prefill(label: "통계 저장", text: n.prefill!)))
    }

    @Test func parsedAnnouncementNoticeHasSavedLineAndNoButton() throws {
        let a = ann("중간고사 성적 공개", "중간고사 평균 62.4점, 표준편차 15.1, 최고 98점")
        let n = try #require(NotificationPlanner.plan(Snapshot(now, [graded(80, st: .some(nil))], [a]), NotifyState(announcementBaselineDone: true), now,
                                                      NotifySettings(), seoul).notices.single)
        #expect(n.prefillAction == nil)
        #expect(n.bigText?.hasPrefix("통계 저장됨 · 평균 62.4 · 내 점수 80 · ") == true, "\(n.bigText ?? "")")
    }

    @Test func ordinaryAnnouncementUnchanged() {
        let a = ann("과제 3 안내", "과제 3은 다음 주 금요일까지 제출하세요. 평균 소요 시간은 3시간이에요.")
        #expect(!a.scoreStats)
        #expect(a.parsedStats == nil)
        #expect(a.gradeFiles.isEmpty)
    }

    @Test func gradeFileAttachmentsOnlyOnGradePosts() {
        let files = JSONArray([JSONObject().put("id", 7).put("display_name", "점수.xlsx"), JSONObject().put("id", 8).put("display_name", "안내.pdf")])
        #expect(ann("중간고사 성적 공개", "첨부 확인", attachments: files).gradeFiles.map(\.fileId) == [7])
        #expect(ann("다음 주 수업", "자료 첨부", attachments: files).gradeFiles.isEmpty)
    }

    @Test func savedFileStatsLineOnAnnouncementNotice() throws {
        var a = ann("중간고사 성적 공개", "첨부한 파일 확인하세요")
        a.fileStats = [ScoreStatEntry("xlsx:5:ann99:7:mid", .FILE, 5, "c", nil, "중간고사",
                                      ScoreStatistics(min: 0, max: 100, mean: 60, count: 10, exact: ExactRank(80, 1, 1)), 80, 100, 0,
                                      sourceAnnouncementId: 99)]
        let n = try #require(NotificationPlanner.plan(Snapshot(now, [], [a]), NotifyState(announcementBaselineDone: true), now, NotifySettings(), seoul)
            .notices.single)
        #expect(n.bigText?.hasPrefix("통계 저장됨 · 평균 60 · 내 점수 80 · 10명 중 2등 · 상위 20%") == true, "\(n.bigText ?? "")")
    }

    @Test func snapshotCacheSavesEtlAndAnnouncementStats() {
        let scores = ScoreStatsStore(InMemoryStore())
        let cache = SnapshotCache(InMemoryStore(), scores: scores)
        let a = ann("중간고사 성적 공개", "중간고사 평균 62.4점, 표준편차 15.1, 최고 98점")
        cache.save(Snapshot(now, [graded(78)], [a]))
        #expect(Set(scores.load().map(\.id)) == ["etl:5:7", "ann:99:mid:0"])
        // 저장소가 없으면(테스트·위젯) 쓰지 않는다.
        SnapshotCache(InMemoryStore()).save(Snapshot(now, [graded(78)], [a]))
        #expect(scores.load().count == 2)
    }

    @Test func examKeyMatchesRealNames() {
        #expect(ScoreStatsParser.examKey("[I2EP] Exam1 성적 공개")?.first == ScoreStatsParser.examKey("I2EP_Exam_1")?.first)
        #expect(ScoreStatsAuto.mySection("2026-2 Analog Electronic Circuits (002)") != nil)
    }
}

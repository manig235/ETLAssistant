import Foundation
import Testing
@testable import ETLKit

/// 성적 통계(Kotlin `ScoreStatsTest`): score_statistics 파싱, 위치 어림(사분위·정규분포·평균만), 동점·잘못된 값, 저장 형식과 합치기, 인자 검사.
struct ScoreStatsTests {
    private func st(min: Double? = nil, max: Double? = nil, mean: Double? = nil, q1: Double? = nil, median: Double? = nil,
                    q3: Double? = nil, sd: Double? = nil) -> ScoreStatistics {
        ScoreStatistics(min: min, max: max, mean: mean, q1: q1, median: median, q3: q3, stddev: sd)
    }

    private func near(_ a: Double?, _ b: Double, _ eps: Double = 1e-9) -> Bool { a.map { abs($0 - b) <= eps } ?? false }

    // ---- 파싱 -----------------------------------------------------------------

    @Test func parsesOldCanvasMinMaxMean() throws {
        let s = try #require(ScoreStats.parse(JSONObject().put("min", 12.5).put("max", 98).put("mean", 61.25)))
        #expect(s.min == 12.5)
        #expect(s.max == 98)
        #expect(s.mean == 61.25)
        #expect(!s.hasQuartiles)
    }

    @Test func parsesNewCanvasQuartiles() throws {
        let s = try #require(ScoreStats.parse(JSONObject().put("min", 0).put("max", 100).put("mean", 60).put("lower_q", 40).put("median", 62).put("upper_q", 80)))
        #expect(s.q1 == 40)
        #expect(s.median == 62)
        #expect(s.q3 == 80)
        #expect(s.hasQuartiles)
    }

    @Test func emptyOrNullStatisticsAreNull() {
        #expect(ScoreStats.parse(nil) == nil)
        #expect(ScoreStats.parse(JSONObject()) == nil)
        #expect(ScoreStats.parse(JSONObject().put("min", JSONObject.NULL)) == nil)
    }

    // ---- 위치 어림 --------------------------------------------------------------

    @Test func meanOnlySaysDifferenceNotPercent() throws {
        let p = try #require(ScoreStats.position(st(min: 10, max: 95, mean: 71), 78))
        #expect(p.kind == .MEAN)
        #expect(p.label == "평균보다 7점 높아요")
        #expect(p.topLow == nil)
        #expect(!p.label.contains("%"))
        #expect(ScoreStats.position(st(mean: 71.5), 68)?.label == "평균보다 3.5점 낮아요")
        #expect(ScoreStats.position(st(mean: 71), 71)?.label == "평균과 같아요")
    }

    @Test func meanOnlyMentionsMaxOrMinTie() {
        #expect(ScoreStats.position(st(min: 10, max: 95, mean: 70), 95)?.label == "최고점과 같아요 · 평균보다 25점 높아요")
        #expect(ScoreStats.position(st(min: 10, max: 95, mean: 70), 10)?.label == "최저점과 같아요 · 평균보다 60점 낮아요")
    }

    @Test func noScoreOrNoReferenceGivesNull() {
        #expect(ScoreStats.position(st(mean: 70), nil) == nil)
        #expect(ScoreStats.position(st(), 50) == nil)
    }

    @Test func quartileInterpolationGivesTenPercentBand() throws {
        let full = ScoreStatistics(min: 0, max: 100, q1: 40, median: 60, q3: 80)
        // 70은 중앙값(50%)과 Q3(75%)의 가운데 → 하위 62.5% → 상위 37.5% → 30~40%.
        let p = try #require(ScoreStats.position(full, 70))
        #expect(p.kind == .QUARTILES)
        #expect(p.topLow == 30)
        #expect(p.topHigh == 40)
        #expect(p.label == "상위 약 30~40%")
        #expect(ScoreStats.position(full, 90)?.label == "상위 약 10~20%")
        #expect(ScoreStats.position(full, 99)?.label == "상위 약 10% 안")
        #expect(ScoreStats.position(full, 10)?.label == "하위 약 10% 안")
    }

    @Test func tiesAcrossEqualQuartilesWidenTheBand() throws {
        // 동점이 많아 Q3 = 최고 = 100: 100점은 하위 75~100% → 상위 0~25% → "상위 약 30% 안".
        let s = ScoreStatistics(min: 20, max: 100, q1: 60, median: 80, q3: 100)
        let p = try #require(ScoreStats.position(s, 100))
        #expect(p.topLow == 0)
        #expect(p.topHigh == 30)
        #expect(p.label == "상위 약 30% 안")
        // 중앙값 = Q1 = 70인 점수 70: 하위 25~50% → 상위 50~75% → 50~80%.
        let flat = try #require(ScoreStats.position(ScoreStatistics(min: 0, max: 100, q1: 70, median: 70, q3: 90), 70))
        #expect(flat.topLow == 50)
        #expect(flat.topHigh == 80)
    }

    @Test func missingEndsUseWholeOuterQuarter() throws {
        let s = ScoreStatistics(q1: 40, median: 55, q3: 70)
        let p = try #require(ScoreStats.position(s, 90))
        #expect(p.topLow == 0)
        #expect(p.topHigh == 30)
        let low = try #require(ScoreStats.position(s, 10))
        #expect(low.topLow == 70)
        #expect(low.topHigh == 100)
        #expect(low.label == "하위 약 30% 안")
    }

    @Test func inconsistentQuartilesFallBackToMean() {
        #expect(ScoreStats.position(ScoreStatistics(min: 50, mean: 45, q1: 40, median: 30), 60)?.kind == .MEAN)
    }

    @Test func normalApproximationOnlyWithStddevAndLabelled() throws {
        // 평균 60, 표준편차 10, 점수 70 → z=1 → 하위 84.1% → 상위 15.9% → 10~20%.
        let p = try #require(ScoreStats.position(st(mean: 60, sd: 10), 70))
        #expect(p.kind == .NORMAL)
        #expect(p.label == "상위 약 10~20% (정규분포 가정)")
        #expect(near(ScoreStats.normalCdf(1.0), 0.8413, 1e-3))
        #expect(near(ScoreStats.normalCdf(0.0), 0.5, 1e-6))
        #expect(near(ScoreStats.normalCdf(-1.0), 0.1587, 1e-3))
    }

    @Test func quartilesWinOverNormal() {
        let s = ScoreStatistics(min: 0, max: 100, mean: 60, q1: 40, median: 60, q3: 80, stddev: 10)
        #expect(ScoreStats.position(s, 70)?.kind == .QUARTILES)
    }

    @Test func summaryLineMatchesAlertFormat() {
        #expect(ScoreStats.summaryLine(st(min: 10, max: 95, mean: 71), 78) == "평균 71 · 내 점수 78 · 평균보다 7점 높아요")
        #expect(ScoreStats.summaryLine(ScoreStatistics(min: 0, max: 100, mean: 60, q1: 40, median: 60, q3: 80), 70) == "평균 60 · 내 점수 70 · 상위 약 30~40%")
        #expect(ScoreStats.summaryLine(st(mean: 61.25), nil) == "평균 61.3")
    }

    @Test func statsTextUsesPlainWords() {
        #expect(ScoreStats.statsText(ScoreStatistics(min: 0, max: 100, mean: 58.44, q1: 40, median: 60, q3: 80)) ==
                "최저 0 · 하위 25% 40 · 중간 60 · 상위 25% 80 · 최고 100 · 평균 58.4")
    }

    @Test func barPositions() throws {
        let b = try #require(ScoreStats.bar(st(min: 20, max: 100, mean: 60), 80, 100))
        #expect(near(b.mean, 0.6, 1e-4))
        #expect(near(b.my, 0.8, 1e-4))
        #expect(b.hasMin && b.hasMax)
        // 최저·최고가 없으면 0~만점.
        #expect(near(ScoreStats.bar(st(mean: 50), 25, 100)?.mean, 0.5, 1e-4))
        #expect(ScoreStats.bar(st(min: 5, max: 5), nil, nil)?.max == 1)
        #expect(ScoreStats.bar(st(min: 0, max: 0), nil, nil) == nil)
    }

    @Test func thirtyPointHomeworkUsesItsOwnScaleAndShowsObservedRange() throws {
        let b = try #require(ScoreStats.bar(st(min: 24, max: 30, mean: 25.9), 25, 30))
        #expect(b.low == 0)
        #expect(b.high == 30)
        #expect(near(b.my, 25.0 / 30, 1e-5))
        #expect(near(b.mean, 25.9 / 30, 1e-5))
        #expect(near(b.min, 0.8, 1e-5))
        #expect(near(b.max, 1, 1e-5))
        // 최고 득점과 배점은 다르다. 실제 최고가 낮아도 축은 배점까지.
        #expect(near(ScoreStats.bar(st(max: 27), 25, 30)?.max, 0.9, 1e-5))
    }

    // ---- 검사 ----------------------------------------------------------------

    @Test func validateRejectsBadNumbers() {
        #expect(ScoreStats.validate(ScoreStatistics(min: 0, max: 100, mean: 59, q1: 40, median: 60, q3: 80, stddev: 15), 70, 100) == nil)
        #expect(ScoreStats.validate(st(), 70, 100) != nil)
        #expect(ScoreStats.validate(st(q1: 80, q3: 40), nil, nil) != nil)
        #expect(ScoreStats.validate(st(min: 10, max: 50, mean: 70), nil, nil) != nil)
        #expect(ScoreStats.validate(st(mean: 70, sd: 0), nil, nil) != nil)
        #expect(ScoreStats.validate(st(mean: -1), nil, nil) != nil)
        #expect(ScoreStats.validate(st(max: 120, mean: 60), 70, 100) != nil)
        #expect(ScoreStats.validate(st(mean: 60), 70, 0) != nil)
    }

    // ---- 합치기·저장 ----------------------------------------------------------------

    private func etl(_ aid: Int64, mean: Double = 70, my: Double? = 78, at: Int64 = 1) -> ScoreStatEntry {
        ScoreStats.fromEtl(5, "제어공학개론", aid, "중간고사", st(min: 10, max: 95, mean: mean), my, 100, at)!
    }

    @Test func rowsMergeAnnouncementQuartilesIntoEtlEntry() throws {
        let ann = ScoreStatEntry("manual:1", .ANNOUNCEMENT, 5, "제어공학개론", 7, "중간고사",
                                 ScoreStatistics(q1: 55, median: 70, q3: 82), nil, nil, 2, sourceAnnouncementId: 99)
        let rows = ScoreStats.rows([etl(7), ann, etl(8)])
        #expect(rows.count == 2)
        let merged = try #require(rows.first { $0.ids.contains("manual:1") })
        #expect(merged.ids == ["manual:1", "etl:5:7"])
        #expect(merged.sourceLabel == "eTL+공지")
        #expect(merged.entry.stats.min == 10)
        #expect(merged.entry.stats.q1 == 55)
        #expect(merged.entry.myScore == 78)
        #expect(ScoreStats.position(merged.entry.stats, merged.entry.myScore)?.kind == .QUARTILES)
    }

    @Test func mergeEtlReplacesSameIdKeepsOthersAndRespectsDeleted() throws {
        let manual = ScoreStatEntry("manual:1", .MANUAL, nil, "물리", nil, "기말", st(mean: 50), 60, 100, 1)
        var state = ScoreStats.State([etl(7, mean: 60), manual], hidden: ["etl:5:9"])
        state = ScoreStats.mergeEtl(state, [etl(7, mean: 65, at: 5), etl(9)])
        #expect(state.items.count == 2)
        #expect(state.items.first { $0.id == "etl:5:7" }?.stats.mean == 65)
        #expect(state.items.contains { $0.id == "manual:1" })
        #expect(!state.items.contains { $0.id == "etl:5:9" })
    }

    @Test func jsonRoundTrip() {
        let e = ScoreStatEntry("manual:3", .ANNOUNCEMENT, 5, "회로", 11, "Exam 1",
                               ScoreStatistics(min: 1, max: 99, mean: 55.5, q1: 40, median: 56, q3: 70, stddev: 12, count: 42), 61, 100, 123,
                               sourceAnnouncementId: 77)
        let back = ScoreStats.fromJson(ScoreStats.toJson(ScoreStats.State([e, etl(7)], hidden: ["etl:1:2"])))
        #expect(back.items == [e, etl(7)])
        #expect(back.hidden == ["etl:1:2"])
        #expect(ScoreStats.fromJson("not json") == ScoreStats.State())
    }

    @Test func trimDropsOldestEtlFirst() {
        let many = (1...(ScoreStats.MAX_ITEMS + 5)).map { etl(Int64($0), at: Int64($0)) } +
            [ScoreStatEntry("manual:1", .MANUAL, nil, "x", nil, "y", st(mean: 1), nil, nil, 0)]
        let kept = ScoreStats.trim(many)
        #expect(kept.count == ScoreStats.MAX_ITEMS)
        #expect(kept.contains { $0.id == "manual:1" })
        #expect(!kept.contains { $0.id == "etl:5:1" })
    }

    @Test func toolJsonHasPositionAndNoExtraNames() throws {
        let o = ScoreStats.toolJson(try #require(ScoreStats.rows([etl(7)]).first))
        #expect(o.optString("position") == "평균보다 8점 높아요")
        #expect(o.optString("source") == "eTL")
        #expect(Set(try o.getJSONObject("stats").keys()) == ["min", "max", "mean"])
        #expect(o.optBoolean("position_exact") == false)
    }

    // ---- 저장소 ----------------------------------------------------------------

    @Test func storeAddNewKeepsUserEditsAndDeletedAutoItems() {
        let store = ScoreStatsStore(InMemoryStore())
        let auto = ScoreStatEntry("ann:9:mid:0", .ANNOUNCEMENT, 5, "c", nil, "중간고사", st(mean: 60), nil, nil, 1, sourceAnnouncementId: 9)
        store.addNew([auto])
        #expect(store.setMyScore("ann:9:mid:0", 70, 100))
        store.addNew([auto])
        #expect(store.load().single?.myScore == 70)
        #expect(store.delete(["ann:9:mid:0"]).count == 1)
        store.addNew([auto])
        #expect(store.load().isEmpty)
        // 직접 올린 파일은 지워도 다시 올리면 들어간다.
        let up = ScoreStatEntry("upload:5:abc:mid", .UPLOAD, 5, "c", nil, "중간고사", st(mean: 60), nil, nil, 1)
        store.upsert(up)
        store.delete([up.id])
        store.upsert(up)
        #expect(store.load().map(\.id) == [up.id])
        // eTL 항목은 내 점수를 고칠 수 없다.
        store.syncEtl([etl(7)])
        #expect(!store.setMyScore("etl:5:7", 1, nil))
        store.markScanned(42)
        #expect(store.scannedAt() == 42)
        store.clear()
        #expect(store.load().isEmpty && store.scannedAt() == nil)
    }
}

extension Array {
    /// Kotlin `single()`(정확히 하나일 때만).
    var single: Element? { count == 1 ? first : nil }
}

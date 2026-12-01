import Foundation

/*
 * 성적 통계(Kotlin `etl/ScoreStats.kt`, 2026-11-28). 시험·과제의 점수 분포(최저·최고·평균, 있으면 사분위·표준편차)를 과목별로 폰에 저장하고
 * 내 점수가 어디쯤인지 **범위로만** 어림한다. 예외: 학생별 점수가 모두 든 성적 파일(엑셀·CSV, [GradeSheet])에서 내 행을 찾았으면
 * 그 파일로 센 정확한 등수([ExactRank])를 쓴다. 다른 학생 점수는 저장하지 않고 집계·내 등수만 남긴다.
 *
 * 출처
 * - eTL: 과제 목록의 `include[]=score_statistics`. 서울대 eTL(옛 Canvas)은 min/max/mean만 준다.
 * - 공지·게시판: 기기 안 파서([ScoreStatsParser])가 깔끔하게 읽은 것, 또는 비서가 `score_stats_save`로 저장한 것.
 * - 성적 파일: 공지·게시판 첨부(xlsx·csv)를 확인 때 읽은 것, 또는 사용자가 "파일 올려 분석"으로 올린 것.
 *
 * 순수 로직은 [ScoreStats], 저장은 [ScoreStatsStore](UserDefaults `score_stats`, eTL 연결 해제 때 지운다). 저장 형식은 안드로이드와 같다.
 */

/// 점수 분포. 모르는 값은 nil. 사분위는 [q1](하위 25% 지점)·[median]·[q3](상위 25% 지점).
public struct ScoreStatistics: Hashable, Sendable, Codable {
    public var min: Double?
    public var max: Double?
    public var mean: Double?
    public var q1: Double?
    public var median: Double?
    public var q3: Double?
    public var stddev: Double?
    /// 응시·채점 인원(알면).
    public var count: Int?
    /// 학생별 점수 전체로 센 내 등수([ExactRank.score]가 내 점수와 같을 때만 쓴다).
    public var exact: ExactRank?

    public init(min: Double? = nil, max: Double? = nil, mean: Double? = nil, q1: Double? = nil, median: Double? = nil,
                q3: Double? = nil, stddev: Double? = nil, count: Int? = nil, exact: ExactRank? = nil) {
        self.min = min
        self.max = max
        self.mean = mean
        self.q1 = q1
        self.median = median
        self.q3 = q3
        self.stddev = stddev
        self.count = count
        self.exact = exact
    }

    public var isEmpty: Bool { [min, max, mean, q1, median, q3, stddev].allSatisfy { $0 == nil } }
    public var hasQuartiles: Bool { q1 != nil || median != nil || q3 != nil }

    /// [other]의 값으로 빈 칸만 채운다(내 값이 먼저).
    public func fillFrom(_ other: ScoreStatistics) -> ScoreStatistics {
        ScoreStatistics(min: min ?? other.min, max: max ?? other.max, mean: mean ?? other.mean, q1: q1 ?? other.q1,
                        median: median ?? other.median, q3: q3 ?? other.q3, stddev: stddev ?? other.stddev,
                        count: count ?? other.count, exact: exact ?? other.exact)
    }
}

/// 점수 [score]보다 높은 사람 [above]명, 같은 사람 [ties]명(나 포함). 등수는 [above]+1, [ties]>1이면 공동.
public struct ExactRank: Hashable, Sendable, Codable {
    public var score: Double
    public var above: Int
    public var ties: Int
    public init(_ score: Double, _ above: Int, _ ties: Int) {
        self.score = score
        self.above = above
        self.ties = ties
    }
}

/// 통계의 출처. [UPLOAD]는 iOS·Android의 "파일 올려 분석"(사용자가 직접 올린 성적 파일).
public enum ScoreSource: String, CaseIterable, Hashable, Sendable, Codable {
    case ETL = "etl"
    case ANNOUNCEMENT = "announcement"
    case MANUAL = "manual"
    case FILE = "file"
    case UPLOAD = "upload"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .ETL: return "eTL"
        case .ANNOUNCEMENT: return "공지"
        case .MANUAL: return "직접"
        case .FILE: return "성적 파일"
        case .UPLOAD: return "직접 올린 파일"
        }
    }

    public static func parse(_ id: String?) -> ScoreSource { ScoreSource(rawValue: id ?? "") ?? .MANUAL }
}

/// 저장된 통계 하나. eTL에서 온 것은 id `etl:{과목}:{과제}`, 비서·직접 저장은 `manual:{숫자}`.
/// [myScore]·[pointsPossible]은 분포와 같은 기준(배점)이어야 한다.
public struct ScoreStatEntry: Hashable, Sendable, Codable {
    public var id: String
    public var source: ScoreSource
    public var courseId: Int64?
    public var courseName: String
    public var assignmentId: Int64?
    public var title: String
    public var stats: ScoreStatistics
    public var myScore: Double?
    public var pointsPossible: Double?
    public var fetchedAt: Int64
    public var sourceAnnouncementId: Int64?
    public var sourceBoardId: Int64?
    public var sourcePostId: Int64?

    public init(_ id: String, _ source: ScoreSource, _ courseId: Int64?, _ courseName: String, _ assignmentId: Int64?, _ title: String,
                _ stats: ScoreStatistics, _ myScore: Double?, _ pointsPossible: Double?, _ fetchedAt: Int64,
                sourceAnnouncementId: Int64? = nil, sourceBoardId: Int64? = nil, sourcePostId: Int64? = nil) {
        self.id = id
        self.source = source
        self.courseId = courseId
        self.courseName = courseName
        self.assignmentId = assignmentId
        self.title = title
        self.stats = stats
        self.myScore = myScore
        self.pointsPossible = pointsPossible
        self.fetchedAt = fetchedAt
        self.sourceAnnouncementId = sourceAnnouncementId
        self.sourceBoardId = sourceBoardId
        self.sourcePostId = sourcePostId
    }
}

/// 화면·도구에 보일 한 줄: eTL 통계와 같은 과제에 공지에서 읽은 값을 합친 결과. [ids]는 지울 때 함께 지우는 저장 항목.
public struct ScoreRow: Hashable, Sendable {
    public var entry: ScoreStatEntry
    public var ids: [String]
    public var sources: [ScoreSource]

    public init(_ entry: ScoreStatEntry, _ ids: [String], _ sources: [ScoreSource]) {
        self.entry = entry
        self.ids = ids
        self.sources = sources
    }

    public var sourceLabel: String {
        sources.map { $0 == .ANNOUNCEMENT && entry.sourceBoardId != nil ? "게시판 공지" : $0.label }.joined(separator: "+")
    }
}

/// 내 점수의 위치 어림.
/// - [Kind.EXACT]: 성적 파일의 학생별 점수로 센 정확한 등수("87명 중 11등 · 상위 13%").
/// - [Kind.QUARTILES]: 사분위로 구간을 나눠 그 안은 고르게 퍼졌다고 보고 계산(정확한 순위가 아니다).
/// - [Kind.NORMAL]: 평균·표준편차만 있을 때 정규분포로 가정(라벨에 "정규분포 가정"을 붙인다).
/// - [Kind.MEAN]: 평균(과 최저·최고)만 있을 때 평균과의 차이만 말한다.
/// [topLow]~[topHigh]는 "상위 몇 %" 구간(10% 단위). [Kind.MEAN]이면 nil.
public struct ScorePosition: Hashable, Sendable {
    public enum Kind: String, Hashable, Sendable { case EXACT, QUARTILES, NORMAL, MEAN }
    public var kind: Kind
    public var label: String
    public var topLow: Int?
    public var topHigh: Int?
    public var diffFromMean: Double?

    public init(_ kind: Kind, _ label: String, topLow: Int? = nil, topHigh: Int? = nil, diffFromMean: Double? = nil) {
        self.kind = kind
        self.label = label
        self.topLow = topLow
        self.topHigh = topHigh
        self.diffFromMean = diffFromMean
    }
}

public enum ScoreStats {
    static let EPS = 1e-9

    /// Java `Math.round`(0.5는 위로).
    static func jround(_ d: Double) -> Double { (d + 0.5).rounded(.down) }

    private static func finite(_ d: Double) -> Double? { d.isFinite ? d : nil }

    /// eTL `score_statistics`(min/max/mean, 새 Canvas면 lower_q/median/upper_q). 숫자가 하나도 없으면 nil.
    public static func parse(_ o: JSONObject?) -> ScoreStatistics? {
        guard let o else { return nil }
        func d(_ k: String) -> Double? { (!o.has(k) || o.isNull(k)) ? nil : finite(o.optDouble(k)) }
        let count: Int? = (o.has("count") && !o.isNull("count")) ? { let c = o.optInt("count"); return c > 0 ? c : nil }() : nil
        let s = ScoreStatistics(min: d("min"), max: d("max"), mean: d("mean"), q1: d("lower_q"), median: d("median"), q3: d("upper_q"), count: count)
        return s.isEmpty ? nil : s
    }

    /// 숫자 표시: 정수면 그대로, 아니면 소수 한 자리(71.25 → 71.3).
    public static func num(_ d: Double) -> String {
        let r = jround(d * 10) / 10.0
        if abs(r - r.rounded(.toNearestOrEven)) < EPS { return String(Int64(r.rounded(.toNearestOrEven))) }
        return String(format: "%.1f", r)
    }

    /// 내 점수 [my]의 위치. 정확한 등수 → 사분위 → 평균·표준편차(정규분포 가정) → 평균 순으로 쓸 수 있는 것을 쓴다.
    /// 점수나 기준 값이 없으면 nil. 값의 순서가 맞지 않는 통계(최저 > 중앙값 등)는 사분위 계산에 쓰지 않는다.
    public static func position(_ s: ScoreStatistics, _ my: Double?) -> ScorePosition? {
        guard let my, my.isFinite else { return nil }
        if let e = exact(s, my) { return e }
        if let r = quartileRange(s, my) { return band(.QUARTILES, r.0, r.1, "") }
        if let mean = s.mean, let sd = s.stddev, sd > EPS {
            let p = normalCdf((my - mean) / sd) * 100
            return band(.NORMAL, p, p, " (정규분포 가정)")
        }
        var facts: [String] = []
        if let mx = s.max, abs(my - mx) < EPS {
            facts.append("최고점과 같아요")
        } else if let mn = s.min, abs(my - mn) < EPS {
            facts.append("최저점과 같아요")
        }
        if let mean = s.mean {
            let diff = my - mean
            if abs(diff) < 0.05 {
                facts.append("평균과 같아요")
            } else if diff > 0 {
                facts.append("평균보다 \(num(diff))점 높아요")
            } else {
                facts.append("평균보다 \(num(-diff))점 낮아요")
            }
            return ScorePosition(.MEAN, facts.joined(separator: " · "), diffFromMean: diff)
        }
        return facts.isEmpty ? nil : ScorePosition(.MEAN, facts.joined(separator: " · "))
    }

    /// 성적 파일로 센 등수. 점수가 바뀌었거나(직접 고침) 인원을 모르면 nil.
    static func exact(_ s: ScoreStatistics, _ my: Double) -> ScorePosition? {
        guard let e = s.exact, let n = s.count else { return nil }
        if abs(e.score - my) > EPS || n <= 0 || e.above < 0 || e.ties < 1 || e.above + e.ties > n { return nil }
        let rank = e.above + 1
        let top = Swift.min(100, Swift.max(1, Int(jround(Double(rank) * 100.0 / Double(n)))))
        let label = "\(n)명 중 \(e.ties > 1 ? "공동 " : "")\(rank)등 · 상위 \(top)%"
        return ScorePosition(.EXACT, label, topLow: top, topHigh: top)
    }

    /// 사분위가 있을 때 내 점수의 "하위 몇 %" 범위(0~100). 점(min,0)…(Q1,25)…(중앙값,50)…(Q3,75)…(max,100) 사이를 직선으로 잇는다.
    /// 같은 값이 여러 지점에 있으면(동점이 많음) 그 지점들 전체를 범위로 돌려준다. 알려진 지점 밖이면 그 바깥 구간 전체.
    static func quartileRange(_ s: ScoreStatistics, _ my: Double) -> (Double, Double)? {
        if !s.hasQuartiles { return nil }
        let knots: [(Double, Double)] = [s.min.map { ($0, 0.0) }, s.q1.map { ($0, 25.0) }, s.median.map { ($0, 50.0) },
                                         s.q3.map { ($0, 75.0) }, s.max.map { ($0, 100.0) }].compactMap { $0 }
        if knots.count < 2 { return nil }
        for i in 1..<knots.count where knots[i].0 < knots[i - 1].0 - EPS { return nil }
        let equal = knots.filter { abs($0.0 - my) < EPS }
        if let f = equal.first, let l = equal.last { return (f.1, l.1) }
        let first = knots[0]
        let last = knots[knots.count - 1]
        if my < first.0 { return (0.0, first.1) }
        if my > last.0 { return (last.1, 100.0) }
        for i in 1..<knots.count {
            let a = knots[i - 1], b = knots[i]
            if my > a.0 && my < b.0 {
                let p = a.1 + (my - a.0) / (b.0 - a.0) * (b.1 - a.1)
                return (p, p)
            }
        }
        return nil
    }

    private static func clamp(_ x: Double, _ lo: Double, _ hi: Double) -> Double { Swift.min(hi, Swift.max(lo, x)) }
    private static func clamp(_ x: Int, _ lo: Int, _ hi: Int) -> Int { Swift.min(hi, Swift.max(lo, x)) }

    /// 하위 % 범위를 "상위 약 lo~hi%"(10% 단위)로.
    private static func band(_ kind: ScorePosition.Kind, _ bottomLow: Double, _ bottomHigh: Double, _ suffix: String) -> ScorePosition {
        let tLo = clamp(100 - bottomHigh, 0.0, 100.0)
        let tHi = clamp(100 - bottomLow, 0.0, 100.0)
        let lo: Int
        let hi: Int
        if tHi - tLo < EPS {
            lo = clamp(Int((tLo / 10).rounded(.down) * 10), 0, 90)
            hi = lo + 10
        } else {
            lo = clamp(Int((tLo / 10 + EPS).rounded(.down) * 10), 0, 90)
            hi = clamp(Int((tHi / 10 - EPS).rounded(.up) * 10), lo + 10, 100)
        }
        return ScorePosition(kind, bandLabel(lo, hi) + suffix, topLow: lo, topHigh: hi)
    }

    public static func bandLabel(_ lo: Int, _ hi: Int) -> String {
        if lo <= 0 { return "상위 약 \(hi)% 안" }
        if hi >= 100 && lo >= 50 { return "하위 약 \(100 - lo)% 안" }
        return "상위 약 \(lo)~\(hi)%"
    }

    /// 표준정규 누적분포(Abramowitz–Stegun 7.1.26, 오차 1.5e-7).
    static func normalCdf(_ z: Double) -> Double {
        let x = abs(z) / 2.0.squareRoot()
        let t = 1 / (1 + 0.3275911 * x)
        let erf = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
        return z >= 0 ? (1 + erf) / 2 : (1 - erf) / 2
    }

    /// "최저 12 · 하위 25% 40 · 중간 55 · 상위 25% 70 · 최고 98 · 평균 54.3 · 표준편차 15 · 42명".
    public static func statsText(_ s: ScoreStatistics) -> String {
        [s.min.map { "최저 \(num($0))" }, s.q1.map { "하위 25% \(num($0))" }, s.median.map { "중간 \(num($0))" },
         s.q3.map { "상위 25% \(num($0))" }, s.max.map { "최고 \(num($0))" }, s.mean.map { "평균 \(num($0))" },
         s.stddev.map { "표준편차 \(num($0))" }, s.count.map { "\($0)명" }].compactMap { $0 }.joined(separator: " · ")
    }

    /// 알림 한 줄: "평균 71 · 내 점수 78 · 상위 약 30~40%"(평균만 있으면 "… · 평균보다 7점 높아요").
    public static func summaryLine(_ s: ScoreStatistics, _ my: Double?) -> String {
        let pos = position(s, my)
        return [s.mean.map { "평균 \(num($0))" } ?? s.median.map { "중간 \(num($0))" }, my.map { "내 점수 \(num($0))" }, pos?.label]
            .compactMap { $0 }.joined(separator: " · ")
    }

    /// 점수 축은 0~배점(배점이 없으면 알려진 최고 값). 최저·최고는 축 안에 따로 표시한다. 위치는 0~1.
    public struct Bar: Hashable, Sendable {
        public var q1: Double?
        public var median: Double?
        public var q3: Double?
        public var mean: Double?
        public var my: Double?
        public var hasMin: Bool
        public var hasMax: Bool
        public var low: Double
        public var high: Double
        public var min: Double?
        public var max: Double?
    }

    public static func bar(_ s: ScoreStatistics, _ my: Double?, _ points: Double?) -> Bar? {
        let known = [s.min, s.q1, s.median, s.q3, s.max, s.mean, my].compactMap { $0 }
        guard let kmin = known.min(), let kmax = known.max(), known.allSatisfy({ $0.isFinite }) else { return nil }
        let lo = Swift.min(0.0, kmin)
        let pts = points.flatMap { $0.isFinite && $0 > 0 ? $0 : nil }
        let hi = Swift.max(pts ?? kmax, kmax)
        if hi - lo < EPS { return nil }
        func f(_ x: Double?) -> Double? { x.map { clamp(($0 - lo) / (hi - lo), 0.0, 1.0) } }
        return Bar(q1: f(s.q1), median: f(s.median), q3: f(s.q3), mean: f(s.mean), my: f(my), hasMin: s.min != nil, hasMax: s.max != nil,
                   low: lo, high: hi, min: f(s.min), max: f(s.max))
    }

    /// 과제 목록에서 eTL 통계가 있는 과제만 저장 항목으로.
    public static func fromEtl(_ courseId: Int64, _ courseName: String, _ assignmentId: Int64, _ title: String, _ stats: ScoreStatistics?,
                               _ my: Double?, _ points: Double?, _ nowMs: Int64) -> ScoreStatEntry? {
        stats.map { ScoreStatEntry(etlId(courseId, assignmentId), .ETL, courseId, courseName, assignmentId, title, $0, my, points, nowMs) }
    }

    public static func etlId(_ courseId: Int64, _ assignmentId: Int64) -> String { "etl:\(courseId):\(assignmentId)" }

    private struct PairKey: Hashable { let c: Int64?; let a: Int64? }

    /// 같은 과제(eTL 과목·과제 ID)의 공지·직접 항목은 eTL 항목과 합쳐 한 줄로(공지 값이 먼저, 빈 칸은 eTL 값).
    /// 과목 이름순, 같은 과목은 최근 것부터.
    public static func rows(_ entries: [ScoreStatEntry]) -> [ScoreRow] {
        var etl: [PairKey: ScoreStatEntry] = [:]
        for e in entries where e.source == .ETL { etl[PairKey(c: e.courseId, a: e.assignmentId)] = e }
        var used = Set<String>()
        var out: [ScoreRow] = []
        for e in entries where e.source != .ETL {
            guard let aid = e.assignmentId, let base = etl[PairKey(c: e.courseId, a: aid)] else {
                out.append(ScoreRow(e, [e.id], [e.source]))
                continue
            }
            used.insert(base.id)
            var merged = e
            merged.stats = e.stats.fillFrom(base.stats)
            merged.myScore = e.myScore ?? base.myScore
            merged.pointsPossible = e.pointsPossible ?? base.pointsPossible
            if e.courseName.kIsBlank { merged.courseName = base.courseName }
            out.append(ScoreRow(merged, [e.id, base.id], [base.source, e.source]))
        }
        for e in entries where e.source == .ETL && !used.contains(e.id) { out.append(ScoreRow(e, [e.id], [e.source])) }
        return stableSorted(out) { x, y in
            if x.entry.courseName != y.entry.courseName { return x.entry.courseName.utf16.lexicographicallyPrecedes(y.entry.courseName.utf16) }
            return x.entry.fetchedAt > y.entry.fetchedAt
        }
    }

    /// 비서 도구 결과 한 줄.
    public static func toolJson(_ r: ScoreRow) -> JSONObject {
        let e = r.entry
        let pos = position(e.stats, e.myScore)
        let o = JSONObject().put("id", r.ids.first ?? e.id).put("course", e.courseName).put("course_id", e.courseId ?? JSONObject.NULL)
            .put("assignment_id", e.assignmentId ?? JSONObject.NULL).put("title", e.title).put("source", r.sourceLabel)
            .put("stats", statsJson(e.stats))
            .put("my_score", e.myScore ?? JSONObject.NULL).put("points_possible", e.pointsPossible ?? JSONObject.NULL)
            .put("position", pos?.label ?? JSONObject.NULL)
            .put("position_exact", pos?.kind == .EXACT)
            .put("saved", EtlLogic.fmtKst(Date(timeIntervalSince1970: Double(e.fetchedAt) / 1000)))
        if let a = e.sourceAnnouncementId { o.put("source_announcement_id", a) }
        if let b = e.sourceBoardId { o.put("source_board_id", b) }
        if let p = e.sourcePostId { o.put("source_post_id", p) }
        return o
    }

    public static func statsJson(_ s: ScoreStatistics) -> JSONObject {
        let o = JSONObject()
        if let v = s.min { o.put("min", v) }
        if let v = s.max { o.put("max", v) }
        if let v = s.mean { o.put("mean", v) }
        if let v = s.q1 { o.put("q1", v) }
        if let v = s.median { o.put("median", v) }
        if let v = s.q3 { o.put("q3", v) }
        if let v = s.stddev { o.put("stddev", v) }
        if let v = s.count { o.put("count", v) }
        if let e = s.exact { o.put("exact", JSONObject().put("score", e.score).put("above", e.above).put("ties", e.ties)) }
        return o
    }

    // ---- 비서 저장(score_stats_save) 인자 검사 ------------------------------------------------

    public static let MAX_TITLE = 60

    /// 값의 순서와 범위를 확인한다. 문제가 있으면 한국어 오류 문구, 없으면 nil.
    public static func validate(_ s: ScoreStatistics, _ my: Double?, _ points: Double?) -> String? {
        let all = [s.min, s.max, s.mean, s.q1, s.median, s.q3, s.stddev, my, points].compactMap { $0 }
        if all.contains(where: { !$0.isFinite || $0 < 0 }) { return "점수는 0 이상의 숫자여야 해요" }
        if s.min == nil && s.max == nil && s.mean == nil && !s.hasQuartiles { return "최저·최고·평균·사분위 중 하나는 있어야 해요" }
        let ordered = [s.min, s.q1, s.median, s.q3, s.max].compactMap { $0 }
        if ordered.count > 1 {
            for i in 1..<ordered.count where ordered[i] < ordered[i - 1] - EPS {
                return "최저 ≤ 하위 25% ≤ 중간 ≤ 상위 25% ≤ 최고 순서가 맞지 않아요"
            }
        }
        if let mean = s.mean, (s.min.map { mean < $0 - EPS } ?? false) || (s.max.map { mean > $0 + EPS } ?? false) {
            return "평균이 최저·최고 사이에 있어야 해요"
        }
        if let sd = s.stddev, sd <= 0 { return "표준편차는 0보다 커야 해요" }
        if let p = points, p <= 0 { return "배점은 0보다 커야 해요" }
        if let p = points, [s.max, my].compactMap({ $0 }).contains(where: { $0 > p + EPS }) {
            return "점수가 배점보다 커요. 같은 기준(배점)인지 확인해 주세요"
        }
        return nil
    }

    // ---- 저장 형식 ------------------------------------------------------------------------

    public struct State: Hashable, Sendable {
        public var items: [ScoreStatEntry]
        public var hidden: Set<String>
        public init(_ items: [ScoreStatEntry] = [], hidden: Set<String> = []) {
            self.items = items
            self.hidden = hidden
        }
    }

    public static let MAX_ITEMS = 400

    /// eTL에서 새로 받은 통계를 합친다: 같은 id는 바꾸고, 사용자가 지운 eTL 항목([State.hidden])은 다시 넣지 않는다. 이번에 안 온 항목은 남긴다.
    public static func mergeEtl(_ state: State, _ fresh: [ScoreStatEntry]) -> State {
        var order: [String] = []
        var byId: [String: ScoreStatEntry] = [:]
        for e in state.items {
            if byId[e.id] == nil { order.append(e.id) }
            byId[e.id] = e
        }
        for e in fresh where !state.hidden.contains(e.id) {
            if byId[e.id] == nil { order.append(e.id) }
            byId[e.id] = e
        }
        var s = state
        s.items = trim(order.compactMap { byId[$0] })
        return s
    }

    /// 너무 많으면 오래된 eTL 항목부터 뺀다(직접·공지 항목은 남긴다).
    public static func trim(_ items: [ScoreStatEntry]) -> [ScoreStatEntry] {
        if items.count <= MAX_ITEMS { return items }
        let drop = Set(stableSorted(items.filter { $0.source == .ETL }) { $0.fetchedAt < $1.fetchedAt }.prefix(items.count - MAX_ITEMS).map(\.id))
        return Array(items.filter { !drop.contains($0.id) }.suffix(MAX_ITEMS))
    }

    public static func toJson(_ state: State) -> String {
        let items = JSONArray()
        for e in state.items {
            items.put(JSONObject().put("id", e.id).put("src", e.source.id).put("cid", e.courseId ?? JSONObject.NULL).put("course", e.courseName)
                .put("aid", e.assignmentId ?? JSONObject.NULL).put("title", e.title).put("stats", statsJson(e.stats))
                .put("my", e.myScore ?? JSONObject.NULL).put("pts", e.pointsPossible ?? JSONObject.NULL).put("at", e.fetchedAt)
                .put("ann", e.sourceAnnouncementId ?? JSONObject.NULL)
                .put("board", e.sourceBoardId ?? JSONObject.NULL).put("post", e.sourcePostId ?? JSONObject.NULL))
        }
        return JSONObject().put("v", 1).put("hidden", JSONArray(state.hidden.sorted { $0.utf16.lexicographicallyPrecedes($1.utf16) }))
            .put("items", items).toString()
    }

    public static func fromJson(_ raw: String?) -> State {
        guard let raw, let o = try? JSONObject(raw) else { return State() }
        func dbl(_ x: JSONObject, _ k: String) -> Double? { (!x.has(k) || x.isNull(k)) ? nil : finite(x.optDouble(k)) }
        func lng(_ x: JSONObject, _ k: String) -> Int64? { (!x.has(k) || x.isNull(k)) ? nil : x.optLong(k) }
        var items: [ScoreStatEntry] = []
        if let arr = o.optJSONArray("items") {
            for i in 0..<arr.length() {
                guard let x = arr.optJSONObject(i) else { continue }
                let st = x.optJSONObject("stats") ?? JSONObject()
                let exact: ExactRank? = st.optJSONObject("exact").flatMap { ex in
                    dbl(ex, "score").map { ExactRank($0, ex.optInt("above", -1), ex.optInt("ties", 0)) }
                }
                let stats = ScoreStatistics(min: dbl(st, "min"), max: dbl(st, "max"), mean: dbl(st, "mean"), q1: dbl(st, "q1"),
                                            median: dbl(st, "median"), q3: dbl(st, "q3"), stddev: dbl(st, "stddev"),
                                            count: st.has("count") ? st.optInt("count") : nil, exact: exact)
                let id = x.optString("id")
                if id.isEmpty { continue }
                items.append(ScoreStatEntry(id, ScoreSource.parse(x.optString("src")), lng(x, "cid"), x.optString("course"), lng(x, "aid"),
                                            x.optString("title"), stats, dbl(x, "my"), dbl(x, "pts"), x.optLong("at"),
                                            sourceAnnouncementId: lng(x, "ann"), sourceBoardId: lng(x, "board"), sourcePostId: lng(x, "post")))
            }
        }
        var hidden = Set<String>()
        if let h = o.optJSONArray("hidden") { for i in 0..<h.length() { hidden.insert(h.optString(i)) } }
        return State(items, hidden: hidden)
    }
}

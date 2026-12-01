import Foundation

/*
 * 성적 통계 과목별 보기(Kotlin `etl/ScoreSummary.kt`). 순수 함수: 과목 칩 목록, 과목 요약(항목 수, 평균 대비, 위치 추이, 보류 항목 수).
 * 등수를 지어내지 않는다: 위치는 [ScoreStats.position]이 낸 값(파일로 센 정확한 값 또는 어림 범위)만 쓰고,
 * 모르는 칸(내 점수·평균 없음, 평균만 있어 %를 모름)은 뺀다.
 */
public enum ScoreSummary {
    public static let ALL = "all"

    public struct Course: Hashable, Sendable {
        public var key: String
        public var name: String
        public init(_ key: String, _ name: String) {
            self.key = key
            self.name = name
        }
    }

    /// 같은 과목: eTL 과목 ID가 있으면 ID, 없으면 이름.
    public static func courseKey(_ e: ScoreStatEntry) -> String {
        e.courseId.map { "id:\($0)" } ?? "name:\(e.courseName.kIsBlank ? "과목 정보 없음" : e.courseName)"
    }

    public static func idKey(_ courseId: Int64) -> String { "id:\(courseId)" }

    /// 칩 키의 과목 ID(이름으로만 묶인 과목·전체면 nil).
    public static func courseId(_ key: String) -> Int64? { key.hasPrefix("id:") ? Int64(key.dropFirst(3)) : nil }

    private static func nameLess(_ a: Course, _ b: Course) -> Bool { a.name.utf16.lexicographicallyPrecedes(b.name.utf16) }

    /// 칩에 보일 과목, 이름순. 통계가 있는 과목 + 인식한 과목([known]: 이번 학기 eTL 과목, 시간표에 직접 추가한 수업; 2026-12-02).
    /// 같은 과목(키)은 한 번만, 이름은 통계에 저장된 이름이 먼저다. 숨긴 과목은 부르는 쪽이 [known]과 [rows]에서 뺀다.
    public static func courses(_ rows: [ScoreRow], known: [Course] = []) -> [Course] {
        var order: [String] = []
        var latest: [String: ScoreRow] = [:]
        for r in rows {
            let k = courseKey(r.entry)
            if let old = latest[k] {
                if r.entry.fetchedAt > old.entry.fetchedAt { latest[k] = r }
            } else {
                order.append(k)
                latest[k] = r
            }
        }
        var list = order.map { k -> Course in
            let name = latest[k]!.entry.courseName
            return Course(k, name.kIsBlank ? "과목 정보 없음" : name)
        }
        var keys = Set(list.map(\.key))
        for c in known where !c.name.kIsBlank && keys.insert(c.key).inserted { list.append(c) }
        return stableSorted(list, by: nameLess)
    }

    /// 저장된 선택이 지금도 있으면 그대로, 없으면 전체.
    public static func selected(_ saved: String?, _ courses: [Course]) -> String {
        guard let saved, saved == ALL || courses.contains(where: { $0.key == saved }) else { return ALL }
        return saved
    }

    /// 그 과목 카드(날짜순: 먼저 저장된 것부터).
    public static func rowsOf(_ rows: [ScoreRow], _ key: String) -> [ScoreRow] {
        if key == ALL { return rows }
        return stableSorted(rows.filter { courseKey($0.entry) == key }) { $0.entry.fetchedAt < $1.entry.fetchedAt }
    }

    public struct Diff: Hashable, Sendable {
        public var title: String
        public var diff: Double
        public var label: String {
            if abs(diff) < 0.05 { return "평균과 같음" }
            return diff > 0 ? "+\(ScoreStats.num(diff))점" : "−\(ScoreStats.num(-diff))점"
        }
    }

    /// 위치 추이 한 점. [label]은 "상위 13%"(정확) 또는 "상위 약 30~40%"(어림) 그대로.
    public struct Point: Hashable, Sendable {
        public var title: String
        public var at: Int64
        public var label: String
        public var exact: Bool
    }

    public struct Summary: Hashable, Sendable {
        public var count: Int
        public var diffs: [Diff]
        public var trend: [Point]
        public var pending: Int
    }

    public static func of(_ rows: [ScoreRow], pending: Int) -> Summary {
        let sorted = stableSorted(rows) { $0.entry.fetchedAt < $1.entry.fetchedAt }
        let diffs = sorted.compactMap { r -> Diff? in
            guard let my = r.entry.myScore, let mean = r.entry.stats.mean else { return nil }
            return Diff(title: r.entry.title, diff: my - mean)
        }
        let trend = sorted.compactMap { r -> Point? in
            let e = r.entry
            guard let pos = ScoreStats.position(e.stats, e.myScore) else { return nil }
            switch pos.kind {
            case .EXACT: return Point(title: e.title, at: e.fetchedAt, label: "상위 \(pos.topLow ?? 0)%", exact: true)
            case .QUARTILES, .NORMAL: return Point(title: e.title, at: e.fetchedAt, label: pos.label, exact: false)
            case .MEAN: return nil
            }
        }
        return Summary(count: rows.count, diffs: diffs, trend: trend, pending: pending)
    }
}

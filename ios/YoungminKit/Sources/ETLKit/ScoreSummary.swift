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

    /// 과목 ID의 칩 키(통계가 없는 과목도 칩으로 보일 때).
    public static func courseKey(id: Int64) -> String { "id:\(id)" }

    private static func nameLess(_ a: Course, _ b: Course) -> Bool { a.name.utf16.lexicographicallyPrecedes(b.name.utf16) }

    /// 칩에 보일 과목(통계가 있는 과목만, 이름순).
    public static func courses(_ rows: [ScoreRow]) -> [Course] {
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
        let list = order.map { k -> Course in
            let name = latest[k]!.entry.courseName
            return Course(k, name.kIsBlank ? "과목 정보 없음" : name)
        }
        return stableSorted(list, by: nameLess)
    }

    /// 칩에 보일 과목: 통계가 있는 과목 + [known](이번 학기 eTL 과목·직접 넣은 수업, 숨긴 과목 제외). 키가 같으면 한 번만, 이름순.
    /// 통계가 없는 과목은 고르면 "아직 통계가 없어요"를 보인다.
    public static func courses(_ rows: [ScoreRow], known: [(id: Int64, name: String)]) -> [Course] {
        var list = courses(rows)
        var keys = Set(list.map(\.key))
        for c in known where !c.name.kIsBlank && keys.insert(courseKey(id: c.id)).inserted {
            list.append(Course(courseKey(id: c.id), c.name))
        }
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

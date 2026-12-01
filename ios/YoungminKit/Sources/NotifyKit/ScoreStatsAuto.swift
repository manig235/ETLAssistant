import Foundation
import ETLKit

/// 성적 공지 → 성적 통계 자동 저장(Kotlin `notify/ScoreStatsAuto.kt`, 순수 함수). 공지 본문을 기기 안에서 깔끔하게 읽었을 때만
/// ([ScoreStatsParser.Result.confident]) 항목을 만들고, 같은 과목의 eTL 과제 이름이 시험 이름과 맞으면(중간고사 ↔ Midterm,
/// Exam 1 ↔ I2EP_Exam_1) 내 점수·배점을 붙인다. 맞는 과제가 없거나 배점이 다르면 내 점수는 비워 둔다.
public enum ScoreStatsAuto {
    private static let EPS = 1e-6
    public static let MAX_LINES = 3
    private static let SECTION = KRegex(#"\((\d{3})\)\s*$"#)
    private static let BRACKETS = KRegex(#"^\s*(?:[\[(【][^\])】]{0,30}[\])】]\s*)+"#)

    public static func id(_ annId: Int64, _ item: ScoreStatsParser.Item) -> String { "ann:\(annId):\(item.key ?? "x"):\(item.section ?? 0)" }

    /// 과목명 끝의 분반 "(001)" → 1.
    public static func mySection(_ courseName: String) -> Int? { SECTION.find(courseName).flatMap { Int($0.groupValues[1]) } }

    public static func entries(_ a: AnnouncementItem, _ assignments: [AssignmentItem], _ nowMs: Int64) -> [ScoreStatEntry] {
        guard let r = a.parsedStats, r.confident else { return [] }
        var items = r.items
        // 분반별 통계면 내 분반(과목명의 "(001)")만 남긴다. 내 분반이 없으면 모두 남기고 내 점수는 붙이지 않는다.
        let sections = Set(items.compactMap(\.section))
        let mine = mySection(a.courseName)
        let sectionKnown = sections.isEmpty || (mine.map { sections.contains($0) } ?? false)
        if !sections.isEmpty, let mine, sections.contains(mine) { items = items.filter { $0.section == nil || $0.section == mine } }
        let course = assignments.filter { $0.courseId == a.courseId }
        return items.map { item in
            var match: AssignmentItem?
            if let k = item.key {
                let same = course.filter { ScoreStatsParser.examKey($0.name)?.first == k }
                if same.count == 1, sectionKnown, compatible(item, same[0]) { match = same[0] }
            }
            return ScoreStatEntry(id(a.id, item), .ANNOUNCEMENT, a.courseId, a.courseName, match?.assignmentId,
                                  (item.label ?? cleanTitle(a.title)) + (item.section.map { " (\($0)분반)" } ?? ""),
                                  item.stats, match?.score, item.points ?? match?.points, nowMs, sourceAnnouncementId: a.id)
        }
    }

    /// 공지의 분포와 eTL 과제의 점수가 같은 기준(배점)인가. 공지에 만점이 없으면 분포 값이 eTL 배점을 넘지 않을 때만.
    public static func compatible(_ item: ScoreStatsParser.Item, _ a: AssignmentItem) -> Bool {
        guard let p = a.points else { return item.points == nil }
        if let ip = item.points { return abs(ip - p) < EPS }
        return [item.stats.max, item.stats.mean, item.stats.q3, item.stats.median].compactMap { $0 }.allSatisfy { $0 <= p + EPS }
    }

    private static func cleanTitle(_ t: String) -> String {
        let s = String(BRACKETS.replace(t, "").trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
        return s.isEmpty ? "성적" : s
    }

    /// 공지 알림에 붙일 줄. 예: "통계 저장됨 · 평균 62.4 · 내 점수 71 · 상위 약 30~40%".
    public static func lines(_ entries: [ScoreStatEntry]) -> [String] {
        entries.prefix(MAX_LINES).map { e in
            let head = entries.count > 1 ? "통계 저장됨 · \(e.title)" : "통계 저장됨"
            let mean = e.stats.mean.map { "평균 \(ScoreStats.num($0))" } ?? e.stats.median.map { "중간 \(ScoreStats.num($0))" }
            let rest = e.myScore != nil ? ScoreStats.summaryLine(e.stats, e.myScore)
                : [mean, "내 점수를 넣으면 위치를 알려 드려요"].compactMap { $0 }.joined(separator: " · ")
            return "\(head) · \(rest)"
        }
    }

    /// 확인 작업: 새로 읽힌 공지 통계를 저장한다(이미 있거나 사용자가 지운 항목은 건드리지 않는다).
    public static func store(_ store: ScoreStatsStore, _ announcements: [AnnouncementItem], _ assignments: [AssignmentItem], _ nowMs: Int64) {
        let all = announcements.flatMap { entries($0, assignments, nowMs) }
        if !all.isEmpty { store.addNew(all) }
    }
}

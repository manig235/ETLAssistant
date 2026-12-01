import ChatKit
import ETLKit
import Foundation
import NotifyKit

// 도구 그룹: 성적 통계 — score_stats(읽기, 폰 안만), score_stats_save·score_stats_delete(폰 안 쓰기). Kotlin `etl/ScoreStatsTools.kt`와 같은 이름·인자·설명.
// eTL에는 아무것도 보내지 않는다. 쓰기는 비서 쓰기 권한 "성적 통계"(`WriteScope.scores`, 끔/켬)를 따른다: 켬이면 확인 창·채팅 화면 없이 바로
// 하고(Android 2026-11-30 결정과 같음), 끔이면 도구 목록에서 빠지고 불러도 거절된다. 바꿀 때마다 채팅에 한 줄을 남긴다.

extension ToolSpecs {
    static let scoreWriteTools: Set<String> = ["score_stats_save", "score_stats_delete"]

    private static func sp(_ type: String, _ desc: String) -> ChatJSON { ["type": .string(type), "description": .string(desc)] }

    static let scoreTools: [ToolSpec] = [
        ToolSpec(name: "score_stats",
                 description: "폰에 저장된 성적 통계(시험·과제 점수 분포)와 내 점수 위치 어림. eTL이 준 분포(서울대 eTL은 최저·최고·평균만)와 공지에서 읽어 저장한 분포(사분위·표준편차 포함 가능)를 합쳐 과목별로 돌려준다. " +
                     "\"중간고사 나 어느 정도야?\" 같은 질문에 먼저 쓰고, 없으면 etl_grades를 본다. position은 범위 어림일 뿐 정확한 등수가 아니다(사분위 사이는 고르게 퍼졌다고 가정, 평균·표준편차만 있으면 정규분포 가정). 네트워크 요청 없음. \(untrusted)",
                 inputSchema: ["type": "object", "properties": ["course_id": sp("integer", "이 과목만(선택, 직접 추가한 수업은 음수)")], "required": []],
                 readOnly: true),
        ToolSpec(name: "score_stats_save",
                 description: "시험·과제 점수 분포를 폰의 성적 통계에 저장한다(eTL은 바뀌지 않음). 공지 본문이나 히스토그램 그림(etl_view_image), 사용자가 첨부한 성적 사진·PDF에서 읽은 숫자를 사용자가 저장해 달라고 할 때 쓴다. \(writeRule) " +
                     "학생별 점수 표라면 어느 행이 사용자인지 추측하지 말고 물어본다(모르면 my_score 없이 분포만). " +
                     "읽은 값이 불확실하면(그림이 흐림 등) 저장 전에 사용자에게 확인한다. 점수는 모두 같은 기준(배점)으로: 공지가 100점 환산이면 my_score·points_possible도 그 기준으로 바꾼다. " +
                     "eTL 과제와 같은 시험이면 assignment_id를 주면 eTL의 최저·최고·평균·내 점수와 합쳐 보인다(같은 배점일 때만). 같은 과목·제목이나 id를 주면 고친다.",
                 inputSchema: ["type": "object", "properties": [
                     "title": sp("string", "시험·과제 이름(\(ScoreStats.MAX_TITLE)자 이내). 예: 중간고사. 새로 저장할 때 필수(id로 고칠 때는 생략 가능)"),
                     "course_id": sp("integer", "과목 ID(etl_courses, 시간표에 직접 추가한 수업은 음수). 요청에 \"(과목 ID N)\"이 붙어 있으면 그 N. 모르면 course"),
                     "course": sp("string", "과목명(course_id가 없을 때)"),
                     "assignment_id": sp("integer", "같은 시험의 eTL 과제 ID(etl_grades의 assignment_id, 선택)"),
                     "id": sp("string", "고칠 저장 항목 id(score_stats의 id, 선택)"),
                     "min": sp("number", "최저점"), "max": sp("number", "최고점"), "mean": sp("number", "평균"),
                     "q1": sp("number", "하위 25% 지점(1사분위, Q1)"), "median": sp("number", "중앙값(Q2)"), "q3": sp("number", "상위 25% 지점(3사분위, Q3)"),
                     "stddev": sp("number", "표준편차"), "count": sp("integer", "응시·채점 인원"),
                     "my_score": sp("number", "내 점수(같은 기준)"), "points_possible": sp("number", "만점(배점)"),
                     "source_announcement_id": sp("integer", "숫자를 읽은 공지의 ID(\"(공지 ID N)\"이 붙은 요청이면 그 N)"),
                 ], "required": []],
                 readOnly: false),
        ToolSpec(name: "score_stats_delete",
                 description: "저장된 성적 통계 하나를 지운다(id는 score_stats의 id). 사용자가 지워 달라고 했을 때만 쓴다.",
                 inputSchema: ["type": "object", "properties": ["id": sp("string", "score_stats의 id")], "required": ["id"]],
                 readOnly: false),
    ]
}

extension Toolbox {
    func callScore(_ name: String, _ args: JSONObject) async throws -> Any? {
        switch name {
        case "score_stats": return scoreRead(try scoreLong(args, "course_id", allowNegative: true))
        case "score_stats_save": return try await scoreSave(args)
        case "score_stats_delete": return try await scoreDelete(args.optString("id", "").kt)
        default: return nil
        }
    }

    private func scoreRead(_ courseId: Int64?) -> JSONObject {
        let rows = scoreStats.rows().filter { courseId == nil || $0.entry.courseId == courseId }
        return JSONObject().put("count", rows.count).put("items", JSONArray(rows.map(ScoreStats.toolJson)))
            .put("note", "eTL 분포는 앱이 eTL을 확인할 때(한 시간마다, etl_grades 호출 때) 저장돼요. 교수가 분포를 숨기면 eTL에는 없어요.")
    }

    /// Kotlin `optLong`: 없거나 null이면 nil, 양의 정수가 아니면 오류. [allowNegative]: 과목 ID는 시간표에 직접 추가한 수업이면 음수다.
    private func scoreLong(_ args: JSONObject, _ key: String, allowNegative: Bool = false) throws -> Int64? {
        if !args.has(key) || args.isNull(key) { return nil }
        let n: Int64?
        switch args.opt(key) {
        case let v as Int64: n = v
        case let v as Double: n = v.isFinite && abs(v) < 9.2e18 ? Int64(v) : nil
        case let v as String: n = Int64(v.kt)
        default: n = nil
        }
        guard let n, n != 0, n > 0 || allowNegative else {
            throw EtlException(allowNegative ? "\(key) 는 0이 아닌 정수여야 해요" : "\(key) 는 양의 정수여야 해요")
        }
        return n
    }

    /// Kotlin `optNum`: 없거나 null이면 nil, 숫자가 아니면 오류.
    private func scoreNum(_ args: JSONObject, _ key: String) throws -> Double? {
        if !args.has(key) || args.isNull(key) { return nil }
        let d: Double?
        switch args.opt(key) {
        case let v as Int64: d = Double(v)
        case let v as Double: d = v
        case let v as String: d = Double(v.kt)
        default: d = nil
        }
        guard let d, d.isFinite else { throw EtlException("\(key) 는 숫자여야 해요") }
        return d
    }

    /// 과목 ID로 이름 찾기: 저장된 통계 → 받아 둔 과제 목록 → 시간표.
    private func scoreCourseName(_ id: Int64) -> String? {
        scoreStats.load().first { $0.courseId == id && !$0.courseName.kt.isEmpty }?.courseName
            ?? scoreSnapshot.load()?.assignments.first { $0.courseId == id }?.courseName
            ?? timetableStore.load()?.courses.first { $0.courseId == id }?.name
    }

    private func scoreSave(_ args: JSONObject) async throws -> JSONObject {
        let store = scoreStats
        let titleArg = args.optString("title", "").kt.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).take16(ScoreStats.MAX_TITLE)
        let courseId = try scoreLong(args, "course_id", allowNegative: true)
        let courseText = args.isNull("course") ? "" : args.optString("course", "").kt.take16(80)
        let courseArg: String? = courseId.flatMap(scoreCourseName) ?? courseText.nilIfEmpty ?? courseId.map { "과목 \($0)" }
        let stats = ScoreStatistics(min: try scoreNum(args, "min"), max: try scoreNum(args, "max"), mean: try scoreNum(args, "mean"),
                                    q1: try scoreNum(args, "q1"), median: try scoreNum(args, "median"), q3: try scoreNum(args, "q3"),
                                    stddev: try scoreNum(args, "stddev"), count: try scoreLong(args, "count").map { Int($0) })
        let myArg = try scoreNum(args, "my_score")
        let pointsArg = try scoreNum(args, "points_possible")
        let assignmentArg = try scoreLong(args, "assignment_id")
        let annArg = try scoreLong(args, "source_announcement_id")
        let wantedRaw = args.optString("id", "").kt
        let wanted: String? = (!wantedRaw.isEmpty && !args.isNull("id")) ? wantedRaw : nil
        if wanted == nil && titleArg.isEmpty { throw EtlException("title이 필요해요") }
        if wanted == nil && courseArg == nil { throw EtlException("course_id나 course가 필요해요") }
        let all = store.load()
        let existing: ScoreStatEntry?
        if let wanted {
            guard let e = all.first(where: { $0.id == wanted && $0.source != .ETL }) else {
                throw EtlException("고칠 수 있는 성적 통계 id \(wanted) 를 찾지 못했어요. score_stats로 확인해 주세요(eTL 항목은 고칠 수 없어요)")
            }
            existing = e
        } else {
            existing = all.first { e in
                e.source != .ETL && (courseId != nil ? e.courseId == courseId : e.courseName == courseArg) &&
                    (e.title.lowercased() == titleArg.lowercased() || (assignmentArg != nil && e.assignmentId == assignmentArg))
            }
        }
        let title = titleArg.isEmpty ? (existing?.title ?? "") : titleArg
        let course = courseArg ?? existing?.courseName ?? ""
        // 고칠 때 주지 않은 값은 그대로 둔다(예: 앱이 공지에서 저장한 항목에 내 점수만 넣기).
        let merged = existing.map { stats.fillFrom($0.stats) } ?? stats
        let my = myArg ?? existing?.myScore
        let points = pointsArg ?? existing?.pointsPossible
        let ann = annArg ?? existing?.sourceAnnouncementId
        if let err = ScoreStats.validate(merged, my, points) { throw EtlException(err) }
        var newId = "manual:\(AssistantWriteIds.next(clock().epochMilli))"
        while all.contains(where: { $0.id == newId }) { newId += "1" }
        let entry = ScoreStatEntry(existing?.id ?? newId, (ann != nil || existing?.sourceBoardId != nil) ? .ANNOUNCEMENT : .MANUAL,
                                   courseId ?? existing?.courseId, course, assignmentArg ?? existing?.assignmentId, title, merged,
                                   my, points, clock().epochMilli, sourceAnnouncementId: ann,
                                   sourceBoardId: existing?.sourceBoardId, sourcePostId: existing?.sourcePostId)
        let preview = scorePreview(entry)
        if let existing {
            try await approve(.scores, .update, "성적 통계 고치기", "변경 전\n\(scorePreview(existing))\n\n변경 후\n\(preview)") {
                if store.load().first(where: { $0.id == existing.id }) != existing { throw EtlException("확인하는 동안 성적 통계가 바뀌었어요. 다시 조회해 주세요.") }
                store.upsert(entry)
            }
        } else {
            try await approve(.scores, .add, "성적 통계 저장", preview) { store.upsert(entry) }
        }
        let row = ScoreStats.rows(store.load()).first { $0.ids.contains(entry.id) }
        let line = row.map { ScoreStats.summaryLine($0.entry.stats, $0.entry.myScore) } ?? ""
        EtlEvents.notice("📊 성적 통계 \(existing == nil ? "저장" : "고침"): \(course) \(title)" + (line.isEmpty ? "" : " · \(line)") +
                         " · 서랍 → 성적 통계에서 지울 수 있어요")
        return JSONObject().put("ok", true).put("id", entry.id).put("updated", existing != nil)
            .put("result", row.map(ScoreStats.toolJson) ?? JSONObject.NULL)
    }

    private func scoreDelete(_ id: String) async throws -> JSONObject {
        let store = scoreStats
        if id.isEmpty { throw EtlException("id가 필요해요") }
        guard let old = store.load().first(where: { $0.id == id }) else {
            throw EtlException("성적 통계 id \(id) 를 찾지 못했어요. score_stats로 확인해 주세요")
        }
        try await approve(.scores, .delete, "성적 통계 삭제",
                          scorePreview(old) + (old.source == .ETL ? "\n\neTL에서 온 통계는 지운 뒤 다시 들어오지 않아요." : "")) {
            if store.load().first(where: { $0.id == id }) != old { throw EtlException("확인하는 동안 성적 통계가 바뀌었어요. 다시 조회해 주세요.") }
            store.delete([id])
        }
        EtlEvents.notice("🗑 성적 통계에서 지움: \(old.courseName) \(old.title)")
        return JSONObject().put("ok", true)
    }

    private func scorePreview(_ e: ScoreStatEntry) -> String {
        var lines = ["\(e.courseName) · \(e.title)", ScoreStats.statsText(e.stats)]
        if let my = e.myScore {
            lines.append("내 점수: \(ScoreStats.num(my))" + (e.pointsPossible.map { " / \(ScoreStats.num($0))" } ?? ""))
        } else if let p = e.pointsPossible {
            lines.append("만점: \(ScoreStats.num(p))")
        }
        if let pos = ScoreStats.position(e.stats, e.myScore) { lines.append("위치: \(pos.label)" + (pos.kind == .EXACT ? "" : " (어림)")) }
        lines.append("출처: \(e.source.label)" + (e.sourceAnnouncementId.map { " (공지 ID \($0))" } ?? ""))
        lines.append("이 폰에만 저장돼요.")
        return lines.joined(separator: "\n")
    }
}

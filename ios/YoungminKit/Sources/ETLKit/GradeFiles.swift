import Foundation

/*
 * 성적 파일 처리의 순수 부분(Kotlin `etl/GradeFiles.kt`): 첨부 고르기, 저장 항목 id·제목, 내 점수 보류 목록 모양.
 * 내려받기·저장은 NotifyKit `GradeFileSync`.
 */

/// 공지·게시글에 붙은 성적 파일 후보. [updatedAt]·[size]는 같은 파일을 두 번 처리하지 않는 데 쓴다.
public struct GradeFileRef: Hashable, Sendable, Codable {
    public var fileId: Int64
    public var name: String
    public var size: Int64?
    public var updatedAt: String?
    public init(_ fileId: Int64, _ name: String, _ size: Int64? = nil, _ updatedAt: String? = nil) {
        self.fileId = fileId
        self.name = name
        self.size = size
        self.updatedAt = updatedAt
    }
}

/// 파일이 붙은 곳. [type]은 "ann"(Canvas 공지) 또는 "board"(LearningX 게시글, [boardId] 필요).
public struct GradeFileSource: Hashable, Sendable, Codable {
    public var courseId: Int64
    public var courseName: String
    public var type: String
    public var sourceId: Int64
    public var boardId: Int64?
    public var title: String
    public init(_ courseId: Int64, _ courseName: String, _ type: String, _ sourceId: Int64, _ boardId: Int64? = nil, _ title: String = "") {
        self.courseId = courseId
        self.courseName = courseName
        self.type = type
        self.sourceId = sourceId
        self.boardId = boardId
        self.title = title
    }
    public var tag: String { type == "board" ? "board\(boardId.map { String($0) } ?? "null")-\(sourceId)" : "ann\(sourceId)" }
}

/// 내 점수를 아직 못 붙인 성적 파일(출처만 기록, 파일 내용·다른 학생 데이터 없음).
public struct GradeFilePending: Hashable, Sendable {
    public var key: String
    public var source: GradeFileSource
    public var file: GradeFileRef
    public var examKeys: [String]
    public var createdAt: Int64
    public init(_ key: String, _ source: GradeFileSource, _ file: GradeFileRef, _ examKeys: [String], _ createdAt: Int64) {
        self.key = key
        self.source = source
        self.file = file
        self.examKeys = examKeys
        self.createdAt = createdAt
    }
}

public enum GradeFiles {
    public static let MAX_BYTES: Int64 = 5 << 20
    public static let PENDING_DAYS: Int64 = 30
    private static let SCORE_WORDS = KRegex("성적|점수|채점|결과|분포|통계|grade|score|result", .ignoreCase)

    public static func isGradeFileName(_ name: String) -> Bool { ["xlsx", "csv"].contains(name.substringAfterLast(".", "").lowercased()) }

    /// 성적 글로 볼 만한가(제목·본문에 성적 말이 있거나 시험 이름이 있음).
    public static func looksLikeGrades(_ title: String?, _ text: String?) -> Bool {
        SCORE_WORDS.containsMatchIn(title ?? "") || ScoreStatsParser.examKey(title) != nil || SCORE_WORDS.containsMatchIn((text ?? "").kTake(2000))
    }

    /// Canvas 공지 JSON의 `attachments`에서 xlsx·csv만.
    public static func fromCanvas(_ attachments: JSONArray?) -> [GradeFileRef] {
        guard let attachments else { return [] }
        return (0..<attachments.length()).compactMap { i in
            guard let a = attachments.optJSONObject(i) else { return nil }
            let display = a.optString("display_name")
            let name = display.kIsBlank ? a.optString("filename") : display
            let id = a.optLong("id")
            if id <= 0 || !isGradeFileName(name) || a.optBoolean("locked_for_user") { return nil }
            let upd = a.optString("updated_at")
            return GradeFileRef(id, name, (a.has("size") && !a.isNull("size")) ? a.optLong("size") : nil,
                                (!upd.kIsBlank && upd != "null") ? upd : nil)
        }
    }

    /// 게시글 결과(`BoardLogic.postResult`)의 `attachments`(name·size·file_id)에서 xlsx·csv만.
    public static func fromBoard(_ attachments: JSONArray?) -> [GradeFileRef] {
        guard let attachments else { return [] }
        return (0..<attachments.length()).compactMap { i in
            guard let a = attachments.optJSONObject(i) else { return nil }
            let id = a.optLong("file_id")
            let name = a.optString("name")
            if id <= 0 || !isGradeFileName(name) { return nil }
            return GradeFileRef(id, name, (a.has("size") && !a.isNull("size")) ? a.optLong("size") : nil)
        }
    }

    /// 같은 파일을 다시 받아도 결과가 같은 실패인가(처리 표시를 해 다시 받지 않는다). 너무 큼(파일 정보의 크기)과
    /// 성적 파일로 읽을 수 없음(xlsx·csv가 아님, 암호 걸린 파일, 엑셀 해석 실패)만. 연결·시간 초과·HTTP 오류·잠금·권한·
    /// 찾지 못함 등은 나중에 달라질 수 있어 다음 확인 때 다시 시도한다. 파일이 바뀌면 [processedKey]가 달라져 다시 읽는다.
    public static func permanentFailure(_ e: Error) -> Bool {
        guard let x = e as? EtlException, !(x is EtlAuthException) else { return false }
        return x.kind == "too-big" || x.kind == "format"
    }

    /// 같은 파일 판정 키(내용이 바뀌면 다시 처리).
    public static func processedKey(_ src: GradeFileSource, _ f: GradeFileRef) -> String {
        "\(src.courseId):\(src.tag):\(f.fileId):\(f.updatedAt ?? f.size.map { String($0) } ?? "0")"
    }

    /// 보류 항목 키(한 파일은 한 번만 묻는다).
    public static func pendingKey(_ src: GradeFileSource, _ f: GradeFileRef) -> String { "\(src.courseId):\(src.tag):\(f.fileId)" }

    public static func entryId(_ src: GradeFileSource, _ f: GradeFileRef, _ sheet: Int, _ key: String) -> String {
        "xlsx:\(src.courseId):\(src.tag):\(f.fileId):\(sheet > 0 ? "s\(sheet):" : "")\(key)"
    }

    /// 같은 과목 eTL 과제 중 시험 이름이 하나만 맞고 배점이 같은 것(과제 ID, 배점).
    static func match(_ c: GradeSheet.Column, _ assignments: [(Int64, String, Double?)]) -> (Int64, String, Double?)? {
        let same = assignments.filter { ScoreStatsParser.examKey($0.1)?.first == c.key }
        guard same.count == 1, let m = same.first else { return nil }
        if let pts = m.2, let cp = c.points, abs(pts - cp) >= 1e-6 { return nil }
        return m
    }

    /// 결과 → 저장 항목. 내 행을 찾았으면 내 점수(와 파일로 센 등수)를 붙인다. 같은 과목 eTL 과제와 시험 이름이 하나만 맞고 배점이 같으면
    /// 과제 ID를 붙여 eTL 통계와 한 줄로 합친다([ScoreStats.rows]). 직접 올린 파일은 [source]·[id]만 다르다([GradeUpload]).
    public static func entries(_ r: GradeSheet.Result, _ src: GradeFileSource, _ f: GradeFileRef, _ assignments: [(Int64, String, Double?)],
                               _ nowMs: Int64, source: ScoreSource = .FILE, id: ((Int, String) -> String)? = nil) -> [ScoreStatEntry] {
        if !r.confident { return [] }
        // 여러 시트 파일에서 내 행을 찾으면 sheets는 하나뿐이다. 찾기 전후로 id가 같아야 다시 맞춰 볼 때 항목이 늘지 않는다.
        let many = r.sheetCount > 1
        return r.sheets.flatMap { sheet in
            sheet.columns.map { c -> ScoreStatEntry in
                let m = match(c, assignments)
                let sheetNo = many ? sheet.index : 0
                return ScoreStatEntry(id.map { $0(sheetNo, c.key) } ?? entryId(src, f, sheetNo, c.key), source, src.courseId, src.courseName, m?.0,
                                      (c.label + (many ? " (\(sheet.name.kTake(20)))" : "")).kTake(ScoreStats.MAX_TITLE),
                                      c.stats, sheet.mine[c.key], c.points ?? m?.2, nowMs,
                                      sourceAnnouncementId: src.type == "ann" ? src.sourceId : nil,
                                      sourceBoardId: src.type == "board" ? src.boardId : nil,
                                      sourcePostId: src.type == "board" ? src.sourceId : nil)
            }
        }
    }

    // ---- 보류 목록 저장 형식 ----------------------------------------------------------------------

    public static func pendingToJson(_ list: [GradeFilePending]) -> String {
        JSONArray(list.map { p in
            JSONObject().put("key", p.key).put("cid", p.source.courseId).put("course", p.source.courseName).put("type", p.source.type)
                .put("sid", p.source.sourceId).put("bid", p.source.boardId ?? JSONObject.NULL).put("title", p.source.title)
                .put("fid", p.file.fileId).put("name", p.file.name).put("size", p.file.size ?? JSONObject.NULL)
                .put("upd", p.file.updatedAt ?? JSONObject.NULL).put("exams", JSONArray(p.examKeys)).put("at", p.createdAt)
        }).toString()
    }

    public static func pendingFromJson(_ raw: String?) -> [GradeFilePending] {
        guard let a = try? JSONArray(raw ?? "[]") else { return [] }
        return (0..<a.length()).compactMap { i in
            guard let o = a.optJSONObject(i) else { return nil }
            let key = o.optString("key")
            if key.isEmpty { return nil }
            let exams = o.optJSONArray("exams").map { e in (0..<e.length()).map { e.optString($0) } } ?? []
            return GradeFilePending(
                key,
                GradeFileSource(o.optLong("cid"), o.optString("course"), o.optString("type"), o.optLong("sid"),
                                o.isNull("bid") ? nil : o.optLong("bid"), o.optString("title")),
                GradeFileRef(o.optLong("fid"), o.optString("name"), o.isNull("size") ? nil : o.optLong("size"),
                             o.isNull("upd") ? nil : o.optString("upd")),
                exams, o.optLong("at"))
        }
    }

    /// 30일 지난 항목은 정리한다(최근 50개).
    public static func prune(_ list: [GradeFilePending], _ nowMs: Int64) -> [GradeFilePending] {
        Array(list.filter { nowMs - $0.createdAt < PENDING_DAYS * 86_400_000 }.suffix(50))
    }
}

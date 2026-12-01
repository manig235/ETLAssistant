import Foundation

/*
 * 성적 파일 직접 올리기(Kotlin `etl/GradeUpload.kt`, 2026-12-02 사용자 요청: eTL에 점수가 없고 교수가 따로 주는 과목). 성적 통계 화면의 "파일 올려 분석".
 * 순수 부분: 파일 종류 판정, 기기 안에서 읽을 표, 저장 id, 다시 올릴 때 내 점수 지키기, 비서에게 맡길 때 입력창 글.
 * 엑셀·CSV는 폰에서 [GradeSheet]로 읽고(파일은 남기지 않음), 사진·PDF·그 밖은 사용자가 보낼 때만 비서(OpenAI)로 간다.
 */
public enum GradeUpload {
    public enum Kind: String, Hashable, Sendable {
        case xlsx, csv, image, pdf, other

        public var label: String {
            switch self {
            case .xlsx: return "엑셀 파일이에요 · 폰에서 분석해요"
            case .csv: return "CSV 파일이에요 · 폰에서 분석해요"
            case .image: return "사진이에요 · AI로 분석해요"
            case .pdf: return "PDF예요 · AI로 분석해요"
            case .other: return "파일이에요 · AI로 분석해요"
            }
        }

        public var onDevice: Bool { self == .xlsx || self == .csv }
    }

    public static let XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    public static let HEAD_BYTES = 8
    public static let HINT = "엑셀·CSV는 폰에서 바로, 사진·PDF는 AI로 분석해요"
    public static let AI_NOTICE = "파일 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"
    /// 기기 안에서 읽을 파일의 상한(성적 파일 자동 읽기와 같은 5MB).
    public static let MAX_BYTES: Int64 = GradeFiles.MAX_BYTES

    private static let CSV_MIMES: Set<String> = ["text/csv", "text/comma-separated-values", "application/csv", "text/tab-separated-values", "text/plain"]
    private static let CSV_EXT: Set<String> = ["csv", "tsv", "txt"]
    private static let IMAGE_EXT: Set<String> = ["jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp"]

    /// MIME·확장자·앞 바이트로 판정한다. 앞 바이트가 먼저다: zip(`PK`)은 xlsx 이름이나 MIME일 때만 엑셀(docx 등은 AI로), `%PDF`는 PDF. 이름만 .xlsx·.pdf이고 내용이 다르면 폰에서 읽지 않는다. 사진은 MIME으로(MIME이 없을 때만 확장자).
    /// iOS는 MIME을 UTType(`preferredMIMEType`)에서 얻는다.
    public static func detect(_ mime: String?, _ name: String, _ data: Data) -> Kind {
        let m = (mime ?? "").lowercased().substringBefore(";").kTrim
        let ext = name.substringAfterLast(".", "").lowercased()
        let head = [UInt8](data.prefix(HEAD_BYTES))
        func starts(_ magic: [UInt8]) -> Bool { head.count >= magic.count && Array(head[0..<magic.count]) == magic }
        let unknownMime = m.isEmpty || m == "application/octet-stream"
        if starts([0x50, 0x4B, 0x03, 0x04]) { return ext == "xlsx" || m == XLSX_MIME ? .xlsx : .other }
        if starts(Array("%PDF".utf8)) { return .pdf }
        if m.hasPrefix("image/") || (unknownMime && IMAGE_EXT.contains(ext)) { return .image }
        if (CSV_MIMES.contains(m) || CSV_EXT.contains(ext)) && !head.isEmpty && !head.contains(0) { return .csv }
        return .other
    }

    /// 기기 안에서 읽을 표. 읽을 수 없으면 [EtlException](사용자에게 보일 문구).
    public static func tables(_ data: Data, kind: Kind, name: String) throws -> [GradeSheet.Table] {
        if Int64(data.count) > MAX_BYTES { throw EtlException("폰에서는 5MB까지 읽어요", kind: "too-big") }
        switch kind {
        case .csv:
            return [GradeSheet.csv(data, name: name)]
        case .xlsx:
            if !XlsxText.hasWorkbook(data) { throw EtlException("엑셀 문서를 열지 못했어요", kind: "format") }
            do { return GradeSheet.fromXlsx(try XlsxText.sheets(data)) } catch let e as EtlException {
                throw EtlException(e.message.isEmpty ? "엑셀 문서를 읽지 못했어요" : e.message, kind: "format")
            }
        default:
            throw EtlException("폰에서 읽을 수 없는 형식이에요", kind: "format")
        }
    }

    /// 저장 id. 같은 과목에 같은 파일(내용 해시)을 다시 올리면 같은 id라 늘지 않고 바뀐다. [sheet]는 여러 시트일 때만 붙인다.
    public static func entryId(_ courseId: Int64?, _ hash: String, _ sheet: Int, _ key: String) -> String {
        "upload:\(courseId.map { String($0) } ?? "x"):\(hash.prefix(16)):\(sheet > 0 ? "s\(sheet):" : "")\(key)"
    }

    /// 결과 → 저장 항목(출처 "직접 올린 파일"). 과목 ID가 없는 과목(이름으로만 묶인 과목)도 올릴 수 있다.
    public static func entries(_ r: GradeSheet.Result, courseId: Int64?, courseName: String, hash: String, fileName: String,
                               assignments: [(Int64, String, Double?)], nowMs: Int64) -> [ScoreStatEntry] {
        GradeFiles.entries(r, GradeFileSource(courseId ?? 0, courseName, "upload", 0), GradeFileRef(0, fileName), assignments, nowMs,
                           source: .UPLOAD, id: { entryId(courseId, hash, $0, $1) })
            .map { var e = $0; e.courseId = courseId; return e }
    }

    /// 다시 올렸는데 이번에는 내 행을 못 찾았으면, 전에 찾았거나 직접 넣은 내 점수(와 그때 센 등수)를 지우지 않는다.
    public static func keepMine(_ fresh: [ScoreStatEntry], _ existing: [ScoreStatEntry]) -> [ScoreStatEntry] {
        fresh.map { e in
            guard e.myScore == nil, let old = existing.first(where: { $0.id == e.id }), let my = old.myScore else { return e }
            var c = e
            c.myScore = my
            c.pointsPossible = e.pointsPossible ?? old.pointsPossible
            c.stats.exact = old.stats.exact
            return c
        }
    }

    /// 비서에게 맡길 때 새 대화 입력창 글(보내지 않음). 과목 ID를 붙여 `score_stats_save`가 그 과목(칩)에 저장하게 한다.
    public static func prefill(_ courseName: String, _ courseId: Int64?) -> String {
        "이 파일은 \(courseName) 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘." +
            (courseId.map { " (과목 ID \($0))" } ?? "")
    }
}

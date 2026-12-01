import Foundation

/*
 * 성적 통계 "파일 올려 분석"(2026-12-02, Android와 같은 결정). 사용자가 고른 파일의 종류를 내용(앞 바이트)·이름·형식으로 알아내
 * 엑셀·CSV·텍스트는 기기 안에서 [GradeSheet]로 읽고, 사진·PDF·그 밖은 AI(새 대화에 첨부, 보내지 않음)로 넘긴다.
 * 고른 파일은 분석에만 쓰고 남기지 않는다(AI로 넘기면 첨부와 같은 작업 폴더 사본만 생긴다). 순수 로직.
 */
public enum GradeUpload {
    /// 기기 안에서 읽을 파일의 상한(성적 파일 자동 읽기와 같은 5MB).
    public static let MAX_BYTES: Int64 = GradeFiles.MAX_BYTES

    public enum Kind: String, Hashable, Sendable { case xlsx, csv, text, image, pdf, other }

    /// 파일 종류. 앞 바이트(ZIP 안 `xl/workbook.xml`, `%PDF`, 그림 머리)를 먼저 보고, 모르면 이름·형식으로 본다.
    /// [isImage]·[isPDF]·[isText]는 앱이 UTType으로 알아낸 형식이다.
    public static func detect(name: String, data: Data, isImage: Bool = false, isPDF: Bool = false, isText: Bool = false) -> Kind {
        let head = [UInt8](data.prefix(16))
        func starts(_ b: [UInt8], at: Int = 0) -> Bool { head.count >= at + b.count && Array(head[at..<(at + b.count)]) == b }
        if starts([0x50, 0x4B, 0x03, 0x04]) { return XlsxText.hasWorkbook(data) ? .xlsx : .other }
        if starts(Array("%PDF".utf8)) { return .pdf }
        if starts([0x89, 0x50, 0x4E, 0x47]) || starts([0xFF, 0xD8, 0xFF]) || starts(Array("GIF8".utf8)) ||
            (starts(Array("RIFF".utf8)) && starts(Array("WEBP".utf8), at: 8)) ||
            (starts(Array("ftyp".utf8), at: 4) && ["heic", "heix", "hevc", "mif1", "msf1", "avif"].contains { starts(Array($0.utf8), at: 8) }) {
            return .image
        }
        let ext = name.substringAfterLast(".", "").lowercased()
        if isImage || ["jpg", "jpeg", "png", "heic", "heif", "gif", "webp", "bmp", "tif", "tiff"].contains(ext) { return .image }
        if isPDF || ext == "pdf" { return .pdf }
        if ext == "xlsx" { return .other } // 확장자만 xlsx이고 내용이 엑셀이 아니다
        if looksLikeText(data) {
            if ["csv", "tsv"].contains(ext) { return .csv }
            if isText || ["txt", "text"].contains(ext) { return .text }
        }
        return .other
    }

    /// 앞부분에 NUL이 없고 글로 읽히는가(UTF-8 또는 한국어 엑셀 기본 인코딩).
    static func looksLikeText(_ data: Data) -> Bool {
        let head = data.prefix(4096)
        if head.contains(0) { return false }
        return !GradeSheet.csv(head).rows.isEmpty || head.isEmpty
    }

    /// 기기 안에서 읽는 종류인가.
    public static func onDevice(_ k: Kind) -> Bool { k == .xlsx || k == .csv || k == .text }

    /// 고른 뒤 보여 줄 한 줄.
    public static func kindLabel(_ k: Kind) -> String {
        switch k {
        case .xlsx: return "엑셀 파일이에요 · 폰에서 분석해요"
        case .csv: return "CSV 파일이에요 · 폰에서 분석해요"
        case .text: return "텍스트 파일이에요 · 폰에서 분석해요"
        case .image: return "사진이에요 · AI로 분석해요"
        case .pdf: return "PDF예요 · AI로 분석해요"
        case .other: return "이 파일은 AI로 분석해요"
        }
    }

    /// 기기 안에서 읽을 표. 읽을 수 없으면 [EtlException].
    public static func tables(_ data: Data, kind: Kind, name: String) throws -> [GradeSheet.Table] {
        if Int64(data.count) > MAX_BYTES { throw EtlException("5MB보다 큰 파일은 폰에서 읽지 않아요", kind: "too-big") }
        switch kind {
        case .xlsx: return GradeSheet.fromXlsx(try XlsxText.sheets(data))
        case .csv, .text: return [GradeSheet.csv(data, name: name)]
        default: throw EtlException("폰에서 읽을 수 없는 형식이에요", kind: "format")
        }
    }

    /// 저장 항목 id: `upload:{과목}:{내용 해시 앞 12자}:{시트(여럿일 때)}:{시험 키}`. 같은 파일을 다시 올리면 같은 id라 바꾼다.
    public static func entryId(courseId: Int64, sha256: String, sheet: Int, key: String) -> String {
        "upload:\(courseId):\(sha256.lowercased().prefix(12)):\(sheet > 0 ? "s\(sheet):" : "")\(key)"
    }

    /// 결과 → 저장 항목(출처 "직접 올린 파일"). 같은 과목 eTL 과제와 시험 이름이 하나만 맞고 배점이 같으면 과제 ID를 붙인다.
    public static func entries(_ r: GradeSheet.Result, courseId: Int64, courseName: String, sha256: String,
                               assignments: [(Int64, String, Double?)], nowMs: Int64) -> [ScoreStatEntry] {
        if !r.confident { return [] }
        let many = r.sheets.count > 1
        return r.sheets.flatMap { sheet in
            sheet.columns.map { c -> ScoreStatEntry in
                let m = GradeFiles.match(c, assignments)
                return ScoreStatEntry(entryId(courseId: courseId, sha256: sha256, sheet: many ? sheet.index : 0, key: c.key), .UPLOAD,
                                      courseId, courseName, m?.0,
                                      (c.label + (many ? " (\(sheet.name.kTake(20)))" : "")).kTake(ScoreStats.MAX_TITLE),
                                      c.stats, sheet.mine[c.key], c.points ?? m?.2, nowMs)
            }
        }
    }

    /// AI로 넘길 때 새 대화 입력창에 채울 글(보내지 않는다).
    public static func aiPrompt(courseName: String) -> String {
        "이 파일은 \(courseName) 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘."
    }

    /// AI로 넘길 때 보일 안내.
    public static let AI_NOTICE = "파일 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"
}

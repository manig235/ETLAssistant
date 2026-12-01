import Foundation
import Testing
@testable import ETLKit

/// 성적 파일 직접 올리기의 순수 부분(Kotlin `GradeUploadTest`). 모두 테스트에서 만든 가짜 데이터다.
struct GradeUploadTests {
    private typealias K = GradeUpload.Kind
    private let zip = Data([0x50, 0x4B, 0x03, 0x04, 0x14, 0, 0, 0])
    private let pdf = Data("%PDF-1.7".utf8)
    private let text = Data("학번,점수".utf8)
    private let jpg = Data([0xFF, 0xD8, 0xFF, 0xE0])
    private let ole = Data([0xD0, 0xCF, 0x11, 0xE0])

    @Test func detectsByMagicThenMimeThenExtension() {
        #expect(GradeUpload.detect(GradeUpload.XLSX_MIME, "성적.xlsx", zip) == K.xlsx)
        #expect(GradeUpload.detect("application/octet-stream", "성적.XLSX", zip) == K.xlsx)
        #expect(GradeUpload.detect(GradeUpload.XLSX_MIME, "성적", zip) == K.xlsx) // 이름에 확장자가 없어도 MIME으로
        // 다른 zip(docx 등)은 폰에서 읽지 않는다.
        #expect(GradeUpload.detect("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "성적.docx", zip) == K.other)
        // 이름만 xlsx(옛 xls·HTML 등)는 엑셀로 보지 않는다.
        #expect(GradeUpload.detect(GradeUpload.XLSX_MIME, "성적.xlsx", ole) == K.other)
        #expect(GradeUpload.detect("application/pdf", "성적.pdf", pdf) == K.pdf)
        #expect(GradeUpload.detect(nil, "scan", pdf) == K.pdf)
        #expect(GradeUpload.detect("application/pdf", "가짜.pdf", text) == K.other)
        #expect(GradeUpload.detect("image/jpeg", "IMG_0001.jpg", jpg) == K.image)
        #expect(GradeUpload.detect("image/png", "캡처", jpg) == K.image)
        #expect(GradeUpload.detect(nil, "photo.HEIC", jpg) == K.image)
        #expect(GradeUpload.detect("text/csv", "성적.csv", text) == K.csv)
        #expect(GradeUpload.detect("text/comma-separated-values", "성적.csv", text) == K.csv)
        // 일부 파일 앱은 CSV를 엑셀 MIME으로 준다: 확장자로.
        #expect(GradeUpload.detect("application/vnd.ms-excel", "성적.csv", text) == K.csv)
        #expect(GradeUpload.detect("text/plain; charset=utf-8", "성적.txt", text) == K.csv)
        // 확장자가 csv여도 바이너리(NUL)거나 비었으면 읽지 않는다.
        #expect(GradeUpload.detect("text/csv", "성적.csv", Data([1, 0, 2])) == K.other)
        #expect(GradeUpload.detect("text/csv", "빈.csv", Data()) == K.other)
        #expect(GradeUpload.detect("application/vnd.ms-excel", "성적.xls", ole) == K.other)
        #expect(K.xlsx.onDevice && K.csv.onDevice)
        #expect(!(K.image.onDevice || K.pdf.onDevice || K.other.onDevice))
        #expect(K.xlsx.label == "엑셀 파일이에요 · 폰에서 분석해요")
        #expect(K.image.label == "사진이에요 · AI로 분석해요")
        #expect(K.pdf.label == "PDF예요 · AI로 분석해요")
    }

    @Test func sameFileSameCourseSameId() {
        let h = "0123456789abcdef0123456789abcdef"
        #expect(GradeUpload.entryId(42, h, 0, "mid") == "upload:42:0123456789abcdef:mid")
        #expect(GradeUpload.entryId(-3, h, 1, "total") == "upload:-3:0123456789abcdef:s1:total")
        #expect(GradeUpload.entryId(nil, h, 0, "col:문항1") == "upload:x:0123456789abcdef:col:문항1")
        #expect(GradeUpload.entryId(42, h, 0, "mid") != GradeUpload.entryId(7, h, 0, "mid"))
    }

    @Test func reuploadReplacesAndKeepsMyScoreWhenNotFoundThisTime() throws {
        let stats = ScoreStatistics(min: 10, max: 90, mean: 50, count: 8)
        func e(_ id: String, _ my: Double?, _ exact: ExactRank? = nil, _ pts: Double? = nil) -> ScoreStatEntry {
            var s = stats
            s.exact = exact
            return ScoreStatEntry(id, .UPLOAD, 42, "기계공학개론", nil, "중간고사", s, my, pts, 1)
        }
        let old = [e("upload:42:aa:mid", 70, ExactRank(70, 2, 1), 100), e("upload:42:aa:final", nil)]
        let fresh = [e("upload:42:aa:mid", nil), e("upload:42:aa:final", nil), e("upload:42:aa:total", 150)]
        let out = Dictionary(uniqueKeysWithValues: GradeUpload.keepMine(fresh, old).map { ($0.id, $0) })
        let mid = try #require(out["upload:42:aa:mid"])
        #expect(mid.myScore == 70)
        #expect(mid.stats.exact == ExactRank(70, 2, 1))
        #expect(mid.pointsPossible == 100)
        #expect(out["upload:42:aa:final"]?.myScore == nil)
        #expect(out["upload:42:aa:total"]?.myScore == 150)
        // 이번에 찾았으면 새 값이 이긴다.
        #expect(GradeUpload.keepMine([e("upload:42:aa:mid", 80)], old).single?.myScore == 80)
    }

    @Test func prefillNamesCourseAndId() {
        #expect(GradeUpload.prefill("기계공학개론", -2) ==
            "이 파일은 기계공학개론 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘. (과목 ID -2)")
        #expect(!GradeUpload.prefill("물리", nil).contains("과목 ID"))
    }

    @Test func uploadSourceRoundTripsAndOldAppsFallBack() {
        #expect(ScoreSource.parse("upload") == .UPLOAD)
        #expect(ScoreSource.UPLOAD.label == "직접 올린 파일")
        let e = ScoreStatEntry("upload:1:aa:mid", .UPLOAD, 1, "c", nil, "중간고사", ScoreStatistics(mean: 1), nil, nil, 5)
        #expect(ScoreStats.fromJson(ScoreStats.toJson(ScoreStats.State([e], hidden: []))).items == [e])
    }

    /// 직접 올린 표 → 저장 항목: 과목·출처·id가 업로드 규칙을 따르고, 여러 시트에서 내 행을 찾아도 id가 찾기 전과 같다.
    @Test func entriesFromUploadedSheetKeepIdsAcrossResolve() throws {
        func sheet(_ name: String, _ prefix: String) -> GradeSheet.Table {
            GradeSheet.Table(name, [["학번", "중간고사"]] + (1...6).map { ["\(prefix)\($0)", String(40 + $0 * 5)] })
        }
        let tables = [sheet("001반", "2026100"), sheet("002반", "2026200")]
        func ids(_ r: GradeSheet.Result) -> [ScoreStatEntry] {
            GradeUpload.entries(r, courseId: -2, courseName: "기계공학개론", hash: "ab", fileName: "성적.xlsx", assignments: [], nowMs: 1)
        }
        let before = ids(GradeSheet.analyze(tables, GradeSheet.Identity()))
        #expect(before.map(\.id) == ["upload:-2:ab:mid", "upload:-2:ab:s1:mid"])
        #expect(before.allSatisfy { $0.source == .UPLOAD && $0.courseId == -2 && $0.sourceAnnouncementId == nil })
        let found = GradeSheet.analyze(tables, GradeSheet.Identity(["20262003"]))
        #expect(found.match == .FOUND)
        #expect(found.sheetCount == 2)
        let after = try #require(ids(found).single)
        #expect(after.id == "upload:-2:ab:s1:mid")
        #expect(after.myScore == 55)
        #expect(after.title == before[1].title)
    }

    /// 기기 안 읽기(iOS는 파일을 메모리로 받아 바로 표로 만든다).
    @Test func readsCsvAndXlsxOnDeviceAndRefusesTheRest() throws {
        let csv = Data(("학번,이름,중간고사\n" + (1...6).map { "2023-0000\($0),학생\($0),\($0 * 10)" }.joined(separator: "\n")).utf8)
        let r = GradeSheet.analyze(try GradeUpload.tables(csv, kind: .csv, name: "scores.csv"), GradeSheet.Identity(["2023-00004"]))
        #expect(r.match == .FOUND)
        let xlsx = XlsxFixture.workbook([[("A1", "학번"), ("B1", "점수")]])
        #expect(GradeUpload.detect(nil, "scores.xlsx", xlsx) == .xlsx)
        #expect((try GradeUpload.tables(xlsx, kind: .xlsx, name: "scores.xlsx")).count <= 1)
        #expect(throws: EtlException.self) { try GradeUpload.tables(zip, kind: .xlsx, name: "a.xlsx") }
        #expect(throws: EtlException.self) { try GradeUpload.tables(Data(), kind: .pdf, name: "a.pdf") }
        #expect(throws: EtlException.self) { try GradeUpload.tables(Data(count: Int(GradeUpload.MAX_BYTES) + 1), kind: .csv, name: "a.csv") }
    }
}

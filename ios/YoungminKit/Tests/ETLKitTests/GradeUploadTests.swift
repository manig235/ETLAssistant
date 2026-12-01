import Foundation
import Testing
@testable import ETLKit

/// "파일 올려 분석": 종류 알아보기(앞 바이트·이름·형식), 기기 안 읽기, 저장 항목 id(같은 파일은 같은 id).
struct GradeUploadTests {
    private func csvData() -> Data {
        Data(("학번,이름,중간고사\n" + (1...6).map { "2023-0000\($0),학생\($0),\($0 * 10)" }.joined(separator: "\n")).utf8)
    }

    @Test func detectsByContentFirst() {
        let xlsx = XlsxFixture.workbook([[("A1", "학번"), ("B1", "점수")]])
        #expect(GradeUpload.detect(name: "scores.bin", data: xlsx) == .xlsx)
        #expect(GradeUpload.detect(name: "notes.docx", data: ZipWriter.make([("word/document.xml", Data("<w/>".utf8))], deflate: false)) == .other)
        #expect(GradeUpload.detect(name: "a.xlsx", data: Data("not a zip".utf8)) == .other)
        #expect(GradeUpload.detect(name: "x", data: Data("%PDF-1.7\n".utf8)) == .pdf)
        #expect(GradeUpload.detect(name: "x", data: Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A])) == .image)
        #expect(GradeUpload.detect(name: "x", data: Data([0xFF, 0xD8, 0xFF, 0xE0])) == .image)
        #expect(GradeUpload.detect(name: "x", data: Data([0, 0, 0, 0x18] + Array("ftypheic".utf8))) == .image)
        #expect(GradeUpload.detect(name: "IMG_1.HEIC", data: Data([1, 2, 3])) == .image)
        #expect(GradeUpload.detect(name: "photo", data: Data([1, 2, 3]), isImage: true) == .image)
        #expect(GradeUpload.detect(name: "scores.csv", data: csvData()) == .csv)
        #expect(GradeUpload.detect(name: "scores.txt", data: csvData()) == .text)
        #expect(GradeUpload.detect(name: "scores", data: csvData(), isText: true) == .text)
        #expect(GradeUpload.detect(name: "scores.csv", data: Data([0, 1, 2, 0])) == .other)
        #expect(GradeUpload.detect(name: "scores.hwp", data: Data("HWP Document".utf8)) == .other)
    }

    @Test func labelsSayWhereItIsAnalyzed() {
        #expect(GradeUpload.kindLabel(.xlsx) == "엑셀 파일이에요 · 폰에서 분석해요")
        #expect(GradeUpload.kindLabel(.image) == "사진이에요 · AI로 분석해요")
        #expect(GradeUpload.onDevice(.csv) && GradeUpload.onDevice(.text) && GradeUpload.onDevice(.xlsx))
        #expect(!GradeUpload.onDevice(.pdf) && !GradeUpload.onDevice(.image) && !GradeUpload.onDevice(.other))
        #expect(GradeUpload.aiPrompt(courseName: "선형대수") ==
                "이 파일은 선형대수 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘.")
    }

    @Test func readsOnDeviceAndBuildsStableIds() throws {
        let tables = try GradeUpload.tables(csvData(), kind: .csv, name: "scores.csv")
        let r = GradeSheet.analyze(tables, GradeSheet.Identity(["2023-00004"]))
        #expect(r.match == .FOUND)
        let sha = "ABCDEF0123456789deadbeef"
        let e = GradeUpload.entries(r, courseId: 5, courseName: "선형대수", sha256: sha, assignments: [(70, "중간고사", 60)], nowMs: 9)
        let mid = try #require(e.single)
        #expect(mid.id == "upload:5:abcdef012345:mid")
        #expect(mid.source == .UPLOAD)
        #expect(mid.assignmentId == 70)
        #expect(mid.myScore == 40)
        #expect(mid.pointsPossible == 60)
        #expect(mid.sourceAnnouncementId == nil)
        #expect(ScoreStats.rows(e).single?.sourceLabel == "직접 올린 파일")
        #expect(GradeUpload.entryId(courseId: 5, sha256: sha, sheet: 2, key: "total") == "upload:5:abcdef012345:s2:total")
        // 같은 파일을 다시 올리면 같은 id라 저장소에서 바뀐다.
        let store = ScoreStatsStore(InMemoryStore())
        e.forEach(store.upsert)
        GradeUpload.entries(r, courseId: 5, courseName: "선형대수", sha256: sha, assignments: [], nowMs: 10).forEach(store.upsert)
        #expect(store.load().count == 1)
        #expect(store.load().first?.fetchedAt == 10)
        #expect(throws: EtlException.self) { try GradeUpload.tables(Data(), kind: .pdf, name: "a.pdf") }
        #expect(throws: EtlException.self) { try GradeUpload.tables(Data(count: Int(GradeUpload.MAX_BYTES) + 1), kind: .csv, name: "a.csv") }
    }
}

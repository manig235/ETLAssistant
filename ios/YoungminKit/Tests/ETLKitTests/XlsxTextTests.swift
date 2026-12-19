import Foundation
import Testing
@testable import ETLKit

/// xlsx 저장된 셀 값 읽기(Kotlin `XlsxTextTest`의 `sheets` 경로). DTD·외부 경로·잘못된 문자열 참조·너무 큰 부분은 거부한다.
struct XlsxTextTests {
    private let ns = XlsxFixture.ns
    private func sheet(_ body: String) -> String { "<worksheet xmlns=\"\(ns)\"><sheetData>\(body)</sheetData></worksheet>" }

    private func read(_ sheet: String, strings: String = "", target: String = "worksheets/sheet1.xml") throws -> [XlsxText.Sheet] {
        let data = XlsxFixture.parts(sheet: sheet, strings: "<sst xmlns=\"\(ns)\">\(strings)</sst>", target: target, sheetName: "중간고사")
        #expect(XlsxText.hasWorkbook(data))
        return try XlsxText.sheets(data)
    }

    @Test func richSharedStringsInlineStringsAndCellRefs() throws {
        let s = try read(sheet(#"""
            <row r="1"><c r="A1" t="inlineStr"><is><t>이름</t></is></c><c r="C1" t="inlineStr"><is><t>학번</t></is></c><c r="D1" t="inlineStr"><is><t>점수</t></is></c></row>
            <row r="5"><c r="A5" t="s"><v>0</v></c><c r="C5" t="s"><v>1</v></c><c r="D5"><v>87.5</v></c></row>
            """#), strings: "<si><r><t>홍</t></r><r><t>길동</t></r><rPh><t>ホン</t></rPh></si><si><t>2026-00001</t></si>")
        let sh = try #require(s.single)
        #expect(sh.name == "중간고사")
        #expect(sh.rows.map(\.index) == [0, 4])
        #expect(sh.rows[1].cells.map(\.text) == ["홍길동", "2026-00001", "87.5"])
        #expect(sh.rows[1].cells.map(\.col) == [0, 2, 3])
        #expect(sh.rows[1].cells.map(\.ref) == ["A5", "C5", "D5"])
    }

    @Test func formulasOnlyUseCachedValuesAndBooleans() throws {
        let s = try read(sheet(#"<row r="1"><c r="D1"><f>SUM(A1:C1)</f><v>90</v></c><c r="E1" t="b"><v>1</v></c><c r="F1"><v></v></c></row>"#))
        let cells = try #require(s.single?.rows.single?.cells)
        #expect(cells.map(\.text) == ["90", "TRUE"])
        #expect(cells.map(\.formula) == [true, false])
    }

    @Test func columnLettersAndPaths() {
        #expect(XlsxText.column("A1") == 0)
        #expect(XlsxText.column("AB12") == 27)
        #expect(XlsxText.column("") == nil)
        #expect(XlsxText.column("1A") == nil)
        #expect(XlsxText.resolve("worksheets/sheet1.xml") == "xl/worksheets/sheet1.xml")
        #expect(XlsxText.resolve("/xl/worksheets/sheet2.xml") == "xl/worksheets/sheet2.xml")
        #expect(XlsxText.resolve("../../secret.xml") == nil)
        #expect(XlsxText.resolve("https://other.example/sheet.xml") == nil)
        #expect(XlsxText.resolve("../docProps/app.xml") == nil)
    }

    @Test func rejectsDtdExternalPathsAndInvalidStringIndices() {
        #expect(throws: EtlException.self) {
            try read(#"<!DOCTYPE worksheet [<!ENTITY x SYSTEM "file:///etc/passwd">]>"# + sheet(#"<row><c t="inlineStr"><is><t>&x;</t></is></c></row>"#))
        }
        #expect(throws: EtlException.self) { try read(sheet(""), target: "../../secret.xml") }
        #expect(throws: EtlException.self) { try read(sheet(""), target: "https://other.example/sheet.xml") }
        #expect(throws: EtlException.self) { try read(sheet(#"<row><c t="s"><v>99</v></c></row>"#)) }
        #expect(throws: EtlException.self) { try read(sheet(#"<row><c t="inlineStr"><is><t>"# + String(repeating: "x", count: 9 << 20) + "</t></is></c></row>")) }
        #expect(throws: EtlException.self) { try XlsxText.sheets(Data("not a zip".utf8)) }
        #expect(!XlsxText.hasWorkbook(Data("PK\u{3}\u{4}".utf8)))
    }

    @Test func hiddenSheetsAreSkipped() throws {
        let wb = #"<workbook xmlns="\#(ns)" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="숨김" sheetId="1" state="hidden" r:id="rId5"/></sheets></workbook>"#
        let rels = #"<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>"#
        let data = ZipWriter.make([("xl/workbook.xml", Data(wb.utf8)), ("xl/_rels/workbook.xml.rels", Data(rels.utf8)),
                                   ("xl/worksheets/sheet1.xml", Data(sheet(#"<row r="1"><c r="A1"><v>1</v></c></row>"#).utf8))], deflate: false)
        #expect(try XlsxText.sheets(data).isEmpty)
    }
}

import Foundation
import Testing
@testable import ETLKit

/// 성적 파일 읽기(Kotlin `GradeSheetTest`). 모두 테스트에서 만든 가짜 데이터다(실제 성적 파일 아님).
struct GradeSheetTests {
    private let header = ["번호", "학번", "이름", "중간고사(/100)", "기말고사", "합계", "순위"]
    private func row(_ no: Int, _ id: String, _ name: String, _ mid: String, _ fin: String, _ total: String, _ rank: String) -> [String] {
        [String(no), id, name, mid, fin, total, rank]
    }

    private func table() -> GradeSheet.Table {
        GradeSheet.Table("성적", [
            ["2026-2 선형대수 성적"],
            header,
            row(1, "2023-1****", "김*수", "80", "70", "150", "3"),
            row(2, "2023-2****", "이*희", "90", "95", "185", "1"),
            row(3, "2024-1****", "박*준", "결시", "60", "60", "8"),
            row(4, "2023-1****", "최*아", "55", "65", "120", "6"),
            row(5, "2022-3****", "정*호", "70", "", "70", "7"),
            row(6, "2025-1****", "한*리", "85", "88", "173", "2"),
            row(7, "2024-3****", "오*민", "60", "72", "132", "5"),
            row(8, "2023-4****", "윤*서", "75", "68", "143", "4"),
            ["", "평균", "", "73.6", "74", "", ""],
        ])
    }

    @Test func findsHeaderAndScoreColumnsAndSkipsIdsRanksSummaries() throws {
        let r = GradeSheet.analyze([table()], GradeSheet.Identity())
        #expect(r.confident)
        #expect(r.match == .NO_IDENTITY)
        var cols: [String: GradeSheet.Column] = [:]
        for c in r.columns { cols[c.key] = c }
        #expect(Set(cols.keys) == ["mid", "final", "total"])
        let mid = try #require(cols["mid"])
        #expect(mid.points == 100)
        // 결시·빈칸은 빼고 7명. 요약 행(평균)은 들어가지 않는다.
        #expect(mid.stats.count == 7)
        #expect(mid.stats.min == 55)
        #expect(mid.stats.max == 90)
        #expect(mid.stats.median == 75)
        #expect(mid.stats.q1 == 65) // QUARTILE.INC
        #expect(mid.stats.q3 == 82.5)
        #expect(cols["final"]?.stats.count == 7)
        #expect(cols["total"]?.stats.count == 8)
        #expect(mid.stats.exact == nil)
    }

    @Test func maskedIdMatchesOnlyWhenUniqueAndNameBreaksTies() throws {
        // 2023-2****로 시작하는 사람은 한 명뿐.
        let one = GradeSheet.analyze([table()], GradeSheet.Identity(["2023-21234"]))
        #expect(one.match == .FOUND)
        let total = try #require(one.columns.first { $0.key == "total" })
        #expect(total.stats.exact == ExactRank(185, 0, 1))
        #expect(ScoreStats.position(total.stats, 185)?.label == "8명 중 1등 · 상위 13%")
        #expect(one.sheets.single?.mine == ["mid": 90, "final": 95, "total": 185])

        // 2023-1****는 둘(김*수, 최*아): 이름이 없으면 후보 둘, 식별 칸만 보인다.
        let two = GradeSheet.analyze([table()], GradeSheet.Identity(["2023-15555"]))
        #expect(two.match == .AMBIGUOUS)
        #expect(two.candidates.map(\.display) == ["2023-1**** · 김*수", "2023-1**** · 최*아"])
        #expect(two.columns.allSatisfy { $0.stats.exact == nil })
        #expect(!two.candidates.contains { $0.display.contains("80") || $0.display.contains("150") })
        // 이름이 있으면 하나로 좁혀진다.
        let named = GradeSheet.analyze([table()], GradeSheet.Identity(["2023-15555"], "최지아"))
        #expect(named.match == .FOUND)
        #expect(named.sheets.single?.mine["mid"] == 55)
        // 고르기: 후보 행을 고르면 그 행으로 붙는다.
        let chosen = GradeSheet.choose([table()], two.candidates[0])
        #expect(chosen.sheets.single?.mine["total"] == 150)
        let chosenTotal = try #require(chosen.columns.first { $0.key == "total" })
        #expect(ScoreStats.position(chosenTotal.stats, 150)?.label == "8명 중 3등 · 상위 38%")
    }

    @Test func notFoundKeepsDistributionOnly() {
        let r = GradeSheet.analyze([table()], GradeSheet.Identity(["2019-99999"]))
        #expect(r.confident)
        #expect(r.match == .NOT_FOUND)
        #expect(r.sheets.single?.mine.isEmpty == true)
    }

    @Test func tiesSayJointRank() throws {
        let t = GradeSheet.Table("s", [["학번", "점수"], ["20231", "50"], ["20232", "70"], ["20233", "70"], ["20234", "90"], ["20235", "30"]])
        let r = GradeSheet.analyze([t], GradeSheet.Identity(["20233"]))
        let c = try #require(r.columns.single)
        #expect(c.key == "total")
        #expect(ScoreStats.position(c.stats, 70)?.label == "5명 중 공동 2등 · 상위 40%")
        // 내 점수를 직접 고치면 정확한 등수 대신 어림으로 돌아간다.
        #expect(ScoreStats.position(c.stats, 71)?.kind != .EXACT)
    }

    @Test func rejectsAmbiguousFiles() {
        // 인원이 너무 적다.
        let few = GradeSheet.Table("s", [["학번", "점수"], ["1111", "1"], ["2222", "2"]])
        #expect(!GradeSheet.analyze([few], GradeSheet.Identity()).confident)
        // 숫자가 아닌 값이 많다.
        let text = GradeSheet.Table("s", [["학번", "점수"]] + (1...8).map { ["2023\($0)", $0 % 2 == 0 ? "A+" : "B0"] })
        #expect(!GradeSheet.analyze([text], GradeSheet.Identity()).confident)
        // 제목 행이 없다.
        let noHeader = GradeSheet.Table("s", (1...8).map { ["2023\($0)", "\($0)"] })
        #expect(!GradeSheet.analyze([noHeader], GradeSheet.Identity()).confident)
        // 이름 없는 문항 열이 너무 많다.
        let items = GradeSheet.Table("s", [["학번"] + (1...12).map { "\($0)번 점수" }] + (1...8).map { r in ["2023\(r)"] + (1...12).map { _ in "\(r)" } })
        #expect(!GradeSheet.analyze([items], GradeSheet.Identity()).confident)
    }

    @Test func csvWithQuotesAndBom() throws {
        let text = "학번,이름,\"총점 (/50)\"\r\n" + (1...6).map { "2023-0000\($0),\"학생\($0)\",\($0 * 7)" }.joined(separator: "\r\n") + "\r\n"
        let utf = GradeSheet.csv(Data(("\u{FEFF}" + text).utf8))
        let r = GradeSheet.analyze([utf], GradeSheet.Identity(["2023-00003"]))
        #expect(r.match == .FOUND)
        let c = try #require(r.columns.single)
        #expect(c.points == 50)
        #expect(r.sheets.single?.mine["total"] == 21)
        #expect(utf.rows.first == ["학번", "이름", "총점 (/50)"])
        // 따옴표 안의 쉼표·줄바꿈, 두 겹 따옴표.
        let quoted = GradeSheet.csv(Data("a,\"b,c\",\"d\"\"e\"\n\"x\ny\",2\n".utf8))
        #expect(quoted.rows == [["a", "b,c", "d\"e"], ["x\ny", "2"]])
        // 탭으로 나눈 글도 읽는다.
        #expect(GradeSheet.csv(Data("학번\t점수\n1\t2\n".utf8)).rows == [["학번", "점수"], ["1", "2"]])
    }

    #if canImport(Darwin)
    @Test func csvInKoreanExcelEncoding() throws {
        let text = "학번,이름,\"총점 (/50)\"\r\n" + (1...6).map { "2023-0000\($0),\"학생\($0)\",\($0 * 7)" }.joined(separator: "\r\n") + "\r\n"
        let utf = GradeSheet.csv(Data(text.utf8))
        let enc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.dosKorean.rawValue)))
        let cp949 = try #require(text.data(using: enc))
        #expect(GradeSheet.csv(cp949).rows == utf.rows)
    }
    #endif

    @Test func xlsxCellsKeepColumnsAcrossBlankCells() throws {
        let data = XlsxFixture.workbook([
            [("A1", "학번"), ("B1", "이름"), ("D1", "Midterm")],
            [("A2", "20230001"), ("B2", "가"), ("D2", "10")],
            [("A3", "20230002"), ("B3", "나"), ("D3", "20")],
            [("A4", "20230003"), ("B4", "다"), ("D4", "30")],
            [("A5", "20230004"), ("B5", "라"), ("D5", "40")],
            [("A6", "20230005"), ("B6", "마"), ("D6", "50")],
        ])
        let sheets = try XlsxText.sheets(data)
        #expect(sheets.single?.rows.first?.cells.count == 3)
        #expect(sheets.single?.rows.first?.cells[2].col == 3)
        let r = GradeSheet.analyze(GradeSheet.fromXlsx(sheets), GradeSheet.Identity(["20230004"]))
        #expect(r.match == .FOUND)
        let c = try #require(r.columns.single)
        #expect(c.key == "mid")
        #expect(ScoreStats.position(c.stats, 40)?.label == "5명 중 2등 · 상위 40%")
    }

    @Test func idAndNameMatching() {
        #expect(GradeSheet.idMatches("2023-1****", "2023-12345"))
        #expect(GradeSheet.idMatches("2023-12345", "202312345"))
        #expect(!GradeSheet.idMatches("2023-1****", "2023-22345"))
        #expect(!GradeSheet.idMatches("****-*****", "2023-12345")) // 보이는 숫자가 너무 적다
        #expect(!GradeSheet.idMatches("2023-1***", "2023-12345")) // 길이가 다르다
        #expect(GradeSheet.idMatches("12345", "2023-12345")) // "학번 뒷자리" 열
        #expect(!GradeSheet.idMatches("12346", "2023-12345"))
        #expect(!GradeSheet.idMatches("2345", "2023-12345")) // 끝 4자리만으로는 우연히 겹칠 수 있다
        #expect(!GradeSheet.idMatches("20231", "2023-12345")) // 앞자리는 끝자리가 아니다
        #expect(GradeSheet.nameMatches("홍*동", "홍길동"))
        #expect(GradeSheet.nameMatches("홍 길 동", "홍길동"))
        #expect(!GradeSheet.nameMatches("**동", "홍길동"))
        #expect(!GradeSheet.nameMatches("홍*", "홍길동"))
    }

    @Test func storedExactRankRoundTrips() throws {
        let s = ScoreStatistics(min: 1, max: 9, count: 9, exact: ExactRank(5, 4, 1))
        let e = ScoreStatEntry("xlsx:1:ann2:3:mid", .FILE, 1, "과목", nil, "중간고사", s, 5, nil, 0)
        let back = try #require(ScoreStats.fromJson(ScoreStats.toJson(ScoreStats.State([e]))).items.single)
        #expect(back == e)
        #expect(ScoreStats.position(back.stats, 5)?.label == "9명 중 5등 · 상위 56%")
    }

    @Test func onlyRepeatableFailuresAreRetried() {
        #expect(GradeFiles.permanentFailure(EtlException("성적 파일이 너무 커요", kind: "too-big")))
        #expect(GradeFiles.permanentFailure(EtlException("성적 파일 형식이 아니에요", kind: "format")))
        // 연결·시간 초과·HTTP·권한·잠금·찾지 못함(종류 없음)·인증·그 밖의 오류는 다음 확인 때 다시 시도한다.
        for kind in ["network", "timeout", "http-404", "http-429", "http-503", "forbidden", "error", "parse", "board-launch"] {
            #expect(!GradeFiles.permanentFailure(EtlException("실패", kind: kind)), "\(kind)")
        }
        #expect(!GradeFiles.permanentFailure(EtlAuthException("토큰")))
        #expect(!GradeFiles.permanentFailure(CocoaError(.fileReadUnknown)))
    }

    @Test func gradeFileRefsAndKeys() {
        let canvas = JSONArray([
            JSONObject().put("id", 7).put("display_name", "중간고사 성적.xlsx").put("size", 1234).put("updated_at", "2026-11-28T01:00:00Z"),
            JSONObject().put("id", 8).put("display_name", "해설.pdf"),
            JSONObject().put("id", 9).put("filename", "scores.CSV").put("locked_for_user", true),
            JSONObject().put("id", 10).put("filename", "scores.csv"),
        ])
        let refs = GradeFiles.fromCanvas(canvas)
        #expect(refs.map(\.fileId) == [7, 10])
        #expect(refs[0].size == 1234 && refs[0].updatedAt == "2026-11-28T01:00:00Z")
        let board = GradeFiles.fromBoard(JSONArray([JSONObject().put("name", "결과.xlsx").put("file_id", 3).put("size", 9),
                                                    JSONObject().put("name", "결과.xlsx").put("file_id", JSONObject.NULL)]))
        #expect(board.map(\.fileId) == [3])
        let ann = GradeFileSource(5, "c", "ann", 99, nil, "t")
        let brd = GradeFileSource(5, "c", "board", 10, 3, "t")
        #expect(GradeFiles.pendingKey(ann, refs[0]) == "5:ann99:7")
        #expect(GradeFiles.processedKey(brd, board[0]) == "5:board3-10:3:9")
        #expect(GradeFiles.entryId(ann, refs[0], 0, "mid") == "xlsx:5:ann99:7:mid")
        #expect(GradeFiles.entryId(ann, refs[0], 2, "mid") == "xlsx:5:ann99:7:s2:mid")
        #expect(GradeFiles.looksLikeGrades("중간고사 결과", nil))
        #expect(!GradeFiles.looksLikeGrades("수업 안내", "다음 주 휴강"))
    }

    @Test func entriesAttachMatchingAssignmentAndPendingRoundTrip() throws {
        let r = GradeSheet.analyze([table()], GradeSheet.Identity(["2023-21234"]))
        let src = GradeFileSource(5, "선형대수", "ann", 99, nil, "중간고사 성적")
        let f = GradeFileRef(7, "성적.xlsx", 100, nil)
        let entries = GradeFiles.entries(r, src, f, [(70, "Midterm", 100), (71, "기말고사", 50)], 1000)
        let mid = try #require(entries.first { $0.id.hasSuffix(":mid") })
        #expect(mid.assignmentId == 70)
        #expect(mid.myScore == 90)
        #expect(mid.source == .FILE)
        #expect(mid.sourceAnnouncementId == 99)
        // 열의 배점을 모르면 과제 배점을 쓴다.
        #expect(entries.first { $0.id.hasSuffix(":final") }?.assignmentId == 71)
        #expect(entries.first { $0.id.hasSuffix(":final") }?.pointsPossible == 50)
        // 배점이 다르면 과제와 합치지 않는다.
        #expect(GradeFiles.entries(r, src, f, [(70, "Midterm", 50)], 1000).first { $0.id.hasSuffix(":mid") }?.assignmentId == nil)
        #expect(GradeFiles.entries(GradeSheet.Result(confident: false), src, f, [], 0).isEmpty)
        let p = GradeFilePending("5:ann99:7", src, f, ["mid", "total"], 1000)
        #expect(GradeFiles.pendingFromJson(GradeFiles.pendingToJson([p])) == [p])
        #expect(GradeFiles.prune([p], 1000 + 31 * 86_400_000).isEmpty)
        #expect(GradeFiles.pendingFromJson("oops").isEmpty)
    }
}

/// 테스트용 작은 xlsx(저장 방식 ZIP, 공유 문자열).
enum XlsxFixture {
    static let ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

    static func esc(_ s: String) -> String { s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;") }

    static func workbook(_ rows: [[(String, String)]]) -> Data {
        var strings: [String] = []
        for r in rows { for (_, v) in r where Double(v) == nil && !strings.contains(v) { strings.append(v) } }
        var sheet = #"<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="\#(ns)"><sheetData>"#
        for (i, r) in rows.enumerated() {
            sheet += "<row r=\"\(i + 1)\">"
            for (ref, v) in r {
                if Double(v) != nil { sheet += "<c r=\"\(ref)\"><v>\(v)</v></c>" } else { sheet += "<c r=\"\(ref)\" t=\"s\"><v>\(strings.firstIndex(of: v)!)</v></c>" }
            }
            sheet += "</row>"
        }
        sheet += "</sheetData></worksheet>"
        let sst = #"<?xml version="1.0" encoding="UTF-8"?><sst xmlns="\#(ns)">"# + strings.map { "<si><t>\(esc($0))</t></si>" }.joined() + "</sst>"
        return parts(sheet: sheet, strings: sst)
    }

    static func parts(sheet: String, strings: String? = nil, target: String = "worksheets/sheet1.xml", sheetName: String = "성적") -> Data {
        var entries: [(name: String, data: Data)] = [
            ("xl/workbook.xml", Data(#"<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="\#(ns)" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="\#(sheetName)" sheetId="1" r:id="rId5"/></sheets></workbook>"#.utf8)),
            ("xl/_rels/workbook.xml.rels", Data(#"<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="\#(target)"/></Relationships>"#.utf8)),
            ("xl/worksheets/sheet1.xml", Data(sheet.utf8)),
        ]
        if let strings { entries.append(("xl/sharedStrings.xml", Data(strings.utf8))) }
        return ZipWriter.make(entries, deflate: false)
    }
}

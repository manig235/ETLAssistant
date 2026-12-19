import Foundation

/*
 * 성적 파일(엑셀 xlsx·CSV) 읽기(Kotlin `etl/GradeSheet.kt`). 교수가 학생별 점수를 파일로 올린 성적 공지·게시판 글의 첨부나
 * 사용자가 직접 올린 파일을 기기 안에서 AI 없이 읽는다. 순수 로직.
 *
 * - 제목 행을 찾고, 점수 열(숫자 칸이 대부분인 열 중 학번·이름·순위·번호 같은 열이 아닌 것)을 고른다.
 * - 열마다 인원·최저·Q1·중앙값·Q3·최고·평균·표준편차를 센다. 빈칸·결시 표시는 뺀다.
 * - 내 행은 학번(가려진 학번은 보이는 자리만)·이름으로 찾고, 후보가 정확히 하나일 때만 내 행으로 본다.
 * - 애매하면(점수 열을 못 고름, 인원이 [MIN_COUNT] 미만, 숫자가 아닌 값이 많음, 점수 열이 너무 많음) 아무것도 만들지 않는다.
 *
 * 다른 학생의 점수·학번은 이 타입 밖으로 내보내지 않는다. 결과는 집계([ScoreStatistics])와 내 점수·등수,
 * 그리고 후보가 여럿일 때 고르기용 식별 칸(파일에 적힌 가려진 학번·이름 칸 그대로)뿐이다.
 */
public enum GradeSheet {
    public static let MIN_COUNT = 5
    public static let MAX_COLUMNS = 8
    public static let MAX_ROWS = 5000
    private static let EPS = 1e-9
    private static let HEADER_SCAN = 20

    /// 시트 하나를 행·열 문자열 격자로(빈 칸은 ""). xlsx는 [fromXlsx], CSV는 [csv].
    public struct Table: Hashable, Sendable {
        public var name: String
        public var rows: [[String]]
        public init(_ name: String, _ rows: [[String]]) {
            self.name = name
            self.rows = rows
        }
    }

    /// 내 신원. [ids]는 eTL `sis_user_id`·`login_id`, 사용자가 넣은 학번. [name]은 eTL 이름(선택).
    public struct Identity: Hashable, Sendable {
        public var ids: [String]
        public var name: String?
        public init(_ ids: [String] = [], _ name: String? = nil) {
            self.ids = ids
            self.name = name
        }
        public var isEmpty: Bool { !ids.contains { GradeSheet.normalizeId($0).count >= 4 } && (name ?? "").kIsBlank }
    }

    /// 점수 열 하나의 집계. [key]는 [ScoreStatsParser.examKey]와 같은 체계(mid/final/quizN…, 합계는 total, 그 밖은 col:제목).
    public struct Column: Hashable, Sendable {
        public var header: String
        public var key: String
        public var label: String
        public var points: Double?
        public var stats: ScoreStatistics
    }

    /// 후보 행 고르기용 식별 칸(가려진 학번·이름 칸 그대로). 점수는 담지 않는다. [row]는 시트 안 행 위치.
    public struct Candidate: Hashable, Sendable {
        public var sheet: Int
        public var row: Int
        public var display: String
        public init(_ sheet: Int, _ row: Int, _ display: String) {
            self.sheet = sheet
            self.row = row
            self.display = display
        }
    }

    public enum MatchKind: String, Hashable, Sendable { case FOUND, NOT_FOUND, AMBIGUOUS, NO_IDENTITY }

    /// 한 파일의 결과. [sheets]는 시트별 점수 열 집계(내 점수·등수가 있으면 [SheetResult.mine]에), [match]는 내 행 찾기 결과.
    /// [confident]가 false면 저장하지 않는다([reason]은 디버그 로그용, 개인 정보 없음).
    public struct Result: Hashable, Sendable {
        public var confident: Bool
        public var sheets: [SheetResult] = []
        public var match: MatchKind = .NO_IDENTITY
        public var candidates: [Candidate] = []
        public var reason: String?
        /// 학번·이름 열이 있어 내 행을 찾아볼 수 있는 파일인가(없으면 물어봐도 소용없다).
        public var identifiable = false
        /// 점수 표로 읽힌 시트 수(내 행을 찾으면 [sheets]는 내 시트 하나뿐이라 따로 둔다). nil이면 [sheets] 수.
        public var parsedSheets: Int?

        public var columns: [Column] { sheets.flatMap(\.columns) }
        /// 파일에서 점수 표로 읽힌 시트 수. 저장 id가 내 행 찾기 전후로 같도록 이것으로 시트 이름을 붙일지 정한다(Android `sheetCount`).
        public var sheetCount: Int { parsedSheets ?? sheets.count }
    }

    /// [mine]: 열 key → 내 점수(내 행이 이 시트에 있을 때만).
    public struct SheetResult: Hashable, Sendable {
        public var index: Int
        public var name: String
        public var columns: [Column]
        public var mine: [String: Double] = [:]
    }

    // ---- 입력 ------------------------------------------------------------------------------

    public static func fromXlsx(_ sheets: [XlsxText.Sheet]) -> [Table] {
        sheets.map { s in
            let width = (s.rows.flatMap { r in r.cells.map(\.col) }.max() ?? -1) + 1
            let cap = Swift.min(width, 200)
            return Table(s.name, s.rows.prefix(MAX_ROWS).map { r in
                var line = [String](repeating: "", count: Swift.max(0, cap))
                for c in r.cells where c.col >= 0 && c.col < line.count { line[c.col] = c.text.kTrim }
                return line
            })
        }
    }

    /// CSV 바이트 → 표 하나. UTF-8(BOM 포함)을 먼저, 안 되면 한국어 엑셀 기본(CP949/EUC-KR). 따옴표·쉼표·줄바꿈을 처리한다.
    public static func csv(_ bytes: Data, name: String = "CSV") -> Table {
        var text = decode(bytes)
        if text.unicodeScalars.first == "\u{FEFF}" { text.unicodeScalars.removeFirst() }
        let head = text.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline).prefix(5)
        let tabs = head.reduce(0) { $0 + $1.filter { $0 == "\t" }.count }
        let commas = head.reduce(0) { $0 + $1.filter { $0 == "," }.count }
        let sep: Unicode.Scalar = tabs > commas ? "\t" : ","
        var rows: [[String]] = []
        var row: [String] = []
        var cell = String.UnicodeScalarView()
        var quoted = false
        let scalars = Array(text.unicodeScalars)
        var i = 0
        func flushCell() {
            row.append(String(cell).kTrim)
            cell = String.UnicodeScalarView()
        }
        while i < scalars.count && rows.count < MAX_ROWS {
            let ch = scalars[i]
            if quoted {
                if ch == "\"" {
                    if i + 1 < scalars.count && scalars[i + 1] == "\"" { cell.append("\""); i += 1 } else { quoted = false }
                } else {
                    cell.append(ch)
                }
            } else if ch == "\"" {
                quoted = true
            } else if ch == sep {
                flushCell()
            } else if ch == "\r" {
                // 건너뜀
            } else if ch == "\n" {
                flushCell()
                rows.append(row)
                row = []
            } else {
                cell.append(ch)
            }
            i += 1
        }
        if !cell.isEmpty || !row.isEmpty {
            flushCell()
            rows.append(row)
        }
        return Table(name, rows.filter { r in r.contains { !$0.kIsBlank } })
    }

    private static func decode(_ bytes: Data) -> String {
        if let s = String(data: bytes, encoding: .utf8) { return s }
        #if canImport(Darwin)
        for cf in [CFStringEncodings.dosKorean, CFStringEncodings.EUC_KR] {
            let enc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(cf.rawValue)))
            if let s = String(data: bytes, encoding: enc) { return s }
        }
        #endif
        return String(data: bytes, encoding: .isoLatin1) ?? String(decoding: bytes, as: UTF8.self)
    }

    // ---- 해석 ------------------------------------------------------------------------------

    private static let ID_HEADER = KRegex(#"학번|student\s*(?:id|no|number)|\bsid\b|^id$|^\s*학\s*번"#, .ignoreCase)
    private static let NAME_HEADER = KRegex(#"^(?:이름|성명|name|student\s*name|학생\s*이름|성\s*명)$"#, .ignoreCase)
    private static let SKIP_HEADER = KRegex(
        #"순위|등수|석차|백분위|percentile|\brank|번호|^no\.?$|^#$|연번|순번|학년|분반|section|전화|학과|전공|소속|학점|등급|\bgpa\b|letter|비고|note|comment|코멘트|결시|출석|attendance|email|메일|이메일"#,
        .ignoreCase)
    private static let TOTAL_HEADER = KRegex(#"합계|총점|총\s*합|^total|total\s*score|^sum$|최종\s*점수|final\s*score|환산\s*점수|^점수$|^score$"#, .ignoreCase)
    private static let SCORE_WORD = KRegex(#"점수|score|합계|총점|total|중간|기말|퀴즈|quiz|midterm|final|exam|시험|과제|hw|homework|assignment|lab|실습|project|프로젝트|report|레포트|보고서"#, .ignoreCase)
    private static let ABSENT = KRegex(#"^(?:결시|결석|미응시|미제출|불참|absent|abs|n/?a|na|-+|—|–|x|ㅡ|미채점|없음|0?\s*\(결시\))$"#, .ignoreCase)
    private static let SUMMARY_ROW = KRegex(#"^(?:평균|최고|최저|최대|최소|표준\s*편차|중앙값|합계|인원|average|avg|mean|max|min|maximum|minimum|std\.?|stdev|median|total|count)\b"#, .ignoreCase)
    private static let POINTS: [KRegex] = [KRegex(#"/\s*(\d+(?:\.\d+)?)\s*(?:점)?\s*\)?\s*$"#), KRegex(#"\(\s*(\d+(?:\.\d+)?)\s*점\s*(?:만점)?\s*\)"#),
                                            KRegex(#"(\d+(?:\.\d+)?)\s*점\s*만점"#), KRegex(#"out\s+of\s+(\d+(?:\.\d+)?)"#, .ignoreCase)]
    private static let NUMBER = KRegex(#"^[+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?\s*(?:점)?$"#)
    private static let WS = KRegex(#"\s+"#)
    private static let LABEL_TAIL = KRegex(#"\s*[(/].*$"#)
    private static let MASK: Set<Character> = ["*", "●", "○", "■", "□", "#", "?", "x", "X", "×", "_"]

    private static func isDigit(_ c: Character) -> Bool { c.isASCII && c.isNumber }

    static func normalizeId(_ s: String) -> String { String(s.filter { isDigit($0) || MASK.contains($0) }) }

    private static func number(_ s: String) -> Double? {
        let t = s.kTrim
        guard NUMBER.matches(t) else { return nil }
        var x = t.replacingOccurrences(of: ",", with: "")
        if x.hasSuffix("점") { x.removeLast() }
        guard let d = Double(x.kTrim), d.isFinite else { return nil }
        return d
    }

    /// 파일 전체를 읽는다. [me]가 비어 있으면 분포만(내 행 찾기 없이) 만든다.
    public static func analyze(_ tables: [Table], _ me: Identity) -> Result {
        let parsed = tables.prefix(20).enumerated().compactMap { sheet($0.offset, $0.element) }
        if parsed.isEmpty || parsed.allSatisfy({ $0.columns.isEmpty }) { return Result(confident: false, reason: "no-score-columns") }

        // 내 행: 모든 시트에서 후보를 모은다. 정확히 하나일 때만 내 행.
        let identifiable = parsed.contains { $0.idCol != nil || $0.nameCol != nil }
        if me.isEmpty { return Result(confident: true, sheets: parsed.map { $0.result(nil) }, match: .NO_IDENTITY, identifiable: identifiable) }
        let hits = parsed.flatMap { p in p.find(me).map { (p, $0) } }
        if hits.count == 1 {
            // 분반별 시트라면 내가 있는 시트만 저장한다.
            return Result(confident: true, sheets: [hits[0].0.result(hits[0].1)], match: .FOUND, identifiable: true, parsedSheets: parsed.count)
        }
        if hits.isEmpty {
            return Result(confident: true, sheets: parsed.map { $0.result(nil) }, match: identifiable ? .NOT_FOUND : .NO_IDENTITY, identifiable: identifiable)
        }
        return Result(confident: true, sheets: parsed.map { $0.result(nil) }, match: .AMBIGUOUS,
                      candidates: hits.prefix(20).map { Candidate($0.0.index, $0.1, $0.0.display($0.1)) }, identifiable: true)
    }

    /// 사용자가 후보 중 하나([candidate])를 골랐을 때: 그 행의 점수로 내 점수·등수를 붙인다.
    public static func choose(_ tables: [Table], _ candidate: Candidate) -> Result {
        let parsed = tables.prefix(20).enumerated().compactMap { sheet($0.offset, $0.element) }
        guard let sheet = parsed.first(where: { $0.index == candidate.sheet }) else { return Result(confident: false, reason: "sheet-missing") }
        if !sheet.dataRows.contains(candidate.row) { return Result(confident: false, reason: "row-missing") }
        return Result(confident: true, sheets: [sheet.result(candidate.row)], match: .FOUND, identifiable: true, parsedSheets: parsed.count)
    }

    private struct Parsed {
        let index: Int
        let name: String
        let rows: [[String]]
        let dataRows: [Int]
        let idCol: Int?
        let nameCol: Int?
        let columns: [(Int, Column)]

        func cell(_ r: Int, _ c: Int?) -> String {
            guard let c, c >= 0, c < rows[r].count else { return "" }
            return rows[r][c]
        }

        func find(_ me: Identity) -> [Int] {
            var ids: [String] = []
            for x in me.ids.map(GradeSheet.normalizeId) where x.filter(GradeSheet.isDigit).count >= 4 && !ids.contains(x) { ids.append(x) }
            let compact = (me.name ?? "").filter { !$0.isWhitespace }
            let name: String? = compact.count >= 2 ? String(compact) : nil
            var cands = dataRows
            var used = false
            if let idCol, !ids.isEmpty {
                cands = cands.filter { r in ids.contains { GradeSheet.idMatches(cell(r, idCol), $0) } }
                used = true
            }
            if let nameCol, let name, cands.count > 1 || !used {
                let byName = cands.filter { GradeSheet.nameMatches(cell($0, nameCol), name) }
                if !used || !byName.isEmpty { cands = byName }
                used = true
            }
            return used ? cands : []
        }

        func display(_ r: Int) -> String {
            let parts = [cell(r, idCol), cell(r, nameCol)].filter { !$0.kIsBlank }
            return parts.isEmpty ? "\(r + 1)번째 줄" : parts.joined(separator: " · ")
        }

        func result(_ myRow: Int?) -> SheetResult {
            var mine: [String: Double] = [:]
            let cols = columns.map { (c, col) -> Column in
                guard let myRow, let my = GradeSheet.number(cell(myRow, c)) else { return col }
                mine[col.key] = my
                let values = dataRows.compactMap { GradeSheet.number(cell($0, c)) }
                let above = values.filter { $0 > my + GradeSheet.EPS }.count
                let ties = values.filter { abs($0 - my) <= GradeSheet.EPS }.count
                var out = col
                out.stats.exact = ExactRank(my, above, ties)
                return out
            }
            return SheetResult(index: index, name: name, columns: cols, mine: mine)
        }
    }

    private static func sheet(_ index: Int, _ t: Table) -> Parsed? {
        let rows = t.rows
        if rows.count < 2 { return nil }
        guard let headerRow = (0..<Swift.min(HEADER_SCAN, rows.count)).first(where: { isHeader(rows[$0]) }) else { return nil }
        let header = rows[headerRow]
        let width = rows.map(\.count).max() ?? 0
        let idCol = header.firstIndex { ID_HEADER.containsMatchIn($0) }
        let nameCol = header.firstIndex { NAME_HEADER.matches($0.kTrim) }
        func at(_ row: [String], _ c: Int?) -> String { (c.map { $0 < row.count ? row[$0] : "" }) ?? "" }
        let data = ((headerRow + 1)..<rows.count).filter { r in
            let row = rows[r]
            let first = row.first { !$0.kIsBlank } ?? ""
            let summary = SUMMARY_ROW.containsMatchIn(first) && (idCol == nil || at(row, idCol).filter(isDigit).count < 4)
            return row.contains { !$0.kIsBlank } && !summary
        }
        if data.count < MIN_COUNT { return nil }
        var columns: [(Int, Column)] = []
        var used = Set<String>()
        for c in 0..<width {
            if c == idCol || c == nameCol { continue }
            let h = WS.replace(c < header.count ? header[c] : "", " ").kTrim
            if h.isEmpty || SKIP_HEADER.containsMatchIn(h) { continue }
            let cells = data.map { at(rows[$0], c).kTrim }.filter { !$0.isEmpty }
            let values = cells.compactMap(number)
            let other = cells.filter { number($0) == nil && !ABSENT.matches($0) }.count
            if values.count < MIN_COUNT || Double(other) > Double(cells.count) * 0.1 { continue }
            // 학번처럼 보이는 열(8자리 이상 정수)은 점수가 아니다.
            if values.filter({ $0 >= 1e7 }).count > values.count / 2 { continue }
            if values.contains(where: { $0 < 0 }) { continue }
            let keyLabel = ScoreStatsParser.examKey(h)
            let key = keyLabel?.first ?? (TOTAL_HEADER.containsMatchIn(h) ? "total" : "col:" + h.lowercased().kTake(30))
            if !used.insert(key).inserted { continue }
            let bare = LABEL_TAIL.replace(h, "").kTrim
            let label = keyLabel?.second ?? (bare.isEmpty ? h : bare).kTake(30)
            let points = POINTS.lazy.compactMap { $0.find(h).flatMap { Double($0.groupValues[1]) } }.first
                .flatMap { p in p > 0 && values.allSatisfy({ $0 <= p + EPS }) ? p : nil }
            columns.append((c, Column(header: h, key: key, label: label, points: points, stats: stats(values))))
        }
        if columns.isEmpty { return nil }
        // 문항별 점수처럼 열이 많으면 이름이 분명한 열(시험 이름·합계)만 남기고, 그래도 많으면 포기한다.
        let kept = columns.count <= MAX_COLUMNS ? columns : columns.filter { !$0.1.key.hasPrefix("col:") }
        if kept.isEmpty || kept.count > MAX_COLUMNS { return nil }
        return Parsed(index: index, name: t.name, rows: rows, dataRows: data, idCol: idCol, nameCol: nameCol, columns: kept)
    }

    private static func isHeader(_ row: [String]) -> Bool {
        let texts = row.filter { !$0.kIsBlank && number($0) == nil }
        if texts.count < 2 { return false }
        let idOrName = texts.contains { ID_HEADER.containsMatchIn($0) || NAME_HEADER.matches($0.kTrim) }
        let scores = texts.filter { SCORE_WORD.containsMatchIn($0) || ScoreStatsParser.examKey($0) != nil }.count
        return (idOrName && scores >= 1) || scores >= 2
    }

    /// 사분위는 엑셀 QUARTILE.INC(선형 보간)와 같은 방식. 표준편차는 모집단(n).
    static func stats(_ values: [Double]) -> ScoreStatistics {
        let v = values.sorted()
        let n = v.count
        func q(_ p: Double) -> Double {
            let h = Double(n - 1) * p
            let lo = Int(h.rounded(.down))
            let hi = Int(h.rounded(.up))
            return v[lo] + (h - Double(lo)) * (v[hi] - v[lo])
        }
        let mean = v.reduce(0, +) / Double(n)
        let sd = (v.reduce(0) { $0 + ($1 - mean) * ($1 - mean) } / Double(n)).squareRoot()
        let rsd = round2(sd)
        return ScoreStatistics(min: v.first, max: v.last, mean: round2(mean), q1: round2(q(0.25)), median: round2(q(0.5)),
                               q3: round2(q(0.75)), stddev: rsd > 0 ? rsd : nil, count: n)
    }

    private static func round2(_ d: Double) -> Double { ScoreStats.jround(d * 100) / 100.0 }

    /// 파일 칸의 학번(가려졌을 수 있음)과 내 학번(숫자만)이 맞는가: 길이가 같고 보이는 숫자가 모두 같으며 보이는 숫자가 4개 이상.
    /// 가림 없이 짧은 칸("학번 뒷자리" 열의 14748)은 내 학번 끝자리와 같으면 맞다(우연히 겹치지 않게 5자리 이상만).
    static func idMatches(_ cellRaw: String, _ mine: String) -> Bool {
        let cell = Array(normalizeId(cellRaw))
        let me = Array(mine.filter(isDigit))
        if cell.isEmpty || me.isEmpty { return false }
        if cell.filter(isDigit).count < 4 { return false }
        if cell.count < me.count && !cell.contains(where: { MASK.contains($0) }) { return cell.count >= 5 && me.suffix(cell.count).elementsEqual(cell) }
        if cell.count != me.count { return false }
        return cell.indices.allSatisfy { MASK.contains(cell[$0]) || cell[$0] == me[$0] }
    }

    /// 이름 칸("홍*동" 같은 가림 포함)과 내 이름. 공백은 무시하고 길이가 같으며 보이는 글자가 모두 같고 2글자 이상 보일 때.
    static func nameMatches(_ cellRaw: String, _ mine: String) -> Bool {
        let cell = Array(cellRaw.filter { !$0.isWhitespace })
        let me = Array(mine)
        if cell.count != me.count { return false }
        if cell.filter({ !MASK.contains($0) && $0 != "O" && $0 != "o" && $0 != "○" }).count < 2 { return false }
        return cell.indices.allSatisfy { i in
            MASK.contains(cell[i]) || cell[i] == "O" || cell[i] == "○" || String(cell[i]).lowercased() == String(me[i]).lowercased()
        }
    }
}

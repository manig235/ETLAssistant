import Foundation

/// 성적 공지 본문에서 점수 분포를 뽑는다(Kotlin `etl/ScoreStatsParser.kt`, 기기 안, AI 없음, 순수 함수).
/// 깔끔하게 읽히는 공지만 바로 저장한다. **애매하면 저장하지 않는다**([Result.confident] = false): 그때는 알림의 "통계 저장" 버튼으로
/// 비서에게 맡긴다(히스토그램 그림도 마찬가지, 기기 안 글자 인식은 하지 않는다).
///
/// 읽는 것
/// - 낱말 + 숫자: 평균/average/mean, 표준편차/std/σ, 최고(점)/max, 최저/min, 중앙값/median/Q2, Q1/1사분위/하위 25%, Q3/3사분위/상위 25%,
///   만점·총점/out of N/"(100점 만점)"/"62.4/100", 응시 인원("42명").
/// - 표: 위 줄이 항목(평균·표준편차…)이고 아래 줄이 숫자인 표, 또는 줄마다 항목이고 칸마다 시험(중간·기말)인 표. HTML 칸은 " | "로 나눈다.
/// - 시험 이름(중간·기말·퀴즈 N·Exam N·HW N…)과 분반(N분반·section N)이 나오면 그 뒤 숫자는 그 시험·분반 것이다.
/// 날짜·시각·강의실 번호처럼 낱말 바로 뒤가 아닌 숫자는 읽지 않고, 낱말 뒤 숫자라도 월·일·시·%·: 가 붙으면 버린다.
/// 위치 계산은 Kotlin처럼 UTF-16 단위로 한다.
public enum ScoreStatsParser {

    public enum Field: String, Hashable, Sendable { case MIN, MAX, MEAN, Q1, MEDIAN, Q3, STD, COUNT, POINTS }

    /// 시험 하나(또는 분반 하나)의 분포. [key]는 맞춰 보기용 시험 이름(예: `mid`, `exam1`, `hw3`), 없으면 nil.
    public struct Item: Hashable, Sendable, Codable {
        public var label: String?
        public var key: String?
        public var section: Int?
        public var stats: ScoreStatistics
        public var points: Double?

        public init(_ label: String?, _ key: String?, _ section: Int?, _ stats: ScoreStatistics, _ points: Double?) {
            self.label = label
            self.key = key
            self.section = section
            self.stats = stats
            self.points = points
        }

        public var fieldCount: Int { [stats.min, stats.max, stats.mean, stats.q1, stats.median, stats.q3, stats.stddev].compactMap { $0 }.count }
        public var fieldNames: [String] {
            [stats.min != nil ? "min" : nil, stats.max != nil ? "max" : nil, stats.mean != nil ? "mean" : nil,
             stats.q1 != nil ? "q1" : nil, stats.median != nil ? "median" : nil, stats.q3 != nil ? "q3" : nil,
             stats.stddev != nil ? "std" : nil, stats.count != nil ? "count" : nil, points != nil ? "points" : nil].compactMap { $0 }
        }
    }

    public struct Result: Hashable, Sendable, Codable {
        public var items: [Item]
        public var confident: Bool
        public var reason: String?
        public init(_ items: [Item], _ confident: Bool, _ reason: String? = nil) {
            self.items = items
            self.confident = confident
            self.reason = reason
        }
    }

    /// 시험 이름 키(`mid`, `exam1` …)와 표시 이름(`중간고사`, `시험 1` …).
    struct Label: Hashable { let key: String; let label: String }

    private static let NUM = #"(\d{1,4}(?:\.\d{1,3})?)"#
    private static func en(_ w: String) -> String { #"(?<![A-Za-z])(?:"# + w + #")(?![A-Za-z])"# }

    private static let FIELD_PATTERNS: [(Field, String)] = [
        (.Q1, #"제?\s*1\s*사분위(?:수|값)?|하위\s*25\s*%(?:\s*(?:지점|점수|값))?|(?<![A-Za-z0-9])Q1(?![0-9])|"# + en(#"1st\s+quartile|lower\s+quartile|25th\s+percentile"#)),
        (.Q3, #"제?\s*3\s*사분위(?:수|값)?|상위\s*25\s*%(?:\s*(?:지점|점수|값))?|(?<![A-Za-z0-9])Q3(?![0-9])|"# + en(#"3rd\s+quartile|upper\s+quartile|75th\s+percentile"#)),
        (.MIN, #"(?<![A-Za-z0-9])Q0(?![0-9])"#),
        (.MAX, #"(?<![A-Za-z0-9])Q4(?![0-9])"#),
        (.MEDIAN, #"중앙\s*값|중간\s*값|중위\s*수|제?\s*2\s*사분위(?:수|값)?|(?<![A-Za-z0-9])Q2(?![0-9])|"# + en("median")),
        (.STD, #"표준\s*편차|σ|"# + en(#"std\.?\s*dev(?:iation)?\.?|standard\s+deviation|stdev|std\.?|s\.d\.|SD"#)),
        (.MEAN, #"평균(?:\s*점수|\s*값)?|"# + en(#"mean|average|avg\.?"#)),
        (.MAX, #"최고\s*점(?:수)?|최고(?!의)|최댓값|최대값|최대\s*점수|최대(?!한)|"# + en(#"max(?:imum)?\.?|highest(?:\s+score)?|top\s+score"#)),
        (.MIN, #"최저\s*점(?:수)?|최저(?!의)|최솟값|최소값|최소\s*점수|최소(?!한)|"# + en(#"min(?:imum)?\.?|lowest(?:\s+score)?"#)),
        (.COUNT, #"응시\s*(?:인원|자\s*수|자)|수강\s*(?:인원|생\s*수)|인원|"# + en(#"n\s*(?==)|number\s+of\s+students|students"#)),
        (.POINTS, #"만점|총점|배점|"# + en(#"out\s+of|total\s+(?:points|score)|full\s+(?:marks|score)"#)),
    ]
    private static let FIELD_WORDS: [(Field, KRegex)] = FIELD_PATTERNS.map { ($0.0, KRegex($0.1, .ignoreCase)) }

    /// 시험 이름. 그룹: 1=차수, 2=말, 3=번호(있으면). "중간값"의 "중간"은 빼야 해서 따로 막는다.
    private static let LABEL_NEXT = #"(?=\s*(?:성적|점수|결과|평가|통계|평균|표준|최고|최저|중앙|\d|Q\d|mean|avg|average|median)|[,.)\]:：|]|\s*$)"#
    private static let LABEL_PATTERN = #"(?:(\d)\s*차\s*)?(중간\s*고사|중간\s*시험|중간(?!\s*값)"# + LABEL_NEXT + #"|기말\s*고사|기말\s*시험|기말"# + LABEL_NEXT +
        #"|퀴즈|쪽지\s*시험|시험|과제|실험|프로젝트|"# +
        #"(?<![A-Za-z])(?:mid-?\s*terms?(?:\s*exams?)?|finals?(?:\s*exams?)?|quiz(?:zes)?|exams?|tests?|hw|homework|assignments?|labs?|projects?)(?![A-Za-z]))"# +
        #"(?:\s*#?\s*(\d{1,2})(?![\d.]))?"#
    private static let LABEL = KRegex(LABEL_PATTERN, .ignoreCase)
    /// Kotlin `LABEL.matchEntire`(그룹 번호는 같다).
    private static let LABEL_WHOLE = KRegex(#"\A(?:"# + LABEL_PATTERN + #")\z"#, .ignoreCase)
    private static let SECTION_PATTERN = #"(\d{1,3})\s*분반|분반\s*(\d{1,3})|(?<![A-Za-z])sec(?:tion|\.)?\s*(\d{1,3})(?!\d)|(?<!\d)(\d{3})\s*반(?![가-힣])"#
    private static let SECTION = KRegex(SECTION_PATTERN, .ignoreCase)
    private static let SECTION_WHOLE = KRegex(#"\A(?:"# + SECTION_PATTERN + #")\z"#, .ignoreCase)
    /// 낱말과 숫자 사이에 와도 되는 것: 띄어쓰기·":"·"="·"은/는/이/가"·"점수"·"score" 정도. 그 밖의 말이 끼면 읽지 않는다.
    private static let FILLER_OK = KRegex(#"^[\s:：=\-–은는이가(\[]*(?:점수|값|score|of\s+scores?)?[\s:：=\-–은는이가(\[]*$"#, .ignoreCase)
    /// 숫자 뒤가 "점 만점"·"점 기준"이면 그 숫자는 만점이다(앞 낱말의 값이 아니다).
    private static let AFTER_POINTS = KRegex(#"^\s*점?\s*(?:만점|기준)"#)
    private static let CHANGE_AFTER = KRegex(#"^\s*점?\s*(?:정도\s*|가량\s*)?(?:올|상승|하락|높|낮|증가|감소|떨어|차이|up\b|down\b|higher|lower)"#, .ignoreCase)
    private static let CHANGE_BEFORE = KRegex(#"(?:보다|대비|비해|than|compared)\s*[^\n.。]{0,6}$"#, .ignoreCase)
    private static let TOTAL_ROW = KRegex(#"^(전체|합계|총|total|all|overall)$"#, .ignoreCase)
    /// 숫자 뒤에 오면 점수가 아닌 것(날짜·시각·비율·횟수). 인원은 "명"을 허용한다.
    private static let AFTER_BAD = KRegex(#"^\s*(?:월|일(?![반])|시(?![험])|분(?![반])|%|퍼센트|년|개(?!월)|회|주(?!차)|호|교시|:\d|\.\d|/\d{1,2}\s*\()"#)
    private static let SLASH_POINTS = KRegex(#"^\s*/\s*"# + NUM + #"(?![\d.])"#)
    private static let POINTS_BEFORE = KRegex(NUM + #"\s*점\s*만점|"# + NUM + #"\s*점\s*기준|(?<![A-Za-z])out\s+of\s+"# + NUM, .ignoreCase)
    private static let NUM_RE = KRegex(NUM)
    private static let VALUE_AFTER_WORD = KRegex(#"^([^\d\n|]{0,12}?)"# + NUM)
    private static let PEOPLE = KRegex(#"^\s*(?:명|people|students)"#, .ignoreCase)
    private static let CELL_END = KRegex(#"</\s*t[dh]\s*>"#, .ignoreCase)
    private static let WS = KRegex(#"\s+"#)
    private static let PAREN_TAIL = KRegex(#"\s*\(.*\)$"#)
    private static let RULE = KRegex(#"^[\s|:\-–—=+]+$"#)
    private static let NUMBER_CELL = KRegex("^" + NUM + #"\s*(?:점)?$"#)
    private static let LEAD_CELL = KRegex(#"^(구분|시험|항목|분반|반|exam|section|class|)$"#, .ignoreCase)

    private struct Hit { let start: Int; let end: Int; let field: Field }

    /// UTF-16 위치(Kotlin 문자열 위치).
    private static func off(_ s: String, _ i: String.Index) -> Int { s.utf16.distance(from: s.startIndex, to: i) }
    /// UTF-16 위치로 자른 글.
    private static func sub(_ u: [UInt16], _ a: Int, _ b: Int) -> String {
        let lo = Swift.max(0, Swift.min(a, u.count))
        let hi = Swift.max(lo, Swift.min(b, u.count))
        return String(decoding: u[lo..<hi], as: UTF16.self)
    }

    /// 공지 HTML을 줄 글로(표 칸은 " | "로 나눔).
    public static func textFromHtml(_ html: String?) -> String {
        guard let html, !html.isEmpty else { return "" }
        return EtlLogic.htmlToText(CELL_END.replace(html, " | "), 20_000)
    }

    /// 표준 시험 이름과 맞춰 보기용 키(`first`)와 표시 이름(`second`). 이름이 없으면 nil. 밑줄·하이픈은 띄어쓰기로 본다(`I2EP_Exam_1`).
    public static func examKey(_ text: String?) -> (first: String, second: String)? {
        let s = (text ?? "").replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: "-", with: " ")
        guard let m = LABEL.find(s) else { return nil }
        let l = canonical(m)
        return (l.key, l.label)
    }

    private static func canonical(_ m: KRegex.Match) -> Label {
        let g = m.groupValues
        let word = WS.replace(g[2].lowercased(), "")
        let n = Int(g[3].isEmpty ? g[1] : g[3])
        let kind: String
        if word.hasPrefix("중간") || word.hasPrefix("mid") {
            kind = "mid"
        } else if word.hasPrefix("기말") || word.hasPrefix("final") {
            kind = "final"
        } else if word == "퀴즈" || word.hasPrefix("쪽지") || word.hasPrefix("quiz") {
            kind = "quiz"
        } else if word == "hw" || word == "homework" || word == "과제" || word.hasPrefix("assignment") {
            kind = "hw"
        } else if word.hasPrefix("lab") || word == "실험" {
            kind = "lab"
        } else if word.hasPrefix("project") || word == "프로젝트" {
            kind = "project"
        } else {
            kind = "exam"
        }
        let name: String
        switch kind {
        case "mid": name = "중간고사"
        case "final": name = "기말고사"
        case "quiz": name = "퀴즈"
        case "hw": name = "과제"
        case "lab": name = "실험"
        case "project": name = "프로젝트"
        default: name = "시험"
        }
        return Label(key: kind + (n.map { String($0) } ?? ""), label: name + (n.map { " \($0)" } ?? ""))
    }

    /// "Min/Q1/Q2/Q3/Max: 40 / 55 / 66 / 77 / 90"처럼 이름을 "/"로 묶고 값도 "/"로 묶은 줄.
    private static let GROUP = KRegex(#"((?:[A-Za-z가-힣][A-Za-z가-힣0-9. ]{0,18}?\s*/\s*){1,7}[A-Za-z가-힣][A-Za-z가-힣0-9. ]{0,18}?)\s*[:：=]\s*("# +
                                      NUM + #"(?:[ \t]*/[ \t]*"# + NUM + #"){1,7})"#)

    /// 묶음 줄을 "Min 40, Q1 55, …"로 풀어 쓴다. 이름 수와 값 수가 다르거나 모르는 이름이 있으면 그대로 둔다.
    static func expandGroups(_ text: String) -> String {
        GROUP.replace(text) { m in
            let keys = m.groupValues[1].components(separatedBy: "/").map { $0.kTrim }
            let vals = NUM_RE.findAll(m.groupValues[2]).map(\.value)
            if keys.count != vals.count || keys.contains(where: { fieldOf($0) == nil }) { return m.value }
            return zip(keys, vals).map { "\($0) \($1)" }.joined(separator: ", ")
        }
    }

    public static func parse(_ title: String?, _ text: String) -> Result {
        let titleLabel = title.flatMap { t in LABEL.find(t.replacingOccurrences(of: "_", with: " ")).map(canonical) }
        let lines = expandGroups(text.replacingOccurrences(of: "_", with: " ")).components(separatedBy: "\n")
        var tableItems: [Item] = []
        var ambiguous: String?
        var rest = ""
        var i = 0
        while i < lines.count {
            let consumed = tryTable(lines, i, titleLabel, &tableItems)
            if consumed < 0 { ambiguous = "표를 읽지 못함"; i += 1; continue }
            if consumed > 0 { i += consumed; continue }
            rest += lines[i] + "\n"
            i += 1
        }
        let (inlineItems, why) = inline(rest, titleLabel)
        ambiguous = ambiguous ?? why
        let items = (tableItems + inlineItems).filter { $0.fieldCount > 0 }
        return judge(items, ambiguous)
    }

    private struct KeySection: Hashable { let key: String?; let section: Int? }

    private static func judge(_ items: [Item], _ ambiguous: String?) -> Result {
        if items.isEmpty { return Result([], false, ambiguous ?? "통계 없음") }
        if let ambiguous { return Result(items, false, ambiguous) }
        if items.count > 8 { return Result(items, false, "항목이 너무 많음") }
        if items.count > 1 && (items.contains { $0.key == nil && $0.section == nil } ||
                               Set(items.map { KeySection(key: $0.key, section: $0.section) }).count != items.count) {
            return Result(items, false, "시험 이름이 겹치거나 없음")
        }
        for it in items {
            let core = [it.stats.mean, it.stats.median].compactMap { $0 }
            if core.isEmpty || it.fieldCount < 2 { return Result(items, false, "값이 부족함") }
            if let e = ScoreStats.validate(it.stats, nil, it.points) { return Result(items, false, e) }
        }
        return Result(items, true)
    }

    // ---- 글 속 "낱말 숫자" -----------------------------------------------------------------

    private final class Seg {
        let label: Label?
        let section: Int?
        var values: [Field: Double] = [:]
        var conflict = false
        init(_ label: Label?, _ section: Int?) {
            self.label = label
            self.section = section
        }
        func put(_ f: Field, _ v: Double) {
            if let old = values[f], abs(old - v) > 1e-9 { conflict = true } else { values[f] = v }
        }
        func toItem() -> Item? {
            let v = values
            let st = ScoreStatistics(min: v[.MIN], max: v[.MAX], mean: v[.MEAN], q1: v[.Q1], median: v[.MEDIAN], q3: v[.Q3],
                                     stddev: v[.STD], count: v[.COUNT].map { Int($0) })
            if st.isEmpty { return nil }
            return Item(label?.label, label?.key, section, st, v[.POINTS])
        }
    }

    private static func hits(_ s: String) -> [Hit] {
        var all: [Hit] = []
        for (f, r) in FIELD_WORDS {
            for m in r.findAll(s) { all.append(Hit(start: off(s, m.range.lowerBound), end: off(s, m.range.upperBound), field: f)) }
        }
        let sorted = stableSorted(all) { a, b in a.start != b.start ? a.start < b.start : (a.end - a.start) > (b.end - b.start) }
        var out: [Hit] = []
        for h in sorted where !out.contains(where: { h.start < $0.end && $0.start < h.end }) { out.append(h) }
        return stableSorted(out) { $0.start < $1.start }
    }

    /// 이름 없는 "시험"·"과제"·"exam"은 번호가 있을 때만 시험 이름으로 본다("시험 성적을 공개합니다"의 "시험"은 이름이 아니다).
    private static func isNamedLabel(_ key: String) -> Bool { !["exam", "hw", "lab", "project"].contains(key) }

    private struct Ev {
        let pos: Int
        var label: Label? = nil
        var section: Int? = nil
        var hit: Hit? = nil
        var pointsBefore: Double? = nil
    }

    private static func inline(_ s: String, _ titleLabel: Label?) -> ([Item], String?) {
        let u = Array(s.utf16)
        let fieldHits = hits(s)
        func inWord(_ p: Int) -> Bool { fieldHits.contains { p >= $0.start && p < $0.end } }
        var events: [Ev] = []
        for m in LABEL.findAll(s) {
            let p = off(s, m.range.lowerBound)
            if inWord(p) { continue }
            let l = canonical(m)
            if isNamedLabel(l.key) { events.append(Ev(pos: p, label: l)) }
        }
        for m in SECTION.findAll(s) {
            if let g = m.groupValues.dropFirst().first(where: { !$0.isEmpty }), let n = Int(g) {
                events.append(Ev(pos: off(s, m.range.lowerBound), section: n))
            }
        }
        for h in fieldHits { events.append(Ev(pos: h.start, hit: h)) }
        for m in POINTS_BEFORE.findAll(s) {
            if let g = m.groupValues.dropFirst().first(where: { !$0.isEmpty }), let v = Double(g) {
                events.append(Ev(pos: off(s, m.range.lowerBound), pointsBefore: v))
            }
        }
        events = stableSorted(events) { $0.pos < $1.pos }

        var segs: [Seg] = []
        var label = titleLabel
        var section: Int?
        var last: Seg?
        var why: String?
        func seg() -> Seg {
            if let found = segs.first(where: { $0.label == label && $0.section == section }) {
                last = found
                return found
            }
            let n = Seg(label, section)
            segs.append(n)
            last = n
            return n
        }
        for e in events {
            if let l = e.label {
                label = l
                section = nil
            } else if let sec = e.section {
                section = sec
            } else if let pb = e.pointsBefore {
                // "(100점 만점)": 바로 앞에서 값을 넣은 구간의 만점(없으면 지금 구간).
                if let l = last { l.put(.POINTS, pb) } else { seg().put(.POINTS, pb) }
            } else if let h = e.hit {
                let next = fieldHits.first { $0.start >= h.end }?.start ?? u.count
                let tail = sub(u, h.end, Swift.min(u.count, next, h.end + 40))
                guard let m = VALUE_AFTER_WORD.find(tail) else { continue }
                if !FILLER_OK.matches(m.groupValues[1]) { continue }
                let after = String(tail[m.range.upperBound...])
                guard let v = Double(m.groupValues[2]) else { continue }
                if h.field == .COUNT {
                    if PEOPLE.containsMatchIn(after) || m.groupValues[1].contains("=") { seg().put(.COUNT, v) }
                    continue
                }
                if h.field != .POINTS && AFTER_POINTS.containsMatchIn(after) { continue }
                // "지난 학기보다 평균이 5점 올랐어요" 같은 비교·변화 문장의 숫자는 분포 값이 아니다.
                if CHANGE_AFTER.containsMatchIn(after) || CHANGE_BEFORE.containsMatchIn(sub(u, h.start - 12, h.start)) { continue }
                if AFTER_BAD.containsMatchIn(after) { why = "숫자 뒤가 점수가 아님"; continue }
                let target = seg()
                target.put(h.field, v)
                if let pm = SLASH_POINTS.find(after), let p = Double(pm.groupValues[1]), p >= v { target.put(.POINTS, p) }
            }
        }
        if segs.contains(where: { $0.conflict }) { why = why ?? "같은 항목에 값이 둘" }
        return (segs.compactMap { $0.toItem() }, why)
    }

    // ---- 표 ---------------------------------------------------------------------

    /// 줄을 칸으로. "|"가 있으면 "|"로(맨 앞 "|"는 빈 칸 하나), 없으면 숫자·항목 이름만 있는 줄일 때만 띄어쓰기로.
    private static func cells(_ line: String) -> [String]? {
        var t = line.kTrim
        if t.isEmpty { return nil }
        if t.contains("|") {
            if t.hasSuffix("|") { t.removeLast() }
            return t.components(separatedBy: "|").map { $0.kTrim }
        }
        let parts = WS.split(t)
        return parts.count >= 2 && parts.allSatisfy({ isNumber($0) || fieldOf($0) != nil }) ? parts : nil
    }

    private static func isRule(_ line: String) -> Bool { RULE.matches(line) && line.contains("-") }
    private static func isNumber(_ c: String) -> Bool { NUMBER_CELL.matches(c.kTrim) }
    private static func number(_ c: String) -> Double? { NUM_RE.find(c).flatMap { Double($0.groupValues[1]) } }

    private static func trimEndColons(_ s: String) -> String {
        var t = s
        while let c = t.last, c == ":" || c == "：" { t.removeLast() }
        return t
    }

    /// 칸이 통째로 항목 이름인가(예: "평균", "Std.", "최고점").
    static func fieldOf(_ c: String) -> Field? {
        let t = trimEndColons(c.kTrim).kTrim
        if t.isEmpty || t.kLength > 20 { return nil }
        let bare = PAREN_TAIL.replace(t, "")
        return FIELD_WORDS.first { $0.1.matches(t) || $0.1.matches(bare) }?.0
    }

    private static func labelOf(_ c: String) -> Label? {
        LABEL_WHOLE.find(PAREN_TAIL.replace(c.kTrim, "")).map(canonical)
    }

    private static func sectionOf(_ c: String) -> Int? {
        SECTION_WHOLE.find(c.kTrim).flatMap { m in m.groupValues.dropFirst().first(where: { !$0.isEmpty }).flatMap { Int($0) } }
    }

    /// [start] 줄부터 표를 읽어 [out]에 넣고 읽은 줄 수를 돌려준다. 표가 아니면 0, 표 같지만 읽을 수 없으면 −1.
    /// 모양 A: 머리 줄 칸이 항목(첫 칸은 비거나 "구분"·"시험"일 수 있음), 아래 줄마다 [시험·분반] + 숫자.
    /// 모양 B: 머리 줄 칸이 시험 이름, 아래 줄마다 항목 이름 + 숫자.
    private static func tryTable(_ lines: [String], _ start: Int, _ titleLabel: Label?, _ out: inout [Item]) -> Int {
        guard var head = cells(lines[start]), head.count >= 2 else { return 0 }
        var j = start + 1
        while j < lines.count && isRule(lines[j]) { j += 1 }
        // 마크다운 표("| a | b |")는 줄마다 맨 앞이 빈 칸이다. 몸통 첫 줄도 그러면 모두 뗀다.
        let strip = head[0].isEmpty && j < lines.count && cells(lines[j])?.first?.isEmpty == true
        func row(_ i: Int) -> [String]? {
            guard let r = cells(lines[i]) else { return nil }
            return strip && r.first?.isEmpty == true ? Array(r.dropFirst()) : r
        }
        if strip { head = Array(head.dropFirst()) }
        let headFields = head.map(fieldOf)
        let lead = head[0].isEmpty || LEAD_CELL.matches(head[0])
        var body: [[String]] = []
        while j < lines.count {
            if isRule(lines[j]) { j += 1; continue }
            guard let r = row(j), r.count == head.count else { break }
            body.append(r)
            j += 1
        }
        // 모양 A
        let aFields = lead && headFields[0] == nil ? Array(headFields.dropFirst()) : headFields
        if aFields.compactMap({ $0 }).count >= 2 && aFields.allSatisfy({ $0 != nil }) {
            if body.isEmpty { return 0 }
            let offset = head.count - aFields.count
            for r in body {
                let name = offset == 1 ? r[0] : ""
                let nums = Array(r.dropFirst(offset))
                if nums.contains(where: { !$0.isEmpty && !isNumber($0) }) { return -1 }
                var v: [Field: Double] = [:]
                for (f, c) in zip(aFields, nums) { if let f, let x = number(c) { v[f] = x } }
                let total = name.isEmpty || TOTAL_ROW.matches(name)
                let lab = total ? titleLabel : (labelOf(name) ?? titleLabel)
                let sec = total ? nil : sectionOf(name)
                if !total && labelOf(name) == nil && sec == nil { return -1 }
                if let item = itemOf(lab, sec, v) { out.append(item) }
            }
            return j - start
        }
        // 모양 B
        let labels: [(Label?, Int?)] = head.dropFirst().map { c -> (Label?, Int?) in
            TOTAL_ROW.matches(c) ? (titleLabel, nil) : (labelOf(c), sectionOf(c))
        }
        if lead && head.count >= 2 && labels.allSatisfy({ $0.0 != nil || $0.1 != nil }) && !body.isEmpty && body.allSatisfy({ fieldOf($0[0]) != nil }) {
            var cols = labels.map { _ in [Field: Double]() }
            for r in body {
                guard let f = fieldOf(r[0]) else { continue }
                for (k, c) in r.dropFirst().enumerated() {
                    if !c.isEmpty && !isNumber(c) { return -1 }
                    if let x = number(c), k < cols.count { cols[k][f] = x }
                }
            }
            for (k, l) in labels.enumerated() {
                if let item = itemOf(l.0 ?? titleLabel, l.1, cols[k]) { out.append(item) }
            }
            return j - start
        }
        return 0
    }

    private static func itemOf(_ label: Label?, _ section: Int?, _ v: [Field: Double]) -> Item? {
        let st = ScoreStatistics(min: v[.MIN], max: v[.MAX], mean: v[.MEAN], q1: v[.Q1], median: v[.MEDIAN], q3: v[.Q3],
                                 stddev: v[.STD], count: v[.COUNT].map { Int($0) })
        if st.isEmpty { return nil }
        return Item(label?.label, label?.key, section, st, v[.POINTS])
    }
}

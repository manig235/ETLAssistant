import ETLKit
import Foundation

// 학식 메뉴(2026-11-30, 사용자 요청). 서울대 생협 식단 페이지(https://snuco.snu.ac.kr/foodmenu/?date=YYYY-MM-DD)를 읽어
// 사용자가 고른 식당의 메뉴를 끼니 시각에 알린다. 이 파일은 순수 로직(네트워크 없음): 식당 ID, HTML 해석, 저장 형식, 설정, 알림 계획.
// 네트워크는 AssistantKit `MealClient.swift`, 비서 도구는 `ToolboxMeal.swift`, 예약은 앱의 `NotificationSync`.

/// 끼니. 페이지의 `td.breakfast|lunch|dinner`와 같은 이름.
public enum MealKind: String, CaseIterable, Hashable, Sendable, Codable {
    case breakfast, lunch, dinner

    public var label: String {
        switch self {
        case .breakfast: return "아침"
        case .lunch: return "점심"
        case .dinner: return "저녁"
        }
    }

    /// 기본 알림 시각(분, KST): 아침 07:30, 점심 11:30, 저녁 17:30.
    public var defaultMinutes: Int {
        switch self {
        case .breakfast: return 7 * 60 + 30
        case .lunch: return 11 * 60 + 30
        case .dinner: return 17 * 60 + 30
        }
    }

    /// 기본으로 켜 두는 끼니(점심·저녁).
    public var defaultOn: Bool { self != .breakfast }

    /// "breakfast"/"아침"/"조식" 같은 말 → 끼니.
    public static func parse(_ raw: String?) -> MealKind? {
        let s = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        switch s {
        case "breakfast", "아침", "조식": return .breakfast
        case "lunch", "점심", "중식": return .lunch
        case "dinner", "저녁", "석식": return .dinner
        default: return nil
        }
    }
}

/// 식당 이름·ID 규칙과 구역 묶음. ID는 페이지 제목에서 앞의 `*`와 끝의 전화번호 괄호를 떼고 공백을 하나로 줄인 이름이다
/// (예: "* 공대간이식당 (889-8956)" → "공대간이식당", "자하연식당 3층 (880-7889)" → "자하연식당 3층"). 안드로이드와 같은 규칙.
public enum MealRestaurants {
    /// 페이지 제목 → (ID, 전화번호, 고정 메뉴 가게인가). `*`로 시작하는 곳은 매일 같은 메뉴판을 올리는 가게다.
    public static func normalize(_ rawTitle: String) -> (id: String, phone: String?, fixed: Bool) {
        var s = collapse(rawTitle)
        var fixed = false
        while s.hasPrefix("*") {
            fixed = true
            s = String(s.dropFirst()).trimmingCharacters(in: .whitespaces)
        }
        var phone: String?
        if s.hasSuffix(")"), let open = s.lastIndex(of: "(") {
            let inner = String(s[s.index(after: open)..<s.index(before: s.endIndex)]).trimmingCharacters(in: .whitespaces)
            if !inner.isEmpty, inner.allSatisfy({ $0.isNumber || $0 == "-" || $0 == " " }), inner.contains(where: \.isNumber) {
                phone = inner
                s = String(s[..<open]).trimmingCharacters(in: .whitespaces)
            }
        }
        return (s, phone, fixed)
    }

    static func collapse(_ s: String) -> String {
        s.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
    }

    /// 화면에서 고르는 구역 묶음(2026-11-30 생협 페이지의 13곳). 여기 없는 새 식당은 "그 밖"에 이름 그대로 붙는다.
    public static let areas: [(name: String, ids: [String])] = [
        ("학생회관·자하연", ["학생회관식당", "자하연식당 2층", "자하연식당 3층", "3식당", "두레미담"]),
        ("공대", ["301동식당", "302동식당", "공대간이식당"]),
        ("기숙사", ["기숙사식당"]),
        (OTHER_AREA, ["동원관식당", "예술계식당", "220동식당", "버거운버거"]),
    ]
    public static let OTHER_AREA = "그 밖"

    public static var knownIds: [String] { areas.flatMap { $0.ids } }

    /// 구역별로 묶는다. [extra]는 받아 둔 메뉴에서 본 새 식당(알려진 곳과 겹치면 무시).
    public static func grouped(extra: [String] = []) -> [(name: String, ids: [String])] {
        let known = Set(knownIds)
        let unknown = extra.filter { !known.contains($0) }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return areas.map { area -> (name: String, ids: [String]) in
            area.name == OTHER_AREA ? (name: area.name, ids: area.ids + unknown) : (name: area.name, ids: area.ids)
        }
    }

    /// 검색어(공백 무시, 부분 일치)로 식당 ID를 찾는다.
    public static func matches(_ id: String, _ query: String) -> Bool {
        let q = query.filter { !$0.isWhitespace }.lowercased()
        if q.isEmpty { return true }
        return id.filter { !$0.isWhitespace }.lowercased().contains(q)
    }
}

/// 메뉴 한 줄.
public struct MealItem: Hashable, Sendable {
    public var name: String
    /// "6,000원" 같은 가격(없으면 nil).
    public var price: String?
    /// 페이지의 `(#)` 표시: 주메뉴 기준 고기 없음(NO MEAT).
    public var noMeat: Bool

    public init(_ name: String, price: String? = nil, noMeat: Bool = false) {
        self.name = name
        self.price = price
        self.noMeat = noMeat
    }

    /// "핫커리치킨텐더 6,000원", "콩나물밥&양념장 3,000원 (고기 없음)".
    public var display: String {
        var s = name
        if let price { s = s.isEmpty ? price : "\(s) \(price)" }
        if noMeat { s += " (고기 없음)" }
        return s
    }
}

/// 한 식당의 한 끼니.
public struct MealCell: Hashable, Sendable {
    public var items: [MealItem]
    /// "11:00~14:30"(운영시간 줄, 첫 번째).
    public var hours: String?
    /// "11:50~12:20"(혼잡시간 줄).
    public var busy: String?
    /// 그 밖의 `※` 안내.
    public var notes: [String]
    /// 칸이 꺾쇠 머리글로 시작하면(`<셀프코너> 7,700원`, `<식사>`) 첫 코너의 메뉴 수(값 있는 머리글 포함, 다음 머리글 전까지). 아니면 nil.
    /// 값 없는 머리글은 [items]에 없어서 코너 경계를 따로 남긴다.
    public var firstCorner: Int?

    public init(items: [MealItem] = [], hours: String? = nil, busy: String? = nil, notes: [String] = [], firstCorner: Int? = nil) {
        self.items = items
        self.hours = hours
        self.busy = busy
        self.notes = notes
        self.firstCorner = firstCorner
    }

    /// 메뉴가 없으면(빈 칸, `※` 안내만 있는 칸) 그 끼니는 운영하지 않는 것으로 본다.
    public var hasMenu: Bool { !items.isEmpty }
}

/// 식당 한 곳의 하루 메뉴.
public struct MealRow: Hashable, Sendable {
    public var id: String
    public var phone: String?
    /// 매일 같은 메뉴판을 올리는 가게(페이지 제목이 `*`로 시작).
    public var fixedMenu: Bool
    public var cells: [MealKind: MealCell]

    public init(id: String, phone: String? = nil, fixedMenu: Bool = false, cells: [MealKind: MealCell] = [:]) {
        self.id = id
        self.phone = phone
        self.fixedMenu = fixedMenu
        self.cells = cells
    }

    public func cell(_ kind: MealKind) -> MealCell? {
        guard let c = cells[kind], c.hasMenu else { return nil }
        return c
    }
}

/// 하루 메뉴(받은 시각 포함).
public struct MealDay: Hashable, Sendable {
    public var date: DayDate
    public var fetchedAt: Int64
    public var rows: [MealRow]

    public init(date: DayDate, fetchedAt: Int64, rows: [MealRow]) {
        self.date = date
        self.fetchedAt = fetchedAt
        self.rows = rows
    }

    public func row(_ id: String) -> MealRow? { rows.first { $0.id == id } }
}

// MARK: - HTML 해석

/// 생협 식단 페이지(정적 HTML) 해석. `table.menu-table`의 `tbody` 행마다 `td.title`(식당) + `td.breakfast|lunch|dinner`.
/// 칸 안은 `<br />`로 나뉜 줄이다. `※ 운영시간`·`※ 혼잡시간` 줄을 따로 읽고, 나머지 `※` 줄은 안내로 둔다.
/// 주말처럼 메뉴가 없는 식당은 행 자체가 없다. 표를 못 찾으면 nil(페이지 모양이 바뀐 것: 메뉴 없음과 구분한다).
/// 실제 페이지의 흔들림(2026-12-01): 따옴표가 PHP식으로 이스케이프돼 오고(`버거운\'s`), 줄바꿈이 빠져 다음 머리글이 시간 줄 끝에 붙고
/// (`…40분<버거운's 실속세트 메뉴>`), 한 칸에 같은 메뉴판이 두 번 붙어 오기도 한다. 안드로이드 `MealParser`와 같은 규칙.
public enum MealParser {
    public static func parse(_ html: String) -> [MealRow]? {
        guard let table = firstMatch(#"<table[^>]*class="[^"]*menu-table[^"]*"[^>]*>(.*?)</table>"#, html) else { return nil }
        let body = firstMatch(#"<tbody[^>]*>(.*?)</tbody>"#, table) ?? table
        var rows: [MealRow] = []
        for tr in allMatches(#"<tr[^>]*>(.*?)</tr>"#, body) {
            var title: String?
            var cells: [MealKind: MealCell] = [:]
            for (cls, inner) in cellMatches(tr) {
                let classes = cls.split(separator: " ").map(String.init)
                if classes.contains("title") {
                    title = text(inner).joined(separator: " ")
                } else if let kind = classes.lazy.compactMap({ MealKind(rawValue: $0) }).first {
                    cells[kind] = cell(text(inner))
                }
            }
            guard let rawTitle = title else { continue }
            let n = MealRestaurants.normalize(rawTitle)
            if n.id.isEmpty || n.id == "식당" { continue }
            if rows.contains(where: { $0.id == n.id }) { continue }
            rows.append(MealRow(id: n.id, phone: n.phone, fixedMenu: n.fixed, cells: cells))
        }
        return rows
    }

    /// 칸의 줄들 → 메뉴·운영시간·혼잡시간·안내.
    static func cell(_ lines: [String]) -> MealCell {
        var c = MealCell()
        var bracket: [String]? = nil
        // 코너 경계: 메뉴·머리글이 머리글로 시작했으면(opened) 다음 머리글에서 첫 코너를 닫는다.
        var started = false, opened = false
        func heading() {
            if !started { opened = true } else if opened, c.firstCorner == nil { c.firstCorner = c.items.count }
            started = true
        }
        for line in lines.flatMap(splitGlued) {
            // 여러 줄에 걸친 꺾쇠 안내("<뷔페 특성상 … 양해 부탁드립니다>")는 안내로 모은다.
            if var open = bracket {
                open.append(line)
                if line.contains(">") {
                    c.notes.append(open.joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: "<> ")))
                    bracket = nil
                } else {
                    bracket = open
                }
                continue
            }
            if line.hasPrefix("<") && !line.contains(">") {
                bracket = [line]
                continue
            }
            // 줄 전체가 꺾쇠 제목("< 메 뉴 >", "<+세미뷔페>")이면 메뉴가 아니다.
            if line.hasPrefix("<") && line.hasSuffix(">") && line.firstIndex(of: ">") == line.index(before: line.endIndex) {
                // 16자 넘는 꺾쇠 줄은 안드로이드 `MealParser`처럼 안내로 보고 코너 경계로 치지 않는다.
                if line.count <= 16 { heading() }
                continue
            }
            if line.hasPrefix("※") {
                let body = String(line.dropFirst()).trimmingCharacters(in: .whitespaces)
                if let r = body.range(of: #"운영\s*시간"#, options: .regularExpression) {
                    if c.hours == nil { c.hours = timeSpan(String(body[r.upperBound...])) }
                } else if let r = body.range(of: #"혼잡\s*시간"#, options: .regularExpression) {
                    if c.busy == nil { c.busy = timeSpan(String(body[r.upperBound...])) }
                } else if !body.isEmpty {
                    c.notes.append(body)
                }
                continue
            }
            if let item = item(line) {
                if item.name.hasPrefix("<") && item.name.hasSuffix(">") { heading() } else { started = true }
                c.items.append(item)
            }
        }
        if opened, c.firstCorner == nil { c.firstCorner = c.items.count }
        if let open = bracket { c.notes.append(open.joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: "<> "))) }
        // 같은 메뉴판이 한 칸에 두 번 붙어 온 경우(버거운버거 점심, 2026-12-01) 한 번만 둔다.
        let half = c.items.count / 2
        if half > 0, c.items.count % 2 == 0, Array(c.items[..<half]) == Array(c.items[half...]) {
            c.items = Array(c.items[..<half])
            c.firstCorner = c.firstCorner.map { min($0, half) }
        }
        var seen = Set<String>()
        c.notes = c.notes.filter { seen.insert($0).inserted }
        return c
    }

    /// "※ 운영시간 : …40분<버거운's 실속세트 메뉴>"처럼 시간 줄 끝에 줄바꿈 없이 붙은 다음 머리글을 떼어 두 줄로.
    static func splitGlued(_ line: String) -> [String] {
        guard line.hasPrefix("※"), let m = groups(#"^(※\s*(?:운영|혼잡)\s*시간.*?\S)\s*(<[^<>]+>)$"#, line), m.count == 2 else { return [line] }
        return m
    }

    /// " : 11 : 00 ~ 18 : 30" → "11:00~18:30". 글로 된 값은 띄어쓰기를 살린다("학기중 평일, 주말 09~20시 / 라스트오더 19시:40분").
    static func timeSpan(_ raw: String) -> String? {
        var s = raw.trimmingCharacters(in: .whitespaces)
        while s.hasPrefix(":") { s = String(s.dropFirst()).trimmingCharacters(in: .whitespaces) }
        s = s.replacingOccurrences(of: #"\s*~\s*"#, with: "~", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?<=\d)\s*:\s*(?=\d)"#, with: ":", options: .regularExpression)
        s = MealRestaurants.collapse(s)
        return s.isEmpty ? nil : s
    }

    /// "핫커리치킨텐더 : 6,000원", "콩나물밥&양념장(#) : 3,000원", "짜장면 : 4,500 원", "6,500원", "잡곡밥".
    static func item(_ raw: String) -> MealItem? {
        var s = raw.trimmingCharacters(in: .whitespaces)
        if s.isEmpty { return nil }
        var noMeat = false
        if s.contains("(#)") {
            noMeat = true
            s = s.replacingOccurrences(of: "(#)", with: "").trimmingCharacters(in: .whitespaces)
        }
        if let m = groups(#"^(.*?)\s*[:：]\s*([0-9][0-9,]*)\s*원\s*$"#, s), m.count == 2 {
            let name = m[0].trimmingCharacters(in: .whitespaces)
            return MealItem(name, price: m[1] + "원", noMeat: noMeat)
        }
        if let m = groups(#"^([0-9][0-9,]*)\s*원$"#, s), m.count == 1 {
            return MealItem("", price: m[0] + "원", noMeat: noMeat)
        }
        // "<뷔페> 6,500원"처럼 콜론 없이 끝에 가격.
        if let m = groups(#"^(.*\S)\s+([0-9][0-9,]*)\s*원$"#, s), m.count == 2 {
            return MealItem(m[0], price: m[1] + "원", noMeat: noMeat)
        }
        return MealItem(s, noMeat: noMeat)
    }

    // MARK: 글 조각

    /// 칸 HTML → 줄(태그 제거, 엔티티 풀기, 빈 줄 제거). 생협 페이지는 따옴표·역슬래시를 PHP `addslashes`처럼
    /// 이스케이프해 보낸다(`버거운\'s`) → 역슬래시를 뗀다.
    static func text(_ html: String) -> [String] {
        var s = html.replacingOccurrences(of: #"<br\s*/?>"#, with: "\n", options: [.regularExpression, .caseInsensitive])
        s = s.replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
        s = decodeEntities(s)
        s = s.replacingOccurrences(of: #"\\(['"\\])"#, with: "$1", options: .regularExpression)
        return s.components(separatedBy: "\n")
            .map { $0.replacingOccurrences(of: "\u{00A0}", with: " ").trimmingCharacters(in: .whitespacesAndNewlines) }
            .map(MealRestaurants.collapse)
            .filter { !$0.isEmpty }
    }

    static func decodeEntities(_ s: String) -> String {
        guard s.contains("&") else { return s }
        var out = s
        for (k, v) in [("&lt;", "<"), ("&gt;", ">"), ("&quot;", "\""), ("&#39;", "'"), ("&#039;", "'"), ("&apos;", "'"), ("&nbsp;", " ")] {
            out = out.replacingOccurrences(of: k, with: v)
        }
        // 숫자 엔티티(&#8211; &#x2013;)
        if out.contains("&#") {
            let ns = out as NSString
            let re = try! NSRegularExpression(pattern: "&#(x?)([0-9A-Fa-f]+);")
            var result = ""
            var last = 0
            for m in re.matches(in: out, range: NSRange(location: 0, length: ns.length)) {
                result += ns.substring(with: NSRange(location: last, length: m.range.location - last))
                let hex = ns.substring(with: m.range(at: 1)) == "x"
                let num = ns.substring(with: m.range(at: 2))
                if let code = UInt32(num, radix: hex ? 16 : 10), let scalar = Unicode.Scalar(code) {
                    result += String(Character(scalar))
                } else {
                    result += ns.substring(with: m.range)
                }
                last = m.range.location + m.range.length
            }
            result += ns.substring(from: last)
            out = result
        }
        return out.replacingOccurrences(of: "&amp;", with: "&")
    }

    private static func regex(_ p: String) -> NSRegularExpression {
        try! NSRegularExpression(pattern: p, options: [.dotMatchesLineSeparators, .caseInsensitive])
    }

    static func firstMatch(_ p: String, _ s: String) -> String? {
        let ns = s as NSString
        guard let m = regex(p).firstMatch(in: s, range: NSRange(location: 0, length: ns.length)), m.numberOfRanges > 1 else { return nil }
        return ns.substring(with: m.range(at: 1))
    }

    static func allMatches(_ p: String, _ s: String) -> [String] {
        let ns = s as NSString
        return regex(p).matches(in: s, range: NSRange(location: 0, length: ns.length)).compactMap { m in
            m.numberOfRanges > 1 ? ns.substring(with: m.range(at: 1)) : nil
        }
    }

    static func cellMatches(_ tr: String) -> [(String, String)] {
        let ns = tr as NSString
        let re = regex(#"<td[^>]*class="([^"]*)"[^>]*>(.*?)</td>"#)
        return re.matches(in: tr, range: NSRange(location: 0, length: ns.length)).map { m in
            (ns.substring(with: m.range(at: 1)), ns.substring(with: m.range(at: 2)))
        }
    }

    static func groups(_ p: String, _ s: String) -> [String]? {
        let ns = s as NSString
        guard let m = try? NSRegularExpression(pattern: p).firstMatch(in: s, range: NSRange(location: 0, length: ns.length)) else { return nil }
        return (1..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : ns.substring(with: m.range(at: $0)) }
    }
}

// MARK: - 저장 형식

public enum MealCodec {
    public static func toObject(_ d: MealDay) -> JSONObject {
        let rows = JSONArray()
        for r in d.rows {
            let cells = JSONObject()
            for k in MealKind.allCases {
                guard let c = r.cells[k] else { continue }
                let items = JSONArray()
                for i in c.items {
                    let o = JSONObject().put("name", i.name)
                    if let p = i.price { _ = o.put("price", p) }
                    if i.noMeat { _ = o.put("noMeat", true) }
                    items.put(o)
                }
                let co = JSONObject().put("items", items).put("notes", JSONArray(c.notes))
                if let h = c.hours { _ = co.put("hours", h) }
                if let b = c.busy { _ = co.put("busy", b) }
                if let n = c.firstCorner { _ = co.put("firstCorner", n) }
                _ = cells.put(k.rawValue, co)
            }
            let ro = JSONObject().put("id", r.id).put("fixed", r.fixedMenu).put("cells", cells)
            if let p = r.phone { _ = ro.put("phone", p) }
            rows.put(ro)
        }
        return JSONObject().put("date", d.date.iso).put("fetchedAt", d.fetchedAt).put("rows", rows)
    }

    public static func fromObject(_ o: JSONObject) -> MealDay? {
        guard let date = DayDate.parse(o.optString("date")), let rows = o.optJSONArray("rows") else { return nil }
        var out: [MealRow] = []
        for i in 0..<rows.length() {
            guard let ro = rows.optJSONObject(i) else { continue }
            let id = ro.optString("id")
            if id.isEmpty { continue }
            var cells: [MealKind: MealCell] = [:]
            if let co = ro.optJSONObject("cells") {
                for k in MealKind.allCases {
                    guard let c = co.optJSONObject(k.rawValue) else { continue }
                    var items: [MealItem] = []
                    if let arr = c.optJSONArray("items") {
                        for j in 0..<arr.length() {
                            guard let io = arr.optJSONObject(j) else { continue }
                            items.append(MealItem(io.optString("name"), price: io.isNull("price") ? nil : io.optString("price"),
                                                  noMeat: io.optBoolean("noMeat")))
                        }
                    }
                    var notes: [String] = []
                    if let arr = c.optJSONArray("notes") { notes = (0..<arr.length()).map { arr.optString($0) } }
                    cells[k] = MealCell(items: items, hours: c.isNull("hours") ? nil : c.optString("hours"),
                                        busy: c.isNull("busy") ? nil : c.optString("busy"), notes: notes,
                                        firstCorner: c.isNull("firstCorner") ? nil : c.optInt("firstCorner"))
                }
            }
            out.append(MealRow(id: id, phone: ro.isNull("phone") ? nil : ro.optString("phone"), fixedMenu: ro.optBoolean("fixed"), cells: cells))
        }
        return MealDay(date: date, fetchedAt: o.optLong("fetchedAt"), rows: out)
    }
}

/// 받아 둔 하루 메뉴(prefs `meal_menu`, 키 `day:YYYY-MM-DD`). 7일 지난 날은 정리한다.
public final class MealMenuStore: @unchecked Sendable {
    public static let NAMESPACE = "meal_menu"
    /// 이만큼 지난 메뉴는 다시 받는다(오늘·앞날만).
    public static let MAX_AGE_MS: Int64 = 6 * 3_600_000
    /// 받기에 실패하면 이만큼은 다시 시도하지 않는다(앱을 자주 열어도 생협 사이트에 몰리지 않게).
    public static let FAIL_BACKOFF_MS: Int64 = 30 * 60_000
    static let KEEP_DAYS = 7

    private let prefs: KeyValueStore
    private let lock = NSLock()

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: MealMenuStore.NAMESPACE)) { self.prefs = prefs }

    public func day(_ date: DayDate) -> MealDay? {
        lock.withLock {
            guard let s = prefs.string("day:" + date.iso), let o = try? JSONObject(s) else { return nil }
            return MealCodec.fromObject(o)
        }
    }

    public func save(_ d: MealDay, today: DayDate) {
        lock.withLock {
            prefs.set(MealCodec.toObject(d).toString(), for: "day:" + d.date.iso)
            prefs.remove("failedAt")
            let oldest = today.plusDays(-Self.KEEP_DAYS)
            for k in prefs.keys() where k.hasPrefix("day:") {
                if let day = DayDate.parse(String(k.dropFirst(4))), day < oldest { prefs.remove(k) }
            }
        }
    }

    public func markFailed(nowMs: Int64) { lock.withLock { prefs.set(String(nowMs), for: "failedAt") } }

    public var failedAt: Int64 { lock.withLock { prefs.int64("failedAt") ?? 0 } }

    /// 다시 받아야 하는 날(지난날은 받지 않는다). 실패 직후([FAIL_BACKOFF_MS] 안)면 빈 목록.
    public func stale(_ days: [DayDate], today: DayDate, nowMs: Int64) -> [DayDate] {
        if nowMs - failedAt < Self.FAIL_BACKOFF_MS { return [] }
        return days.filter { d in
            guard d >= today else { return false }
            guard let cached = day(d) else { return true }
            return nowMs - cached.fetchedAt >= Self.MAX_AGE_MS
        }
    }

    /// 받아 둔 메뉴에 나온 식당 이름(새 식당을 고르기 목록에 보이려고).
    public func seenRestaurants() -> [String] {
        let days = lock.withLock { prefs.keys().filter { $0.hasPrefix("day:") }.sorted() }
        var out: [String] = []
        for k in days {
            guard let d = DayDate.parse(String(k.dropFirst(4))), let day = day(d) else { continue }
            for r in day.rows where !out.contains(r.id) { out.append(r.id) }
        }
        return out
    }

    public func clear() { lock.withLock { for k in prefs.keys() { prefs.remove(k) } } }
}

// MARK: - 설정

/// 학식 알림 설정(prefs `meal_settings`). 식당을 고르기 전에는 꺼져 있다.
public struct MealSettings: Hashable, Sendable {
    public var enabled: Bool
    /// 고른 식당 ID(고른 순서).
    public var restaurants: [String]
    /// 끼니별 켜기.
    public var mealOn: [MealKind: Bool]
    /// 끼니별 알림 시각(분, KST).
    public var mealMinutes: [MealKind: Int]

    public init(enabled: Bool = false, restaurants: [String] = [],
                mealOn: [MealKind: Bool] = Dictionary(uniqueKeysWithValues: MealKind.allCases.map { ($0, $0.defaultOn) }),
                mealMinutes: [MealKind: Int] = Dictionary(uniqueKeysWithValues: MealKind.allCases.map { ($0, $0.defaultMinutes) })) {
        self.enabled = enabled
        self.restaurants = restaurants
        self.mealOn = mealOn
        self.mealMinutes = mealMinutes
    }

    public func isOn(_ k: MealKind) -> Bool { mealOn[k] ?? k.defaultOn }
    public func minutes(_ k: MealKind) -> Int { min(max(mealMinutes[k] ?? k.defaultMinutes, 0), 1439) }

    /// 알림을 실제로 보낼 상태인가(켬 + 식당 하나 이상 + 끼니 하나 이상).
    public var active: Bool { enabled && !restaurants.isEmpty && MealKind.allCases.contains(where: isOn) }

    /// 설정 화면 요약 한 줄.
    public var summary: String {
        if !enabled || restaurants.isEmpty { return "꺼짐" }
        let meals = MealKind.allCases.filter(isOn).map { "\($0.label) \(MealText.time(minutes($0)))" }
        if meals.isEmpty { return "끼니를 고르지 않았어요" }
        let places = restaurants.count == 1 ? restaurants[0] : "\(restaurants[0]) 외 \(restaurants.count - 1)곳"
        return "\(places) · " + meals.joined(separator: ", ")
    }
}

/// 기존 사용자에게 한 번 묻는 창의 상태.
public enum MealPromptState: String, Sendable {
    /// 아직 묻지 않았다.
    case unasked = ""
    /// "나중에": [MealSettingsStore.snoozeUntil]이 지나면 다시 묻는다.
    case later
    /// "안 받을래요" 또는 첫 실행 안내에서 건너뜀: 다시 묻지 않는다(설정에서 켤 수 있다).
    case declined
    /// 식당을 골랐다.
    case chosen
}

public final class MealSettingsStore: @unchecked Sendable {
    public static let NAMESPACE = "meal_settings"
    /// "나중에"를 누르면 이만큼 뒤에 다시 묻는다.
    public static let SNOOZE_MS: Int64 = 3 * 86_400_000

    private let prefs: KeyValueStore

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: MealSettingsStore.NAMESPACE)) { self.prefs = prefs }

    public func load() -> MealSettings {
        var s = MealSettings()
        s.enabled = prefs.bool("enabled", default: false)
        if let raw = prefs.string("restaurants"), let arr = try? JSONArray(raw) {
            s.restaurants = (0..<arr.length()).map { arr.optString($0) }.filter { !$0.isEmpty }
        }
        for k in MealKind.allCases {
            s.mealOn[k] = prefs.bool(k.rawValue + "On", default: k.defaultOn)
            s.mealMinutes[k] = min(max(prefs.int(k.rawValue + "Minutes", default: k.defaultMinutes), 0), 1439)
        }
        return s
    }

    public func save(_ s: MealSettings) {
        prefs.set(s.enabled, for: "enabled")
        var seen = Set<String>()
        let unique = s.restaurants.filter { seen.insert($0).inserted }
        prefs.set(JSONArray(unique).toString(), for: "restaurants")
        for k in MealKind.allCases {
            prefs.set(s.isOn(k), for: k.rawValue + "On")
            prefs.set(s.minutes(k), for: k.rawValue + "Minutes")
        }
    }

    public var promptState: MealPromptState {
        get { MealPromptState(rawValue: prefs.string("prompt") ?? "") ?? .unasked }
        set { prefs.set(newValue.rawValue, for: "prompt") }
    }

    public var snoozeUntil: Int64 {
        get { prefs.int64("promptSnoozeUntil") ?? 0 }
        set { prefs.set(String(newValue), for: "promptSnoozeUntil") }
    }

    /// 식당을 골라 저장한다(고르면 켜고, 하나도 안 고르면 끈다). 묻는 창은 다시 뜨지 않는다.
    public func choose(_ restaurants: [String]) {
        var s = load()
        s.restaurants = restaurants
        s.enabled = !restaurants.isEmpty
        save(s)
        promptState = restaurants.isEmpty ? .declined : .chosen
    }

    public func snooze(nowMs: Int64) {
        promptState = .later
        snoozeUntil = nowMs + Self.SNOOZE_MS
    }

    public func decline() { promptState = .declined }

    /// 기존 사용자에게 묻는 창을 띄울 차례인가(아직 안 물었거나 "나중에" 기간이 지났고, 이미 켜 두지 않았을 때).
    public func shouldPrompt(nowMs: Int64) -> Bool {
        MealPromptLogic.shouldPrompt(promptState, snoozeUntil: snoozeUntil, alreadyActive: load().active, nowMs: nowMs)
    }
}

public enum MealPromptLogic {
    public static func shouldPrompt(_ state: MealPromptState, snoozeUntil: Int64, alreadyActive: Bool, nowMs: Int64) -> Bool {
        if alreadyActive { return false }
        switch state {
        case .unasked: return true
        case .later: return nowMs >= snoozeUntil
        case .declined, .chosen: return false
        }
    }
}

// MARK: - 알림 계획과 글

public enum MealText {
    /// "11:30"(24시간제).
    public static func time(_ minutes: Int) -> String { String(format: "%02d:%02d", minutes / 60, minutes % 60) }

    /// 알림 한 식당에 보일 메뉴 수(고정 메뉴판 가게는 더 줄인다).
    static let ITEMS_PER_PLACE = 4
    static let ITEMS_PER_FIXED = 2

    /// "학생회관식당: 핫커리치킨텐더 6,000원 · 콩나물밥&양념장 3,000원 (고기 없음) · 병천식순대국밥 6,000원 (11:00~14:30)".
    public static func line(_ row: MealRow, _ cell: MealCell) -> String {
        let corner = firstCorner(row, cell)
        let limit = corner != nil ? CORNER_ITEMS : row.fixedMenu ? ITEMS_PER_FIXED : ITEMS_PER_PLACE
        let named = cell.items.filter { !$0.name.isEmpty }
        let shown = corner ?? (named.isEmpty ? cell.items : named)
        var parts = shown.prefix(limit).map(\.display)
        if shown.count > limit { parts.append("외 \(shown.count - limit)개") }
        var s = "\(row.id): " + parts.joined(separator: " · ")
        if let h = cell.hours { s += " (\(h))" }
        return s
    }

    /// 홈 학식 카드의 한 식당에 보일 메뉴 수와 메뉴 이름 길이(Android `MealText.MAX_ITEMS`·`MAX_NAME`).
    static let HOME_ITEMS = 4
    static let HOME_NAME = 28

    /// 첫 코너만 보일 때의 상한(홈·알림).
    static let CORNER_ITEMS = 12

    /// 칸이 머리글로 시작하면(`<셀프코너> 7,700원`, `<뷔페> 6,500원`, `<식사>`) 그 첫 코너 전부(2026-12-02 사용자 요청):
    /// 값 있는 머리글은 꺾쇠 없이 맨 앞("셀프코너 7,700원"), 뒤 코너(주문식 메뉴·TAKE-OUT·교직원식당)는 뺀다.
    /// 고정 메뉴판 가게(버거운버거·공대간이식당·220동식당, 제목이 `*`), 머리글로 시작하지 않는 칸, 첫 코너가 빈 칸은 nil(예전 규칙).
    static func firstCorner(_ row: MealRow, _ cell: MealCell) -> [MealItem]? {
        guard !row.fixedMenu, let n = cell.firstCorner else { return nil }
        let items = cell.items.prefix(max(n, 0)).map { i -> MealItem in
            guard i.name.hasPrefix("<") && i.name.hasSuffix(">") else { return i }
            var x = i
            x.name = i.name.trimmingCharacters(in: CharacterSet(charactersIn: "<> "))
            return x
        }
        return items.isEmpty ? nil : Array(items)
    }

    /// 홈에 보일 메뉴(Android `MealText.shortItems`): 첫 코너([firstCorner]) 12개까지, 아니면 값 있는 메뉴 먼저, 없으면(뷔페 반찬) 앞에서부터 4개.
    /// 꺾쇠 머리글(`<+세미뷔페>`)은 값이 없으면 뺀다.
    public static func shortItems(_ row: MealRow, _ cell: MealCell) -> [MealItem] {
        if let corner = firstCorner(row, cell) { return Array(corner.prefix(CORNER_ITEMS)) }
        let priced = cell.items.filter { $0.price != nil }
        let plain = cell.items.filter { $0.price == nil && !($0.name.hasPrefix("<") && $0.name.hasSuffix(">")) }
        return Array((priced + plain).prefix(HOME_ITEMS))
    }

    /// 홈의 메뉴 한 줄: "커리 6,000원", 이름은 28자까지(가격·고기 없음 표시는 [MealItem.display]와 같다).
    public static func item(_ i: MealItem) -> String {
        var x = i
        x.name = i.name.kTake(HOME_NAME)
        return x.display
    }

    /// "오늘" / "내일" / "12/3".
    public static func dayLabel(_ date: DayDate, _ today: DayDate) -> String {
        if date == today { return "오늘" }
        if date == today.plusDays(1) { return "내일" }
        return "\(date.monthValue)/\(date.dayOfMonth)"
    }
}

public enum MealPlanner {
    /// 미리 예약하는 날 수(오늘 포함). 그 뒤 메뉴는 아직 안 올라왔을 때가 많다.
    public static let DAYS_AHEAD = 3

    /// 메뉴를 받아 둘 날(오늘부터 [DAYS_AHEAD]일).
    public static func daysToFetch(_ now: Date) -> [DayDate] {
        let today = ZoneClock.localDate(now, EtlLogic.kst)
        return (0..<DAYS_AHEAD).map { today.plusDays($0) }
    }

    /// 알림 tag(같은 날 같은 끼니는 하나).
    public static func tag(_ date: DayDate, _ kind: MealKind) -> String { "meal:\(date.iso):\(kind.rawValue)" }

    /// 그 날 그 끼니의 알림. 고른 식당 중 메뉴가 있는 곳이 하나도 없으면 nil(보내지 않는다).
    public static func notice(_ settings: MealSettings, _ day: MealDay, _ kind: MealKind, today: DayDate) -> Notice? {
        let rows = settings.restaurants.compactMap { id -> (MealRow, MealCell)? in
            guard let r = day.row(id), let c = r.cell(kind) else { return nil }
            return (r, c)
        }
        guard !rows.isEmpty else { return nil }
        let when: String
        switch day.date.epochDay - today.epochDay {
        case 0: when = "오늘"
        case 1: when = "내일"
        default: when = "\(day.date.monthValue)/\(day.date.dayOfMonth)(\(day.date.dayOfWeek.label))"
        }
        let lines = rows.map { MealText.line($0.0, $0.1) }
        let title = "\(when) \(kind.label) 메뉴예요"
        return Notice(.MEAL, title, lines[0], bigText: lines.count > 1 ? lines.joined(separator: "\n") : nil,
                      tag: tag(day.date, kind))
    }

    /// [now] 뒤 [until]까지 울릴 학식 알림. [days]는 받아 둔 메뉴(날짜 → 메뉴). 메뉴를 못 받은 날은 건너뛴다.
    /// 시각은 캠퍼스 시간(KST) 기준이다.
    public static func plan(_ settings: MealSettings, days: [DayDate: MealDay], now: Date, until: Date) -> [(at: Date, notice: Notice)] {
        guard settings.active else { return [] }
        let today = ZoneClock.localDate(now, EtlLogic.kst)
        var out: [(at: Date, notice: Notice)] = []
        for offset in 0..<DAYS_AHEAD {
            let date = today.plusDays(offset)
            guard let day = days[date] else { continue }
            for kind in MealKind.allCases where settings.isOn(kind) {
                let m = settings.minutes(kind)
                let at = ZoneClock.instant(date, m / 60, m % 60, 0, EtlLogic.kst)
                guard at > now, at <= until, let n = notice(settings, day, kind, today: date) else { continue }
                // 글의 "오늘/내일"은 울리는 날 기준으로 쓴다(울릴 때 보이는 글이므로 그날은 "오늘").
                out.append((at: at, notice: n))
            }
        }
        return out.sorted { $0.at < $1.at }
    }
}

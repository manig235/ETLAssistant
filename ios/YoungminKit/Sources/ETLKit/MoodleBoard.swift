import Foundation

/// Moodle 학교의 공지 게시판(연세대 LearnUs `mod/ubboard`, KAIST KLMS `mod/courseboard`) 화면을 읽는 순수 규칙(Kotlin `etl/MoodleBoard.kt`).
/// 네트워크·저장은 [MoodleNotices].
///
/// 웹 화면뿐이라(REST에 없음) 로그인 때 잡아 둔 웹 세션 쿠키로 GET한다. 이 파일은 그 GET이 갈 수 있는 주소([allowed]),
/// 목록([list])·글([article]) 화면 읽기, 세션 끝 판정([sessionEnded])만 한다.
/// 목록 GET은 조회수를 올리지 않고 글 GET은 1 올린다. 읽음 처리 POST(`action.php`)는 보내지 않는다.
public enum MoodleBoard {

    public static let MODULES: Set<String> = ["ubboard", "courseboard"]

    /// 과목의 게시판 모듈 하나.
    public struct Board: Equatable, Sendable {
        public let courseId: Int64
        public let cmid: Int64
        public let module: String
        public let name: String
        public func url(_ site: MoodleLogin.Site) -> String { "\(site.base)/mod/\(module)/view.php?id=\(cmid)" }
    }

    /// 이름에 "공지"·notice·announcement가 들어간 게시판.
    public static func isNotice(_ name: String) -> Bool {
        let n = name.lowercased()
        return n.contains("공지") || n.contains("notice") || n.contains("announcement")
    }

    /// `core_course_get_contents` 결과에서 공지 게시판(사용자에게 보이는 것만).
    public static func noticeBoards(_ courseId: Int64, _ contents: Any?) -> [Board] {
        var out: [Board] = []
        for section in MoodleCanvas.objects(contents as? JSONArray) {
            for m in MoodleCanvas.objects(section.optJSONArray("modules")) {
                let mod = MoodleCanvas.s(m, "modname"), name = MoodleCanvas.s(m, "name"), cmid = m.optLong("id")
                guard MODULES.contains(mod), cmid > 0, m.optBoolean("uservisible", true), isNotice(name),
                      !out.contains(where: { $0.cmid == cmid }) else { continue }
                out.append(Board(courseId: courseId, cmid: cmid, module: mod, name: name))
            }
        }
        return out
    }

    // MARK: 보낼 수 있는 주소

    private static let PATH_RE = KRegex("^/mod/(ubboard|courseboard)/([a-z_]{1,40}\\.php)$")
    private static let COURSEBOARD_ARTICLE = KRegex("^(article|content|read|detail)[a-z_]*\\.php$")
    private static let FORBIDDEN = ["action", "write", "delete", "edit", "modify", "reply", "comment", "save", "submit", "ajax", "upload", "download", "mark"]
    /// 쿼리에 올 수 있는 키(값은 숫자만). 그 밖의 키가 있으면 보내지 않는다.
    private static let QUERY_KEYS: Set<String> = ["id", "bwid", "aid", "wid", "articleid", "article_id", "postid", "no", "idx", "bid", "boardid", "cmid", "page", "ls"]
    private static let ID_KEYS = ["bwid", "articleid", "article_id", "aid", "wid", "postid", "idx", "no"]

    /// 그 학교 사이트 호스트 https의 게시판 목록·글 화면 GET만. 쿼리는 숫자 값의 정해진 키만.
    public static func allowed(_ raw: String, _ site: MoodleLogin.Site) -> Bool {
        guard let u = site.uri(raw), let m = PATH_RE.find(u.percentEncodedPath), m.value == u.percentEncodedPath else { return false }
        let mod = m.groupValues[1], file = m.groupValues[2]
        let okFile = file == "view.php" || (mod == "ubboard" ? file == "article.php" : COURSEBOARD_ARTICLE.matches(file) && !FORBIDDEN.contains { file.contains($0) })
        guard okFile, let q = query(u) else { return false }
        return q.allSatisfy { k, v in QUERY_KEYS.contains(k) && !v.isEmpty && v.allSatisfy { $0.isASCII && $0.isNumber } }
    }

    private static func query(_ u: URLComponents) -> [(String, String)]? {
        let q = (u.percentEncodedQuery ?? "").split(separator: "&").map(String.init).filter { !$0.isEmpty }
            .map { ($0.substringBefore("=").lowercased(), $0.contains("=") ? $0.substringAfter("=") : "") }
        return Set(q.map(\.0)).count == q.count ? q : nil
    }

    /// 글 주소면 (절대 주소, 글 번호). [allowed]이고 view.php가 아니며 글 번호 키가 있어야 한다.
    public static func articleRef(_ rawHref: String?, _ pageUrl: String, _ site: MoodleLogin.Site) -> (String, Int64)? {
        guard let href = rawHref?.kTrim, !href.isEmpty, !href.hasPrefix("#"), !href.lowercased().hasPrefix("javascript:"),
              var abs = EtlClient.resolve(pageUrl, href.replacingOccurrences(of: " ", with: "%20")) else { return nil }
        abs = abs.substringBefore("#")
        guard allowed(abs, site), !abs.substringBefore("?").hasSuffix("/view.php"), let u = URLComponents(string: abs), let q = query(u) else { return nil }
        let map = Dictionary(q, uniquingKeysWith: { a, _ in a })
        guard let id = ID_KEYS.lazy.compactMap({ map[$0].flatMap { Int64($0) } }).first, id > 0 else { return nil }
        return (abs, id)
    }

    // MARK: 세션 끝

    private static let LOGIN_PAGE = KRegex(
        #"<body[^>]*\bid\s*=\s*["']page-login|<form[^>]*\baction\s*=\s*["'][^"']*/login(/index|/ssologin)?\.php"#, .ignoreCase)

    /// 웹 세션이 끝났는가: 로그인 화면·학교 SSO로 가는 리다이렉트, 또는 200인데 로그인 화면.
    /// 그 밖의 리다이렉트·오류는 끝이 아니다(읽지 못함으로 다룬다).
    public static func sessionEnded(code: Int, location: String?, body: String?, pageUrl: String, _ site: MoodleLogin.Site) -> Bool {
        if (300...399).contains(code) {
            guard let loc = location?.kTrim, let abs = EtlClient.resolve(pageUrl, loc) else { return false }
            return isLoginUrl(abs, site)
        }
        return (200...299).contains(code) && body.map { LOGIN_PAGE.containsMatchIn($0) } == true
    }

    /// 로그인 화면 주소인가: 학교 SSO 호스트, 또는 사이트의 `/login/…`·`login.php`. 앱 안 학교 브라우저(`MoodleBrowse`)도 같은 규칙.
    public static func isLoginUrl(_ abs: String, _ site: MoodleLogin.Site) -> Bool {
        guard let u = URLComponents(string: abs) else { return false }
        if u.host?.lowercased() != site.host.lowercased() { return site.isSso(u.host) }
        let path = u.percentEncodedPath.lowercased()
        return path.contains("/login/") || path.hasSuffix("/login.php")
    }

    // MARK: 목록

    /// 목록 한 줄. [date]는 KST 날짜(모르면 nil).
    public struct Row: Equatable, Sendable {
        public let id: Int64
        public let title: String
        public let writer: String?
        public let date: DayDate?
        public let url: String
        public init(id: Int64, title: String, writer: String?, date: DayDate?, url: String) {
            self.id = id
            self.title = title
            self.writer = writer
            self.date = date
            self.url = url
        }
    }

    public enum Col: CaseIterable {
        case date, views, file, title, writer, num
        var words: [String] {
            switch self {
            case .date: return ["날짜", "작성일", "등록일", "게시일", "일자", "date", "posted"]
            case .views: return ["조회", "views", "view", "hits", "hit"]
            case .file: return ["첨부", "파일", "file", "attach"]
            case .title: return ["제목", "title", "subject"]
            case .writer: return ["작성자", "글쓴이", "writer", "author", "name", "이름"]
            case .num: return ["번호", "no", "no.", "순번", "#", "num"]
            }
        }
        var exact: Bool { self == .num }
    }

    private static let COL_STRIP = KRegex("[\\s:：|]")

    /// 머리글 칸 글의 열 종류(짧은 글만).
    public static func col(_ text: String) -> Col? {
        let t = COL_STRIP.replace(text.lowercased(), "")
        if t.isEmpty || t.kLength > 12 { return nil }
        return Col.allCases.first { c in c.words.contains { c.exact ? t == $0 : t.contains($0) } }
    }

    /// 머리글이 없을 때의 연세대 ubboard 열.
    private static let UBBOARD_COLS: [Col?] = [.num, .title, .writer, .date, .views]

    /// 목록 화면의 글 줄(1쪽만). 목록 표를 못 찾으면 nil(조용히 비우지 않고 "읽지 못했어요"로 다룬다). 글이 없는 게시판은 빈 목록.
    public static func list(_ html: String, _ pageUrl: String, _ site: MoodleLogin.Site, today: DayDate) -> [Row]? {
        let root = Html.parse(html)
        let tables = stableSorted(root.elements().filter { $0.tag == "table" }) { $0.classes.contains("ubboard_table") && !$1.classes.contains("ubboard_table") }
        var found: [Row]?
        for t in tables {
            let rows = t.elements().filter { r in r.tag == "tr" && r.ancestors().first(where: { $0.tag == "table" }) === t }
            let header = rows.first { r in cells(r).contains { $0.tag == "th" } }
            var cols: [Col?]? = header.map { h in cells(h).map { col($0.text()) } }
            if let c = cols, !c.contains(.title) { cols = nil }
            if cols == nil && t.classes.contains("ubboard_table") { cols = UBBOARD_COLS }
            guard let cols else { continue }
            // 머리글만 맞는 다른 표(글 링크 없음) 뒤에 진짜 목록이 있을 수 있어, 글이 있는 표를 먼저 쓴다.
            var got: [Row] = []
            for r in rows where r !== header {
                if let row = row(r, cols, pageUrl, site, today), !got.contains(where: { $0.id == row.id }) { got.append(row) }
            }
            if !got.isEmpty { return got }
            if found == nil { found = got }
        }
        return found
    }

    private static func cells(_ row: Html.Node) -> [Html.Node] {
        row.kids.compactMap { if case .node(let n) = $0, n.tag == "td" || n.tag == "th" { return n } else { return nil } }
    }

    private static func row(_ r: Html.Node, _ cols: [Col?], _ pageUrl: String, _ site: MoodleLogin.Site, _ today: DayDate) -> Row? {
        let cs = cells(r)
        func at(_ c: Col) -> Html.Node? { cols.firstIndex(of: c).flatMap { $0 < cs.count ? cs[$0] : nil } }
        let titleCell = at(.title) ?? r
        var hit: (Html.Node, (String, Int64))?
        for a in (titleCell.elements() + r.elements()) where a.tag == "a" {
            if let ref = articleRef(a.attrs["href"], pageUrl, site) { hit = (a, ref); break }
        }
        guard let (anchor, ref) = hit else { return nil }
        var title = anchor.text()
        if title.isEmpty { title = titleCell.text() }
        title = title.kTake(300)
        if title.isEmpty { title = "(제목 없음)" }
        let writer = at(.writer).map { unlabel($0.text()).kTake(60) }.flatMap { $0.isEmpty ? nil : $0 }
        return Row(id: ref.1, title: title, writer: writer, date: at(.date).flatMap { date($0.text(), today: today) }, url: ref.0)
    }

    private static let YMD = KRegex("((?:19|20)?\\d{2})\\s*[-./]\\s*(\\d{1,2})\\s*[-./]\\s*(\\d{1,2})")
    private static let MD = KRegex("^(\\d{1,2})\\s*[-./]\\s*(\\d{1,2})\\.?$")
    private static let HM = KRegex("(\\d{1,2}):(\\d{2})")

    private static func day(_ y: Int, _ m: Int, _ d: Int) -> DayDate? { DayDate(year: y, month: m, day: d) }

    /// KST 그날 h:mi.
    static func kst(_ d: DayDate, _ h: Int, _ mi: Int) -> Date {
        Date(timeIntervalSince1970: TimeInterval(d.epochDay * 86_400 + Int64(h * 3600 + mi * 60) - 9 * 3600))
    }

    /// "2026-12-05", "2026.12.05", "26-12-05", "12-05"(올해, 미래면 작년), "14:30"(오늘).
    public static func date(_ text: String, today: DayDate) -> DayDate? {
        let t = text.kTrim
        if let m = YMD.find(t) {
            var y = Int(m.groupValues[1]) ?? 0
            if y < 100 { y += 2000 }
            return day(y, Int(m.groupValues[2]) ?? 0, Int(m.groupValues[3]) ?? 0)
        }
        if let m = MD.find(t), m.value == t {
            guard let d = day(today.year, Int(m.groupValues[1]) ?? 0, Int(m.groupValues[2]) ?? 0) else { return nil }
            return d > today ? day(today.year - 1, d.month, d.day) : d
        }
        if let m = HM.find(t), m.value == t { return today }
        return nil
    }

    /// 날짜와 시각(KST). 시각이 없으면 nil.
    public static func dateTime(_ text: String, today: DayDate) -> Date? {
        guard let d = date(text, today: today), let hm = HM.find(text),
              let h = Int(hm.groupValues[1]), let mi = Int(hm.groupValues[2]), h < 24, mi < 60 else { return nil }
        return kst(d, h, mi)
    }

    private static let LABEL = KRegex("^(작성자|글쓴이|작성일|등록일|날짜|조회수?|writer|author|date|hits?|views?)\\s*[:：]?\\s*", .ignoreCase)
    private static func unlabel(_ s: String) -> String { LABEL.replace(s.kTrim, "").kTrim }

    // MARK: 글

    /// 글 화면의 제목·작성자·게시 시각·본문 글.
    public struct Article: CustomStringConvertible, Sendable {
        public let title: String?
        public let writer: String?
        public let postedAt: Date?
        public let text: String
        public var description: String { "Article(\(text.count)자)" } // 값이 로그에 섞이지 않게
    }

    private static let BODY_CLASSES = ["text_to_html", "board_content", "article_content", "view_content", "content"]

    /// 본문을 못 찾으면 nil. 연세대: `div.ubboard_view > div.well` 안 `div.subject`, `div.info > div.writer|div.date`, `div.content > div.text_to_html`.
    public static func article(_ html: String, today: DayDate, maxChars: Int = MAX_TEXT) -> Article? {
        let root = Html.parse(html)
        let all = root.elements()
        let view = all.first { e in e.classes.contains { $0.hasSuffix("board_view") } }
            ?? all.first { $0.attrs["role"] == "main" || $0.attrs["id"] == "region-main" } ?? root
        let inView = view.elements()
        guard let body = BODY_CLASSES.lazy.compactMap({ name in inView.first { $0.has([name]) } }).first else { return nil }
        let outside = inView.filter { e in !([e] + e.ancestors()).contains { $0 === body } }
        func pick(_ names: [String]) -> String? {
            outside.first { $0.has(names) }.map { unlabel($0.text()) }.flatMap { $0.isEmpty ? nil : $0 }
        }
        return Article(title: pick(["subject", "title"])?.kTake(300), writer: pick(["writer", "author"])?.kTake(60),
                       postedAt: pick(["date"]).flatMap { dateTime($0, today: today) }, text: Html.blockText(body).kTake(maxChars))
    }

    public static let MAX_TEXT = 4000

    // MARK: Canvas 모양

    /// Canvas 공지 모양(`SnapshotFetcher.mapAnnouncements`·`Queries.announcementRows`가 읽는 키). 본문을 열지 않았으면 message는 빈 글.
    /// 게시 시각은 본문을 열었으면 그 시각, 아니면 목록 날짜의 0시(KST), 날짜도 모르면 null.
    public static func canvas(_ row: Row, _ courseId: Int64, body: String?, postedAt: Date?) -> JSONObject {
        let at = postedAt ?? row.date.map { kst($0, 0, 0) }
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return JSONObject().put("id", row.id).put("title", row.title).put("message", body ?? "")
            .put("posted_at", at.map { f.string(from: $0) } ?? JSONObject.NULL)
            .put("context_code", "course_\(courseId)").put("html_url", row.url)
            .put("author", JSONObject().put("display_name", row.writer ?? JSONObject.NULL))
    }

    // MARK: 아주 작은 HTML 트리

    public enum Html {
        public enum Kid { case node(Node), text(String) }

        public final class Node {
            public let tag: String
            public let attrs: [String: String]
            public weak var parent: Node?
            public var kids: [Kid] = []
            init(_ tag: String, _ attrs: [String: String], _ parent: Node?) {
                self.tag = tag
                self.attrs = attrs
                self.parent = parent
            }
            public var classes: [String] { (attrs["class"] ?? "").split(whereSeparator: { $0.isWhitespace }).map(String.init) }
            func has(_ names: [String]) -> Bool { classes.contains { names.contains($0.lowercased()) } }
            /// 자신과 모든 자손(문서 순서).
            public func elements() -> [Node] {
                var out: [Node] = [self]
                for k in kids { if case .node(let n) = k { out += n.elements() } }
                return out
            }
            func ancestors() -> [Node] {
                var out: [Node] = []
                var p = parent
                while let n = p { out.append(n); p = n.parent }
                return out
            }
            /// 보이는 글(공백 하나로).
            public func text() -> String {
                var parts: [String] = []
                func walk(_ n: Node) { for k in n.kids { switch k { case .node(let c): walk(c); case .text(let t): parts.append(t) } } }
                walk(self)
                return WS.replace(parts.joined(separator: " "), " ").kTrim
            }
        }

        static let WS = KRegex("\\s+")
        private static let TOKEN = try! NSRegularExpression(
            pattern: #"<!--.*?-->|<(/?)([A-Za-z][A-Za-z0-9-]*)((?:[^>"']|"[^"]*"|'[^']*')*)>|<[!?][^>]*>|[^<]+|<"#, options: [.dotMatchesLineSeparators])
        private static let ATTR = KRegex(#"([A-Za-z_:@][-A-Za-z0-9_:.@]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?"#)
        private static let VOID: Set<String> = ["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"]
        private static let RAW: Set<String> = ["script", "style", "textarea", "template", "noscript"]
        private static let IMPLIED: [String: (Set<String>, Set<String>)] = [
            "td": (["td", "th"], ["tr", "table"]),
            "th": (["td", "th"], ["tr", "table"]),
            "tr": (["tr"], ["table", "tbody", "thead", "tfoot"]),
            "thead": (["thead", "tbody", "tfoot"], ["table"]),
            "tbody": (["thead", "tbody", "tfoot"], ["table"]),
            "li": (["li"], ["ul", "ol"]),
            "p": (["p"], ["div", "td", "li", "table"]),
        ]

        /// 스크립트·스타일 본문은 버린다. 닫는 태그가 빠진 td·tr·li·p는 짐작해 닫는다.
        public static func parse(_ html: String) -> Node {
            let root = Node("#root", [:], nil)
            var cur = root
            let ns = html as NSString
            var pos = 0
            while pos < ns.length {
                guard let m = TOKEN.firstMatch(in: html, range: NSRange(location: pos, length: ns.length - pos)) else { break }
                pos = m.range.location + m.range.length
                func g(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : ns.substring(with: m.range(at: i)) }
                let value = ns.substring(with: m.range)
                let tag = g(2).lowercased()
                if tag.isEmpty {
                    if !value.hasPrefix("<") { cur.kids.append(.text(decode(value))) }
                } else if g(1) == "/" {
                    var n: Node? = cur
                    while let x = n, x.tag != tag { n = x.parent }
                    if let open = n, let p = open.parent { cur = p }
                } else {
                    if let (targets, stops) = IMPLIED[tag] {
                        var n: Node? = cur
                        while let x = n, !stops.contains(x.tag) {
                            if targets.contains(x.tag) { if let p = x.parent { cur = p }; break }
                            n = x.parent
                        }
                    }
                    let raw = g(3)
                    let node = Node(tag, attrs(raw), cur)
                    cur.kids.append(.node(node))
                    if RAW.contains(tag) {
                        let end = ns.range(of: "</\(tag)", options: .caseInsensitive, range: NSRange(location: pos, length: ns.length - pos))
                        if end.location == NSNotFound { pos = ns.length } else {
                            let gt = ns.range(of: ">", range: NSRange(location: end.location, length: ns.length - end.location))
                            pos = gt.location == NSNotFound ? ns.length : gt.location + 1
                        }
                    } else if !VOID.contains(tag) && !raw.trimmingCharacters(in: .whitespacesAndNewlines).hasSuffix("/") {
                        cur = node
                    }
                }
            }
            return root
        }

        private static func attrs(_ raw: String) -> [String: String] {
            var out: [String: String] = [:]
            for a in ATTR.findAll(raw) {
                let v = a.groups.count > 2 ? (a.groups[2] ?? a.groups[3] ?? a.groups[4] ?? "") : ""
                out[a.groupValues[1].lowercased()] = decode(v)
            }
            return out
        }

        private static let ENTITY = KRegex("&(#[xX]?[0-9A-Fa-f]{1,6}|[A-Za-z]{2,8});")
        static func decode(_ s: String) -> String {
            ENTITY.replace(s) { e in
                let n = e.groupValues[1]
                switch n {
                case "amp": return "&"
                case "lt": return "<"
                case "gt": return ">"
                case "quot": return "\""
                case "apos": return "'"
                case "nbsp": return " "
                default:
                    guard n.hasPrefix("#") else { return " " }
                    let hex = n.dropFirst().first.map { $0 == "x" || $0 == "X" } ?? false
                    let digits = hex ? String(n.dropFirst(2)) : String(n.dropFirst())
                    guard let v = UInt32(digits, radix: hex ? 16 : 10), let u = Unicode.Scalar(v) else { return " " }
                    return String(Character(u))
                }
            }
        }

        private static let BLOCK: Set<String> = ["p", "div", "br", "li", "tr", "table", "ul", "ol", "blockquote", "pre", "h1", "h2", "h3", "h4", "h5", "h6", "hr"]
        private static let MANY_LINES = KRegex("\n{3,}")

        /// 줄 바꿈을 살린 글(블록 태그마다 줄, 빈 줄은 하나까지).
        public static func blockText(_ n: Node) -> String {
            var sb = ""
            func walk(_ x: Node) {
                for k in x.kids {
                    switch k {
                    case .node(let c) where c.tag == "br": sb += "\n"
                    case .node(let c):
                        if BLOCK.contains(c.tag) { sb += "\n" }
                        walk(c)
                        if BLOCK.contains(c.tag) { sb += "\n" }
                    case .text(let t): sb += t
                    }
                }
            }
            walk(n)
            let lines = sb.components(separatedBy: "\n").map { WS.replace($0, " ").kTrim }
            return MANY_LINES.replace(lines.joined(separator: "\n"), "\n\n").kTrim
        }
    }
}

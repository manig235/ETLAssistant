import CryptoKit
import Foundation

/// 서강대학교 eClass(ILOS) 화면 조각을 읽는 순수 규칙(Kotlin `etl/IlosParse.kt`). [IlosBackend]가 쓴다.
///
/// 근거는 학생 브라우저에서 뜬 화면의 **골격만**(태그·class·속성 이름, 글은 길이만) 담은 보고서 두 개(2026-12-19)다. 실제 글자·값은 본 적이 없어
/// 선택자는 class 이름과 href·id 모양으로 찾고, 날짜는 정규식으로 넓게 읽고, 못 읽은 칸은 빼고 나머지를 돌려준다. 규칙 표는 `docs/sogang.md`.
/// 결과의 [description]에는 글 내용을 넣지 않는다(로그에 섞이지 않게).
public enum IlosParse {
    typealias Node = MoodleBoard.Html.Node

    private static func has(_ n: Node, _ cls: String) -> Bool { n.classes.contains(cls) }
    /// 자손(자신 제외) 중 그 class가 있는 첫 요소.
    private static func find(_ n: Node, _ cls: String) -> Node? { n.elements().dropFirst().first { has($0, cls) } }
    private static func textOf(_ n: Node, _ cls: String) -> String? { find(n, cls).map { $0.text() }.flatMap { $0.isEmpty ? nil : $0 } }
    private static func isDigits(_ s: String) -> Bool { s.allSatisfy { $0.isASCII && $0.isNumber } }

    // MARK: 세션

    /// 화면을 다시 로그인 화면으로 보내는 스크립트(`window.top.location.href="/ilos/main/member/login_form.acl"`, 익명 GET으로 확인).
    private static let LOGIN_SCRIPT = KRegex("location\\.href\\s*=\\s*[\"'][^\"']*login_form\\.acl", .ignoreCase)

    /// 세션이 끝난 응답인가(→ 다시 로그인). 익명 요청으로 본 세 모양: 화면·조각은 200 + 로그인 화면으로 보내는 짧은 스크립트,
    /// JSON 요청은 200 + `{"isError":true,"messageCode":"E_NOSESSION"}`, 그리고 로그인·SAINT로 보내는 리다이렉트(짐작).
    public static func sessionEnded(code: Int, location: String?, body: String?) -> Bool {
        if (300...399).contains(code) {
            let loc = (location ?? "").lowercased()
            return loc.contains("login") || loc.contains("/ilos/lo/") || loc.contains("saint.") || loc.isEmpty
        }
        guard let b = body else { return false }
        if LOGIN_SCRIPT.containsMatchIn(b) { return true }
        return jsonMessageCode(b) == "E_NOSESSION"
    }

    /// JSON 응답의 `messageCode`(JSON이 아니면 nil).
    public static func jsonMessageCode(_ body: String) -> String? { json(body)?.optString("messageCode").nilIfEmpty }

    public static func json(_ body: String) -> JSONObject? { try? JSONObject(body.kTrim) }

    // MARK: 과목(메인 화면)

    public struct Course: Sendable, CustomStringConvertible {
        public let kj: String
        public let name: String
        public let code: String?
        public let professor: String?
        public let year: String?
        public let termCode: String?
        public let termText: String?
        public var description: String { "Course(kj \(kj.count)자)" }
    }

    private static let KJ_RE = KRegex("[A-Za-z0-9_-]{4,40}")
    private static let YEAR_RE = KRegex("(19|20)\\d{2}")
    private static let SEASON_TEXT = KRegex("[12]\\s*학기|하계|동계|여름|겨울")
    private static let WS = KRegex("\\s+")

    /// 메인(`/ilos/main/main_form.acl`)의 수강 과목 카드: `a.sub_open[kj][kj_year][kj_term]`(onclick `eclassRoom(…)`) 안 `div.card_title`(과목명, 없으면 a의 title),
    /// `div.card_info`(과목 코드로 짐작), `div.card_text`(교수로 짐작). 카드는 `div.term_wrap` 안에 있고 그 `p.container_subtitle`이 학기 글.
    public static func courses(_ html: String) -> [Course] {
        let root = MoodleBoard.Html.parse(html)
        var out: [Course] = []
        for a in root.elements() where a.tag == "a" {
            guard let raw = a.attrs["kj"], !raw.kIsBlank else { continue }
            let kj = raw.kTrim
            guard KJ_RE.matches(kj), !out.contains(where: { $0.kj == kj }) else { continue }
            guard let name = textOf(a, "card_title") ?? a.attrs["title"]?.kTrim.nilIfEmpty else { continue }
            let block = a.ancestors().first { has($0, "term_wrap") }
            out.append(Course(kj: kj, name: name.kTake(200), code: textOf(a, "card_info")?.kTake(60), professor: textOf(a, "card_text")?.kTake(60),
                              year: a.attrs["kj_year"]?.kTrim.nilIfEmpty.flatMap { YEAR_RE.matches($0) ? $0 : nil },
                              termCode: a.attrs["kj_term"]?.kTrim.nilIfEmpty?.kTake(4),
                              termText: block.flatMap { textOf($0, "container_subtitle") }?.kTake(30)))
        }
        return out
    }

    /// Canvas `term.name`([EtlLogic.termRank]가 읽는 "2026년 2학기"). 화면의 학기 글이 학기 낱말이면 그것, 아니면 kj_term 코드(1·2, 짐작: 3·S 하계, 4·W 동계).
    public static func termName(_ year: String?, _ code: String?, _ text: String?) -> String? {
        guard let y = year else { return nil }
        if let m = SEASON_TEXT.find(text ?? "") { return "\(y)년 \(WS.replace(m.value, ""))" }
        let season: String?
        switch code?.uppercased() {
        case "1": season = "1학기"
        case "2": season = "2학기"
        case "3", "S": season = "하계"
        case "4", "W": season = "동계"
        default: season = nil
        }
        guard let season else { return "\(y)년" }
        return "\(y)년 \(season)"
    }

    // MARK: 강의실 들어가기

    private static let CODE_RE = KRegex("[A-Za-z0-9_]{1,40}")

    /// `eclass_room2.acl` JSON 응답: 성공이면 nil, 실패면 짧은 분류(오류 문구는 서버 글이라 그대로 쓰지 않는다).
    public static func enterError(_ body: String) -> String? {
        guard let o = json(body) else { return "not-json" }
        guard o.optBoolean("isError", false) else { return nil }
        let code = o.optString("messageCode")
        return CODE_RE.matches(code) ? code : "error"
    }

    // MARK: 주차별 활동(과제·강의자료)

    public struct Activity: Sendable, CustomStringConvertible {
        public let type: String
        public let num: String
        public let week: Int?
        public let title: String
        public let submitted: Bool
        public let attachments: Int
        public let unread: Bool
        public var isReport: Bool { type.hasPrefix("report") }
        public var description: String { "Activity(\(type), \(num.count)자리)" }
    }

    private static let ACTIVITY_ID = KRegex("^class_menu_([a-z0-9_]+?)_([A-Za-z0-9]+)$")
    private static let WEEK_CLASS = KRegex("^week_(\\d{1,2})$")
    private static let CALL_ARGS = KRegex("viewActivityPage\\s*\\(([^)]*)\\)")

    /// `activity_list.acl` 조각의 활동: `a#class_menu_<종류>_<번호>.activity.activity_<종류>.week_N[.not_submit]`.
    /// 제출(과제)·완료 여부는 `not_submit` class가 없고 안에 `div.submit_check`가 있을 때만 참(둘 다 아니면 미제출로 본다: 마감 알림을 놓치는 것보다 낫다).
    /// 첨부 수는 `div.activity_attach_container div.file`의 숫자. 번호가 숫자가 아니면 onclick `viewActivityPage(…)`의 첫 숫자 인자.
    public static func activities(_ html: String) -> [Activity] {
        let root = MoodleBoard.Html.parse(html)
        var out: [Activity] = []
        for a in root.elements() where a.tag == "a" && has(a, "activity") {
            let m = ACTIVITY_ID.find(a.attrs["id"] ?? "")
            guard let type = m?.groupValues[1] ?? a.classes.first(where: { $0.hasPrefix("activity_") }).map({ String($0.dropFirst("activity_".count)) }) else { continue }
            let fromId = m.map { $0.groupValues[2] }.flatMap { isDigits($0) ? $0 : nil }
            let fromCall = CALL_ARGS.find(a.attrs["onclick"] ?? "").flatMap { c in
                c.groupValues[1].split(separator: ",", omittingEmptySubsequences: false)
                    .map { String($0).kTrim.trimmingCharacters(in: CharacterSet(charactersIn: "'\"")) }
                    .first { !$0.isEmpty && $0.count <= 18 && isDigits($0) }
            }
            guard let num = fromId ?? fromCall, let title = textOf(a, "activity_title") else { continue }
            guard !out.contains(where: { $0.type == type && $0.num == num }) else { continue }
            let week = a.classes.lazy.compactMap { c in WEEK_CLASS.find(c).flatMap { Int($0.groupValues[1]) } }.first
            let done = !has(a, "not_submit") && find(a, "submit_check") != nil
            let files = find(a, "activity_attach_container").flatMap { find($0, "file") }
                .flatMap { Int(String($0.text().filter { $0.isASCII && $0.isNumber }.prefix(4))) } ?? 0
            let unread = find(a, "activity_title").map { has($0, "unread") } ?? false
            out.append(Activity(type: type, num: num, week: week, title: title.kTake(300), submitted: done, attachments: files, unread: unread))
        }
        return out
    }

    // MARK: 날짜

    /// 시·분(Kotlin `LocalTime`).
    public struct Time: Equatable, Sendable {
        public let hour: Int
        public let minute: Int
        public init(_ hour: Int, _ minute: Int) { self.hour = hour; self.minute = minute }
    }

    /// 날짜 + (있으면) 시각.
    public struct DateTime: Equatable, Sendable {
        public let day: DayDate
        public let time: Time?
        public init(_ day: DayDate, _ time: Time?) { self.day = day; self.time = time }
    }

    private static let YMD = KRegex("((?:19|20)\\d{2})\\s*[-./년]\\s*(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2})\\s*일?")
    private static let HM = KRegex("^[\\s.]*(?:\\([^)]{1,6}\\)\\s*)?(오전|오후|AM|PM|am|pm)?\\s*(\\d{1,2})\\s*[:시]\\s*(\\d{2})?(?:\\s*[:분]\\s*\\d{2})?\\s*(초)?\\s*(AM|PM|am|pm)?")

    /// 글 속 날짜(+시각)들을 앞에서부터. "2026.12.10 오후 3:21", "2026-12-10 15:21:30", "2026년 12월 10일 (목) 23:59", "2026.12.10"(시각 없음 → nil 시각).
    public static func dateTimes(_ text: String) -> [DateTime] {
        YMD.findAll(text).compactMap { m -> DateTime? in
            let g = m.groupValues
            guard let y = Int(g[1]), let mo = Int(g[2]), let d = Int(g[3]), let day = DayDate(year: y, month: mo, day: d) else { return nil }
            let rest = String(text[m.range.upperBound...]).kTake(24)
            var time: Time?
            if let h = HM.find(rest) {
                let hg = h.groupValues
                var hour = Int(hg[2]) ?? 0
                let minute = Int(hg[3].isEmpty ? "0" : hg[3]) ?? 0
                let ap = (hg[1].isEmpty ? hg[5] : hg[1]).lowercased()
                if (ap == "오후" || ap == "pm") && hour < 12 { hour += 12 }
                if (ap == "오전" || ap == "am") && hour == 12 { hour = 0 }
                if (0...23).contains(hour) && (0...59).contains(minute) { time = Time(hour, minute) }
            }
            return DateTime(day, time)
        }
    }

    /// 날짜를 KST 시각으로. 시각이 없으면 [endOfDay]면 23:59:59, 아니면 0시.
    public static func instant(_ d: DateTime, endOfDay: Bool) -> Date {
        if let t = d.time { return d.day.atTime(t.hour, t.minute) }
        return endOfDay ? d.day.atTime(23, 59, 59) : d.day.startOfDay
    }

    // MARK: 보기 화면(과제·공지)

    /// 첨부 목록(`efile_list.acl`)을 부를 때 화면 스크립트가 보내는 칸. CONTENT_SEQ가 없으면 nil.
    public struct EfileParams: Sendable, CustomStringConvertible {
        public let fields: [String: String]
        public var description: String { "EfileParams(\(IlosParse.EFILE_KEYS.filter { fields[$0] != nil }))" }
    }

    public static let EFILE_KEYS = ["ud", "ky", "pf_st_flag", "CONTENT_SEQ", "TURNITIN_SEQ"]
    private static let VALUE_RE = KRegex("[A-Za-z0-9_.@-]*")
    private static let EFILE_SCRIPT: [String: KRegex] = Dictionary(uniqueKeysWithValues: EFILE_KEYS.map { key in
        (key, KRegex("(?<![A-Za-z0-9_])[\"']?\(key)[\"']?\\s*:\\s*(?:\"([^\"]*)\"|'([^']*)'|([A-Za-z0-9_-]+))"))
    })

    /// 보기 화면의 첨부 목록 인자: 같은 이름의 hidden input 값, 없으면 스크립트의 `KEY: "값"`/`KEY: 값`(첫 번째).
    /// shortcut: 과제 화면에는 내 제출 파일(`tbody_submit_file`)용 호출도 있을 수 있어 첫 호출을 과제 첨부로 본다, 실측으로 다르면 호출 순서·이름으로 가른다.
    public static func efileParams(_ html: String) -> EfileParams? {
        efileParams(html, MoodleBoard.Html.parse(html))
    }

    static func efileParams(_ html: String, _ root: Node) -> EfileParams? {
        var out: [String: String] = [:]
        let inputs = root.elements().filter { $0.tag == "input" }
        for key in EFILE_KEYS {
            let input = inputs.first { $0.attrs["name"] == key || $0.attrs["id"] == key }?.attrs["value"]
            let value = input ?? EFILE_SCRIPT[key]?.find(html).map { m in (1...3).map { m.groupValues[$0] }.first { !$0.isEmpty } ?? "" }
            if let value, value.count <= 200, VALUE_RE.matches(value) { out[key] = value }
        }
        guard let seq = out["CONTENT_SEQ"], !seq.isEmpty else { return nil }
        return EfileParams(fields: out)
    }

    public struct Detail: Sendable, CustomStringConvertible {
        public let title: String?
        public let start: Date?
        public let due: Date?
        public let points: Double?
        public let text: String
        public let efile: EfileParams?
        public var description: String { "Detail(마감 \(due != nil), 본문 \(text.count)자)" }
    }

    /// 표(`table.bbsview`)의 `th`→`td` 글.
    private static func rows(_ root: Node) -> [(String, String)] {
        root.elements().filter { $0.tag == "tr" }.compactMap { tr -> (String, String)? in
            let inner = tr.elements().dropFirst()
            guard let th = inner.first(where: { $0.tag == "th" }), let td = inner.first(where: { $0.tag == "td" }) else { return nil }
            return (th.text(), td.text())
        }
    }

    private static func body(_ root: Node) -> String {
        root.elements().first { has($0, "editor_content") }.map { MoodleBoard.Html.blockText($0) }.map { $0.kTake(MAX_TEXT) } ?? ""
    }

    private static func title(_ root: Node) -> String? {
        root.elements().first { has($0, "view_title") }.map { $0.text() }.flatMap { $0.isEmpty ? nil : $0.kTake(300) }
    }

    private static let POINTS = KRegex("(\\d{1,4}(?:\\.\\d{1,2})?)\\s*점")
    private static let DUE_LABEL = KRegex("마감|종료|기한|due|deadline", .ignoreCase)

    /// 과제 보기(`report_view_form.acl?RT_SEQ=…`): 제목 `div.view_title span`, 표의 칸 이름으로 기간을 읽는다.
    /// "마감·종료·기한"이 든 칸의 마지막 날짜 = 마감, "시작" 칸 = 시작, "기간" 칸(지각 칸 제외)에 날짜가 둘 이상이면 앞 = 시작·뒤 = 마감.
    /// 배점은 "배점·만점" 칸의 "N점". 본문은 첫 `div.editor_content`(과제 설명, 제출 칸은 뒤에 있다).
    public static func report(_ html: String) -> Detail {
        let root = MoodleBoard.Html.parse(html)
        var start: Date?
        var due: Date?
        var points: Double?
        for (label, value) in rows(root) {
            let l = WS.replace(label, "")
            if l.contains("지각") || l.lowercased().contains("late") { continue }
            let dates = dateTimes(value)
            if DUE_LABEL.containsMatchIn(l) {
                if let last = dates.last { due = instant(last, endOfDay: true) }
            } else if l.contains("기간") && dates.count >= 2 {
                if start == nil { start = instant(dates[0], endOfDay: false) }
                if due == nil { due = instant(dates[1], endOfDay: true) }
            } else if l.contains("시작") {
                if let first = dates.first { start = instant(first, endOfDay: false) }
            } else if l.contains("배점") || l.contains("만점") {
                points = POINTS.find(value).flatMap { Double($0.groupValues[1]) } ?? Double(value.kTrim)
            }
        }
        return Detail(title: title(root), start: start, due: due, points: points, text: body(root), efile: efileParams(html, root))
    }

    public struct NoticeRow: Sendable, CustomStringConvertible {
        public let num: String
        public let title: String
        public let preview: String
        public let postedAt: Date?
        public let unread: Bool
        public var description: String { "NoticeRow(\(num.count)자리)" }
    }

    private static let NOTICE_CALL = KRegex("noticeViewPop\\s*\\(\\s*['\"]?(\\d{1,18})")

    /// 공지 목록(`notice_list.acl`): `button.board_list_wrap[data-num]` 안 `div.board_title`(제목), `div.board_text`(앞부분), `div.reg_info`(게시 시각).
    public static func notices(_ html: String) -> [NoticeRow] {
        let root = MoodleBoard.Html.parse(html)
        var out: [NoticeRow] = []
        for b in root.elements() where has(b, "board_list_wrap") {
            let raw = b.attrs["data-num"] ?? NOTICE_CALL.find(b.attrs["onclick"] ?? "")?.groupValues[1]
            guard let num = raw?.kTrim, !num.isEmpty, num.count <= 18, isDigits(num), let title = textOf(b, "board_title") else { continue }
            guard !out.contains(where: { $0.num == num }) else { continue }
            let posted = textOf(b, "reg_info").flatMap { dateTimes($0).first }.map { instant($0, endOfDay: false) }
            out.append(NoticeRow(num: num, title: title.kTake(300), preview: (textOf(b, "board_text") ?? "").kTake(400), postedAt: posted,
                                 unread: b.elements().contains { has($0, "is_read") && has($0, "unread") }))
        }
        return out
    }

    private static let EMPTY_MARKER = KRegex("class=\"[^\"]*(list_error_msg|list_err_msg|empty_content|no_data|error_message)")

    /// 목록이 비었다는 표시가 있는가(없는데 글도 없으면 목록 화면을 먼저 열어야 하는 것으로 본다).
    public static func hasEmptyMarker(_ html: String) -> Bool { EMPTY_MARKER.containsMatchIn(html) }

    public struct NoticeView: Sendable, CustomStringConvertible {
        public let title: String?
        public let writer: String?
        public let postedAt: Date?
        public let text: String
        public let efile: EfileParams?
        public var description: String { "NoticeView(본문 \(text.count)자)" }
    }

    private static let WRITER_LABEL = KRegex("작성자|등록자|글쓴이|writer|author", .ignoreCase)
    private static let DATE_LABEL = KRegex("작성일|등록일|게시일|date", .ignoreCase)

    /// 공지 보기(`notice_view_pop.acl`): 제목 `div.view_title`, 표 칸 "작성자·등록자", "작성일·등록일·게시일"(없으면 처음 나온 날짜+시각), 본문 `div.editor_content`.
    public static func notice(_ html: String) -> NoticeView {
        let root = MoodleBoard.Html.parse(html)
        let rs = rows(root)
        let writer = rs.first { WRITER_LABEL.containsMatchIn($0.0) }?.1.kTake(60)
        let dated = rs.first { DATE_LABEL.containsMatchIn($0.0) }?.1 ?? rs.map { $0.1 }.first { v in dateTimes(v).contains { $0.time != nil } }
        return NoticeView(title: title(root), writer: writer?.nilIfEmpty,
                          postedAt: dated.flatMap { dateTimes($0).first }.map { instant($0, endOfDay: false) },
                          text: body(root), efile: efileParams(html, root))
    }

    // MARK: 첨부

    public struct EFile: Sendable, CustomStringConvertible {
        public let name: String
        public let path: String
        public let sizeText: String?
        public let fileSeq: String?
        public var description: String { "EFile(\(name.count)자)" }
    }

    public static let DOWNLOAD_PATH = "/ilos/co/efile_download.acl"

    /// 첨부 목록(`efile_list.acl`): `a.file_down[href^=/ilos/co/efile_download.acl]`(이름은 글, 없으면 title), 크기는 같은 칸의 `span.file_size`. 주소는 경로+쿼리만(이 호스트 상대).
    public static func efiles(_ html: String) -> [EFile] {
        let root = MoodleBoard.Html.parse(html)
        // 같은 주소의 받기 아이콘 링크(글 없음)는 이름 링크(a.file_down)와 합친다.
        var order: [String] = []
        var groups: [String: [Node]] = [:]
        for a in root.elements() where a.tag == "a" {
            guard let href = a.attrs["href"], href.contains("efile_download.acl"), let path = downloadPath(href) else { continue }
            if groups[path] == nil { order.append(path) }
            groups[path, default: []].append(a)
        }
        return order.compactMap { path -> EFile? in
            guard let anchors = groups[path], let a = anchors.first(where: { has($0, "file_down") }) ?? anchors.first else { return nil }
            let shown = a.text()
            guard let name = (shown.isEmpty ? (a.attrs["title"] ?? "") : shown).kTrim.nilIfEmpty else { return nil }
            return EFile(name: name.kTake(255), path: path, sizeText: a.parent.flatMap { textOf($0, "file_size") }?.kTake(20),
                         fileSeq: query(path)["FILE_SEQ"]?.nilIfEmpty)
        }
    }

    /// 첨부 받기 주소를 이 호스트의 경로+쿼리로(다른 호스트·다른 경로면 nil).
    public static func downloadPath(_ raw: String) -> String? {
        guard let base = URL(string: IlosLogin.ORIGIN + "/"), let u = URL(string: raw.kTrim, relativeTo: base)?.absoluteURL,
              let c = URLComponents(url: u, resolvingAgainstBaseURL: false),
              c.scheme?.lowercased() == "https", c.host?.lowercased() == IlosLogin.HOST, c.user == nil, c.password == nil,
              c.port == nil || c.port == 443, c.percentEncodedPath == DOWNLOAD_PATH else { return nil }
        return c.percentEncodedPath + (c.percentEncodedQuery.map { "?" + $0 } ?? "")
    }

    /// 쿼리 → 칸(같은 이름이면 뒤의 값).
    public static func query(_ pathAndQuery: String) -> [String: String] {
        guard pathAndQuery.contains("?") else { return [:] }
        var out: [String: String] = [:]
        for part in pathAndQuery.substringAfter("?").split(separator: "&") where !part.isEmpty {
            let p = String(part)
            out[dec(p.substringBefore("="))] = p.contains("=") ? dec(p.substringAfter("=")) : ""
        }
        return out
    }

    static func dec(_ s: String) -> String { s.replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? s }

    private static let SIZE = KRegex("([\\d.,]+)\\s*([KMG]?B)", .ignoreCase)

    /// "1.2MB", "340 KB", "512B" → 바이트(짐작값이라 크기 확인에는 쓰지 않는다).
    public static func sizeBytes(_ text: String?) -> Int64? {
        guard let text, let m = SIZE.find(text), let n = Double(m.groupValues[1].replacingOccurrences(of: ",", with: "")) else { return nil }
        let mul: Double
        switch m.groupValues[2].uppercased() {
        case "KB": mul = 1024
        case "MB": mul = 1024 * 1024
        case "GB": mul = 1024 * 1024 * 1024
        default: mul = 1
        }
        return Int64(n * mul)
    }

    // MARK: ID

    public static let HASHED_BASE: Int64 = 10_000_000_000_000

    /// 숫자 키(12자리까지)는 그대로, 아니면(KJKEY 등) 10^13 + SHA-256 앞 40비트. 앱의 과목·과제·파일 ID(양수, 기기·실행이 바뀌어도 같은 값, Android와 같은 값).
    /// 2^53 아래로 둔다: 비서 도구 호출은 JS(code mode)를 거쳐 그보다 큰 정수는 반올림된다.
    public static func stableId(_ key: String) -> Int64 {
        if !key.isEmpty && key.count <= 12 && isDigits(key), let n = Int64(key) { return n > 0 ? n : 1 }
        var v: Int64 = 0
        for b in SHA256.hash(data: Data(key.utf8)).prefix(5) { v = (v << 8) | Int64(b) }
        return HASHED_BASE + v
    }

    // MARK: Canvas 모양

    private static func iso(_ d: Date?) -> Any {
        guard let d else { return JSONObject.NULL }
        return ISO8601DateFormatter().string(from: d)
    }

    public static func course(_ c: Course) -> JSONObject {
        let o = JSONObject().put("id", stableId(c.kj)).put("name", c.name).put("course_code", c.code ?? JSONObject.NULL)
            .put("workflow_state", "available").put("access_restricted_by_date", false)
            .put("html_url", IlosLogin.MAIN_URL)
            .put("enrollments", JSONArray().put(JSONObject().put("type", "student").put("enrollment_state", "active")
                .put("computed_current_grade", JSONObject.NULL).put("computed_current_score", JSONObject.NULL)))
        if let p = c.professor { o.put("teachers", JSONArray().put(JSONObject().put("display_name", p))) }
        if let t = termName(c.year, c.termCode, c.termText) { o.put("term", JSONObject().put("name", t)) }
        return o
    }

    /// 과제 활동 + (있으면) 보기 화면 → Canvas 과제. 제출 방식은 알 수 없어 온라인 파일 제출로 본다(누락 판정 대상).
    /// 제출 시각·첨부는 모른다: `submitted_at`·`attachments`를 비워 제출 직후 점검이 돌지 않게 한다.
    public static func assignment(_ a: Activity, _ courseId: Int64, _ d: Detail?, _ cachedDue: Date?) -> JSONObject {
        let id = stableId(a.num)
        return JSONObject().put("id", id).put("course_id", courseId).put("name", d?.title ?? a.title)
            .put("published", true).put("locked_for_user", false)
            .put("due_at", iso(d?.due ?? cachedDue)).put("lock_at", JSONObject.NULL).put("unlock_at", iso(d?.start))
            .put("points_possible", d?.points ?? JSONObject.NULL)
            .put("submission_types", JSONArray().put("online_upload")).put("allowed_extensions", JSONArray())
            .put("description", d?.text ?? JSONObject.NULL)
            .put("html_url", IlosLogin.MAIN_URL)
            .put("submission", JSONObject().put("assignment_id", id)
                .put("workflow_state", a.submitted ? "submitted" : "unsubmitted")
                .put("submitted_at", JSONObject.NULL).put("late", false).put("missing", false).put("excused", false)
                .put("score", JSONObject.NULL).put("grade", JSONObject.NULL).put("submission_type", JSONObject.NULL)
                .put("submission_comments", JSONArray()).put("submission_history", JSONArray()))
    }

    public static func announcement(_ n: NoticeRow, _ courseId: Int64, _ view: NoticeView?) -> JSONObject {
        JSONObject().put("id", stableId(n.num)).put("title", view?.title ?? n.title)
            .put("message", textHtml(view?.text ?? n.preview))
            .put("body_opened", view != nil)
            .put("posted_at", iso(n.postedAt ?? view?.postedAt))
            .put("context_code", "course_\(courseId)")
            .put("html_url", IlosLogin.MAIN_URL)
            .put("read_state", n.unread ? "unread" : "read")
            .put("author", JSONObject().put("display_name", view?.writer ?? JSONObject.NULL))
    }

    /// 글을 `message`(HTML로 읽힘)에: 꺾쇠·& 를 이스케이프하고 줄은 `<br>`.
    public static func textHtml(_ text: String) -> String {
        text.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\n", with: "<br>")
    }

    public static func file(_ f: EFile, _ id: Int64, _ source: String) -> JSONObject {
        JSONObject().put("id", id).put("display_name", f.name).put("filename", f.name)
            .put("size", JSONObject.NULL).put("size_text", f.sizeText ?? JSONObject.NULL)
            .put("url", IlosLogin.ORIGIN + f.path).put("html_url", IlosLogin.MAIN_URL)
            .put("updated_at", JSONObject.NULL).put("locked_for_user", false).put("hidden_for_user", false)
            .put("source", source)
    }

    public static let MAX_TEXT = 8000
}

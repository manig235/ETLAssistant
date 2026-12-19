import Foundation
import ETLKit
import NotifyKit

/// 체험용 비서(2026-12-02, 심사용: 심사자에게 서울대·ChatGPT 계정이 모두 없음). Kotlin `codex/TrialAssistant.kt`와 질문·순서·문장이 같다.
/// 가상 eTL에서 "ChatGPT 없이 체험하기"를 고르면 앱 안 Codex 엔진을 쓰지 않고 이것이 답한다(앱 `ChatController`가 진짜 턴과 같은 길로
/// 화면에 흘려보낸다). OpenAI로는 아무것도 보내지 않는다.
///
/// 질문을 정해 둔 네 시나리오에 맞추고([match]), 시나리오마다 정해 둔 순서로 **앱의 진짜 도구**를 부른 뒤([answer]) 그 결과로 답을 채운다.
/// 미리 써 둔 것은 문장뿐이고 날짜·제목·개수·저장 위치는 도구 결과에서 온다(가상 자료는 오늘 기준으로 날짜가 바뀐다).
/// 쓰기 도구는 실제 쓰기 권한 정책을 그대로 거친다(막히면 그 오류를 답에 적는다).
public enum TrialAssistant {

    /// 체험 답변의 말풍선 라벨이자 `Message.model` 값(답변 신고 메일의 "AI 모델" 칸에 그대로 나온다).
    public static let MODEL = "체험용 예시 답변"
    /// 체험 중 위쪽 가상 eTL 띠 문구(Kotlin `DemoMode.TRIAL_NOTE`).
    public static let NOTE = "가상 eTL 사용 중 · ChatGPT 없이 체험 중이라 답변은 미리 정한 예시예요"
    /// 체험 중 설정의 계정 줄(Kotlin `SettingsLogic.TRIAL_STATUS`).
    public static let STATUS = "ChatGPT 없이 체험 중이에요 · 로그인하면 진짜 비서가 답해요"

    public enum Scenario: String, CaseIterable, Sendable {
        case DEADLINES = "이번 주 마감 알려줘"
        case MATERIAL = "회로이론 강의자료 받아서 요약해줘"
        case EXAM_NOTICE = "시험 공지 보고 내 일정에 넣어줘"
        case MOCK_EXAM = "회로이론 모의고사 PDF 만들어줘"

        public var question: String { rawValue }
    }

    /// 새 대화·첫 실행 완료 화면의 예시 질문(체험 중에는 이것만).
    public static let QUESTIONS: [String] = Scenario.allCases.map(\.question)

    /// 도구 하나를 부르고 결과 JSON을 돌려준다. 도구가 오류를 내면 [ToolError], 멈추면 그 밖의 오류(그대로 위로 올라간다).
    public typealias Tools = (_ name: String, _ args: JSONObject) async throws -> JSONObject

    public struct ToolError: Error, Equatable {
        public let message: String
        public init(_ message: String) { self.message = message }
    }

    /// 질문을 시나리오에 맞춘다. 맞는 게 없으면(첨부만 보낸 경우 포함) nil.
    public static func match(_ text: String) -> Scenario? {
        let t = text.lowercased().components(separatedBy: .whitespacesAndNewlines).joined()
        func has(_ words: String...) -> Bool { words.contains { t.contains($0) } }
        if t.isEmpty { return nil }
        if has("모의고사") || (has("pdf") && has("시험", "문제")) { return .MOCK_EXAM }
        if has("공지") && has("시험", "일정", "등록", "넣어") { return .EXAM_NOTICE }
        if has("자료", "파일", "pdf") && has("요약", "받아", "정리", "다운", "알려") { return .MATERIAL }
        if has("마감", "과제", "할일") { return .DEADLINES }
        return nil
    }

    /// 답변 전체(마크다운). [scenario]가 nil이면 답할 수 있는 질문 목록. 도구 오류는 답에 적고, 멈춤(취소)만 던진다.
    public static func answer(_ scenario: Scenario?, tools: Tools, now: Date) async throws -> String {
        guard let scenario else { return unsupported() }
        switch scenario {
        case .DEADLINES: return try await deadlines(tools)
        case .MATERIAL: return try await material(tools)
        case .EXAM_NOTICE: return try await examNotice(tools, now)
        case .MOCK_EXAM: return try await mockExam(tools)
        }
    }

    public static func unsupported() -> String {
        "체험 모드에서는 아래 질문만 답할 수 있어요.\n\n" + QUESTIONS.map { "- \($0)" }.joined(separator: "\n") +
            "\n\nChatGPT로 로그인하면(설정 → ChatGPT 계정) 무엇이든 물어볼 수 있어요."
    }

    /// 글자가 흐르듯 보이도록 나눈 조각(글자 단위라 이모지를 반으로 자르지 않는다).
    public static func chunks(_ text: String, size: Int = 6) -> [String] {
        var out: [String] = []
        var i = text.startIndex
        while i < text.endIndex {
            let end = text.index(i, offsetBy: size, limitedBy: text.endIndex) ?? text.endIndex
            out.append(String(text[i..<end]))
            i = end
        }
        return out
    }

    // MARK: a. 이번 주 마감

    private static func deadlines(_ tools: Tools) async throws -> String {
        let r: JSONObject
        do { r = try await tools("etl_assignments", JSONObject().put("range", "this_week")) } catch let e as ToolError {
            return "이번 주 과제를 조회하지 못했어요: \(e.message)"
        }
        let rows = objects(r, "assignments")
        let week = "\(day(r.optString("start")))~\(day(r.optString("end")))"
        if rows.isEmpty { return "이번 주(\(week))에 마감인 과제가 없어요." }
        let open = rows.filter { !$0.optBoolean("submitted") && !$0.optBoolean("missing") }
        var out = "이번 주(\(week)) 마감인 과제는 \(rows.count)개예요. "
        out += open.isEmpty ? "아직 안 낸 과제는 없어요." : "아직 안 낸 과제는 \(open.count)개예요."
        out += "\n\n"
        for a in rows {
            let state: String
            if a.optBoolean("submitted") {
                state = "제출함" + (number(a.opt("score")).map { " · \($0)점" } ?? "")
            } else if a.optBoolean("missing") {
                state = "마감 지남 · 안 냈어요"
            } else {
                state = "아직 안 냄 · \(a.optString("remaining"))"
            }
            out += "- **\(a.optString("course"))** \(a.optString("name")): \(shortWhen(a.optString("due"))) · \(state)\n"
        }
        if let first = open.first {
            out += "\n가장 급한 건 \(first.optString("course")) ‘\(first.optString("name"))’이에요(\(first.optString("remaining")))."
        }
        while out.last?.isWhitespace == true { out.removeLast() }
        return out
    }

    // MARK: b. 회로이론 강의자료 받아서 요약

    private static func material(_ tools: Tools) async throws -> String {
        do {
            let courses = try await objects(tools("etl_courses", JSONObject()), "courses")
            guard let course = courses.first(where: { $0.optString("name").contains("회로이론") }) else { throw ToolError("회로이론 과목을 찾지 못했어요") }
            let cid = course.optLong("course_id")
            let files = try await objects(tools("etl_files", JSONObject().put("course_id", cid)), "files")
            guard let file = files.first(where: {
                !$0.has("skip") && ($0.optString("name").lowercased().hasSuffix(".pdf") || $0.optString("content_type").contains("pdf"))
            }) else { throw ToolError("강의자료 PDF를 찾지 못했어요") }
            let args = JSONObject().put("file_id_or_url", String(file.optLong("id"))).put("course_id", cid)
            if let extra = file.optJSONObject("download_args") { for k in extra.keys() { args.put(k, extra.opt(k)) } }
            let got = try await tools("etl_download", args)
            let read = try await tools("etl_read_file", JSONObject().put("path", got.optString("workspace_path")))
            let pages = read.optInt("pages", 0) > 0 ? "(\(read.optInt("pages", 0))쪽)" : ""
            let saved = nonBlank(got, "saved_to").map { "폰의 \($0)에 저장했고" } ?? "작업 폴더에 받았고"
            let name = nonBlank(got, "name") ?? file.optString("name")
            return "\(course.optString("name"))의 강의자료 ‘\(name)’\(pages)를 받았어요. \(saved) 파일 카드를 눌러 열 수 있어요.\n\n" + MATERIAL_SUMMARY
        } catch let e as ToolError {
            return "회로이론 강의자료를 받지 못했어요: \(e.message)"
        }
    }

    /// 가상 강의자료 `fake-rc-lecture.pdf`(FakeEtl 5101)의 내용에 맞춰 미리 쓴 요약.
    static let MATERIAL_SUMMARY = #"""
    **요약: RC 회로**

    - **시간 상수** $\tau = RC$: 커패시터가 충전·방전되는 빠르기를 정해요. 저항이나 커패시턴스가 크면 느려져요.
    - **충전 전압**: 처음 비어 있던 커패시터의 전압은 $V(t) = V_0\left(1 - e^{-t/\tau}\right)$로 올라가요.
    - 그래서 $t = \tau$이면 최종 전압의 약 63%, $5\tau$가 지나면 거의 다(99% 이상) 차요.

    시험 대비 문제가 필요하면 "회로이론 모의고사 PDF 만들어줘"라고 해 보세요.
    """#

    // MARK: c. 시험 공지 → 내 일정

    private static let ANN_ID = KRegex("/discussion_topics/(\\d+)")
    private static let COURSE_ID = KRegex("/courses/(\\d+)")
    private static let ROOM = KRegex("\\d+동\\s*\\d+호")
    /// 시험 공지 본문에서 찾는 준비물(있는 것만).
    private static let SUPPLIES = ["계산기", "신분증", "학생증", "필기구"]

    private static func examNotice(_ tools: Tools, _ now: Date) async throws -> String {
        let anns: [JSONObject]
        do { anns = try await objects(tools("etl_announcements", JSONObject().put("days", 14)), "announcements") } catch let e as ToolError {
            return "공지를 조회하지 못했어요: \(e.message)"
        }
        guard let ann = anns.first(where: { Queries.announcementCategory(nonBlank($0, "title"), nonBlank($0, "text")) == .EXAM }) else {
            return "최근 2주 공지 중에 시험 공지가 없어요."
        }
        let url = nonBlank(ann, "url")
        let annId = url.flatMap { ANN_ID.find($0) }.flatMap { Int64($0.groupValues[1]) } ?? 0
        let courseId = url.flatMap { COURSE_ID.find($0) }.flatMap { Int64($0.groupValues[1]) } ?? 0
        let text = ann.optString("text")
        // 날짜·제목·과목은 앱의 "내 일정에 등록" 초안과 같은 규칙으로 공지에서 뽑는다(날짜가 정확히 하나일 때만).
        guard let draft = ScheduleDrafts.fromAnnouncement(AnnouncementItem(annId, courseId, ann.optString("course"), ann.optString("title"), now, url, text)),
              let start = draft.start else {
            return "‘\(ann.optString("title"))’ 공지에서 시험 날짜를 하나로 정하지 못해 내 일정에 넣지 않았어요."
        }
        var title = removeSuffix(removeSuffix(draft.title, " 안내"), " 공지")
        if title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { title = "시험" }
        let heading = "\(ann.optString("course")) ‘\(ann.optString("title"))’ 공지"
        do {
            // 같은 시험을 두 번 넣지 않는다.
            let mine = try await objects(tools("my_deadlines", JSONObject().put("range", "all")), "items")
            if let existing = mine.first(where: {
                $0.optString("kind") == "exam" && $0.optString("title") == title && $0.optString("start_kst") == EtlLogic.fmtKst(start)
            }) {
                return "\(heading)의 시험은 이미 내 일정에 있어요.\n\n" + examLines(existing)
            }
            let args = JSONObject().put("kind", "exam").put("title", title).put("start", minuteText(start))
                .put("course", draft.course).put("memo", draft.memo)
            if let end = draft.end { args.put("end", minuteText(end)) }
            if let room = ROOM.find(text) { args.put("location", room.value) }
            let supplies = SUPPLIES.filter { text.contains($0) }.joined(separator: ", ")
            if !supplies.isEmpty { args.put("supplies", supplies) }
            if annId > 0 { args.put("source_announcement_id", annId) }
            let added = try await tools("my_deadline_add", args)
            return "\(heading)를 보고 내 일정에 시험을 넣었어요.\n\n" + examLines(added) + "\n\n왼쪽 메뉴 → 내 일정에서 고치거나 지울 수 있어요."
        } catch let e as ToolError {
            return "\(heading)를 보고 시험을 내 일정에 넣으려 했지만 하지 못했어요: \(e.message)"
        }
    }

    private static func examLines(_ d: JSONObject) -> String {
        var lines = ["- **시험**: " + [nonBlank(d, "course"), nonBlank(d, "title")].compactMap { $0 }.joined(separator: " ")]
        let start = nonBlank(d, "start_kst") ?? nonBlank(d, "due_kst") ?? ""
        lines.append("- **시각**: \(shortWhen(start))" + (nonBlank(d, "end_kst").map { "~" + afterSpace($0) } ?? ""))
        if let location = nonBlank(d, "location") { lines.append("- **장소**: \(location)") }
        if let supplies = nonBlank(d, "supplies") { lines.append("- **준비물**: \(supplies)") }
        if let a = d.optJSONArray("reminders_kst"), a.length() > 0 {
            lines.append("- **알림**: " + (0..<a.length()).map { shortWhen(a.optString($0)) }.joined(separator: ", "))
        }
        return lines.joined(separator: "\n")
    }

    // MARK: d. 회로이론 모의고사 PDF

    private static func mockExam(_ tools: Tools) async throws -> String {
        do {
            let pdf = try await tools("make_pdf", JSONObject().put("title", MOCK_TITLE).put("content_markdown", MOCK_MARKDOWN))
            let pages = pdf.optInt("pages", 0) > 0 ? "(\(pdf.optInt("pages", 0))쪽)" : ""
            let saved = nonBlank(pdf, "saved_to").map { "폰의 \($0)에 저장했고" } ?? "채팅에 붙였고"
            return "회로이론 모의고사를 PDF로 만들었어요\(pages). \(saved) 파일 카드를 눌러 열 수 있어요.\n\n" +
                "- 문제 4개: 시간 상수, 충전 전압, 99%까지 걸리는 시간, 저항을 바꿨을 때\n" +
                "- 풀이는 문제 뒤에 모았어요.\n\n" +
                "체험용 예시라 가상 강의자료(RC 회로)를 바탕으로 미리 준비해 둔 문제예요."
        } catch let e as ToolError {
            return "모의고사 PDF를 만들지 못했어요: \(e.message)"
        }
    }

    public static let MOCK_TITLE = "회로이론 모의고사 (체험용 예시)"

    /// 미리 쓴 회로이론 모의고사(가상 강의자료의 RC 회로 범위). make_pdf가 기기 안에서 수식까지 그린다.
    public static let MOCK_MARKDOWN = #"""
    > 체험용 예시 문제예요. 가상 강의자료(RC 회로)를 바탕으로 미리 준비해 두었어요.

    ## 문제

    1. 저항이 2 kΩ, 커패시터가 50 μF인 RC 회로의 시간 상수 $\tau$를 구하세요.
    2. 처음에 비어 있던 커패시터를 $V_0 = 10\,\text{V}$로 충전해요. $t = \tau$일 때 커패시터 전압은 약 몇 V인가요?
    3. 커패시터 전압이 $V_0$의 99%를 넘으려면 시간 상수의 약 몇 배가 지나야 하나요?
    4. 저항 $R$만 두 배로 늘리면 충전 곡선은 어떻게 달라지나요? 한 문장으로 설명하세요.

    ## 풀이

    1. $\tau = RC = (2 \times 10^{3})(50 \times 10^{-6}) = 0.1\,\text{s}$
    2. $V(\tau) = V_0\left(1 - e^{-1}\right) \approx 10 \times 0.632 = 6.32\,\text{V}$
    3. $1 - e^{-t/\tau} \ge 0.99$에서 $t \ge \tau \ln 100 \approx 4.6\,\tau$예요. 보통 $5\tau$로 기억해요.
    4. $\tau$가 두 배가 되어 같은 전압까지 차는 데 두 배 오래 걸려요. 곡선 모양은 같고 시간 축만 늘어나요.

    ## 공식 정리

    $$V(t) = V_0\left(1 - e^{-t/RC}\right)$$
    """#

    // MARK: 작은 도우미

    private static let KST_SHORT = KRegex("^(\\d{2})-(\\d{2})(\\(.\\))(.*)$")

    /// `EtlLogic.fmtKst`의 "12-03(목) 23:59" → "12/3(목) 23:59". 모양이 다르면 그대로.
    private static func shortWhen(_ fmt: String) -> String {
        guard let m = KST_SHORT.find(fmt), let month = Int(m.groupValues[1]), let dayOfMonth = Int(m.groupValues[2]) else { return fmt }
        return "\(month)/\(dayOfMonth)\(m.groupValues[3])\(m.groupValues[4])"
    }

    /// "12-01(월) 00:00" → "12/1(월)".
    private static func day(_ fmt: String) -> String {
        let s = shortWhen(fmt)
        return s.firstIndex(of: " ").map { String(s[..<$0]) } ?? s
    }

    /// Kotlin `substringAfter(' ')`: 첫 공백 뒤(공백이 없으면 그대로).
    private static func afterSpace(_ s: String) -> String {
        s.firstIndex(of: " ").map { String(s[s.index(after: $0)...]) } ?? s
    }

    /// my_deadline_add가 받는 "YYYY-MM-DD HH:MM"(KST).
    private static func minuteText(_ t: Date) -> String {
        let p = EtlLogic.kstParts(t)
        return "\(p.day) " + String(format: "%02d:%02d", p.hour, p.minute)
    }

    private static func removeSuffix(_ s: String, _ suffix: String) -> String { s.hasSuffix(suffix) ? String(s.dropLast(suffix.count)) : s }

    /// 점수(숫자일 때만, Kotlin `"$it"`와 같은 표기).
    private static func number(_ v: Any?) -> String? {
        switch v {
        case let i as Int64: return "\(i)"
        case let d as Double: return "\(d)"
        default: return nil
        }
    }

    private static func objects(_ o: JSONObject, _ key: String) -> [JSONObject] { o.optJSONArray(key)?.objects() ?? [] }

    /// 비어 있지 않은 문자열 값(없거나 null이거나 공백뿐이면 nil).
    private static func nonBlank(_ o: JSONObject, _ key: String) -> String? {
        guard let s = o.str(key), !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return s
    }
}

import Foundation

/// 비서 답변 신고(Kotlin `chat/AnswerReport.kt`, 2026-12-01). 답변 말풍선의 신고 아이콘 → 앱 안 시트에서 사유·메모를 고르면
/// 여기서 메일 제목·본문을 만든다. 시트는 이 결과를 그대로 미리 보여 주고, "메일로 보내기"는 같은 내용을 이용자의 메일 작성 화면에 채운다
/// ([DevContact.EMAIL]로, 앱이 직접 보내지 않음). 메일을 열 수 없으면 같은 글을 클립보드에 복사한다.
///
/// 넣는 것: 사유, 메모, 그 답변 앞부분([ANSWER_LIMIT]자), 앱 버전·배포 경로, 답한 모델 이름(알 때만), 신고 시각(KST),
/// 체크했을 때만 바로 앞 질문([QUESTION_LIMIT]자, 첨부는 개수만). 넣지 않는 것: eTL 토큰, 다른 대화, 파일 경로, 첨부 내용, 계정 이메일.
/// 답변·질문·메모는 [redact]로 토큰 모양과 앱 내부 경로를 가린다. 글자 수는 원본처럼 UTF-16 단위로 센다.
public enum AnswerReport {
    public static let ANSWER_LIMIT = 1500
    public static let QUESTION_LIMIT = 500
    public static let MEMO_LIMIT = 500

    public enum Reason: CaseIterable, Sendable {
        case harmful, dangerous, privacy, wrong, other

        public var label: String {
            switch self {
            case .harmful: "불쾌하거나 해로움"
            case .dangerous: "위험한 안내"
            case .privacy: "개인정보가 보임"
            case .wrong: "사실과 다름"
            case .other: "기타"
            }
        }
    }

    /// 신고할 답변. 아이콘을 누른 순간의 사본이라 시트를 연 뒤 대화가 바뀌어도 그대로다.
    public struct Target: Identifiable, Hashable, Sendable {
        public let chatId: String
        public let messageId: Int64
        public let answer: String
        /// 바로 앞 사용자 질문(없으면 nil). 체크해야 보낸다.
        public let question: String?
        /// 그 질문에 붙은 첨부 수(내용·이름은 보내지 않고 개수만 적는다).
        public let questionAttachments: Int
        /// 이 답을 만든 모델 ID(앱이 알 때만).
        public let model: String?

        public var id: String { "\(chatId)#\(messageId)" }

        public init(chatId: String, messageId: Int64, answer: String, question: String?, questionAttachments: Int = 0, model: String? = nil) {
            self.chatId = chatId
            self.messageId = messageId
            self.answer = answer
            self.question = question
            self.questionAttachments = questionAttachments
            self.model = model
        }
    }

    public struct Input: Sendable {
        public var target: Target
        /// 고른 사유. 시트는 고르기 전에도 미리보기를 그리지만 보내기는 막는다.
        public var reason: Reason?
        public var memo: String
        public var includeQuestion: Bool
        public var appVersion: String
        /// 배포 경로 이름(Android는 "Google Play"/"GitHub APK", iOS는 "iOS").
        public var dist: String
        public var at: Date
        /// 본문에서 통째로 가릴 값(지금 eTL 토큰·API 키). 8자 미만은 무시한다.
        public var secrets: [String]
        /// 끝 줄의 토큰 이름(Moodle 학교는 "LearnUs 토큰" 등, 앱이 `School.lms`로 넘긴다).
        public var tokenLabel: String

        public init(target: Target, reason: Reason?, memo: String = "", includeQuestion: Bool = false,
                    appVersion: String, dist: String, at: Date, secrets: [String] = [], tokenLabel: String = "eTL 토큰") {
            self.tokenLabel = tokenLabel
            self.target = target
            self.reason = reason
            self.memo = memo
            self.includeQuestion = includeQuestion
            self.appVersion = appVersion
            self.dist = dist
            self.at = at
            self.secrets = secrets
        }
    }

    /// 신고 메일 한 통. 시트의 미리보기와 메일 작성 화면에 채우는 내용이 이것 하나에서 나온다.
    public static func build(_ input: Input) -> DevContact.Mail {
        let t = input.target
        let answer = redact(trim(t.answer), input.secrets)
        let memo = redact(prefix16(trim(input.memo), MEMO_LIMIT), input.secrets)
        var body = "영민이 비서 답변 신고\n\n"
        body += "사유: \(input.reason?.label ?? "(고르지 않음)")\n"
        body += "메모: \(memo.isEmpty ? "(없음)" : memo)\n\n"
        body += "앱 버전: \(input.appVersion) (\(input.dist))\n"
        let model: String = t.model.map { trim($0) }.flatMap { $0.isEmpty ? nil : t.model } ?? "자동 선택(이름 모름)"
        body += "AI 모델: \(model)\n"
        body += "신고 시각: \(kstMinute(input.at)) (KST)\n\n"
        let total = answer.utf16.count
        body += total > ANSWER_LIMIT ? "[답변 앞부분 \(ANSWER_LIMIT)자 / 전체 \(total)자]\n" : "[답변]\n"
        body += clip(answer, ANSWER_LIMIT) + "\n\n"
        let question: String? = t.question.map { trim($0) }.flatMap { $0.isEmpty ? nil : $0 }
        if input.includeQuestion && (question != nil || t.questionAttachments > 0) {
            body += "[내 질문]\n"
            if let question { body += clip(redact(question, input.secrets), QUESTION_LIMIT) + "\n" }
            if t.questionAttachments > 0 { body += "(첨부 \(t.questionAttachments)개는 보내지 않았어요)\n" }
            body += "\n"
        }
        body += "---\n"
        body += "앱의 \"답변 신고\"에서 만든 메일이에요. \(input.tokenLabel), 다른 대화, 첨부 파일, 계정 정보는 넣지 않았어요.\n"
        let subject = "[영민이] AI 답변 신고" + (input.reason.map { ": \($0.label)" } ?? "")
        return DevContact.Mail(to: DevContact.EMAIL, subject: subject, body: body)
    }

    /// [messages]의 [index]번째 비서 답변을 신고 대상으로 만든다. 질문은 그 앞의 가장 가까운 사용자 말이다.
    /// 비서 답변이 아니거나 비어 있으면 nil.
    public static func target(chatId: String, messages: [Message], index: Int) -> Target? {
        guard messages.indices.contains(index) else { return nil }
        let m = messages[index]
        guard m.role == .assistant, !trim(m.text).isEmpty else { return nil }
        let user = messages[..<index].last { $0.role == .user }
        return Target(chatId: chatId, messageId: m.id, answer: m.text,
                      question: user.flatMap { trim($0.text).isEmpty ? nil : $0.text },
                      questionAttachments: user?.attachments.count ?? 0, model: m.model)
    }

    /// 알고 있는 비밀값, Canvas 토큰 모양, [LogRedact]가 잡는 값(Bearer·JWT·sk- 키·URL 쿼리), 앱 내부 경로를 가린다.
    public static func redact(_ text: String, _ secrets: [String] = []) -> String {
        var s = text
        for secret in secrets.filter({ $0.utf16.count >= 8 }).sorted(by: { $0.utf16.count > $1.utf16.count }) {
            s = s.replacingOccurrences(of: secret, with: "***")
        }
        s = Rx.replace(canvasToken, s) { _ in "***" }
        s = LogRedact.redact(s)
        s = Rx.replace(devicePath, s) { m in
            var path = m[0]
            while path.hasSuffix("/") { path.removeLast() }
            let name = path.split(separator: "/", omittingEmptySubsequences: false).last.map(String.init) ?? ""
            return name.isEmpty ? "(폰 안 경로)" : "…/\(name)"
        }
        return s
    }

    /// [limit]자(UTF-16)까지 자르고 뒤에 "…"를 붙인다. 이모지 같은 서로게이트 쌍은 반으로 자르지 않는다.
    public static func clip(_ text: String, _ limit: Int) -> String {
        if text.utf16.count <= limit { return text }
        var cut = prefix16(text, limit)
        while let last = cut.last, last.isWhitespace { cut.removeLast() }
        return cut + "…"
    }

    // MARK: 내부

    /// Canvas 액세스 토큰 모양(`숫자~영문숫자 여러 개`).
    private static let canvasToken = Rx("\\b\\d{1,10}~[A-Za-z0-9]{20,}")

    /// 앱 저장공간·폰 저장소의 절대 경로(파일 이름만 남긴다). Android 경로와 iOS 앱 컨테이너·시뮬레이터 경로.
    private static let devicePath = Rx("(?:file://)?/(?:data/(?:user(?:_de)?/\\d+|data)|storage/emulated/\\d+|sdcard|(?:private/)?var/mobile|Users/[^/\\s]+/Library/Developer/CoreSimulator)/[^\\s)\\]>\"'`]*")

    private static func trim(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// Kotlin `take(n)`(UTF-16)와 같되 서로게이트 쌍의 앞쪽만 남기지 않는다.
    private static func prefix16(_ s: String, _ n: Int) -> String {
        let u = Array(s.utf16)
        if u.count <= n { return s }
        var end = max(0, n)
        if end > 0 && UTF16.isLeadSurrogate(u[end - 1]) { end -= 1 }
        return String(decoding: u[0..<end], as: UTF16.self)
    }

    private static func kstMinute(_ d: Date) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Seoul")!
        let c = cal.dateComponents([.year, .month, .day, .hour, .minute], from: d)
        return String(format: "%04d-%02d-%02d %02d:%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0, c.hour ?? 0, c.minute ?? 0)
    }
}

/// 로그·신고 글에서 비밀이 될 수 있는 부분을 가린다(Kotlin `phase0/LogRedact.kt`).
/// Moodle 웹 세션 쿠키 값(`MoodleSession=…`, `Cookie: …`), URL의 쿼리·조각과 사용자 정보, 로그인 기기 코드(`ABCD-12345` 꼴), `Bearer` 값, JWT, `sk-` API 키, `code=`·`state=` 같은 값.
enum LogRedact {
    private static let urlUserinfo = Rx("(?i)\\b(https?|socks5h?)://[^\\s/@:]+:[^\\s/@]*@")
    private static let urlQuery = Rx("(?i)\\b(https?://[^\\s?#\"'<>]+)[?#][^\\s\"'<>]*")
    private static let bearer = Rx("(?i)\\b(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}")
    private static let jwt = Rx("\\beyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*")
    private static let apiKey = Rx("\\bsk-[A-Za-z0-9_-]{16,}")
    private static let kv = Rx("(?i)\\b(code|state|code_verifier|code_challenge|user_code|device_code|access_token|refresh_token|id_token|token|wstoken|privatetoken|passport|sesskey)=([^&\\s\"']+)")
    /// Moodle 웹 세션 쿠키(`MoodleSession…`, `MOODLEID…`)와 `Cookie:` 머리글 값.
    private static let cookie = Rx("(?i)\\b(MoodleSession[A-Za-z0-9_]*|MOODLEID[A-Za-z0-9_]*)=([^;&\\s\"']+)")
    private static let cookieHeader = Rx("(?i)\\b((?:set-)?cookie\\s*:\\s*)[^\\r\\n]+")
    private static let jsonKv = Rx("(?i)(\"(?:userCode|user_code|deviceCode|device_code|authUrl|verificationUrl|access_token|refresh_token|id_token)\"\\s*:\\s*\")[^\"]*\"")
    private static let deviceCode = Rx("\\b[A-Z0-9]{4,5}-[A-Z0-9]{4,6}\\b")

    static func redact(_ s: String) -> String {
        if s.isEmpty { return s }
        var t = s
        t = Rx.replace(cookieHeader, t) { $0[1] + "***" }
        t = Rx.replace(cookie, t) { $0[1] + "=***" }
        t = Rx.replace(urlUserinfo, t) { "\($0[1])://***@" }
        t = Rx.replace(urlQuery, t) { $0[1] + "?…" }
        t = Rx.replace(bearer, t) { $0[1] + "***" }
        t = Rx.replace(jwt, t) { _ in "eyJ***" }
        t = Rx.replace(apiKey, t) { _ in "sk-***" }
        t = Rx.replace(kv, t) { $0[1] + "=***" }
        t = Rx.replace(jsonKv, t) { $0[1] + "***\"" }
        t = Rx.replace(deviceCode, t) { m in
            let v = m[0]
            let letters = v.filter(\.isLetter).count
            return (letters > 0 && v.contains(where: \.isNumber)) || letters >= 6 ? "****-****" : v
        }
        return t
    }
}

/// `NSRegularExpression`을 Kotlin `Regex.replace(s) { … }`처럼 쓴다. 그룹은 `m[0]`(전체), `m[1]` …(없으면 "").
struct Rx: @unchecked Sendable {
    let re: NSRegularExpression
    init(_ pattern: String) { re = try! NSRegularExpression(pattern: pattern) }

    static func replace(_ rx: Rx, _ s: String, _ transform: ([String]) -> String) -> String {
        let ns = s as NSString
        var out = ""
        var last = 0
        for m in rx.re.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            out += ns.substring(with: NSRange(location: last, length: m.range.location - last))
            let groups = (0..<m.numberOfRanges).map { i -> String in
                let r = m.range(at: i)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
            out += transform(groups)
            last = m.range.location + m.range.length
        }
        return out + ns.substring(from: last)
    }
}

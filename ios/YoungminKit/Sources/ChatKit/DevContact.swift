import Foundation

/// 개발자 연락처(Kotlin `chat/DevContact.kt`). 메일 주소는 스토어 연락처와 같고, 답변 신고([AnswerReport])와
/// 설정 → 앱 정보 → "건의사항 · 오류 제보"의 "메일 보내기"가 함께 쓴다. 앱은 메일을 직접 보내지 않고 이용자의 메일 작성 화면을 연다.
public enum DevContact {
    /// 신고·문의 메일 받는 곳(스토어 공개 연락처). 주소를 바꿀 때는 여기 한 곳만 고친다.
    public static let EMAIL = "parkym235@gmail.com"

    /// 건의사항·오류 제보용 카카오톡 오픈채팅(메일 앱이 없을 때도 안내한다).
    public static let OPEN_CHAT_URL = "https://open.kakao.com/o/sR3ebBYi"

    /// 메일 한 통(받는 사람·제목·본문). 앱은 이 내용을 메일 작성 화면에 채워 줄 뿐 보내지 않는다.
    public struct Mail: Hashable, Sendable {
        public let to: String
        public let subject: String
        public let body: String

        public init(to: String, subject: String, body: String) {
            self.to = to
            self.subject = subject
            self.body = body
        }

        /// RFC 6068 `mailto:` 주소. 줄바꿈은 `%0A`, 공백은 `%20`.
        public func mailtoUri() -> String { "mailto:\(to)?subject=\(DevContact.encode(subject))&body=\(DevContact.encode(body))" }

        /// 메일 앱이 없을 때 클립보드에 넣는 글(받는 사람과 제목을 앞에 붙인다).
        public func asText() -> String { "받는 사람: \(to)\n제목: \(subject)\n\n\(body)" }
    }

    /// 설정의 "건의사항 · 오류 제보" → "메일 보내기". 본문에는 앱 버전만 미리 적는다. [dist]는 배포 경로 이름(iOS는 "iOS").
    public static func feedbackMail(version: String, dist: String) -> Mail {
        Mail(to: EMAIL, subject: "[영민이] 건의사항 · 오류 제보", body: "앱 버전: \(version) (\(dist))\n\n여기에 내용을 적어 주세요.\n")
    }

    /// UTF-8 퍼센트 인코딩. 영문·숫자와 `-._~`만 그대로 두고 공백은 `%20`(`+`가 아님)으로 바꾼다.
    static func encode(_ s: String) -> String {
        var out = ""
        for b in s.utf8 {
            switch b {
            case UInt8(ascii: "A")...UInt8(ascii: "Z"), UInt8(ascii: "a")...UInt8(ascii: "z"), UInt8(ascii: "0")...UInt8(ascii: "9"),
                 UInt8(ascii: "-"), UInt8(ascii: "."), UInt8(ascii: "_"), UInt8(ascii: "~"):
                out.unicodeScalars.append(Unicode.Scalar(b))
            default:
                out += String(format: "%%%02X", b)
            }
        }
        return out
    }
}

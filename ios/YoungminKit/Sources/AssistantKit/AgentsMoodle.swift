import ETLKit
import Foundation

/// Moodle 학교(연세대 LearnUs·KAIST KLMS)의 비서 지침(Kotlin `etl/AgentsMoodle.kt`). 서울대 지침에서 그 학교가 못 쓰는 도구([School.hiddenTools])를
/// 말하는 항목과 서울대 전용 절(게시판·시간표·강의계획서·학식·eTL API 경로)을 빼고, 학교 안내를 앞에 붙인다.
/// 서강대 eClass(ILOS)는 Moodle 학교처럼 서울대 전용 절과 `eTL API 경로` 절을 빼고 그 학교 안내를 붙인다.
/// 고려대(Canvas, 디버그 빌드만)도 여기서 서울대 전용 절(게시판·시간표·강의계획서·학식)만 빼고 그 학교 안내를 붙인다.
/// 서울대 지침을 그대로 따라가므로 공통 규칙(말투·보안·쓰기 규칙)은 한 곳에서만 고친다. 학교 이름·주소는 [School] 값에서만 온다.
public enum AgentsMoodle {

    private static let DROP_SECTIONS = ["게시판", "시간표", "강의계획서", "학식 메뉴", "eTL API 경로"]
    private static let ITEM = try! NSRegularExpression(pattern: "^\\s*(- |\\d+\\. )")

    private static func isItem(_ line: String) -> Bool {
        ITEM.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) != nil
    }

    private static func indent(_ line: String) -> Int { line.prefix { $0 == " " }.count }

    /// 고려대(Canvas)는 `eTL API 경로` 절과 `etl_get`을 남기고 서울대 전용 절만 뺀다.
    private static let KOREA_DROP_SECTIONS = ["게시판", "시간표", "강의계획서", "학식 메뉴"]

    public static func derive(_ base: String, _ school: School) -> String {
        guard school != .snu else { return base }
        // Canvas API를 그대로 쓰는 고려대만 `eTL API 경로` 절을 남긴다(서강대는 응답기라 Moodle 학교처럼 뺀다).
        let dropSections = school.canvasApi ? KOREA_DROP_SECTIONS : DROP_SECTIONS
        let hidden = school.hiddenTools.map { try! NSRegularExpression(pattern: "(?<![A-Za-z0-9_])\(NSRegularExpression.escapedPattern(for: $0))(?![A-Za-z0-9_])") }
        func mentionsHidden(_ l: String) -> Bool { hidden.contains { $0.firstMatch(in: l, range: NSRange(l.startIndex..., in: l)) != nil } }
        let lines = base.components(separatedBy: "\n")
        var out: [String] = []
        var dropSection = false
        var i = 0
        while i < lines.count {
            let line = lines[i]
            if line.hasPrefix("#") {
                dropSection = line.hasPrefix("## ") && dropSections.contains { line.dropFirst(3).hasPrefix($0) }
                if !dropSection { out.append(line) }
                i += 1
                continue
            }
            if dropSection { i += 1; continue }
            if !isItem(line) { out.append(line); i += 1; continue }
            // 목록 항목 하나(더 들여 쓴 이어지는 줄 포함). 숨긴 도구를 말하면 통째로 뺀다.
            let ind = indent(line)
            var j = i + 1
            while j < lines.count, !lines[j].trimmingCharacters(in: .whitespaces).isEmpty, !isItem(lines[j]), indent(lines[j]) > ind { j += 1 }
            let block = Array(lines[i..<j])
            if !block.contains(where: mentionsHidden) { out += block }
            i = j
        }
        let lms = school.lmsName
        let intro = school == .sogang ? [
            "- 지금은 \(lms)(ILOS, \(school.origin))에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 \(lms) 기준으로 읽는다(도구 이름은 그대로 `etl_*`). 앱이 eClass 화면을 읽어 Canvas 모양으로 바꿔 주므로 일부 칸(제출 시각·제출 파일·점수·파일 크기)은 비어 있다.",
            "- 앱은 \(lms) 로그인 세션으로 읽는다. 로그인이 만료됐다는 오류면 앱 설정에서 \(lms)에 다시 로그인하라고 안내한다.",
            "- 과제는 주차별 학습 활동의 과제(report)만 나온다. 마감은 과제 화면의 기간에서 읽은 값이라 틀릴 수 있으니 중요한 마감은 eClass에서도 확인하라고 덧붙인다. 온라인 강의·출석·퀴즈는 볼 수 없다.",
            "- 공지는 `etl_announcements`로 과목 공지 첫 쪽(최근 20개)을 본다. 본문은 최근 몇 개만 함께 오고(`body_opened`), 나머지는 앞부분만 있다.",
            "- 강의자료는 `etl_files`(첨부가 있는 최근 활동의 파일)로 찾고 `etl_download`로 받는다. 받을 때 `course_id`를 함께 넘긴다. 목록에 없으면 eClass에서 직접 받으라고 안내한다.",
            "- \(lms)에서는 게시판, 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 \(lms)(\(school.origin))에서 직접 확인하라고 안내한다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
        ] : school.moodle == nil ? [
            "- 지금은 \(school.lmsLabel)(Canvas)에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 \(lms) 기준으로 읽는다(도구 이름은 그대로 `etl_*`). `eTL API 경로` 절의 Canvas 경로를 그대로 쓴다.",
            "- \(lms)는 앱의 로그인 세션으로 읽는다. 세션이 끝났다는 오류면 앱 설정에서 \(lms)에 다시 로그인하라고 안내한다.",
            "- \(lms)에서는 게시판, 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 \(lms)(\(school.origin))에서 직접 확인하라고 안내한다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
        ] : [
            "- 지금은 \(school.lmsLabel)(Moodle)에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 \(lms) 기준으로 읽는다(도구 이름은 그대로 `etl_*`).",
            "- 공지는 `etl_announcements`로 과목의 공지 게시판 첫 쪽(제목·날짜·작성자)을 본다. 본문은 `body_opened=true`인 글만 함께 오고, 그 밖의 글은 필요할 때만 `announcement_id`로 한 글씩 연다(열면 그 글 조회수가 1 오른다). 목록 전체의 본문을 한꺼번에 열지 않는다.",
            "- 공지를 읽으려면 앱의 로그인 세션이 필요하다(약 3시간 뒤 끝난다). 세션이 끝났다는 오류면 앱에서 \(lms)에 다시 로그인하라고 안내한다(홈의 새 공지 → \"다시 로그인\", 또는 설정).",
            "- \(lms)에서는 공지 밖의 게시판, 동영상 시청 기한, 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 \(lms)(\(school.origin))에서 직접 확인하라고 안내한다.",
            "- 과목 ID와 이번 학기 여부는 `etl_courses`, 성적은 `etl_grades`를 쓴다. `etl_grades`의 과목마다 `gradebook`에 성적부 항목(시험·출석 등 과제 밖 점수 포함)이 있다.",
            "- 강의자료는 `etl_files`로 찾고 `etl_download`로 받는다. 받을 때 `course_id`를 함께 넘긴다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
            "- 과제 제출 파일은 이름·크기만 보이고 받을 수 없다.",
        ]
        let title = out.firstIndex { $0.hasPrefix("# ") } ?? -1
        out.insert(contentsOf: intro + [""], at: min(title + 2, out.count))
        return out.joined(separator: "\n")
            .replacingOccurrences(of: "서울대 eTL(Canvas)", with: school.lmsLabel)
            .replacingOccurrences(of: "서울대 eTL은", with: "\(lms)는")
            .replacingOccurrences(of: "(서울대 강의)", with: "(이 학교 강의)")
            .replacingOccurrences(of: "서울대 eTL", with: lms)
            .replacingOccurrences(of: "# eTL 비서", with: "# \(lms) 비서")
    }
}

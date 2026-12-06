import Foundation
import Testing
import ETLKit
@testable import AssistantKit

/// Moodle 학교 지침·도구 목록(Android `CodexConfigTest.schoolAgents`·`kaistAgents`).
@Suite struct AgentsMoodleTests {
    func mentions(_ text: String, _ tool: String) -> Bool {
        text.range(of: "(?<![A-Za-z0-9_])\(NSRegularExpression.escapedPattern(for: tool))(?![A-Za-z0-9_])", options: .regularExpression) != nil
    }

    @Test func snuUnchanged() {
        #expect(AgentsMoodle.derive(AssistantInstructions.agents, .snu) == AssistantInstructions.agents)
        #expect(ToolSpecs.forSchool(.snu).map(\.name) == ToolSpecs.all.map(\.name))
    }

    @Test func yonseiDropsHiddenToolsAndNamesSchool() {
        let y = AgentsMoodle.derive(AssistantInstructions.agents, .yonsei)
        for t in School.yonsei.hiddenTools { #expect(!mentions(y, t), "\(t)") }
        #expect(y.hasPrefix("# LearnUs 비서"))
        #expect(y.contains("연세대 LearnUs(Moodle)") && y.contains("https://ys.learnus.org"))
        #expect(!y.contains("서울대 eTL") && !y.contains("## 게시판") && !y.contains("## 학식"))
        for keep in ["## 말투", "my_deadline_add", "신뢰할 수 없는 데이터", "make_pdf", "`etl_files`", "study_search", "`announcement_id`"] {
            #expect(y.contains(keep), "\(keep)")
        }
    }

    @Test func kaistHasOnlyKlms() {
        let k = AgentsMoodle.derive(AssistantInstructions.agents, .kaist)
        #expect(k.hasPrefix("# KLMS 비서"))
        #expect(k.contains("KAIST KLMS(Moodle)") && k.contains("https://klms.kaist.ac.kr") && k.contains("\"eTL\"은 모두 KLMS 기준으로"))
        for bad in ["연세", "LearnUs", "learnus", "서울대", "KLMS은", "## 게시판", "## 학식"] { #expect(!k.contains(bad), "\(bad)") }
    }

    /// 고려대(Canvas): 서울대 전용 절·도구만 빼고 `etl_get`과 Canvas API 경로는 남긴다. 공지·받기 설명은 서울대와 같다.
    @Test func koreaKeepsCanvasDropsSnuOnly() {
        let k = AgentsMoodle.derive(AssistantInstructions.agents, .korea)
        for t in School.korea.hiddenTools { #expect(!mentions(k, t), "\(t)") }
        #expect(k.hasPrefix("# 고려대학교 LMS 비서"))
        #expect(k.contains("고려대학교 LMS(Canvas)") && k.contains("https://canvas.korea.ac.kr"))
        for keep in ["## eTL API 경로", "`etl_get`", "## 말투", "my_deadline_add", "make_pdf"] { #expect(k.contains(keep), "\(keep)") }
        for bad in ["서울대 eTL", "## 게시판", "## 학식", "고려대학교 LMS은", "Moodle"] { #expect(!k.contains(bad), "\(bad)") }
        let specs = ToolSpecs.forSchool(.korea)
        let names = Set(specs.map(\.name))
        #expect(names.isDisjoint(with: School.korea.hiddenTools))
        #expect(names.contains("etl_get") && names.contains("etl_announcements") && names.contains("etl_download"))
        #expect(!specs.contains { $0.description.contains("eTL") || "\($0.inputSchema)".contains("eTL") })
        #expect(!specs.contains { spec in School.korea.hiddenTools.contains { spec.description.contains($0) } })
        // 설명 뒤에는 공통 안내(untrusted)가 붙는다: 게시판 문장만 빠지고 앞 문장은 남는다.
        let ann = specs.first { $0.name == "etl_announcements" }?.description ?? ""
        #expect(ann.contains("경우가 있다.") && !ann.contains("게시판' 글"))
        #expect(ToolSpecs.dropSentences("A다. etl_boards로 본다. C다.", mentioning: ["etl_boards"]) == "A다. C다.")
        #expect(ToolSpecs.dropSentences("A다. etl_boards로 본다.", mentioning: ["etl_boards"]) == "A다.")
    }

    @Test func moodleToolSpecs() {
        let specs = ToolSpecs.forSchool(.yonsei)
        let names = Set(specs.map(\.name))
        #expect(names.isDisjoint(with: School.yonsei.hiddenTools))
        #expect(names.contains("etl_announcements") && names.contains("etl_download") && names.contains("etl_files"))
        let ann = specs.first { $0.name == "etl_announcements" }
        #expect(ann?.description.contains("LearnUs 과목 공지 게시판") == true)
        #expect(ann.map { "\($0.inputSchema)".contains("announcement_id") } == true)
        let dl = specs.first { $0.name == "etl_download" }
        #expect(dl.map { "\($0.inputSchema)".contains("page_url 같은 페이지 주소가 아니라 id를 쓴다") } == true)
        // 남은 "eTL"도 학교 LMS 이름으로(9213955), 서울대 설명은 그대로.
        #expect(!specs.contains { $0.description.contains("eTL") || "\($0.inputSchema)".contains("eTL") })
        #expect(ToolSpecs.forSchool(.snu).map(\.description) == ToolSpecs.all.map(\.description))
    }
}

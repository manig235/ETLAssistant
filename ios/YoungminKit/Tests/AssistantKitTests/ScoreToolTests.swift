import Foundation
import Testing
import ETLKit
import NotifyKit
@testable import AssistantKit

/// 성적 통계 도구(Kotlin `ScoreStatsTools`): etl_grades의 분포·위치와 저장, score_stats 읽기,
/// 저장·고치기·지우기는 비서 쓰기 권한 "성적 통계"(끔/켬)를 따른다: 켬이면 확인 창·채팅 화면 없이 바로, 끔이면 목록에서 빠지고 거절.
struct ScoreToolTests {
    private let now = ISO8601DateFormatter().date(from: "2026-11-26T03:00:00Z")!

    private func fakeBox(_ gate: WriteApprovalGate, _ scores: ScoreStatsStore,
                         modes: @escaping @Sendable (WriteScope) -> WriteMode = { WritePolicy.stored($0, nil) }) -> Toolbox {
        let fake = FakeEtl(now: now)
        return Toolbox(tokens: { FakeEtl.token }, makeClient: { try EtlClient($0, fake: fake) }, approvals: gate,
                       myDeadlines: MyDeadlineStore(InMemoryStore()), timetableStore: TimetableStore(InMemoryStore()),
                       timetableChanges: TimetableChangeStore(InMemoryStore()), clock: { [now] in now },
                       writeModes: modes, scoreStats: scores, snapshot: SnapshotCache(InMemoryStore()))
    }

    @Test func gradesCarryDistributionAndAreSaved() async throws {
        let scores = ScoreStatsStore(InMemoryStore())
        let box = fakeBox(WriteApprovalGate(), scores)
        let out = parsed(await box.run(name: "etl_grades", argumentsJSON: #"{"course_id":101}"#).text)
        let row = try #require(out.optJSONArray("courses")?.optJSONObject(0)?.optJSONArray("graded_assignments")?.optJSONObject(0))
        #expect(row.optLong("assignment_id") == 1013)
        #expect(row.optJSONObject("stats")?.optDouble("mean") == 78.5)
        #expect(row.optString("position") == "평균보다 16.5점 높아요")
        #expect(scores.load().map(\.id) == ["etl:101:1013"])
        let read = parsed(await box.run(name: "score_stats", argumentsJSON: #"{"course_id":101}"#).text)
        #expect(read.optInt("count") == 1)
        #expect(read.optJSONArray("items")?.optJSONObject(0)?.optString("source") == "eTL")
        #expect(parsed(await box.run(name: "score_stats", argumentsJSON: #"{"course_id":0}"#).text).optString("error") == "course_id 는 0이 아닌 정수여야 해요")
    }

    @Test func onSavesUpdatesAndDeletesWithoutConfirmOrChatScreen() async throws {
        let gate = WriteApprovalGate()
        let scores = ScoreStatsStore(InMemoryStore())
        let box = fakeBox(gate, scores)
        #expect(parsed(await box.run(name: "score_stats_save", argumentsJSON: #"{"course":"회로"}"#).text).optString("error") == "title이 필요해요")
        #expect(parsed(await box.run(name: "score_stats_save", argumentsJSON: #"{"title":"중간고사","course":"회로","q1":80,"q3":40}"#).text)
            .optString("error") == "최저 ≤ 하위 25% ≤ 중간 ≤ 상위 25% ≤ 최고 순서가 맞지 않아요")

        let notices = NoticeBox()
        let sub = EtlEvents.subscribe { e in if case .notice(let t) = e, t.contains("성적 통계") { notices.add(t) } }
        defer { sub.cancel() }
        // 채팅 화면(host)이 없어도, 확인 창 없이 바로 저장한다(기본값 = 켬).
        let args = #"{"title":"중간고사","course_id":101,"mean":60,"q1":45,"median":60,"q3":75,"source_announcement_id":42}"#
        let out = parsed(await box.run(name: "score_stats_save", argumentsJSON: args).text)
        #expect(out.optBoolean("ok"), "\(out)")
        #expect(gate.pending().isEmpty)
        let id = out.optString("id")
        #expect(id.hasPrefix("manual:"))
        let saved = try #require(scores.load().single)
        // 과목 ID로 이름을 찾는다(저장된 통계 → 받아 둔 과제 → 시간표, 모두 없으면 "과목 N").
        #expect(saved.courseName == "과목 101")
        #expect(saved.source == .ANNOUNCEMENT)
        #expect(saved.sourceAnnouncementId == 42)
        #expect(notices.all.first?.hasPrefix("📊 성적 통계 저장: 과목 101 중간고사") == true)

        // id로 내 점수만 고친다(다른 값은 그대로).
        #expect(parsed(await box.run(name: "score_stats_save", argumentsJSON: #"{"id":"\#(id)","my_score":70}"#).text).optBoolean("updated"))
        #expect(scores.load().single?.myScore == 70)
        #expect(scores.load().single?.stats.q1 == 45)
        #expect(notices.all.contains { $0.hasPrefix("📊 성적 통계 고침:") })

        #expect(parsed(await box.run(name: "score_stats_delete", argumentsJSON: #"{"id":"\#(id)"}"#).text).optBoolean("ok"))
        #expect(scores.load().isEmpty)
        #expect(notices.all.contains { $0.hasPrefix("🗑 성적 통계에서 지움:") })
        #expect(parsed(await box.run(name: "score_stats_delete", argumentsJSON: #"{"id":"nope"}"#).text).optString("error")
            == "성적 통계 id nope 를 찾지 못했어요. score_stats로 확인해 주세요")
        #expect(gate.pending().isEmpty)
    }

    @Test func offHidesAndRefusesWrites() async {
        let scores = ScoreStatsStore(InMemoryStore())
        let box = fakeBox(WriteApprovalGate(), scores, modes: { $0 == .scores ? .off : WritePolicy.stored($0, nil) })
        let names = box.toolDefinitions.map(\.name)
        #expect(names.contains("score_stats"))
        #expect(!names.contains("score_stats_save") && !names.contains("score_stats_delete"))
        let out = parsed(await box.run(name: "score_stats_save", argumentsJSON: #"{"title":"중간고사","course":"회로","mean":60}"#).text)
        #expect(out.optString("error") == "설정에서 비서의 성적 통계 변경이 꺼져 있어요")
        #expect(scores.load().isEmpty)
        // 읽기는 그대로 된다.
        #expect(parsed(await box.run(name: "score_stats", argumentsJSON: "{}").text).optInt("count") == 0)
    }

    @Test func toolsAreRegisteredWithAndroidNames() {
        for n in ["score_stats", "score_stats_save", "score_stats_delete"] { #expect(ToolSpecs.names.contains(n), "\(n)") }
        #expect(ToolSpecs.writeTools.isSuperset(of: ["score_stats_save", "score_stats_delete"]))
        #expect(!ToolSpecs.writeTools.contains("score_stats"))
    }
}

/// 받은 채팅 알림 글(동시성 안전).
private final class NoticeBox: @unchecked Sendable {
    private let lock = NSLock()
    private var items: [String] = []
    func add(_ s: String) { lock.withLock { items.append(s) } }
    var all: [String] { lock.withLock { items } }
}

private extension Array {
    var single: Element? { count == 1 ? first : nil }
}

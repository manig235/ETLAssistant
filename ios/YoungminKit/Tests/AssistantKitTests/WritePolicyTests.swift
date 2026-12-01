import Foundation
import Testing
import ETLKit
import NotifyKit
@testable import AssistantKit

/// Kotlin `WritePolicyTest` 이식 + 도구 상자 연결(끔이면 목록에서 빠지고 거절, 추가는 자동, 설정 저장).
@Suite struct WritePolicyTests {
    private func message(_ body: () async throws -> Void) async -> String? {
        do { try await body(); return nil } catch let e as EtlException { return e.message } catch { return "\(error)" }
    }

    @Test func parallelAdditionsGetDifferentIdsEvenInTheSameMillisecond() async {
        let ids = await withTaskGroup(of: [Int64].self) { group in
            for _ in 0..<4 { group.addTask { (0..<100).map { _ in AssistantWriteIds.next(1_000) } } }
            var all: [Int64] = []
            for await part in group { all += part }
            return all
        }
        #expect(Set(ids).count == 400)
        #expect(ids.allSatisfy { $0 > 0 })
    }

    @Test func offDeniesEveryKindAndAskNeverRunsAutomatically() {
        for kind in WriteKind.allCases {
            #expect(WritePolicy.decide(.off, kind, 0) == .deny)
            #expect(WritePolicy.decide(.ask, kind, 0) == .ask)
        }
    }

    @Test func onlyAdditionsWithinTheSharedBudgetCanRunAutomatically() {
        for kind in [WriteKind.update, .delete] { #expect(WritePolicy.decide(.autoAdd, kind, 0) == .ask) }
        #expect(WritePolicy.decide(.autoAdd, .add, 4) == .auto)
        #expect(WritePolicy.decide(.autoAdd, .add, 5) == .ask)
        #expect(WritePolicy.decide(.autoAdd, .add, -1) == .ask)
    }

    @Test func unsetOrUnknownSavedModesDefaultToConfirmation() {
        #expect(WriteMode.parse(nil) == .ask)
        #expect(WriteMode.parse("unknown") == .ask)
        for m in WriteMode.allCases { #expect(WriteMode.parse(m.rawValue) == m) }
        #expect(WriteScope.allCases.map(\.rawValue) == ["DEADLINES", "TIMETABLE", "CALENDAR", "FILES", "SCORES"])
    }

    @Test func writeToolMappingCoversEveryScopeAndLeavesReadToolsAvailable() {
        let names: [WriteScope: [String]] = [
            .deadlines: ["my_deadline_add", "my_deadline_update", "my_deadline_delete"],
            .timetable: ["timetable_change_add", "timetable_change_delete"],
            .calendar: ["calendar_add", "calendar_update", "calendar_delete"],
            .files: ["make_pdf"],
            .scores: ["score_stats_save", "score_stats_delete"],
        ]
        for (scope, tools) in names { for t in tools { #expect(WritePolicy.operation(t)?.scope == scope, "\(t)") } }
        for t in ["my_deadlines", "etl_timetable", "calendar_events", "etl_download", "score_stats", "etl_grades"] {
            #expect(WritePolicy.operation(t) == nil, "\(t)")
        }
        // 앱에 있는 쓰기 도구는 모두 범위가 있다.
        for t in ToolSpecs.writeTools.union(["make_pdf"]) { #expect(WritePolicy.operation(t) != nil, "\(t)") }
    }

    @Test func concurrentClaimsCannotExceedFiveAutomaticWrites() async {
        let budget = WriteTurnBudget()
        budget.beginTurn()
        let autos = await withTaskGroup(of: Bool.self) { group in
            for _ in 0..<30 { group.addTask { budget.claim(.autoAdd, .add).decision == .auto } }
            var n = 0
            for await a in group where a { n += 1 }
            return n
        }
        #expect(autos == 5)
    }

    @Test func turnCompletionInvalidatesOldPermitsAndOnlyNewTurnsReplenishBudget() {
        let budget = WriteTurnBudget()
        #expect(budget.claim(.autoAdd, .add).decision == .ask)
        budget.beginTurn()
        let permit = budget.claim(.autoAdd, .add)
        #expect(budget.isCurrent(permit))
        budget.endTurn()
        #expect(!budget.isCurrent(permit))
        #expect(budget.claim(.autoAdd, .add).decision == .ask)
        budget.beginTurn()
        #expect(!budget.isCurrent(permit))
        for _ in 0..<5 { #expect(budget.claim(.autoAdd, .add).decision == .auto) }
        #expect(budget.claim(.autoAdd, .add).decision == .ask)
    }

    @Test func confirmationAndDenialsDoNotConsumeAutomaticBudget() {
        let budget = WriteTurnBudget()
        budget.beginTurn()
        for _ in 0..<10 {
            _ = budget.claim(.off, .add)
            _ = budget.claim(.ask, .add)
            _ = budget.claim(.autoAdd, .delete)
        }
        for _ in 0..<5 { #expect(budget.claim(.autoAdd, .add).decision == .auto) }
    }

    @Test func automaticWritesStillRequireAnAttachedForegroundHost() throws {
        let gate = WriteApprovalGate()
        #expect(throws: WriteApprovalGate.Denied.self) { try gate.executeAutomatic { Issue.record("No foreground host") } }
        let host = gate.attachHost()
        let done = try gate.executeAutomatic { "done" }
        #expect(done == "done")
        gate.detachHost(host)
        #expect(throws: WriteApprovalGate.Denied.self) { try gate.executeAutomatic { Issue.record("Host was detached") } }
    }

    @Test func budgetsAreSeparatePerConversationTurn() {
        let budget = WriteTurnBudget()
        budget.beginTurn("thread-a")
        budget.beginTurn("thread-b")
        for _ in 0..<5 { #expect(budget.claim(.autoAdd, .add, "thread-a").decision == .auto) }
        #expect(budget.claim(.autoAdd, .add, "thread-a").decision == .ask)
        let b = budget.claim(.autoAdd, .add, "thread-b")
        #expect(b.decision == .auto)
        // 대화 A가 끝나도 B의 허가는 그대로.
        budget.endTurn("thread-a")
        #expect(budget.isCurrent(b))
        // 대화를 모르는 호출은 자동으로 쓰지 않는다.
        #expect(budget.claim(.autoAdd, .add, "").decision == .ask)
        budget.endAll()
        #expect(!budget.isCurrent(b))
    }

    // 2026-11-28: make_pdf가 확인 창 없이(채팅 화면이 꺼졌거나 확인 창이 사라져) 거절되던 문제.
    @Test func fileCreationRunsDirectlyWithoutHostDialogOrBudget() async throws {
        let gate = WriteApprovalGate(timeout: 0.05)
        let budget = WriteTurnBudget()
        let runner = WriteRunner(gate, budget)
        for mode in [WriteMode.ask, .autoAdd] {
            // 채팅 화면이 붙어 있지 않아도, 턴을 몰라도, 확인 요청 없이 바로 만든다.
            let a = try await runner.run(.files, .add, modeOf: { _ in mode }, origin: nil, "PDF 만들기", "") { "pdf" }
            let b = try await runner.run(.files, .add, modeOf: { _ in mode }, origin: "thread-a", "PDF 만들기", "") { "pdf" }
            #expect(a == "pdf" && b == "pdf")
            #expect(gate.pending().isEmpty)
        }
        // PDF는 다른 범위의 자동 추가 한도를 쓰지 않는다.
        budget.beginTurn("thread-a")
        for _ in 0..<10 { try await runner.run(.files, .add, modeOf: { _ in .autoAdd }, origin: "thread-a", "PDF 만들기", "") {} }
        for _ in 0..<5 { #expect(budget.claim(.autoAdd, .add, "thread-a").decision == .auto) }
    }

    @Test func fileCreationStillRefusedWhenOffAndSettingIsReadBeforeRunning() async {
        let runner = WriteRunner(WriteApprovalGate(timeout: 0.05), WriteTurnBudget())
        let ran = Counter()
        let off = await message { try await runner.run(.files, .add, modeOf: { _ in .off }, origin: nil, "PDF 만들기", "") { _ = ran.inc() } }
        #expect(off == "설정에서 비서의 파일 만들기 변경이 꺼져 있어요")
        #expect(ran.value == 0)
    }

    @Test func scheduleWritesStillNeedTheForegroundConfirmation() async {
        let gate = WriteApprovalGate(timeout: 0.05)
        let runner = WriteRunner(gate, WriteTurnBudget())
        let ran = Counter()
        for scope in [WriteScope.deadlines, .timetable, .calendar] {
            for mode in [WriteMode.ask, .autoAdd] {
                // 채팅 화면이 없으면 확인할 수 없으므로 거절(턴을 모르면 자동 추가도 없음).
                let refused = await message { try await runner.run(scope, .add, modeOf: { _ in mode }, origin: nil, "추가", "") { _ = ran.inc() } }
                #expect(refused != nil)
            }
        }
        // 화면이 있어도 아무도 승인하지 않으면 시간 초과로 거절.
        _ = gate.attachHost()
        let timedOut = await message { try await runner.run(.deadlines, .add, modeOf: { _ in .ask }, origin: nil, "추가", "") { _ = ran.inc() } }
        #expect(timedOut != nil)
        #expect(ran.value == 0)
    }

    @Test func onlyAdditionsInUnreviewedScopesAreDirect() {
        #expect(WritePolicy.direct(.files, .add, .ask))
        #expect(WritePolicy.direct(.files, .add, .autoAdd))
        #expect(!WritePolicy.direct(.files, .add, .off))
        #expect(!WritePolicy.direct(.files, .update, .ask))
        #expect(!WritePolicy.direct(.files, .delete, .autoAdd))
        for scope in [WriteScope.deadlines, .timetable, .calendar] {
            #expect(scope.reviewed)
            for kind in WriteKind.allCases { for mode in WriteMode.allCases { #expect(!WritePolicy.direct(scope, kind, mode)) } }
        }
    }

    @Test func settingsOfferOnOffForFilesAndAllModesElsewhere() {
        #expect(WritePolicy.choices(.files) == [.off, .ask])
        #expect(WritePolicy.label(.files, .ask) == "켬(바로 만들기)")
        #expect(WritePolicy.label(.files, .off) == WriteMode.off.label)
        // 예전에 "추가는 자동"으로 저장한 파일 만들기는 켬으로 보인다.
        #expect(WritePolicy.shown(.files, .autoAdd) == .ask)
        #expect(WritePolicy.shown(.files, .off) == .off)
        #expect(WritePolicy.choices(.calendar) == WriteMode.allCases)
        #expect(WritePolicy.shown(.deadlines, .autoAdd) == .autoAdd)
        #expect(WritePolicy.label(.timetable, .ask) == WriteMode.ask.label)
        #expect(WriteMode.allCases.map(\.label) == ["끔(읽기만)", "매번 확인", "추가는 자동"])
        #expect(WriteScope.allCases.map(\.label) == ["내 마감·시험", "시간표 보강·휴강", "캘린더 일정", "파일 만들기", "성적 통계"])
    }

    // 2026-11-30 사용자 결정: 성적 통계 저장·고치기·지우기는 확인 창 없이 바로(폰 안 참고 데이터, 채팅 기록은 남김).
    @Test func scoreStatsWritesRunDirectlyForEveryKindUnlessOff() async throws {
        #expect(!WriteScope.scores.reviewed)
        for kind in WriteKind.allCases {
            for mode in [WriteMode.ask, .autoAdd] { #expect(WritePolicy.direct(.scores, kind, mode)) }
            #expect(!WritePolicy.direct(.scores, kind, .off))
        }
        let gate = WriteApprovalGate(timeout: 0.05)
        let budget = WriteTurnBudget()
        let runner = WriteRunner(gate, budget)
        budget.beginTurn("thread-a")
        for kind in WriteKind.allCases {
            // 채팅 화면이 없어도, 턴을 몰라도, 여러 번이어도 확인 요청 없이 바로.
            for _ in 0..<7 {
                let got = try await runner.run(.scores, kind, modeOf: { _ in .ask }, origin: nil, "성적 통계", "") { kind }
                #expect(got == kind)
            }
            let auto = try await runner.run(.scores, kind, modeOf: { _ in .autoAdd }, origin: "thread-a", "성적 통계", "") { kind }
            #expect(auto == kind)
        }
        #expect(gate.pending().isEmpty)
        // 다른 범위의 자동 추가 한도는 그대로.
        for _ in 0..<5 { #expect(budget.claim(.autoAdd, .add, "thread-a").decision == .auto) }
        let ran = Counter()
        let off = await message { try await runner.run(.scores, .delete, modeOf: { _ in .off }, origin: nil, "성적 통계 삭제", "") { _ = ran.inc() } }
        #expect(off == "설정에서 비서의 성적 통계 변경이 꺼져 있어요")
        #expect(ran.value == 0)
        #expect(WritePolicy.choices(.scores) == [.off, .ask])
        #expect(WritePolicy.label(.scores, .ask) == "켬(바로 저장)")
        #expect(WritePolicy.shown(.scores, .autoAdd) == .ask)
    }

    @Test func scheduleAdditionsDefaultToAutomaticButSavedChoicesWin() {
        #expect(WritePolicy.stored(.deadlines, nil) == .autoAdd)
        #expect(WritePolicy.stored(.timetable, nil) == .autoAdd)
        #expect(WritePolicy.stored(.calendar, nil) == .ask)
        #expect(WritePolicy.stored(.files, nil) == .ask)
        #expect(WritePolicy.stored(.scores, nil) == .ask)
        // 직접 고른 값은 그대로, 알 수 없는 값은 매번 확인.
        #expect(WritePolicy.stored(.deadlines, "ASK") == .ask)
        #expect(WritePolicy.stored(.timetable, "OFF") == .off)
        #expect(WritePolicy.stored(.deadlines, "weird") == .ask)
        // 기본 자동이어도 수정·삭제는 확인이고 추가는 한 턴 5개까지.
        let mode = WritePolicy.stored(.deadlines, nil)
        #expect(WritePolicy.decide(mode, .update, 0) == .ask)
        #expect(WritePolicy.decide(mode, .delete, 0) == .ask)
        #expect(WritePolicy.decide(mode, .add, 5) == .ask)
    }

    // MARK: 저장(Kotlin `WritePolicySettings`)

    @Test func settingsStoreOnlyExplicitChoicesAndAutoNeedsConsent() {
        let prefs = InMemoryStore()
        let s = WritePolicySettings(prefs)
        #expect(s.mode(.deadlines) == .autoAdd)
        #expect(s.mode(.calendar) == .ask)
        #expect(prefs.keys().isEmpty)
        #expect(!s.save(.calendar, .autoAdd))
        #expect(s.mode(.calendar) == .ask)
        #expect(s.save(.calendar, .autoAdd, consented: true))
        #expect(prefs.string("CALENDAR") == "AUTO_ADD")
        #expect(s.save(.deadlines, .off))
        #expect(s.mode(.deadlines) == .off)
        #expect(!s.toolEnabled("my_deadline_add") && !s.toolEnabled("my_deadline_delete"))
        #expect(s.toolEnabled("my_deadlines") && s.toolEnabled("calendar_add") && s.toolEnabled("make_pdf"))
    }

    // MARK: 도구 상자 연결

    @Test func offScopesAreHiddenFromTheToolListAndRejectedWhenCalled() async {
        let off: Set<WriteScope> = [.deadlines, .files]
        let mine = MyDeadlineStore(InMemoryStore())
        let box = makeToolbox(mine: mine, writeModes: { off.contains($0) ? .off : WritePolicy.stored($0, nil) })
        let names = box.toolDefinitions.map(\.name)
        for t in ["my_deadline_add", "my_deadline_update", "my_deadline_delete", "make_pdf"] { #expect(!names.contains(t), "\(t)") }
        for t in ["my_deadlines", "timetable_change_add", "calendar_add", "etl_digest"] { #expect(names.contains(t), "\(t)") }
        // 목록을 받은 뒤 끈 경우: 이미 알려진 호출도 실행하지 않고 켜는 곳을 알린다.
        let add = parsed(await box.run(name: "my_deadline_add", argumentsJSON: #"{"title":"서류","due":"2026-11-27 18:00"}"#).text)
        #expect(add.optString("error") == "설정에서 비서의 내 마감·시험 변경이 꺼져 있어요")
        #expect(mine.load().isEmpty)
        let pdf = parsed(await box.run(name: "make_pdf", argumentsJSON: ##"{"title":"요약","content_markdown":"# 하나"}"##).text)
        #expect(pdf.optString("error") == "설정에서 비서의 파일 만들기 변경이 꺼져 있어요")
        // 기본값이면 모든 도구가 보인다.
        #expect(makeToolbox().toolDefinitions.count == ToolSpecs.all.count)
    }

    @Test func defaultAutoAddWritesWithoutDialogOnlyWithinATurnAndWithTheChatAttached() async throws {
        let gate = WriteApprovalGate()
        let mine = MyDeadlineStore(InMemoryStore())
        let box = makeToolbox(gate: gate, mine: mine)
        let args = { (i: Int) in #"{"title":"서류 \#(i)","due":"2026-11-27 18:00"}"# }
        _ = gate.attachHost()
        let requests = RequestObserver(gate)
        gate.beginTurn(origin: "chat-a")
        for i in 1...5 {
            let out = parsed(await ToolOrigin.$chatId.withValue("chat-a") { await box.run(name: "my_deadline_add", argumentsJSON: args(i)).text })
            #expect(out.optBoolean("ok"), "\(i)")
        }
        #expect(mine.load().count == 5)
        #expect(Set(mine.load().map(\.id)).count == 5)
        #expect(gate.pending().isEmpty)
        // 여섯 번째 추가는 확인을 거친다.
        let sixth = Task { await ToolOrigin.$chatId.withValue("chat-a") { await box.run(name: "my_deadline_add", argumentsJSON: args(6)).text } }
        let req = try #require(await requests.next())
        #expect(req.operation == "마감 추가")
        #expect(req.origin == "chat-a")
        gate.endTurn(origin: "chat-a")
        #expect(parsed(await sixth.value).optString("error").hasPrefix("변경을 승인하지 않아 실행하지 않았어요"))
        #expect(mine.load().count == 5)
        // 턴이 끝나면 자동 추가는 없고 다시 확인을 거친다.
        gate.cancelAll()
        let afterTurn = Task { await ToolOrigin.$chatId.withValue("chat-a") { await box.run(name: "my_deadline_add", argumentsJSON: args(7)).text } }
        _ = try #require(await requests.next())
        gate.cancelAll()
        #expect(parsed(await afterTurn.value).optString("error").hasPrefix("변경을 승인하지 않아"))
        #expect(mine.load().count == 5)
    }
}

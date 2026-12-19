package kr.snu.etlassistant.etl

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WritePolicyTest {
    @Test fun parallelAdditionsGetDifferentIdsEvenInTheSameMillisecond() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (1..4).map { pool.submit<List<Long>> { List(100) { AssistantWriteIds.next() } } }
            val ids = jobs.flatMap { it.get(2, TimeUnit.SECONDS) }
            assertEquals(400, ids.toSet().size)
            assertTrue(ids.all { it > 0 })
        } finally { pool.shutdownNow() }
    }

    @Test fun offDeniesEveryKindAndAskNeverRunsAutomatically() {
        for (kind in WriteKind.entries) {
            assertEquals(WritePolicy.Decision.DENY, WritePolicy.decide(WriteMode.OFF, kind, 0))
            assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(WriteMode.ASK, kind, 0))
        }
    }

    @Test fun onlyAdditionsWithinTheSharedBudgetCanRunAutomatically() {
        for (kind in listOf(WriteKind.UPDATE, WriteKind.DELETE)) {
            assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(WriteMode.AUTO_ADD, kind, 0))
        }
        assertEquals(WritePolicy.Decision.AUTO, WritePolicy.decide(WriteMode.AUTO_ADD, WriteKind.ADD, 4))
        assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(WriteMode.AUTO_ADD, WriteKind.ADD, 5))
        assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(WriteMode.AUTO_ADD, WriteKind.ADD, -1))
    }

    @Test fun unsetOrUnknownSavedModesDefaultToConfirmation() {
        assertEquals(WriteMode.ASK, WriteMode.parse(null))
        assertEquals(WriteMode.ASK, WriteMode.parse("unknown"))
        WriteMode.entries.forEach { assertEquals(it, WriteMode.parse(it.name)) }
    }

    @Test fun writeToolMappingCoversEveryScopeAndLeavesReadToolsAvailable() {
        val names = mapOf(
            WriteScope.DEADLINES to listOf("my_deadline_add", "my_deadline_update", "my_deadline_delete"),
            WriteScope.TIMETABLE to listOf("timetable_change_add", "timetable_change_delete"),
            WriteScope.CALENDAR to listOf("calendar_add", "calendar_update", "calendar_delete"),
            WriteScope.FILES to listOf("make_pdf"),
            WriteScope.SCORES to listOf("score_stats_save", "score_stats_delete"),
        )
        names.forEach { (scope, tools) -> tools.forEach { assertEquals(scope, WritePolicy.operation(it)!!.scope) } }
        listOf("my_deadlines", "etl_timetable", "calendar_events", "etl_download", "score_stats", "etl_grades").forEach { assertNull(WritePolicy.operation(it)) }
    }

    @Test fun concurrentClaimsCannotExceedFiveAutomaticWrites() {
        val budget = WriteTurnBudget()
        budget.beginTurn()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val jobs = (1..30).map { pool.submit<WriteTurnBudget.Permit> { budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD) } }
            assertEquals(5, jobs.map { it.get(2, TimeUnit.SECONDS) }.count { it.decision == WritePolicy.Decision.AUTO })
        } finally { pool.shutdownNow() }
    }

    @Test fun turnCompletionInvalidatesOldPermitsAndOnlyNewTurnsReplenishBudget() {
        val budget = WriteTurnBudget()
        assertEquals(WritePolicy.Decision.ASK, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD).decision)
        budget.beginTurn()
        val permit = budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD)
        assertTrue(budget.isCurrent(permit))
        budget.endTurn()
        assertFalse(budget.isCurrent(permit))
        assertEquals(WritePolicy.Decision.ASK, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD).decision)
        budget.beginTurn()
        assertFalse(budget.isCurrent(permit))
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD).decision) }
        assertEquals(WritePolicy.Decision.ASK, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD).decision)
    }

    @Test fun confirmationAndDenialsDoNotConsumeAutomaticBudget() {
        val budget = WriteTurnBudget()
        budget.beginTurn()
        repeat(10) {
            budget.claim(WriteMode.OFF, WriteKind.ADD)
            budget.claim(WriteMode.ASK, WriteKind.ADD)
            budget.claim(WriteMode.AUTO_ADD, WriteKind.DELETE)
        }
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD).decision) }
    }

    // 2026-12-08 사용자 보고: 답하는 동안 채팅 화면을 끄면(화면 분리) 마지막 내 일정 등록이 거절됐다. 자동 추가는 화면 없이 된다.
    @Test fun automaticWritesRunWithoutAnAttachedForegroundHost() {
        val gate = WriteApprovalGate()
        assertEquals("done", gate.executeAutomatic { "done" })
        val host = gate.attachHost()
        gate.detachHost(host)
        assertEquals("done", gate.executeAutomatic { "done" })
    }

    @Test fun automaticAddWithoutHostRunsOnlyWithinBudgetAndAutoMode() {
        val gate = WriteApprovalGate(timeoutMillis = 50)
        val budget = WriteTurnBudget()
        val runner = WriteRunner(gate, budget)
        budget.beginTurn("thread-a")
        var writes = 0
        repeat(5) { runner.run(WriteScope.DEADLINES, WriteKind.ADD, { WriteMode.AUTO_ADD }, "thread-a", "추가", "") { writes++ } }
        assertEquals(5, writes)
        assertTrue(gate.pending().isEmpty())
        // 한도를 넘으면 확인이 필요하다: 화면이 없으면 알림으로 묻고, 아무도 답하지 않으면 시간 초과로 거절.
        try { runner.run(WriteScope.DEADLINES, WriteKind.ADD, { WriteMode.AUTO_ADD }, "thread-a", "추가", "") { writes++ }; fail() } catch (_: EtlException) { }
        // 수정·삭제도 확인이 필요하고, 답이 없으면 거절.
        for (kind in listOf(WriteKind.UPDATE, WriteKind.DELETE)) {
            try { runner.run(WriteScope.DEADLINES, kind, { WriteMode.AUTO_ADD }, "thread-a", "고치기", "") { writes++ }; fail() } catch (_: EtlException) { }
        }
        assertEquals(5, writes)
        // 실행 직전에 설정이 바뀌면(자동 → 확인) 쓰지 않는다.
        budget.beginTurn("thread-b")
        var mode = WriteMode.AUTO_ADD
        try {
            runner.run(WriteScope.DEADLINES, WriteKind.ADD, { mode.also { mode = WriteMode.ASK } }, "thread-b", "추가", "") { writes++ }
            fail()
        } catch (_: EtlException) { }
        assertEquals(5, writes)
    }

    @Test fun budgetsAreSeparatePerConversationTurn() {
        val budget = WriteTurnBudget()
        budget.beginTurn("thread-a")
        budget.beginTurn("thread-b")
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "thread-a").decision) }
        assertEquals(WritePolicy.Decision.ASK, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "thread-a").decision)
        val b = budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "thread-b")
        assertEquals(WritePolicy.Decision.AUTO, b.decision)
        // 대화 A가 끝나도 B의 허가는 그대로.
        budget.endTurn("thread-a")
        assertTrue(budget.isCurrent(b))
        // 스레드를 모르는 호출은 자동으로 쓰지 않는다.
        assertEquals(WritePolicy.Decision.ASK, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "").decision)
        budget.endAll()
        assertFalse(budget.isCurrent(b))
    }

    // 2026-11-28: make_pdf가 확인 창 없이(채팅 화면이 꺼졌거나 확인 창이 사라져) "변경을 승인하지 않아 실행하지 않았어요"로 거절되던 문제.
    @Test fun fileCreationRunsDirectlyWithoutHostDialogOrBudget() {
        val gate = WriteApprovalGate(timeoutMillis = 50)
        val budget = WriteTurnBudget()
        val runner = WriteRunner(gate, budget)
        for (mode in listOf(WriteMode.ASK, WriteMode.AUTO_ADD)) {
            // 채팅 화면이 붙어 있지 않아도, 턴을 몰라도, 확인 요청 없이 바로 만든다.
            assertEquals("pdf", runner.run(WriteScope.FILES, WriteKind.ADD, { mode }, null, "PDF 만들기", "") { "pdf" })
            assertEquals("pdf", runner.run(WriteScope.FILES, WriteKind.ADD, { mode }, "thread-a", "PDF 만들기", "") { "pdf" })
            assertTrue(gate.pending().isEmpty())
        }
        // PDF는 다른 범위의 자동 추가 한도를 쓰지 않는다.
        budget.beginTurn("thread-a")
        repeat(10) { runner.run(WriteScope.FILES, WriteKind.ADD, { WriteMode.AUTO_ADD }, "thread-a", "PDF 만들기", "") { } }
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "thread-a").decision) }
    }

    @Test fun fileCreationStillRefusedWhenOffAndSettingIsReadBeforeRunning() {
        val runner = WriteRunner(WriteApprovalGate(timeoutMillis = 50), WriteTurnBudget())
        var ran = false
        val off = try { runner.run(WriteScope.FILES, WriteKind.ADD, { WriteMode.OFF }, null, "PDF 만들기", "") { ran = true }; null } catch (e: EtlException) { e.message }
        assertEquals("설정에서 비서의 파일 만들기 변경이 꺼져 있어요", off)
        assertFalse(ran)
    }

    @Test fun scheduleWritesStillNeedAConfirmation() {
        val gate = WriteApprovalGate(timeoutMillis = 50)
        val runner = WriteRunner(gate, WriteTurnBudget())
        for (scope in listOf(WriteScope.DEADLINES, WriteScope.TIMETABLE, WriteScope.CALENDAR)) {
            for (mode in listOf(WriteMode.ASK, WriteMode.AUTO_ADD)) {
                var ran = false
                // 화면이 없으면 알림으로 묻는다. 답이 없으면 시간 초과로 거절(턴을 모르면 자동 추가도 없음).
                try { runner.run(scope, WriteKind.ADD, { mode }, null, "추가", "") { ran = true }; fail() } catch (_: EtlException) { }
                assertFalse(ran)
            }
        }
        // 화면이 있어도 아무도 승인하지 않으면 시간 초과로 거절.
        gate.attachHost()
        var ran = false
        try { runner.run(WriteScope.DEADLINES, WriteKind.ADD, { WriteMode.ASK }, null, "추가", "") { ran = true }; fail() } catch (_: EtlException) { }
        assertFalse(ran)
    }

    // 2026-12-08: 화면 없이 확인이 필요한 쓰기는 알림의 [허용]으로 실행된다.
    @Test fun confirmationWithoutScreenRunsWhenTheNotificationApproves() {
        val gate = WriteApprovalGate()
        val runner = WriteRunner(gate, WriteTurnBudget())
        gate.listeners += { gate.notices().forEach { gate.decideFromNotification(it.request.id, it.secret, true) } }
        var ran = false
        runner.run(WriteScope.DEADLINES, WriteKind.DELETE, { WriteMode.ASK }, "thread-a", "삭제", "A") { ran = true }
        assertTrue(ran)
    }

    @Test fun onlyAdditionsInUnreviewedScopesAreDirect() {
        assertTrue(WritePolicy.direct(WriteScope.FILES, WriteKind.ADD, WriteMode.ASK))
        assertTrue(WritePolicy.direct(WriteScope.FILES, WriteKind.ADD, WriteMode.AUTO_ADD))
        assertFalse(WritePolicy.direct(WriteScope.FILES, WriteKind.ADD, WriteMode.OFF))
        assertFalse(WritePolicy.direct(WriteScope.FILES, WriteKind.UPDATE, WriteMode.ASK))
        assertFalse(WritePolicy.direct(WriteScope.FILES, WriteKind.DELETE, WriteMode.AUTO_ADD))
        for (scope in listOf(WriteScope.DEADLINES, WriteScope.TIMETABLE, WriteScope.CALENDAR)) {
            assertTrue(scope.reviewed)
            for (kind in WriteKind.entries) for (mode in WriteMode.entries) assertFalse(WritePolicy.direct(scope, kind, mode))
        }
    }

    @Test fun settingsOfferOnOffForFilesAndAllModesElsewhere() {
        assertEquals(listOf(WriteMode.OFF, WriteMode.ASK), WritePolicy.choices(WriteScope.FILES))
        assertEquals("켬(바로 만들기)", WritePolicy.label(WriteScope.FILES, WriteMode.ASK))
        assertEquals(WriteMode.OFF.label, WritePolicy.label(WriteScope.FILES, WriteMode.OFF))
        // 예전에 "추가는 자동"으로 저장한 파일 만들기는 켬으로 보인다.
        assertEquals(WriteMode.ASK, WritePolicy.shown(WriteScope.FILES, WriteMode.AUTO_ADD))
        assertEquals(WriteMode.OFF, WritePolicy.shown(WriteScope.FILES, WriteMode.OFF))
        assertEquals(WriteMode.entries, WritePolicy.choices(WriteScope.CALENDAR))
        assertEquals(WriteMode.AUTO_ADD, WritePolicy.shown(WriteScope.DEADLINES, WriteMode.AUTO_ADD))
        assertEquals(WriteMode.ASK.label, WritePolicy.label(WriteScope.TIMETABLE, WriteMode.ASK))
    }

    // 2026-11-30 사용자 결정: 성적 통계 저장·고치기·지우기는 확인 창 없이 바로(폰 안 참고 데이터, 채팅 기록은 남김).
    @Test fun scoreStatsWritesRunDirectlyForEveryKindUnlessOff() {
        assertFalse(WriteScope.SCORES.reviewed)
        for (kind in WriteKind.entries) {
            for (mode in listOf(WriteMode.ASK, WriteMode.AUTO_ADD)) assertTrue(WritePolicy.direct(WriteScope.SCORES, kind, mode))
            assertFalse(WritePolicy.direct(WriteScope.SCORES, kind, WriteMode.OFF))
        }
        val gate = WriteApprovalGate(timeoutMillis = 50)
        val budget = WriteTurnBudget()
        val runner = WriteRunner(gate, budget)
        budget.beginTurn("thread-a")
        for (kind in WriteKind.entries) {
            // 채팅 화면이 없어도, 턴을 몰라도, 여러 번이어도 확인 요청 없이 바로.
            repeat(7) { assertEquals(kind, runner.run(WriteScope.SCORES, kind, { WriteMode.ASK }, null, "성적 통계", "") { kind }) }
            assertEquals(kind, runner.run(WriteScope.SCORES, kind, { WriteMode.AUTO_ADD }, "thread-a", "성적 통계", "") { kind })
        }
        assertTrue(gate.pending().isEmpty())
        // 다른 범위의 자동 추가 한도는 그대로.
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "thread-a").decision) }
        var ran = false
        val off = try { runner.run(WriteScope.SCORES, WriteKind.DELETE, { WriteMode.OFF }, null, "성적 통계 삭제", "") { ran = true }; null } catch (e: EtlException) { e.message }
        assertEquals("설정에서 비서의 성적 통계 변경이 꺼져 있어요", off)
        assertFalse(ran)
        assertEquals(listOf(WriteMode.OFF, WriteMode.ASK), WritePolicy.choices(WriteScope.SCORES))
        assertEquals("켬(바로 저장)", WritePolicy.label(WriteScope.SCORES, WriteMode.ASK))
        assertEquals(WriteMode.ASK, WritePolicy.shown(WriteScope.SCORES, WriteMode.AUTO_ADD))
    }

    @Test fun scheduleAdditionsDefaultToAutomaticButSavedChoicesWin() {
        assertEquals(WriteMode.AUTO_ADD, WritePolicy.stored(WriteScope.DEADLINES, null))
        assertEquals(WriteMode.AUTO_ADD, WritePolicy.stored(WriteScope.TIMETABLE, null))
        assertEquals(WriteMode.ASK, WritePolicy.stored(WriteScope.CALENDAR, null))
        assertEquals(WriteMode.ASK, WritePolicy.stored(WriteScope.FILES, null))
        assertEquals(WriteMode.ASK, WritePolicy.stored(WriteScope.SCORES, null))
        // 직접 고른 값은 그대로, 알 수 없는 값은 매번 확인.
        assertEquals(WriteMode.ASK, WritePolicy.stored(WriteScope.DEADLINES, "ASK"))
        assertEquals(WriteMode.OFF, WritePolicy.stored(WriteScope.TIMETABLE, "OFF"))
        assertEquals(WriteMode.ASK, WritePolicy.stored(WriteScope.DEADLINES, "weird"))
        // 기본 자동이어도 수정·삭제는 확인이고 추가는 한 턴 5개까지.
        val mode = WritePolicy.stored(WriteScope.DEADLINES, null)
        assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(mode, WriteKind.UPDATE, 0))
        assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(mode, WriteKind.DELETE, 0))
        assertEquals(WritePolicy.Decision.ASK, WritePolicy.decide(mode, WriteKind.ADD, 5))
    }
}

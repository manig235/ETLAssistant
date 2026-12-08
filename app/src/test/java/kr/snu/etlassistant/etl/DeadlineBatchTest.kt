package kr.snu.etlassistant.etl

import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DeadlineBatchTest {
    private val now = Instant.parse("2026-12-08T00:00:00Z")
    private fun ids(): () -> Long { var n = 100L; return { n++ } }
    private fun kst(s: String) = java.time.LocalDateTime.parse(s.replace(' ', 'T')).atZone(EtlLogic.KST).toInstant()

    @Test fun eachItemIsParsedLikeAddAndBadItemsAreNotSelectable() {
        val rows = DeadlineBatch.rows(listOf(
            JSONObject().put("title", "중간고사").put("kind", "exam").put("start", "2026-12-20 10:00").put("course", "자료구조").put("memo", "공지: 중간고사 안내"),
            JSONObject().put("title", "보고서").put("due", "2026-12-15 23:59"),
            JSONObject().put("title", "날짜 없음").put("due", "10주차"),
            JSONObject().put("title", "반복 시험").put("kind", "exam").put("start", "2026-12-21 10:00").put("repeat", "weekly"),
        ), emptyList(), now, ids())
        assertEquals(listOf(true, true, false, false), rows.map { it.selectable })
        assertEquals(listOf(true, true, false, false), rows.map { it.checked })
        assertEquals(MyKind.EXAM, rows[0].deadline!!.kind)
        assertEquals(kst("2026-12-20 10:00"), rows[0].deadline!!.due)
        assertNotNull(rows[2].error)
        assertTrue(DeadlineBatch.rowText(0, rows[0]).contains("근거: 공지: 중간고사 안내"))
        assertTrue(DeadlineBatch.rowText(2, rows[2]).startsWith("3번 항목을 읽지 못했어요"))
    }

    @Test fun duplicatesAreSameDayCourseExamOrSameTitleAndStartUnchecked() {
        val existing = listOf(MyDeadline(1, "Midterm", kst("2026-12-20 14:00"), kind = MyKind.EXAM, course = "자료구조"),
            MyDeadline(2, "보고서 제출", kst("2026-12-15 18:00")))
        val rows = DeadlineBatch.rows(listOf(
            JSONObject().put("title", "중간고사").put("kind", "exam").put("start", "2026-12-20 10:00").put("course", "2026-2 자료구조 (001)"),
            JSONObject().put("title", "보고서  제출").put("due", "2026-12-15 23:59"),
            JSONObject().put("title", "중간고사").put("kind", "exam").put("start", "2026-12-20 10:00").put("course", "알고리즘"),
            JSONObject().put("title", "보고서 제출").put("due", "2026-12-16 23:59"),
            JSONObject().put("title", "퀴즈").put("due", "2026-12-17 10:00"),
            JSONObject().put("title", "퀴즈").put("due", "2026-12-17 12:00"), // 같은 목록 안 중복
        ), existing, now, ids())
        assertEquals(listOf(true, true, false, false, false, true), rows.map { it.duplicate })
        assertEquals(listOf(false, false, true, true, true, false), rows.map { it.checked })
        assertTrue(DeadlineBatch.rowText(0, rows[0]).endsWith("이미 있음"))
        assertTrue(DeadlineBatch.summary(rows).contains("허용하면 3개"))
    }

    @Test fun onlyChosenSelectableRowsAreSavedAndResultExplainsSkips() {
        val rows = DeadlineBatch.rows(listOf(
            JSONObject().put("title", "A").put("due", "2026-12-15 10:00"),
            JSONObject().put("title", "B").put("due", "모름"),
            JSONObject().put("title", "C").put("due", "2026-12-16 10:00"),
        ), emptyList(), now, ids())
        val chosen = DeadlineBatch.chosen(rows, setOf(0, 1))
        assertEquals(listOf("A"), chosen.map { it.title })
        val r = DeadlineBatch.result(rows, chosen.map { it.id }.toSet())
        assertEquals(1, r.getInt("added_count"))
        assertEquals(2, r.getInt("skipped_count"))
        assertTrue(r.getJSONArray("skipped").getJSONObject(0).getString("reason").startsWith("형식 오류"))
        assertEquals("사용자가 빼기로 함", r.getJSONArray("skipped").getJSONObject(1).getString("reason"))
    }

    private fun items() = listOf(WriteApprovalGate.Item("A", true, true), WriteApprovalGate.Item("B", false, true), WriteApprovalGate.Item("C", true, false))

    @Test fun reviewAlwaysAsksEvenInAutoModeAndUsesScreenSelection() {
        val gate = WriteApprovalGate()
        val runner = WriteRunner(gate, WriteTurnBudget())
        val host = gate.attachHost()
        // 고를 수 없는 줄(C)은 골라도 빠진다.
        gate.listeners += { gate.pending().forEach { gate.decide(host, it.id, true, setOf(1, 2)) } }
        val picked = runner.review(WriteScope.DEADLINES, { WriteMode.AUTO_ADD }, "thread-a", "일괄", "", items()) { it }
        assertEquals(setOf(1), picked)
    }

    @Test fun notificationApprovalTakesInitiallyCheckedRows() {
        val gate = WriteApprovalGate()
        val runner = WriteRunner(gate, WriteTurnBudget())
        gate.listeners += { gate.notices().forEach { gate.decideFromNotification(it.request.id, it.secret, true) } }
        assertEquals(setOf(0), runner.review(WriteScope.DEADLINES, { WriteMode.ASK }, null, "일괄", "", items()) { it })
    }

    @Test fun reviewRefusedWhenOffOrUnanswered() {
        val runner = WriteRunner(WriteApprovalGate(timeoutMillis = 50), WriteTurnBudget())
        for (mode in listOf(WriteMode.OFF, WriteMode.AUTO_ADD)) {
            var ran = false
            try { runner.review(WriteScope.DEADLINES, { mode }, "t", "일괄", "", items()) { ran = true }; fail() } catch (_: EtlException) { }
            assertFalse(ran)
        }
    }

    @Test fun reviewDoesNotUseTheAutoAddBudget() {
        val gate = WriteApprovalGate()
        val budget = WriteTurnBudget()
        val runner = WriteRunner(gate, budget)
        budget.beginTurn("t")
        gate.listeners += { gate.notices().forEach { gate.decideFromNotification(it.request.id, it.secret, true) } }
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit { runner.review(WriteScope.DEADLINES, { WriteMode.AUTO_ADD }, "t", "일괄", "", items()) { it } }.get(2, TimeUnit.SECONDS)
        } finally { worker.shutdownNow() }
        repeat(5) { assertEquals(WritePolicy.Decision.AUTO, budget.claim(WriteMode.AUTO_ADD, WriteKind.ADD, "t").decision) }
    }
}

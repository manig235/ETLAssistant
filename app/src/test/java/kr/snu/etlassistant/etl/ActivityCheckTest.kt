package kr.snu.etlassistant.etl

import kr.snu.etlassistant.etl.ActivityCheck.Reason
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityCheckTest {
    private val now = 10_000_000L
    private val recent = now - 20 * 60 * 1000L
    private val old = now - ActivityCheck.FULL_INTERVAL_MILLIS

    private fun decide(manual: Boolean = false, canvas: Boolean = true, last: Long = recent, stored: String? = "a", current: String? = "a") =
        ActivityCheck.decide(manual, canvas, last, now, stored, current)

    @Test fun canvas() {
        assertEquals(Reason.UNCHANGED, decide())
        assertEquals(Reason.CHANGED, decide(current = "b"))
        assertEquals(Reason.CHANGED, decide(stored = null)) // 처음
        assertEquals(Reason.STALE, decide(last = old))
        assertEquals(Reason.STALE, decide(last = now + 1000)) // 시계가 뒤로 감
        assertEquals(Reason.FAILED, decide(current = null))
        assertEquals(Reason.MANUAL, decide(manual = true))
    }

    @Test fun moodleAndDemoHourly() {
        assertEquals(Reason.WAIT, decide(canvas = false, current = null))
        assertEquals(Reason.STALE, decide(canvas = false, last = old, current = null))
        assertEquals(Reason.MANUAL, decide(canvas = false, manual = true, current = null))
        assertEquals(listOf(false, true), listOf(Reason.WAIT.full, Reason.STALE.full))
    }

    @Test fun print() {
        val a = JSONArray("""[{"id":1,"updated_at":"2026-12-08T01:00:00Z","read_state":true},{"id":2,"updated_at":"x"}]""")
        val b = JSONArray("""[{"id":1,"updated_at":"2026-12-08T01:00:00Z","read_state":false},{"id":2,"updated_at":"x"}]""")
        val c = JSONArray("""[{"id":1,"updated_at":"2026-12-08T02:00:00Z"},{"id":2,"updated_at":"x"}]""")
        assertEquals(ActivityCheck.print(a), ActivityCheck.print(b)) // 읽음 표시는 무시
        assertNotEquals(ActivityCheck.print(a), ActivityCheck.print(c))
        assertEquals("", ActivityCheck.print(JSONArray()))
        assertNull(ActivityCheck.print(org.json.JSONObject()))
    }
}

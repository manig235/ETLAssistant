package kr.snu.etlassistant.notify

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SemesterBreakTest {
    @Test fun nextTermUsesTheYearAcrossWinter() {
        for ((day, next) in listOf("2026-12-24" to "2027-03-01", "2027-02-28" to "2027-03-01",
            "2027-03-01" to "2027-09-01", "2027-06-22" to "2027-09-01", "2027-09-01" to "2028-03-01")) {
            assertEquals(LocalDate.parse(next), SemesterBreak.nextTerm(LocalDate.parse(day)))
        }
    }

    @Test fun onlyRecurringSlotsAreConsumedUntilMidnightKorea() {
        val start = Instant.parse("2027-02-28T15:00:00Z")
        val settings = NotifySettings(resumeDate = LocalDate.parse("2027-03-01"))
        val notices = Channel.values().map { Notice(it, "", "", tag = it.id, firedKeys = listOf(it.id)) }
        val plan = Plan(notices, listOf("existing"), true)
        val filtered = SemesterBreak.filter(plan, settings, start.minusSeconds(1))
        assertEquals(plan.copy(notices = notices.filterNot { it.channel in listOf(Channel.CLASS, Channel.MEAL) },
            silentKeys = listOf("existing", Channel.CLASS.id, Channel.MEAL.id)), filtered)
        assertSame(plan, SemesterBreak.filter(plan, settings, start))
        assertSame(plan, SemesterBreak.filter(plan, NotifySettings(), start.minusSeconds(1)))
    }
}

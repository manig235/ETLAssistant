package kr.snu.etlassistant.notify

import java.time.Instant
import java.time.LocalDate
import kr.snu.etlassistant.etl.EtlLogic

internal object SemesterBreak {
    fun nextTerm(today: LocalDate): LocalDate = when (today.monthValue) {
        1, 2 -> LocalDate.of(today.year, 3, 1)
        in 3..8 -> LocalDate.of(today.year, 9, 1)
        else -> LocalDate.of(today.year + 1, 3, 1)
    }

    fun active(settings: NotifySettings, now: Instant): Boolean =
        settings.resumeDate?.let { now.atZone(EtlLogic.KST).toLocalDate() < it } == true

    // Keep scheduling so reminders resume even if the app is never opened over break.
    // Consume muted slots so switching back on cannot replay them.
    fun filter(plan: Plan, settings: NotifySettings, now: Instant): Plan {
        if (!active(settings, now)) return plan
        val (muted, kept) = plan.notices.partition { it.channel == Channel.CLASS || it.channel == Channel.MEAL }
        return plan.copy(notices = kept, silentKeys = plan.silentKeys + muted.flatMap { it.firedKeys })
    }
}

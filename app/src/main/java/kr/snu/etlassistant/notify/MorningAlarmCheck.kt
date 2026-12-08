package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.TimetableLogic
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 내일 아침 수업 알람 확인(2026-12-08, 순수). 다음 날 첫 수업이 12시 전에 시작하는데 폰의 다음 알람([nextAlarm],
 * `AlarmManager.getNextAlarmClock`)이 그 아침(04:00 ~ 수업 시작)에 없으면 전날 21시부터 한 번 알린다.
 * 다음 알람이 그보다 앞(오늘 밤)이면 그 알람이 지난 뒤 다시 본다(그 알람 뒤의 다음 알람은 아직 모른다).
 * 다음 알람이 시계 앱 것이 아니면(삼성 Find My Mobile·캘린더 일정 알림도 `setAlarmClock`을 쓴다, 2026-12-08 S908N) 기상 알람으로
 * 치지 않고 그 알람이 지난 뒤 다시 본다. 그 재확인이 04시를 넘기면 [waitKey]를 남겨 수업 시작 전까지 같은 아침을 계속 본다.
 */
object MorningAlarmCheck {
    const val CHECK_HOUR = 21
    const val WAKE_HOUR = 4
    const val LEAD_MINUTES = 90L
    private val NOON: LocalTime = LocalTime.NOON

    enum class Verdict { NO_CLASS, WAIT, DEFER, HAS_ALARM, MISSING }

    data class Result(val verdict: Verdict, val date: LocalDate, val first: TimetableLogic.ClassRow? = null, val recheckAt: Instant? = null)

    /** 시계 앱에 넘길 알람(수업 시작 [LEAD_MINUTES]분 전). */
    data class Alarm(val hour: Int, val minute: Int, val message: String)

    fun key(date: LocalDate) = "morning-alarm:$date"

    /** 시계 앱이 아닌 알람 때문에 04시 뒤로 미룬 아침(그 아침을 수업 시작 전까지 계속 본다). */
    fun waitKey(date: LocalDate) = "morning-alarm-wait:$date"

    /** 지금 확인할 아침: 04시 전이면 오늘, 아니면 내일. */
    fun targetDate(now: Instant, zone: ZoneId): LocalDate {
        val local = now.atZone(zone)
        return if (local.hour < WAKE_HOUR) local.toLocalDate() else local.toLocalDate().plusDays(1)
    }

    /** 전날 21시 ~ 그날 04시 사이인가(알람 변경을 다시 볼 때만 쓴다). */
    fun inWindow(now: Instant, zone: ZoneId): Boolean = now.atZone(zone).hour.let { it >= CHECK_HOUR || it < WAKE_HOUR }

    private fun startOf(r: TimetableLogic.ClassRow): LocalTime? = runCatching { r.start.trim().split(':').let { LocalTime.of(it[0].toInt(), it[1].toInt()) } }.getOrNull() // "9:30"도

    /** 정오 전에 시작하는 첫 수업(휴강은 [TimetableLogic.Day.classes]에 이미 없다). */
    fun firstMorningClass(day: TimetableLogic.Day): TimetableLogic.ClassRow? =
        day.classes.mapNotNull { r -> startOf(r)?.takeIf { it < NOON }?.let { r to it } }.minByOrNull { it.second }?.first

    private fun windowStart(date: LocalDate, zone: ZoneId): Instant = date.minusDays(1).atTime(CHECK_HOUR, 0).atZone(zone).toInstant()

    /**
     * [nextIsClock]: 다음 알람을 시계 앱이 걸었나. [waiting]: 이 아침을 04시 뒤로 미뤄 두었나([waitKey]).
     * 04시가 지나면 미뤄 둔 아침만, 그것도 수업 시작 전까지만 본다.
     */
    fun judge(day: TimetableLogic.Day, nextAlarm: Instant?, now: Instant, zone: ZoneId, nextIsClock: Boolean = true, waiting: Boolean = false): Result {
        val row = firstMorningClass(day) ?: return Result(Verdict.NO_CLASS, day.date)
        val from = windowStart(day.date, zone)
        val wake = day.date.atTime(WAKE_HOUR, 0).atZone(zone).toInstant()
        val start = day.date.atTime(startOf(row)!!).atZone(zone).toInstant()
        fun defer(at: Instant) = Result(Verdict.DEFER, day.date, row, maxOf(at, now).plus(Duration.ofMinutes(1)))
        return when {
            now.isBefore(from) -> Result(Verdict.WAIT, day.date, row, from)
            !now.isBefore(start) || (!now.isBefore(wake) && !waiting) -> Result(Verdict.NO_CLASS, day.date, row)
            // 오늘 밤 알람: 그게 울린 뒤에야 다음 알람이 보인다.
            nextAlarm != null && nextAlarm.isBefore(wake) -> defer(nextAlarm)
            nextAlarm != null && nextAlarm.isBefore(start) -> if (nextIsClock) Result(Verdict.HAS_ALARM, day.date, row) else defer(nextAlarm)
            else -> Result(Verdict.MISSING, day.date, row)
        }
    }

    /** [now] 뒤에 오는 가장 이른 확인 시작(아침 수업이 있는 날의 전날 21시). */
    fun nextWindowAt(days: List<TimetableLogic.Day>, now: Instant, zone: ZoneId): Instant? =
        days.filter { firstMorningClass(it) != null }.map { windowStart(it.date, zone) }.filter { it.isAfter(now) }.minOrNull()

    /** 알림 버튼 이름(예: "7:30 알람 만들기"). 삼성 시계는 누르면 확인 화면 없이 바로 알람을 만든다. */
    fun buttonLabel(a: Alarm) = "${a.hour}:${"%02d".format(a.minute)} 알람 만들기"

    /** 시계 앱이 건 알람인가: 알람의 [creator] 패키지가 알람 화면을 여는 앱([clockApps])이거나 알려진 시계 앱. 모르면 아니다. */
    fun isClockApp(creator: String?, clockApps: Set<String>): Boolean = creator != null && (creator in clockApps || creator in KNOWN_CLOCKS)

    val KNOWN_CLOCKS = setOf("com.sec.android.app.clockpackage", "com.google.android.deskclock")

    fun alarm(row: TimetableLogic.ClassRow): Alarm {
        val at = startOf(row)!!.minusMinutes(LEAD_MINUTES)
        return Alarm(at.hour, at.minute, "영민이: ${NoticeText.clean(row.course)}")
    }

    fun notice(r: Result, now: Instant, zone: ZoneId): Notice {
        val row = r.first!!
        val t = startOf(row)!!
        val day = if (now.atZone(zone).toLocalDate() == r.date) "오늘" else "내일"
        return Notice(
            channel = Channel.CLASS,
            title = "$day 아침 알람이 없어요",
            text = NoticeText.cut("$day ${t.hour}:${"%02d".format(t.minute)} ${NoticeText.clean(row.course)} · 알람이 꺼져 있거나 수업 뒤에 맞춰져 있어요", NoticeText.LINE_MAX),
            tag = key(r.date),
            firedKeys = listOf(key(r.date)),
            // 아침에 알리는데 권할 시각이 이미 지났으면 버튼을 빼서 내일 알람이 생기지 않게 한다.
            alarm = alarm(row).takeIf { r.date.atTime(it.hour, it.minute).atZone(zone).toInstant().isAfter(now) },
        )
    }
}

package kr.snu.etlassistant.notify

import android.content.Context
import kr.snu.etlassistant.etl.TimetableChangeStore
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.etl.TimetableStore
import java.time.Instant
import java.time.ZoneId

/** Alarm delivery uses only local data. Network refresh belongs to the separate worker. */
object TimedNotifications {
    /** [cancelTags]: 이미 띄웠지만 이제 맞지 않는 알림(아침 알람 확인 뒤 알람을 맞춘 경우). */
    data class Result(val plan: Plan, val nextAt: Instant?, val cancelTags: List<String> = emptyList(), val morning: MorningAlarmCheck.Result? = null)

    fun plan(
        cached: CachedSnapshot?,
        mine: List<MyDeadline>,
        days: List<TimetableLogic.Day>,
        state: NotifyState,
        now: Instant,
        settings: NotifySettings,
        courses: CourseFilter = CourseFilter(),
        zone: ZoneId = ZoneId.systemDefault(),
        casual: Boolean = false,
        /** 아침 알람 확인용 날들(내일부터, [CourseFilter.timetableDay] 적용)과 폰의 다음 알람. */
        morningDays: List<TimetableLogic.Day> = emptyList(),
        nextAlarmClock: Instant? = null,
        /** [nextAlarmClock]을 시계 앱이 걸었나([MorningAlarmCheck.isClockApp]). */
        nextAlarmIsClock: Boolean = true,
    ): Result {
        val usable = cached?.takeIf { SnapshotFallback.usable(it, now) }
        val snapshot = MyDeadlines.merge(Snapshot(now, usable?.assignments.orEmpty(), emptyList()), mine, now)
        val deadlines = CourseMute.plan(snapshot, state, now, settings.copy(announcementAlerts = false), courses, zone)
        val local = now.atZone(zone)
        val quiet = Quiet.isQuiet(local.hour * 60 + local.minute, settings)
        val (examDone, examSilent) = MyDeadlines.examDoneNotices(mine, now, state.fired.keys, settings.examDoneAlerts, quiet, casual)
        val reminders = MyDeadlines.reminderNotices(mine, now, state.fired.keys, casual)
        val alertDays = days.map(courses::alertDay)
        val classes = if (settings.classAlerts && !quiet) alertDays.flatMap {
            ClassNotices.plan(it, now, zone, settings.classLeadMinutes, state.fired.keys)
        } else emptyList()
        val notices = deadlines.notices.map { n ->
            // Manual deadlines are current local data; only eTL data needs the cache label.
            if (usable != null && n.firedKeys.any { it.startsWith("deadline-m:") && !it.startsWith("deadline-m:${MyDeadlines.COURSE_ID}:") })
                n.copy(bigText = (n.bigText ?: n.text) + "\n\n※ ${SnapshotFallback.ageLabel(Instant.ofEpochMilli(usable.takenAt), now)} 받아 둔 ${kr.snu.etlassistant.etl.School.current.lmsName} 정보예요")
            else n
        } + reminders + examDone + classes
        val today = local.toLocalDate()
        // 오전 수업만 보므로 정오가 지나면 미뤄 둔 아침도 끝(그 밤의 다음 날 확인을 막지 않게).
        val waiting = local.hour < 12 && MorningAlarmCheck.waitKey(today) in state.fired && MorningAlarmCheck.key(today) !in state.fired
        val target = if (waiting) today else MorningAlarmCheck.targetDate(now, zone)
        val morning = if (settings.morningAlarmCheck) morningDays.firstOrNull { it.date == target }
            ?.let { MorningAlarmCheck.judge(it, nextAlarmClock, now, zone, nextAlarmIsClock, waiting) } else null
        val wake = morning?.date?.atTime(MorningAlarmCheck.WAKE_HOUR, 0)?.atZone(zone)?.toInstant()
        val morningSilent = when {
            morning == null || wake == null -> emptyList()
            // 04시 뒤로 미루면 그 아침을 계속 보도록 남긴다.
            morning.verdict == MorningAlarmCheck.Verdict.DEFER && !morning.recheckAt!!.isBefore(wake) -> listOf(MorningAlarmCheck.waitKey(morning.date))
            // 아침에 시계 알람을 찾았으면 그날은 끝(울린 뒤 다시 보면 "없음"으로 보인다).
            morning.verdict == MorningAlarmCheck.Verdict.HAS_ALARM && !now.isBefore(wake) -> listOf(MorningAlarmCheck.key(morning.date))
            else -> emptyList()
        }
        // 방해 금지 중이면 수업 알림처럼 보내지 않는다(기록도 안 해 끝난 뒤 확인에서 다시 본다).
        val morningNotices = if (morning?.verdict == MorningAlarmCheck.Verdict.MISSING && !quiet)
            listOf(MorningAlarmCheck.notice(morning, now, zone)) else emptyList()
        val plan = Plan(notices + morningNotices, deadlines.silentKeys + examSilent + morningSilent)
        val after = state.copy(fired = state.fired.toMutableMap()).also { s ->
            (plan.notices.flatMap { it.firedKeys } + plan.silentKeys).forEach { s.fired[it] = now.toEpochMilli() }
        }
        val next = listOfNotNull(
            NotificationPlanner.nextDeadlineCheckAt(courses.alertable(snapshot), after, now, settings),
            if (settings.classAlerts) ClassNotices.nextAt(alertDays, now, zone, settings.classLeadMinutes, after.fired.keys) else null,
            MyDeadlines.nextReminderAt(mine, now, after.fired.keys),
            // Quiet deadlines remain unfired: revisit when quiet hours end, before their due time.
            if (quiet && settings.deadlineAlerts) nextQuietEnd(now, settings, zone).takeIf { end ->
                courses.alertable(snapshot).assignments.any { !it.submitted && !it.missing && it.due?.isAfter(end) == true }
            } else null,
            morning?.recheckAt,
            if (settings.morningAlarmCheck) MorningAlarmCheck.nextWindowAt(morningDays, now, zone) else null,
        ).minOrNull()
        val cancel = if (morning?.verdict == MorningAlarmCheck.Verdict.HAS_ALARM) listOf(MorningAlarmCheck.key(morning.date)) else emptyList()
        return Result(plan, next, cancel, morning)
    }

    /** Overdue explicit reminders are still deliverable until due; don't cancel them on process startup. */
    fun hasPersonalReminders(mine: List<MyDeadline>, now: Instant, fired: Set<String>): Boolean =
        MyDeadlines.nextReminderAt(mine, now, fired) != null || hasDuePersonalReminders(mine, now, fired)

    fun hasDuePersonalReminders(mine: List<MyDeadline>, now: Instant, fired: Set<String>): Boolean =
        MyDeadlines.reminderNotices(mine, now, fired).isNotEmpty() ||
            MyDeadlines.examDoneNotices(mine, now, fired, enabled = true, quiet = false, casual = false).first.isNotEmpty()

    private fun nextQuietEnd(now: Instant, settings: NotifySettings, zone: ZoneId): Instant {
        val local = now.atZone(zone)
        var end = local.toLocalDate().atTime(settings.quietEndMinutes / 60, settings.quietEndMinutes % 60).atZone(zone)
        if (!end.toInstant().isAfter(now)) end = end.plusDays(1)
        return end.toInstant()
    }

    private data class Inputs(
        val cached: CachedSnapshot?, val mine: List<MyDeadline>, val days: List<TimetableLogic.Day>,
        val settings: NotifySettings, val courses: CourseFilter, val zone: ZoneId, val casual: Boolean,
        val morningDays: List<TimetableLogic.Day>, val nextAlarmClock: Instant?,
        val nextAlarmCreator: String? = null, val nextAlarmIsClock: Boolean = true,
    ) {
        fun plan(state: NotifyState, now: Instant) =
            TimedNotifications.plan(cached, mine, days, state, now, settings, courses, zone, casual, morningDays, nextAlarmClock, nextAlarmIsClock)
    }

    /** 아침 알람 확인에 쓸 날: 오늘(미뤄 둔 아침)부터 9일(다음 확인 시각을 고르려고). 시간표에서 숨긴 과목은 뺀다. */
    private fun morningDays(app: Context, weekly: TimetableLogic.Weekly?, courses: CourseFilter, now: Instant, zone: ZoneId): List<TimetableLogic.Day> {
        if (weekly == null) return emptyList()
        val changes = TimetableChangeStore(app).load()
        val first = now.atZone(zone).toLocalDate()
        return (0L until 9L).map { courses.timetableDay(TimetableLogic.day(weekly, first.plusDays(it), changes)) }
    }

    /** 다음 아침 알람 확인 시각(재부팅·앱 시작 때 알람 목표를 되살리는 데 쓴다). */
    fun nextMorningCheckAt(context: Context, now: Instant = Instant.now()): Instant? {
        val app = context.applicationContext
        if (!NotifySettingsStore(app).load().morningAlarmCheck) return null
        val zone = ZoneId.systemDefault()
        return MorningAlarmCheck.nextWindowAt(morningDays(app, TimetableStore(app).load(), CourseFilterStore(app).load(), now, zone), now, zone)
    }

    private fun readInputs(app: Context, now: Instant): Inputs {
        val settings = NotifySettingsStore(app).load()
        val mine = MyDeadlineStore(app).load()
        val courses = CourseFilterStore(app).load()
        val cached = SnapshotCache(app).load()
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val weekly = if (settings.classAlerts || settings.morningAlarmCheck) TimetableStore(app).load() else null
        val days = if (settings.classAlerts) weekly?.let {
            val changes = TimetableChangeStore(app).load()
            listOf(TimetableLogic.day(it, today, changes), TimetableLogic.day(it, today.plusDays(1), changes))
        }.orEmpty() else emptyList()
        val casual = runCatching { kr.snu.etlassistant.codex.AppSettings.casualTone }.getOrDefault(false)
        val morning = if (settings.morningAlarmCheck) morningDays(app, weekly, courses, now, zone) else emptyList()
        // 권한 없이 읽는다. setAlarmClock으로 건 알람만 보이는데, 시계 앱 말고도(삼성 Find My Mobile, 캘린더 일정 알림) 건다.
        val info = if (morning.isEmpty()) null else runCatching {
            app.getSystemService(android.app.AlarmManager::class.java)?.nextAlarmClock
        }.getOrNull()
        val creator = info?.showIntent?.creatorPackage
        val isClock = info == null || MorningAlarmCheck.isClockApp(creator, clockApps(app))
        return Inputs(cached, mine, days, settings, courses, zone, casual, morning, info?.triggerTime?.let(Instant::ofEpochMilli), creator, isClock)
    }

    /** 알람 화면을 여는 앱(매니페스트 `<queries>`에 두 인텐트를 적었다). */
    internal fun clockApps(app: Context): Set<String> = runCatching {
        val pm = app.packageManager
        listOf(android.provider.AlarmClock.ACTION_SHOW_ALARMS, android.provider.AlarmClock.ACTION_SET_ALARM)
            .map { a -> pm.queryIntentActivities(android.content.Intent(a), 0).map { it.activityInfo.packageName }.toSet() }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
    }.getOrDefault(emptySet())

    /** Short local reads + notification posts only; never fetch, export calendars, or update widgets here. */
    fun deliver(context: Context, now: Instant = Instant.now()) = synchronized(NoticeDelivery.lock) {
        val app = context.applicationContext
        val inputs = readInputs(app, now)
        NoticeDelivery.deliver(app, inputs.settings, now) { state -> inputs.plan(state, now).plan }
        if (!Thread.currentThread().isInterrupted) {
            val result = inputs.plan(NotifyStateStore(app).load(), now)
            result.morning?.takeIf { it.verdict in LOGGED }?.let { m ->
                runCatching { kr.snu.etlassistant.phase0.CodexRunner.log.line("[morning] ${m.date} ${m.verdict} 다음 알람 ${inputs.nextAlarmClock?.atZone(inputs.zone)?.toLocalTime()} (${inputs.nextAlarmCreator}, 시계 앱 ${inputs.nextAlarmIsClock})") }
            }
            result.cancelTags.forEach { runCatching { androidx.core.app.NotificationManagerCompat.from(app).cancel(NotifySchedule.notificationId(it)) } }
            DeadlineAlarm.schedule(app, result.nextAt)
        }
    }

    private val LOGGED = setOf(MorningAlarmCheck.Verdict.DEFER, MorningAlarmCheck.Verdict.HAS_ALARM, MorningAlarmCheck.Verdict.MISSING)

    /** A refresh can cross a reminder boundary: deliver newly due local notices before selecting the next alarm. */
    fun reschedule(context: Context, now: Instant = Instant.now()) = deliver(context, now)

}

/** Planning, posting and fired keys share one process lock across alarms and network workers. */
internal object NoticeDelivery {
    val lock = Any()

    fun deliver(context: Context, settings: NotifySettings, now: Instant, planner: (NotifyState) -> Plan): Plan {
        NotificationPoster.ensureChannels(context)
        val store = NotifyStateStore(context)
        return deliver(now, store::load, store::save, { NotificationPoster.post(context, it, settings) }) { state ->
            SemesterBreak.filter(planner(state), NotifySettingsStore(context).load(), now)
        }
    }

    /** Injectable local effects let tests cover alarm/worker races and denied notification posts. */
    internal fun deliver(
        now: Instant,
        load: () -> NotifyState,
        save: (NotifyState) -> Unit,
        post: (Notice) -> Boolean,
        planner: (NotifyState) -> Plan,
    ): Plan = synchronized(lock) {
        if (Thread.currentThread().isInterrupted) return@synchronized Plan(emptyList())
        val state = load()
        val planned = planner(state)
        val posted = planned.notices.filter { n ->
            // A tighter deadline also records broader windows; an already-fired broader key
            // must not suppress its newly due tighter key. Suppress only fully delivered notices.
            val hasUnfiredKey = n.firedKeys.isEmpty() || n.firedKeys.any { it !in state.fired }
            !Thread.currentThread().isInterrupted && hasUnfiredKey && post(n)
        }
        (posted.flatMap { it.firedKeys } + planned.silentKeys).forEach { state.fired[it] = now.toEpochMilli() }
        if (planned.markBaselineDone) state.announcementBaselineDone = true
        state.prune(now.toEpochMilli())
        save(state)
        planned.copy(notices = posted)
    }
}

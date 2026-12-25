package kr.snu.etlassistant.notify

import android.content.Context
import org.json.JSONArray

/** [NotifySettings]와 [NotifyState]를 앱 내부 SharedPreferences에 저장한다. 비밀값은 여기에 두지 않는다. */
class NotifySettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("notify_settings", Context.MODE_PRIVATE)

    fun load(): NotifySettings {
        val d = NotifySettings()
        return NotifySettings(
            deadlineAlerts = prefs.getBoolean("deadlineAlerts", d.deadlineAlerts),
            announcementAlerts = prefs.getBoolean("announcementAlerts", d.announcementAlerts),
            deadlineWindowsMinutes = migratedWindows(d.deadlineWindowsMinutes),
            briefEnabled = prefs.getBoolean("briefEnabled", d.briefEnabled),
            briefMinutesOfDay = readInts("briefMinutesOfDay", d.briefMinutesOfDay).map { it.coerceIn(0, 1439) }.distinct().take(2).ifEmpty { d.briefMinutesOfDay },
            quietEnabled = prefs.getBoolean("quietEnabled", d.quietEnabled),
            quietStartMinutes = prefs.getInt("quietStartMinutes", d.quietStartMinutes).coerceIn(0, 1439),
            quietEndMinutes = prefs.getInt("quietEndMinutes", d.quietEndMinutes).coerceIn(0, 1439),
            hideContentOnLockScreen = prefs.getBoolean("hideContentOnLockScreen", d.hideContentOnLockScreen),
            changeAlerts = prefs.getBoolean("changeAlerts", d.changeAlerts),
            classAlerts = prefs.getBoolean("classAlerts", d.classAlerts),
            classLeadMinutes = prefs.getInt("classLeadMinutes", d.classLeadMinutes).coerceIn(1, 120),
            submitAlerts = prefs.getBoolean("submitAlerts", d.submitAlerts),
            submitOkAlerts = prefs.getBoolean(SUBMIT_OK_KEY, d.submitOkAlerts),
            newFileAlerts = prefs.getBoolean("newFileAlerts", d.newFileAlerts),
            examDoneAlerts = prefs.getBoolean("examDoneAlerts", d.examDoneAlerts),
            morningAlarmCheck = prefs.getBoolean("morningAlarmCheck", d.morningAlarmCheck),
            aiNoticeSummary = if (prefs.contains(AI_SUMMARY_KEY)) prefs.getBoolean(AI_SUMMARY_KEY, false) else null,
            resumeDate = prefs.getString("resumeDate", null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
            lastHour = LastHourMode.fromKey(prefs.getString(LAST_HOUR_KEY, null)),
        )
    }

    fun save(s: NotifySettings) {
        prefs.edit()
            .putString("resumeDate", s.resumeDate?.toString())
            .putBoolean("deadlineAlerts", s.deadlineAlerts)
            .putBoolean("announcementAlerts", s.announcementAlerts)
            .putString("deadlineWindowsMinutes", JSONArray(NotifySettings.normalizeWindows(s.deadlineWindowsMinutes)).toString())
            .remove("deadlineWindowsHours")
            .putInt("deadlineWindowsVersion", WINDOWS_VERSION)
            .putBoolean(WINDOWS_MIGRATED_KEY, true)
            .putBoolean("briefEnabled", s.briefEnabled)
            .putString("briefMinutesOfDay", JSONArray(s.briefMinutesOfDay).toString())
            .remove("checkIntervalHours") // 예전 버전의 확인 주기 선택(이제 1시간 고정)
            .putBoolean("quietEnabled", s.quietEnabled)
            .putInt("quietStartMinutes", s.quietStartMinutes)
            .putInt("quietEndMinutes", s.quietEndMinutes)
            .putBoolean("hideContentOnLockScreen", s.hideContentOnLockScreen)
            .putBoolean("changeAlerts", s.changeAlerts)
            .putBoolean("classAlerts", s.classAlerts)
            .putInt("classLeadMinutes", s.classLeadMinutes)
            .putBoolean("submitAlerts", s.submitAlerts)
            .putBoolean(SUBMIT_OK_KEY, s.submitOkAlerts)
            .remove("submitOkAlerts") // 기본 켬 시절 값: 모두 저장돼 있어 새 키로 한 번 끈다(2026-12-06)
            .putBoolean("newFileAlerts", s.newFileAlerts)
            .putBoolean("examDoneAlerts", s.examDoneAlerts)
            .putBoolean("morningAlarmCheck", s.morningAlarmCheck)
            .apply { if (s.aiNoticeSummary == null) remove(AI_SUMMARY_KEY) else putBoolean(AI_SUMMARY_KEY, s.aiNoticeSummary) }
            .apply { if (s.lastHour == null) remove(LAST_HOUR_KEY) else putString(LAST_HOUR_KEY, s.lastHour.key) }
            .apply()
    }

    /**
     * 마감 알림 시점(분). 저장 형식 버전:
     * 1 = 시점을 고르는 화면이 없던 시절(저장값은 옛 기본값 72, 24시간) → 새 기본값,
     * 2 = 시간 단위(`deadlineWindowsHours`) → ×60, 3 = 분 단위(`deadlineWindowsMinutes`).
     */
    private fun loadWindows(default: List<Int>): List<Int> = when (prefs.getInt("deadlineWindowsVersion", 1)) {
        1 -> default
        2 -> NotifySettings.normalizeWindows(readInts("deadlineWindowsHours", default.map { it / 60 }).map { it * 60 })
        else -> NotifySettings.normalizeWindows(readInts("deadlineWindowsMinutes", default))
    }

    /**
     * 마감 알림 기본값을 24시간·3시간 전으로 줄일 때(2026-12-07) 한 번만: 저장값이 예전 기본값(3일·24시간·3시간·10분)과 같으면
     * 새 기본값으로 바꿔 저장한다([NotifySettings.migrateWindows]). 직접 고른 값은 그대로이고, 표시를 남겨 다시 돌지 않는다.
     */
    private fun migratedWindows(default: List<Int>): List<Int> {
        val w = loadWindows(default)
        if (prefs.getBoolean(WINDOWS_MIGRATED_KEY, false)) return w
        val m = NotifySettings.migrateWindows(w)
        prefs.edit().putBoolean(WINDOWS_MIGRATED_KEY, true).apply {
            if (m != w) putString("deadlineWindowsMinutes", JSONArray(m).toString()).remove("deadlineWindowsHours").putInt("deadlineWindowsVersion", WINDOWS_VERSION)
        }.apply()
        return m
    }

    /** 마감 1시간 전 다시 알림을 묻는 창을 바깥을 눌러 닫은 횟수(2번이면 더 묻지 않고 일반 알림 그대로). */
    fun lastHourAsks(): Int = prefs.getInt(LAST_HOUR_ASKS_KEY, 0)
    fun markLastHourAsked() = prefs.edit().putInt(LAST_HOUR_ASKS_KEY, lastHourAsks() + 1).apply()

    private companion object {
        const val LAST_HOUR_KEY = "lastHourMode"
        const val LAST_HOUR_ASKS_KEY = "lastHourAsks"
        const val WINDOWS_VERSION = 3
        const val SUBMIT_OK_KEY = "submitOkAlerts2"
        const val WINDOWS_MIGRATED_KEY = "deadlineWindowsDefault2"
        const val AI_SUMMARY_KEY = "aiNoticeSummary"
    }

    private fun readInts(key: String, def: List<Int>): List<Int> {
        val raw = prefs.getString(key, null) ?: return def
        return try {
            JSONArray(raw).toIntList().ifEmpty { def }
        } catch (_: Exception) {
            def
        }
    }
}

class NotifyStateStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("notify_state", Context.MODE_PRIVATE)

    fun load(): NotifyState = synchronized(NoticeDelivery.lock) {
        NotifyState.fromJson(prefs.getString("state", null))
    }

    fun save(s: NotifyState) = synchronized(NoticeDelivery.lock) {
        // Fired keys must reach disk before the broadcast process can be reclaimed.
        prefs.edit().putString("state", s.toJson().toString()).commit()
        Unit
    }

    /** The lock is shared by every store instance and both delivery paths. */
    fun update(block: (NotifyState) -> Unit) = synchronized(NoticeDelivery.lock) {
        val s = load()
        block(s)
        save(s)
    }
}

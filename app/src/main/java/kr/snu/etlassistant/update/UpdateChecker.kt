package kr.snu.etlassistant.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.Notice
import kr.snu.etlassistant.notify.NotificationPoster
import kr.snu.etlassistant.notify.NotifyHistory
import kr.snu.etlassistant.notify.NotifySchedule
import kr.snu.etlassistant.notify.NotifySettingsStore
import kr.snu.etlassistant.notify.Quiet
import kr.snu.etlassistant.phase0.Dist
import java.time.LocalTime
import java.time.ZoneId
import kr.snu.etlassistant.phase0.R
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 업데이트 확인 설정·상태(폰 안 SharedPreferences). */
class UpdateStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("update_check", Context.MODE_PRIVATE)

    /** 업데이트 알림(기본 켬). 끄면 하루 한 번 확인과 앱 시작 확인을 하지 않는다. */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    /**
     * 자동 업데이트(기본 끔, 직접 켜야 한다). 켜면 새 버전을 찾았을 때 Wi-Fi·배터리 조건에서 앱을 쓰지 않는 동안 받아 설치한다
     * ([UpdateInstallWorker]). [enabled](업데이트 확인)가 꺼져 있으면 확인 자체를 하지 않으므로 같이 꺼진 것으로 본다.
     */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("autoUpdate", false)
        set(v) = prefs.edit().putBoolean("autoUpdate", v).apply()

    /**
     * 설치를 OS에 넘긴 태그와 자동 업데이트였는지. 자기 자신을 업데이트하면 앱 프로세스가 끝나므로,
     * 업데이트 뒤([UpdateInstaller.onPackageReplaced]) "업데이트했어요 · 눌러서 열기"를 알리고 지운다.
     */
    var installingTag: String?
        get() = prefs.getString("installingTag", null)
        // 곧 설치가 앱 프로세스를 끝내므로 바로 디스크에 쓴다(apply는 늦게 써서 잃을 수 있다). 값이 작아 메인 스레드에서 써도 짧다.
        set(v) { prefs.edit().putString("installingTag", v).commit() }
    var installingAuto: Boolean
        get() = prefs.getBoolean("installingAuto", false)
        set(v) { prefs.edit().putBoolean("installingAuto", v).commit() }

    /**
     * 받은 APK가 확인(크기·체크섬·패키지·버전·서명)을 통과하지 못한 태그. 같은 태그는 자동 업데이트가 다시 받지 않는다
     * (약 130MB를 날마다 되풀이해 받지 않게). 직접 누르면 다시 시도한다. 새 태그가 나오면 저절로 풀린다.
     */
    var rejectedTag: String?
        get() = prefs.getString("rejectedTag", null)
        set(v) = prefs.edit().putString("rejectedTag", v).apply()

    /** 자동 업데이트 때 OS가 설치 확인을 요구한 적이 있는가(그러면 방해 금지 시간에는 자동 설치를 미룬다). */
    var autoNeedsConfirm: Boolean
        get() = prefs.getBoolean("autoNeedsConfirm", false)
        set(v) = prefs.edit().putBoolean("autoNeedsConfirm", v).apply()

    /** 지금 추적하는 설치 세션(PackageInstaller)과 그 태그. 없으면 -1. 늦게 온 이전 세션의 결과를 거르는 데 쓴다. */
    val sessionId: Int get() = prefs.getInt("sessionId", -1)
    val sessionTag: String? get() = prefs.getString("sessionTag", null)

    /** OS에 commit까지 넘겼는가. 쓰는 도중 앱이 죽어 남은 세션은 false라 다음 시도가 버리고 새로 만든다. */
    val sessionCommitted: Boolean get() = prefs.getBoolean("sessionCommitted", false)

    fun setSession(id: Int, tag: String?) {
        prefs.edit().putInt("sessionId", id).putString("sessionTag", tag).putBoolean("sessionCommitted", false).commit()
    }

    fun markSessionCommitted(id: Int) {
        if (sessionId == id) prefs.edit().putBoolean("sessionCommitted", true).commit()
    }

    /** 마지막으로 확인을 시도한 시각(성공·실패 모두). */
    var lastCheckMs: Long
        get() = prefs.getLong("lastCheck", 0L)
        set(v) = prefs.edit().putLong("lastCheck", v).apply()

    /** 이미 알린 태그(버전마다 한 번만 알린다). */
    var notifiedTag: String?
        get() = prefs.getString("notifiedTag", null)
        set(v) = prefs.edit().putString("notifiedTag", v).apply()

    /** 마지막으로 확인한 최신 Release(지금 버전보다 새것일 때만 남긴다). */
    var latest: ReleaseInfo?
        get() {
            val tag = prefs.getString("latestTag", null) ?: return null
            val url = prefs.getString("latestUrl", null)?.takeIf { UpdateLogic.isAllowedUrl(it) } ?: return null
            return ReleaseInfo(
                tag = tag, version = tag.removePrefix("v").removePrefix("V"), htmlUrl = url, name = "",
                notes = prefs.getString("latestNotes", null).orEmpty(),
                apkName = prefs.getString("latestApkName", null), apkSize = prefs.getLong("latestSize", -1L).takeIf { it > 0 },
            )
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove("latestTag").remove("latestUrl").remove("latestSize").remove("latestNotes").remove("latestApkName")
            else e.putString("latestTag", v.tag).putString("latestUrl", v.htmlUrl).putLong("latestSize", v.apkSize ?: -1L)
                .putString("latestNotes", v.notes.take(UpdateLogic.NOTES_MAX)).putString("latestApkName", v.apkName)
            e.apply()
        }

    /** 앱 안 팝업을 미룬 태그와 시각("나중에"·"받기"·바깥 누름). 같은 태그는 [UpdateLogic.PROMPT_SNOOZE_MS] 동안 다시 안 띄운다. */
    val promptSnoozedTag: String? get() = prefs.getString("promptSnoozedTag", null)
    val promptSnoozedAtMs: Long get() = prefs.getLong("promptSnoozedAt", 0L)

    fun snoozePrompt(tag: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putString("promptSnoozedTag", tag).putLong("promptSnoozedAt", nowMs).apply()
    }
}

/**
 * GitHub Release로 새 버전이 있는지 확인한다(사용자 결정 2026-11-22: Obtainium 없이 앱이 직접 알린다).
 *
 * 보내는 것은 `GET api.github.com/repos/manig235/ETLAssistant/releases/latest` 하나뿐이다. 토큰·계정·기기 정보는 보내지 않고
 * User-Agent도 일반 이름이다. 리다이렉트는 따라가지 않는다. 받기는 앱 안에서 받아 설치한다([UpdateInstaller]).
 *
 * Play 빌드([Dist.SELF_UPDATE] = false)에서는 확인·예약·알림이 모두 아무것도 하지 않는다(요청을 보내지 않는다).
 */
object UpdateChecker {
    private const val USER_AGENT = "youngmin-android"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_BYTES = 512 * 1024

    sealed class Outcome {
        /** 새 버전이 있다. */
        data class Available(val info: ReleaseInfo) : Outcome()
        /** 설치된 버전 이상으로 새로운 Release가 없다. 실제 확인한 공개 버전을 함께 돌려준다. */
        data class UpToDate(val latestVersion: String) : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    private val running = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /**
     * 확인 결과가 바뀔 때마다 올라가는 값. 앱 안 팝업([UpdatePrompt])이 읽어 두었다가 뒤에서 확인이 끝나면 다시 그린다.
     * (값 자체는 [UpdateStore.latest]에 있다.)
     */
    internal val checkedTick = mutableStateOf(0)

    fun currentVersion(context: Context): String? =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()

    /** 앱 시작(채팅 화면) 때: 켜져 있고 마지막 확인 후 6시간이 지났으면 뒤에서 확인하고 필요하면 알린다. */
    fun maybeCheckOnStart(context: Context) {
        if (!Dist.SELF_UPDATE) return
        val app = context.applicationContext
        val store = UpdateStore(app)
        if (!store.enabled || !UpdateLogic.startupCheckDue(store.lastCheckMs, System.currentTimeMillis())) return
        executor.execute { runCatching { check(app, notify = true) } }
    }

    /**
     * 확인하고 상태를 저장한다. [notify]면 새 버전을 (버전마다 한 번) 알린다. 블로킹이라 메인 스레드에서 부르지 않는다.
     * 동시에 두 번 돌면 뒤의 것은 확인하지 않고 저장된 결과를 돌려준다.
     */
    fun check(context: Context, notify: Boolean): Outcome {
        if (!Dist.SELF_UPDATE) return Outcome.Failed("이 빌드는 스토어에서 업데이트해요")
        val app = context.applicationContext
        val store = UpdateStore(app)
        if (!running.compareAndSet(false, true)) {
            return store.latest?.takeIf { UpdateLogic.isNewer(it.tag, currentVersion(app)) }?.let { Outcome.Available(it) }
                ?: Outcome.Failed("이미 확인하는 중이에요")
        }
        try {
            store.lastCheckMs = System.currentTimeMillis()
            val outcome = fetch(currentVersion(app))
            when (outcome) {
                is Outcome.Available -> {
                    store.latest = outcome.info
                    // 자동 업데이트: 조건(Wi-Fi·배터리·앱을 안 쓸 때)은 워커가 보고, 안 맞으면 미뤘다가 다시 본다.
                    if (store.enabled && store.autoUpdate) runCatching { UpdateInstallWorker.enqueue(app) }
                    // 방해 금지 시간에는 알림을 미룬다(태그를 기록하지 않아 다음 확인 때 다시 알린다). 앱 안 팝업은 그대로 뜬다.
                    if (notify && store.enabled && !inQuietHours(app) &&
                        UpdateLogic.shouldNotify(outcome.info, currentVersion(app), store.notifiedTag)
                    ) {
                        if (post(app, outcome.info)) store.notifiedTag = outcome.info.tag
                    }
                }
                is Outcome.UpToDate -> store.latest = null
                is Outcome.Failed -> {}
            }
            main.post { checkedTick.value++ }
            return outcome
        } finally {
            running.set(false)
        }
    }

    private fun fetch(current: String?): Outcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(UpdateLogic.LATEST_API).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            when (val code = conn.responseCode) {
                200 -> {
                    val body = readCapped(conn) ?: return Outcome.Failed("응답이 너무 커요")
                    val info = UpdateLogic.parseRelease(body) ?: return Outcome.Failed("설치 파일이 있는 정식 릴리스를 확인하지 못했어요")
                    if (UpdateLogic.parseVersion(current) == null) return Outcome.Failed("설치된 앱의 버전을 읽지 못했어요")
                    if (UpdateLogic.isNewer(info.tag, current)) Outcome.Available(info) else Outcome.UpToDate(info.version)
                }
                404 -> Outcome.Failed("공개된 릴리스를 찾지 못했어요")
                else -> Outcome.Failed("HTTP $code")
            }
        } catch (e: Exception) {
            Outcome.Failed(e.javaClass.simpleName)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun readCapped(conn: HttpURLConnection): String? {
        conn.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) return null
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    internal fun inQuietHours(context: Context): Boolean = runCatching {
        val t = LocalTime.now(ZoneId.systemDefault()) // NotifyRunner와 같은 기준(기기 시간대)
        Quiet.isQuiet(t.hour * 60 + t.minute, NotifySettingsStore(context).load())
    }.getOrDefault(false)

    /**
     * 업데이트 알림을 띄운다. 누르면 설정 화면이 열리며 앱 안에서 받아 설치를 시작한다([SettingsActivity.EXTRA_START_UPDATE]).
     * @return 띄웠으면 true.
     */
    @SuppressLint("MissingPermission")
    fun post(context: Context, info: ReleaseInfo): Boolean = runCatching {
        if (!Dist.SELF_UPDATE) return false
        val downloadUrl = info.downloadUrl ?: return false
        if (!UpdateLogic.isAllowedDownloadUrl(downloadUrl) || !NotificationPoster.canPost(context)) return false
        NotificationPoster.ensureChannels(context)
        val tag = "update:${info.tag}"
        val id = NotifySchedule.notificationId(tag)
        val open = Intent(context, kr.snu.etlassistant.chat.SettingsActivity::class.java)
            .putExtra(kr.snu.etlassistant.chat.SettingsActivity.EXTRA_START_UPDATE, info.tag)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = UpdateLogic.notificationTitle(info)
        val text = UpdateLogic.notificationText(info)
        val n = NotificationCompat.Builder(context, Channel.UPDATE.id)
            .setSmallIcon(R.drawable.ic_stat_etl)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            // 화면 위 팝업(헤드업). Android 8+에서는 채널 중요도(update_v2 = HIGH)가 정하고, 이 값은 그 아래 버전용이다.
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
        NotifyHistory(context).record(Notice(Channel.UPDATE, title, text, url = downloadUrl, tag = tag))
        true
    }.getOrDefault(false)
}

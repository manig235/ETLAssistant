package kr.snu.etlassistant.sync

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kr.snu.etlassistant.etl.CustomTimetableLogic
import kr.snu.etlassistant.etl.DemoMode
import kr.snu.etlassistant.etl.HiddenAssignments
import kr.snu.etlassistant.etl.SchoolMode
import kr.snu.etlassistant.etl.TimetableChangeStore
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.etl.TimetableStore
import kr.snu.etlassistant.notify.CourseFilterLogic
import kr.snu.etlassistant.notify.CourseFilterStore
import kr.snu.etlassistant.notify.HiddenAssignmentStore
import kr.snu.etlassistant.notify.MyDeadlineStore
import kr.snu.etlassistant.notify.MyDeadlines
import kr.snu.etlassistant.phase0.CodexRunner
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 기기 간 연동(2026-12-08)의 안드로이드 쪽: 사용자가 시스템 파일 선택기로 고른 파일 하나(구글 드라이브 등)를 읽고 쓴다. OAuth·Google API 없음.
 * 형식·병합은 [SyncEngine]·[SyncCodec](android.* 없음), 상세는 docs/sync.md.
 *
 * - 맞추는 때: 앱 시작, 채팅 화면을 열 때, 주기 확인 작업, 연동 대상 저장소가 바뀐 뒤 몇 초 모아서. 실시간 알림은 없다.
 * - 저장소가 바뀌면 그 자리에서(이 스레드에서) 지난번 값과 비교해 바뀐 항목에 시각을 찍는다([SyncEngine.stamp]). 저장소 코드는 건드리지 않고
 *   SharedPreferences 변경 알림으로 안다(같은 프로세스 안 쓰기만 있다).
 * - 받은 값은 각 저장소의 원래 저장 경로(위젯·캘린더·알람이 따라오는 save)로 넣는다.
 * - 깨진 파일·모르는 버전이면 덮어쓰지 않고 멈춘 뒤 이유를 남긴다. 가상 eTL에서는 돌지 않는다.
 * - 저장(prefs `device_sync`): 파일 주소·이름, 지난번까지 알던 항목(시각 포함), 마지막 성공 시각·오류, 파일에 적힌 학교.
 *   학교 바꾸기·가상 eTL 끝내기가 지운다([kr.snu.etlassistant.etl.DemoWipe.CLEAR_PREFS]).
 */
object DeviceSync {
    const val PREFS = "device_sync"
    private const val KEY_URI = "uri"
    private const val KEY_NAME = "name"
    private const val KEY_KNOWN = "known"
    private const val KEY_STAMPED = "stamped"
    private const val KEY_OK = "lastOk"
    private const val KEY_ERROR = "error"
    private const val KEY_FILE_SCHOOL = "fileSchool"
    private const val DEBOUNCE_MS = 4_000L
    private const val MAX_BYTES = 5 * 1024 * 1024

    const val DEMO_BLOCKED = "가상 eTL에서는 기기 간 연동을 쓸 수 없어요."
    private const val BROKEN = "이 파일은 영민이 연동 파일이 아니거나 내용이 망가졌어요. 파일은 덮어쓰지 않았어요."
    private const val NEWER = "더 새 버전의 영민이가 만든 연동 파일이에요. 앱을 업데이트해 주세요. 파일은 덮어쓰지 않았어요."

    /** 지켜보는 저장소 → 키(null이면 모든 키). */
    private val WATCH: Map<String, Set<String>?> = mapOf(
        "my_deadlines" to null, "timetable" to setOf("custom"), "timetable_changes" to null,
        HiddenAssignmentStore.PREFS to null, "course_filter" to null,
    ) + SyncCodec.SETTINGS.mapValues { it.value.keys }

    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "device-sync").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var pending: ScheduledFuture<*>? = null
    /** SharedPreferences는 변경 알림 대상을 약하게 잡는다: 여기서 붙잡아 둔다. */
    private val listeners = mutableListOf<SharedPreferences.OnSharedPreferenceChangeListener>()
    @Volatile private var app: Context? = null

    data class Status(val linked: Boolean, val name: String?, val lastOk: Long, val error: String?)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun uri(c: Context): Uri? = prefs(c).getString(KEY_URI, null)?.let(Uri::parse)
    private fun active(c: Context) = uri(c) != null && !DemoMode.active

    /** 앱 시작 때(학교·가상 eTL 정리 뒤) 한 번. */
    @Synchronized fun init(context: Context) {
        val a = context.applicationContext
        if (app != null) return
        app = a
        for ((file, keys) in WATCH) {
            val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == null || keys == null || key in keys) localChanged(a) }
            listeners += l
            a.getSharedPreferences(file, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(l)
        }
        syncSoon(a, 0)
    }

    private fun localChanged(a: Context) {
        if (!active(a)) return
        exec.execute { if (runCatching { stampLocal(a) }.getOrDefault(false)) syncSoon(a, DEBOUNCE_MS) }
    }

    /** [delayMs] 뒤에 한 번 맞춘다(이미 기다리는 것이 있으면 그것을 미룬다). */
    @Synchronized fun syncSoon(context: Context, delayMs: Long = 0) {
        val a = context.applicationContext
        if (!active(a)) return
        pending?.cancel(false)
        pending = exec.schedule({ runCatching { runSync(a) }.onFailure { log("sync crashed: ${it.javaClass.simpleName}") } }, delayMs, TimeUnit.MILLISECONDS)
    }

    /** 지금 맞추고 끝날 때까지 기다린다(작업 스레드에서만). 오류 문구 또는 null. */
    fun syncNow(context: Context): String? {
        val a = context.applicationContext
        if (!active(a)) return null
        return runCatching { exec.submit<String?> { runSync(a) }.get(90, TimeUnit.SECONDS) }.getOrElse { "연동 파일을 제때 읽지 못했어요." }
    }

    fun status(context: Context): Status = prefs(context).let { p ->
        Status(p.getString(KEY_URI, null) != null, p.getString(KEY_NAME, null), p.getLong(KEY_OK, 0L), p.getString(KEY_ERROR, null))
    }

    /** 지난번에 읽은 파일에 적힌 학교 ID(첫 실행 안내의 학교 기본값용). */
    fun fileSchool(context: Context): String? = prefs(context).getString(KEY_FILE_SCHOOL, null)

    /**
     * 고른 파일을 연결하고 바로 한 번 맞춘다(작업 스레드에서). 계속 읽고 쓸 권한을 못 받았거나 첫 맞추기에 실패하면 연결하지 않고 오류 문구를 준다.
     * 연결할 때마다 "지난번 값"을 비우므로 이 기기의 기존 값은 파일 쪽 값에 진다([SyncEngine.stamp]의 initial).
     */
    fun link(context: Context, uri: Uri): String? {
        val a = context.applicationContext
        if (DemoMode.active) return DEMO_BLOCKED
        try {
            a.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {
            return "이 저장 위치는 계속 읽고 쓰는 권한을 주지 않아요. 구글 드라이브나 휴대폰 저장공간에서 골라 주세요."
        }
        // 문서 제공자가 쓰기를 지원한다고 알려 주지 않으면 연결하지 않는다(모르면 실제로 써 보고 판단).
        val flags = runCatching {
            a.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else null }
        }.getOrNull()
        if (flags != null && flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE == 0) {
            release(a, uri)
            return "이 파일은 고칠 수 없는 위치에 있어요. 구글 드라이브의 내 드라이브나 휴대폰 저장공간에서 골라 주세요."
        }
        val name = runCatching {
            a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        val error = runCatching {
            exec.submit<String?> {
                val old = uri(a)
                if (old != null && old != uri) release(a, old)
                prefs(a).edit().clear().putString(KEY_URI, uri.toString()).putString(KEY_NAME, name).commit()
                runSync(a)
            }.get(90, TimeUnit.SECONDS)
        }.getOrElse { "연동 파일을 제때 읽지 못했어요. 인터넷 연결을 확인해 주세요." }
        if (error != null) unlink(a)
        return error
    }

    /** 연동을 끊는다(파일은 그대로 둔다). */
    fun unlink(context: Context) {
        val a = context.applicationContext
        synchronized(this) { pending?.cancel(false) }
        runCatching {
            exec.submit {
                uri(a)?.let { release(a, it) }
                prefs(a).edit().clear().commit()
            }.get(90, TimeUnit.SECONDS)
        }
    }

    private fun release(a: Context, uri: Uri) = runCatching {
        a.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    // ---- 연동 스레드에서만 ----

    private fun loadKnown(p: SharedPreferences): Map<String, SyncEntry> =
        p.getString(KEY_KNOWN, null)?.let { runCatching { SyncEngine.entriesFrom(JSONObject(it)) }.getOrNull() } ?: emptyMap()

    private fun saveKnown(p: SharedPreferences, known: Map<String, SyncEntry>) {
        p.edit().putString(KEY_KNOWN, SyncEngine.entriesJson(known).toString()).putBoolean(KEY_STAMPED, true).commit()
    }

    /** [current](이 기기 값)에서 바뀐 항목에 시각을 찍는다. 바뀐 것이 있으면 true. */
    private fun stampLocal(a: Context, current: Map<String, String> = SyncStores.local(a)): Boolean {
        if (!active(a)) return false
        val p = prefs(a)
        val old = loadKnown(p)
        val next = SyncEngine.stamp(old, current, System.currentTimeMillis(), initial = !p.getBoolean(KEY_STAMPED, false))
        if (next == old && p.getBoolean(KEY_STAMPED, false)) return false
        saveKnown(p, next)
        return next != old
    }

    /** 읽기 → 병합 → (바뀌었으면) 이 기기에 넣기 → (다르면) 쓰기. 오류 문구 또는 null. */
    private fun runSync(a: Context): String? {
        val uri = uri(a) ?: return null
        if (DemoMode.active) return DEMO_BLOCKED
        val p = prefs(a)
        val local0 = SyncStores.local(a)
        stampLocal(a, local0) // 시각을 찍은 값과 아래에서 덮어써도 되는지 비교하는 값이 같아야 한다
        val known = loadKnown(p)
        val now = System.currentTimeMillis()
        val bytes = try { read(a, uri) } catch (e: Exception) { return fail(p, ioMessage(e)) }
        val read = SyncEngine.parse(bytes.toString(Charsets.UTF_8))
        val remote: Map<String, SyncEntry>
        var school: String? = null
        when (read) {
            is SyncEngine.Read.Ok -> { remote = read.entries; school = read.school }
            SyncEngine.Read.Empty -> remote = emptyMap()
            is SyncEngine.Read.Unsupported -> return fail(p, NEWER)
            SyncEngine.Read.Broken -> return fail(p, BROKEN)
        }
        val merged = SyncEngine.merge(known, remote, now)
        val liveMerged = SyncEngine.live(merged)
        if (liveMerged != local0) {
            // shortcut: 확인과 저장 사이의 아주 짧은 틈에 사용자가 고친 것은 덮일 수 있다. 저장소에 비교 후 쓰기가 생기면 그것으로.
            if (SyncStores.local(a) != local0) { syncSoon(a, DEBOUNCE_MS); return null }
            saveKnown(p, merged)
            SyncStores.apply(a, local0, liveMerged, main)
        } else if (merged != known) saveKnown(p, merged)
        val mine = SchoolMode.stored(a)?.id ?: school
        if (read !is SyncEngine.Read.Ok || remote != merged || school != mine) {
            try { write(a, uri, SyncEngine.write(merged, mine, now).toByteArray(), bytes.size) } catch (e: Exception) { return fail(p, ioMessage(e)) }
        }
        p.edit().putLong(KEY_OK, now).remove(KEY_ERROR).putString(KEY_FILE_SCHOOL, school ?: mine).commit()
        return null
    }

    private fun fail(p: SharedPreferences, message: String): String {
        p.edit().putString(KEY_ERROR, message).commit()
        log("failed: $message")
        return message
    }

    private fun ioMessage(e: Exception): String = when (e) {
        is SecurityException -> "연동 파일을 읽고 쓸 권한이 없어졌어요. 설정 → 기기 간 연동에서 파일을 다시 골라 주세요."
        is FileNotFoundException -> "연동 파일을 찾지 못했어요(지워졌거나 옮겨졌을 수 있어요). 설정 → 기기 간 연동에서 파일을 다시 골라 주세요."
        is TooBig -> BROKEN
        else -> "연동 파일을 읽거나 쓰지 못했어요. 인터넷 연결을 확인해 주세요."
    }.also { log("io ${e.javaClass.simpleName}") }

    private class TooBig : IOException()

    private fun read(a: Context, uri: Uri): ByteArray = (a.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()).use { s ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw TooBig()
        }
        out.toByteArray()
    }

    private fun write(a: Context, uri: Uri, bytes: ByteArray, previous: Int) {
        val r = a.contentResolver
        try {
            (r.openOutputStream(uri, "wt") ?: throw FileNotFoundException()).use { it.write(bytes) }
            return
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            log("wt failed: ${e.javaClass.simpleName}")
        }
        // 일부 문서 제공자는 "wt"(비우고 쓰기)를 모른다. "w"는 비우지 않을 수 있어 예전 길이만큼 공백을 붙인다(JSON 뒤 공백은 무시된다).
        val padded = if (bytes.size < previous) bytes + ByteArray(previous - bytes.size) { ' '.code.toByte() } else bytes
        (r.openOutputStream(uri, "w") ?: throw FileNotFoundException()).use { it.write(padded) }
    }

    private fun log(s: String) = runCatching { CodexRunner.log.line("[device sync] $s") }
}

/** 연동 대상 저장소 읽기·넣기. 읽기는 저장소가 쓴 글 그대로, 넣기는 각 저장소의 원래 저장 경로로. */
internal object SyncStores {
    private fun p(a: Context, name: String) = a.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun local(a: Context): Map<String, String> {
        val out = HashMap<String, String>()
        out += SyncCodec.deadlines(p(a, "my_deadlines").getString("items", null))
        out += SyncCodec.customClasses(p(a, "timetable").getString("custom", null))
        out += SyncCodec.changes(p(a, "timetable_changes").getString("items", null))
        out += SyncCodec.hidden(p(a, HiddenAssignmentStore.PREFS).getString("state", null))
        out += SyncCodec.courses(p(a, "course_filter").getString("state", null))
        for ((file, keys) in SyncCodec.SETTINGS) {
            val all = p(a, file).all
            for ((k, type) in keys) SyncCodec.setting(type, all[k])?.let { out[SyncCodec.settingKey(file, k)] = it }
        }
        return out
    }

    fun apply(a: Context, before: Map<String, String>, after: Map<String, String>, main: Handler) {
        fun changed(domain: String) = before.filterKeys { SyncCodec.domain(it) == domain } != after.filterKeys { SyncCodec.domain(it) == domain }
        var alarms = false
        if (changed(SyncCodec.MINE)) {
            MyDeadlineStore(a).save(MyDeadlines.fromJson(SyncCodec.deadlinesJson(after)))
            alarms = true
        }
        if (changed(SyncCodec.CLASS)) {
            TimetableStore(a).saveCustomList(TimetableLogic.fromJson(SyncCodec.customClassesJson(after))?.courses.orEmpty().mapNotNull(CustomTimetableLogic::normalize))
        }
        if (changed(SyncCodec.CHANGE)) {
            TimetableChangeStore(a).save(TimetableLogic.changesFromJson(SyncCodec.changesJson(after)))
            alarms = true
        }
        if (changed(SyncCodec.HIDDEN)) HiddenAssignmentStore(a).save(HiddenAssignments.fromJson(SyncCodec.hiddenJson(after))) // 알람도 다시 맞춘다
        if (changed(SyncCodec.COURSE)) {
            CourseFilterStore(a).saveFilter(CourseFilterLogic.fromJson(SyncCodec.coursesJson(after)).filter)
            alarms = true
        }
        if (changed(SyncCodec.SET)) applySettings(a, before, after, main)
        if (alarms) runCatching { kr.snu.etlassistant.notify.TimedNotifications.reschedule(a) }
    }

    private fun applySettings(a: Context, before: Map<String, String>, after: Map<String, String>, main: Handler) {
        for ((file, keys) in SyncCodec.SETTINGS) {
            val e = p(a, file).edit()
            var any = false
            for ((k, type) in keys) {
                val key = SyncCodec.settingKey(file, k)
                val v = after[key]
                if (v == before[key]) continue
                if (v == null) { e.remove(k); any = true; continue }
                when (val x = SyncCodec.settingValue(type, v)) {
                    is Boolean -> e.putBoolean(k, x)
                    is Int -> e.putInt(k, x)
                    is String -> e.putString(k, x)
                    else -> continue // 종류가 다른 값은 받지 않는다
                }
                any = true
            }
            if (any) e.commit()
        }
        runCatching { kr.snu.etlassistant.notify.NotifyScheduler.apply(a) }
        runCatching { kr.snu.etlassistant.meal.MealScheduler.apply(a) }
        main.post {
            runCatching { kr.snu.etlassistant.chat.AppAppearance.apply(kr.snu.etlassistant.chat.AppAppearance.load(a)) }
            // 제목은 화면 상태로도 들고 있어 저장 경로로 다시 넣는다(같은 값이면 저장소는 그대로).
            runCatching { kr.snu.etlassistant.chat.AppLook.saveTitle(a, p(a, "app_look").getString("title", null).orEmpty()) }
        }
    }
}

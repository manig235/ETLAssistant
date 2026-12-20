package kr.snu.etlassistant.update

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.NotificationPoster
import kr.snu.etlassistant.notify.NotifySchedule
import kr.snu.etlassistant.phase0.Dist
import kr.snu.etlassistant.phase0.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 앱 안 업데이트의 진행 상태. 화면(팝업·설정)이 읽어 진행률과 실패 이유를 보인다. */
sealed class InstallState {
    data object Idle : InstallState()
    data class Downloading(val tag: String, val done: Long, val total: Long?) : InstallState()
    data class Verifying(val tag: String) : InstallState()
    /** 설치를 OS에 넘겼다(확인 창이 뜨거나, 확인 없이 설치되면 곧 앱이 다시 시작된다). */
    data class Installing(val tag: String) : InstallState()
    /** OS가 사용자 확인을 기다린다. 확인 창을 닫았거나 알림을 못 띄웠으면 앱에서 다시 누르면 같은 확인 창이 뜬다. */
    data class AwaitingConfirm(val tag: String) : InstallState()
    data class Failed(val tag: String?, val message: String) : InstallState()

    val active: Boolean get() = this is Downloading || this is Verifying
}

/**
 * 새 버전 APK를 앱 안에서 받아 [PackageInstaller]로 설치한다(direct 빌드 전용, [Dist.SELF_UPDATE]).
 *
 * 1. 확인한 태그의 APK와 체크섬(`.sha256`) 주소는 [UpdateLogic.downloadUrl]로 만든 이 저장소 주소만 쓴다.
 *    리다이렉트는 직접 따라가며 GitHub의 asset 저장소([UpdateLogic.isAllowedAssetRedirect])로만 간다.
 * 2. 크기와 SHA-256이 release의 체크섬과 같아야 하고, [UpdateLogic.verifyApk]로 패키지 이름·버전·서명을 설치된 앱과 비교한다.
 * 3. 받은 파일은 `cacheDir/update/`에만 두고(저장소 권한 없음), 설치가 끝나면([onPackageReplaced]) 지운다.
 *
 * Android 12+에서는 [PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED]를 요청한다. 조건이 맞으면 확인 창 없이
 * 설치되고, 아니면 OS가 확인을 요구한다([UpdateInstallReceiver]가 확인 창을 띄우거나 알림을 남긴다).
 * 처음 한 번은 사용자가 "출처를 알 수 없는 앱 설치"를 허용해야 한다([canInstall]).
 */
object UpdateInstaller {
    private const val TAG = "YoungminUpdate"
    private const val DIR = "update"
    const val ACTION_STATUS = "kr.snu.etlassistant.update.INSTALL_STATUS"
    const val EXTRA_TAG = "tag"
    const val EXTRA_AUTO = "auto"
    const val EXTRA_SESSION = "session"
    private const val USER_AGENT = "youngmin-android"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5

    /**
     * [FAILED]는 다시 시도할 만한 실패(네트워크 등), [REJECTED]는 받은 파일이 확인을 통과하지 못해 다시 받아도 소용없는 경우,
     * [DEFERRED]는 자동 업데이트 조건이 깨져(앱을 열었다, 설정을 껐다, Wi-Fi가 끊겼다 등) 멈춘 경우다(다 받아 확인한 파일은 남겨 둔다).
     */
    enum class Result { COMMITTED, FAILED, REJECTED, DEFERRED, ALREADY_RUNNING }

    /** 자동 업데이트를 멈춰야 하는 이유를 돌려주는 확인(없으면 null). 받는 중에도 주기적으로 부른다. */
    fun interface StopCheck {
        fun reason(): String?
    }

    private class Deferred(reason: String) : Exception(reason)

    /** 받기·확인 실패. [rejected]면 다시 받아도 같은 결과라 자동 업데이트가 되풀이하지 않는다. */
    private class Failure(message: String, val rejected: Boolean) : Exception(message)

    /**
     * 자동 업데이트가 받는 중에 사용자가 직접 누른 버전. 자동 조건(앱 사용 중 등)으로 미루지 않고 직접 누른 것처럼
     * 설치 창까지 띄운다(누른 요청이 사라지지 않게).
     */
    @Volatile private var manualRequest: String? = null

    /** 사용자 확인을 기다리는 설치 세션과 그 확인 창(앱 프로세스가 살아 있는 동안만 기억한다). */
    private data class PendingConfirm(val sessionId: Int, val tag: String, val intent: Intent)

    @Volatile private var pendingConfirm: PendingConfirm? = null

    /** 설치 허용이 없을 때 화면에 남기는 문구(브라우저로 받기를 함께 보인다). */
    const val NO_PERMISSION_TEXT = "설치 권한이 없어요. 허용한 뒤 다시 누르거나 브라우저로 받아 주세요"

    val state = mutableStateOf<InstallState>(InstallState.Idle)

    private val running = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val startedActivities = AtomicInteger(0)

    /** 앱 화면이 하나라도 보이는가(자동 설치는 이때 미룬다. 설치하면 앱 프로세스가 끝난다). */
    val inForeground: Boolean get() = startedActivities.get() > 0

    /** [Application.onCreate]에서 한 번. 화면이 보이는지 세기만 한다. */
    fun init(app: Application) {
        if (!Dist.SELF_UPDATE) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities.incrementAndGet() }
            override fun onActivityStopped(activity: Activity) { startedActivities.updateAndGet { (it - 1).coerceAtLeast(0) } }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /** "출처를 알 수 없는 앱 설치"가 이 앱에 허용돼 있는가. */
    fun canInstall(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** 이 앱의 "출처를 알 수 없는 앱 설치" 설정 화면. */
    fun unknownSourcesIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 설치 허용 설정을 열고 안내한다. */
    fun askInstallPermission(context: Context) {
        val opened = runCatching { context.startActivity(unknownSourcesIntent(context)) }.isSuccess
        Toast.makeText(
            context,
            if (opened) "영민이의 설치 권한을 허용하고 돌아와 다시 눌러 주세요" else "설정 → 애플리케이션 → 영민이에서 '출처를 알 수 없는 앱 설치'를 허용해 주세요",
            Toast.LENGTH_LONG,
        ).show()
    }

    /**
     * 사용자가 누른 업데이트. 뒤에서 받고 설치 창까지 띄운다(진행 상황은 [state]).
     * 설치 허용이 없으면 설정 화면을 열고, 브라우저로 받기를 고를 수 있게 실패로 남긴 뒤 false.
     * 같은 버전이 이미 확인을 기다리고 있으면 새로 받지 않고 그 확인 창을 다시 띄운다.
     */
    fun startInteractive(context: Context, info: ReleaseInfo): Boolean {
        if (!Dist.SELF_UPDATE) return false
        if (!canInstall(context)) {
            askInstallPermission(context)
            failState(info.tag, NO_PERMISSION_TEXT)
            return false
        }
        if (running.get()) {
            manualRequest = info.tag // 자동 업데이트가 받는 중이면 끝난 뒤 직접 누른 것처럼 설치한다
            return true
        }
        pendingConfirm?.takeIf { it.tag == info.tag && sessionAlive(context, it.sessionId) }?.let { p ->
            val opened = runCatching { context.startActivity(Intent(p.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (opened) {
                setState(InstallState.AwaitingConfirm(info.tag))
                return true
            }
        }
        val app = context.applicationContext
        setState(InstallState.Downloading(info.tag, 0L, info.apkSize))
        executor.execute { run(app, info, auto = false) }
        return true
    }

    /**
     * 자동 업데이트가 받아도 되는 네트워크가 아닌가. 설정 문구대로 Wi-Fi(또는 유선)이면서 요금이 들지 않는(unmetered) 네트워크만 된다.
     * 요금제상 unmetered인 모바일 데이터도 막는다. 네트워크가 없으면 true.
     */
    fun isMetered(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return true) ?: return true
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        !wifi || cm.isActiveNetworkMetered
    }.getOrDefault(true)

    /** 지금 자동 업데이트를 하지 않는 이유(없으면 null). */
    fun autoBlocker(context: Context): UpdateLogic.AutoBlocker? {
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        return UpdateLogic.autoBlocker(
            canInstall = canInstall(context),
            metered = isMetered(context),
            batteryPct = pct,
            charging = bm?.isCharging ?: false,
            appInForeground = inForeground,
            quietNeedsConfirm = UpdateStore(context).autoNeedsConfirm && UpdateChecker.inQuietHours(context),
            assistantBusy = runCatching { kr.snu.etlassistant.codex.CodexSession.anyBusy }.getOrDefault(false),
        )
    }

    /**
     * 받기 → 확인 → 설치 넘기기. 블로킹이라 메인 스레드에서 부르지 않는다. 동시에 하나만 돈다.
     * [auto]면 설치 확인이 필요할 때 화면 대신 알림으로 묻고, [stop]이 이유를 돌려주면(받기 전·받는 중·설치 넘기기 직전)
     * 멈추고 [Result.DEFERRED]를 돌려준다. 설치 넘기기 직전에는 자동 업데이트 조건([autoBlocker])을 다시 본다
     * (받는 동안 사용자가 앱을 열었거나 비서가 답하기 시작했으면 설치하지 않는다).
     */
    fun run(context: Context, info: ReleaseInfo, auto: Boolean, stop: StopCheck = StopCheck { null }): Result {
        if (!Dist.SELF_UPDATE) return Result.FAILED
        if (!running.compareAndSet(false, true)) return Result.ALREADY_RUNNING
        try {
            val url = info.downloadUrl?.takeIf { UpdateLogic.isAllowedDownloadUrl(it) }
                ?: return fail(info.tag, "받을 주소를 확인하지 못했어요")
            val apkName = url.substringAfterLast('/')
            // 같은 버전이 이미 사용자 확인을 기다리면(알림을 남겼다) 자동 업데이트는 다시 받지 않는다. 그 세션을 버리면 확인 창이 무효가 된다.
            if (auto && pendingSessionFor(context, info.tag) != null) {
                Log.i(TAG, "auto ${info.tag}: already awaiting confirmation")
                return Result.COMMITTED
            }
            // 받는 중에 사용자가 직접 누르면([manualRequest]) 자동 조건으로 멈추지 않는다.
            val effStop = StopCheck { if (manualRequest == info.tag) null else stop.reason() }
            effStop.reason()?.let { throw Deferred(it) }
            setState(InstallState.Downloading(info.tag, 0L, info.apkSize))
            val expected = fetchChecksum(url, apkName) ?: return fail(info.tag, "체크섬 파일을 받지 못했어요")
            effStop.reason()?.let { throw Deferred(it) }
            val file = download(context, info, url, apkName, expected, effStop)
            val manual = manualRequest == info.tag
            return verifyAndCommit(context, file, info.tag, auto && !manual, effStop)
        } catch (f: Failure) {
            if (f.rejected) UpdateStore(context).rejectedTag = info.tag
            failState(info.tag, f.message ?: "업데이트하지 못했어요")
            return if (f.rejected) Result.REJECTED else Result.FAILED
        } catch (d: Deferred) {
            Log.i(TAG, "deferred ${info.tag}: ${d.message}")
            setState(InstallState.Idle)
            return Result.DEFERRED
        } catch (e: Exception) {
            Log.w(TAG, "update failed", e)
            return fail(info.tag, "업데이트하지 못했어요(${e.javaClass.simpleName})")
        } finally {
            if (manualRequest == info.tag) manualRequest = null
            running.set(false)
        }
    }

    // ---- 받기 ---------------------------------------------------------------------------------

    /**
     * [url]부터 리다이렉트를 직접 따라가 200 응답 연결을 연다. 첫 주소는 이 저장소 asset, 그 뒤는 GitHub asset 저장소만.
     * 쿠키·인증 헤더는 보내지 않는다.
     */
    private fun openFollowing(url: String, rangeFrom: Long? = null): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) { hop ->
            val ok = if (hop == 0) UpdateLogic.isAllowedDownloadUrl(current) || UpdateLogic.isAllowedChecksumUrl(current)
            else UpdateLogic.isAllowedAssetRedirect(current)
            if (!ok) throw IOException("허용되지 않은 주소로 이동")
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept-Encoding", "identity")
                if (rangeFrom != null) setRequestProperty("Range", "bytes=$rangeFrom-")
            }
            when (val code = conn.responseCode) {
                200 -> return conn
                206 -> if (rangeFrom != null) return conn else {
                    conn.disconnect()
                    throw IOException("HTTP 206")
                }
                301, 302, 303, 307, 308 -> {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) throw IOException("HTTP $code")
                    current = URL(URL(current), location).toString()
                }
                else -> {
                    conn.disconnect()
                    throw IOException("HTTP $code")
                }
            }
        }
        throw IOException("리다이렉트가 너무 많아요")
    }

    private fun fetchChecksum(apkUrl: String, apkName: String): String? = runCatching {
        val url = UpdateLogic.checksumUrl(apkUrl) ?: return null
        val conn = openFollowing(url)
        try {
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > UpdateLogic.MAX_CHECKSUM_BYTES) return null
                }
                UpdateLogic.parseSha256(out.toString(Charsets.UTF_8.name()), apkName)
            }
        } finally {
            conn.disconnect()
        }
    }.onFailure { Log.w(TAG, "checksum failed", it) }.getOrNull()

    /** 받아서 크기·SHA-256을 확인한 파일. 실패하면 [state]를 Failed로 두고 null. 같은 파일을 이미 받아 뒀으면 다시 받지 않는다. */
    /**
     * 받아서 크기·SHA-256을 확인한 파일. 같은 파일을 이미 받아 뒀으면 다시 받지 않는다.
     * 끊긴 `.part`는 남겨 두고 다음에 `Range`로 이어 받는다(느린 Wi-Fi에서 작업 시간 제한을 넘겨도 조금씩 진행된다).
     * 실패는 [Failure]로 던진다: 새로 받은 파일의 크기·체크섬이 릴리스와 다르면 다시 받아도 같으므로 rejected.
     */
    private fun download(context: Context, info: ReleaseInfo, url: String, apkName: String, expectedSha: String, stop: StopCheck): File {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val partName = "$apkName.part"
        dir.listFiles()?.filter { it.name != apkName && it.name != partName }?.forEach { it.delete() } // 지난 버전 파일
        val dest = File(dir, apkName)
        if (dest.isFile && sha256Hex(dest) == expectedSha) return dest
        dest.delete()
        val part = File(dir, partName)
        val size = info.apkSize
        var offset = if (part.isFile) part.length() else 0L
        if (size == null || offset > size) {
            part.delete()
            offset = 0L
        }
        val digest = MessageDigest.getInstance("SHA-256")
        if (offset > 0) feed(digest, part)
        var done = offset
        if (size == null || offset < size) {
            val conn = openFollowing(url, rangeFrom = offset.takeIf { it > 0 })
            try {
                if (offset > 0) Log.i(TAG, "resume ${info.tag} from $offset: HTTP ${conn.responseCode}")
                if (offset > 0 && conn.responseCode != 206) { // 이어 받기를 거절하면 처음부터
                    digest.reset()
                    offset = 0L
                    done = 0L
                }
                val length = conn.contentLengthLong.takeIf { it > 0 }
                if (size != null && length != null && length != size - offset) {
                    if (offset > 0) {
                        part.delete()
                        throw Failure("이어 받을 파일이 달라졌어요. 다시 시도해 주세요", rejected = false)
                    }
                    throw Failure("받을 파일의 크기가 릴리스와 달라요", rejected = true)
                }
                val total = size ?: length
                if (total != null && total > UpdateLogic.MAX_APK_BYTES) throw Failure("설치 파일이 너무 커요", rejected = true)
                var lastShown = done
                setState(InstallState.Downloading(info.tag, done, total))
                conn.inputStream.use { input ->
                    java.io.FileOutputStream(part, offset > 0).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            if (done > UpdateLogic.MAX_APK_BYTES) {
                                out.close()
                                part.delete()
                                throw Failure("설치 파일이 너무 커요", rejected = true)
                            }
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            if (done - lastShown >= 1_000_000L) {
                                lastShown = done
                                setState(InstallState.Downloading(info.tag, done, total))
                                // 1MB마다: 작업이 취소됐거나, 자동 업데이트를 껐거나, Wi-Fi가 끊겼으면 멈춘다(받은 만큼은 남겨 이어 받는다).
                                stop.reason()?.let { throw Deferred(it) }
                            }
                        }
                    }
                }
                setState(InstallState.Downloading(info.tag, done, total))
            } finally {
                conn.disconnect()
            }
        }
        if (size != null && done != size) throw Failure("다 받지 못했어요. 다시 시도해 주세요", rejected = false)
        if (hex(digest.digest()) != expectedSha) {
            val resumed = offset > 0
            part.delete()
            // 이어 받은 파일이면 앞부분이 잘못됐을 수 있어 처음부터 다시 받게 한다. 새로 받은 파일이 다르면 릴리스 자체가 맞지 않는다.
            throw Failure("받은 파일이 체크섬과 달라요", rejected = !resumed)
        }
        if (!part.renameTo(dest)) {
            part.delete()
            throw Failure("받은 파일을 저장하지 못했어요", rejected = false)
        }
        return dest
    }

    private fun feed(digest: MessageDigest, file: File) {
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
    }

    // ---- 확인 ---------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun packageInfo(pm: PackageManager, archive: File?, packageName: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
        return runCatching {
            when {
                archive != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageArchiveInfo(archive.path, PackageManager.PackageInfoFlags.of(flags.toLong()))
                archive != null -> pm.getPackageArchiveInfo(archive.path, flags)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
                else -> pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull()
    }

    /**
     * 서명 인증서의 SHA-256 집합. [lineage]면 키 순환 이력까지(새 APK 쪽), 아니면 지금 서명만(설치된 앱 쪽).
     */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo, lineage: Boolean): Set<String>? {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return null
            if (si.hasMultipleSigners() || !lineage) si.apkContentsSigners else si.signingCertificateHistory
        } else info.signatures
        return sigs?.map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }?.toSet()
    }

    private fun verify(context: Context, file: File, expectedVersion: String): UpdateLogic.ApkVerdict {
        val pm = context.packageManager
        val installed = packageInfo(pm, null, context.packageName) ?: return UpdateLogic.ApkVerdict.UNREADABLE
        val archive = packageInfo(pm, file, context.packageName)
        return UpdateLogic.verifyApk(
            expectedPackage = context.packageName,
            expectedVersion = expectedVersion,
            currentVersionCode = PackageInfoCompat.getLongVersionCode(installed),
            currentSigners = signers(installed, lineage = false).orEmpty(),
            apkPackage = archive?.packageName,
            apkVersionName = archive?.versionName,
            apkVersionCode = archive?.let { PackageInfoCompat.getLongVersionCode(it) },
            apkSignerLineage = archive?.let { signers(it, lineage = true) },
        )
    }

    /**
     * 받은(체크섬까지 맞는) 파일을 확인하고 설치를 넘긴다. 자동이면 넘기기 직전에 조건을 다시 본다:
     * 받는 동안 사용자가 앱을 열었거나 비서가 답하기 시작했으면 설치하지 않고 미룬다(확인한 파일은 남겨 다음에 다시 받지 않는다).
     */
    private fun verifyAndCommit(context: Context, file: File, tag: String, auto: Boolean, stop: StopCheck): Result {
        setState(InstallState.Verifying(tag))
        val verdict = verify(context, file, tag)
        if (verdict != UpdateLogic.ApkVerdict.OK) {
            file.delete()
            UpdateStore(context).rejectedTag = tag
            failState(tag, verdict.message)
            return Result.REJECTED
        }
        if (auto) (stop.reason() ?: autoBlocker(context)?.message)?.let { throw Deferred(it) }
        rememberInstalling(context, tag, auto)
        commit(context, file, tag, auto, stop)
        Log.i(TAG, "committed $tag auto=$auto")
        return Result.COMMITTED
    }

    /** 디버그 빌드의 시험 수신기용: 이미 기기에 있는 APK를 같은 확인·설치 경로([verifyAndCommit])로 넘긴다(다운로드만 건너뛴다). */
    internal fun installLocal(context: Context, file: File, tag: String, auto: Boolean): String {
        if (!Dist.SELF_UPDATE) return "SELF_UPDATE off"
        if (!running.compareAndSet(false, true)) return "already running"
        try {
            return verifyAndCommit(context, file, tag, auto, StopCheck { null }).name
        } catch (d: Deferred) {
            setState(InstallState.Idle)
            return "DEFERRED: ${d.message}"
        } catch (e: Exception) {
            return "error=${e.javaClass.simpleName}: ${e.message}"
        } finally {
            running.set(false)
        }
    }

    // ---- 설치 ---------------------------------------------------------------------------------

    /** 이 세션이 아직 OS에 남아 있는가(확인을 기다리는 중 등). */
    private fun sessionAlive(context: Context, sessionId: Int): Boolean =
        sessionId > 0 && runCatching { context.packageManager.packageInstaller.getSessionInfo(sessionId) != null }.getOrDefault(false)

    /** [tag] 버전의 설치 세션이 아직 끝나지 않았으면 그 ID. */
    private fun pendingSessionFor(context: Context, tag: String): Int? {
        val store = UpdateStore(context)
        val id = store.sessionId
        return id.takeIf { store.sessionTag == tag && store.sessionCommitted && sessionAlive(context, it) }
    }

    private fun commit(context: Context, file: File, tag: String, auto: Boolean, stop: StopCheck) {
        val installer = context.packageManager.packageInstaller
        // 이전 세션(앱이 죽은 사이 남은 것, 확인 창을 다시 띄울 수 없는 것)은 버린다. 그 세션의 늦은 결과는
        // 세션 ID가 달라 [handleStatus]가 무시하므로 새 시도의 상태를 지우지 않는다.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        pendingConfirm = null
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        UpdateStore(context).setSession(id, tag)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out, 256 * 1024) }
                    session.fsync(out)
                }
                // 큰 APK를 세션에 옮기는 동안 사용자가 앱을 열었거나 비서가 답하기 시작했을 수 있다. commit하면 곧 프로세스가 끝나므로
                // 바로 앞에서 다시 보고, 막히면 세션을 버리고(아래 catch) 미룬다.
                if (auto) (stop.reason() ?: autoBlocker(context)?.message)?.let { throw Deferred(it) }
                val status = Intent(context, UpdateInstallReceiver::class.java)
                    .setAction(ACTION_STATUS)
                    .putExtra(EXTRA_TAG, tag)
                    .putExtra(EXTRA_AUTO, auto)
                    .putExtra(EXTRA_SESSION, id)
                // 설치 결과를 OS가 extras로 채워 넣으므로 MUTABLE이어야 한다(명시적 컴포넌트라 안전).
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                // 결과(확인 필요·실패)가 곧바로 올 수 있으므로 "넘김" 상태를 먼저 알린다. 결과는 그 뒤에 덮어쓴다.
                setState(InstallState.Installing(tag))
                session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            }
            // 여기까지 와야 "넘긴" 세션이다. 쓰는 도중 앱이 죽어 남은 세션은 committed가 아니라 다음 시도가 버리고 새로 만든다.
            UpdateStore(context).markSessionCommitted(id)
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            UpdateStore(context).setSession(-1, null)
            UpdateStore(context).installingTag = null
            throw e
        }
    }

    /** [UpdateInstallReceiver]가 받은 설치 결과. 지금 추적하는 세션의 결과가 아니면(버린 이전 시도) 무시한다. */
    fun handleStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val tag = intent.getStringExtra(EXTRA_TAG)
        val auto = intent.getBooleanExtra(EXTRA_AUTO, false)
        val sessionId = intent.getIntExtra(EXTRA_SESSION, -1)
        val store = UpdateStore(context)
        Log.i(TAG, "status=$status tag=$tag auto=$auto session=$sessionId msg=${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        if (sessionId <= 0 || sessionId != store.sessionId) {
            Log.i(TAG, "ignored stale session $sessionId (current ${store.sessionId})")
            return
        }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null || tag == null) {
                    runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                    store.setSession(-1, null)
                    store.installingTag = null
                    failState(tag, "설치 확인 창을 열지 못했어요. 다시 눌러 주세요"); return
                }
                pendingConfirm = PendingConfirm(sessionId, tag, confirm)
                // 화면을 보고 있을 때 직접 누른 업데이트만 바로 확인 창을 띄운다. 그 밖에는 알림으로 묻는다.
                val shown = !auto && inForeground &&
                    runCatching { context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                // 알림도 못 띄우면(알림 권한 없음) 세션을 남겨 두고, 앱을 열었을 때 팝업·설정의 "설치하기"가 같은 확인 창을 띄운다.
                if (auto) store.autoNeedsConfirm = true
                // 자동 업데이트가 방해 금지 시간에 확인을 요구하면 알림을 띄우지 않고 세션을 버린 뒤 작업을 다시 넣는다.
                // 작업은 방해 금지 시간이 끝날 때까지 미루고(확인한 APK는 남아 있어 다시 받지 않는다), 끝나면 다시 넘겨 확인 알림을 띄운다.
                if (auto && !shown && UpdateChecker.inQuietHours(context)) {
                    runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                    store.setSession(-1, null)
                    store.installingTag = null
                    pendingConfirm = null
                    setState(InstallState.Idle)
                    UpdateInstallWorker.enqueue(context, replace = true)
                    Log.i(TAG, "confirm for $tag deferred until quiet hours end")
                    return
                }
                // 알림도 못 띄우면(알림 권한 없음) 세션을 남겨 두고, 앱을 열었을 때 팝업·설정의 "설치하기"가 같은 확인 창을 띄운다.
                if (!shown && !postConfirm(context, tag, confirm)) Log.i(TAG, "confirm for $tag waits for the app to be opened")
                setState(InstallState.AwaitingConfirm(tag))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                store.setSession(-1, null)
                pendingConfirm = null
                setState(InstallState.Idle)
            }
            else -> {
                store.setSession(-1, null)
                store.installingTag = null
                pendingConfirm = null
                failState(tag, if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "설치를 취소했어요" else failureText(status))
            }
        }
    }

    /** 확인이 필요한 설치를 알림으로 묻는다. 같은 버전의 "새 버전" 알림 자리를 바꿔 쓴다. */
    @SuppressLint("MissingPermission")
    private fun postConfirm(context: Context, tag: String, confirm: Intent): Boolean {
        if (!NotificationPoster.canPost(context)) return false
        NotificationPoster.ensureChannels(context)
        val id = NotifySchedule.notificationId("update:$tag")
        val pi = PendingIntent.getActivity(
            context, id, Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val version = tag.removePrefix("v").removePrefix("V")
        val n = NotificationCompat.Builder(context, Channel.UPDATE.id)
            .setSmallIcon(R.drawable.ic_stat_etl)
            .setContentTitle("새 버전 $version 설치 준비가 됐어요")
            .setContentText("눌러서 설치해요")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(id, n) }.isSuccess
    }

    private fun rememberInstalling(context: Context, tag: String, auto: Boolean) {
        val store = UpdateStore(context)
        store.installingTag = tag
        store.installingAuto = auto
    }

    /**
     * 앱이 업데이트된 뒤(MY_PACKAGE_REPLACED): 받은 파일을 지우고, 이 앱이 설치를 넘긴 업데이트였으면 알린다.
     * 자기 자신을 업데이트하면 앱이 닫힌 채 끝나므로(다시 열어 주지 못한다) 누르면 앱을 여는 알림을 남긴다.
     */
    @SuppressLint("MissingPermission")
    fun onPackageReplaced(context: Context) {
        if (!Dist.SELF_UPDATE) return
        runCatching { File(context.cacheDir, DIR).deleteRecursively() }
        val store = UpdateStore(context)
        val tag = store.installingTag ?: return
        val auto = store.installingAuto
        store.installingTag = null
        val current = UpdateChecker.currentVersion(context)
        if (UpdateLogic.isNewer(tag, current) || !NotificationPoster.canPost(context)) return
        NotificationPoster.ensureChannels(context)
        val id = NotifySchedule.notificationId("update:$tag")
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = NotificationCompat.Builder(context, Channel.UPDATE.id)
            .setSmallIcon(R.drawable.ic_stat_etl)
            .setContentTitle("영민이를 ${current ?: tag.removePrefix("v")} 버전으로 업데이트했어요")
            .setContentText(if (auto) "눌러서 열어요 · 자동 업데이트는 설정 → 기타에서 끌 수 있어요" else "눌러서 열어요")
            .apply {
                if (launch != null) setContentIntent(
                    PendingIntent.getActivity(context, id, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            }
            .setAutoCancel(true)
            // 직접 누른 업데이트는 방금까지 앱을 보던 중이라 팝업으로, 자동 업데이트는 조용히 알림창에만 둔다.
            .setPriority(if (auto) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setSilent(auto)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    // ---- 내부 --------------------------------------------------------------------------------

    private fun setState(s: InstallState) {
        if (Looper.myLooper() == Looper.getMainLooper()) state.value = s else main.post { state.value = s }
    }

    private fun failState(tag: String?, message: String) {
        Log.w(TAG, "failed tag=$tag: $message")
        setState(InstallState.Failed(tag, message))
    }

    private fun fail(tag: String?, message: String): Result {
        failState(tag, message)
        return Result.FAILED
    }

    private fun sha256Hex(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        hex(digest.digest())
    }.getOrNull()

    private fun failureText(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "기기 설정이 설치를 막았어요"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "설치된 앱과 충돌해 설치하지 못했어요"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "이 기기와 맞지 않는 설치 파일이에요"
        PackageInstaller.STATUS_FAILURE_INVALID -> "설치 파일이 올바르지 않아요"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "저장 공간이 부족해요"
        else -> "설치하지 못했어요"
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

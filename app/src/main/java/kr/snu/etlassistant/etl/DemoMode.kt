package kr.snu.etlassistant.etl

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import kr.snu.etlassistant.onboarding.OnboardingPrefs

/**
 * 가상 eTL 모드(2026-11-30). 서울대 계정이 없는 사람(스토어 심사 담당자 등)이 앱을 써 볼 수 있게 한다.
 * 과목·과제·공지·성적·파일·시간표는 [FakeEtl]이 기기 안에서 만들고, 비서(ChatGPT 로그인)는 실제 그대로다.
 *
 * **실제 데이터와 섞이지 않게 하는 방법**(iOS는 저장소를 둘로 나누지만 안드로이드는 저장소가 서른 개 가까워 이렇게 한다):
 * 1. 들어가기: 첫 실행 안내를 끝낸 적이 없고, eTL 토큰이 없고, 폰에 실제 데이터가 하나도 없을 때만([canEnter]).
 * 2. 쓰는 동안: [EtlClient.demo]가 꽂혀 있어 학교 서버(eTL·게시판·수강편람·서울대 로그인)로는 연결을 열지 않고,
 *    토큰 저장소는 읽지도 쓰지도 않는다([TokenStore]). 실제 캘린더에도 쓰지 않는다.
 * 3. 끝내기: 표시만 남기고 앱 프로세스를 끝낸다. **다음 시작 때 다른 것이 돌기 전에** 가상 모드에서 생긴 것을
 *    모두 지운다([init] → [wipe], 목록은 [DemoWipe]). 돌고 있던 확인 작업이 지운 뒤에 다시 쓰는 일이 없게 하려는 것이다.
 */
object DemoMode {
    private const val PREFS = "demo_mode"
    private const val KEY_STATE = "state"
    private const val ON = "on"
    private const val LEAVING = "leaving"
    private const val KEY_SAVED = "saved_uris"
    private const val KEY_TRIAL = "trial"

    const val LABEL = "가상 eTL 사용 중"
    const val CHAT_NOTE = "가상 eTL 사용 중 · 과목·과제는 가상이고 답변은 실제 ChatGPT 계정을 써요"
    const val NO_LINK = "가상 eTL이라 실제 eTL 화면은 열지 않아요"
    const val NO_CALENDAR = "가상 일정이 실제 캘린더에 들어가지 않게 캘린더 연동을 막아 두었어요" // 토스트는 두 줄까지라 짧게
    const val TRIAL_NOTE = "가상 eTL 사용 중 · ChatGPT 없이 체험 중이라 답변은 미리 정한 예시예요"

    val active: Boolean get() = EtlClient.demo != null

    @Volatile private var trialFlag = false

    /**
     * 체험용 비서(2026-12-02, Play 심사용): 가상 eTL에서 ChatGPT 없이 정해 둔 질문에 답한다([kr.snu.etlassistant.codex.TrialAssistant]).
     * 켜져 있는 동안 Codex를 띄우지 않는다. ChatGPT로 로그인하면 꺼지고, 가상 eTL을 끝내면 이 표시도 함께 지워진다(같은 prefs).
     */
    val trial: Boolean get() = active && trialFlag

    /** 홈·채팅 위 배너 문구. */
    val chatNote: String get() = if (trial) TRIAL_NOTE else CHAT_NOTE

    fun enterTrial(context: Context): Boolean {
        if (!active || !prefs(context).edit().putBoolean(KEY_TRIAL, true).commit()) return false
        trialFlag = true
        return true
    }

    fun leaveTrial(context: Context) {
        if (!trialFlag) return
        trialFlag = false
        prefs(context).edit().remove(KEY_TRIAL).commit()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 앱 시작 때 가장 먼저 부른다(다른 저장소·작업·세션이 뜨기 전). */
    fun init(context: Context) {
        val app = context.applicationContext
        val p = prefs(app)
        when (p.getString(KEY_STATE, null)) {
            LEAVING -> {
                wipe(app)
                p.edit().clear().commit()
            }
            ON -> {
                EtlClient.demo = FakeEtl()
                trialFlag = p.getBoolean(KEY_TRIAL, false)
            }
        }
    }

    /** 가상 eTL에 들어갈 수 있는가: 처음 쓰는 폰(안내를 끝낸 적 없음, 토큰 없음, 실제 데이터 없음)일 때만. */
    fun canEnter(context: Context): Boolean {
        val app = context.applicationContext
        if (active) return false
        if (School.current != School.SNU) return false // 가상 eTL은 서울대 전용(학교 미선택이면 서울대처럼)
        if (OnboardingPrefs(app).completed) return false
        if (runCatching { EtlService.tokens(app).hasToken() }.getOrDefault(true)) return false
        return !DemoWipe.hasUserData(app.filesDir) { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isEmpty() }
    }

    /** 가상 eTL을 켠다. 못 켜면 false(실제 데이터가 있는 폰). */
    @Synchronized
    fun enter(context: Context): Boolean {
        if (!canEnter(context)) return false
        if (!prefs(context).edit().putString(KEY_STATE, ON).commit()) return false
        SchoolMode.choose(context, School.SNU)
        EtlClient.demo = FakeEtl()
        return true
    }

    /** 가상 모드에서 폰 다운로드 폴더에 저장한 파일. 끝낼 때 같이 지운다. */
    @Synchronized
    fun recordSaved(context: Context, uri: String?) {
        if (!active || uri == null) return
        val p = prefs(context)
        p.edit().putStringSet(KEY_SAVED, p.getStringSet(KEY_SAVED, emptySet()).orEmpty() + uri).apply()
    }

    /**
     * 가상 eTL을 끝낸다: 표시를 남기고 앱을 다시 시작한다. 실제로 지우는 것은 새 프로세스의 [init]이다.
     * 이 프로세스는 [kr.snu.etlassistant.phase0.RestartActivity]가 끝낸다(남은 작업이 지운 데이터를 다시 쓰지 못하게).
     * 다시 시작이 안 되는 기기에서는 앱이 닫히기만 하고, 다음에 열 때 지운다.
     */
    fun leaveAndRestart(activity: Activity) {
        val app = activity.applicationContext
        if (!active) return
        if (!prefs(app).edit().putString(KEY_STATE, LEAVING).commit()) return
        runCatching { kr.snu.etlassistant.codex.CodexSession.stop() }
        runCatching { kr.snu.etlassistant.phase0.RestartActivity.restart(activity) }
            .onFailure { android.os.Process.killProcess(android.os.Process.myPid()) }
    }

    /** 가상 모드에서 생긴 것을 모두 지운다. 실제 토큰 저장소·ChatGPT 로그인·설정은 건드리지 않는다. */
    private fun wipe(app: Context) = wipeAppData(app, keepGenerated = false)

    /**
     * 앱 데이터(대화·작업 폴더·eTL 캐시·내 마감·시간표·알림 기록 등, [DemoWipe])를 지운다. 토큰·ChatGPT 로그인·설정은 남긴다.
     * [keepGenerated]면(학교 바꾸기) 폰에 만든 PDF와 그 기록을 남기고 [DemoWipe.SWITCH_CLEAR_PREFS]를 지운다.
     * 아니면(가상 eTL 끝내기) 폰 다운로드 폴더의 가상 파일과 만든 PDF도 지운다.
     */
    internal fun wipeAppData(app: Context, keepGenerated: Boolean) {
        if (!keepGenerated) {
            // 폰 다운로드 폴더의 가상 파일과 가상 모드에서 만든 PDF(앱이 만든 항목만 지워진다).
            val uris = prefs(app).getStringSet(KEY_SAVED, emptySet()).orEmpty() +
                app.getSharedPreferences("generated_files", Context.MODE_PRIVATE).getStringSet("uris", emptySet()).orEmpty()
            for (u in uris) runCatching {
                val uri = Uri.parse(u)
                if (uri.scheme == "content") app.contentResolver.delete(uri, null, null)
            }
        }
        runCatching { EtlDisconnect.clearCaches(app) }
        for (name in if (keepGenerated) DemoWipe.SWITCH_CLEAR_PREFS else DemoWipe.CLEAR_PREFS) app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        for ((name, keys) in DemoWipe.REMOVE_KEYS) {
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().apply { keys.forEach(::remove) }.commit()
        }
        runCatching { DemoWipe.wipeFiles(app.filesDir, app.noBackupFilesDir, app.cacheDir) }
        // 가상 과제·공지 알림이 남아 있으면 지운다.
        runCatching { app.getSystemService(NotificationManager::class.java).cancelAll() }
        runCatching { kr.snu.etlassistant.widget.HomeWidgets.dataChanged(app) }
    }
}

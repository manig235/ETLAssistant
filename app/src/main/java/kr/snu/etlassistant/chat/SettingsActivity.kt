package kr.snu.etlassistant.chat

import android.Manifest
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import kr.snu.etlassistant.notify.LearningXOpenActivity
import kr.snu.etlassistant.codex.AppSettings
import kr.snu.etlassistant.codex.CodexSession
import kr.snu.etlassistant.codex.SessionEvent
import kr.snu.etlassistant.codex.SessionState
import kr.snu.etlassistant.etl.ApiKeyStore
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.EtlTokenCheck
import kr.snu.etlassistant.onboarding.EtlLoginActivity
import kr.snu.etlassistant.notify.BatteryOpt
import kr.snu.etlassistant.notify.CourseFilterLogic
import kr.snu.etlassistant.notify.CourseFilterStore
import kr.snu.etlassistant.notify.NotificationPoster
import kr.snu.etlassistant.notify.NotifyScheduler
import kr.snu.etlassistant.notify.NotifySettings
import kr.snu.etlassistant.notify.NotifySettingsStore
import kr.snu.etlassistant.notify.NotifyStateStore
import kr.snu.etlassistant.onboarding.OnboardingActivity
import kr.snu.etlassistant.phase0.CodexRunner
import kr.snu.etlassistant.update.UpdateChecker
import kr.snu.etlassistant.update.UpdateInstallWorker
import kr.snu.etlassistant.update.UpdateInstaller
import kr.snu.etlassistant.update.UpdateLogic
import kr.snu.etlassistant.update.UpdateScheduler
import kr.snu.etlassistant.update.UpdateStore

/**
 * 설정 화면: ChatGPT 계정(브라우저 / 기기 코드), eTL 토큰, 알림, AI 모델, API 키(고급). 화면은 Montage(Wanted 디자인 시스템)로 그린다.
 * 이 화면이 열려 있는 동안에도 Codex 세션이 유지돼야 로그인 알림을 받을 수 있으므로 세션 리스너로 붙는다.
 */
class SettingsActivity : AppCompatActivity(), CodexSession.Listener {

    private val state = SettingsState()
    private val apiKeys by lazy { ApiKeyStore(this) }
    private val notifyStore by lazy { NotifySettingsStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val updateStore by lazy { UpdateStore(this) }

    /** 로그인 코드 만료 시각의 기준이 되는 마지막 로그인 URL(같은 로그인이 다시 전달돼도 15분을 리셋하지 않는다). */
    private var lastPromptUrl: String? = null

    /** Android 13+ 알림 권한 요청. 결과 뒤 상태를 갱신하고, 더는 대화상자가 안 뜨는 상태면 앱 알림 설정을 연다. */
    private val notifyPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshNotifyPermission()
        if (!granted && Build.VERSION.SDK_INT >= 33 &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            openAppNotificationSettings()
        }
    }

    /** 서울대 로그인 화면의 결과. 토큰은 그 화면이 확인·저장했고, 여기서는 저장 뒤 할 일만 한다(붙여넣기와 같게). */
    private val etlLogin = registerForActivityResult(EtlLoginActivity.Contract()) { outcome ->
        when (outcome) {
            is EtlLoginActivity.Outcome.Connected -> onEtlTokenSaved(outcome.name)
            EtlLoginActivity.Outcome.Paste -> toast("eTL 토큰을 만들어 아래 칸에 붙여넣어 주세요", long = true)
            EtlLoginActivity.Outcome.Canceled -> {}
        }
    }

    /** "eTL 토큰 만들러 가기"를 눌러 브라우저에 다녀오는 중(돌아오면 클립보드를 한 번 본다). */
    private var awaitingClipboard = false

    /** 수동 실행 뒤 상태 줄을 다시 읽는다(워커가 끝날 시간을 주기 위해 지연 호출). */
    private val refreshNotifyStatus = Runnable { refreshNotifyStatusLines() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val actions = SettingsActions(
            back = { finish() },
            loginBrowser = { CodexSession.loginBrowser() },
            loginDevice = { CodexSession.loginDeviceCode() },
            logout = { CodexSession.logout() },
            cancelLogin = { CodexSession.cancelLogin() },
            reopenLogin = { url -> CodexRunner.openUrl(url) },
            copyCode = { code ->
                CodexSession.copyToClipboard(code)
                toast("코드를 복사했어요")
            },
            saveApiKey = ::saveApiKey,
            clearApiKey = ::clearApiKey,
            setUseApiKey = ::setUseApiKey,
            saveEtlToken = ::saveEtlToken,
            clearEtlToken = ::clearEtlToken,
            openEtlSettings = {
                // 토큰 발급은 웹 전용이다. LearningX의 프로필 설정에는 액세스 토큰 메뉴가 없다.
                // 돌아오면 클립보드를 한 번 본다(이 버튼을 눌렀을 때만).
                awaitingClipboard = true
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://myetl.snu.ac.kr/profile/settings")))
            },
            loginWithSnu = { etlLogin.launch(Unit) },
            leaveDemo = { kr.snu.etlassistant.etl.DemoMode.leaveAndRestart(this) },
            switchSchool = { kr.snu.etlassistant.etl.SchoolMode.switchAndRestart(this) },
            readClipboard = ::readClipboardText,
            updateNotify = ::updateNotify,
            pickTime = ::pickTime,
            requestNotifyPermission = {
                if (Build.VERSION.SDK_INT >= 33) notifyPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else openAppNotificationSettings()
            },
            requestExactAlarms = {
                if (!kr.snu.etlassistant.notify.DeadlineAlarm.openExactAlarmSettings(this)) {
                    toast("시스템 설정에서 영민이의 알람 및 리마인더를 허용해 주세요.", long = true)
                }
            },
            requestBatteryExemption = {
                BatteryOpt.request(this)
                toast(BatteryOpt.REQUEST_HINT, long = true)
            },
            checkNow = { requestManualRun { NotifyScheduler.checkNow(this, userPressed = true) } },
            briefNow = { requestManualRun { NotifyScheduler.briefNow(this) } },
            setModelChoice = { choice ->
                CodexSession.setModelChoice(choice)
                state.modelChoice = CodexSession.modelChoice
            },
            replayOnboarding = { startActivity(Intent(this, OnboardingActivity::class.java)) },
            openHistory = { startActivity(Intent(this, NotifyHistoryActivity::class.java)) },
            openPrivacyPolicy = { startActivity(PrivacyPolicyActivity.intent(this)) },
            openCourseAlerts = { startActivity(Intent(this, CourseAlertsActivity::class.java)) },
            openCalendarExport = { startActivity(Intent(this, kr.snu.etlassistant.calendar.CalendarExportActivity::class.java)) },
            openTimetable = { startActivity(Intent(this, TimetableActivity::class.java)) },
            openMyDeadlines = { startActivity(Intent(this, MyDeadlinesActivity::class.java)) },
            addDeadlineWidget = { pinWidget(kr.snu.etlassistant.widget.DeadlineWidgetProvider::class.java) },
            addTimetableWidget = { pinWidget(kr.snu.etlassistant.widget.TimetableWidgetProvider::class.java) },
            addNextClassWidget = { pinWidget(kr.snu.etlassistant.widget.NextClassWidgetProvider::class.java) },
            addTallTimetableWidget = { pinWidget(kr.snu.etlassistant.widget.TallTimetableWidgetProvider::class.java) },
            addCompactDeadlineWidget = { pinWidget(kr.snu.etlassistant.widget.CompactDeadlineWidgetProvider::class.java) },
            setCasualTone = { v ->
                AppSettings.casualTone = v
                state.casualTone = v
            },
            setStudyLookup = { v ->
                kr.snu.etlassistant.study.StudySettings(this).enabled = v
                state.studyLookup = v
            },
            setUpdateAlerts = { v ->
                if (kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) updateStore.enabled = v
                state.updateAlerts = v
                UpdateScheduler.apply(this)
                if (!v) UpdateInstallWorker.cancel(this) // 확인을 끄면 자동 업데이트도 멈춘다
            },
            checkUpdate = ::checkUpdate,
            setThemeMode = { mode ->
                state.themeMode = mode
                AppAppearance.save(this, mode)
            },
            openUpdate = ::startUpdate,
            openUpdateInBrowser = {
                val url = state.updateUrl
                if (kr.snu.etlassistant.phase0.Dist.SELF_UPDATE && url != null && UpdateLogic.isAllowedDownloadUrl(url)) {
                    if (runCatching { startActivity(LearningXOpenActivity.intent(this, url)) }.isFailure) {
                        toast("링크를 열 앱이 없어요: $url", long = true)
                    }
                }
            },
            setAutoUpdate = ::setAutoUpdate,
        )
        setContent { SettingsRoot(state, actions) }
        // 업데이트 알림을 눌러 열었으면 바로 앱 안에서 받기 시작한다.
        if (savedInstanceState == null) handleStartUpdate(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleStartUpdate(intent)
    }

    override fun onStart() {
        super.onStart()
        state.themeMode = AppAppearance.load(this)
        // attach가 진행 중인 로그인(없으면 LoginIdle)을 알려 주므로 로그인 패널은 그것으로 맞춰진다.
        CodexSession.attach(this)
        CodexSession.ensureStarted()
        syncSession()
        refreshSecrets()
        refreshNotifySettings()
        state.courseAlertsSummary = CourseFilterLogic.summary(CourseFilterStore(this).load())
        state.calendarSummary = kr.snu.etlassistant.calendar.CalendarExport.summary(this)
        state.mealSummary = kr.snu.etlassistant.meal.MealText.summary(kr.snu.etlassistant.meal.MealSettingsStore(this).load())
        state.schoolNoticeSummary = kr.snu.etlassistant.schoolnotice.SchoolNoticeStore(this).summary()
        refreshNotifyPermission()
        refreshNotifyStatusLines()
        refreshUpdate()
        state.modelChoice = CodexSession.modelChoice
        maybeLoadModels()
    }

    override fun onResume() {
        super.onResume()
        refreshNotifyPermission()
        scheduleAutoUpdateIfReady()
    }

    private fun pinWidget(provider: Class<out android.appwidget.AppWidgetProvider>) {
        val manager = AppWidgetManager.getInstance(this)
        val requested = runCatching {
            manager.isRequestPinAppWidgetSupported &&
                manager.requestPinAppWidget(ComponentName(this, provider), null, null)
        }.getOrDefault(false)
        if (!requested) {
            toast("홈 화면을 길게 누르고 위젯 목록에서 영민이를 선택해 주세요.", long = true)
        }
    }

    override fun onStop() {
        main.removeCallbacks(refreshNotifyStatus)
        CodexSession.detach(this, isChangingConfigurations)
        super.onStop()
    }

    // ---- 세션 이벤트 -----------------------------------------------------------

    override fun onEvent(e: SessionEvent) {
        when (e) {
            is SessionEvent.LoginPrompt -> {
                if (lastPromptUrl != e.url) {
                    lastPromptUrl = e.url
                    state.loginExpiresAt = System.currentTimeMillis() + SettingsLogic.LOGIN_TTL_MS
                }
                state.loginPrompt = e
            }
            is SessionEvent.LoginDone -> {
                state.loginPrompt = null
                lastPromptUrl = null
                toast(if (e.success) "로그인했어요" else "로그인하지 못했어요: ${e.error ?: ""}", long = !e.success)
            }
            SessionEvent.LoginIdle -> {
                state.loginPrompt = null
                lastPromptUrl = null
            }
            is SessionEvent.Models -> {
                state.models = e.models
                state.modelsLoading = e.loading
                state.modelChoice = CodexSession.modelChoice
            }
            is SessionEvent.State -> if (e.state == SessionState.READY) maybeLoadModels()
            else -> {}
        }
        syncSession()
    }

    private fun syncSession() {
        state.sessionState = CodexSession.state
        state.sessionDetail = CodexSession.stateDetail
        state.account = CodexSession.account
        state.trial = kr.snu.etlassistant.etl.DemoMode.trial
    }

    /** 목록이 비어 있고 불러오는 중도 아니면 다시 불러온다(세션이 준비되기 전이면 준비된 뒤 한 번 더 시도한다). */
    private fun maybeLoadModels() {
        if (CodexSession.models.isEmpty() && !CodexSession.modelsLoading) CodexSession.refreshModels()
    }

    // ---- 업데이트 확인 -------------------------------------------------------------

    /** 저장된 최신 Release가 지금 버전보다 새것일 때만 "새 버전" 링크를 보인다(이미 업데이트했으면 사라진다). */
    private fun refreshUpdate() {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
        state.updateAlerts = updateStore.enabled
        val latest = updateStore.latest?.takeIf { UpdateLogic.isNewer(it.tag, UpdateChecker.currentVersion(this)) }
        state.updateVersion = latest?.version
        state.updateUrl = latest?.downloadUrl
        state.autoUpdate = updateStore.autoUpdate
    }

    /** 새 버전을 앱 안에서 받아 설치한다(진행 상황은 [UpdateInstaller.state]). */
    private fun startUpdate() {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
        val latest = updateStore.latest?.takeIf { UpdateLogic.isNewer(it.tag, UpdateChecker.currentVersion(this)) } ?: return
        UpdateInstaller.startInteractive(this, latest)
    }

    private fun handleStartUpdate(intent: Intent?) {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
        val tag = intent?.getStringExtra(EXTRA_START_UPDATE) ?: return
        intent.removeExtra(EXTRA_START_UPDATE) // 화면을 다시 만들 때 또 시작하지 않게
        if (updateStore.latest?.tag == tag) {
            // 진행률·권한 안내·다시 시도는 설정 맨 아래에 있으므로 화면 위에 업데이트 창을 띄운다.
            state.updateDialog = true
            startUpdate()
        }
    }

    /**
     * 자동 업데이트를 켠 채 설치 허용 설정에서 돌아왔을 때 등: 허용이 생겼고 이미 확인한 새 버전이 있으면 예약한다
     * (켜는 순간 허용이 없어 작업이 그냥 끝났어도 다음 확인까지 기다리지 않게). 이미 기다리는 작업이 있으면 그대로 둔다.
     */
    private fun scheduleAutoUpdateIfReady() {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
        if (!updateStore.enabled || !updateStore.autoUpdate || !UpdateInstaller.canInstall(this)) return
        if (updateStore.latest?.let { UpdateLogic.isNewer(it.tag, UpdateChecker.currentVersion(this)) } == true) {
            UpdateInstallWorker.enqueue(this)
        }
    }

    /** 자동 업데이트 켬/끔. 켤 때 설치 허용이 없으면 설정 화면으로 안내하고, 이미 확인한 새 버전이 있으면 예약한다. */
    private fun setAutoUpdate(v: Boolean) {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
        updateStore.autoUpdate = v
        state.autoUpdate = v
        if (!v) {
            UpdateInstallWorker.cancel(this)
            return
        }
        if (!UpdateInstaller.canInstall(this)) UpdateInstaller.askInstallPermission(this)
        if (updateStore.latest?.let { UpdateLogic.isNewer(it.tag, UpdateChecker.currentVersion(this)) } == true) {
            UpdateInstallWorker.enqueue(this)
        }
    }

    /** "업데이트 확인": 사용자가 직접 누른 것이라 알림 설정이 꺼져 있어도 확인하고, 알림 대신 화면에 결과를 보인다. */
    private fun checkUpdate() {
        if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE || state.updateChecking) return
        state.updateChecking = true
        state.updateResult = null
        val app = applicationContext
        Thread {
            val outcome = UpdateChecker.check(app, notify = false)
            main.post {
                state.updateChecking = false
                state.updateResult = when (outcome) {
                    is UpdateChecker.Outcome.Available -> null
                    is UpdateChecker.Outcome.UpToDate -> "설치된 버전 ${UpdateChecker.currentVersion(app) ?: "?"} · 최신 공개 버전 ${outcome.latestVersion}"
                    is UpdateChecker.Outcome.Failed -> "확인하지 못했어요(${outcome.reason}). 인터넷 연결을 확인해 주세요"
                }
                refreshUpdate()
            }
        }.start()
    }

    // ---- API 키 / eTL 토큰 -------------------------------------------------------

    /** 저장소 상태를 화면에 반영한다. 키 복호화가 들어 있어 필요한 때만 부른다. */
    private fun refreshSecrets() {
        val has = apiKeys.has()
        state.hasApiKey = has
        state.apiKeyMasked = if (has) apiKeys.load()?.let { SettingsLogic.maskKey(it) } else null
        state.useApiKey = AppSettings.authMode == AppSettings.AUTH_API_KEY
        state.casualTone = AppSettings.casualTone
        state.studyLookup = kr.snu.etlassistant.study.StudySettings(this).enabled
        state.hasEtlToken = EtlService.tokens(this).hasToken()
        state.demoMode = kr.snu.etlassistant.etl.DemoMode.active
    }

    /** @return 저장했으면 true(입력칸을 비운다). */
    private fun saveApiKey(raw: String): Boolean {
        val key = raw.trim()
        if (!SettingsLogic.isPlausibleApiKey(key)) {
            toast("API 키 형식이 아니에요(sk-로 시작, 공백 없음)", long = true)
            return false
        }
        var saved = false
        try {
            apiKeys.save(key)
            saved = true
            toast("API 키를 저장했어요")
            if (AppSettings.authMode == AppSettings.AUTH_API_KEY) CodexSession.restart()
        } catch (e: Exception) {
            toast("저장하지 못했어요(${e.javaClass.simpleName})", long = true)
        }
        refreshSecrets()
        return saved
    }

    private fun clearApiKey() {
        apiKeys.clear()
        if (AppSettings.authMode == AppSettings.AUTH_API_KEY) {
            AppSettings.authMode = AppSettings.AUTH_CHATGPT
            CodexSession.restart()
        }
        refreshSecrets()
    }

    private fun setUseApiKey(checked: Boolean) {
        if (checked && !apiKeys.has()) {
            toast("먼저 API 키를 저장하세요")
            refreshSecrets() // 스위치는 저장된 상태를 따라가므로 꺼진 채로 남는다
            return
        }
        AppSettings.authMode = if (checked) AppSettings.AUTH_API_KEY else AppSettings.AUTH_CHATGPT
        if (checked) kr.snu.etlassistant.etl.DemoMode.leaveTrial(this) // API 키로 쓰면 체험을 끝내고 진짜 비서로
        CodexSession.restart()
        refreshSecrets()
    }

    /** 붙여넣은 토큰을 eTL에 확인하고 저장한다. 토큰 값은 메시지에 넣지 않는다. */
    private fun saveEtlToken(raw: String) {
        if (state.etlTokenChecking) return
        state.etlTokenChecking = true
        state.etlTokenError = null
        val app = applicationContext
        Thread({
            val result = EtlTokenCheck.verifyAndSave(app, raw)
            runOnUiThread {
                state.etlTokenChecking = false
                when (result) {
                    is EtlTokenCheck.Result.Saved -> {
                        state.etlTokenInput = ""
                        onEtlTokenSaved(result.name)
                    }
                    is EtlTokenCheck.Result.Error -> state.etlTokenError = result.message
                }
            }
        }, "etl-token-check").apply { isDaemon = true }.start()
    }

    /** 새 eTL 토큰을 저장한 뒤(붙여넣기·서울대 로그인 공통). */
    private fun onEtlTokenSaved(name: String?) {
        if (isDestroyed) return
        state.etlTokenError = null
        val school = kr.snu.etlassistant.etl.School.current
        toast(when {
            name != null -> "${name}님 ${school.lmsName}로 연결했어요"
            !school.isSnu -> "${school.lmsName}에 연결했어요"
            else -> "eTL 토큰을 저장했어요"
        })
        CodexSession.restart() // MCP 서버를 새로 등록해야 한다
        refreshSecrets()
    }

    /**
     * "eTL 토큰 만들러 가기"로 브라우저에 다녀온 뒤 처음 돌아왔을 때 한 번만 클립보드를 본다(Android 10+는 포커스가 있어야 읽힌다).
     * 토큰 모양이면 칸에 채우고 바로 확인한다.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !awaitingClipboard) return
        awaitingClipboard = false
        val text = readClipboardText()?.trim().orEmpty()
        if (state.etlTokenChecking || !SettingsLogic.isPlausibleEtlToken(text)) return
        state.etlTokenInput = text
        saveEtlToken(text)
    }

    private fun readClipboardText(): String? = runCatching {
        val clip = getSystemService(android.content.ClipboardManager::class.java).primaryClip
        if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else null
    }.getOrNull()

    /** eTL 연결 해제: 토큰과 eTL에서 받아 둔 캐시를 지운다(무엇을 남기는지는 [EtlDisconnect]). */
    private fun clearEtlToken() {
        kr.snu.etlassistant.etl.EtlDisconnect.run(this)
        kr.snu.etlassistant.widget.HomeWidgets.dataChanged(this)
        NotifyScheduler.apply(this)
        CodexSession.restart()
        refreshSecrets()
        toast("${kr.snu.etlassistant.etl.School.current.lmsName} 연결을 해제했어요")
    }

    // ---- 알림 ----------------------------------------------------------------

    /** 설정을 바꾸고 즉시 저장한 뒤 예약을 다시 맞춘다. */
    private fun updateNotify(change: (NotifySettings) -> NotifySettings) {
        notifyStore.save(change(notifyStore.load()))
        NotifyScheduler.apply(this)
        refreshNotifySettings()
    }

    private fun refreshNotifySettings() {
        state.notify = notifyStore.load()
    }

    private fun refreshNotifyPermission() {
        val couldPost = state.notifyPermitted
        state.notifyPermitted = NotificationPoster.canPost(this)
        val exactWasAllowed = state.exactAlarmsAllowed
        state.exactAlarmsAllowed = kr.snu.etlassistant.notify.DeadlineAlarm.canScheduleExact(this)
        // A grant broadcast rebuilds alarms too; resume also catches returning from access settings.
        if (exactWasAllowed != state.exactAlarmsAllowed || (!couldPost && state.notifyPermitted)) {
            kr.snu.etlassistant.notify.DeadlineAlarm.rearm(this)
        }
        state.batteryUnrestricted = BatteryOpt.isIgnoring(this)
        state.powerSave = BatteryOpt.isPowerSaveMode(this) && !BatteryOpt.isIgnoring(this)
    }

    private fun refreshNotifyStatusLines() {
        val st = NotifyStateStore(this).load()
        state.lastCheckText = NotifyUiFormat.describeLastCheck(st.lastCheckAt, st.lastResult)
        state.lastBriefText = NotifyUiFormat.describeLastBrief(st.lastBriefAt)
    }

    private fun pickTime(initial: Int, onPicked: (Int) -> Unit) {
        val m = initial.coerceIn(0, 1439)
        TimePickerDialog(this, { _, h, min -> onPicked(h * 60 + min) }, m / 60, m % 60, DateFormat.is24HourFormat(this)).show()
    }

    private fun openAppNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            toast("알림 설정을 열지 못했어요. 시스템 설정에서 직접 허용해 주세요.", long = true)
        }
    }

    /** 지금 확인/브리핑 미리 보내기. 권한이 없어도 실행은 하되(워커가 결과를 남긴다) 먼저 안내한다. */
    private fun requestManualRun(run: () -> Unit) {
        if (!NotificationPoster.canPost(this)) {
            toast("알림 권한이 꺼져 있어 알림이 뜨지 않아요. 위에서 권한을 허용하세요.", long = true)
        }
        run()
        toast("요청했어요. 잠시 뒤 결과가 표시돼요")
        main.removeCallbacks(refreshNotifyStatus)
        main.postDelayed(refreshNotifyStatus, 5_000L)
        main.postDelayed(refreshNotifyStatus, 15_000L)
    }

    private fun toast(text: String, long: Boolean = false) {
        Toast.makeText(this, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** 업데이트 알림이 넣는 값(확인한 태그). 있으면 화면을 열자마자 앱 안에서 받기 시작한다. */
        const val EXTRA_START_UPDATE = "kr.snu.etlassistant.update.START"

        /** 형식만 대충 본다(실제 유효성은 OpenAI가 판단). 공백, 한글 등은 거른다. */
        fun isPlausibleApiKey(s: String): Boolean = SettingsLogic.isPlausibleApiKey(s)

        /** `sk-…abcd`처럼 끝 4자리만 보인다. */
        fun maskKey(s: String): String = SettingsLogic.maskKey(s)
    }
}

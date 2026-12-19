package kr.snu.etlassistant.onboarding

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.snu.etlassistant.codex.AccountInfo
import kr.snu.etlassistant.codex.SessionEvent
import kr.snu.etlassistant.codex.SessionState
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.EtlTokenCheck
import kr.snu.etlassistant.notify.NotifyScheduler
import kr.snu.etlassistant.notify.NotifySettingsStore

/** eTL 토큰 확인 상태. */
sealed class TokenState {
    object Idle : TokenState()
    object Checking : TokenState()
    /** 저장됨. [name]은 방금 확인한 이름(이미 저장돼 있던 토큰이면 null). */
    data class Saved(val name: String?) : TokenState()
    data class Error(val message: String) : TokenState()
}

/** 첫 실행 안내의 화면 상태. 네트워크 확인과 설정 저장도 여기서 한다. */
class OnboardingViewModel(app: Application) : AndroidViewModel(app) {

    var step by mutableStateOf(Step.WELCOME)

    // ---- eTL 토큰 ----
    var tokenInput by mutableStateOf("")
    var tokenState by mutableStateOf<TokenState>(
        if (EtlService.tokens(app).hasToken()) TokenState.Saved(null) else TokenState.Idle
    )

    // ---- ChatGPT 로그인(세션 이벤트로 갱신) ----
    var sessionState by mutableStateOf(SessionState.STOPPED)
    var sessionDetail by mutableStateOf<String?>(null)
    var account by mutableStateOf<AccountInfo?>(null)
    var loginPrompt by mutableStateOf<SessionEvent.LoginPrompt?>(null)
    var loginMessage by mutableStateOf<String?>(null)

    // ---- 알림 ----
    var notifyGranted by mutableStateOf(false)
    /** 배터리 최적화 예외인가(앱을 닫아도 알림 확인이 제때 돈다). */
    var batteryUnrestricted by mutableStateOf(true)
    var powerSave by mutableStateOf(false)
    var deadlineAlerts by mutableStateOf(true)
    var announcementAlerts by mutableStateOf(true)
    var briefEnabled by mutableStateOf(true)
    var briefMinutes by mutableStateOf(OnboardingLogic.briefTimeChoices[1])
    /** 방해 금지: 기본 꺼짐. 켜면 23:00~07:00(바꿀 수 있음). */
    var quietEnabled by mutableStateOf(false)
    var quietStart by mutableStateOf(23 * 60)
    var quietEnd by mutableStateOf(7 * 60)
    /** 일정 공지 알림 AI 요약(2026-12-07): 기본 꺼짐, 켜야 동의. 가상 eTL이면 묻지 않는다(쓸 수 없음). */
    var aiNoticeSummary by mutableStateOf(false)
    val askAiNoticeSummary: Boolean get() = !kr.snu.etlassistant.etl.DemoMode.active
    /** 마감 1시간 전 미제출 다시 알림(2026-12-08). 화면의 기본 선택은 일반 알림이고 "다음"을 누르면 저장된다. */
    var lastHour by mutableStateOf(kr.snu.etlassistant.notify.LastHourMode.NORMAL)
    /** 받은 파일 자동 정리 기간. 화면의 기본 선택은 2일이고 "다음"을 눌러야 저장된다(그 전에는 지우지 않는다). */
    var cleanupPeriod by mutableStateOf(kr.snu.etlassistant.files.DownloadCleanup.period(app) ?: kr.snu.etlassistant.files.CleanupPeriod.DEFAULT)
    /** 마감 알림 시점(안내에서는 보여 주기만 하고, 바꾸는 것은 설정 화면에서). */
    val deadlineWindows: List<Int> = NotifySettingsStore(app).load().deadlineWindowsMinutes

    // ---- 학식 알림(2026-11-30) ----
    /** 저장된 설정(안내를 다시 보는 경우 그대로 보인다). 처음이면 기본값: 식당 없음, 점심·저녁 켬. */
    var meal by mutableStateOf(kr.snu.etlassistant.meal.MealSettingsStore(app).load())

    /** "다음": 고른 식당으로 켠다. [skip]("건너뛰기")이면 끈 것으로 저장해 채팅 화면에서 다시 묻지 않는다(설정에서 켤 수 있음). */
    fun applyMealChoices(skip: Boolean) {
        val app = getApplication<Application>()
        val next = if (skip || meal.restaurants.isEmpty()) meal.copy(decision = kr.snu.etlassistant.meal.MealDecision.DECLINED)
            else meal.copy(decision = kr.snu.etlassistant.meal.MealDecision.ON)
        meal = next
        kr.snu.etlassistant.meal.MealSettingsStore(app).save(next)
        if (next.active) kr.snu.etlassistant.meal.MealScheduler.refreshSoon(app)
    }

    val tokenSaved: Boolean get() = tokenState is TokenState.Saved

    // ---- 학교(2026-12-05, 0.6.0부터 정식 빌드도): "학교 고르기" 단계에서, 아직 쓰기 전일 때만 고른다(기존 사용자는 단계 없이 서울대) ----
    val canChooseSchool: Boolean = kr.snu.etlassistant.etl.SchoolMode.canChoose(app)
    var school by mutableStateOf(kr.snu.etlassistant.etl.School.current)
        private set
    /** 학교 고르기 단계에서 고른 학교. 기본 선택 없음(이번 안내 중 이미 골랐다가 앱이 다시 떴으면 그 학교). */
    var pickedSchool by mutableStateOf(if (canChooseSchool) kr.snu.etlassistant.etl.SchoolMode.stored(app) else null)
        private set

    /** 고르는 순간 저장·적용한다. 토큰을 저장한 뒤에는 바꾸지 않는다(학교와 토큰 저장소가 어긋나지 않게). */
    fun chooseSchool(s: kr.snu.etlassistant.etl.School) {
        if (!canChooseSchool || tokenSaved) return
        val app = getApplication<Application>()
        kr.snu.etlassistant.etl.SchoolMode.choose(app, s)
        school = s
        pickedSchool = s
        canEnterDemo = kr.snu.etlassistant.etl.DemoMode.canEnter(app)
    }

    /** "시작하기": 학교 고르기 단계가 없으면(이미 쓰던 폰 등) 아직 안 골랐을 때 서울대로 저장한다. */
    fun startFromWelcome() {
        val app = getApplication<Application>()
        if (!canChooseSchool && kr.snu.etlassistant.etl.SchoolMode.stored(app) == null) kr.snu.etlassistant.etl.SchoolMode.choose(app, kr.snu.etlassistant.etl.School.SNU)
        goNext()
    }

    // ---- 가상 eTL(2026-11-30) ----
    /** 가상 eTL을 쓰는 중인가(안내를 다시 볼 때도 eTL 연결 단계가 이것으로 갈린다). */
    var demoMode by mutableStateOf(kr.snu.etlassistant.etl.DemoMode.active)
        private set
    /** "가상 eTL로 테스트하기"를 보일지: 처음 쓰는 폰(토큰·실제 데이터 없음)일 때만. */
    var canEnterDemo by mutableStateOf(kr.snu.etlassistant.etl.DemoMode.canEnter(app))
        private set

    /** 가상 eTL에서 ChatGPT 없이 체험 중인가([kr.snu.etlassistant.etl.DemoMode.trial]). */
    var trial by mutableStateOf(kr.snu.etlassistant.etl.DemoMode.trial)
        private set

    /** "ChatGPT 없이 체험하기": 체험용 비서를 켜고(띄워 둔 Codex는 내린다) 다음 단계로 간다. */
    fun startTrial() {
        if (!kr.snu.etlassistant.etl.DemoMode.enterTrial(getApplication())) return
        trial = true
        loginMessage = null
        kr.snu.etlassistant.codex.CodexSession.restart()
        goNext()
    }

    /** 가상 eTL을 켠다. 실제 토큰 저장소는 건드리지 않고, 이후 조회는 기기 안의 가상 자료로만 간다. */
    fun enterDemo() {
        if (kr.snu.etlassistant.etl.DemoMode.enter(getApplication())) {
            demoMode = true
            canEnterDemo = false
            tokenInput = ""
            showPaste = false
            tokenState = TokenState.Saved(null)
        } else {
            canEnterDemo = false
            tokenState = TokenState.Error("이 폰에는 이미 쓰던 데이터가 있어서 가상 eTL을 켤 수 없어요")
        }
    }

    /** 이미 저장된 토큰이 있는가(안내를 다시 보는 기존 사용자). */
    val hasStoredToken: Boolean get() = EtlService.tokens(getApplication()).hasToken()

    /** 완료 화면에 "이번 학기 시험 일정 정리하기"를 보일지(eTL 연결, 체험용 비서 아님, 이번 학기에 아직 안 함). */
    fun semesterSetupVisible(): Boolean {
        val app = getApplication<android.app.Application>()
        val store = kr.snu.etlassistant.chat.SemesterSetupStore(app)
        return kr.snu.etlassistant.chat.SemesterSetup.visible(hasStoredToken, trial, store.currentKey(app), store.decided())
    }

    init {
        // 기존 사용자가 안내를 다시 볼 때는 저장된 알림 설정을 그대로 보여 준다(기본값으로 덮어쓰지 않도록).
        if (hasStoredToken) loadStoredNotify()
    }

    private fun loadStoredNotify() {
        val s = NotifySettingsStore(getApplication()).load()
        deadlineAlerts = s.deadlineAlerts
        announcementAlerts = s.announcementAlerts
        briefEnabled = s.briefEnabled
        briefMinutes = s.briefMinutesOfDay.firstOrNull() ?: briefMinutes
        quietEnabled = s.quietEnabled
        quietStart = s.quietStartMinutes
        quietEnd = s.quietEndMinutes
        aiNoticeSummary = s.aiNoticeSummary == true
        lastHour = kr.snu.etlassistant.notify.LastHourMode.of(s)
    }

    // ---- 기기 간 연동(2026-12-08): "이미 영민이를 써봤어요" ----
    var importing by mutableStateOf(false)
        private set
    var importError by mutableStateOf<String?>(null)
        private set

    /**
     * 고른 연동 파일을 연결해 가져오고(내 일정·시간표·설정 등), 화면의 알림·학식 선택을 가져온 값으로 바꾼 뒤 안내를 이어 간다.
     * 파일에 학교가 있으면 학교 고르기의 기본값으로만 쓴다(그 단계에서 바꿀 수 있다).
     */
    fun importSync(uri: android.net.Uri, onImported: () -> Unit) {
        if (importing) return
        val app = getApplication<Application>()
        importing = true
        importError = null
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) { kr.snu.etlassistant.sync.DeviceSync.link(app, uri) }
            importing = false
            if (err != null) { importError = err; return@launch }
            loadStoredNotify()
            meal = kr.snu.etlassistant.meal.MealSettingsStore(app).load()
            kr.snu.etlassistant.etl.School.byId(kr.snu.etlassistant.sync.DeviceSync.fileSchool(app))?.let { if (pickedSchool == null) chooseSchool(it) }
            canEnterDemo = kr.snu.etlassistant.etl.DemoMode.canEnter(app)
            onImported()
            startFromWelcome()
        }
    }

    fun goNext() {
        step = OnboardingLogic.next(step, skipMeal = !kr.snu.etlassistant.etl.School.current.meal, school = canChooseSchool, schoolLocked = tokenSaved)
    }

    fun goBack() {
        step = OnboardingLogic.previous(step, skipMeal = !kr.snu.etlassistant.etl.School.current.meal, school = canChooseSchool, schoolLocked = tokenSaved)
    }

    fun onSessionEvent(e: SessionEvent) {
        when (e) {
            is SessionEvent.State -> {
                sessionState = e.state
                sessionDetail = e.detail
            }
            // 로그인 진행 화면은 LoginDone에서만 닫는다. 계정 전환 중에는 이전 계정이 계속 보고될 수 있어서,
            // 계정 이벤트로 닫으면 진행 화면이 사라져 버린다.
            is SessionEvent.Account -> account = e.info
            is SessionEvent.LoginPrompt -> {
                loginPrompt = e
                loginMessage = null
            }
            is SessionEvent.LoginDone -> {
                loginPrompt = null
                loginMessage = if (e.success) null else (e.error ?: "로그인하지 못했어요")
                trial = kr.snu.etlassistant.etl.DemoMode.trial
            }
            // 화면이 꺼져 있는 동안 로그인이 끝났거나 취소할 로그인이 없을 때. 결과 문구는 건드리지 않는다.
            SessionEvent.LoginIdle -> loginPrompt = null
            else -> {}
        }
    }

    /**
     * 입력한 토큰으로 eTL에 **실제로 접속해 확인**하고, 맞으면 Keystore에 암호화해 저장한다.
     * 토큰 원문은 화면 상태에만 있고 로그와 오류 문구에는 넣지 않는다.
     */
    fun checkAndSaveToken() {
        val token = tokenInput.trim()
        if (!OnboardingLogic.isPlausibleEtlToken(token)) {
            tokenState = TokenState.Error(EtlTokenCheck.BAD_FORMAT)
            return
        }
        tokenState = TokenState.Checking
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { EtlTokenCheck.verifyAndSave(getApplication(), token) }
            tokenState = when (result) {
                is EtlTokenCheck.Result.Saved -> TokenState.Saved(result.name)
                is EtlTokenCheck.Result.Error -> TokenState.Error(result.message)
            }
            if (result is EtlTokenCheck.Result.Saved) tokenInput = ""
        }
    }

    /** "서울대 로그인으로 연결"이 토큰을 만들어 저장하고 돌아왔다([name]은 표시용 이름). */
    fun onLoginConnected(name: String?) {
        tokenState = TokenState.Saved(name)
        tokenInput = ""
        showPaste = false
    }

    /** 브라우저로 토큰을 만들러 나갔다가 돌아오면 클립보드를 한 번 볼지(이번 실행에서 그 버튼을 눌렀을 때만). */
    var awaitingClipboard = false

    /** 직접 붙여넣기 칸을 보이는가(기본은 "서울대 로그인으로 연결"만). */
    var showPaste by mutableStateOf(false)

    /**
     * 브라우저에서 돌아왔을 때 한 번만 부른다. 클립보드 글이 토큰 모양이면 칸에 채우고 바로 확인한다.
     * @return 채웠으면 true
     */
    fun offerClipboard(text: String?): Boolean {
        val t = text?.trim().orEmpty()
        if (tokenState is TokenState.Saved || tokenState is TokenState.Checking) return false
        if (!OnboardingLogic.isPlausibleEtlToken(t)) return false
        tokenInput = t
        checkAndSaveToken()
        return true
    }

    /** 이미 저장된 토큰을 두고 새 토큰으로 바꾸려는 경우. */
    fun replaceToken() {
        tokenState = TokenState.Idle
        tokenInput = ""
    }

    /** 새 토큰 입력을 그만두고 저장돼 있던 토큰을 그대로 쓴다. */
    fun keepExistingToken() {
        if (hasStoredToken) {
            tokenState = TokenState.Saved(null)
            tokenInput = ""
        }
    }

    /** 알림 선택(방해 금지 포함)을 저장하고 예약한다. 다른 알림 설정은 기존 값을 유지한다. */
    fun applyNotificationChoices() {
        val app = getApplication<Application>()
        val store = NotifySettingsStore(app)
        store.save(
            store.load().copy(
                deadlineAlerts = deadlineAlerts,
                announcementAlerts = announcementAlerts,
                briefEnabled = briefEnabled,
                briefMinutesOfDay = listOf(briefMinutes),
                quietEnabled = quietEnabled,
                quietStartMinutes = quietStart,
                quietEndMinutes = quietEnd,
                lastHour = lastHour,
            ).let { if (askAiNoticeSummary) it.copy(aiNoticeSummary = aiNoticeSummary) else it }
        )
        NotifyScheduler.apply(app)
        kr.snu.etlassistant.files.DownloadCleanup.setPeriod(app, cleanupPeriod)
        // 첫 확인을 바로 해서 공지 기준선을 잡는다(그래야 이후의 새 공지만 알린다).
        if (deadlineAlerts || announcementAlerts) NotifyScheduler.checkNow(app)
    }
}

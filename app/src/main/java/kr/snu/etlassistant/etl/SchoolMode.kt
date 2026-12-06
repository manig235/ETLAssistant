package kr.snu.etlassistant.etl

import android.app.Activity
import android.content.Context
import kr.snu.etlassistant.onboarding.OnboardingPrefs

/**
 * 학교 저장·적용·전환(2026-12-05, 연세대 LearnUs 1차). 값과 판정은 [School].
 *
 * prefs `school`: `id`(snu|yonsei), `state`(switching|없음).
 * - 앱 시작([init], 가상 eTL보다 먼저): 바꾸는 중이었으면 앱 데이터를 지우고, 저장된 학교를 이 프로세스에 적용한다.
 * - 고르기([choose]): 첫 실행 안내의 "학교 고르기" 단계(환영 다음·계정 연결 전)에서, 아직 쓰기 전([canChoose])·토큰 저장 전에만. 같은 프로세스에서 바로 적용한다.
 * - 바꾸기([switchAndRestart], 설정 "학교 바꾸기", 0.6.0부터 정식 빌드도): 저장된 학교를 지우고 표시만 남기고 다시 시작 → 새 프로세스의 [init]이 지운다(가상 eTL 끝내기와 같은 방식).
 *   다음 시작은 미선택이라 첫 실행 안내의 학교 고르기부터 다시 연다.
 *   지우는 것: 모든 학교 토큰(고려대 로그인 세션 쿠키 포함), eTL 캐시, 대화·작업 폴더, 내 마감·시간표·알림 기록 등([DemoWipe.SWITCH_CLEAR_PREFS]), 학식 설정.
 *   남기는 것: 폰 Download 파일, 만든 PDF와 그 기록, 설정, ChatGPT 로그인.
 */
object SchoolMode {
    private const val PREFS = "school"
    private const val KEY_ID = "id"
    private const val KEY_STATE = "state"
    private const val SWITCHING = "switching"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 앱 시작 때 [DemoMode.init]보다 먼저 부른다. */
    fun init(context: Context) {
        val app = context.applicationContext
        val p = prefs(app)
        if (p.getString(KEY_STATE, null) == SWITCHING) {
            wipe(app)
            p.edit().remove(KEY_STATE).commit()
        }
        val stored = p.getString(KEY_ID, null)
        val school = School.decide(stored, stored == null && existingUser(app))
        if (stored == null && school != null) p.edit().putString(KEY_ID, school.id).commit()
        apply(school ?: School.SNU)
    }

    /** 학교 저장이 생기기 전부터 쓰던 사람(안내를 마쳤거나 서울대 토큰이 있거나 가상 eTL). */
    private fun existingUser(app: Context): Boolean =
        OnboardingPrefs(app).completed ||
            runCatching { TokenStore.snuStore(app).has() }.getOrDefault(true) ||
            app.getSharedPreferences("demo_mode", Context.MODE_PRIVATE).getString("state", null) != null

    private fun apply(school: School) {
        School.current = school
        val site = school.moodle
        EtlClient.lms = if (site != null) { token -> MoodleBackend(token, site) } else null
        // Canvas 학교(서울대·고려대)는 그 주소로, 고려대는 토큰 대신 로그인 세션 쿠키. Moodle 학교는 서울대 값 그대로(응답기가 대신 답한다).
        EtlClient.canvasOrigin = if (site == null) school.origin else EtlClient.BASE_URL
        EtlClient.cookieAuth = school.cookieLogin
    }

    /** 저장된 학교(없으면 null = 미선택). */
    fun stored(context: Context): School? = School.byId(prefs(context).getString(KEY_ID, null))

    /** 학교를 고를 수 있는가: 안내 미완료, 어느 학교 토큰도 없음, 가상 eTL 아님, 실제 데이터 없음. */
    fun canChoose(context: Context): Boolean {
        val app = context.applicationContext
        if (DemoMode.active || OnboardingPrefs(app).completed) return false
        if (runCatching { TokenStore.snuStore(app).has() || TokenStore.schoolStores(app).any { it.has() } }.getOrDefault(true)) return false
        // 만든 PDF 기록은 학교 바꾸기가 남기고 학교와 상관없다 → 고르기를 막지 않는다.
        return !DemoWipe.hasUserData(app.filesDir) { it == "generated_files" || app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isEmpty() }
    }

    /** 저장하고 이 프로세스에 바로 적용한다(쓰기 전이라 지울 것이 없을 때만 부른다). */
    @Synchronized
    fun choose(context: Context, school: School) {
        prefs(context).edit().putString(KEY_ID, school.id).commit()
        apply(school)
    }

    /** 설정의 "학교 바꾸기": 캘린더 연동을 끄고, 학교 선택을 지우고 표시를 남겨 다시 시작한다. 지우기는 새 프로세스의 [init], 고르기는 첫 실행 안내. */
    fun switchAndRestart(activity: Activity) {
        val app = activity.applicationContext
        if (DemoMode.active) return // 가상 eTL은 "가상 eTL 끝내기"로
        runCatching { kr.snu.etlassistant.calendar.CalendarExport.disable(app) }
        if (!prefs(app).edit().remove(KEY_ID).putString(KEY_STATE, SWITCHING).commit()) return
        runCatching { kr.snu.etlassistant.codex.CodexSession.stop() }
        runCatching { kr.snu.etlassistant.phase0.RestartActivity.restart(activity) }
            .onFailure { android.os.Process.killProcess(android.os.Process.myPid()) }
    }

    private fun wipe(app: Context) {
        runCatching { TokenStore.snuStore(app).clear() }
        for (store in TokenStore.schoolStores(app)) runCatching { store.clear() }
        DemoMode.wipeAppData(app, keepGenerated = true) // 알림 지우기·위젯 갱신 포함
    }
}

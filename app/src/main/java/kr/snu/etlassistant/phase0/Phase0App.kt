package kr.snu.etlassistant.phase0

import android.app.Application

class Phase0App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 앱 다시 시작용 프로세스(RestartActivity, `:restart`)에서는 아무것도 하지 않는다(가상 데이터 지우기는 새 앱 프로세스가 한다).
        if (processName() != packageName) return
        // 학교(서울대/연세대)를 가장 먼저 정한다(바꾸는 중이었으면 다른 것이 뜨기 전에 앱 데이터를 지운다).
        kr.snu.etlassistant.etl.SchoolMode.init(this)
        // 가상 eTL 상태를 그다음에 정한다(끝내기로 했으면 다른 것이 뜨기 전에 가상 데이터를 지운다).
        kr.snu.etlassistant.etl.DemoMode.init(this)
        kr.snu.etlassistant.chat.AppAppearance.apply(kr.snu.etlassistant.chat.AppAppearance.load(this))
        CodexRunner.init(this)
        // 서울대 로그인 화면이 도중에 강제로 끝났으면 남은 로그인 쿠키를 지운다(흔적이 있을 때만 WebView를 건드린다).
        kr.snu.etlassistant.onboarding.EtlLoginActivity.wipeIfInterrupted(this)
        Thread({
            try {
                kr.snu.etlassistant.codex.ChatGptAuthStorage.prepare(this)
            } catch (_: Exception) {
                // The session's synchronous prepare also fails closed and reports the error.
                CodexRunner.log.line("[auth] 로그인 정보 보호를 완료하지 못했습니다. 비서 시작을 보류합니다.")
            }
        }, "secure-auth-migration").apply { isDaemon = true }.start()
        kr.snu.etlassistant.codex.CodexSession.init(this)
        kr.snu.etlassistant.update.UpdateInstaller.init(this) // 자동 업데이트가 앱을 쓰는 중에 설치하지 않게 화면 표시만 센다
        kr.snu.etlassistant.notify.NotifyScheduler.apply(this)
        runCatching { kr.snu.etlassistant.meal.MealScheduler.apply(this) } // 학식 알림(켜져 있을 때만)
        kr.snu.etlassistant.files.WorkFileCleanup.schedule(this)
        Thread({ runCatching { kr.snu.etlassistant.files.WorkFileCleanup.run(this) } }, "private-file-cleanup").apply { isDaemon = true }.start()
        kr.snu.etlassistant.calendar.CalendarWatch.apply(this) // 캘린더가 바뀌면 곧바로 맞춘다(켜져 있을 때만)
        kr.snu.etlassistant.sync.DeviceSync.init(this) // 기기 간 연동(파일을 골라 두었을 때만)
    }

    /** 지금 프로세스 이름(minSdk 26이라 API 28 미만은 /proc에서 읽는다). 못 읽으면 앱 프로세스로 본다. */
    private fun processName(): String =
        if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000').trim() }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: packageName
}

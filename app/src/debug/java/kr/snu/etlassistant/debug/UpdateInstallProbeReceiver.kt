package kr.snu.etlassistant.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kr.snu.etlassistant.update.UpdateChecker
import kr.snu.etlassistant.update.UpdateInstallWorker
import kr.snu.etlassistant.update.UpdateStore
import kr.snu.etlassistant.update.UpdateInstaller
import java.io.File

/**
 * 디버그 빌드 전용: 앱 안 업데이트 설치 경로를 기기에서 시험한다(다운로드는 건너뛴다).
 * release 키로 서명된 GitHub APK는 debug 빌드 위에 설치되지 않으므로, 같은 debug 키로 만든 새 versionCode APK를
 * 앱의 외부 파일 폴더에 넣고 확인·설치(PackageInstaller)만 실제 코드로 돌린다.
 *
 *   adb push app-direct-debug.apk /sdcard/Android/data/kr.snu.etlassistant.phase0/files/update-test.apk
 *   adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.UpdateInstallProbeReceiver \
 *       --es what install --es tag v0.4.5 [--ez auto true]
 *   adb shell am broadcast -n …/UpdateInstallProbeReceiver --es what blocker   # 자동 업데이트를 지금 미룰 이유
 *   adb shell am broadcast -n …/UpdateInstallProbeReceiver --es what worker    # 자동 업데이트 작업 넣기
 *   adb shell am broadcast -n …/UpdateInstallProbeReceiver --es what check     # GitHub 확인 + 업데이트 알림(태그 기록 무시)
 *   adb shell am broadcast -n …/UpdateInstallProbeReceiver --es what auto --ez on true   # 자동 업데이트 설정
 *
 * 결과는 logcat 태그 YoungminUpdate. 파일은 앱의 외부 파일 폴더(`update-test.apk`)만 읽는다.
 */
class UpdateInstallProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.getStringExtra("what")) {
            "blocker" -> Log.i(TAG, "probe blocker=${UpdateInstaller.autoBlocker(app)} canInstall=${UpdateInstaller.canInstall(app)}")
            "worker" -> {
                UpdateInstallWorker.enqueue(app)
                Log.i(TAG, "probe worker enqueued")
            }
            "check" -> {
                val pending = goAsync()
                Thread {
                    try {
                        UpdateStore(app).notifiedTag = null
                        Log.i(TAG, "probe check -> ${UpdateChecker.check(app, notify = true)}")
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
            "auto" -> {
                UpdateStore(app).autoUpdate = intent.getBooleanExtra("on", true)
                Log.i(TAG, "probe autoUpdate=${UpdateStore(app).autoUpdate}")
            }
            "install" -> {
                val file = File(app.getExternalFilesDir(null), "update-test.apk")
                val tag = intent.getStringExtra("tag") ?: "v0.0.0"
                val auto = intent.getBooleanExtra("auto", false)
                val pending = goAsync()
                Thread {
                    try {
                        Log.i(TAG, "probe install ${file.path} exists=${file.isFile} -> ${UpdateInstaller.installLocal(app, file, tag, auto)}")
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
            else -> Log.i(TAG, "probe: what=blocker|worker|check|auto|install")
        }
    }

    private companion object {
        const val TAG = "YoungminUpdate"
    }
}

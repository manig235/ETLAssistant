package kr.snu.etlassistant.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kr.snu.etlassistant.phase0.Dist
import java.util.concurrent.TimeUnit

/** [UpdateInstaller]가 넘긴 설치 세션의 결과(확인 필요·성공·실패)를 받는다. 앱 안 PendingIntent로만 온다. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Dist.SELF_UPDATE || intent.action != UpdateInstaller.ACTION_STATUS) return
        UpdateInstaller.handleStatus(context, intent)
    }
}

/**
 * 자동 업데이트(설정, 기본 끔). 새 버전을 찾으면 [UpdateChecker]가 넣고, 조건([UpdateLogic.autoBlocker])이 맞을 때 받아 설치한다.
 *
 * 네트워크 제약은 걸지 않는다([UpdateScheduler]와 같은 이유: 앱 UID 네트워크가 막혀 있으면 CONNECTED 작업은 시작되지 않는다).
 * 대신 Wi-Fi(데이터 요금 없음)인지는 작업 안에서 보고, 아니면 미룬다. 미루기·실패는 30분 간격으로 늘려 가며 다시 시도하고,
 * [MAX_ATTEMPTS]번이 넘으면 다음 하루 확인을 기다린다.
 */
class UpdateInstallWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (!Dist.SELF_UPDATE) return Result.success()
        val app = applicationContext
        val store = UpdateStore(app)
        if (!store.enabled || !store.autoUpdate) return Result.success()
        val info = store.latest?.takeIf { UpdateLogic.isNewer(it.tag, UpdateChecker.currentVersion(app)) } ?: return Result.success()
        if (info.tag == store.rejectedTag) {
            Log.i(TAG, "auto ${info.tag}: rejected before, waiting for a new release")
            return Result.success()
        }
        val blocker = UpdateInstaller.autoBlocker(app)
        if (blocker != null) {
            Log.i(TAG, "auto ${info.tag} deferred: $blocker (attempt $runAttemptCount)")
            // 설치 허용이 없으면 기다려도 소용없다. 업데이트 알림은 이미 갔으니 사용자가 직접 누를 수 있다.
            return if (blocker == UpdateLogic.AutoBlocker.NO_INSTALL_PERMISSION || runAttemptCount >= MAX_ATTEMPTS) Result.success()
            else Result.retry()
        }
        // 받는 동안에도 취소(설정에서 끔)·Wi-Fi 끊김을 본다. 설치 넘기기 직전에는 run이 앱 사용·비서 답변도 다시 본다.
        val stop = UpdateInstaller.StopCheck {
            UpdateLogic.autoStopReason(isStopped, store.enabled, store.autoUpdate, UpdateInstaller.isMetered(app))
        }
        return when (UpdateInstaller.run(app, info, auto = true, stop = stop)) {
            UpdateInstaller.Result.COMMITTED -> Result.success()
            // 조건이 깨져 멈췄다. 꺼졌으면 그만, 아니면(앱을 열었다·Wi-Fi가 끊겼다) 나중에 다시. 다 받은 파일은 남아 있어 다시 받지 않는다.
            UpdateInstaller.Result.DEFERRED ->
                if (isStopped || !store.enabled || !store.autoUpdate || runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
            // 서명·버전이 맞지 않는 파일은 다시 받아도 같다(약 130MB를 되풀이해 받지 않는다). 다음 확인을 기다린다.
            UpdateInstaller.Result.REJECTED -> Result.success()
            UpdateInstaller.Result.ALREADY_RUNNING -> if (runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
            UpdateInstaller.Result.FAILED -> if (runAttemptCount >= MAX_FAILURES) Result.success() else Result.retry()
        }
    }

    companion object {
        private const val TAG = "YoungminUpdate"
        private const val NAME = "update-auto-install"
        private const val MAX_ATTEMPTS = 10
        private const val MAX_FAILURES = 3

        /**
         * 자동 업데이트를 예약한다(이미 기다리는 작업이 있으면 그대로 둔다). [replace]는 방해 금지 시간에 확인을 미룰 때:
         * 지금 끝나는 작업 대신 30분 뒤부터 다시 보는 새 작업을 넣는다.
         */
        fun enqueue(context: Context, replace: Boolean = false) {
            if (!Dist.SELF_UPDATE) return
            val req = OneTimeWorkRequestBuilder<UpdateInstallWorker>()
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .apply { if (replace) setInitialDelay(30, TimeUnit.MINUTES) }
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(NAME, if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context) {
            if (!Dist.SELF_UPDATE) return
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(NAME)
        }
    }
}

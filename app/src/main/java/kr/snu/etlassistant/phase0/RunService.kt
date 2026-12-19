package kr.snu.etlassistant.phase0

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Codex 프로세스가 도는 동안만 떠 있는 포그라운드 서비스.
 *
 * 로그인처럼 브라우저로 나가야 하는 단계에서는 앱이 백그라운드가 되는데, 그동안 이 앱 UID의 네트워크
 * (DNS 포함)가 막혀 프록시가 "No address associated with hostname"으로 실패했다(Galaxy, Android 17에서 확인).
 * 포그라운드 서비스를 띄워 프로세스를 포그라운드 서비스 상태로 유지한다.
 */
class RunService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "비서 실행 중", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("영민이가 일하는 중")
            .setContentText("작업이 끝나면 저절로 사라져요")
            .setSmallIcon(R.drawable.ic_stat_etl)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        hold.started()
        return START_NOT_STICKY
    }

    /**
     * Android 15+에서 dataSync 포그라운드 서비스가 하루 한도(6시간)에 닿으면 시스템이 부른다.
     * 몇 초 안에 멈추지 않으면 앱이 강제로 종료되므로 바로 멈춘다(앱을 다시 앞으로 가져오면 한도가 초기화된다).
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        hold.stopped()
        stopSelf()
    }

    override fun onDestroy() {
        hold.stopped()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "codex_run"
        private const val NOTIF_ID = 1

        private val hold = ForegroundHold()

        /** 포그라운드 서비스를 붙잡는다. 서비스가 떠 있지 않으면 띄운다(시간 한도로 멈춘 뒤 포함). */
        fun acquire(context: Context) {
            if (hold.acquire()) start(context)
        }

        /** 붙잡은 쪽이 있는데 시스템이 서비스를 멈췄으면 다시 띄운다. 화면이 앞으로 왔을 때 부른다. */
        fun ensure(context: Context) {
            if (hold.ensure()) start(context)
        }

        /** 붙잡은 것을 놓는다. 모두 놓으면 서비스를 멈춘다. */
        fun release(context: Context) {
            if (hold.release()) context.stopService(Intent(context, RunService::class.java))
        }

        private fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, RunService::class.java))
            } catch (e: RuntimeException) {
                hold.startFailed()
                throw e
            }
        }
    }
}

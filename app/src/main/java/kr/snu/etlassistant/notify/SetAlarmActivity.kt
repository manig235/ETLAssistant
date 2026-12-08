package kr.snu.etlassistant.notify

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.widget.Toast

/**
 * 아침 수업 알람 확인 알림의 "7:30 알람 만들기": 시계 앱에 알람 만들기를 보낸다. 삼성 시계는 확인 화면 없이 바로 저장하므로
 * (2026-12-08 S908N) 누르면 그 알림을 닫아 두 번 만들지 않게 한다. 같은 날 다시 알리지 않는 것은 알림 기록(`morning-alarm:{날짜}`)이 맡는다.
 * 받을 앱이 없으면 토스트.
 */
class SetAlarmActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            intent.getIntExtra(EXTRA_NOTIFICATION, 0).takeIf { it != 0 }?.let { id ->
                runCatching { androidx.core.app.NotificationManagerCompat.from(this).cancel(id) }
            }
            val set = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, intent.getIntExtra(EXTRA_HOUR, 8))
                .putExtra(AlarmClock.EXTRA_MINUTES, intent.getIntExtra(EXTRA_MINUTE, 0))
                .putExtra(AlarmClock.EXTRA_MESSAGE, intent.getStringExtra(EXTRA_MESSAGE) ?: "영민이")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // 받을 앱이 없거나(ActivityNotFoundException) 막혀 있으면(SecurityException) 안내만.
            runCatching { startActivity(set) }.onFailure {
                Toast.makeText(this, "알람을 맞출 시계 앱을 찾지 못했어요. 시계 앱에서 직접 맞춰 주세요.", Toast.LENGTH_LONG).show()
            }
        } finally {
            finish()
        }
    }

    companion object {
        private const val EXTRA_HOUR = "hour"
        private const val EXTRA_MINUTE = "minute"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_NOTIFICATION = "notification"

        fun intent(context: Context, a: MorningAlarmCheck.Alarm, id: Int): Intent = Intent(context, SetAlarmActivity::class.java)
            .setData(Uri.parse("youngmin-alarm://set/$id"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_HOUR, a.hour).putExtra(EXTRA_MINUTE, a.minute).putExtra(EXTRA_MESSAGE, a.message)
            .putExtra(EXTRA_NOTIFICATION, id)
    }
}

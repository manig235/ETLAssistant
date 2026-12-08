package kr.snu.etlassistant.notify

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.widget.Toast

/** 아침 수업 알람 확인 알림의 "알람 맞추기": 시계 앱의 알람 추가 화면을 연다(사용자가 확인하고 저장). 받을 앱이 없으면 토스트. */
class SetAlarmActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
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

        fun intent(context: Context, a: MorningAlarmCheck.Alarm, id: Int): Intent = Intent(context, SetAlarmActivity::class.java)
            .setData(Uri.parse("youngmin-alarm://set/$id"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_HOUR, a.hour).putExtra(EXTRA_MINUTE, a.minute).putExtra(EXTRA_MESSAGE, a.message)
    }
}

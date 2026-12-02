package kr.snu.etlassistant.phase0

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process

/**
 * 앱을 다시 시작한다(가상 eTL 끝내기, 2026-12-02). 별도 프로세스(`:restart`, 매니페스트)에서 떠서 원래 앱 프로세스를 끝내고,
 * 런처 화면을 새 프로세스로 연 뒤 자신도 끝낸다(ProcessPhoenix 방식).
 * 예전처럼 같은 프로세스에서 화면을 띄운 뒤 자신을 끝내면 방금 띄운 화면도 함께 사라져 앱이 닫히기만 했다(S908N).
 * [Phase0App]은 이 프로세스에서 초기화(가상 데이터 지우기 포함)를 하지 않는다.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid)
        // 아이콘을 바꾸면 기본 런처 별칭이 꺼지므로 켜진 별칭을 시스템에서 받는다.
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent().setClassName(this, kr.snu.etlassistant.chat.ChatScreenActivity.CLASS_NAME)
        runCatching { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"

        /** 지금 프로세스를 끝내고 앱을 처음부터 다시 연다(앱이 앞에 있을 때 부른다). */
        fun restart(context: Context) {
            context.startActivity(
                Intent(context, RestartActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_PID, Process.myPid()),
            )
        }
    }
}

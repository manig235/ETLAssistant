package kr.snu.etlassistant.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlService
import java.time.LocalDate

/**
 * 디버그 전용: 고려대(쿠키 로그인)에서 강의·공지가 어디에 있는지 모양만 본다(GET만). 로그에는 학기 이름, 과목 수,
 * 공지·토론 개수와 게시 날짜, 과목 탭 id·이름만 남긴다(공지 본문·쿠키 없음).
 *
 *   adb shell am broadcast -n kr.snu.etlassistant.phase0.korea/kr.snu.etlassistant.debug.KoreaProbeReceiver
 *   adb logcat -s KoreaProbe
 */
class KoreaProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try { probe(app) } catch (e: Throwable) { log("error: ${e.javaClass.simpleName} ${e.message?.take(120)}") } finally { pending.finish() }
        }.start()
    }

    private fun probe(context: Context) {
        val token = EtlService.tokens(context).load() ?: return log("no login")
        val c = EtlClient(token)
        val courses = c.getAll("/api/v1/courses?include[]=term&per_page=100")
        log("courses(all states): ${courses.size}")
        for (co in courses) {
            val id = co.optLong("id")
            val term = co.optJSONObject("term")?.optString("name")
            log("course $id term=$term restricted=${co.optBoolean("access_restricted_by_date")} state=${co.optString("workflow_state")} name=${co.optString("name").take(30)}")
        }
        val since = LocalDate.now().minusDays(180)
        for (co in courses.filter { !it.optBoolean("access_restricted_by_date") }) {
            val id = co.optLong("id")
            runCatching {
                val ann = c.getAll("/api/v1/announcements?context_codes[]=course_$id&start_date=$since&end_date=${LocalDate.now().plusDays(1)}&per_page=50")
                log("course $id announcements(180d): ${ann.size} dates=${ann.take(5).map { it.optString("posted_at").take(10) }}")
            }.onFailure { log("course $id announcements: ${it.javaClass.simpleName} ${it.message?.take(80)}") }
            runCatching {
                val d = c.getAll("/api/v1/courses/$id/discussion_topics?per_page=50")
                log("course $id discussion_topics: ${d.size}")
            }.onFailure { log("course $id discussions: ${it.javaClass.simpleName}") }
            runCatching {
                val tabs = c.getAll("/api/v1/courses/$id/tabs")
                log("course $id tabs: ${tabs.joinToString { it.optString("id") + "=" + it.optString("label").take(12) + (if (it.optBoolean("hidden")) "(hidden)" else "") }}")
            }.onFailure { log("course $id tabs: ${it.javaClass.simpleName}") }
        }
        log("done")
    }

    private fun log(s: String) { Log.i(TAG, s) }

    private companion object { const val TAG = "KoreaProbe" }
}

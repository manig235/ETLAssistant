package kr.snu.etlassistant.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlService
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 디버그 전용: 활동 스트림만 봐도 새 과제·공지 변화를 잡을 수 있는지 본다(GET만). 로그에는 항목 종류·알림 분류·시각·과목/과제 ID,
 * 응답 키 이름만 남긴다(제목·본문·토큰 없음). 최근 30일에 만든 과제가 스트림에 보이는지도 센다.
 *
 *   adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.ActivityProbeReceiver
 *   adb logcat -s ActivityProbe
 *   adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.ActivityProbeReceiver --ez check true   (수동 확인 하나)
 */
class ActivityProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        // --ez check true: 수동 확인(KEY_MANUAL, 언제나 전체 조회)을 하나 넣는다. 로그는 앱 로그의 `[notify] light check: manual`.
        if (intent.getBooleanExtra("check", false)) return kr.snu.etlassistant.notify.NotifyScheduler.checkNow(app)
        val pending = goAsync()
        Thread {
            try { probe(app) } catch (e: Throwable) { log("error: ${e.javaClass.simpleName} ${e.message?.take(120)}") } finally { pending.finish() }
        }.start()
    }

    private fun probe(context: Context) {
        val token = EtlService.tokens(context).load() ?: return log("no token")
        val c = EtlClient(token)

        runCatching {
            val summary = c.getAll("/api/v1/users/self/activity_stream/summary")
            log("summary: ${summary.joinToString { "${it.optString("type")}/${it.optString("notification_category")} n=${it.optInt("count")} unread=${it.optInt("unread_count")}" }}")
        }.onFailure { log("summary: ${it.javaClass.simpleName} ${it.message?.take(80)}") }

        val stream = c.get("/api/v1/users/self/activity_stream?per_page=50") as org.json.JSONArray
        val items = (0 until stream.length()).map { stream.getJSONObject(it) }
        log("stream bytes~${stream.toString().length} items=${items.size}")
        items.firstOrNull()?.let { log("keys: ${it.keys().asSequence().sorted().joinToString()}") }
        for (it in items) {
            log("item ${it.optString("type")} cat=${it.optString("notification_category")} course=${it.optLong("course_id")} " +
                "assign=${assignmentRef(it)} created=${it.optString("created_at")} updated=${it.optString("updated_at")}")
        }

        // 최근 30일에 만든 과제 중 스트림에서 언급되는 것.
        val since = Instant.now().minus(30, ChronoUnit.DAYS)
        val courses = c.getAll("/api/v1/courses?enrollment_state=active&include[]=term&per_page=100")
            .filter { !it.optBoolean("access_restricted_by_date") }
        val streamText = items.joinToString(" ") { it.toString() }
        for (co in courses) {
            val cid = co.optLong("id")
            runCatching {
                val recent = c.getAll("/api/v1/courses/$cid/assignments?per_page=100")
                    .filter { a -> runCatching { Instant.parse(a.optString("created_at")).isAfter(since) }.getOrDefault(false) }
                if (recent.isEmpty()) return@runCatching
                val seen = recent.count { a -> streamText.contains("assignments/${a.optLong("id")}") || streamText.contains("\"assignment_id\":${a.optLong("id")}") }
                log("course $cid term=${co.optJSONObject("term")?.optString("name")} recent30d=${recent.size} inStream=$seen " +
                    "ids=${recent.map { "${it.optLong("id")}@${it.optString("created_at").take(10)}" }}")
            }.onFailure { log("course $cid: ${it.javaClass.simpleName}") }
        }
        log("done")
    }

    private fun assignmentRef(o: JSONObject): String {
        o.optJSONObject("assignment")?.let { return it.optLong("id").toString() }
        if (o.has("assignment_id")) return o.optLong("assignment_id").toString()
        val url = o.optString("html_url") + " " + o.optString("url")
        return Regex("assignments/(\\d+)").find(url)?.groupValues?.get(1) ?: "-"
    }

    private fun log(s: String) { Log.i(TAG, s) }

    private companion object { const val TAG = "ActivityProbe" }
}

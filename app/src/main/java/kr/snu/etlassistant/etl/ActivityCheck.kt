package kr.snu.etlassistant.etl

import org.json.JSONArray

/**
 * 15분 주기 확인의 가벼운 확인(2026-12-08). Canvas 학교(서울대·고려대)는 먼저 활동 스트림 첫 쪽만 받아 지문(항목 id·updated_at)을 보고,
 * 바뀌었거나 마지막 전체 확인이 1시간 넘었거나 가벼운 확인이 실패하면 전체 조회를 한다. Moodle 학교·가상 eTL은 예전처럼 1시간에 한 번.
 * 사용자가 누른 확인·알람 뒤 확인([manual])은 언제나 전체 조회. Android 확인 작업과 Windows 백엔드가 함께 쓴다(android.* 없음).
 */
object ActivityCheck {
    /** 새 과제는 Message("Due Date"), 공지는 Announcement, 성적은 Submission으로 온다(S908N 서울대 eTL 실측). getAll이 아니라 get(한 쪽만). */
    const val PATH = "/api/v1/users/self/activity_stream?per_page=10"
    const val FULL_INTERVAL_MILLIS = 60L * 60 * 1000

    enum class Reason(val label: String, val full: Boolean) {
        MANUAL("manual", true), STALE("stale", true), CHANGED("changed", true), FAILED("failed", true),
        UNCHANGED("unchanged", false),
        /** Moodle·가상 eTL: 가벼운 확인이 없어 1시간이 지나기 전에는 건너뛴다. */
        WAIT("wait", false),
    }

    /**
     * [canvas]: 가벼운 확인을 쓰는 학교인가. [current]: 이번 가벼운 확인의 지문(실패면 null, Canvas가 아니면 무시).
     * [stored]: 마지막으로 성공한 전체 확인 때 저장한 지문.
     */
    fun decide(manual: Boolean, canvas: Boolean, lastFullAt: Long, nowMs: Long, stored: String?, current: String?): Reason {
        val stale = nowMs - lastFullAt >= FULL_INTERVAL_MILLIS || nowMs < lastFullAt // 시계가 뒤로 가도 전체 확인
        return when {
            manual -> Reason.MANUAL
            !canvas -> if (stale) Reason.STALE else Reason.WAIT
            current == null -> Reason.FAILED
            stale -> Reason.STALE
            current != stored -> Reason.CHANGED
            else -> Reason.UNCHANGED
        }
    }

    /** 응답의 지문. 배열이 아니면 null(실패로 본다). */
    fun print(response: Any?): String? {
        val arr = response as? JSONArray ?: return null
        return (0 until arr.length()).joinToString(",") { i ->
            arr.optJSONObject(i)?.let { "${it.opt("id")}@${it.optString("updated_at")}" } ?: "?"
        }
    }

    /** 가벼운 확인 한 번. 어떤 오류든(토큰 거부 포함) null: 전체 조회가 다시 겪고 처리한다. */
    fun light(client: EtlClient): String? = runCatching { print(client.get(PATH)) }.getOrNull()
}

package kr.snu.etlassistant.chat

import android.content.Context
import java.time.LocalDate

/**
 * "이번 학기 시험 일정 정리하기"(2026-12-08, 사용자 결정): 첫 실행 안내 완료 화면과 홈에서 권하고, 누르면 새 대화에 [request]를 바로 보낸다.
 * 학기([key])마다 한 번: 실행하거나 닫으면 그 학기에는 다시 보이지 않고, 새 학기 과목이 보이면(학기 키가 바뀌면) 다시 보인다.
 * 기존 사용자는 저장된 기록이 없으니 업데이트 뒤 한 번 보인다. eTL 연결이 없거나 체험용 비서면 숨긴다.
 */
object SemesterSetup {
    const val TITLE = "이번 학기 시험 일정 정리하기"
    const val PRIVACY = "과목 공지·강의계획서 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"
    const val PRIVACY_NOTICES_ONLY = "과목 공지 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"

    enum class State { DONE, DISMISSED }

    /**
     * 학기 키: 받아 둔 과목의 학기([kr.snu.etlassistant.etl.EtlLogic.termRank], 연도×10+1학기 1·여름 2·2학기 3·겨울 4).
     * 모르면(가상 eTL, 학기 이름이 없는 학교, 아직 안 받음) 날짜로 어림한다: 3~8월은 1학기, 9~2월은 2학기(정규 학기와 같은 값).
     */
    fun key(term: Int?, today: LocalDate): Int = term ?: when (today.monthValue) {
        in 3..8 -> today.year * 10 + 1
        in 9..12 -> today.year * 10 + 3
        else -> (today.year - 1) * 10 + 3
    }

    fun visible(connected: Boolean, trial: Boolean, key: Int, decided: Map<Int, State>): Boolean =
        connected && !trial && key !in decided

    /**
     * 비서에게 보낼 요청(사용자 말풍선으로 보인다). 할 일의 순서·도구는 지침(AGENTS.md "학기 일정 정리")에 있다.
     * 강의계획서는 서울대만([snu]), [lms]는 "eTL"·"LearnUs" 같은 이름.
     */
    fun request(snu: Boolean, lms: String = "eTL"): String =
        "이번 학기 시험 일정 정리해줘. 이번 학기 과목마다 학기 전체 공지" + (if (snu) "와 강의계획서" else "") +
            "를 읽고 시험·퀴즈·발표·중요 마감 일정을 찾아 줘. 이미 내 일정이나 $lms 과제에 있는 건 빼고, " +
            "날짜가 확실한 것만 근거를 메모에 남겨서 한 번에 넣을 목록으로 보여 줘. 날짜가 불확실한 건 넣지 말고 답에 따로 적어 줘."
}

/** 학기 키별 기록(prefs `semester_setup`, `term_{키}` = done/dismissed). */
class SemesterSetupStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("semester_setup", Context.MODE_PRIVATE)

    fun decided(): Map<Int, SemesterSetup.State> = prefs.all.mapNotNull { (k, v) ->
        val key = k.removePrefix("term_").toIntOrNull() ?: return@mapNotNull null
        val s = SemesterSetup.State.entries.firstOrNull { it.name.equals(v as? String, ignoreCase = true) } ?: return@mapNotNull null
        key to s
    }.toMap()

    fun mark(key: Int, state: SemesterSetup.State) {
        prefs.edit().putString("term_$key", state.name.lowercase()).apply()
    }

    /** 지금 학기 키(받아 둔 학기, 없으면 날짜). */
    fun currentKey(context: Context, today: LocalDate = LocalDate.now(kr.snu.etlassistant.etl.EtlLogic.KST)): Int =
        SemesterSetup.key(runCatching { kr.snu.etlassistant.notify.SnapshotCache(context).term() }.getOrNull(), today)
}

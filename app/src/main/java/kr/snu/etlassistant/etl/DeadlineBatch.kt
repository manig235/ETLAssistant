package kr.snu.etlassistant.etl

import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyDeadlines
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * `my_deadline_add_batch`(2026-12-08, 학기 일정 정리)의 순수 판정: 항목 읽기·이미 있음 판정·고른 것만 고르기·확인 창 문구.
 * 항목 인자는 `my_deadline_add`와 같은 [DeadlineArgs.parseAdd]로 읽고, 틀린 항목은 그 항목만 오류(확인 창에서 고를 수 없음).
 */
object DeadlineBatch {
    const val NAME = "my_deadline_add_batch"
    const val MAX = 30

    /** 한 항목. [deadline]이 없으면 [error]. [duplicate]면 확인 창에서 처음에 해제돼 있다. */
    data class Row(val deadline: MyDeadline?, val error: String?, val duplicate: Boolean = false) {
        val selectable: Boolean get() = deadline != null
        val checked: Boolean get() = selectable && !duplicate
    }

    fun rows(items: List<JSONObject>, existing: List<MyDeadline>, now: Instant, nextId: () -> Long): List<Row> {
        val seen = existing.toMutableList()
        return items.mapIndexed { i, args ->
            try {
                val d = DeadlineArgs.parseAdd(args, existing.size + i, now, nextId())
                Row(d, null, seen.any { same(it, d) }).also { seen += d }
            } catch (e: EtlException) {
                Row(null, e.message ?: "형식이 맞지 않아요")
            }
        }
    }

    /**
     * 이미 있는 것으로 볼지: 같은 날(KST)에 같은 과목 시험이 있거나, 같은 제목이 있다(과목이 둘 다 적힌 시험이면 과목도 같아야).
     */
    fun same(a: MyDeadline, b: MyDeadline): Boolean {
        if (a.due.atZone(EtlLogic.KST).toLocalDate() != b.due.atZone(EtlLogic.KST).toLocalDate()) return false
        if (a.isExam && b.isExam && TimetableLogic.sameCourse(a.course, b.course)) return true
        val bothCourses = a.course.isNotBlank() && b.course.isNotBlank()
        return squash(a.title) == squash(b.title) && (!bothCourses || TimetableLogic.sameCourse(a.course, b.course))
    }

    private fun squash(s: String) = s.lowercase().replace(Regex("\\s+"), "")

    /** 사용자가 고른 번호 중 넣을 수 있는 항목만. */
    fun chosen(rows: List<Row>, selected: Set<Int>): List<MyDeadline> =
        rows.withIndex().filter { it.index in selected }.mapNotNull { it.value.deadline }

    fun title(rows: List<Row>): String = "비서가 일정 ${rows.count { it.selectable }}개를 넣으려 해요"

    /** 확인 창 한 줄(+근거·이미 있음). */
    fun rowText(index: Int, r: Row): String {
        val d = r.deadline ?: return "${index + 1}번 항목을 읽지 못했어요: ${r.error}"
        return buildString {
            append(if (d.isExam) MyDeadlines.line(d) else "[마감] " + MyDeadlines.line(d))
            d.memo.lineSequence().firstOrNull { it.isNotBlank() }?.let { append("\n근거: ").append(it.trim().take(80)) }
            if (r.duplicate) append("\n이미 있음")
        }
    }

    /** 알림 확인(화면 없음)에 보일 글: [허용]은 처음에 체크된 항목을 넣는다. */
    fun summary(rows: List<Row>): String = buildString {
        val on = rows.filter { it.checked }
        appendLine("허용하면 ${on.size}개를 내 일정에 넣어요.")
        on.forEach { appendLine("• " + MyDeadlines.line(it.deadline!!)) }
        val dup = rows.count { it.duplicate }
        val bad = rows.count { !it.selectable }
        if (dup + bad > 0) append(listOfNotNull(dup.takeIf { it > 0 }?.let { "이미 있는 ${it}개" }, bad.takeIf { it > 0 }?.let { "읽지 못한 ${it}개" })
            .joinToString(", ") + "는 빼요. 하나씩 고르려면 앱에서 확인하세요.")
    }.trim()

    /** 도구 결과: 넣은 수·뺀 수와 뺀 까닭(번호는 1부터). [added]는 넣은 항목 ID. */
    fun result(rows: List<Row>, added: Set<Long>): JSONObject {
        val skipped = JSONArray()
        rows.forEachIndexed { i, r ->
            val reason = when {
                r.deadline == null -> "형식 오류: ${r.error}"
                r.deadline.id in added -> return@forEachIndexed
                r.duplicate -> "이미 있음(사용자가 넣지 않음)"
                else -> "사용자가 빼기로 함"
            }
            skipped.put(JSONObject().put("index", i + 1).put("title", r.deadline?.title ?: JSONObject.NULL).put("reason", reason))
        }
        return JSONObject().put("ok", true).put("added_count", added.size).put("skipped_count", skipped.length()).put("skipped", skipped)
    }
}

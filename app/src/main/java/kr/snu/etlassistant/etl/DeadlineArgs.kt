package kr.snu.etlassistant.etl

import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyDeadlines
import kr.snu.etlassistant.notify.MyKind
import kr.snu.etlassistant.notify.MyRepeat
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/**
 * 내 마감 쓰기 도구의 인자 읽기([EtlTools]에서 옮김, Context 없이 시험). 틀린 인자는 [EtlException]으로 알린다.
 * [parseAdd]는 `my_deadline_add`와 `my_deadline_add_batch`의 항목이 같이 쓴다.
 */
internal object DeadlineArgs {
    fun str(args: JSONObject, key: String): String? = if (!args.has(key) || args.isNull(key)) null else args.optString(key)

    /** reminders(문자열 배열: "YYYY-MM-DD HH:MM" 또는 "HH:MM")와 remind_before_minutes(정수 배열)를 알림 시각으로. 둘 다 없으면 null. */
    fun reminderArgs(args: JSONObject, due: Instant): List<Instant>? {
        if (!args.has("reminders") && !args.has("remind_before_minutes")) return null
        val out = mutableListOf<Instant>()
        args.optJSONArray("reminders")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optString(i)
                out += MyDeadlines.parseReminder(s, due) ?: throw EtlException("알림 시각 \"$s\"을(를) 읽을 수 없습니다. \"YYYY-MM-DD HH:MM\" 또는 \"HH:MM\"으로 주세요")
            }
        }
        args.optJSONArray("remind_before_minutes")?.let { a ->
            for (i in 0 until a.length()) {
                val m = a.optLong(i)
                if (m <= 0 || m > 60L * 24 * 30) throw EtlException("remind_before_minutes는 1~43200 사이 분이어야 합니다")
                out += due.minusSeconds(m * 60)
            }
        }
        val list = MyDeadlines.normalizeReminders(out)
        MyDeadlines.validateReminders(list, due)?.let { throw EtlException(it) }
        return list
    }

    /** kind 인자. 없으면 [old]. */
    fun kindArg(args: JSONObject, old: MyKind): MyKind =
        str(args, "kind")?.let { MyKind.parse(it) ?: throw EtlException("kind는 deadline 또는 exam이어야 합니다") } ?: old

    /** 시험인데 반복을 달라고 하면 거절한다. */
    fun rejectExamRepeat(args: JSONObject) {
        val r = str(args, "repeat")?.trim()?.lowercase()
        if ((r != null && r != "" && r != "none") || args.has("weekdays")) throw EtlException("시험은 반복할 수 없습니다")
    }

    /** 시험 끝: "YYYY-MM-DD HH:MM" 또는 시작 날짜의 "HH:MM". 빈 문자열이면 null(지움). 인자가 없으면 [old]. */
    fun endArg(args: JSONObject, start: Instant, old: Instant?): Instant? {
        if (!args.has("end")) return old
        val t = str(args, "end")?.trim().orEmpty()
        if (t.isEmpty() || t == "none") return null
        return MyDeadlines.parseEnd(t, start) ?: throw EtlException("end는 \"YYYY-MM-DD HH:MM\" 또는 \"HH:MM\"이어야 합니다")
    }

    /** repeat·weekdays·until·count 인자를 반복 규칙으로. 모두 없으면 [old] 그대로. until과 count는 하나만 받는다(주면 다른 쪽은 지운다). */
    fun repeatArgs(args: JSONObject, old: MyRepeat?): MyRepeat? {
        if (!args.has("repeat") && !args.has("weekdays") && !args.has("until") && !args.has("count")) return old
        MyDeadlines.repeatEndConflict(args.has("until") && str(args, "until")?.trim().orEmpty().let { it.isNotEmpty() && it != "none" },
            args.has("count") && !args.isNull("count") && args.optInt("count", 0) != 0)?.let { throw EtlException(it) }
        val freqId = str(args, "repeat")?.trim()?.lowercase()
        val freq = when {
            freqId == "none" || freqId == "" -> return null
            freqId != null -> MyRepeat.Freq.parse(freqId) ?: throw EtlException("repeat는 none, daily, weekly, biweekly, monthly 중 하나여야 합니다")
            old != null -> old.freq
            args.has("weekdays") -> MyRepeat.Freq.WEEKLY
            else -> throw EtlException("until·count는 반복 마감에만 줄 수 있습니다. repeat도 주세요")
        }
        val weekdays = if (args.has("weekdays")) {
            val a = args.optJSONArray("weekdays") ?: throw EtlException("weekdays는 [\"mon\", \"wed\"] 같은 배열이어야 합니다")
            (0 until a.length()).map { i -> MyDeadlines.parseWeekday(a.optString(i)) ?: throw EtlException("요일 \"${a.optString(i)}\"을(를) 읽을 수 없습니다. mon~sun으로 주세요") }.toSet()
        } else old?.weekdays.orEmpty()
        val until = if (args.has("until")) str(args, "until")?.trim()?.takeIf { it.isNotEmpty() && it != "none" }?.let {
            try { LocalDate.parse(it) } catch (_: Exception) { throw EtlException("until은 YYYY-MM-DD 형식이어야 합니다") }
        } else if (args.has("count")) null else old?.until
        val count = if (args.has("count")) {
            val v = if (args.isNull("count")) 0 else args.opt("count").let { (it as? Number)?.toInt() ?: it.toString().trim().toIntOrNull() }
                ?: throw EtlException("count는 정수(총 회차 수)여야 합니다")
            if (v == 0) null else v.takeIf { it in 1..MyDeadlines.COUNT_MAX } ?: throw EtlException("count는 1~${MyDeadlines.COUNT_MAX} 사이여야 합니다")
        } else if (args.has("until")) null else old?.count
        val usesWeekdays = freq == MyRepeat.Freq.WEEKLY || freq == MyRepeat.Freq.BIWEEKLY
        return MyRepeat(freq, if (usesWeekdays) weekdays else emptySet(), until, count)
    }

    fun id(args: JSONObject, key: String): Long {
        val v = args.opt(key)
        val n = when (v) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }
        if (n == null || n <= 0) throw EtlException("$key 가 필요합니다(양의 정수)")
        return n
    }

    fun optId(args: JSONObject, key: String): Long? = if (!args.has(key) || args.isNull(key)) null else id(args, key)

    /** `my_deadline_add` 인자 → 저장할 항목(아직 저장 안 함). [count]는 지금 저장된 내 마감 수. */
    fun parseAdd(args: JSONObject, count: Int, now: Instant, id: Long): MyDeadline {
        val kind = kindArg(args, MyKind.DEADLINE)
        val exam = kind == MyKind.EXAM
        val title = str(args, "title").orEmpty().trim().ifEmpty { if (exam) "시험" else "" }
        val memo = str(args, "memo").orEmpty().trim()
        MyDeadlines.validate(title, memo, count)?.let { throw EtlException(it) }
        val due = MyDeadlines.parseDue(str(args, if (exam && args.has("start")) "start" else "due"), now)
            ?: throw EtlException(if (exam) "시험은 start(\"YYYY-MM-DD HH:MM\", KST)가 필요합니다" else "due는 \"YYYY-MM-DD HH:MM\"(KST) 형식이어야 합니다")
        if (exam) rejectExamRepeat(args)
        val reminders = reminderArgs(args, due) ?: if (exam) MyDeadlines.defaultExamReminders(due, now) else emptyList()
        val d = MyDeadline(id, title, due, memo, reminders = reminders, repeat = if (exam) null else repeatArgs(args, null),
            kind = kind, end = if (exam) endArg(args, due, null) else null,
            location = if (exam) str(args, "location").orEmpty().trim() else "",
            course = if (exam) str(args, "course").orEmpty().trim() else "",
            supplies = if (exam) MyDeadlines.normalizeSupplies(str(args, "supplies")) else "",
            sourceAnnouncementId = optId(args, "source_announcement_id"))
        MyDeadlines.validateRepeat(d)?.let { throw EtlException(it) }
        MyDeadlines.validateExam(d)?.let { throw EtlException(it) }
        return d
    }
}

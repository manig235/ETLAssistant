package kr.snu.etlassistant.etl

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 공지 글에서 날짜·시각 찾기(순수, `android.*` 없음: Windows 백엔드도 컴파일한다). 정해진 모양만 보고 지어내지 않는다.
 * "내 일정에 등록" 초안(notify/ScheduleDrafts)과 공지 요약([NoticeSummaries])이 함께 쓴다(2026-12-07 ScheduleDrafts에서 옮김).
 */
object NoticeDates {
    /** 공지 본문의 날짜(시각 없이도) 전부. 연도가 없으면 [posted]에 가장 가까운 해(같은 거리면 미래). 휴강·동영상 강의의 그날에 쓴다. */
    fun findDays(text: String?, posted: Instant): List<LocalDate> {
        val s = text.orEmpty()
        val postedDate = posted.atZone(EtlLogic.KST).toLocalDate()
        val out = linkedSetOf<LocalDate>()
        val used = mutableListOf<IntRange>()
        for (re in DATE_PATTERNS) {
            for (m in re.findAll(s)) {
                if (used.any { it.first <= m.range.last && m.range.first <= it.last }) continue
                // MM/DD·MM.DD 모양은 뒤에 요일이나 시각이 붙을 때만(점수·소수와 헷갈리지 않게).
                if (re === DATE_PATTERNS[2] && !Regex("^$WD\\s*(?:\\d|[(（]|오전|오후|수업|휴강|보강|강의|$)").containsMatchIn(s.substring(m.range.last + 1).take(12))) continue
                val date = dateOf(m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull() ?: continue, m.groupValues[3].toIntOrNull() ?: continue, postedDate) ?: continue
                used += m.range
                out += date
            }
        }
        return out.toList()
    }


    // ---- 날짜·시각 찾기 ---------------------------------------------------------

    private const val WD = "(?:\\s*\\(?\\s*[월화수목금토일](?:요일)?\\s*\\)?)?"
    private const val TIME = "(?:(오전|오후|AM|PM|am|pm)\\s*)?(\\d{1,2})(?::(\\d{2})|\\s*시(?:\\s*(\\d{1,2})\\s*분)?(?:\\s*(반))?)"
    private val DATE_PATTERNS = listOf(
        // 2026-11-28, 2026.11.28, 2026/11/28
        Regex("(\\d{4})\\s*[-./]\\s*(\\d{1,2})\\s*[-./]\\s*(\\d{1,2})\\.?"),
        // 2026년 11월 28일, 11월 28일
        Regex("(?:(\\d{4})\\s*년\\s*)?(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일"),
        // 11/28, 11.28.
        Regex("(?<![\\d.])()(\\d{1,2})\\s*[/.]\\s*(\\d{1,2})\\.?(?![\\d])"),
    )
    private val TIME_RE = Regex("^$WD\\s*,?\\s*$TIME(?:\\s*[~∼〜\\-–]\\s*$TIME)?")

    private fun hour(ampm: String, h: Int): Int? {
        val a = ampm.lowercase()
        return when {
            h !in 0..24 -> null
            a == "오후" || a == "pm" -> if (h < 12) h + 12 else h
            a == "오전" || a == "am" -> if (h == 12) 0 else h
            else -> h
        }?.takeIf { it in 0..23 }
    }

    private fun time(g: List<String>, base: Int): LocalTime? {
        val h = g.getOrNull(base + 1)?.toIntOrNull() ?: return null
        val m = g.getOrNull(base + 2)?.toIntOrNull() ?: g.getOrNull(base + 3)?.toIntOrNull() ?: if (g.getOrNull(base + 4) == "반") 30 else 0
        val hh = hour(g.getOrNull(base).orEmpty(), h) ?: return null
        return if (m in 0..59) LocalTime.of(hh, m) else null
    }

    /**
     * 본문에서 "날짜 + 시각"을 모두 찾는다(시각 없는 날짜는 세지 않는다). 연도가 없으면 [posted] 날짜(KST)에 가장 가까운 해(같은 거리면 미래).
     * 끝 시각("19:00~21:00")이 있으면 함께. 같은 시각은 하나로 센다.
     */
    fun findAll(text: String?, posted: Instant): List<Pair<Instant, Instant?>> {
        val s = text.orEmpty()
        val postedDate = posted.atZone(EtlLogic.KST).toLocalDate()
        val out = linkedMapOf<Instant, Instant?>()
        val used = mutableListOf<IntRange>()
        for (re in DATE_PATTERNS) {
            for (m in re.findAll(s)) {
                if (used.any { it.first <= m.range.last && m.range.first <= it.last }) continue
                val y = m.groupValues[1].toIntOrNull()
                val mo = m.groupValues[2].toIntOrNull() ?: continue
                val d = m.groupValues[3].toIntOrNull() ?: continue
                val date = dateOf(y, mo, d, postedDate) ?: continue
                val tm = TIME_RE.find(s.substring(m.range.last + 1)) ?: continue
                val g = tm.groupValues
                val start = time(g, 1) ?: continue
                val end = time(g, 6)
                used += m.range
                val st = LocalDateTime.of(date, start).atZone(EtlLogic.KST).toInstant()
                val en = end?.let { e -> LocalDateTime.of(date, e).atZone(EtlLogic.KST).toInstant().let { if (it.isAfter(st)) it else null } }
                if (st !in out || out[st] == null) out[st] = en
            }
        }
        return out.entries.map { it.key to it.value }
    }

    /** 정확히 하나일 때만. */
    fun single(text: String?, posted: Instant): Pair<Instant, Instant?>? = findAll(text, posted).singleOrNull()

    private fun dateOf(y: Int?, mo: Int, d: Int, posted: LocalDate): LocalDate? {
        if (mo !in 1..12 || d !in 1..31) return null
        if (y != null) return runCatching { LocalDate.of(y, mo, d) }.getOrNull()
        // 공지일에 가장 가까운 해(같은 거리면 미래). "10/23 공지의 10월 22일"은 내년이 아니라 어제다(지난 공지 채우기, 2026-12-03).
        return (posted.year - 1..posted.year + 1).mapNotNull { yy -> runCatching { LocalDate.of(yy, mo, d) }.getOrNull() }
            .minByOrNull { Math.abs(it.toEpochDay() - posted.toEpochDay()) * 2 + (if (it.isBefore(posted)) 1 else 0) }
    }
}

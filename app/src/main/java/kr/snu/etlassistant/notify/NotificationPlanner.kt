package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.NoticeSummaries
import kr.snu.etlassistant.etl.Queries
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [NotificationPlanner.plan]의 결과.
 * @property notices 띄울 알림들. 호출자는 **실제로 띄운 뒤** 각 [Notice.firedKeys]를 [NotifyState.fired]에 기록한다.
 * @property silentKeys 알림 없이 "본 것"으로만 기록할 키들(첫 실행의 기존 공지 등).
 * @property markBaselineDone true면 호출자가 [NotifyState.announcementBaselineDone]을 true로 바꾼다.
 */
data class Plan(
    val notices: List<Notice>,
    val silentKeys: List<String> = emptyList(),
    val markBaselineDone: Boolean = false,
)

/**
 * 알림 문구 공통 도구(패키지 내부용). eTL에서 온 문자열은 신뢰할 수 없는 입력이므로
 * 알림에 넣기 전에 반드시 [clean]/[cut]을 거친다.
 */
internal object NoticeText {
    const val TITLE_MAX = 80
    const val LINE_MAX = 140
    private const val COURSE_MAX = 30
    private const val NAME_MAX = 50
    /** 이 학교 LMS 주소(서울대 `https://myetl.snu.ac.kr/`). */
    val ETL_PREFIX: String get() = School.current.origin + "/"
    private const val WEEKDAYS = "월화수목금토일"

    /** 방향 제어·폭 없는 공백 등 화면을 속일 수 있는 문자(Cf 일부). 지운다. */
    private val INVISIBLE = setOf(0x200B, 0x200C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2060, 0x2066, 0x2067, 0x2068, 0x2069, 0xFEFF)

    /** 제어문자(개행 포함)와 각종 공백을 한 칸 공백으로 줄이고 앞뒤를 다듬는다. */
    fun clean(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        val sb = StringBuilder(s.length)
        var lastSpace = true
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in INVISIBLE) continue
            val type = Character.getType(cp)
            val space = Character.isISOControl(cp) || Character.isWhitespace(cp) || Character.isSpaceChar(cp) ||
                type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()
            if (space) {
                if (!lastSpace) sb.append(' ')
                lastSpace = true
            } else {
                sb.appendCodePoint(cp)
                lastSpace = false
            }
        }
        return sb.toString().trimEnd()
    }

    /** [max]자(말줄임표 포함)로 자른다. 서로게이트 쌍을 가운데서 자르지 않는다. */
    fun cut(s: String, max: Int): String {
        if (s.length <= max) return s
        var end = (max - 1).coerceAtLeast(0)
        if (end > 0 && Character.isHighSurrogate(s[end - 1])) end--
        return s.substring(0, end).trimEnd() + "…"
    }

    fun safe(s: String?, max: Int): String = cut(clean(s), max)

    fun course(a: String?): String = safe(a, COURSE_MAX)
    fun name(a: String?): String = safe(a, NAME_MAX)

    /** [ETL_PREFIX](서울대 https://myetl.snu.ac.kr/)로 시작하고 공백·제어문자가 없을 때만 통과. */
    fun safeUrl(url: String?): String? {
        val u = url?.trim() ?: return null
        if (!u.startsWith(ETL_PREFIX)) return null
        if (u.any { Character.isISOControl(it) || Character.isWhitespace(it) }) return null
        return u
    }

    /** 내 일정은 eTL로 보내지 않는다. eTL 과제 링크가 없거나 부적절하면 ID로 복원한다. */
    fun assignmentUrl(a: AssignmentItem): String? {
        if (a.courseId <= 0) return null
        return safeUrl(a.url) ?: if (a.assignmentId > 0 && School.current.moodle == null)
            "${ETL_PREFIX}courses/${a.courseId}/assignments/${a.assignmentId}"
        else School.current.courseUrl(a.courseId)
    }

    fun announcementUrl(a: AnnouncementItem): String = safeUrl(a.url) ?: when {
        a.courseId > 0 && a.id > 0 && School.current.moodle == null -> "${ETL_PREFIX}courses/${a.courseId}/discussion_topics/${a.id}"
        a.courseId > 0 -> School.current.courseUrl(a.courseId)
        else -> ETL_PREFIX
    }

    /** 한 강의의 묶음은 강의 화면으로, 여러 강의는 eTL 홈으로 연결한다. 내 일정만 있으면 앱을 연다. */
    fun collectionUrl(courseIds: List<Long>): String? {
        val etl = courseIds.filter { it > 0 }.distinct()
        return when (etl.size) {
            0 -> null
            1 -> School.current.courseUrl(etl.single())
            else -> ETL_PREFIX
        }
    }

    /** KST 고정 `11/23(월) 15:00`. */
    fun dateLabel(t: Instant?): String {
        if (t == null) return "마감일 없음"
        val d = ZonedDateTime.ofInstant(t, EtlLogic.KST)
        return "%02d/%02d(%s) %02d:%02d".format(d.monthValue, d.dayOfMonth, WEEKDAYS[d.dayOfWeek.value - 1], d.hour, d.minute)
    }

    /** 지정한 시간대 기준 `11/19(목)`. */
    fun dayLabel(t: Instant, zone: ZoneId): String {
        val d = ZonedDateTime.ofInstant(t, zone)
        return "%02d/%02d(%s)".format(d.monthValue, d.dayOfMonth, WEEKDAYS[d.dayOfWeek.value - 1])
    }

    /** `• 11/23(월) 15:00 · 강의 — 과제 (1일 2시간 남음)` + 오프라인이면 ` (오프라인)`. [prefix]는 `[오늘] ` 같은 머리말. */
    fun dueLine(a: AssignmentItem, now: Instant, prefix: String = ""): String {
        val rem = EtlLogic.remaining(a.due, now)
        return "• $prefix${dateLabel(a.due)} · ${course(a.courseName)} — ${name(a.name)} ($rem)" +
            if (a.online) "" else " (오프라인)"
    }

    fun annLine(a: AnnouncementItem): String = "• [${course(a.courseName)}] ${safe(a.title, NAME_MAX + 30)}"

    /** [lines]를 [max]줄까지 이어 붙이고, 넘치면 `외 N건`을 덧붙인다. */
    fun joinLimited(lines: List<String>, max: Int): String {
        if (lines.size <= max) return lines.joinToString("\n")
        return lines.take(max).joinToString("\n") + "\n외 ${lines.size - max}건"
    }
}

/**
 * 마감·공지 알림 계획(순수 함수).
 * [state]는 읽기만 한다(바꾸지 않는다).
 */
object NotificationPlanner {
    private const val DEADLINE_BIG_LINES = 6
    private const val ANN_BIG_LINES = 8
    private const val ANN_INDIVIDUAL_MAX = 3
    private const val ANN_BODY_MAX = 300

    fun plan(
        snapshot: Snapshot,
        state: NotifyState,
        now: Instant,
        settings: NotifySettings,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Plan {
        val local = ZonedDateTime.ofInstant(now, zone)
        val quiet = Quiet.isQuiet(local.hour * 60 + local.minute, settings)

        val notices = mutableListOf<Notice>()
        val silent = mutableListOf<String>()
        var baseline = false

        if (settings.deadlineAlerts) {
            val regular = if (!quiet) deadlineNotices(snapshot, state, now, settings) else emptyList()
            notices += regular + LastHourReminder.notices(snapshot, state, now, settings, quiet, regular)
        }

        if (settings.announcementAlerts) {
            if (!state.announcementBaselineDone) {
                // 첫 확인: 기존 공지는 알리지 않고 "본 것"으로만 기록한다(방해 금지와 무관).
                silent += snapshot.announcements.map { "ann:${it.id}" }.distinct()
                baseline = true
            } else if (!quiet) {
                notices += announcementNotices(snapshot, state)
            }
        }
        return Plan(notices, silent, baseline)
    }

    /**
     * 가상 eTL에서 사용자가 누른 "지금 확인"용(2026-12-02, 심사자가 누를 때마다 알림을 보게): 마감·공지 중복 방지 기록을 비우고
     * 공지 기준선을 잡은 것으로 해 이번 확인에서 다시 알리게 한다. [state]를 바꾼다. 가상 모드 기록은 끝낼 때 모두 지워진다.
     */
    fun forgetForReplay(state: NotifyState) {
        state.fired.keys.removeAll { it.startsWith("deadline-m:") || it.startsWith("deadline:") || it.startsWith("last-hour:") || it.startsWith("ann:") }
        state.announcementBaselineDone = true
    }

    // ---- 마감 ---------------------------------------------------------------

    private fun deadlineNotices(snapshot: Snapshot, state: NotifyState, now: Instant, settings: NotifySettings): List<Notice> {
        val windows = settings.deadlineWindowsMinutes.filter { it > 0 }.distinct().sorted()
        if (windows.isEmpty()) return emptyList()

        // 창 → (과제, 함께 기록할 키들)
        val groups = sortedMapOf<Int, MutableList<AssignmentItem>>()
        val keys = linkedMapOf<Int, LinkedHashSet<String>>()
        val seen = HashSet<Pair<Long, Long>>()
        for (a in snapshot.assignments) {
            val due = a.due ?: continue
            if (a.submitted || a.missing || !due.isAfter(now)) continue
            if (!seen.add(a.courseId to a.assignmentId)) continue
            val left = Duration.between(now, due)
            val w = windows.firstOrNull { left <= Duration.ofMinutes(it.toLong()) } ?: continue
            if (isFired(state, a, w)) continue
            groups.getOrPut(w) { mutableListOf() } += a
            val ks = keys.getOrPut(w) { linkedSetOf() }
            ks += key(a, w)
            windows.filter { it > w }.forEach { ks += key(a, it) } // 더 느슨한 창은 다시 알리지 않는다
        }

        return groups.map { (w, list) ->
            val items = list.sortedWith(compareBy<AssignmentItem>({ it.due }, { it.courseName }, { it.assignmentId }))
            val fired = keys.getValue(w).toList()
            if (items.size == 1) single(items[0], now, fired) else group(items, w, now, fired)
        }
    }

    /** 중복 방지 키(분 단위). 예전 시간 단위 키(`deadline:…:{시간}`)와 섞이지 않게 접두어를 바꿨다. */
    private fun key(a: AssignmentItem, w: Int) = "deadline-m:${a.courseId}:${a.assignmentId}:$w"

    /** 이미 알렸는가. 시간 단위로 떨어지는 창은 예전 키로 기록된 것도 인정한다(업데이트 직후 같은 알림이 다시 오지 않게). */
    private fun isFired(state: NotifyState, a: AssignmentItem, w: Int): Boolean =
        state.fired.containsKey(key(a, w)) ||
            (w % 60 == 0 && state.fired.containsKey("deadline:${a.courseId}:${a.assignmentId}:${w / 60}"))

    /**
     * 다음 마감 알림 시점(어떤 과제가 아직 알리지 않은 창에 들어가는 가장 이른 시각). 없으면 null.
     * 주기 확인만으로는 "1시간 전" 알림이 확인 간격만큼 늦을 수 있어서, 이 시각에 맞춰 한 번 더 확인하는 데 쓴다.
     * [state]는 이번 확인에서 띄운 키까지 기록된 상태를 넘긴다.
     */
    fun nextDeadlineCheckAt(snapshot: Snapshot, state: NotifyState, now: Instant, settings: NotifySettings): Instant? {
        if (!settings.deadlineAlerts) return null
        val windows = settings.deadlineWindowsMinutes.filter { it > 0 }.distinct()
        var best: Instant? = null
        for (a in snapshot.assignments) {
            val due = a.due ?: continue
            if (a.submitted || a.missing || !due.isAfter(now)) continue
            for (w in windows) {
                if (isFired(state, a, w)) continue
                val t = due.minus(Duration.ofMinutes(w.toLong()))
                if (t.isAfter(now) && (best == null || t.isBefore(best))) best = t
            }
        }
        return listOfNotNull(best, LastHourReminder.nextAt(snapshot, state, now, settings)).minOrNull()
    }

    private fun single(a: AssignmentItem, now: Instant, fired: List<String>): Notice {
        val title = NoticeText.cut("마감 임박 · " + NoticeText.clean(a.courseName), NoticeText.TITLE_MAX)
        val text = NoticeText.cut(
            "${NoticeText.name(a.name)} · ${NoticeText.dateLabel(a.due)} (${EtlLogic.remaining(a.due, now)})" +
                if (a.online) "" else " (오프라인)",
            NoticeText.LINE_MAX,
        )
        return Notice(
            channel = Channel.DEADLINE,
            title = title,
            text = text,
            bigText = NoticeText.dueLine(a, now),
            url = NoticeText.assignmentUrl(a),
            tag = "deadline:${a.courseId}:${a.assignmentId}",
            firedKeys = fired,
            agenda = a.courseId == MyDeadlines.COURSE_ID,
            mineItemId = a.assignmentId.takeIf { a.courseId == MyDeadlines.COURSE_ID },
            hide = a.takeIf { it.courseId > 0 }?.let { HiddenAssignmentStore.of(it, 0L) },
        )
    }

    private fun group(items: List<AssignmentItem>, w: Int, now: Instant, fired: List<String>): Notice {
        val first = items[0]
        val head = "${NoticeText.course(first.courseName)} — ${NoticeText.name(first.name)} (${EtlLogic.remaining(first.due, now)})"
        val text = NoticeText.cut(head + " 외 ${items.size - 1}건", NoticeText.LINE_MAX)
        return Notice(
            channel = Channel.DEADLINE,
            title = NoticeText.cut("마감 임박 ${items.size}건 · ${windowLabel(w)} 이내", NoticeText.TITLE_MAX),
            text = text,
            bigText = NoticeText.joinLimited(items.map { NoticeText.dueLine(it, now) }, DEADLINE_BIG_LINES),
            url = NoticeText.collectionUrl(items.map { it.courseId }),
            tag = "deadline:wm$w",
            firedKeys = fired,
            // 내 마감만 묶였으면 내 일정을 연다(eTL 과제가 섞이면 eTL).
            agenda = items.all { it.courseId == MyDeadlines.COURSE_ID },
        )
    }

    private fun windowLabel(w: Int) = NotifySettings.windowLabel(w)

    // ---- 공지 ---------------------------------------------------------------

    /** 아직 알리지 않은 공지(최신순). */
    private fun freshAnnouncements(snapshot: Snapshot, state: NotifyState): List<AnnouncementItem> = snapshot.announcements
        .filter { !state.fired.containsKey("ann:${it.id}") }
        .distinctBy { it.id }
        .sortedWith(compareByDescending<AnnouncementItem> { it.postedAt }.thenByDescending { it.id })

    /**
     * 이번 확인에서 공지 하나씩 알림(묶음 아님)으로 나갈 일정 공지(2026-12-07, AI 요약 대상). [plan]과 같은 조건:
     * 공지 알림 켬, 기준선 잡음, 방해 금지 아님, 새 공지가 [ANN_INDIVIDUAL_MAX]개 이하(묶음 알림은 제목만 보여 요약을 쓰지 않는다).
     * [snapshot]은 과목별 알림을 끈 과목을 뺀 것을 넘긴다.
     */
    fun announcementsToSummarize(snapshot: Snapshot, state: NotifyState, now: Instant, settings: NotifySettings, zone: ZoneId = ZoneId.systemDefault()): List<AnnouncementItem> {
        val local = ZonedDateTime.ofInstant(now, zone)
        if (!settings.announcementAlerts || !state.announcementBaselineDone || Quiet.isQuiet(local.hour * 60 + local.minute, settings)) return emptyList()
        val fresh = freshAnnouncements(snapshot, state)
        if (fresh.size > ANN_INDIVIDUAL_MAX) return emptyList()
        return fresh.filter { Queries.announcementCategory(it.title, it.text) != null }
    }

    private fun announcementNotices(snapshot: Snapshot, state: NotifyState): List<Notice> {
        val fresh = freshAnnouncements(snapshot, state)
        if (fresh.isEmpty()) return emptyList()

        if (fresh.size <= ANN_INDIVIDUAL_MAX) {
            return fresh.map { a ->
                // 일정 공지(시험·과제·동영상 강의·보강·휴강)는 본문 대신 "일시: …/장소: …" 요약 줄(2026-12-07): 비서가 요약했으면 그것,
                // 아니면 기기 안 추출. 아무것도 못 뽑았으면 예전처럼 본문 앞부분(누르면 eTL 원문이 열린다).
                val summary = (a.summary ?: NoticeSummaries.local(a.title, a.text, a.postedAt))?.let(NoticeSummaries::lines).orEmpty()
                val big = if (summary.isNotEmpty()) summary.joinToString("\n") else {
                    val body = NoticeText.clean(a.text)
                    // 시험 공지면 준비물·지참 줄(최대 2줄, 60자)을 본문 앞에 붙인다(키워드 줄만, 날짜는 뽑지 않는다).
                    val supplies = if (Queries.isExamAnnouncement(a.title, a.text)) Queries.suppliesLines(a.text).map { NoticeText.clean(it) }.filter { it.isNotEmpty() } else emptyList()
                    listOfNotNull(
                        supplies.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "준비물·지참: "),
                        body.takeIf { it.isNotEmpty() }?.let { NoticeText.cut(it, ANN_BODY_MAX) },
                    ).joinToString("\n\n").ifEmpty { null }
                }
                Notice(
                    channel = Channel.ANNOUNCEMENT,
                    // 보강·휴강 공지는 따로 표시한다(ttokttok-pet watch.js announcementBadge).
                    title = NoticeText.cut(NoticeText.clean(a.courseName) + " · " + Queries.announcementBadge(a.title, a.text), NoticeText.TITLE_MAX),
                    text = NoticeText.safe(a.title, NoticeText.LINE_MAX),
                    bigText = big,
                    url = NoticeText.announcementUrl(a),
                    tag = "ann:${a.id}",
                    firedKeys = listOf("ann:${a.id}"),
                ).withExamAction(listOf(a)).withScoreStatsAction(listOf(a), snapshot)
            }
        }
        val lines = fresh.map { a ->
            val badge = Queries.announcementBadge(a.title, a.text)
            if (badge == "새 공지") NoticeText.annLine(a) else NoticeText.annLine(a).replaceFirst("• ", "• ($badge) ")
        }
        return listOf(
            Notice(
                channel = Channel.ANNOUNCEMENT,
                title = "새 공지 ${fresh.size}건",
                text = NoticeText.cut(lines[0].removePrefix("• ") + " 외 ${fresh.size - 1}건", NoticeText.LINE_MAX),
                bigText = NoticeText.joinLimited(lines, ANN_BIG_LINES),
                url = NoticeText.collectionUrl(fresh.map { it.courseId }) ?: NoticeText.ETL_PREFIX,
                tag = "ann:summary",
                firedKeys = fresh.map { "ann:${it.id}" },
            ).withExamAction(fresh).withScoreStatsAction(fresh, snapshot),
        )
    }

    /**
     * 시험 공지가 있으면 "일정 정리 부탁" 버튼을 단다. 누르면 채팅 입력창에 정리 요청이 채워진다(보내지 않음, 날짜는 앱이 뽑지 않고 비서가 공지를 읽는다).
     */
    private fun Notice.withExamAction(items: List<AnnouncementItem>): Notice =
        // 시험·과제 공지면 버튼 하나 "내 일정에 등록"(초안을 채운 추가 창, AI 없음). 비서에게 맡기기는 그 창의 링크로 한다
        // (2026-11-24 사용자 결정: 예전 "일정 정리 부탁" 버튼을 합침). 묶음이면 첫 시험·과제 공지로.
        ScheduleDrafts.firstOf(items)?.let { copy(draft = it.toJson()) } ?: this

    /**
     * 점수 분포가 실린 성적 공지면 "통계 저장" 버튼(2026-11-28). 누르면 채팅 입력창에 요청만 채운다(보내지 않음, 공지 내용은 이때만 비서로).
     * 일정 등록 버튼이 이미 있으면 달지 않는다(버튼 수 제한). 묶음이면 첫 성적 공지로.
     */
    private fun Notice.withScoreStatsAction(items: List<AnnouncementItem>, snapshot: Snapshot): Notice {
        // 기기 안에서 깔끔하게 읽힌 통계는 확인 작업이 이미 저장했다([ScoreStatsAuto]): 본문 앞에 한 줄씩 붙인다.
        // 성적 파일(xlsx·csv)에서 읽은 항목도 같은 줄로 붙인다(파일에서 내 행을 찾았으면 정확한 등수).
        val saved = ScoreStatsAuto.lines(items.flatMap { ScoreStatsAuto.entries(it, snapshot.assignments, snapshot.takenAt.toEpochMilli()) + it.fileStats })
        val withLines = if (saved.isEmpty()) this else copy(bigText = (saved + listOfNotNull(bigText ?: text.takeIf { items.size > 1 })).joinToString("\n"))
        if (withLines.draft != null || withLines.prefill != null) return withLines
        val a = items.firstOrNull { (it.scoreStats || Queries.isScoreStatsAnnouncement(it.title, it.text)) && it.parsedStats?.confident != true } ?: return withLines
        return withLines.copy(prefill = scoreStatsPrefill(a), prefillAction = SCORE_STATS_ACTION)
    }

    const val SCORE_STATS_ACTION = "통계 저장"

    /** `{과목} ‘{제목}’ 공지(그림 포함) 보고 점수 분포(평균·사분위 등) 성적 통계에 저장해줘 (공지 ID N)`. */
    fun scoreStatsPrefill(a: AnnouncementItem): String =
        "${NoticeText.course(a.courseName)} ‘${NoticeText.safe(a.title, 60)}’ 공지(그림 포함) 보고 점수 분포(평균·사분위 등) 성적 통계에 저장해줘 (공지 ID ${a.id})"

    /** `{과목} ‘{제목}’ 공지 보고 과제 마감(날짜·시간·제출 방법) 내 일정에 넣어줘`. */
    fun assignmentPrefill(items: List<AnnouncementItem>): String {
        val named = items.take(2).joinToString(", ") { "${NoticeText.course(it.courseName)} ‘${NoticeText.safe(it.title, 60)}’" }
        val more = if (items.size > 2) " 외 ${items.size - 2}개" else ""
        return "$named$more 공지 보고 과제 마감(날짜·시간·제출 방법) 내 일정에 넣어줘"
    }

    const val EXAM_ACTION = "일정 정리 부탁"

    /** `{과목} ‘{제목}’ 공지 보고 시험 일정(날짜·시간·장소) 내 일정에 넣어줘`. 공지가 여럿이면 두 개까지 적고 나머지는 "외 N개". */
    fun examPrefill(exams: List<AnnouncementItem>): String {
        val named = exams.take(2).joinToString(", ") { "${NoticeText.course(it.courseName)} ‘${NoticeText.safe(it.title, 60)}’" }
        val more = if (exams.size > 2) " 외 ${exams.size - 2}개" else ""
        return "$named$more 공지 보고 시험 일정(날짜·시간·장소·준비물) 내 일정에 넣어줘"
    }
}

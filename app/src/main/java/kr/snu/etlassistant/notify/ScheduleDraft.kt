package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.etl.Queries.AnnCategory
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/**
 * 공지에서 "내 일정에 등록"/"시간표에 반영"(2026-11-24, 사용자 요청). 시험·과제·동영상 강의 공지는 내 마감 추가 창을,
 * 보강·휴강 공지는 시간표의 보강·휴강 추가 창을 미리 채워 연다. AI 없이 키워드와 정해진 날짜 모양만 본다.
 * 날짜(+시각)가 **정확히 하나**만 잡힐 때만 미리 넣고(사용자가 확인), 아니면 비운다(지어내지 않음).
 * 저장은 사용자가 창에서 직접 누를 때만 한다. 같은 공지로 이미 넣었으면 [MyDeadline.sourceAnnouncementId]·
 * [kr.snu.etlassistant.etl.TimetableLogic.Change.sourceAnnouncementId]로 알아본다.
 * 창의 "✨ 비서가 공지 읽고 채우기"를 누르면 [prefill]을 채팅 입력창에 채운다(공지 내용은 이때만 비서로 간다).
 */
data class ScheduleDraft(
    val announcementId: Long,
    val kind: MyKind,
    val title: String,
    val course: String,
    val memo: String,
    val supplies: String = "",
    /** 공지에서 찾은 시작(시험·보강)·마감(과제·동영상) 시각. 하나만 확실할 때만. */
    val start: Instant? = null,
    /** 공지에서 찾은 끝 시각(시험·보강, "19:00~21:00"). */
    val end: Instant? = null,
    /** "✨ 비서가 공지 읽고 채우기"를 누르면 채팅 입력창에 채울 요청(공지 ID 포함, 보내지는 않는다). */
    val prefill: String = "",
    val category: AnnCategory = if (kind == MyKind.EXAM) AnnCategory.EXAM else AnnCategory.ASSIGNMENT,
    /** 휴강·보강·동영상 강의(대면 수업 대체)·시험의 그날(시각 없이도). 하나만 확실할 때만. */
    val day: LocalDate? = null,
    /** 동영상 강의 공지에 "대면 수업 없음/대체" 단서가 있어 그날을 휴강으로 표시할 수 있는가. */
    val replacesClass: Boolean = false,
) {
    val foundDate: Boolean get() = start != null || (category.timetable && day != null)
    val timetable: Boolean get() = category.timetable
    val actionLabel: String get() = if (timetable) ScheduleDrafts.TIMETABLE_ACTION else ScheduleDrafts.ACTION

    fun toJson(): String = JSONObject().put("ann", announcementId).put("kind", kind.id).put("title", title).put("course", course).put("memo", memo)
        .put("supplies", supplies).put("start", start?.toEpochMilli() ?: JSONObject.NULL).put("end", end?.toEpochMilli() ?: JSONObject.NULL)
        .put("prefill", prefill).put("cat", category.name).put("day", day?.toString() ?: JSONObject.NULL).put("replaces", replacesClass).toString()

    companion object {
        fun fromJson(s: String?): ScheduleDraft? = try {
            val o = JSONObject(s ?: return null)
            val kind = MyKind.parse(o.optString("kind")) ?: MyKind.DEADLINE
            ScheduleDraft(
                o.optLong("ann"), kind,
                o.optString("title").take(MyDeadlines.TITLE_MAX), o.optString("course").take(MyDeadlines.COURSE_MAX), o.optString("memo").take(MyDeadlines.MEMO_MAX),
                o.optString("supplies").take(MyDeadlines.SUPPLIES_MAX),
                if (o.isNull("start")) null else Instant.ofEpochMilli(o.optLong("start")),
                if (o.isNull("end")) null else Instant.ofEpochMilli(o.optLong("end")),
                o.optString("prefill").take(500),
                runCatching { AnnCategory.valueOf(o.optString("cat")) }.getOrElse { if (kind == MyKind.EXAM) AnnCategory.EXAM else AnnCategory.ASSIGNMENT },
                if (!o.has("day") || o.isNull("day")) null else runCatching { LocalDate.parse(o.optString("day")) }.getOrNull(),
                o.optBoolean("replaces", false),
            )
        } catch (_: Exception) {
            null
        }
    }
}

object ScheduleDrafts {
    const val ACTION = "내 일정에 등록"
    const val TIMETABLE_ACTION = "시간표에 반영"
    val ASSIGNMENT_HINT: String get() = kr.snu.etlassistant.etl.School.current.lms("eTL 과제로 안 올라온 마감이면 등록해 두세요.")
    const val FOUND_HINT = "공지에서 찾은 날짜예요. 맞는지 확인해 주세요."
    const val NOT_FOUND_HINT = "공지에서 날짜를 하나로 정하지 못했어요. 날짜와 시각을 직접 골라 주세요."
    const val ASK_HINT = "공지에서 날짜를 찾지 못했어요. 비서가 공지를 읽고 채워 드릴까요?"
    const val ASK_LINK = "✨ 비서가 공지 읽고 채우기"

    /** 시험 공지면 시험, 과제·동영상 공지면 마감, 그 밖(보강·휴강 포함)은 null. */
    fun kindOf(title: String?, text: String?): MyKind? = when (Queries.announcementCategory(title, text)) {
        AnnCategory.EXAM -> MyKind.EXAM
        AnnCategory.ASSIGNMENT, AnnCategory.VIDEO -> MyKind.DEADLINE
        else -> null
    }

    /** 공지 하나로 만든 초안. 시험·과제·동영상 강의·보강·휴강 공지가 아니면 null. */
    fun fromAnnouncement(a: AnnouncementItem): ScheduleDraft? {
        val cat = Queries.announcementCategory(a.title, a.text) ?: return null
        val kind = if (cat == AnnCategory.EXAM) MyKind.EXAM else MyKind.DEADLINE
        val course = kr.snu.etlassistant.etl.TimetableLogic.shortName(a.courseName).take(MyDeadlines.COURSE_MAX)
        val found = single(a.text, a.postedAt) ?: single(a.title, a.postedAt)
        val days = (findDays(a.title, a.postedAt) + findDays(a.text, a.postedAt)).distinct()
        val link = NoticeText.announcementUrl(a)
        val cleaned = cleanTitle(a.title, a.courseName, course)
        val title = when (cat) {
            AnnCategory.VIDEO -> "[동영상] " + listOf(course, cleaned).filter { it.isNotEmpty() }.joinToString(" ")
            AnnCategory.EXAM -> cleaned.ifEmpty { "시험" }
            AnnCategory.ASSIGNMENT -> cleaned.ifEmpty { "과제" }
            AnnCategory.MAKEUP, AnnCategory.CANCEL -> cleaned
        }.take(MyDeadlines.TITLE_MAX)
        val day = when (cat) {
            // 시험: 시각 없이 날짜만 있어도("10월 22일(수) 수업 시간") 그날을 남긴다(등록할 공지의 보일 기간·중복 판정, 2026-12-03).
            AnnCategory.MAKEUP, AnnCategory.EXAM -> found?.first?.atZone(EtlLogic.KST)?.toLocalDate() ?: days.singleOrNull()
            AnnCategory.CANCEL -> days.singleOrNull()
            // 동영상: 대면 수업 날짜. 날짜가 하나면 그날, 둘이고 하나가 시청 기한이면 다른 날(앞 날).
            AnnCategory.VIDEO -> days.singleOrNull() ?: days.takeIf { it.size == 2 && found != null }?.firstOrNull { it != found!!.first.atZone(EtlLogic.KST).toLocalDate() }
            else -> null
        }
        return ScheduleDraft(
            announcementId = a.id,
            kind = kind,
            title = title,
            course = course,
            memo = when (cat) {
                AnnCategory.ASSIGNMENT, AnnCategory.VIDEO -> (if (course.isNotEmpty()) "$course · " else "") + "공지: $link"
                AnnCategory.MAKEUP, AnnCategory.CANCEL -> "공지: $link"
                else -> "공지: $link"
            }.take(MyDeadlines.MEMO_MAX),
            supplies = if (cat == AnnCategory.EXAM) MyDeadlines.normalizeSupplies(Queries.suppliesLines(a.text).joinToString(", ")) else "",
            start = found?.first?.takeIf { cat != AnnCategory.CANCEL },
            end = found?.second.takeIf { cat == AnnCategory.EXAM || cat == AnnCategory.MAKEUP },
            prefill = prefill(a, cat),
            category = cat,
            day = day,
            replacesClass = cat == AnnCategory.VIDEO && Queries.replacesClass(a.text) && day != null,
        )
    }

    /** 비서에게 맡길 요청: 공지 ID를 붙여 비서가 my_deadline_add·timetable_change_add의 source_announcement_id로 남기게 한다. */
    fun prefill(a: AnnouncementItem, cat: AnnCategory): String {
        val named = "${NoticeText.course(a.courseName)} ‘${NoticeText.safe(a.title, 60)}’ 공지 보고 "
        val ask = when (cat) {
            AnnCategory.EXAM -> return NotificationPlanner.examPrefill(listOf(a)) + " (공지 ID ${a.id})"
            AnnCategory.ASSIGNMENT -> return NotificationPlanner.assignmentPrefill(listOf(a)) + " (공지 ID ${a.id})"
            AnnCategory.VIDEO -> "동영상 강의 시청 기한을 내 일정에 넣고, 대면 수업이 없으면 시간표에 휴강으로 표시해줘"
            AnnCategory.MAKEUP -> "보강을 시간표에 넣어줘"
            AnnCategory.CANCEL -> "휴강을 시간표에 넣어줘"
        }
        return "$named$ask (공지 ID ${a.id})"
    }

    private val PREFIX = Regex("^\\s*(?:[\\[(【][^\\])】]{0,30}[\\])】]\\s*)+")
    private val NOTICE_WORD = Regex("^\\s*(?:공지|안내|알림|필독|중요)\\s*[:：-]?\\s*")

    /** 공지 제목 정리: 앞의 `[과목명]`·`(공지)` 같은 괄호 머리말, "공지:" 머리말, 앞의 과목명을 뗀다. */
    fun cleanTitle(title: String, courseName: String, shortCourse: String): String {
        var t = NoticeText.clean(title)
        repeat(3) {
            t = t.replace(PREFIX, "").replace(NOTICE_WORD, "")
            for (c in listOf(NoticeText.clean(courseName), shortCourse).filter { it.length >= 2 }) {
                if (t.startsWith(c)) t = t.removePrefix(c).trimStart(' ', '-', ':', '·', '|')
            }
        }
        return t.trim()
    }

    fun findDays(text: String?, posted: Instant): List<LocalDate> = kr.snu.etlassistant.etl.NoticeDates.findDays(text, posted)
    fun findAll(text: String?, posted: Instant): List<Pair<Instant, Instant?>> = kr.snu.etlassistant.etl.NoticeDates.findAll(text, posted)
    fun single(text: String?, posted: Instant): Pair<Instant, Instant?>? = kr.snu.etlassistant.etl.NoticeDates.single(text, posted)

    /** 여러 공지 중 첫 시험·과제 공지의 초안(묶음 알림용). */
    fun firstOf(items: List<AnnouncementItem>): ScheduleDraft? = items.firstNotNullOfOrNull { fromAnnouncement(it) }
}

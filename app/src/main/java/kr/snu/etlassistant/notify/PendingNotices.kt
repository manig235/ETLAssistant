package kr.snu.etlassistant.notify

import android.content.Context
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.TimetableLogic
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/**
 * 아직 넣지 않은 시험·과제·동영상 강의·보강·휴강 공지(2026-11-24, 사용자 요청). 알림 확인 때 받은 공지 중 그런 공지만 작게 남겨 두고(최대 100개),
 * 채팅·홈의 칩 "등록할 공지 N개"로 보여 준다. 화면을 열 때 네트워크 요청은 하지 않는다.
 * 앱을 깔기 전·eTL을 잇기 전에 올라온 시험 공지는 eTL을 이은 뒤 첫 확인에서 한 번 120일 치를 받아 채운다([PendingNoticeStore.backfill], 2026-12-03).
 */
data class PendingNotice(
    val id: Long,
    val courseId: Long,
    val courseName: String,
    val title: String,
    val postedAt: Long,
    val kind: MyKind,
    /** [ScheduleDraft.toJson]. */
    val draft: String,
    /** "일정 정리 부탁"으로 입력창에 채울 문구. */
    val prefill: String,
)

object PendingNoticesLogic {
    const val MAX = 100
    val KEEP: Duration = Duration.ofDays(14)
    /** 날짜를 못 찾은 시험 공지를 보이는 기간. */
    val EXAM_UNDATED_KEEP: Duration = Duration.ofDays(30)
    /** 지난 시험 공지를 처음 한 번 채울 때 거슬러 보는 날 수. */
    const val BACKFILL_DAYS = 120

    /**
     * 공지 목록에서 시험·과제·동영상 강의·보강·휴강 공지를 골라 저장 목록에 더한다(같은 ID는 새 값으로, [live]가 아닌 것은 버림, 최신순 [MAX]개).
     * [examOnly]: 지난 공지 채우기 — 시험 공지만 더한다.
     */
    fun add(list: List<PendingNotice>, anns: List<AnnouncementItem>, now: Instant, examOnly: Boolean = false): List<PendingNotice> {
        val fresh = anns.mapNotNull { a ->
            val d = ScheduleDrafts.fromAnnouncement(a)?.takeIf { !examOnly || it.kind == MyKind.EXAM } ?: return@mapNotNull null
            PendingNotice(a.id, a.courseId, a.courseName, a.title, a.postedAt.toEpochMilli(), d.kind, d.toJson(), d.prefill)
        }
        val ids = fresh.map { it.id }.toSet()
        return (fresh + list.filter { it.id !in ids }).filter { live(it, now) }.sortedByDescending { it.postedAt }.take(MAX)
    }

    /** 시험이 끝나는 때: 끝 시각, 없으면 시작 시각, 날짜만 찾았으면 그날(KST)이 끝날 때. 날짜를 못 찾았으면 null. */
    fun examOver(d: ScheduleDraft?): Instant? =
        d?.end ?: d?.start ?: d?.day?.plusDays(1)?.atStartOfDay(EtlLogic.KST)?.toInstant()

    /**
     * 아직 보일 수 있는가. 시험 공지는 날짜를 찾았으면 공지가 오래됐어도 시험이 끝나기 전까지([examOver]),
     * 못 찾았으면 공지 30일. 그 밖(과제·동영상 강의·보강·휴강)은 공지 14일.
     */
    fun live(p: PendingNotice, now: Instant): Boolean {
        if (p.kind != MyKind.EXAM) return p.postedAt >= now.minus(KEEP).toEpochMilli()
        val over = examOver(ScheduleDraft.fromJson(p.draft)) ?: return p.postedAt >= now.minus(EXAM_UNDATED_KEEP).toEpochMilli()
        return over.isAfter(now)
    }

    /**
     * 같은 과목·같은 날(KST)의 시험을 내 일정에 이미 넣었는가(공지에서 넣지 않았어도). 과목은 시험의 과목 칸(비면 제목)을
     * 공지 과목명과 [TimetableLogic.sameCourse]로 맞춘다(내 마감에는 과목 ID가 없다).
     */
    fun examTaken(p: PendingNotice, mine: List<MyDeadline>): Boolean {
        if (p.kind != MyKind.EXAM) return false
        val d = ScheduleDraft.fromJson(p.draft) ?: return false
        val date = d.start?.atZone(EtlLogic.KST)?.toLocalDate() ?: d.day ?: return false
        return mine.any { m ->
            m.isExam && m.due.atZone(EtlLogic.KST).toLocalDate() == date && TimetableLogic.sameCourse(m.course.ifBlank { m.title }, p.courseName)
        }
    }

    /**
     * 보여 줄 공지: [live], 같은 공지로 넣은 내 마감·시간표 보강·휴강이 없고([registered]), 같은 날 같은 과목 시험을 넣지 않았고([examTaken]),
     * 무시하지 않았고, 숨긴 과목·알림 끈 과목이 아닌 것. 최신순.
     */
    fun targets(
        list: List<PendingNotice>, registered: Set<Long>, ignored: Set<Long>, excludedCourse: (Long) -> Boolean, now: Instant,
        mine: List<MyDeadline> = emptyList(),
    ): List<PendingNotice> =
        list.filter { live(it, now) && it.id !in registered && it.id !in ignored && !excludedCourse(it.courseId) && !examTaken(it, mine) }
            .sortedByDescending { it.postedAt }

    fun toJson(list: List<PendingNotice>): String = JSONArray().also { a ->
        list.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("cid", p.courseId).put("course", p.courseName).put("title", p.title).put("at", p.postedAt)
                .put("kind", p.kind.id).put("draft", p.draft).put("prefill", p.prefill))
        }
    }.toString()

    fun fromJson(s: String?): List<PendingNotice> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            PendingNotice(o.optLong("id"), o.optLong("cid"), o.optString("course"), o.optString("title"), o.optLong("at"),
                MyKind.parse(o.optString("kind")) ?: MyKind.DEADLINE, o.optString("draft"), o.optString("prefill"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun ids(s: String?): Set<Long> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.optLong(it) }.toSet()
    } catch (_: Exception) {
        emptySet()
    }
}

class PendingNoticeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pending_notices", Context.MODE_PRIVATE)

    @Synchronized fun load(): List<PendingNotice> = PendingNoticesLogic.fromJson(prefs.getString("items", null))

    @Synchronized fun record(anns: List<AnnouncementItem>, now: Instant) {
        if (anns.isEmpty()) return
        prefs.edit().putString("items", PendingNoticesLogic.toJson(PendingNoticesLogic.add(load(), anns, now))).apply()
    }

    /** 지난 시험 공지를 채웠는가. eTL 연결 해제([clearEtl])·가상 eTL 끝내기(`DemoWipe`, 저장소 통째로)가 지운다. */
    fun backfilled(): Boolean = prefs.getBoolean("backfilled", false)

    /** 지난 시험 공지 채우기(시험 공지만 더하고 채움 표시). 알림·공지 기준선·중복 방지 기록은 건드리지 않는다. */
    @Synchronized fun backfill(anns: List<AnnouncementItem>, now: Instant) {
        prefs.edit().putString("items", PendingNoticesLogic.toJson(PendingNoticesLogic.add(load(), anns, now, examOnly = true)))
            .putBoolean("backfilled", true).apply()
    }

    /** eTL 연결 해제: 받아 둔 공지와 채움 표시를 지운다(다시 이으면 지난 시험 공지를 다시 채운다). 무시한 공지 ID는 남긴다. */
    @Synchronized fun clearEtl() {
        prefs.edit().remove("items").remove("backfilled").apply()
    }

    fun ignored(): Set<Long> = PendingNoticesLogic.ids(prefs.getString("ignored", null))

    /** 무시: 다시 보이지 않는다. */
    @Synchronized fun ignore(id: Long) {
        prefs.edit().putString("ignored", JSONArray((ignored() + id).toList().takeLast(200)).toString()).apply()
    }

    /** 지금 보여 줄 공지(숨긴 과목·알림 끈 과목 제외). */
    fun targets(context: Context, now: Instant = Instant.now()): List<PendingNotice> {
        val courses = CourseFilterStore(context).load()
        return PendingNoticesLogic.targets(load(), kr.snu.etlassistant.chat.DraftIntents.registeredIds(context), ignored(), { courses.muted(it) }, now,
            MyDeadlineStore(context).load())
    }
}

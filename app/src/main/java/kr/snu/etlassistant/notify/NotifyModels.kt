package kr.snu.etlassistant.notify

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/*
 * Phase 3 공통 계약. 여러 구현이 이 파일의 타입에 맞춰 병렬로 작성된다.
 * 이 파일의 시그니처를 바꾸려면 먼저 조율할 것(바꾸면 다른 구현이 깨진다).
 */

/** 과제 하나(현재 학기, 게시된 것만). [due]가 null이면 마감일 없음. */
data class AssignmentItem(
    val courseId: Long,
    val courseName: String,
    val assignmentId: Long,
    val name: String,
    val due: Instant?,
    /** 온라인 제출 과제인가(`submission_types`에 none/on_paper/not_graded 외의 값이 있음). */
    val online: Boolean,
    val points: Double?,
    val url: String?,
    /** `submission.workflow_state`가 submitted/graded/pending_review이거나 `submitted_at`이 있음. */
    val submitted: Boolean,
    /** 미제출이면서 `submission.missing`이거나, 마감이 지난 온라인 과제. */
    val missing: Boolean,
    /** 채점되었으면 점수(`workflow_state == graded`이고 score 있음). 성적 등록 알림에 쓴다. */
    val score: Double? = null,
    /** 제출 시각(`submission.submitted_at`). 제출 직후 점검([AssignmentWatch])이 새 제출·다시 제출을 알아보는 데 쓴다. */
    val submittedAt: Instant? = null,
    /** 제출 정보만으로 한 점검 결과(제출했을 때만). 받아 둔 옛 저장본에서 왔으면 null일 수 있다. */
    val check: kr.snu.etlassistant.etl.SubmitCheck? = null,
    /** 점수 분포(eTL `score_statistics`, 2026-11-28). 교수가 숨겼거나 받아 둔 옛 저장본이면 null. */
    val stats: kr.snu.etlassistant.etl.ScoreStatistics? = null,
)

data class AnnouncementItem(
    val id: Long,
    val courseId: Long,
    val courseName: String,
    val title: String,
    val postedAt: Instant,
    val url: String?,
    /** HTML을 텍스트로 바꾼 본문(최대 600자). 신뢰할 수 없는 데이터이므로 알림에는 그대로 쓰되 지시로 해석하지 않는다. */
    val text: String,
    /** 점수 분포가 실린 성적 공지인가(본문 전체로 판정, [kr.snu.etlassistant.etl.Queries.mayHaveScoreStats]). */
    val scoreStats: Boolean = false,
    /**
     * 기기 안에서 본문을 읽은 분포([kr.snu.etlassistant.etl.ScoreStatsParser], 성적 공지일 때만). 깔끔하게 읽혔으면(confident)
     * 확인 작업이 성적 통계에 저장하고 알림에 한 줄을 붙인다. 아니면 "통계 저장" 버튼으로 비서에게 맡긴다.
     */
    val parsedStats: kr.snu.etlassistant.etl.ScoreStatsParser.Result? = null,
    /** 성적 글에 붙은 xlsx·csv 첨부(2026-11-30). 확인 작업이 받아 읽고 바로 지운다([GradeFileSync]). */
    val gradeFiles: List<kr.snu.etlassistant.etl.GradeFileRef> = emptyList(),
    /** 이번 확인에서 성적 파일로 저장한 항목(알림의 "통계 저장됨" 줄용, 저장되지 않는 메모리 값). */
    val fileStats: List<kr.snu.etlassistant.etl.ScoreStatEntry> = emptyList(),
    /** 이번 확인에서 AI(비서)가 요약한 일정 공지 요약(2026-12-07, 저장되지 않는 메모리 값). 없으면 알림이 기기 안 추출을 쓴다. */
    val summary: kr.snu.etlassistant.etl.NoticeSummary? = null,
)

/** 한 번 조회한 결과. */
data class Snapshot(
    val takenAt: Instant,
    val assignments: List<AssignmentItem>,
    val announcements: List<AnnouncementItem>,
    /** 일부 강의 조회 실패 등(사용자에게 보일 수 있는 짧은 문구). 토큰이나 서명 URL은 절대 넣지 않는다. */
    val errors: List<String> = emptyList(),
    /** 이번에 조회한 현재 학기 강의(새 강의자료 확인에 쓴다). 조회하지 않았으면 비어 있다. */
    val courses: List<CourseRef> = emptyList(),
    /** 이번 과목들의 학기([kr.snu.etlassistant.etl.EtlLogic.termRank], 모르면 null). 학기 일정 정리 카드가 새 학기를 알아보는 데 쓴다. */
    val term: Int? = null,
)

/**
 * 알림 채널. 중요도는 채널을 처음 만들 때만 정해지고 그 뒤에는 앱이 바꿀 수 없어서, 중요도를 올릴 때는 ID를 바꾼다
 * ([NotificationPoster.ensureChannels]가 옛 채널을 지운다). 공지·과제/성적은 2026-11-22에 팝업(HIGH)으로 올리며 `_v2`가 됐다.
 */
enum class Channel(val id: String) {
    DEADLINE("deadline"),
    ANNOUNCEMENT("announcement_v2"),
    BRIEF("brief"),
    /** 새 과제·마감 변경·성적 등록. */
    CHANGE("change_v2"),
    /** 수업 시작 전 알림. */
    CLASS("class"),
    /** 새 버전 알림(GitHub Release, update/UpdateChecker). 2026-11-22에 팝업(HIGH)으로 올리며 `_v2`가 됐다. */
    UPDATE("update_v2"),
    /** 제출 직후 점검에서 문제를 찾았을 때(2026-11-23). 팝업(HIGH). */
    SUBMIT("submit_check"),
    /**
     * 정상 제출(늦음만 있는 제출 포함) 확인(2026-11-24). 조용히: 소리·진동·팝업 없이 알림창에만(LOW).
     * DEFAULT는 소리가 나서 LOW로 만든다. 같은 제출은 [SUBMIT]과 같은 키(`submit:…`)라 둘 중 하나만 온다.
     */
    SUBMIT_OK("submit_ok"),
    /** 새 강의자료(2026-11-23). 급하지 않고 한 번에 여러 과목이 올 수 있어 팝업 없이 알림창에만(DEFAULT). */
    NEW_FILES("new_files"),
    /** 학식 메뉴(2026-11-30). 끼니마다 하나, 팝업 없이 알림창에만(DEFAULT). */
    MEAL("meal"),
    /** 마감 1시간 전 미제출 다시 알림을 "알람 소리로" 고른 경우(2026-12-08). 알람 오디오(USAGE_ALARM), 방해 금지 시간 무시. */
    DEADLINE_URGENT("deadline_urgent"),
    /** 학교 공개 게시판의 새 글(2026-12-08, schoolnotice/). 게시판별 묶음, 팝업 없이 알림창에만(DEFAULT). */
    SCHOOL_NOTICE("school_notice"),
}

/**
 * 띄울 알림 하나.
 * [firedKeys]는 이 알림을 **실제로 띄운 뒤** [NotifyState.fired]에 기록할 키들이다(중복 방지).
 */
data class Notice(
    val channel: Channel,
    val title: String,
    val text: String,
    /** 펼쳤을 때 보이는 긴 본문. null이면 [text]만. */
    val bigText: String? = null,
    /** 본문 터치와 "eTL에서 열기"가 LearningX로 여는 주소(https://myetl.snu.ac.kr/… 만, 미설치면 웹). null이면 앱으로 이동. */
    val url: String? = null,
    /** 같은 키의 알림은 갱신(교체)된다. 정수 알림 ID는 이 키의 해시로 만든다. */
    val tag: String,
    val firedKeys: List<String> = emptyList(),
    /**
     * 채팅 입력창에 채워 둘 문구(보내지는 않는다). [prefillAction]이 없으면 알림 본문을 누를 때 채팅이 열리고
     * ([url]은 "eTL에서 열기" 버튼으로), 있으면 그 이름의 버튼이 채팅을 연다(본문은 [url]).
     */
    val prefill: String? = null,
    val prefillAction: String? = null,
    /** 시험·과제 공지의 "내 일정에 등록" 초안([ScheduleDraft.toJson]). 있으면 그 버튼을 단다. */
    val draft: String? = null,
    /**
     * 내 마감·시험 알림(2026-11-24): [url]이 없을 때 본문을 누르면 채팅 대신 "내 일정"을 연다(뒤로 가면 채팅).
     * [mineItemId]는 그 항목([MyDeadlines.itemId], 반복 회차 포함)이고, 있으면 내 일정에서 그 항목의 창을 연다(위젯·캘린더와 같음).
     */
    val agenda: Boolean = false,
    val mineItemId: Long? = null,
    /** 학식 알림(2026-11-30): 본문을 누르면 채팅 위에 학식 화면을 그 날짜(YYYY-MM-DD)·끼니(breakfast/lunch/dinner)로 연다. */
    val mealDate: String? = null,
    val mealKey: String? = null,
    /** Moodle 학교 다시 로그인 알림(2026-12-06): 본문을 누르면 채팅(홈) 위에 그 학교 로그인 화면을 연다(홈의 "다시 로그인"과 같은 화면). */
    val login: Boolean = false,
    /**
     * eTL 과제 하나에 대한 알림(마감 임박·새 과제·마감 변경)이면 그 과제(2026-11-30). 있으면 "숨기기" 버튼을 단다
     * ([HideAssignmentReceiver]: 숨기고 알림을 지운다). 여러 과제를 묶은 알림·내 마감에는 달지 않는다.
     */
    val hide: kr.snu.etlassistant.etl.HiddenAssignment? = null,
    /** 아침 수업 알람 확인(2026-12-08): 있으면 "알람 맞추기" 버튼이 시계 앱의 알람 추가 화면을 연다([SetAlarmActivity]). */
    val alarm: MorningAlarmCheck.Alarm? = null,
    /** 학교 공지(2026-12-08): 본문을 누르면 이 https 원문을 외부 브라우저로 연다([url]이 없을 때). */
    val browserUrl: String? = null,
)

/**
 * 알림 중복 방지와 마지막 확인 상태. 앱 내부 저장소에 JSON으로 저장한다([NotifyStateStore]).
 * 키 형식: `deadline-m:{courseId}:{assignmentId}:{windowMinutes}`, `ann:{announcementId}`.
 * (예전 형식 `deadline:{courseId}:{assignmentId}:{windowHours}`도 읽을 때는 알린 것으로 인정한다.)
 */
data class NotifyState(
    /** 키 → 띄운 시각(epoch millis). 30일이 지난 항목은 정리한다. */
    val fired: MutableMap<String, Long> = mutableMapOf(),
    /** 공지 기준선을 잡았는가. false인 첫 확인에서는 기존 공지를 알리지 않고 기록만 한다. */
    var announcementBaselineDone: Boolean = false,
    var lastCheckAt: Long = 0L,
    /** 마지막 확인 결과 한 줄(설정 화면에 보인다). 예: "성공 · 마감 알림 1건" / "실패 · eTL이 토큰을 거부했습니다". */
    var lastResult: String = "",
    var lastBriefAt: Long = 0L,
    /** 마지막으로 성공한 eTL 전체 조회 시각과 그때의 활동 스트림 지문([kr.snu.etlassistant.etl.ActivityCheck], 2026-12-08). */
    var lastFullCheckAt: Long = 0L,
    var activityPrint: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("fired", JSONObject().also { o -> fired.forEach { (k, v) -> o.put(k, v) } })
        .put("announcementBaselineDone", announcementBaselineDone)
        .put("lastCheckAt", lastCheckAt)
        .put("lastResult", lastResult)
        .put("lastBriefAt", lastBriefAt)
        .put("lastFullCheckAt", lastFullCheckAt)
        .put("activityPrint", activityPrint ?: JSONObject.NULL)

    /** [olderThanMillis]보다 오래된 기록을 지운다. */
    fun prune(nowMillis: Long, olderThanMillis: Long = 30L * 24 * 3600 * 1000) {
        fired.entries.removeAll { nowMillis - it.value > olderThanMillis }
    }

    companion object {
        fun fromJson(s: String?): NotifyState {
            if (s.isNullOrEmpty()) return NotifyState()
            return try {
                val o = JSONObject(s)
                val fired = mutableMapOf<String, Long>()
                o.optJSONObject("fired")?.let { f -> f.keys().forEach { k -> fired[k] = f.optLong(k) } }
                NotifyState(
                    fired = fired,
                    announcementBaselineDone = o.optBoolean("announcementBaselineDone", false),
                    lastCheckAt = o.optLong("lastCheckAt", 0L),
                    lastResult = o.optString("lastResult", ""),
                    lastBriefAt = o.optLong("lastBriefAt", 0L),
                    lastFullCheckAt = o.optLong("lastFullCheckAt", 0L),
                    activityPrint = if (o.isNull("activityPrint")) null else o.optString("activityPrint"),
                )
            } catch (_: Exception) {
                NotifyState()
            }
        }
    }
}

/** 알림 설정. 저장은 [NotifySettingsStore]. */
data class NotifySettings(
    val deadlineAlerts: Boolean = true,
    val announcementAlerts: Boolean = true,
    /** 마감 몇 분 전에 알릴지(내림차순). 기본은 24시간, 3시간 전(2026-12-07부터). 사용자가 직접 추가한 값도 들어간다. */
    val deadlineWindowsMinutes: List<Int> = DEFAULT_DEADLINE_WINDOWS,
    val briefEnabled: Boolean = false,
    /** 브리핑을 보낼 시각(하루 중 분, 0..1439). 최대 2개. 기기의 현재 시간대 기준. */
    val briefMinutesOfDay: List<Int> = listOf(8 * 60),
    /** 방해 금지 시간에는 마감·공지 알림을 미룬다(브리핑은 정해진 시각에 보낸다). 기본은 꺼짐이고 첫 실행 안내에서 묻는다. */
    val quietEnabled: Boolean = false,
    val quietStartMinutes: Int = 23 * 60,
    val quietEndMinutes: Int = 7 * 60,
    /** 잠금화면에서는 내용을 숨기고 "영민이 알림"만 보인다. */
    val hideContentOnLockScreen: Boolean = true,
    /** 새 과제, 마감 변경, 성적 등록 알림. */
    val changeAlerts: Boolean = true,
    /** 수업 시작 전 알림(시간표: 수강편람 + 보강·휴강). */
    val classAlerts: Boolean = false,
    val classLeadMinutes: Int = 10,
    /** 제출 직후 점검: 새로 낸 제출에 문제(누락 표시, 빈 파일, 허용되지 않은 확장자·방식, 첨부 없음)가 있으면 알린다. */
    val submitAlerts: Boolean = true,
    /** 정상 제출도 조용히 알린다("제출 확인됐어요", 2026-11-24; 2026-12-06부터 기본 끔, 불편하다는 의견). [submitAlerts]가 켜져 있을 때만 쓴다. */
    val submitOkAlerts: Boolean = false,
    /** 새 강의자료 알림(4시간마다 과목별 파일 목록 첫 쪽을 본다). */
    val newFileAlerts: Boolean = true,
    /** 끝 시각이 있는 시험이 끝나면 "수고했어요" 알림(2026-11-24, 기본 켬, 방해 금지 시간이면 보내지 않음). */
    val examDoneAlerts: Boolean = true,
    /** 내일 아침 수업 알람 확인(2026-12-08, 기본 켬): 12시 전 첫 수업이 있는데 폰에 그 아침 알람이 없으면 전날 21시에 알린다. */
    val morningAlarmCheck: Boolean = true,
    /**
     * 일정 공지 알림을 AI(내 ChatGPT 계정의 비서)로 요약할까(2026-12-07). null = 아직 묻지 않음(꺼진 것과 같다).
     * 꺼져 있거나 AI가 실패하면 기기 안 추출로 요약한다([kr.snu.etlassistant.etl.NoticeSummaries.local]).
     */
    val aiNoticeSummary: Boolean? = null,
    /** 마감 1시간 전 미제출 다시 알림(2026-12-08). null = 아직 묻지 않음([LastHourMode.NORMAL]처럼 동작). */
    val lastHour: LastHourMode? = null,
    /** 방학 모드 종료일(이날 0시부터 알림 재개, 한국 시간). */
    val resumeDate: java.time.LocalDate? = null,
) {
    /** 어떤 알림이든 켜져 있는가(전부 꺼져 있으면 예약 작업을 만들지 않는다). */
    val anyEnabled: Boolean get() = deadlineAlerts || announcementAlerts || briefEnabled || changeAlerts || classAlerts || submitAlerts || newFileAlerts
    /** 주기 확인이 필요한가(브리핑도 데이터가 필요하므로 브리핑만 켜도 브리핑 시점에 조회한다). */
    val needsPeriodicCheck: Boolean get() = deadlineAlerts || announcementAlerts || changeAlerts || classAlerts || submitAlerts || newFileAlerts
    /** 제시간 알람(마감·수업 시각에 맞춘 추가 확인)이 필요한가. */
    val needsTimedCheck: Boolean get() = deadlineAlerts || classAlerts || morningAlarmCheck

    companion object {
        /**
         * 마감·공지 주기 확인 간격(분, WorkManager 최소값). 사용자가 고르지 않는다. 2026-12-08에 1시간에서 줄였다: 매번은 활동 스트림만 보고
         * eTL 전체 조회는 바뀌었거나 1시간이 지났을 때만 한다([kr.snu.etlassistant.etl.ActivityCheck]).
         */
        const val CHECK_INTERVAL_MINUTES = 15

        private const val HOUR = 60
        private const val DAY = 24 * HOUR
        /**
         * 기본 시점. 2026-11-22에 "1시간 전"을 "10분 전"으로 바꿨고(사용자 결정), 2026-12-07에 알림이 너무 많다는 후기로
         * 24시간·3시간 전 둘로 줄였다(과제당 4번 → 2번). 직접 고른 값은 그대로 두고, 저장값이 예전 기본값과 같은 사람만
         * 업데이트 뒤 한 번 옮긴다([migrateWindows]).
         */
        val DEFAULT_DEADLINE_WINDOWS: List<Int> = listOf(DAY, 3 * HOUR)
        /** 2026-11-22~12-06의 기본값(3일·24시간·3시간·10분 전). */
        val PREVIOUS_DEFAULT_WINDOWS: List<Int> = listOf(3 * DAY, DAY, 3 * HOUR, 10)

        /** 저장된 시점이 예전 기본값과 정확히 같으면(순서 무관) 새 기본값, 아니면(직접 고른 값) 그대로. */
        fun migrateWindows(stored: List<Int>): List<Int> =
            if (stored.sorted() == PREVIOUS_DEFAULT_WINDOWS.sorted()) DEFAULT_DEADLINE_WINDOWS else stored
        /** 추가 대화상자의 빠른 버튼(분). 이 밖의 값은 "직접 추가"로 넣는다. */
        val DEADLINE_WINDOW_PRESETS: List<Int> = listOf(10, 30, HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 3 * DAY, 7 * DAY)
        /** 직접 추가할 수 있는 범위. 백그라운드 알람·주기 확인의 지연을 고려해 10분보다 짧게는 받지 않는다. */
        const val MIN_WINDOW_MINUTES = 10
        const val MAX_WINDOW_MINUTES = 14 * DAY
        /** 시점 개수 상한(알람과 중복 방지 키가 끝없이 늘지 않게). */
        const val MAX_WINDOWS = 12

        /** 저장·표시용으로 정리한다: 범위 안의 값만, 중복 제거, 내림차순, 최대 [MAX_WINDOWS]개. 비면 기본값. */
        fun normalizeWindows(minutes: List<Int>): List<Int> =
            minutes.filter { it in MIN_WINDOW_MINUTES..MAX_WINDOW_MINUTES }.distinct().sortedDescending()
                .take(MAX_WINDOWS).ifEmpty { DEFAULT_DEADLINE_WINDOWS }

        /** 시점 이름: 60분 미만 `N분`, 48시간 이상이고 하루 단위면 `N일`, 시간 단위면 `N시간`, 그 외 `N시간 M분`. */
        fun windowLabel(minutes: Int): String = when {
            minutes < HOUR -> "${minutes}분"
            minutes % HOUR != 0 -> "${minutes / HOUR}시간 ${minutes % HOUR}분"
            minutes >= 2 * DAY && minutes % DAY == 0 -> "${minutes / DAY}일"
            else -> "${minutes / HOUR}시간"
        }
    }
}

/** 방해 금지 시간 판정(자정을 넘는 구간 포함). [minuteOfDay]는 0..1439. */
object Quiet {
    fun isQuiet(minuteOfDay: Int, s: NotifySettings): Boolean {
        if (!s.quietEnabled) return false
        val a = s.quietStartMinutes
        val b = s.quietEndMinutes
        return when {
            a == b -> false
            a < b -> minuteOfDay in a until b
            else -> minuteOfDay >= a || minuteOfDay < b
        }
    }
}

fun JSONArray.toIntList(): List<Int> = (0 until length()).map { optInt(it) }

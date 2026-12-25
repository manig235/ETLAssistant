package kr.snu.etlassistant.notify

import android.content.Context
import kr.snu.etlassistant.etl.ActivityCheck
import kr.snu.etlassistant.etl.EtlAuthException
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.etl.EtlException
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.MoodleNotices
import kr.snu.etlassistant.etl.Timetable
import kr.snu.etlassistant.etl.TimetableChangeStore
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.etl.TimetableStore
import kr.snu.etlassistant.phase0.CodexRunner
import java.time.Instant

/**
 * 워커와 설정 화면의 "지금 확인"이 함께 쓰는 실행기. AI(Codex)는 일정 공지 요약에 동의했을 때 그 단계에서만 쓰고([NoticeAiSummary]) 나머지는 [SnapshotFetcher]와
 * [NotificationPlanner]/[BriefBuilder]만 쓴다. 토큰·서명 URL·응답 본문은 로그와 결과 문구에 남기지 않는다.
 */
object NotifyRunner {
    /** 토큰이 없을 때 설정에 보이는 이유. Moodle 학교는 토큰 대신 "연결"이라 쓴다. */
    private val noToken: String get() = School.current.let { if (!it.isSnu) "${it.lmsName} 연결 안 됨" else "eTL 토큰 없음" }

    enum class Outcome { SUCCESS, RETRY, SKIPPED, FAILED }

    private const val AUTH_KEY = "authfail"

    /**
     * [userPressed]: 설정 화면의 "지금 확인"을 사용자가 눌렀다(가상 eTL이면 마감·공지 알림을 다시 보인다, [NotificationPlanner.forgetForReplay]).
     * [manual]: 주기 확인이 아닌 확인("지금 확인", 저장 뒤, 알람 뒤). 언제나 eTL 전체 조회를 한다([ActivityCheck]).
     */
    fun runCheck(context: Context, now: Instant = Instant.now(), userPressed: Boolean = false, manual: Boolean = userPressed): Outcome {
        val app = context.applicationContext
        val stateStore = NotifyStateStore(app)
        val replay = userPressed && kr.snu.etlassistant.etl.DemoMode.active
        return guarded(app, stateStore, now) {
            val settings = NotifySettingsStore(app).load()
            NotificationPoster.ensureChannels(app)
            val token = EtlService.tokens(app).load()
            val mine = MyDeadlineStore(app).load()
            if (token.isNullOrEmpty() && mine.isEmpty()) return@guarded skipped(stateStore, now, "건너뜀 · $noToken")
            if (!NotificationPoster.canPost(app)) {
                // 중복 키를 기록하지 않는다: 권한을 줄 때까지 계속 시도한다.
                return@guarded skipped(stateStore, now, "건너뜀 · 알림 권한 없음")
            }
            // 내가 정한 알림 시각(내 마감)은 네트워크 없이 먼저 보낸다: eTL 조회가 실패해도 울려야 한다. 방해 금지·마감 알림 설정과 무관.
            // 시험 알림의 응원 문구는 설정의 "반말로 대화"를 따른다. 시험이 끝나면 "수고했어요"(방해 금지 중이면 보내지 않음).
            val casual = runCatching { kr.snu.etlassistant.codex.AppSettings.casualTone }.getOrDefault(false)
            val quietEarly = now.atZone(java.time.ZoneId.systemDefault()).let { Quiet.isQuiet(it.hour * 60 + it.minute, settings) }
            NoticeDelivery.deliver(app, settings, now) { state ->
                val (examDone, examSilent) = MyDeadlines.examDoneNotices(mine, now, state.fired.keys, settings.examDoneAlerts, quietEarly, casual)
                Plan(MyDeadlines.reminderNotices(mine, now, state.fired.keys, casual) + examDone, examSilent)
            }
            runCatching { DeadlineAlarm.scheduleEarlier(app, MyDeadlines.nextReminderAt(mine, now, stateStore.load().fired.keys)) }
            // 학교 공개 공지(2026-12-08): 고른 게시판이 있을 때만, 게시판마다 3시간에 한 번. eTL과 무관해 가벼운 확인 전에 돈다. 방해 금지 중에는 끝난 뒤.
            if (!quietEarly) kr.snu.etlassistant.schoolnotice.SchoolNoticeCheck.run(app, settings, now)
            // 15분 주기 확인: 활동 스트림이 그대로고 마지막 전체 조회가 1시간 안이면 eTL 전체 조회와 그 결과에 기대는 단계를 건너뛴다(2026-12-08).
            // 새 강의자료(4시간)·Moodle 공지·성적 파일·지난 공지 채우기도 전체 조회 안에 있어 예전처럼 대략 1시간에 한 번 이하로 돈다.
            var print: String? = null
            if (!token.isNullOrEmpty()) {
                val canvas = School.current.canvasApi && !kr.snu.etlassistant.etl.DemoMode.active
                if (canvas) print = ActivityCheck.light(EtlClient(token))
                val st = stateStore.load()
                val reason = ActivityCheck.decide(manual, canvas, st.lastFullCheckAt, now.toEpochMilli(), st.activityPrint, print)
                log("light check: ${reason.label}")
                if (!reason.full) {
                    if (reason == ActivityCheck.Reason.UNCHANGED) stateStore.update { s -> s.lastCheckAt = now.toEpochMilli(); s.lastResult = "성공 · 새 소식 없음" }
                    return@guarded Outcome.SUCCESS
                }
            }
            // 과목별 알림 끄기·숨기기: 그 과목은 알리지 않고 중복 방지 기록만 남긴다([CourseMute]).
            val courses = CourseFilterStore(app).load()
            val watchStore = WatchStore(app)
            val watchBefore = watchStore.load()
            // 제출 직후 점검: 새 제출인데 과제 목록에 첨부 목록이 없으면 그 제출만 `submissions/self`로 더 받는다.
            val needDetail: (AssignmentItem) -> Boolean = { a ->
                settings.submitAlerts && !courses.muted(a.courseId) && AssignmentWatch.isNewSubmission(watchBefore, a)
            }
            val raw = fetchWithFallback(app, token, now, announcementDays = 2, needDetail)
            // Moodle 학교: 저장된 웹 세션으로 공지 게시판 목록을 읽어 서울대 공지처럼 새 공지 알림에 넣는다(로그인 유지 겸, 2026-12-06).
            // 실패는 이번 확인의 다른 부분(마감 등)에 영향을 주지 않는다: 공지 없이 지나가고 다음 확인 때 다시.
            val moodle = if (raw.failure == null && !token.isNullOrEmpty()) MoodleNotices.forCheck(app, token, raw.snapshot, now, 2) else null
            val fetched = moodle?.let { Fetched(it.snapshot, raw.cachedAt, null) } ?: raw
            if (moodle != null) runCatching { SnapshotCache(app).saveAnnouncements(moodle.snapshot.announcements, now.toEpochMilli()) }
            val failure = fetched.failure
            // eTL을 실제로 조회했는가. 아니면(토큰 없음, 연결 실패) 공지 기준선·새 과제/변경 비교를 하지 않는다.
            val etlOk = !token.isNullOrEmpty() && failure == null
            // 성적 글에 붙은 엑셀·CSV 성적 파일을 조용히 받아 읽고 지운다(집계·내 점수만 저장, 2026-11-30). 실패하면 다음 확인 때 다시.
            val withGrades = if (etlOk) try { GradeFileSync.fromAnnouncements(app, token!!, fetched.snapshot, now) }
                catch (e: EtlAuthException) { throw e } catch (_: Exception) { fetched.snapshot } else fetched.snapshot
            val snapshot = MyDeadlines.merge(withGrades, mine, now)
            // 시험·과제 공지는 "등록할 공지" 칩·시트용으로 남겨 둔다([PendingNoticesLogic.live], 화면을 열 때는 네트워크 없이 이것만 쓴다).
            if (etlOk) runCatching { PendingNoticeStore(app).record(fetched.snapshot.announcements, now) }
            // 숨긴 과제 목록의 이름·마감 기록을 새로 받은 과제로 맞춘다("숨긴 과제" 화면용, 숨김 여부는 바꾸지 않는다).
            if (etlOk) runCatching { HiddenAssignmentStore(app).refresh(fetched.snapshot.assignments) }
            // 제출한 과제의 떠 있는 마감 알림을 지운다(마감 하루 뒤까지, 그 전 알림이 남아 있을 만한 것만).
            if (etlOk) runCatching {
                fetched.snapshot.assignments.filter { a -> a.submitted && a.due?.let { it.isAfter(now.minus(java.time.Duration.ofDays(1))) && it.isBefore(now.plus(java.time.Duration.ofDays(8))) } == true }
                    .forEach { NotificationPoster.cancelDeadline(app, it.courseId, it.assignmentId) }
            }
            // 토큰이 없을 때(내 마감만 확인) 공지 기준선을 잡으면, 나중에 토큰을 넣었을 때 기존 공지가 한꺼번에 알려진다.
            val zone = java.time.ZoneId.systemDefault()
            val local = now.atZone(zone)
            val quiet = Quiet.isQuiet(local.hour * 60 + local.minute, settings)

            // 새 과제·마감 변경·성적(ttokttok-pet watch.js)과 제출 직후 점검. 방해 금지 중에는 비교하지 않아 끝난 뒤 알린다.
            val changes = if ((settings.changeAlerts || settings.submitAlerts) && etlOk && !quiet) {
                val (newState, notices) = AssignmentWatch.diff(
                    watchStore.load(), snapshot, now, courses::muted,
                    changes = settings.changeAlerts, submits = settings.submitAlerts, submitOk = settings.submitOkAlerts,
                    hiddenItem = courses::hiddenItem,
                )
                watchStore.save(newState)
                val fired = stateStore.load().fired.keys
                notices.filter { n -> n.firedKeys.none { it in fired } }
            } else emptyList()

            // 수업 알림: 오늘·내일 시간표(하루 캐시, 보강·휴강 반영).
            var classDays = emptyList<TimetableLogic.Day>()
            if (settings.classAlerts && !token.isNullOrEmpty()) {
                classDays = try {
                    val etl = EtlClient(token)
                    val w = Timetable.cachedOrFetch(etl, TimetableStore(app), now.toEpochMilli())
                    val ch = TimetableChangeStore(app).load()
                    val today = local.toLocalDate()
                    listOf(TimetableLogic.day(w, today, ch), TimetableLogic.day(w, today.plusDays(1), ch)).map(courses::alertDay)
                } catch (e: EtlAuthException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            // 일정 공지 AI 요약(동의한 사람만, 2026-12-07): 이번에 하나씩 알림으로 나갈 새 일정 공지가 있을 때만 Codex를 잠깐 띄운다.
            // 실패·시간 초과면 빈 결과라 알림은 기기 안 추출로 나간다([NotificationPlanner]).
            val aiSummaries = if (etlOk && NoticeAiSummary.available(app, settings)) runCatching {
                val st = stateStore.load().let { if (moodle?.baseline == true) it.copy(announcementBaselineDone = false) else it }
                NoticeAiSummary.summarize(app, NotificationPlanner.announcementsToSummarize(courses.alertable(snapshot), st, now, settings, zone))
            }.getOrDefault(emptyMap()) else emptyMap()
            val planned = if (aiSummaries.isEmpty()) snapshot
                else snapshot.copy(announcements = snapshot.announcements.map { a -> aiSummaries[a.id]?.let { a.copy(summary = it) } ?: a })
            val delivered = NoticeDelivery.deliver(app, settings, now) { state ->
                if (replay) NotificationPlanner.forgetForReplay(state)
                // Moodle 공지를 처음 읽었으면 그 공지는 알리지 않고 본 것으로만 남긴다(공지 기준선과 같은 처리).
                val plan = CourseMute.plan(planned, if (moodle?.baseline == true) state.copy(announcementBaselineDone = false) else state, now, settings, courses)
                    .let { if (!etlOk) it.copy(markBaselineDone = false) else it }
                    .let { p -> fetched.cachedAt?.let { at -> p.copy(notices = p.notices.map { staleMark(it, at, now) }) } ?: p }
                val classes = if (quiet || !settings.classAlerts) emptyList() else classDays.firstOrNull()
                    ?.let { ClassNotices.plan(it, now, zone, settings.classLeadMinutes, state.fired.keys) }.orEmpty()
                plan.copy(notices = plan.notices + changes + classes)
            }
            val nowMs = now.toEpochMilli()
            val deadlines = delivered.notices.count { it.channel == Channel.DEADLINE }
            val anns = delivered.notices.count { it.channel == Channel.ANNOUNCEMENT }
            val classes = delivered.notices.filter { it.channel == Channel.CLASS }
            stateStore.update { s ->
                s.lastCheckAt = nowMs
                val counts = "마감 ${deadlines}건, 공지 ${anns}건" +
                    (if (changes.isNotEmpty()) ", 과제·성적·제출 ${changes.size}건" else "") + (if (classes.isNotEmpty()) ", 수업 ${classes.size}건" else "")
                s.lastResult = when {
                    failure != null -> "실패 · ${reasonOf(failure)}" +
                        (fetched.cachedAt?.let { " · ${SnapshotFallback.ageLabel(it, now)} 받아 둔 과제로 마감 ${deadlines}건" } ?: "")
                    fetched.cachedAt != null -> "성공 · $counts · 일부 과목은 ${SnapshotFallback.ageLabel(fetched.cachedAt, now)} 정보"
                    else -> "성공 · $counts"
                }
                // 빠짐없이 받은 전체 조회만 기준으로 남긴다(실패·일부 과목을 받아 둔 정보로 메웠으면 다음 15분 확인이 다시 전체 조회).
                if (etlOk && fetched.cachedAt == null) { s.lastFullCheckAt = nowMs; s.activityPrint = print }
                s.prune(nowMs)
            }
            // Moodle 웹 세션이 이번에 끝났으면 다시 로그인 알림 한 번(방해 금지 중이면 끝난 뒤 확인에서). 같은 확인에서 토큰이 거부되면
            // 여기까지 오지 않고 토큰 알림([handleAuthFailure])만 간다: 로그인 화면이 토큰과 쿠키를 함께 저장해 한 번 로그인으로 둘 다 풀린다.
            MoodleNotices.reloginDue(app, moodle?.ended == true, quiet)?.let { site ->
                val n = Notice(Channel.DEADLINE, "공지를 보려면 다시 로그인해 주세요",
                    "${site.lmsName} 로그인이 끝나 새 공지를 확인하지 못하고 있어요. 눌러서 다시 로그인해 주세요", tag = "moodle-relogin", login = true)
                if (NotificationPoster.post(app, n, settings)) MoodleNotices.reloginPosted(app)
            }
            // 다음 마감·수업 알림 시점에 맞춰 한 번 더 확인한다(주기 확인만으로는 확인 간격만큼 늦을 수 있다).
            runCatching { TimedNotifications.reschedule(app, Instant.now()) }
            logErrors(snapshot.errors, fetched.cachedAt)
            log("확인 완료: 마감 $deadlines, 공지 $anns, 조회 오류 ${snapshot.errors.size}")
            kr.snu.etlassistant.calendar.CalendarExport.syncIfEnabled(app) // 캘린더로 내보내기(켜져 있을 때만, 네트워크 없음, 예외를 던지지 않음)
            // 새 강의자료: 마지막 단계로, 4시간에 한 번만. 실패해도 이번 확인 결과에는 영향이 없다.
            if (settings.newFileAlerts && School.current.newFileAlerts && etlOk && !quiet && token != null) {
                runCatching { checkNewFiles(app, token, fetched.snapshot.courses, courses, settings, now) }
                    .onFailure { log("새 강의자료 확인 실패: ${reasonOf(it)}") }
            }
            // 앱을 깔기 전·eTL을 잇기 전에 올라온 시험·과제·보강·휴강 공지도 "등록할 공지"로(2026-12-03): 한 번만 지난 120일 공지를 받는다.
            // 알림·공지 기준선·중복 방지 기록·알림 기록은 건드리지 않는다. 실패하면 표시를 남기지 않아 다음 확인 때 다시.
            if (etlOk && token != null) {
                runCatching { backfillExamNotices(app, token, fetched.snapshot.courses, now) }
                    .onFailure { log("지난 공지 받기 실패: ${reasonOf(it)}") }
            }
            // 연결 실패면 받아 둔 정보로 보낼 것은 보냈지만, 새 공지·변경을 보려고 다시 시도한다(중복은 fired 키가 막는다).
            if (failure != null) Outcome.RETRY else Outcome.SUCCESS
        }
    }

    /**
     * 이번 학기 과목의 지난 [PendingNoticesLogic.BACKFILL_DAYS]일 공지를 "등록할 공지"에 더한다(한 번만, 과목을 알 때만).
     * Moodle 학교는 공지 API가 없어 건너뛴다.
     */
    private fun backfillExamNotices(app: Context, token: String, current: List<CourseRef>, now: Instant) {
        val store = PendingNoticeStore(app)
        if (current.isEmpty() || store.backfilled() || !kr.snu.etlassistant.etl.School.current.canvasApi) return
        val anns = SnapshotFetcher.announcements(EtlClient(token), current, now, PendingNoticesLogic.BACKFILL_DAYS)
        store.backfill(anns, now)
        log("지난 공지 채움: 공지 ${anns.size}개 확인")
    }

    /** 과목마다 차례로 파일 목록 첫 쪽을 보고(GET), 새 파일을 과목별로 묶어 알린다. 처음 보는 과목은 기준선만. */
    private fun checkNewFiles(app: Context, token: String, current: List<CourseRef>, filter: CourseFilter, settings: NotifySettings, now: Instant) {
        if (current.isEmpty()) return
        val store = NewFilesStore(app)
        val before = store.load()
        val nowMs = now.toEpochMilli()
        if (!NewFiles.due(before, nowMs)) return
        val results = NewFilesCheck.fetch(EtlClient(token), NewFiles.toCheck(before, current, nowMs))
        val (after, notices) = NewFiles.apply(before, nowMs, current, results, filter::muted)
        store.save(after)
        notices.forEach { NotificationPoster.post(app, it, settings) }
        val denied = results.values.count { it == NewFiles.Outcome.Denied || it == NewFiles.Outcome.AuthRejected }
        val failed = results.values.count { it == NewFiles.Outcome.Failed }
        log("새 강의자료 확인: 과목 ${results.size}개, 알림 ${notices.size}건" +
            (if (denied > 0) ", 파일 탭 막힘 $denied" else "") + (if (failed > 0) ", 실패 $failed" else ""))
    }

    /**
     * [allowFallback]: 마지막 시도면 true. eTL에 연결하지 못했을 때 그 전 시도는 [Outcome.RETRY]로 다시 시도하고,
     * 마지막 시도에서는 받아 둔 과제 정보([SnapshotFallback])로 "N시간 전 정보" 표시를 붙여 보낸다(받아 둔 게 없으면 포기).
     */
    fun runBrief(context: Context, now: Instant = Instant.now(), scheduledAtMillis: Long? = null, allowFallback: Boolean = true): Outcome {
        val app = context.applicationContext
        val stateStore = NotifyStateStore(app)
        return guarded(app, stateStore, now) {
            if (scheduledAtMillis != null && SemesterBreak.active(NotifySettingsStore(app).load(), now)) {
                return@guarded Outcome.SKIPPED
            }
            if (scheduledAtMillis != null && NotifySchedule.isStale(scheduledAtMillis, now.toEpochMilli())) {
                return@guarded skipped(stateStore, now, "건너뜀 · 예정 시각이 지남")
            }
            val settings = NotifySettingsStore(app).load()
            NotificationPoster.ensureChannels(app)
            val token = EtlService.tokens(app).load()
            val mine = MyDeadlineStore(app).load()
            if (token.isNullOrEmpty() && mine.isEmpty()) return@guarded skipped(stateStore, now, "건너뜀 · $noToken")
            if (!NotificationPoster.canPost(app)) return@guarded skipped(stateStore, now, "건너뜀 · 알림 권한 없음")
            val fetched = fetchWithFallback(app, token, now, announcementDays = 1)
            fetched.failure?.let { if (!allowFallback || fetched.cachedAt == null) throw it }
            // 일부만 연결 실패: 마지막 시도 전이면 보내지 않고 다시 시도한다(다음 시도는 대개 네트워크가 열린 작업으로 돈다).
            if (fetched.failure == null && !allowFallback && SnapshotFallback.hasConnectionErrors(fetched.snapshot.errors)) {
                logErrors(fetched.snapshot.errors, null)
                log("브리핑 미룸: 일부 조회가 연결 실패라 다시 시도")
                return@guarded Outcome.RETRY
            }
            // 숨긴 과목은 브리핑에서 뺀다(알림만 끈 과목은 그대로 보인다). 오늘 수업은 시간표를 따르고, 시간표에서도 숨긴 과목만 뺀다.
            val snapshot = CourseFilterStore(app).load().visible(MyDeadlines.merge(fetched.snapshot, mine, now))
            logErrors(snapshot.errors, fetched.cachedAt)
            val classes = if (token.isNullOrEmpty()) emptyList() else todayClassLines(app, token, now)
            // 브리핑은 방해 금지와 무관하게 정해진 시각에 보낸다.
            // 시험(내 마감, 과목 숨기기와 무관: 내 마감처럼 적용하지 않음)과 오늘 캘린더 일정(내 캘린더 일정 보기가 켜져 있을 때, 네트워크 없음).
            val exams = MyDeadlines.examLines(mine, now)
            val events = runCatching { kr.snu.etlassistant.calendar.CalendarReader.todayLines(app, now) }.getOrDefault(emptyList())
            NotificationPoster.post(app, BriefBuilder.build(snapshot, now, settings, todayClasses = classes, staleSince = fetched.cachedAt, exams = exams, todayEvents = events), settings)
            val nowMs = now.toEpochMilli()
            stateStore.update { s ->
                s.lastBriefAt = nowMs
                s.lastResult = if (fetched.cachedAt != null) "브리핑 전송 · ${SnapshotFallback.ageLabel(fetched.cachedAt, now)} 받아 둔 과제 정보" else "브리핑 전송"
            }
            log("브리핑 전송" + (fetched.cachedAt?.let { " (받아 둔 정보: ${SnapshotFallback.ageLabel(it, now)})" } ?: ""))
            Outcome.SUCCESS
        }
    }

    /**
     * 오늘(기기 시간대 날짜) 수업 줄. 시간표는 하루 캐시를 쓰고, 실패해도 브리핑은 그대로 보낸다(수업 섹션만 빠진다).
     * 토큰 거부는 위로 올려 보내 기존 처리(토큰 확인 알림)를 따른다.
     */
    private fun todayClassLines(app: Context, token: String, now: Instant): List<String> = try {
        val etl = EtlClient(token)
        val w = Timetable.cachedOrFetch(etl, TimetableStore(app), now.toEpochMilli())
        val date = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val events = try { Timetable.calendarClasses(etl, w.courses, date) } catch (e: EtlAuthException) { throw e } catch (_: Exception) { emptyList() }
        // 과목별 알림에서 "시간표·오늘 수업에서도 숨기기"를 켠 과목은 뺀다(수업·휴강 줄 모두).
        val day = CourseFilterStore(app).load().timetableDay(TimetableLogic.day(w, date, TimetableChangeStore(app).load(), events))
        TimetableLogic.briefLines(day.classes) + day.cancelled.map { "• ${it.start} ${it.course} 휴강" + (it.note?.let { n -> " ($n)" } ?: "") }
    } catch (e: EtlAuthException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * eTL 조회 결과. [snapshot]은 내 마감을 합치기 전이고, 실패한 부분은 받아 둔 과제로 메웠을 수 있다([cachedAt]).
     * [failure]: 강의 목록부터 받지 못한 연결 실패(토큰 거부는 여기 오지 않고 그대로 던진다).
     */
    private class Fetched(val snapshot: Snapshot, val cachedAt: Instant?, val failure: EtlException?)

    /**
     * 토큰이 없으면(내 마감만 있는 경우) eTL을 조회하지 않고 빈 결과를 쓴다. 조회에 성공한 과목은 [SnapshotCache]에 저장하고
     * ("내 일정" 화면과 다음 폴백이 쓴다), 실패한 과목·전체 실패는 저장해 둔 과제로 메운다.
     */
    private fun fetchWithFallback(
        app: Context,
        token: String?,
        now: Instant,
        announcementDays: Int,
        needsSubmissionDetail: (AssignmentItem) -> Boolean = { false },
    ): Fetched {
        if (token.isNullOrEmpty()) return Fetched(Snapshot(now, emptyList(), emptyList(), listOf(noToken)), null, null)
        val cache = SnapshotCache(app)
        val before = runCatching { cache.load() }.getOrNull()
        val fresh = try {
            SnapshotFetcher.fetch(EtlClient(token), now, announcementDays, needsSubmissionDetail)
        } catch (e: EtlAuthException) {
            throw e
        } catch (e: EtlException) {
            log("eTL 조회 실패: ${reasonOf(e)}")
            val empty = Snapshot(now, emptyList(), emptyList(), listOf(School.current.lms("eTL 연결 실패")))
            val r = SnapshotFallback.apply(empty, before, now, totalFailure = true)
            return Fetched(r.snapshot, r.cachedAt, e)
        }
        runCatching { cache.save(fresh) }
        val r = SnapshotFallback.apply(fresh, before, now, totalFailure = false)
        return Fetched(r.snapshot, r.cachedAt, null)
    }

    /** 받아 둔 정보로 만든 마감 알림에 "N시간 전 정보" 줄을 붙인다. */
    private fun staleMark(n: Notice, cachedAt: Instant, now: Instant): Notice =
        if (n.channel != Channel.DEADLINE) n
        else n.copy(bigText = (n.bigText ?: n.text) + "\n\n" + SnapshotFallback.staleLine(cachedAt, now))

    /** 조회 오류를 앱 로그에 남긴다(강의명·경로·예외 클래스만. 토큰·서명 URL은 오류 문구에 들어가지 않는다). */
    private fun logErrors(errors: List<String>, cachedAt: Instant?) {
        if (errors.isEmpty()) return
        log("조회 오류 ${errors.size}건" + (if (cachedAt != null) "(받아 둔 과제로 메움)" else "") + ": " + errors.joinToString(" | ").take(600))
    }

    private fun reasonOf(e: Throwable): String = when (e) {
        is EtlException -> e.message?.take(80)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        else -> e.javaClass.simpleName
    }

    /** 공통 예외 처리: 어떤 예외도 밖으로 새지 않는다. */
    private fun guarded(app: Context, stateStore: NotifyStateStore, now: Instant, block: () -> Outcome): Outcome {
        return try {
            block()
        } catch (e: EtlAuthException) {
            handleAuthFailure(app, stateStore, now)
        } catch (e: Throwable) {
            // 토큰·서명 URL·본문이 새지 않도록 EtlException의 message(가공된 문구)나 클래스명만 쓴다.
            val reason = reasonOf(e)
            runCatching {
                stateStore.update { s ->
                    s.lastCheckAt = now.toEpochMilli()
                    s.lastResult = "실패 · $reason"
                }
            }
            log("실패: $reason")
            Outcome.RETRY
        }
    }

    private fun handleAuthFailure(app: Context, stateStore: NotifyStateStore, now: Instant): Outcome {
        val nowMs = now.toEpochMilli()
        runCatching {
            val last = stateStore.load().fired[AUTH_KEY]
            var posted = false
            if (NotifySchedule.authFailureDue(last, nowMs) && NotificationPoster.canPost(app)) {
                NotificationPoster.ensureChannels(app)
                NotificationPoster.post(
                    app,
                    Notice(
                        channel = Channel.DEADLINE,
                        title = School.current.authNoticeTitle,
                        text = School.current.authNoticeText,
                        tag = "auth",
                        url = School.current.tokenSettingsUrl,
                        firedKeys = listOf(AUTH_KEY),
                    ),
                    NotifySettingsStore(app).load(),
                )
                posted = true
            }
            stateStore.update { s ->
                if (posted) s.fired[AUTH_KEY] = nowMs
                s.lastCheckAt = nowMs
                s.lastResult = "실패 · " + School.current.let { if (it.isSnu) "eTL이 토큰을 거부했어요" else "${it.lmsName} 로그인이 만료됐어요" }
            }
        }
        log("실패: 토큰 거부")
        return Outcome.FAILED
    }

    private fun skipped(stateStore: NotifyStateStore, now: Instant, result: String): Outcome {
        stateStore.update { s ->
            s.lastCheckAt = now.toEpochMilli()
            s.lastResult = result
        }
        log(result)
        return Outcome.SKIPPED
    }

    private fun log(msg: String) {
        runCatching { CodexRunner.log.line("[notify] $msg") }
    }
}

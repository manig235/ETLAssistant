package kr.snu.etlassistant.etl

import android.content.Context
import kr.snu.etlassistant.etl.EtlLogic.str
import kr.snu.etlassistant.notify.PendingNoticeStore
import kr.snu.etlassistant.notify.Snapshot
import kr.snu.etlassistant.notify.SnapshotFetcher
import kr.snu.etlassistant.phase0.CodexRunner
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate

/**
 * Moodle 학교(연세대 LearnUs·KAIST KLMS)의 공지 읽기(2026-12-05). 공지 게시판은 웹 화면뿐이라 REST 토큰으로는 못 읽고,
 * 로그인 화면([kr.snu.etlassistant.onboarding.MoodleLoginActivity])이 정리하기 전에 잡아 둔 **그 사이트의 웹 세션 쿠키**로 GET한다.
 * 화면 읽기 규칙은 [MoodleBoard].
 *
 * - 쿠키는 비밀값: 학교별 Keystore 암호화 저장([sessionStore])에만 두고 로그·오류·도구 결과에 넣지 않는다. 그 사이트 호스트의
 *   허용 경로([MoodleBoard.allowed])에만 보내고 리다이렉트는 따라가지 않는다. 로그인 화면으로 가면 세션 끝: 쿠키를 지우고 [SessionEnded].
 * - 언제 읽나: 홈 새로 받기([forHome], 앱을 열 때·새로 고침, 채팅 화면이 보이는 동안 20분마다·다시 들어왔을 때는 공지만), 비서 도구([forTool], [items]),
 *   그리고 한 시간마다 도는 백그라운드 확인 작업([forCheck], 2026-12-06). 서버 세션은 약 3시간 동안 아무 요청이 없으면 끝나서 확인 작업이 목록을 읽어
 *   로그인을 이어 가고, 읽은 공지는 서울대 공지와 같은 새 공지 알림으로 간다(`/api/v1/announcements`는 [MoodleBackend]가 빈 목록을 준다).
 *   확인 작업이 세션이 끝난 것을 찾으면 다시 로그인 알림을 한 번 보낸다([reloginDue]).
 * - 본문(글 GET은 그 글 조회수를 1 올린다)은 비서가 `announcement_id`로 물을 때, 그리고 제목이 시험·과제·보강·휴강 같은 일정 공지면
 *   홈 새로 받기 때 자동으로 연다. 한 글은 한 번만 연다(본문 캐시 [CACHE_PREFS], 같은 글을 다시 GET하지 않음).
 */
object MoodleNotices {

    const val UNREADABLE = "공지를 읽지 못했어요"
    const val CACHE_PREFS = "moodle_notices"
    const val SESSION_PREFS = "moodle_session"
    /** 한 번 새로 받을 때 자동으로 여는 일정 공지 본문 수(열 때마다 조회수가 1 오른다). */
    private const val AUTO_OPEN_MAX = 5
    private const val MAX_BODIES = 300
    private const val MAX_PAGE = 2 shl 20
    /** 확인 작업이 이 학교 공지를 한 번 다 읽었는가(처음 읽은 공지는 알리지 않고 본 것으로만 남긴다). */
    private const val KEY_BASELINE = "check_baseline"
    /** 다시 로그인 알림 상태: 없음 / [RELOGIN_PENDING] / [RELOGIN_DONE]. 새 세션을 저장하면 지운다. */
    private const val KEY_RELOGIN = "relogin"
    internal const val RELOGIN_PENDING = "pending"
    internal const val RELOGIN_DONE = "done"
    /** 현장 확인용(유휴 만료인지 절대 수명인지): 쿠키를 저장한 시각, 마지막으로 게시판을 읽은 시각(epoch ms, 비밀값 아님). 세션이 끝나면 로그 한 줄 뒤 지운다. */
    private const val KEY_SAVED_AT = "session_saved_at"
    private const val KEY_OK_AT = "session_ok_at"

    class SessionEnded(lms: String) :
        EtlException("공지를 보려면 앱에서 ${lms}에 다시 로그인해야 해요. 홈의 새 공지에서 \"다시 로그인\"을 누르거나 설정에서 다시 로그인해 주세요", "session")

    /** 지금 학교의 Moodle 사이트(서울대·가상 eTL이면 null). */
    fun site(): MoodleLogin.Site? = if (EtlClient.demo != null) null else School.current.moodle

    /** 학교별 웹 세션 쿠키 저장소. **이미 저장된 값이 있으면 이름을 바꾸지 말 것.** */
    fun sessionStore(context: Context, site: MoodleLogin.Site) =
        SecretStore(context, "${site.id}_web_session_key", "${site.id}_web_session_blob", SESSION_PREFS)

    /** 로그인 화면이 웹 저장소를 지우기 전에 잡은 그 사이트 쿠키를 저장한다. 비었거나 이상하면 지운다. */
    fun saveSession(context: Context, site: MoodleLogin.Site, cookie: String?) {
        val c = cookie?.trim()?.takeIf { it.isNotEmpty() && it.length < 8192 && it.none { ch -> ch == '\r' || ch == '\n' } }
        runCatching { if (c == null) sessionStore(context, site).clear() else sessionStore(context, site).save(c) }
        if (c != null) prefs(context).edit().remove(KEY_RELOGIN).remove(KEY_OK_AT).putLong(KEY_SAVED_AT, System.currentTimeMillis()).apply()
    }

    /** 홈에 "공지를 보려면 다시 로그인해 주세요"를 보일 때: Moodle 학교에 로그인돼 있는데 웹 세션이 없다(끝났거나 이 기능 전 로그인). */
    fun needsLogin(context: Context): Boolean {
        val site = site() ?: return false
        return runCatching { EtlService.tokens(context).hasToken() && !sessionStore(context, site).has() }.getOrDefault(false)
    }

    /** 모든 학교의 웹 세션과 공지 본문 캐시·확인 작업 기준선·다시 로그인 알림 상태를 지운다(연결 해제·학교 바꾸기). */
    fun clear(context: Context) {
        for (s in School.entries.mapNotNull { it.moodle }) runCatching { sessionStore(context, s).clear() }
        prefs(context).edit().clear().commit()
    }

    // ---- 홈 ------------------------------------------------------------------------------

    /**
     * 홈 새로 받기: 받은 과제 [s]에 공지 목록(최근 [days]일)을 붙이고, 일정 공지는 본문을 열어 "등록할 공지"에 넣는다.
     * 서울대·세션 없음·세션 끝이면 [s] 그대로(홈이 다시 로그인 버튼을 보인다). 읽지 못한 과목이 있으면 그 문구.
     */
    fun forHome(context: Context, token: String, s: Snapshot, now: Instant, days: Int): Pair<Snapshot, String?> {
        val site = site() ?: return s to null
        val cookie = runCatching { sessionStore(context, site).load() }.getOrNull() ?: return s to null
        val today = now.atZone(EtlLogic.KST).toLocalDate()
        return try {
            val listing = list(context, site, token, cookie, s.courses.map { it.id to it.name }, today)
            val cutoff = today.minusDays(days.toLong())
            var budget = AUTO_OPEN_MAX
            val cache = bodies(context)
            val items = listing.rows.filter { (r, _) -> r.date?.isBefore(cutoff) != true }.map { (r, cid) ->
                var b = body(cache, r.id)
                if (b == null && budget > 0 && Queries.announcementCategory(r.title, null) != null) {
                    budget--
                    b = open(context, site, cookie, r, today)
                }
                MoodleBoard.canvas(r, cid, b?.text, b?.postedAt)
            }
            val anns = SnapshotFetcher.mapAnnouncements(items, s.courses.associate { it.id to it.name }, now, days)
            runCatching { PendingNoticeStore(context).record(anns, now) }
            s.copy(announcements = anns) to listing.failed.takeIf { it.isNotEmpty() }?.let { "$UNREADABLE: ${it.joinToString(", ")}" }
        } catch (_: SessionEnded) {
            s to null
        } catch (e: EtlAuthException) {
            throw e
        } catch (e: EtlException) {
            s to "$UNREADABLE (${e.message})"
        }
    }

    // ---- 확인 작업 -------------------------------------------------------------------------

    /** [snapshot]: 공지를 붙인 결과. [baseline]: 처음 읽음(알리지 않고 본 것으로만). [ended]: 이번에 세션이 끝났다(쿠키가 있다가 지워짐). */
    class Check(val snapshot: Snapshot, val baseline: Boolean, val ended: Boolean)

    /**
     * 한 시간마다 도는 확인 작업: [forHome]과 같이 공지 게시판 목록을 읽는다(세션 유지 겸 새 공지 알림). 서울대·가상 eTL·저장된 쿠키가 없으면 null
     * (이 기능 전에 로그인해 쿠키를 받은 적 없는 사람에게 뒤에서 다시 로그인하라고 하지 않는다). 연결 실패 등은 공지 없이 [s]를 돌려준다.
     */
    fun forCheck(context: Context, token: String, s: Snapshot, now: Instant, days: Int): Check? {
        val site = site() ?: return null
        val store = sessionStore(context, site)
        if (!runCatching { store.has() }.getOrDefault(false)) return null
        val first = !prefs(context).getBoolean(KEY_BASELINE, false)
        val (got, problem) = try {
            forHome(context, token, s, now, days)
        } catch (e: EtlAuthException) {
            throw e
        } catch (_: Exception) {
            s to UNREADABLE
        }
        val ended = !runCatching { store.has() }.getOrDefault(true)
        // 모든 과목을 읽었을 때만 기준선을 잡는다(못 읽은 과목의 공지가 나중에 한꺼번에 알려지지 않게).
        if (first && problem == null && !ended) prefs(context).edit().putBoolean(KEY_BASELINE, true).apply()
        return Check(got, first, ended)
    }

    /** 확인 작업 뒤: 다시 로그인 알림 상태를 맞추고 지금 알릴 사이트(없으면 null). 알림을 보냈으면 [reloginPosted]. */
    fun reloginDue(context: Context, ended: Boolean, quiet: Boolean): MoodleLogin.Site? {
        val site = site() ?: return null
        val p = prefs(context)
        val before = p.getString(KEY_RELOGIN, null)
        val (state, post) = reloginStep(before, ended, quiet)
        if (state != before) p.edit().putString(KEY_RELOGIN, state).apply()
        return site.takeIf { post }
    }

    fun reloginPosted(context: Context) = prefs(context).edit().putString(KEY_RELOGIN, RELOGIN_DONE).apply()

    /** 다음 상태와 지금 알릴지: 세션이 끝나면 기다림, 방해 금지가 아니면 그때 한 번. 알린 뒤([RELOGIN_DONE])에는 새 세션을 저장할 때까지 다시 알리지 않는다. */
    internal fun reloginStep(state: String?, ended: Boolean, quiet: Boolean): Pair<String?, Boolean> {
        val s = if (ended) RELOGIN_PENDING else state
        return s to (s == RELOGIN_PENDING && !quiet)
    }

    // ---- 비서 ----------------------------------------------------------------------------

    /**
     * `etl_announcements`: 이번 학기(또는 [course]) 공지 게시판 첫 쪽의 제목·날짜·작성자, 이미 연 본문.
     * [articleId]면 그 글 하나의 본문(캐시에 없을 때만 GET → 조회수 1).
     */
    fun forTool(context: Context, token: String, client: EtlClient, days: Int, course: Long?, articleId: Long?): JSONObject {
        val site = site() ?: throw EtlException(EtlClient.LMS_ONLY)
        val cookie = runCatching { sessionStore(context, site).load() }.getOrNull() ?: throw SessionEnded(site.lmsName)
        val courses = Queries.coursesFor(client.getAll(CourseAssignments.COURSES_PATH), course).map { it.optLong("id") to it.str("name").orEmpty() }
        val names = courses.toMap()
        val today = LocalDate.now(EtlLogic.KST)
        val listing = list(context, site, token, cookie, courses, today)
        val cache = bodies(context)
        if (articleId != null) {
            val (row, cid) = listing.rows.firstOrNull { it.first.id == articleId }
                ?: throw EtlException("공지 $articleId 을(를) 공지 게시판 첫 쪽에서 찾지 못했어요. etl_announcements로 id를 다시 확인하세요")
            val b = body(cache, row.id) ?: open(context, site, cookie, row, today) ?: throw EtlException("$UNREADABLE(연결 실패). 잠시 뒤 다시 시도해 주세요", "network")
            if (b.text.isEmpty()) throw EtlException("$UNREADABLE: 그 글의 본문을 찾지 못했어요. ${row.url} 에서 직접 확인해 주세요")
            return JSONObject().put("announcement", rowJson(row, cid, names, b))
        }
        val cutoff = today.minusDays(days.toLong())
        val rows = listing.rows.filter { (r, _) -> r.date?.isBefore(cutoff) != true }
            .sortedByDescending { it.first.date ?: today }
            .map { (r, cid) -> rowJson(r, cid, names, body(cache, r.id)) }
        return JSONObject().put("days", days).put("count", rows.size).put("announcements", JSONArray(rows))
            .put("note", "공지 게시판 첫 쪽의 제목·날짜·작성자예요. body_opened=false인 글의 본문이 필요하면 announcement_id로 한 글씩 연다(열면 그 글 조회수가 1 오른다). 필요한 글만 연다.")
            .apply { if (listing.failed.isNotEmpty()) put("errors", JSONArray(listing.failed.map { "$it: $UNREADABLE" })) }
    }

    /** `etl_digest`용 Canvas 모양 공지(목록 + 이미 연 본문, 새로 열지 않음). */
    fun items(context: Context, token: String, courses: List<JSONObject>): List<JSONObject> {
        val site = site() ?: return emptyList()
        val cookie = runCatching { sessionStore(context, site).load() }.getOrNull() ?: throw SessionEnded(site.lmsName)
        val listing = list(context, site, token, cookie, courses.map { it.optLong("id") to it.str("name").orEmpty() }, LocalDate.now(EtlLogic.KST))
        if (listing.rows.isEmpty() && listing.failed.isNotEmpty()) throw EtlException("$UNREADABLE: ${listing.failed.joinToString(", ")}")
        val cache = bodies(context)
        return listing.rows.map { (r, cid) -> body(cache, r.id).let { b -> MoodleBoard.canvas(r, cid, b?.text, b?.postedAt) } }
    }

    private fun rowJson(r: MoodleBoard.Row, cid: Long, names: Map<Long, String>, b: Body?): JSONObject = JSONObject()
        .put("id", r.id)
        .put("course_id", cid)
        .put("course", names[cid] ?: cid.toString())
        .put("title", r.title)
        .put("posted", b?.postedAt?.let { EtlLogic.fmtKst(it) } ?: r.date?.toString() ?: JSONObject.NULL)
        .put("author", r.writer ?: JSONObject.NULL)
        .put("url", r.url)
        .put("body_opened", b != null)
        .apply { if (b != null) put("text", b.text.take(Queries.ANNOUNCEMENT_LIMIT)) }

    // ---- 읽기 ----------------------------------------------------------------------------

    private class Listing(val rows: List<Pair<MoodleBoard.Row, Long>>, val failed: List<String>)

    /** 과목마다 공지 게시판 목록 1쪽. 읽지 못한 과목은 [Listing.failed]. 세션 끝·토큰 거부는 던진다. */
    private fun list(context: Context, site: MoodleLogin.Site, token: String, cookie: String, courses: List<Pair<Long, String>>, today: LocalDate): Listing {
        val backend = MoodleBackend(token, site)
        val rows = mutableListOf<Pair<MoodleBoard.Row, Long>>()
        val failed = mutableListOf<String>()
        for ((cid, name) in courses) {
            try {
                for (b in MoodleBoard.noticeBoards(cid, backend.call("core_course_get_contents", "courseid" to "$cid"))) {
                    val url = b.url(site)
                    val got = MoodleBoard.list(html(context, site, url, cookie), url, site, today)
                    if (got == null) failed += name else rows += got.map { it to cid }
                }
            } catch (e: SessionEnded) {
                throw e
            } catch (e: EtlAuthException) {
                throw e
            } catch (_: EtlException) {
                failed += name
            }
        }
        return Listing(rows.distinctBy { it.first.id }, failed.distinct())
    }

    /** 글 하나를 열어 본문을 캐시에 남긴다. 연결 실패면 남기지 않고(다음에 다시) null, 그 밖의 실패는 빈 본문으로 남겨 다시 열지 않는다. */
    private fun open(context: Context, site: MoodleLogin.Site, cookie: String, row: MoodleBoard.Row, today: LocalDate): Body? {
        val article = try {
            MoodleBoard.article(html(context, site, row.url, cookie), today)
        } catch (e: SessionEnded) {
            throw e
        } catch (e: EtlException) {
            if (e.kind == "network" || e.kind == "timeout") return null
            null // 열었지만 못 읽음(오류 화면 등): 빈 본문으로 남겨 다시 GET하지 않는다
        }
        return remember(context, row.id, article)
    }

    /** GET 하나. 세션 끝이면 쿠키를 지우고 [SessionEnded], 2xx가 아니면 [EtlException]. */
    private fun html(context: Context, site: MoodleLogin.Site, url: String, cookie: String): String {
        if (!MoodleBoard.allowed(url, site)) throw EtlException("${site.lmsName}에서 허용하지 않은 주소예요", "forbidden")
        val (code, location, body) = try {
            EtlClient.gated { get(url, cookie) }
        } catch (e: IOException) {
            throw EtlException("${site.lmsName} 연결 실패(${e.javaClass.simpleName})", EtlClient.ioKind(e))
        }
        if (MoodleBoard.sessionEnded(code, location, body, url, site)) {
            val p = prefs(context)
            runCatching { CodexRunner.log.line(endedLine(site.id, p.getLong(KEY_SAVED_AT, 0), p.getLong(KEY_OK_AT, 0), System.currentTimeMillis())) }
            p.edit().remove(KEY_SAVED_AT).remove(KEY_OK_AT).apply()
            saveSession(context, site, null)
            throw SessionEnded(site.lmsName)
        }
        if (code !in 200..299 || body == null) throw EtlException("${site.lmsName} 게시판 응답 $code", "http-$code")
        prefs(context).edit().putLong(KEY_OK_AT, System.currentTimeMillis()).apply()
        return body
    }

    /** 세션이 끝났을 때 앱 로그 한 줄: 학교 ID와 시간만(쿠키·주소 없음). 시각을 모르면(이 기능 전 저장) "?". */
    internal fun endedLine(siteId: String, savedAt: Long, okAt: Long, now: Long): String {
        fun h(from: Long) = if (from > 0) "%.1fh".format(java.util.Locale.ROOT, (now - from) / 3_600_000.0) else "?"
        return "[LMS 공지] moodle session ended ($siteId): alive ${h(savedAt)}, last ok ${h(okAt)} before"
    }

    /** 리다이렉트를 따라가지 않는 GET. User-Agent는 기본값 그대로(위장하지 않는다). */
    private fun get(url: String, cookie: String): Triple<Int, String?, String?> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = EtlClient.CONNECT_TIMEOUT_MS
            c.readTimeout = EtlClient.READ_TIMEOUT_MS
            c.setRequestProperty("Cookie", cookie)
            c.setRequestProperty("Accept", "text/html")
            val code = c.responseCode
            val body = if (code in 200..299) c.inputStream.use { it.readNBytesCompat(MAX_PAGE) }.toString(Charsets.UTF_8) else null
            return Triple(code, c.getHeaderField("Location"), body)
        } finally {
            c.disconnect()
        }
    }

    // ---- 본문 캐시 -------------------------------------------------------------------------

    private class Body(val text: String, val postedAt: Instant?)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)

    private fun bodies(context: Context): JSONObject =
        runCatching { JSONObject(prefs(context).getString("bodies", null) ?: "{}") }.getOrDefault(JSONObject())

    private fun body(o: JSONObject, id: Long): Body? =
        o.optJSONObject("$id")?.let { Body(it.optString("t"), it.optLong("at").takeIf { at -> at > 0 }?.let(Instant::ofEpochMilli)) }

    @Synchronized
    private fun remember(context: Context, id: Long, a: MoodleBoard.Article?): Body {
        val o = bodies(context)
        o.put("$id", JSONObject().put("t", a?.text.orEmpty()).put("at", a?.postedAt?.toEpochMilli() ?: 0L).put("o", System.currentTimeMillis()))
        if (o.length() > MAX_BODIES) {
            o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("o") ?: 0L }.take(o.length() - MAX_BODIES).forEach { o.remove(it) }
        }
        prefs(context).edit().putString("bodies", o.toString()).apply()
        return Body(a?.text.orEmpty(), a?.postedAt)
    }
}

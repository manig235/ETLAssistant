package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 서강대학교 eClass(ILOS)를 Canvas 모양으로 돌려주는 응답기(2026-12-19). [EtlClient.lms]가 로그인 세션 쿠키마다 하나 만든다.
 * 앱이 부르는 Canvas 경로(과목·과제·공지·파일)를 ILOS 화면 요청으로 바꾸고, 모양은 [IlosParse]가 맞춘다. 표·규칙은 `docs/sogang.md`.
 *
 * - 요청은 [IlosLogin.HOST]에만, 경로·칸은 [POST_ALLOW]/[GET_ALLOW] 표에 있는 것만([allowed]). 이름에 쓰기 낱말이 든 경로와 활동 기록 핑은 표와 상관없이 막는다.
 *   ILOS 화면이 읽기에도 POST를 쓰므로 POST는 그 화면이 보내는 칸만 같은 값 모양으로 보낸다(CLAUDE.md 보안 규칙 예외 다섯).
 * - 쿠키는 이 호스트 요청에만, 리다이렉트는 따라가지 않는다(받기만 같은 호스트 안에서 직접 따라간다). 로그인 화면으로 보내는 응답은 [EtlAuthException].
 * - ILOS는 서버 세션에 "지금 강의실"을 둔다(`eclass_room2.acl`). 그래서 이 세션의 요청은 모두 한 잠금 안에서 차례로 보내고,
 *   과목 화면 요청은 그 과목에 들어간 뒤 같은 잠금 안에서 이어 보낸다(동시 도구 호출이 과목을 섞지 않게).
 * - 한 응답기(= 한 [EtlClient])는 [MAX_REQUESTS]번까지만 보낸다(넘으면 오류: 그 과목만 실패로 남고 다음 확인에서 이어 간다).
 *   과목 화면 묶음(들어가기·활동·공지)은 [COURSE_TTL] 동안, 과제 마감은 [detailStore]에 하루 넘게 둬서 한 시간 확인이 과목당 3번 정도로 끝나게 한다.
 * - 오류 문구에는 경로와 분류만 넣는다(쿠키·서버 글은 넣지 않는다).
 */
class IlosBackend(
    cookie: String,
    private val transport: Transport = HttpTransport,
    private val now: () -> Instant = Instant::now,
) : EtlBackend {

    /** HTTP 자리(시험에서 바꾼다). [url]은 늘 [IlosLogin.ORIGIN] 안이고 리다이렉트는 따라가지 않는다. */
    interface Transport {
        fun send(method: String, url: String, cookie: String, form: String?): Response
    }

    class Response(
        val code: Int, val location: String?, val contentType: String?, val setCookies: List<String>,
        val body: InputStream, private val onClose: () -> Unit = {},
    ) : Closeable {
        override fun close() {
            runCatching { body.close() }
            onClose()
        }
    }

    /** 과제 마감 같은 작은 기록을 프로세스 밖에 두는 곳(앱은 SharedPreferences, 시험은 메모리). 값은 JSON 글. */
    interface DetailStore {
        fun get(key: String): String?
        fun put(key: String, value: String)
    }

    private val session: Session = sessionFor(cookie)
    private val lms = IlosLogin.LMS_NAME
    private var sent = 0

    // ---- Canvas 경로 ------------------------------------------------------------------

    override fun get(pathAndQuery: String): Any {
        val path = pathAndQuery.substringBefore('?')
        if (!path.startsWith("/api/v1/")) throw missing(path)
        val query = pathAndQuery.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .map { dec(it.substringBefore('=')) to dec(it.substringAfter('=', "")) }
        val parts = path.removePrefix("/api/v1/").split('/').filter { it.isNotEmpty() }
        when {
            parts == listOf("users", "self") || parts == listOf("users", "self", "profile") -> {
                courses() // 세션 확인(메인 화면)
                return JSONObject().put("id", 0).put("name", JSONObject.NULL)
            }
            parts == listOf("courses") -> return JSONArray(courses().map(IlosParse::course))
            parts == listOf("announcements") -> return JSONArray(announcements(query))
            parts == listOf("calendar_events") || parts == listOf("users", "self", "upcoming_events") -> return JSONArray()
            parts.size == 2 && parts[0] == "files" -> return fileById(parts[1].toLongOrNull() ?: throw missing(path), null)
            parts.size < 2 || parts[0] != "courses" -> throw missing(path)
        }
        val course = courseById(parts[1].toLongOrNull() ?: throw missing(path)) ?: throw missing(path)
        val cid = IlosParse.stableId(course.kj)
        val tail = parts.drop(2)
        return when {
            tail.isEmpty() -> IlosParse.course(course)
            tail == listOf("assignments") -> JSONArray(assignments(course))
            tail.size >= 2 && tail[0] == "assignments" -> {
                val aid = tail[1].toLongOrNull() ?: throw missing(path)
                val act = courseData(course).activities.firstOrNull { it.isReport && IlosParse.stableId(it.num) == aid } ?: throw missing(path)
                val a = IlosParse.assignment(act, cid, detail(course, act, force = true), null)
                when (tail.drop(2)) {
                    emptyList<String>() -> a
                    listOf("submissions", "self") -> a.getJSONObject("submission")
                    else -> throw missing(path)
                }
            }
            tail == listOf("discussion_topics") -> JSONArray(courseNotices(course, null, null, MAX_BODIES))
            tail.size == 2 && tail[0] == "discussion_topics" -> {
                val id = tail[1].toLongOrNull() ?: throw missing(path)
                val row = courseData(course).notices.firstOrNull { IlosParse.stableId(it.num) == id } ?: throw missing(path)
                IlosParse.announcement(row, cid, noticeView(course, row))
            }
            tail == listOf("files") -> {
                val term = query.firstOrNull { it.first == "search_term" }?.second?.trim().orEmpty()
                JSONArray(files(course).filter { term.isEmpty() || it.optString("display_name").contains(term, ignoreCase = true) })
            }
            tail.size == 2 && tail[0] == "files" -> fileById(tail[1].toLongOrNull() ?: throw missing(path), course)
            tail == listOf("folders") || tail == listOf("modules") || tail == listOf("tabs") -> JSONArray()
            else -> throw missing(path)
        }
    }

    private fun missing(path: String) = EtlException("${lms}에서 지원하지 않는 경로예요: ${EtlClient.pathOnly(path)}", "http-404")

    // ---- 과목 -------------------------------------------------------------------------

    private fun courses(): List<IlosParse.Course> = session.cached("courses", COURSE_TTL) {
        val html = request("GET", IlosLogin.MAIN_PATH, null)
        IlosParse.courses(html).also { if (it.isEmpty() && "eclassRoom" !in html && "main_card" !in html) throw EtlException("$lms 메인 화면을 읽지 못했어요", "parse") }
    }

    private fun courseById(id: Long) = courses().firstOrNull { IlosParse.stableId(it.kj) == id }

    /** 한 과목의 활동·공지 목록. 들어가기와 두 목록을 한 잠금 안에서 받아 [COURSE_TTL] 동안 쓴다. */
    private class CourseData(val activities: List<IlosParse.Activity>, val notices: List<IlosParse.NoticeRow>, val noticeError: EtlException?)

    private fun courseData(c: IlosParse.Course): CourseData = session.cached("course:${c.kj}", COURSE_TTL) {
        inCourse(c) {
            val activities = listWithForm("/ilos/cls/st/activity/activity_list.acl", form("encoding" to "utf-8"),
                "/ilos/cls/st/activity/activity_form.acl", IlosParse::activities)
            // 공지는 따로 실패할 수 있다(과제까지 잃지 않게).
            var noticeError: EtlException? = null
            val notices = try {
                listWithForm("/ilos/cls/st/notice/notice_list.acl", form("display" to "$NOTICE_PAGE", "SCH_VALUE" to "", "ODR" to "", "encoding" to "utf-8"),
                    "/ilos/cls/st/notice/notice_list_form.acl", IlosParse::notices)
            } catch (e: EtlAuthException) { throw e } catch (e: EtlException) { noticeError = e; emptyList() }
            CourseData(activities, notices, noticeError)
        }
    }

    /** 목록 조각을 받고, 글도 "비었음" 표시도 없으면 그 목록 화면을 한 번 연 뒤 다시 받는다(화면이 목록 조건을 세션에 두는 경우). */
    private fun <T> listWithForm(path: String, form: String, formPath: String, parse: (String) -> List<T>): List<T> {
        val html = request("POST", path, form)
        val items = parse(html)
        if (items.isNotEmpty() || IlosParse.hasEmptyMarker(html)) return items
        request("GET", formPath, null)
        return parse(request("POST", path, form))
    }

    /** [c] 강의실에 들어가 [block]을 같은 잠금 안에서. 1분 안에 같은 과목에 들어갔으면 다시 들어가지 않는다. */
    private fun <T> inCourse(c: IlosParse.Course, block: () -> T): T = session.lock.withLock {
        val t = now().toEpochMilli()
        if (session.currentKj != c.kj || t - session.enteredAt > REENTER_MS) {
            session.currentKj = null
            val body = request("POST", "/ilos/cls/st/co/eclass_room2.acl",
                form("KJKEY" to c.kj, "returnData" to "json", "returnURI" to "/ilos/cls/st/submain/submain_form.acl", "encoding" to "utf-8"))
            IlosParse.enterError(body)?.let { throw EtlException("$lms 강의실에 들어가지 못했어요($it)", "forbidden") }
            session.currentKj = c.kj
            session.enteredAt = t
        }
        try {
            block()
        } catch (e: Exception) {
            session.currentKj = null // 도중에 실패하면 다음에는 다시 들어간다
            throw e
        }
    }

    // ---- 과제 -------------------------------------------------------------------------

    private fun assignments(c: IlosParse.Course): List<JSONObject> {
        val data = courseData(c)
        val cid = IlosParse.stableId(c.kj)
        val reports = data.activities.filter { it.isReport }
        val need = reports.filter { needsDetail(it) }
        val fetched = if (need.isEmpty()) emptyMap() else inCourse(c) { need.associate { it.num to detail(c, it, force = true) } }
        return reports.map { a -> IlosParse.assignment(a, cid, fetched[a.num] ?: session.details[a.num], storedDue(a.num)) }
    }

    /** 마감을 다시 읽을 과제: 기록이 없거나, 하루 넘었고 마감을 모르거나 아직 지나지 않은 것. */
    private fun needsDetail(a: IlosParse.Activity): Boolean {
        val rec = detailStore?.get(storeKey(a.num))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return true
        val age = now().toEpochMilli() - rec.optLong("at")
        val due = rec.optLong("due", 0L)
        return age > DETAIL_TTL_MS && (due == 0L || due > now().toEpochMilli() - 86_400_000L)
    }

    private fun storedDue(num: String): Instant? = detailStore?.get(storeKey(num))?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?.optLong("due", 0L)?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    private fun storeKey(num: String) = "rt:$num"

    /** 과제 보기 화면(같은 잠금 안, 그 과목에 들어간 뒤). 마감은 [detailStore]에 남긴다. */
    private fun detail(c: IlosParse.Course, a: IlosParse.Activity, force: Boolean): IlosParse.Detail? {
        if (!force) session.details[a.num]?.let { return it }
        return inCourse(c) {
            val d = IlosParse.report(request("GET", "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=${enc(a.num)}&encoding=utf-8", null))
            session.details[a.num] = d
            detailStore?.put(storeKey(a.num), JSONObject().put("due", d.due?.toEpochMilli() ?: 0L).put("at", now().toEpochMilli()).toString())
            d
        }
    }

    // ---- 공지 -------------------------------------------------------------------------

    /** Canvas `announcements?context_codes[]=course_N&start_date&end_date`: 그 과목들의 공지 목록 첫 쪽, 기간 안의 것만. 본문은 새것부터 [MAX_BODIES]개까지만 연다. */
    private fun announcements(query: List<Pair<String, String>>): List<JSONObject> {
        val ids = query.filter { it.first == "context_codes[]" }.mapNotNull { it.second.removePrefix("course_").toLongOrNull() }.toSet()
        val start = query.firstOrNull { it.first == "start_date" }?.second?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val end = query.firstOrNull { it.first == "end_date" }?.second?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val list = courses().filter { ids.isEmpty() || IlosParse.stableId(it.kj) in ids }
        // 지금 들어가 있는 과목부터(다시 들어가기 한 번 아낌).
        val ordered = list.sortedBy { if (it.kj == session.currentKj) 0 else 1 }
        var budget = MAX_BODIES
        return ordered.flatMap { c -> courseNotices(c, start, end, budget).also { rows -> budget -= rows.count { it.optBoolean("body_opened") } } }
    }

    private fun courseNotices(c: IlosParse.Course, start: LocalDate?, end: LocalDate?, bodies: Int): List<JSONObject> {
        val data = courseData(c)
        data.noticeError?.let { throw it }
        val cid = IlosParse.stableId(c.kj)
        val rows = data.notices.filter { n ->
            val d = n.postedAt?.atZone(EtlLogic.KST)?.toLocalDate() ?: return@filter true
            (start == null || !d.isBefore(start)) && (end == null || !d.isAfter(end))
        }
        val open = rows.sortedByDescending { it.postedAt ?: Instant.MAX }.filter { session.notices[it.num] == null }.take(maxOf(0, bodies)).map { it.num }.toSet()
        if (open.isNotEmpty()) inCourse(c) { for (n in rows) if (n.num in open) noticeView(c, n) }
        return rows.map { IlosParse.announcement(it, cid, session.notices[it.num]) }
    }

    /** 공지 본문(같은 잠금 안, 그 과목에 들어간 뒤). 확인 버튼(`notice_confirm.acl`)은 누르지 않는다. */
    private fun noticeView(c: IlosParse.Course, n: IlosParse.NoticeRow): IlosParse.NoticeView = session.notices[n.num] ?: inCourse(c) {
        IlosParse.notice(request("POST", "/ilos/cls/st/notice/notice_view_pop.acl", form("ARTL_NUM" to n.num, "encoding" to "utf-8")))
            .also { session.notices[n.num] = it }
    }

    // ---- 파일 -------------------------------------------------------------------------

    /**
     * 과목 파일: 첨부가 있다고 표시된 활동(최근 주차부터 [MAX_FILE_ITEMS]개)의 보기 화면 → 첨부 목록. 과제는 관찰한 `report_view_form.acl`,
     * 강의자료는 같은 모양으로 짐작한 [MATERIAL_VIEW](처음 실패하면 이 세션에서는 강의자료를 건너뛴다).
     */
    private fun files(c: IlosParse.Course): List<JSONObject> = session.cached("files:${c.kj}", FILES_TTL) {
        val items = courseData(c).activities.filter { it.attachments > 0 && (it.isReport || it.type == "lecture_material") }
            .sortedByDescending { it.week ?: 0 }.take(MAX_FILE_ITEMS)
        val out = mutableListOf<JSONObject>()
        inCourse(c) {
            for (a in items) {
                if (!a.isReport && session.materialViewBroken) continue
                val view = try {
                    if (a.isReport) request("GET", "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=${enc(a.num)}&encoding=utf-8", null)
                    else request("GET", "$MATERIAL_VIEW?ARTL_NUM=${enc(a.num)}&encoding=utf-8", null)
                } catch (e: EtlAuthException) { throw e } catch (e: EtlException) {
                    if (!a.isReport) session.materialViewBroken = true
                    continue
                }
                val params = IlosParse.efileParams(view)
                if (params == null) {
                    if (!a.isReport) session.materialViewBroken = true
                    continue
                }
                val listed = IlosParse.efiles(request("POST", "/ilos/cls/st/co/efile_list.acl", form(*(params.fields + ("encoding" to "utf-8")).toList().toTypedArray())))
                for (f in listed) {
                    val id = IlosParse.stableId(f.fileSeq ?: f.path)
                    session.fileCourse[id] = c.kj
                    out += IlosParse.file(f, id, (if (a.isReport) "과제" else "강의자료") + (a.week?.let { " ${it}주차" } ?: "") + ": " + a.title)
                }
            }
        }
        out.distinctBy { it.optLong("id") }.also { list -> for (f in list) session.files[f.optLong("id")] = f }
    }

    private fun fileById(id: Long, course: IlosParse.Course?): JSONObject {
        session.files[id]?.let { return it }
        val c = course ?: session.fileCourse[id]?.let { kj -> courses().firstOrNull { it.kj == kj } }
            ?: throw EtlException("$lms 파일 $id 을(를) 찾지 못했어요. etl_files로 과목 파일을 먼저 보고 course_id와 함께 넘기세요", "http-404")
        return files(c).firstOrNull { it.optLong("id") == id } ?: throw EtlException("$lms 파일 $id 을(를) 찾지 못했어요", "http-404")
    }

    /** 첨부 받기(`/ilos/co/efile_download.acl?…`, GET). 그 파일의 과목에 들어간 뒤 받고, 같은 호스트 안 리다이렉트만 따라간다. */
    override fun download(rawUrl: String, out: OutputStream, maxBytes: Long): EtlClient.Download {
        var path = IlosParse.downloadPath(rawUrl) ?: throw EtlException("$lms 첨부 주소만 받을 수 있어요")
        val kj = session.files.values.firstOrNull { it.optString("url") == IlosLogin.ORIGIN + path }?.let { session.fileCourse[it.optLong("id")] }
        val course = kj?.let { k -> courses().firstOrNull { it.kj == k } }
        val run: () -> EtlClient.Download = run@{
            repeat(EtlClient.MAX_REDIRECTS + 1) {
                open("GET", path, null).use { r ->
                    if (r.code in 300..399) {
                        val next = r.location?.let { loc -> runCatching { URI(IlosLogin.ORIGIN + path).resolve(loc.trim()) }.getOrNull() }
                            ?: throw EtlException("리다이렉트 위치가 없어요: ${IlosParse.DOWNLOAD_PATH}")
                        if (IlosParse.sessionEnded(r.code, next.toString(), null)) throw ended(path)
                        if (!next.scheme.equals("https", true) || !next.host.equals(IlosLogin.HOST, true) || next.rawUserInfo != null)
                            throw EtlException("$lms 밖으로 넘어가서 받기를 멈췄어요: ${IlosParse.DOWNLOAD_PATH}")
                        path = (next.rawPath ?: "/") + (next.rawQuery?.let { "?$it" } ?: "")
                        return@repeat // 다음 요청도 [open]이 허용 표로 다시 거른다
                    }
                    if (r.code !in 200..299) throw EtlException("다운로드 실패(${r.code}): ${IlosParse.DOWNLOAD_PATH}", "http-${r.code}")
                    var input = r.body
                    // 받기 대신 오류 화면(알림 스크립트)이나 로그인 화면이 오면 파일로 저장하지 않는다.
                    if (r.contentType?.lowercase()?.startsWith("text/html") == true) {
                        val head = input.readNBytesCompat(MAX_HTML_PEEK)
                        val text = head.toString(Charsets.UTF_8)
                        if (IlosParse.sessionEnded(200, null, text)) throw ended(path)
                        if ("alert(" in text || "history.back" in text) throw EtlException("$lms 가 이 파일을 내주지 않았어요", "http-403")
                        input = java.io.SequenceInputStream(ByteArrayInputStream(head), input)
                    }
                    return@run copy(input, out, maxBytes)
                }
            }
            throw EtlException("리다이렉트가 너무 많아요: ${IlosParse.DOWNLOAD_PATH}")
        }
        return if (course != null) inCourse(course) { run() } else session.lock.withLock { run() }
    }

    private fun copy(input: InputStream, out: OutputStream, maxBytes: Long): EtlClient.Download {
        val md = MessageDigest.getInstance("SHA-256")
        var n = 0L
        try {
            val buf = ByteArray(1 shl 16)
            while (true) {
                val k = input.read(buf)
                if (k < 0) break
                n += k
                if (n > maxBytes) throw EtlException("파일이 ${maxBytes shr 20}MB보다 커요")
                md.update(buf, 0, k)
                out.write(buf, 0, k)
            }
        } catch (e: IOException) {
            throw EtlException("다운로드 실패: ${IlosParse.DOWNLOAD_PATH} (${e.javaClass.simpleName})", EtlClient.ioKind(e))
        }
        return EtlClient.Download(n, md.digest().joinToString("") { "%02x".format(it) })
    }

    // ---- HTTP ------------------------------------------------------------------------

    private fun ended(path: String) = EtlAuthException("$lms 로그인이 만료됐어요. 앱에서 다시 로그인해야 해요 [${path.substringBefore('?')}]")

    /** 글로 받는 요청 하나(화면·조각·JSON). 세션 끝이면 [EtlAuthException]. */
    private fun request(method: String, pathAndQuery: String, form: String?): String {
        val shown = pathAndQuery.substringBefore('?')
        open(method, pathAndQuery, form).use { r ->
            if (r.code in 300..399) {
                if (IlosParse.sessionEnded(r.code, r.location, null)) throw ended(shown)
                throw EtlException("$lms 요청이 다른 곳으로 넘어갔어요: $shown", "http-${r.code}")
            }
            val bytes = try { r.body.readNBytesCompat(MAX_BODY + 1) } catch (e: IOException) {
                throw EtlException("$lms 응답 읽기 실패: $shown (${e.javaClass.simpleName})", EtlClient.ioKind(e))
            }
            if (bytes.size > MAX_BODY) throw EtlException("$lms 응답이 너무 커요: $shown", "parse")
            val text = bytes.toString(Charsets.UTF_8)
            if (IlosParse.sessionEnded(r.code, null, text)) throw ended(shown)
            if (r.code !in 200..299) throw EtlException("$lms 요청 실패(${r.code}): $shown", "http-${r.code}")
            return text
        }
    }

    /** 허용 표 확인 → 이 세션의 잠금 안에서 보낸다. 받은 쿠키는 이 세션에 합친다. */
    private fun open(method: String, pathAndQuery: String, form: String?): Response {
        val fields = form?.split('&')?.filter { it.isNotEmpty() }?.map { dec(it.substringBefore('=')) }?.toSet().orEmpty()
        if (!allowed(method, pathAndQuery, fields)) throw EtlException("${lms}에 허용하지 않은 요청이에요: $method ${pathAndQuery.substringBefore('?')}", "forbidden")
        return session.lock.withLock {
            if (++sent > MAX_REQUESTS) throw EtlException("$lms 에 한 번에 보내는 요청이 많아 멈췄어요. 잠시 뒤 다시 시도하세요", "budget")
            val r = try {
                transport.send(method, IlosLogin.ORIGIN + pathAndQuery, session.cookieHeader(), form)
            } catch (e: IOException) {
                session.currentKj = null
                throw EtlException("$lms 연결 실패: ${pathAndQuery.substringBefore('?')} (${e.javaClass.simpleName})", EtlClient.ioKind(e))
            }
            session.merge(r.setCookies)
            r
        }
    }

    // ---- 세션 -------------------------------------------------------------------------

    /** 한 로그인 세션(쿠키)의 잠금·지금 강의실·짧은 기억. 같은 프로세스의 응답기들이 나눠 쓴다. */
    internal class Session(cookie: String) {
        val lock = ReentrantLock()
        @Volatile var currentKj: String? = null
        @Volatile var enteredAt = 0L
        @Volatile var materialViewBroken = false
        private val jar = LinkedHashMap<String, String>().apply {
            for (part in cookie.split(';')) {
                val eq = part.indexOf('=')
                if (eq > 0) put(part.substring(0, eq).trim(), part.substring(eq + 1).trim())
            }
        }
        val details = ConcurrentHashMap<String, IlosParse.Detail>()
        val notices = ConcurrentHashMap<String, IlosParse.NoticeView>()
        val files = ConcurrentHashMap<Long, JSONObject>()
        val fileCourse = ConcurrentHashMap<Long, String>()
        private val cache = ConcurrentHashMap<String, Pair<Long, Any>>()

        @Synchronized fun cookieHeader(): String = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }

        /** 응답의 `Set-Cookie`를 합친다(세션 쿠키가 바뀌면 다음 요청부터 새 값, 바뀐 것은 [onCookieChange]로 저장). */
        fun merge(setCookies: List<String>) {
            if (setCookies.isEmpty()) return
            val changed = synchronized(this) {
                var changed = false
                for (sc in setCookies) {
                    val pair = sc.substringBefore(';')
                    val eq = pair.indexOf('=')
                    if (eq <= 0) continue
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (!COOKIE_NAME.matches(name) || !COOKIE_VALUE.matches(value)) continue
                    val expired = Regex("max-age\\s*=\\s*0\\b|expires\\s*=\\s*thu, 01 jan 1970", RegexOption.IGNORE_CASE).containsMatchIn(sc)
                    if (expired) { if (jar.remove(name) != null) changed = true } else if (jar.put(name, value) != value) changed = true
                }
                changed
            }
            if (changed) runCatching { onCookieChange?.invoke(cookieHeader()) }
        }

        @Suppress("UNCHECKED_CAST")
        fun <T : Any> cached(key: String, ttlMs: Long, load: () -> T): T {
            val t = System.currentTimeMillis()
            cache[key]?.let { (at, v) -> if (t - at < ttlMs) return v as T }
            return load().also { cache[key] = t to it }
        }

        fun clear() {
            cache.clear(); details.clear(); notices.clear(); files.clear(); fileCourse.clear(); currentKj = null
        }
    }

    companion object {
        /**
         * POST 허용 표: 경로 → 보내도 되는 칸(ILOS 화면이 보내는 칸, 2026-12-19 관찰 보고서). 모두 읽기 조각이다.
         * 할 일(`/ilos/mp/todo_list.acl`)은 관찰한 응답이 빈 목록뿐이라 모양을 몰라 넣지 않았다.
         */
        val POST_ALLOW: Map<String, Set<String>> = mapOf(
            "/ilos/cls/st/co/eclass_room2.acl" to setOf("KJKEY", "returnData", "returnURI", "encoding"),
            "/ilos/cls/st/activity/activity_list.acl" to setOf("encoding"),
            "/ilos/cls/st/notice/notice_list.acl" to setOf("display", "SCH_VALUE", "ODR", "encoding"),
            "/ilos/cls/st/notice/notice_view_pop.acl" to setOf("ARTL_NUM", "encoding"),
            "/ilos/cls/st/co/efile_list.acl" to setOf("ud", "ky", "pf_st_flag", "CONTENT_SEQ", "TURNITIN_SEQ", "encoding"),
        )

        /** 강의자료 보기 화면(짐작: 과제 `report/report_view_form.acl`과 같은 모양, 관찰 전). */
        const val MATERIAL_VIEW = "/ilos/cls/st/lecture_material/lecture_material_view_form.acl"

        /** GET 허용 경로(쿼리는 아무 값이나, 화면·받기만). */
        val GET_ALLOW: Set<String> = setOf(
            IlosLogin.MAIN_PATH, "/ilos/cls/st/activity/activity_form.acl", "/ilos/cls/st/notice/notice_list_form.acl",
            "/ilos/cls/st/report/report_view_form.acl", MATERIAL_VIEW, IlosParse.DOWNLOAD_PATH,
        )

        /** 경로 조각에 이 낱말이 들어 있으면 표에 있어도 보내지 않는다(쓰기·읽음 표시·활동 기록·쪽지·로그아웃). */
        val FORBIDDEN_WORDS = listOf(
            "insert", "update", "delete", "save", "write", "submit", "regist", "upload", "modify", "remove", "confirm", "continue",
            "send", "reply", "fwd", "autosave", "logout", "login", "msg", "message", "cmmt", "mark", "check",
        )

        /** 활동 기록(머문 시간) 핑. 화면이 보내지만 앱은 보내지 않는다. */
        const val KEEPALIVE = "/ilos/co/activity_continue_update.acl"

        /** 이 요청을 보내도 되는가: 이 호스트 경로, 허용 표의 경로·칸, 쓰기 낱말 없음. */
        fun allowed(method: String, pathAndQuery: String, fields: Set<String>): Boolean {
            val path = pathAndQuery.substringBefore('?')
            if (!path.startsWith("/ilos/") || ".." in path || "//" in path || path == KEEPALIVE) return false
            val lower = path.lowercase()
            if (FORBIDDEN_WORDS.any { it in lower }) return false
            return when (method) {
                "POST" -> POST_ALLOW[path]?.containsAll(fields) == true
                "GET" -> path in GET_ALLOW && fields.isEmpty()
                else -> false
            }
        }

        const val MAX_REQUESTS = 40
        const val COURSE_TTL = 5 * 60_000L
        const val FILES_TTL = 30 * 60_000L
        const val DETAIL_TTL_MS = 24 * 3_600_000L
        const val REENTER_MS = 60_000L
        const val MAX_BODIES = 5
        const val MAX_FILE_ITEMS = 12
        const val NOTICE_PAGE = 20
        private const val MAX_BODY = 4 * 1024 * 1024
        private const val MAX_HTML_PEEK = 64 * 1024

        private val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,100}")
        private val COOKIE_VALUE = Regex("[\\u0021-\\u007e&&[^;,\\\\]]{0,4096}")

        /** 과제 마감 기록(앱 시작 때 `SchoolMode`가 꽂는다). null이면 프로세스 안에서만 기억한다. */
        @Volatile var detailStore: DetailStore? = null

        /** 서버가 세션 쿠키를 바꿨을 때 저장할 곳(앱 시작 때 `SchoolMode`가 꽂는다). */
        @Volatile var onCookieChange: ((String) -> Unit)? = null

        private val sessions = ConcurrentHashMap<String, Session>()

        /** 쿠키(로그인 세션)마다 하나. 다른 로그인으로 바뀌면 예전 세션을 버린다. */
        internal fun sessionFor(cookie: String): Session {
            val key = MessageDigest.getInstance("SHA-256").digest(cookie.toByteArray()).joinToString("") { "%02x".format(it) }
            sessions[key]?.let { return it }
            synchronized(sessions) {
                sessions[key]?.let { return it }
                // 한 프로세스에는 지금 로그인 하나만 둔다(다시 로그인하거나 서버가 쿠키를 바꿔 저장값이 달라지면 새로 시작).
                sessions.clear()
                return Session(cookie).also { sessions[key] = it }
            }
        }

        /** 로그인을 바꾸거나 끊을 때(시험에서도). */
        fun reset() = synchronized(sessions) { sessions.clear() }

        fun form(vararg fields: Pair<String, String>): String = fields.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }

    /** 실제 HTTP. 리다이렉트를 따라가지 않고 eTL과 같은 시간 제한. 쿠키는 [IlosLogin.ORIGIN] 주소에만 붙인다. */
    object HttpTransport : Transport {
        override fun send(method: String, url: String, cookie: String, form: String?): Response {
            require(url.startsWith(IlosLogin.ORIGIN + "/")) // 쿠키는 이 호스트에만
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = EtlClient.CONNECT_TIMEOUT_MS
                c.readTimeout = if (url.contains(IlosParse.DOWNLOAD_PATH)) EtlClient.DOWNLOAD_READ_TIMEOUT_MS else EtlClient.READ_TIMEOUT_MS
                c.requestMethod = method
                if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
                if (form != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    c.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                    c.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                }
                val code = c.responseCode
                val body = (if (code >= 400) c.errorStream else c.inputStream) ?: ByteArrayInputStream(ByteArray(0))
                val setCookies = c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }
                return Response(code, c.getHeaderField("Location"), c.contentType, setCookies, body) { c.disconnect() }
            } catch (e: IOException) {
                c.disconnect()
                throw e
            }
        }
    }
}

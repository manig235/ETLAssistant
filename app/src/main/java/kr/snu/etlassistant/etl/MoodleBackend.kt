package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 학교 Moodle(연세대 LearnUs 등)을 Canvas 모양으로 돌려주는 응답기(2026-12-05). [EtlClient.lms]가 토큰마다 하나 만든다.
 * 앱이 쓰는 Canvas 경로를 Moodle 웹서비스(REST, 읽기 함수만)로 바꾸고, 모양은 [MoodleCanvas]가 맞춘다.
 *
 * - 부르는 함수는 [ALLOWED]만, 이름에 쓰기 낱말([FORBIDDEN_WORDS])이 들어 있으면 한 번 더 막는다(요청을 보내기 전).
 * - 토큰은 REST 본문(`wstoken`)과 이 사이트 안의 파일 주소(`token=`)에만 넣는다. 오류 문구에는 함수 이름·경로·분류만.
 * - REST 요청은 eTL과 같은 동시 요청 한도([EtlClient.gated]) 안에서 보낸다.
 * - 공지·일정·모듈 같은 Canvas 경로는 빈 목록, 모르는 경로는 `http-404`. 공지는 [MoodleNotices]가 웹 세션으로 홈·비서에서만 따로 읽는다
 *   (그래서 백그라운드 확인 작업의 공지 조회는 늘 비어 있고, 새 공지 알림이 없다).
 */
class MoodleBackend(
    private val token: String,
    private val site: MoodleLogin.Site,
    private val transport: Transport = HttpTransport,
) : EtlBackend {

    /** HTTP 자리(시험에서 바꾼다). 리다이렉트는 따라가지 않는다. */
    interface Transport {
        /** form 본문으로 POST하고 (상태, 본문)을 돌려준다. */
        fun post(url: String, form: String): Pair<Int, String>
        fun get(url: String): Response
    }

    class Response(val code: Int, val location: String?, val contentType: String?, val body: InputStream, private val onClose: () -> Unit = {}) : Closeable {
        override fun close() {
            runCatching { body.close() }
            onClose()
        }
    }

    private val lms = site.lmsName
    @Volatile private var siteInfo: JSONObject? = null
    @Volatile private var courseList: List<JSONObject>? = null
    private val contents = ConcurrentHashMap<Long, Any>()

    // ---- Canvas 경로 ----------------------------------------------------------------

    override fun get(pathAndQuery: String): Any {
        val path = pathAndQuery.substringBefore('?')
        val query = pathAndQuery.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }
        val parts = path.removePrefix("/api/v1/").split('/').filter { it.isNotEmpty() }
        if (!path.startsWith("/api/v1/")) throw missing(path)
        if (parts == listOf("users", "self") || parts == listOf("users", "self", "profile")) {
            val me = siteInfo()
            return JSONObject().put("id", me.optLong("userid")).put("name", me.optString("fullname")).put("short_name", me.optString("firstname"))
        }
        if (parts == listOf("courses")) return JSONArray(courses())
        if (parts == listOf("announcements") || parts == listOf("calendar_events")) return JSONArray()
        if (parts.size == 2 && parts[0] == "files") return fileById(parts[1].toLongOrNull() ?: throw missing(path), null)
        if (parts.size < 2 || parts[0] != "courses") throw missing(path)
        val cid = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: throw missing(path)
        val tail = parts.drop(2)
        return when {
            tail.isEmpty() -> courses().firstOrNull { it.optLong("id") == cid } ?: throw missing(path)
            tail == listOf("assignments") -> JSONArray(assignments(cid))
            tail.size >= 2 && tail[0] == "assignments" -> {
                val a = assignments(cid).firstOrNull { it.optLong("id") == tail[1].toLongOrNull() } ?: throw missing(path)
                when (tail.drop(2)) {
                    emptyList<String>() -> a
                    listOf("submissions", "self") -> a.getJSONObject("submission")
                    else -> throw missing(path)
                }
            }
            tail == listOf("files") -> JSONArray(courseFiles(cid).filter { f ->
                val term = query["search_term"]?.trim().orEmpty()
                term.isEmpty() || f.optString("display_name").contains(term, ignoreCase = true)
            })
            tail.size == 2 && tail[0] == "files" -> fileById(tail[1].toLongOrNull() ?: throw missing(path), cid)
            tail == listOf("folders") -> JSONArray(MoodleCanvas.folders(contents(cid)))
            tail == listOf("grade_items") ->
                MoodleCanvas.gradebook(MoodleCanvas.gradeItems(call("gradereport_user_get_grade_items", "courseid" to "$cid", "userid" to "${userId()}")))
            tail == listOf("modules") || tail == listOf("tabs") -> JSONArray()
            else -> throw missing(path)
        }
    }

    private fun missing(path: String) = EtlException("${lms}에서 지원하지 않는 경로예요: ${EtlClient.pathOnly(path)}", "http-404")

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun siteInfo(): JSONObject = siteInfo ?: synchronized(this) {
        siteInfo ?: (call("core_webservice_get_site_info") as? JSONObject ?: throw parseError("core_webservice_get_site_info")).also { siteInfo = it }
    }

    private fun userId(): Long = siteInfo().optLong("userid").takeIf { it > 0 } ?: throw parseError("core_webservice_get_site_info")

    private fun courses(): List<JSONObject> = courseList ?: synchronized(this) {
        courseList ?: run {
            val raw = call("core_enrol_get_users_courses", "userid" to "${userId()}") as? JSONArray ?: throw parseError("core_enrol_get_users_courses")
            val grades = soft { MoodleCanvas.overviewGrades(call("gradereport_overview_get_course_grades")) }.orEmpty()
            (0 until raw.length()).mapNotNull { raw.optJSONObject(it) }.filter { it.optLong("id") > 0 }
                .map { MoodleCanvas.course(it, grades[it.optLong("id")], site) }
        }.also { courseList = it }
    }

    // shortcut: 과제마다 submission_status 조회, 실측이 느리면 action events로 미제출만 거르기
    private fun assignments(cid: Long): List<JSONObject> {
        val res = call("mod_assign_get_assignments", "courseids[0]" to "$cid") as? JSONObject ?: throw parseError("mod_assign_get_assignments")
        val list = (0 until (res.optJSONArray("courses")?.length() ?: 0)).mapNotNull { res.optJSONArray("courses")?.optJSONObject(it) }
            .filter { it.optLong("id") == cid }.flatMap { c -> c.optJSONArray("assignments").let { a -> (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) } } }
        if (list.isEmpty()) return emptyList()
        val items = soft { MoodleCanvas.gradeItems(call("gradereport_user_get_grade_items", "courseid" to "$cid", "userid" to "${userId()}")) }.orEmpty()
        // 제출 상태를 못 읽은 과제를 미제출로 보면 누락 알림이 잘못 가므로, 실패는 과목 전체 실패로 둔다.
        return list.map { a ->
            val status = call("mod_assign_get_submission_status", "assignid" to "${a.optLong("id")}") as? JSONObject
            MoodleCanvas.assignment(a, cid, items, status, site)
        }
    }

    private fun contents(cid: Long): Any = contents[cid] ?: call("core_course_get_contents", "courseid" to "$cid").also { contents[cid] = it }

    private fun courseFiles(cid: Long): List<JSONObject> = MoodleCanvas.files(contents(cid))

    /** 파일 ID(cmid×1000+순번)로 파일 하나. 과목을 모르면 모듈로 과목을 찾는다. */
    private fun fileById(fid: Long, cid: Long?): JSONObject {
        val course = cid ?: (call("core_course_get_course_module", "cmid" to "${MoodleCanvas.cmidOf(fid)}") as? JSONObject)
            ?.optJSONObject("cm")?.optLong("course")?.takeIf { it > 0 }
            ?: throw EtlException("$lms 파일 $fid 을(를) 찾지 못했어요", "http-404")
        return courseFiles(course).firstOrNull { it.optLong("id") == fid } ?: throw EtlException("$lms 파일 $fid 을(를) 찾지 못했어요", "http-404")
    }

    /** 실패해도 나머지는 만든다(토큰 거부는 그대로 던진다). */
    private fun <T> soft(block: () -> T): T? = try {
        block()
    } catch (e: EtlAuthException) {
        throw e
    } catch (_: EtlException) {
        null
    }

    // ---- REST -----------------------------------------------------------------------

    private fun parseError(function: String) = EtlException("$lms 응답을 읽지 못했어요: $function", "parse")

    /** 읽기 함수 하나를 부른다. 허용 목록 밖이거나 쓰기 낱말이 있으면 보내지 않는다. */
    internal fun call(function: String, vararg args: Pair<String, String>): Any {
        if (!allowed(function)) throw EtlException("${lms}에서 허용하지 않은 요청이에요: $function", "forbidden")
        val form = (listOf("wstoken" to token, "wsfunction" to function) + args).joinToString("&") { (k, v) -> MoodleLogin.enc(k) + "=" + MoodleLogin.enc(v) }
        val (code, body) = try {
            EtlClient.gated { transport.post(site.restUrl, form) }
        } catch (e: IOException) {
            throw EtlException("$lms 연결 실패: $function (${e.javaClass.simpleName})", EtlClient.ioKind(e))
        }
        if (code !in 200..299) throw EtlException("$lms 요청 실패($code): $function", "http-$code")
        val json = try {
            JSONTokener(body.trim()).nextValue().takeIf { it is JSONObject || it is JSONArray }
        } catch (_: JSONException) {
            null
        } ?: throw parseError(function)
        MoodleCanvas.moodleError(json, function, lms)?.let { throw it }
        return json
    }

    // ---- 파일 받기 ----------------------------------------------------------------------

    /**
     * 이 사이트의 파일 주소만 받는다. 토큰은 사이트 안 주소에만 붙이고, 사이트 안 리다이렉트는 [EtlClient.MAX_REDIRECTS]번까지
     * 다시 붙여 따라가며, 사이트 밖으로 가면 멈춘다.
     */
    override fun download(rawUrl: String, out: OutputStream, maxBytes: Long): EtlClient.Download {
        var url = MoodleCanvas.webserviceUrl(rawUrl, site) ?: rawUrl
        var shown = site.uri(url)?.rawPath ?: throw EtlException("$lms 밖의 파일 주소는 받지 않아요")
        repeat(EtlClient.MAX_REDIRECTS + 1) {
            val target = MoodleCanvas.withToken(url, token, site) ?: throw EtlException("$lms 밖으로 넘어가서 받기를 멈췄어요: $shown")
            val r = try {
                transport.get(target)
            } catch (e: IOException) {
                throw EtlException("다운로드 실패: $shown (${e.javaClass.simpleName})", EtlClient.ioKind(e))
            }
            r.use {
                if (r.code in 300..399) {
                    val next = r.location?.let { loc -> runCatching { URI(url).resolve(loc.trim()).toString() }.getOrNull() }
                        ?: throw EtlException("리다이렉트 위치가 없어요: $shown")
                    url = MoodleCanvas.webserviceUrl(next, site) ?: next
                    shown = site.uri(url)?.rawPath ?: throw EtlException("$lms 밖으로 넘어가서 받기를 멈췄어요: $shown")
                    return@repeat
                }
                if (r.code !in 200..299) {
                    errorIn(r.body)?.let { throw it }
                    throw EtlException("다운로드 실패(${r.code}): $shown", "http-${r.code}")
                }
                // 토큰 거부 같은 오류는 200 + JSON으로 오기도 한다. JSON이면 앞부분을 보고 판정한다.
                var input = r.body
                if (r.contentType?.lowercase()?.startsWith("application/json") == true) {
                    val head = input.readNBytesCompat(MAX_ERROR_BODY + 1)
                    if (head.size <= MAX_ERROR_BODY) errorIn(ByteArrayInputStream(head))?.let { throw it }
                    input = java.io.SequenceInputStream(ByteArrayInputStream(head), input)
                }
                return copy(input, out, maxBytes, shown)
            }
        }
        throw EtlException("리다이렉트가 너무 많아요: $shown")
    }

    private fun errorIn(body: InputStream): EtlException? = try {
        val text = body.readNBytesCompat(MAX_ERROR_BODY).toString(Charsets.UTF_8)
        MoodleCanvas.moodleError(JSONTokener(text.trim()).nextValue(), "file", lms)
    } catch (_: Exception) {
        null
    }

    private fun copy(input: InputStream, out: OutputStream, maxBytes: Long, shown: String): EtlClient.Download {
        val md = MessageDigest.getInstance("SHA-256")
        var n = 0L
        try {
            val buf = ByteArray(1 shl 16)
            while (true) {
                val k = input.read(buf)
                if (k < 0) break
                n += k
                if (n > maxBytes) throw EtlException("파일이 ${maxBytes shr 20}MB보다 커요: $shown")
                md.update(buf, 0, k)
                out.write(buf, 0, k)
            }
        } catch (e: IOException) {
            throw EtlException("다운로드 실패: $shown (${e.javaClass.simpleName})", EtlClient.ioKind(e))
        }
        return EtlClient.Download(n, md.digest().joinToString("") { "%02x".format(it) })
    }

    companion object {
        /** 부르는 웹서비스 함수(읽기만). */
        val ALLOWED = setOf(
            "core_webservice_get_site_info", "core_enrol_get_users_courses", "mod_assign_get_assignments", "mod_assign_get_submission_status",
            "core_course_get_contents", "core_course_get_course_module", "gradereport_overview_get_course_grades", "gradereport_user_get_grade_items",
        )

        /** 함수 이름의 `_` 조각에 이 낱말이 있으면 허용 목록에 있어도 보내지 않는다(쓰기·읽음 표시). */
        val FORBIDDEN_WORDS = setOf(
            "save", "submit", "add", "delete", "create", "set", "send", "update", "remove", "view", "trigger", "mark", "start", "process", "copy",
        )

        fun allowed(function: String): Boolean = function in ALLOWED && function.split('_').none { it in FORBIDDEN_WORDS }

        private const val MAX_ERROR_BODY = 64 * 1024
        private const val MAX_JSON_BODY = 16 * 1024 * 1024
    }

    /** 실제 HTTP. 리다이렉트를 따라가지 않고, eTL과 같은 연결·읽기 시간 제한을 쓴다. */
    object HttpTransport : Transport {
        override fun post(url: String, form: String): Pair<Int, String> {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = EtlClient.CONNECT_TIMEOUT_MS
                c.readTimeout = EtlClient.READ_TIMEOUT_MS
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.setRequestProperty("Accept", "application/json")
                c.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val stream = (if (code >= 400) c.errorStream else c.inputStream) ?: return code to ""
                val bytes = stream.use { it.readNBytesCompat(MAX_JSON_BODY + 1) }
                if (bytes.size > MAX_JSON_BODY) throw IOException("too large")
                return code to bytes.toString(Charsets.UTF_8)
            } finally {
                c.disconnect()
            }
        }

        override fun get(url: String): Response {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = EtlClient.CONNECT_TIMEOUT_MS
            c.readTimeout = EtlClient.DOWNLOAD_READ_TIMEOUT_MS
            try {
                val code = c.responseCode
                val body = (if (code >= 400) c.errorStream else c.inputStream) ?: ByteArrayInputStream(ByteArray(0))
                return Response(code, c.getHeaderField("Location"), c.contentType, body) { c.disconnect() }
            } catch (e: IOException) {
                c.disconnect()
                throw e
            }
        }
    }
}

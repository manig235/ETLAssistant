package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * 학교 Moodle(연세대 LearnUs 등) 응답을 앱이 쓰는 Canvas 모양으로 바꾸는 순수 규칙(안드로이드 API 없음, JVM 단위 테스트 대상).
 * [MoodleBackend]가 쓴다. 토큰은 [withToken]이 만든 주소에만 들어가며, 그 주소는 로그·오류에 넣지 않는다.
 */
object MoodleCanvas {

    // ---- 학기 ---------------------------------------------------------------

    private val TERM_RE = Regex("^((?:19|20)\\d{2})_(\\d{1,2})(?!\\d)")

    /** idnumber 앞의 `연도_학기`(예 `2026_20`). */
    fun term(idnumber: String): String? = TERM_RE.find(idnumber.trim())?.let { "${it.groupValues[1]}_${it.groupValues[2]}" }

    /** idnumber 앞 `연도_코드`의 코드를 [seasons]로 이름 붙인다(예 `2026_20` → "2026년 2학기"). 모르는 코드면 null. 학교별 규칙은 [MoodleLogin.Site.termName]. */
    fun yearCodeTerm(idnumber: String?, seasons: Map<Int, String>): String? {
        val (year, code) = term(idnumber ?: return null)?.split('_') ?: return null
        return seasons[code.toInt()]?.let { "${year}년 $it" }
    }

    // ---- 파일 주소 --------------------------------------------------------------

    /** Moodle 웹서비스 파일 받기 주소: 이 사이트 안이면 `token=`을 붙인다(원래 token 인자는 뺀다, 조각 버림). 사이트 밖이면 null(토큰을 붙이지 않는다). */
    fun withToken(raw: String, token: String, site: MoodleLogin.Site): String? {
        val uri = site.uri(raw) ?: return null
        val q = (uri.rawQuery ?: "").split('&').filter { it.isNotEmpty() && it.substringBefore('=') != "token" }
        return "https://${site.host}${(uri.rawPath ?: "").ifEmpty { "/" }}?" + (q + "token=${MoodleLogin.enc(token)}").joinToString("&")
    }

    /** `/pluginfile.php/…`면 `/webservice/pluginfile.php/…`로 바꾼 주소, 이미 그렇거나 사이트 밖이면 null. */
    fun webserviceUrl(raw: String, site: MoodleLogin.Site): String? {
        val uri = site.uri(raw) ?: return null
        val path = uri.rawPath ?: return null
        if (!path.startsWith("/pluginfile.php/")) return null
        return "https://${site.host}/webservice$path" + (uri.rawQuery?.let { "?$it" } ?: "")
    }

    // ---- 오류 ---------------------------------------------------------------

    fun authRejected(lmsName: String) = "$lmsName 로그인이 만료됐거나 올바르지 않아요. 다시 로그인해 주세요"

    /**
     * Moodle 오류 응답(HTTP 200 + `{exception, errorcode, message}`)이면 앱의 오류로. 아니면 null.
     * 문구에는 함수 이름과 분류만 넣는다(message에는 값이 섞일 수 있다).
     */
    fun moodleError(json: Any?, function: String, lmsName: String): EtlException? {
        val o = json as? JSONObject ?: return null
        if (!o.has("errorcode") && !o.has("exception")) return null
        val code = o.optString("errorcode", "")
        val tokenProblem = "token" in o.optString("message", "").lowercase() || "token" in code.lowercase()
        return when {
            code == "invalidtoken" || (code == "accessexception" && tokenProblem) -> EtlAuthException("${authRejected(lmsName)} [$function]")
            code in setOf("accessexception", "nopermissions", "requireloginerror", "notenrolled") ->
                EtlException("$lmsName 권한 없음: $function", "forbidden")
            code in setOf("invalidrecord", "invalidparameter", "invalidrecordunknown") -> EtlException("${lmsName}에서 해당 자료를 찾지 못했어요: $function", "http-404")
            else -> EtlException("$lmsName 오류: $function (${code.takeIf { CODE_RE.matches(it) } ?: "?"})")
        }
    }


    // ---- Canvas 모양 ------------------------------------------------------------
    // 키 이름은 Moodle 3.x 웹서비스 응답 기준(디버그 확인 화면의 키 구조 로그로 확인). 모르는 값은 빼거나 null.

    private val NULL = JSONObject.NULL

    /** 문자열 칸(null·없음이면 ""). */
    private fun JSONObject.s(k: String): String = if (isNull(k)) "" else optString(k, "")

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    /** 초 → ISO(UTC). 0 이하는 null(Moodle은 "없음"을 0으로 준다). */
    fun iso(sec: Long): Any = if (sec > 0) Instant.ofEpochSecond(sec).toString() else NULL

    /** `core_enrol_get_users_courses` 한 과목 → Canvas 과목. [grade]는 `gradereport_overview_get_course_grades`의 표시 성적. */
    fun course(c: JSONObject, grade: String?, site: MoodleLogin.Site): JSONObject {
        val id = c.optLong("id")
        val o = JSONObject().put("id", id).put("name", c.s("fullname")).put("course_code", c.s("shortname"))
            .put("workflow_state", "available").put("access_restricted_by_date", false)
            .put("html_url", "${site.base}/course/view.php?id=$id")
            .put("enrollments", JSONArray().put(JSONObject().put("type", "student").put("enrollment_state", "active")
                .put("computed_current_grade", grade?.takeIf { it.isNotBlank() && it != "-" } ?: NULL)
                .put("computed_current_score", NULL)))
        site.termName(c.s("idnumber"))?.let { o.put("term", JSONObject().put("name", it)) }
        return o
    }

    /** overview 응답 → 과목 ID별 표시 성적. */
    fun overviewGrades(json: Any?): Map<Long, String> =
        (json as? JSONObject)?.optJSONArray("grades").objects().associate { it.optLong("courseid") to it.s("grade") }

    /** `gradereport_user_get_grade_items`의 첫 사용자 항목들. */
    fun gradeItems(json: Any?): List<JSONObject> =
        (json as? JSONObject)?.optJSONArray("usergrades").objects().firstOrNull()?.optJSONArray("gradeitems").objects()

    /** 성적부 → 비서용 목록(etl_grades의 gradebook). 과목 합계는 이름을 붙인다. */
    fun gradebook(items: List<JSONObject>): JSONArray = JSONArray(items.map { g ->
        val course = g.s("itemtype") == "course"
        JSONObject().put("name", if (course) "과목 합계" else g.s("itemname"))
            .put("module", g.s("itemmodule").ifEmpty { null } ?: NULL).put("type", g.s("itemtype"))
            .put("grade", g.s("gradeformatted").ifEmpty { null } ?: NULL)
            .put("raw", if (g.isNull("graderaw")) NULL else g.opt("graderaw") ?: NULL)
            .put("max", if (g.isNull("grademax")) NULL else g.opt("grademax") ?: NULL)
    })

    private fun numberOrNull(o: JSONObject?, k: String): Double? =
        if (o == null || !o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }

    /** 과제의 성적부 항목: 같은 cmid, 없으면 같은 과제 ID(iteminstance). */
    fun gradeItemFor(a: JSONObject, items: List<JSONObject>): JSONObject? = items.filter { it.s("itemmodule") == "assign" }.let { assign ->
        assign.firstOrNull { a.optLong("cmid") > 0 && it.optLong("cmid") == a.optLong("cmid") }
            ?: assign.firstOrNull { it.optLong("iteminstance") == a.optLong("id") }
    }

    /** 켜진 제출 방식(file → online_upload, onlinetext → online_text_entry). 제출 없는 과제는 none. 설정을 모르면 파일 제출로 본다. */
    fun submissionTypes(a: JSONObject): List<String> {
        if (a.optInt("nosubmissions", 0) == 1) return listOf("none")
        val configs = a.optJSONArray("configs").objects().filter { it.s("subtype") == "assignsubmission" }
        if (configs.isEmpty()) return listOf("online_upload")
        val on = configs.filter { it.s("name") == "enabled" && it.s("value") == "1" }.map { it.s("plugin") }
        return on.mapNotNull { mapOf("file" to "online_upload", "onlinetext" to "online_text_entry")[it] }.distinct().ifEmpty { listOf("none") }
    }

    /** 파일 제출 확장자 제한(`.pdf,.docx`)에서 `.확장자`만. 그룹 이름(document 등)은 모르니 뺀다. */
    fun allowedExtensions(a: JSONObject): List<String> =
        a.optJSONArray("configs").objects().filter { it.s("plugin") == "file" && it.s("name") == "filetypeslist" }
            .flatMap { it.s("value").split(Regex("[,;\\s]+")) }
            .filter { Regex("\\.[A-Za-z0-9]{1,10}").matches(it) }.map { it.drop(1).lowercase() }.distinct()

    /**
     * `mod_assign_get_assignments` 과제 하나 + 성적부 항목 + `mod_assign_get_submission_status` → Canvas 과제(`submission` 포함).
     * 초안(draft)·새 시도(new/reopened)는 미제출이다(2026-12-05 결정). 누락 판정은 앱([EtlLogic.isMissing])이 한다.
     */
    fun assignment(a: JSONObject, courseId: Long, items: List<JSONObject>, status: JSONObject?, site: MoodleLogin.Site): JSONObject {
        val item = gradeItemFor(a, items)
        val types = submissionTypes(a)
        val grade = a.optDouble("grade", 0.0)
        val points = when {
            grade > 0 -> grade
            grade < 0 -> null // 척도
            else -> numberOrNull(item, "grademax")?.takeIf { it > 0 }
        }
        val due = a.optLong("duedate", 0L)
        val o = JSONObject().put("id", a.optLong("id")).put("course_id", courseId).put("name", a.s("name"))
            .put("published", true).put("locked_for_user", false)
            .put("due_at", iso(due)).put("lock_at", iso(a.optLong("cutoffdate", 0L))).put("unlock_at", iso(a.optLong("allowsubmissionsfromdate", 0L)))
            .put("points_possible", points ?: NULL)
            .put("submission_types", JSONArray(types)).put("allowed_extensions", JSONArray(allowedExtensions(a)))
            .put("description", a.s("intro"))
            .put("html_url", if (a.optLong("cmid") > 0) "${site.base}/mod/assign/view.php?id=${a.optLong("cmid")}" else "${site.base}/course/view.php?id=$courseId")
            .put("created_at", iso(a.optLong("timemodified", 0L))).put("updated_at", iso(a.optLong("timemodified", 0L)))
        return o.put("submission", submission(a.optLong("id"), due, types, item, status))
    }

    private fun submission(assignmentId: Long, due: Long, types: List<String>, item: JSONObject?, status: JSONObject?): JSONObject {
        val last = status?.optJSONObject("lastattempt")
        val sub = last?.optJSONObject("submission") ?: last?.optJSONObject("teamsubmission")
        val raw = numberOrNull(item, "graderaw")
        val submitted = sub?.s("status") == "submitted"
        val time = sub?.optLong("timemodified", 0L) ?: 0L
        val plugins = sub?.optJSONArray("plugins").objects()
        val files = plugins.filter { it.s("type") == "file" }.flatMap { p -> p.optJSONArray("fileareas").objects().flatMap { it.optJSONArray("files").objects() } }
        val text = plugins.filter { it.s("type") == "onlinetext" }.flatMap { it.optJSONArray("editorfields").objects() }.any { it.s("text").isNotBlank() }
        // 파일 정보만(받기 기능 없음). 주소에는 토큰이 없다.
        val attachments = JSONArray(files.map { f ->
            JSONObject().put("display_name", f.s("filename")).put("filename", f.s("filename"))
                .put("size", f.optLong("filesize", 0L)).put("url", f.s("fileurl"))
                .apply { f.s("mimetype").takeIf { it.isNotEmpty() }?.let { put("content-type", it) } }
        })
        val type = when {
            files.isNotEmpty() -> "online_upload"
            text -> "online_text_entry"
            submitted && "online_upload" in types -> "online_upload"
            else -> null
        }
        return JSONObject().put("assignment_id", assignmentId)
            .put("workflow_state", if (raw != null) "graded" else if (submitted) "submitted" else "unsubmitted")
            .put("submitted_at", if (submitted && time > 0) iso(time) else NULL)
            .put("late", submitted && due > 0 && time > due).put("missing", false).put("excused", false)
            .put("score", raw ?: NULL).put("grade", item?.s("gradeformatted")?.ifEmpty { null } ?: NULL)
            .put("submission_type", type ?: NULL).put("attachments", attachments)
            .put("submission_comments", JSONArray()).put("submission_history", JSONArray())
    }

    // ---- 파일 ---------------------------------------------------------------

    /** 파일로 보는 모듈(유비온 파일·Moodle 파일·폴더). */
    val FILE_MODULES = setOf("ubfile", "resource", "folder")

    /** 모듈 하나에 둘 수 있는 파일 수(파일 ID = cmid × 이 값 + 순번). */
    const val FILES_PER_MODULE = 1000L

    fun fileId(cmid: Long, index: Int): Long = cmid * FILES_PER_MODULE + index
    fun cmidOf(fileId: Long): Long = fileId / FILES_PER_MODULE

    /** `core_course_get_contents` → Canvas 파일 목록. 토큰 없는 주소만 담는다(받을 때만 붙인다). */
    fun files(contents: Any?): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (section in (contents as? JSONArray).objects()) for (m in section.optJSONArray("modules").objects()) {
            if (m.s("modname") !in FILE_MODULES || m.optLong("id") <= 0) continue
            val items = m.optJSONArray("contents")
            for (i in 0 until minOf(items?.length() ?: 0, FILES_PER_MODULE.toInt())) {
                val f = items?.optJSONObject(i)?.takeIf { it.s("type") == "file" } ?: continue
                out += JSONObject().put("id", fileId(m.optLong("id"), i))
                    .put("display_name", f.s("filename")).put("filename", f.s("filename"))
                    .put("size", f.optLong("filesize", 0L)).put("url", f.s("fileurl")).put("html_url", m.s("url"))
                    .put("updated_at", iso(f.optLong("timemodified", 0L)))
                    .put("locked_for_user", !m.optBoolean("uservisible", true)).put("hidden_for_user", false)
                    .put("folder_id", section.optLong("id"))
                    .apply { f.s("mimetype").takeIf { it.isNotEmpty() }?.let { put("content-type", it) } }
            }
        }
        return out
    }

    /** 단원(section) → Canvas 폴더(파일의 folder_id 이름). */
    fun folders(contents: Any?): List<JSONObject> =
        (contents as? JSONArray).objects().map { JSONObject().put("id", it.optLong("id")).put("name", it.s("name")) }

    private val CODE_RE = Regex("[A-Za-z0-9_]{1,60}")
}

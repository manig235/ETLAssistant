import Foundation

/// 학교 Moodle 응답을 앱이 쓰는 Canvas 모양으로 바꾸는 순수 규칙(Kotlin `etl/MoodleCanvas.kt`).
/// [MoodleBackend]가 쓴다. 토큰은 [withToken]이 만든 주소에만 들어가며, 그 주소는 로그·오류에 넣지 않는다.
public enum MoodleCanvas {

    // MARK: 학기

    private static let TERM_RE = KRegex("^((?:19|20)\\d{2})_(\\d{1,2})(?!\\d)")

    /// idnumber 앞의 `연도_학기`(예 `2026_20`).
    public static func term(_ idnumber: String) -> String? {
        TERM_RE.find(idnumber.kTrim).map { "\($0.groupValues[1])_\($0.groupValues[2])" }
    }

    /// idnumber 앞 `연도_코드`의 코드를 [seasons]로 이름 붙인다(예 `2026_20` → "2026년 2학기"). 모르는 코드면 nil.
    public static func yearCodeTerm(_ idnumber: String?, _ seasons: [Int: String]) -> String? {
        guard let idnumber, let t = term(idnumber) else { return nil }
        let parts = t.split(separator: "_")
        guard parts.count == 2, let code = Int(parts[1]), let season = seasons[code] else { return nil }
        return "\(parts[0])년 \(season)"
    }

    // MARK: 파일 주소

    private static func query(_ u: URLComponents) -> [String] {
        (u.percentEncodedQuery ?? "").split(separator: "&").map(String.init).filter { !$0.isEmpty }
    }

    /// Moodle 웹서비스 파일 받기 주소: 이 사이트 안이면 `token=`을 붙인다(원래 token 인자는 뺀다, 조각 버림). 사이트 밖이면 nil.
    public static func withToken(_ raw: String, _ token: String, _ site: MoodleLogin.Site) -> String? {
        guard let u = site.uri(raw) else { return nil }
        let q = query(u).filter { $0.substringBefore("=") != "token" }
        let path = u.percentEncodedPath.isEmpty ? "/" : u.percentEncodedPath
        return "https://\(site.host)\(path)?" + (q + ["token=\(MoodleLogin.enc(token))"]).joined(separator: "&")
    }

    /// `/pluginfile.php/…`면 `/webservice/pluginfile.php/…`로 바꾼 주소, 이미 그렇거나 사이트 밖이면 nil.
    public static func webserviceUrl(_ raw: String, _ site: MoodleLogin.Site) -> String? {
        guard let u = site.uri(raw), u.percentEncodedPath.hasPrefix("/pluginfile.php/") else { return nil }
        return "https://\(site.host)/webservice\(u.percentEncodedPath)" + (u.percentEncodedQuery.map { "?\($0)" } ?? "")
    }

    // MARK: 오류

    public static func authRejected(_ lmsName: String) -> String { "\(lmsName) 로그인이 만료됐거나 올바르지 않아요. 다시 로그인해 주세요" }

    private static let CODE_RE = KRegex("[A-Za-z0-9_]{1,60}")

    /// Moodle 오류 응답(HTTP 200 + `{exception, errorcode, message}`)이면 앱의 오류로. 아니면 nil.
    /// 문구에는 함수 이름과 분류만 넣는다(message에는 값이 섞일 수 있다).
    public static func moodleError(_ json: Any?, _ function: String, _ lmsName: String) -> EtlException? {
        guard let o = json as? JSONObject, o.has("errorcode") || o.has("exception") else { return nil }
        let code = s(o, "errorcode")
        let tokenProblem = s(o, "message").lowercased().contains("token") || code.lowercased().contains("token")
        if code == "invalidtoken" || (code == "accessexception" && tokenProblem) {
            return EtlAuthException("\(authRejected(lmsName)) [\(function)]")
        }
        if ["accessexception", "nopermissions", "requireloginerror", "notenrolled"].contains(code) {
            return EtlException("\(lmsName) 권한 없음: \(function)", kind: "forbidden")
        }
        if ["invalidrecord", "invalidparameter", "invalidrecordunknown"].contains(code) {
            return EtlException("\(lmsName)에서 해당 자료를 찾지 못했어요: \(function)", kind: "http-404")
        }
        return EtlException("\(lmsName) 오류: \(function) (\(CODE_RE.matches(code) ? code : "?"))")
    }

    // MARK: Canvas 모양
    // 키 이름은 Moodle 3.x 웹서비스 응답 기준. 모르는 값은 빼거나 null.

    /// 문자열 칸(null·없음이면 "").
    static func s(_ o: JSONObject?, _ k: String) -> String {
        guard let o, !o.isNull(k) else { return "" }
        return o.optString(k, "")
    }

    static func objects(_ a: JSONArray?) -> [JSONObject] {
        guard let a else { return [] }
        return (0..<a.length()).compactMap { a.optJSONObject($0) }
    }

    /// 초 → ISO(UTC). 0 이하는 null(Moodle은 "없음"을 0으로 준다).
    public static func iso(_ sec: Int64) -> Any {
        guard sec > 0 else { return JSONObject.NULL }
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f.string(from: Date(timeIntervalSince1970: TimeInterval(sec)))
    }

    /// `core_enrol_get_users_courses` 한 과목 → Canvas 과목. [grade]는 overview의 표시 성적.
    public static func course(_ c: JSONObject, _ grade: String?, _ site: MoodleLogin.Site) -> JSONObject {
        let id = c.optLong("id")
        let g: Any = grade.flatMap { $0.kIsBlank || $0 == "-" ? nil : $0 } ?? JSONObject.NULL
        let o = JSONObject().put("id", id).put("name", s(c, "fullname")).put("course_code", s(c, "shortname"))
            .put("workflow_state", "available").put("access_restricted_by_date", false)
            .put("html_url", "\(site.base)/course/view.php?id=\(id)")
            .put("enrollments", JSONArray([JSONObject().put("type", "student").put("enrollment_state", "active")
                .put("computed_current_grade", g).put("computed_current_score", JSONObject.NULL)]))
        if let t = site.termName(s(c, "idnumber")) { o.put("term", JSONObject().put("name", t)) }
        return o
    }

    /// overview 응답 → 과목 ID별 표시 성적.
    public static func overviewGrades(_ json: Any?) -> [Int64: String] {
        var out: [Int64: String] = [:]
        for g in objects((json as? JSONObject)?.optJSONArray("grades")) { out[g.optLong("courseid")] = s(g, "grade") }
        return out
    }

    /// `gradereport_user_get_grade_items`의 첫 사용자 항목들.
    public static func gradeItems(_ json: Any?) -> [JSONObject] {
        objects(objects((json as? JSONObject)?.optJSONArray("usergrades")).first?.optJSONArray("gradeitems"))
    }

    /// 성적부 → 비서용 목록(etl_grades의 gradebook). 과목 합계는 이름을 붙인다.
    public static func gradebook(_ items: [JSONObject]) -> JSONArray {
        JSONArray(items.map { g -> JSONObject in
            let course = s(g, "itemtype") == "course"
            return JSONObject().put("name", course ? "과목 합계" : s(g, "itemname"))
                .put("module", s(g, "itemmodule").nilIfEmpty ?? JSONObject.NULL).put("type", s(g, "itemtype"))
                .put("grade", s(g, "gradeformatted").nilIfEmpty ?? JSONObject.NULL)
                .put("raw", jsonNullIf(g.isNull("graderaw"), g.opt("graderaw")))
                .put("max", jsonNullIf(g.isNull("grademax"), g.opt("grademax")))
        })
    }

    private static func numberOrNull(_ o: JSONObject?, _ k: String) -> Double? {
        guard let o, o.has(k), !o.isNull(k) else { return nil }
        let d = o.optDouble(k)
        return d.isNaN ? nil : d
    }

    /// 과제의 성적부 항목: 같은 cmid, 없으면 같은 과제 ID(iteminstance).
    public static func gradeItemFor(_ a: JSONObject, _ items: [JSONObject]) -> JSONObject? {
        let assign = items.filter { s($0, "itemmodule") == "assign" }
        return assign.first { a.optLong("cmid") > 0 && $0.optLong("cmid") == a.optLong("cmid") }
            ?? assign.first { $0.optLong("iteminstance") == a.optLong("id") }
    }

    /// 켜진 제출 방식(file → online_upload, onlinetext → online_text_entry). 제출 없는 과제는 none. 설정을 모르면 파일 제출로 본다.
    public static func submissionTypes(_ a: JSONObject) -> [String] {
        if a.optInt("nosubmissions", 0) == 1 { return ["none"] }
        let configs = objects(a.optJSONArray("configs")).filter { s($0, "subtype") == "assignsubmission" }
        if configs.isEmpty { return ["online_upload"] }
        let on = configs.filter { s($0, "name") == "enabled" && s($0, "value") == "1" }.map { s($0, "plugin") }
        var out: [String] = []
        for p in on { if let t = ["file": "online_upload", "onlinetext": "online_text_entry"][p], !out.contains(t) { out.append(t) } }
        return out.isEmpty ? ["none"] : out
    }

    private static let EXT_RE = KRegex("\\.[A-Za-z0-9]{1,10}")
    private static let EXT_SPLIT = KRegex("[,;\\s]+")

    /// 파일 제출 확장자 제한(`.pdf,.docx`)에서 `.확장자`만. 그룹 이름(document 등)은 모르니 뺀다.
    public static func allowedExtensions(_ a: JSONObject) -> [String] {
        var out: [String] = []
        for c in objects(a.optJSONArray("configs")) where s(c, "plugin") == "file" && s(c, "name") == "filetypeslist" {
            for e in EXT_SPLIT.split(s(c, "value")) where EXT_RE.matches(e) {
                let x = String(e.dropFirst()).lowercased()
                if !out.contains(x) { out.append(x) }
            }
        }
        return out
    }

    /// `mod_assign_get_assignments` 과제 하나 + 성적부 항목 + `mod_assign_get_submission_status` → Canvas 과제(`submission` 포함).
    /// 초안(draft)·새 시도(new/reopened)는 미제출이다. 누락 판정은 앱([EtlLogic.isMissing])이 한다.
    public static func assignment(_ a: JSONObject, _ courseId: Int64, _ items: [JSONObject], _ status: JSONObject?, _ site: MoodleLogin.Site) -> JSONObject {
        let item = gradeItemFor(a, items)
        let types = submissionTypes(a)
        let grade = a.optDouble("grade", 0)
        let points: Double?
        if grade > 0 { points = grade } else if grade < 0 { points = nil } else { points = numberOrNull(item, "grademax").flatMap { $0 > 0 ? $0 : nil } }
        let due = a.optLong("duedate", 0)
        let cmid = a.optLong("cmid")
        let o = JSONObject().put("id", a.optLong("id")).put("course_id", courseId).put("name", s(a, "name"))
            .put("published", true).put("locked_for_user", false)
            .put("due_at", iso(due)).put("lock_at", iso(a.optLong("cutoffdate", 0))).put("unlock_at", iso(a.optLong("allowsubmissionsfromdate", 0)))
            .put("points_possible", points ?? JSONObject.NULL)
            .put("submission_types", JSONArray(types)).put("allowed_extensions", JSONArray(allowedExtensions(a)))
            .put("description", s(a, "intro"))
            .put("html_url", cmid > 0 ? "\(site.base)/mod/assign/view.php?id=\(cmid)" : "\(site.base)/course/view.php?id=\(courseId)")
            .put("created_at", iso(a.optLong("timemodified", 0))).put("updated_at", iso(a.optLong("timemodified", 0)))
        return o.put("submission", submission(a.optLong("id"), due, types, item, status))
    }

    private static func submission(_ assignmentId: Int64, _ due: Int64, _ types: [String], _ item: JSONObject?, _ status: JSONObject?) -> JSONObject {
        let last = status?.optJSONObject("lastattempt")
        let sub = last?.optJSONObject("submission") ?? last?.optJSONObject("teamsubmission")
        let raw = numberOrNull(item, "graderaw")
        let submitted = s(sub, "status") == "submitted"
        let time = sub?.optLong("timemodified", 0) ?? 0
        let plugins = objects(sub?.optJSONArray("plugins"))
        let files = plugins.filter { s($0, "type") == "file" }.flatMap { p in objects(p.optJSONArray("fileareas")).flatMap { objects($0.optJSONArray("files")) } }
        let text = plugins.filter { s($0, "type") == "onlinetext" }.flatMap { objects($0.optJSONArray("editorfields")) }.contains { !s($0, "text").kIsBlank }
        // 파일 정보만(받기 기능 없음). 주소에는 토큰이 없다.
        let attachments = JSONArray(files.map { f -> JSONObject in
            let o = JSONObject().put("display_name", s(f, "filename")).put("filename", s(f, "filename"))
                .put("size", f.optLong("filesize", 0)).put("url", s(f, "fileurl"))
            if !s(f, "mimetype").isEmpty { o.put("content-type", s(f, "mimetype")) }
            return o
        })
        let type: String?
        if !files.isEmpty { type = "online_upload" } else if text { type = "online_text_entry" } else if submitted && types.contains("online_upload") { type = "online_upload" } else { type = nil }
        let gradeText = s(item, "gradeformatted")
        return JSONObject().put("assignment_id", assignmentId)
            .put("workflow_state", raw != nil ? "graded" : submitted ? "submitted" : "unsubmitted")
            .put("submitted_at", jsonNullIf(!(submitted && time > 0), iso(time)))
            .put("late", submitted && due > 0 && time > due).put("missing", false).put("excused", false)
            .put("score", raw ?? JSONObject.NULL).put("grade", jsonNullIf(gradeText.isEmpty, gradeText))
            .put("submission_type", type ?? JSONObject.NULL).put("attachments", attachments)
            .put("submission_comments", JSONArray()).put("submission_history", JSONArray())
    }

    // MARK: 파일

    /// 파일로 보는 모듈(유비온 파일·Moodle 파일·폴더).
    public static let FILE_MODULES: Set<String> = ["ubfile", "resource", "folder"]

    /// 모듈 하나에 둘 수 있는 파일 수(파일 ID = cmid × 이 값 + 순번).
    public static let FILES_PER_MODULE: Int64 = 1000

    public static func fileId(_ cmid: Int64, _ index: Int) -> Int64 { cmid * FILES_PER_MODULE + Int64(index) }
    public static func cmidOf(_ fileId: Int64) -> Int64 { fileId / FILES_PER_MODULE }

    /// `core_course_get_contents` → Canvas 파일 목록. 토큰 없는 주소만 담는다(받을 때만 붙인다).
    public static func files(_ contents: Any?) -> [JSONObject] {
        var out: [JSONObject] = []
        for section in objects(contents as? JSONArray) {
            for m in objects(section.optJSONArray("modules")) {
                guard FILE_MODULES.contains(s(m, "modname")), m.optLong("id") > 0 else { continue }
                let items = m.optJSONArray("contents")
                for i in 0..<min(items?.length() ?? 0, Int(FILES_PER_MODULE)) {
                    guard let f = items?.optJSONObject(i), s(f, "type") == "file" else { continue }
                    let o = JSONObject().put("id", fileId(m.optLong("id"), i))
                        .put("display_name", s(f, "filename")).put("filename", s(f, "filename"))
                        .put("size", f.optLong("filesize", 0)).put("url", s(f, "fileurl")).put("html_url", s(m, "url"))
                        .put("updated_at", iso(f.optLong("timemodified", 0)))
                        .put("locked_for_user", !m.optBoolean("uservisible", true)).put("hidden_for_user", false)
                        .put("folder_id", section.optLong("id"))
                    if !s(f, "mimetype").isEmpty { o.put("content-type", s(f, "mimetype")) }
                    out.append(o)
                }
            }
        }
        return out
    }

    /// etl_files 결과를 Moodle용으로: 파일마다 `download_args`를 붙이고, 모듈 페이지인 `url`은 `page_url`로 옮긴다
    /// (비서가 그 주소를 etl_download에 넘긴 일).
    public static func filesForAssistant(_ result: JSONObject, _ courseId: Int64) -> JSONObject {
        for f in objects(result.optJSONArray("files")) {
            if !f.has("download_args") && f.optLong("id") > 0 {
                f.put("download_args", JSONObject().put("file_id_or_url", String(f.optLong("id"))).put("course_id", courseId))
            }
            if let u = f.remove("url") { f.put("page_url", u) }
        }
        return result
    }

    private static let MODULE_PAGE = KRegex("^/mod/[a-z0-9_]+/view\\.php$")

    /// `/webservice/pluginfile.php/…`와 `/pluginfile.php/…`를 같은 경로로. 파일 주소가 아니면 nil.
    private static func pluginPath(_ path: String?) -> String? {
        guard var p = path else { return nil }
        if p.hasPrefix("/webservice") { p.removeFirst("/webservice".count) }
        return p.hasPrefix("/pluginfile.php/") ? p : nil
    }

    /// etl_download에 온 이 사이트 안 주소를 파일 ID로(Kotlin `MoodleCanvas.siteFileId`).
    /// 모듈 페이지 → 그 모듈의 첫 파일, 파일 주소 → 과목 파일 중 경로가 같은 것, 목록에 없는 숫자는 모듈 번호로 본다.
    /// 이 사이트의 그런 주소가 아니면 nil(원래 규칙으로 넘긴다). 둘째 값은 결과에 붙일 안내.
    public static func siteFileId(_ raw: String, _ site: MoodleLogin.Site, _ courseId: Int64?,
                                  _ files: () async throws -> [JSONObject]) async throws -> (Int64, String?)? {
        let str = raw.kTrim
        var listed: [JSONObject]?
        let number: Int64? = (!str.isEmpty && str.allSatisfy(\.isASCII) && str.allSatisfy(\.isNumber)) ? Int64(str).flatMap { $0 > 0 ? $0 : nil } : nil
        var cmid: Int64?
        var plugin: String?
        if let number {
            guard courseId != nil else { return nil }
            // 목록을 못 읽으면 숫자는 원래대로 파일 id로 받아 본다.
            let known: [JSONObject]
            do { known = try await files() } catch let e as EtlAuthException { throw e } catch is EtlException { return nil }
            listed = known
            if known.contains(where: { $0.optLong("id") == number }) { return nil }
            cmid = number
        } else {
            guard let u = site.uri(str) else { return nil }
            if MODULE_PAGE.matches(u.path) {
                cmid = query(u).first { $0.substringBefore("=") == "id" }.flatMap { Int64($0.substringAfter("=")) }.flatMap { $0 > 0 ? $0 : nil }
            }
            plugin = pluginPath(u.path)
        }
        if cmid == nil && plugin == nil { return nil }
        guard let courseId else {
            // shortcut: 과목을 모르면 모듈의 0번 자리로 본다(폴더처럼 0번이 파일이 아니면 못 찾음), 자주 실패하면 모듈로 과목을 찾아 목록을 본다
            if let cmid { return (fileId(cmid, 0), nil) }
            throw EtlException("\(site.lmsName) 파일 주소만으로는 찾지 못해요. etl_files의 id(또는 download_args)를 course_id와 함께 넘기세요")
        }
        var ids: [Int64] = []
        let all: [JSONObject]
        if let listed { all = listed } else { all = try await files() }
        for f in all {
            let match: Bool
            if let cmid { match = cmidOf(f.optLong("id")) == cmid } else { match = pluginPath(site.uri(f.optString("url"))?.path) == plugin }
            let id = f.optLong("id")
            if match && id > 0 && !ids.contains(id) { ids.append(id) }
        }
        ids.sort()
        if ids.isEmpty && number != nil { return nil } // 모듈 번호도 아니면 원래대로 파일 id로 받아 본다
        guard let first = ids.first else {
            throw EtlException("\(site.lmsName) 과목 \(courseId) 의 파일 목록에서 이 주소의 파일을 찾지 못했어요. etl_files로 id를 확인해 넘기세요", kind: "http-404")
        }
        let note = cmid != nil && ids.count > 1 ? "이 모듈에 파일이 \(ids.count)개 있어 첫 파일을 받았어요. 다른 파일은 etl_files의 id로 받으세요." : nil
        return (first, note)
    }

    /// 단원(section) → Canvas 폴더(파일의 folder_id 이름).
    public static func folders(_ contents: Any?) -> [JSONObject] {
        objects(contents as? JSONArray).map { JSONObject().put("id", $0.optLong("id")).put("name", s($0, "name")) }
    }
}

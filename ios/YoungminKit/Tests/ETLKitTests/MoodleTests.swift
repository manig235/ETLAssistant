import Foundation
import Testing
@testable import ETLKit

/// 연세대 LearnUs·KAIST KLMS(Moodle): 학교 판정, 로그인 규칙, Canvas 모양 변환, 응답기(가짜 HTTP), 공지 게시판 화면 읽기
/// (Android `SchoolTest`·`MoodleLoginTest`·`MoodleCanvasTest`·`MoodleBackendTest`·`MoodleBoardTest`에서 옮김).
struct SchoolTests {
    @Test func decideAndValues() {
        #expect(School.decide(stored: nil, existingUser: true) == .snu)
        #expect(School.decide(stored: nil, existingUser: false) == nil)
        #expect(School.decide(stored: "yonsei", existingUser: true) == .yonsei)
        #expect(School.decide(stored: "bogus", existingUser: false) == nil)
        #expect(School.snu.moodle == nil && School.snu.hiddenTools.isEmpty && School.snu.meal && School.snu.newFileAlerts)
        for s in [School.yonsei, .kaist] {
            #expect(!s.meal && !s.newFileAlerts)
            #expect(s.hiddenTools == ["etl_get", "etl_boards", "etl_board_posts", "etl_board_post", "etl_syllabus", "snu_menu"])
            #expect(!s.hiddenTools.contains("etl_announcements"))
            #expect(s.tokenSettingsUrl == nil)
        }
        #expect(School.yonsei.courseUrl(5) == "https://ys.learnus.org/course/view.php?id=5")
        #expect(School.snu.courseUrl(5) == "https://myetl.snu.ac.kr/courses/5")
        #expect([School.snu.emblem, School.yonsei.emblem, School.kaist.emblem] == ["SNU", "Y", "KAIST"])
        #expect([School.snu.schoolName, School.yonsei.schoolName, School.kaist.schoolName] == ["서울대학교", "연세대학교", "KAIST"])
        #expect(School.snu.authRejected("원래 문구") == "원래 문구")
        #expect(School.kaist.authRejected("원래 문구") == "KLMS 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요")
        #expect(School.yonsei.ownsUrl("https://ys.learnus.org/mod/assign/view.php?id=1"))
        #expect(!School.yonsei.ownsUrl("https://myetl.snu.ac.kr/courses/1"))
        #expect(School.snu.ownsUrl("https://myetl.snu.ac.kr/courses/1"))
    }

    /// 학교 문구(Kotlin `SchoolTest`): Moodle 학교는 "eTL"과 뒤 조사를 그 학교 LMS 이름으로, 서울대 문구는 그대로.
    @Test func lmsText() {
        #expect(School.snu.lms("eTL에서 열기") == "eTL에서 열기")
        #expect(School.yonsei.lms("eTL에서 열기") == "LearnUs에서 열기")
        #expect(School.kaist.lms("eTL 브리핑") == "KLMS 브리핑")
        #expect(School.yonsei.lms("eTL이 준 분포, eTL을 연결, eTL은, eTL과 같이, eTL으로, eTL이라")
                == "LearnUs가 준 분포, LearnUs를 연결, LearnUs는, LearnUs와 같이, LearnUs로, LearnUs라")
        #expect(School.yonsei.lms("서울대 eTL(Canvas) 도구, ") + School.kaist.lms("서울대 eTL 과제") == "연세대 LearnUs 도구, KLMS 과제")
        #expect(School.snu.lms("서울대 eTL이 준 분포") == "서울대 eTL이 준 분포")
    }

    private func freshDefaults() -> UserDefaults {
        let name = "school-test-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        d.removePersistentDomain(forName: name)
        return d
    }

    /// 학교를 고를 수 있는 때(Kotlin `SchoolMode.canChoose`): 가상 eTL·안내 완료·어느 학교 토큰·실제 데이터가 있으면 못 고른다.
    /// 다시 깐 폰은 Keychain에 남은 학교 토큰이 앱 시작 때 지워진 뒤라 고를 수 있다(지우기 전이면 못 고른다).
    @Test func canChooseOnlyBeforeUse() {
        let d = freshDefaults()
        let keys = InMemorySecretStore()
        #expect(SchoolMode.canChoose(keychain: keys, defaults: d, demo: false, hasUserData: { false }))
        #expect(!SchoolMode.canChoose(keychain: keys, defaults: d, demo: true, hasUserData: { false }))
        #expect(!SchoolMode.canChoose(keychain: keys, defaults: d, demo: false, hasUserData: { true }))
        for key in [SchoolMode.snuTokenKey, SchoolMode.moodleTokenKey(MoodleLogin.YONSEI), SchoolMode.moodleTokenKey(MoodleLogin.KAIST)] {
            try? keys.setSecret("left-over", for: key) // 다시 깐 폰에 남은 토큰
            #expect(!SchoolMode.canChoose(keychain: keys, defaults: d, demo: false, hasUserData: { false }))
            try? keys.setSecret(nil, for: key) // 앱 시작 때 지운 뒤
            #expect(SchoolMode.canChoose(keychain: keys, defaults: d, demo: false, hasUserData: { false }))
        }
        UserDefaultsStore(namespace: "onboarding", defaults: d).set(true, for: "completed")
        #expect(!SchoolMode.canChoose(keychain: keys, defaults: d, demo: false, hasUserData: { false }))
    }

    /// 실제 데이터 판정: 내 마감 같은 저장소는 막고, 만든 PDF 기록·설정·빈 대화 색인("[]")은 막지 않는다.
    @Test func userDataIgnoresGeneratedFiles() throws {
        let d = freshDefaults()
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("school-\(UUID().uuidString)", isDirectory: true)
        let chats = root.appendingPathComponent("chats", isDirectory: true)
        try FileManager.default.createDirectory(at: chats, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        UserDefaultsStore(namespace: "generated_files", defaults: d).set("[1]", for: "uris")
        UserDefaultsStore(namespace: "notify_settings", defaults: d).set(true, for: "deadlineAlerts")
        try Data("[]".utf8).write(to: chats.appendingPathComponent("index.json"))
        #expect(!SchoolMode.hasUserData(defaults: d, root: root))
        try Data("[{\"id\":1}]".utf8).write(to: chats.appendingPathComponent("index.json"))
        #expect(SchoolMode.hasUserData(defaults: d, root: root))
        try FileManager.default.removeItem(at: chats)
        UserDefaultsStore(namespace: "my_deadlines", defaults: d).set("[]", for: "items")
        #expect(SchoolMode.hasUserData(defaults: d, root: root))
    }

    /// 학교 정하기: 저장값이 이기고, 이미 쓰던 사람(안내 완료·서울대 토큰)은 서울대로 저장, 새 폰·학교 바꾸기 뒤는 미선택(서울대처럼, 저장 안 함).
    @Test func resolveKeepsExistingUsersOnSnu() {
        let d = freshDefaults()
        let keys = InMemorySecretStore()
        #expect(SchoolMode.resolve(keychain: keys, defaults: d, demo: false) == .snu)
        #expect(d.string(forKey: SchoolMode.idKey) == nil)
        d.set("kaist", forKey: SchoolMode.idKey)
        #expect(SchoolMode.resolve(keychain: keys, defaults: d, demo: false) == .kaist)
        #expect(SchoolMode.resolve(keychain: keys, defaults: d, demo: true) == .snu)
        d.removeObject(forKey: SchoolMode.idKey)
        try? keys.setSecret("token", for: SchoolMode.snuTokenKey)
        #expect(SchoolMode.resolve(keychain: keys, defaults: d, demo: false) == .snu)
        #expect(d.string(forKey: SchoolMode.idKey) == "snu")
    }

    @Test func moodleTokenKeysAreSeparate() {
        #expect(SchoolMode.snuTokenKey == "token_blob")
        #expect(SchoolMode.moodleTokenKey(MoodleLogin.YONSEI) == "yonsei_token_blob")
        #expect(SchoolMode.moodleTokenKey(MoodleLogin.KAIST) == "kaist_token_blob")
        #expect(MoodleNotices.sessionSlot(MoodleLogin.YONSEI, store: InMemorySecretStore()).blobKey == "yonsei_web_session_blob")
    }
}

struct MoodleLoginTests {
    typealias M = MoodleLogin
    let Y = MoodleLogin.YONSEI
    let passport = "a1b2c3"
    let token = "0123456789abcdef0123456789abcdef"
    let priv = "PRIVATEprivate0123456789"

    func launchUrl(_ sig: String, scheme: String = "moodlemobile", withPrivate: Bool = true) -> String {
        let payload = "\(sig):::\(token)" + (withPrivate ? ":::\(priv)" : "")
        return "\(scheme)://token=" + Data(payload.utf8).base64EncodedString()
    }

    @Test func launchTokenKeepsNoPrivateToken() {
        let r = M.parseLaunch(launchUrl(M.md5Hex(Y.base + passport)), passport: passport, siteUrls: [Y.base])
        guard case .ok(let t, let hadPrivate, let scheme) = r else { Issue.record("not ok"); return }
        #expect(t == token && hadPrivate && scheme == "moodlemobile")
        #expect(!r.description.contains(token) && !r.description.contains(priv))
        if case .ok(_, let p, _) = M.parseLaunch(launchUrl(M.md5Hex(Y.base + passport), withPrivate: false), passport: passport, siteUrls: [Y.base]) {
            #expect(!p)
        } else { Issue.record("no-private launch not ok") }
    }

    @Test func badSignatureAndEncoding() {
        let r = M.parseLaunch(launchUrl(M.md5Hex("https://evil.example\(passport)")), passport: passport, siteUrls: [Y.base])
        #expect(r.description == "Bad(서명 불일치)")
        if case .ok = M.parseLaunch("moodlemobile://token=%%%", passport: passport, siteUrls: [Y.base]) { Issue.record("garbage accepted") }
        // 퍼센트 인코딩·끝 슬래시가 붙어도 푼다(끝의 '='를 뺀 base64도).
        let plain = launchUrl(M.md5Hex(Y.base + passport), withPrivate: false)
        let encoded = plain.replacingOccurrences(of: "=", with: "%3D").replacingOccurrences(of: "token%3D", with: "token=") + "/"
        if case .ok = M.parseLaunch(encoded, passport: passport, siteUrls: [Y.base]) {} else { Issue.record("encoded not ok") }
        let unpadded = String(plain.reversed().drop(while: { $0 == "=" }).reversed())
        if case .ok = M.parseLaunch(unpadded, passport: passport, siteUrls: [Y.base]) {} else { Issue.record("unpadded not ok") }
        #expect(M.md5Hex("abc") == "900150983cd24fb0d6963f7d28e17f72")
    }

    @Test func publicConfig() {
        let cfg = M.publicConfig(#"[{"error":false,"data":{"wwwroot":"https://ys.learnus.org","forcedurlscheme":"ysapp","typeoflogin":1}}]"#, Y)
        #expect(cfg.scheme == "ysapp" && cfg.siteUrls == [Y.base])
        #expect(M.publicConfig("<html>", Y) == M.PublicConfig(scheme: M.DEFAULT_SCHEME, siteUrls: [Y.base]))
        #expect(M.launchUrl(Y, service: "moodle_mobile_app", passport: passport, scheme: "moodlemobile")
            .hasPrefix("https://ys.learnus.org/admin/tool/mobile/launch.php?service=moodle_mobile_app&passport="))
    }

    @Test func navigation() {
        #expect(M.navigation("https://ys.learnus.org/login.php", Y) == .load)
        #expect(M.navigation("https://infra.yonsei.ac.kr/sso/x", Y) == .load)
        #expect(M.navigation("https://evil-yonsei.ac.kr/", Y) == .block)
        #expect(M.navigation("https://www.google.com/", Y) == .block)
        #expect(M.navigation("http://ys.learnus.org/", Y) == .block)
        #expect(M.navigation("javascript:alert(1)", Y) == .block)
        #expect(M.navigation("moodlemobile://token=abc", Y) == .token)
        #expect(M.navigation("customscheme://token=abc", Y) == .token)
        #expect(M.navigation("intent://x#Intent;scheme=y;end", Y) == .externalApp)
        #expect(M.navigation("https://klms.kaist.ac.kr/", Y) == .block)
        #expect(M.logUrl("moodlemobile://token=abc") == "moodlemobile:…")
        #expect(M.logUrl("https://ys.learnus.org/my/?id=1") == "https://ys.learnus.org/my/")
        #expect(M.logUrl("https://www.google.com/search?q=1", hostOnly: true) == "https://www.google.com")
    }

    @Test func landing() {
        #expect(M.isLanding("https://ys.learnus.org/", Y))
        #expect(M.isLanding("https://ys.learnus.org/my/", Y))
        #expect(!M.isLanding("https://ys.learnus.org/login.php", Y))
        #expect(!M.isLanding("https://ys.learnus.org/passni/sso/spLogin2.php", Y))
        #expect(!M.isLanding("https://ys.learnus.org/admin/tool/mobile/launch.php?service=x", Y))
        #expect(!M.isLanding("https://infra.yonsei.ac.kr/", Y))
        #expect(M.isLaunchPage("https://ys.learnus.org/admin/tool/mobile/launch.php?service=x", Y))
    }

    @Test func kaistSite() {
        let k = M.KAIST
        #expect(k.host == "klms.kaist.ac.kr")
        #expect(k.loginUrl == "https://klms.kaist.ac.kr/login/ssologin.php")
        #expect(k.restUrl == "https://klms.kaist.ac.kr/webservice/rest/server.php?moodlewsrestformat=json")
        for u in ["https://klms.kaist.ac.kr/login/ssologin.php", "https://sso.kaist.ac.kr/auth/twofactor/mfa/login2Factor", "https://klms.kaist.ac.kr/"] {
            #expect(M.navigation(u, k) == .load)
        }
        for u in ["https://kaist.ac.kr.evil.com/", "https://evilkaist.ac.kr/", "http://klms.kaist.ac.kr/", "https://ys.learnus.org/"] {
            #expect(M.navigation(u, k) == .block)
        }
        #expect(k.isSso("sso.kaist.ac.kr") && !k.isSso("klms.kaist.ac.kr") && !k.isSso("www.kaist.ac.kr"))
        #expect(M.isLanding("https://klms.kaist.ac.kr/my/", k))
        #expect(!M.isLanding("https://klms.kaist.ac.kr/local/applogin/login_success.php", k))
        #expect(M.parseLaunch(launchUrl(M.md5Hex(Y.base + passport)), passport: passport, siteUrls: [k.base]).description == "Bad(서명 불일치)")
    }
}

struct MoodleCanvasTests {
    let site = MoodleLogin.YONSEI

    @Test func terms() {
        #expect(MoodleLogin.YONSEI.termName("2026_20_CSI2103_01") == "2026년 2학기")
        #expect(MoodleLogin.YONSEI.termName("2026_11_X") == "2026년 여름학기")
        #expect(MoodleLogin.YONSEI.termName("2026_99_Y") == nil)
        #expect(MoodleLogin.KAIST.termName("2026_3_CS.10001_") == "2026년 2학기")
        #expect(MoodleLogin.KAIST.termName("2026_1_X") == "2026년 1학기")
        #expect(MoodleCanvas.term("20261_X") == nil)
        #expect(EtlLogic.termRank(MoodleLogin.YONSEI.termName("2026_20_A")) != nil)
    }

    @Test func fileUrlsCarryTokenOnlyOnSite() {
        #expect(MoodleCanvas.withToken("https://ys.learnus.org/webservice/pluginfile.php/1/a.pdf?forcedownload=1&token=old#x", "TK", site)
            == "https://ys.learnus.org/webservice/pluginfile.php/1/a.pdf?forcedownload=1&token=TK")
        #expect(MoodleCanvas.withToken("https://evil.example/a.pdf", "TK", site) == nil)
        #expect(MoodleCanvas.withToken("http://ys.learnus.org/a.pdf", "TK", site) == nil)
        #expect(MoodleCanvas.webserviceUrl("https://ys.learnus.org/pluginfile.php/9/b.zip", site) == "https://ys.learnus.org/webservice/pluginfile.php/9/b.zip")
        #expect(MoodleCanvas.webserviceUrl("https://ys.learnus.org/webservice/pluginfile.php/9/b.zip", site) == nil)
    }

    @Test func moodleErrors() {
        #expect(MoodleCanvas.moodleError(JSONObject().put("errorcode", "invalidtoken").put("message", "Invalid token"), "f", "LearnUs") is EtlAuthException)
        #expect(MoodleCanvas.moodleError(JSONObject().put("errorcode", "nopermissions"), "f", "LearnUs")?.kind == "forbidden")
        #expect(MoodleCanvas.moodleError(JSONObject().put("errorcode", "invalidrecord"), "f", "LearnUs")?.kind == "http-404")
        let other = MoodleCanvas.moodleError(JSONObject().put("exception", "x").put("errorcode", "weird code!").put("message", "secret value"), "f", "LearnUs")
        #expect(other?.message == "LearnUs 오류: f (?)")
        #expect(MoodleCanvas.moodleError(JSONObject().put("id", 1), "f", "LearnUs") == nil)
        #expect(MoodleCanvas.moodleError(JSONArray(), "f", "LearnUs") == nil)
    }
}

/// 가짜 HTTP: 함수 이름 → 응답. 부른 함수와 받은 주소를 기록한다.
final class FakeMoodleTransport: MoodleTransport, @unchecked Sendable {
    let lock = NSLock()
    var calls: [String] = []
    var forms: [[String: String]] = []
    var gets: [String] = []
    var rest: [String: ([String: String]) -> Any] = [:]
    var files: [String: (Int, String?, String?, Data)] = [:]

    func post(_ url: String, form: String) async throws -> (Int, Data) {
        var args: [String: String] = [:]
        for p in form.split(separator: "&") {
            let kv = p.split(separator: "=", maxSplits: 1).map { String($0).replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? "" }
            args[kv[0]] = kv.count > 1 ? kv[1] : ""
        }
        let fn = args["wsfunction"] ?? ""
        let handler: (([String: String]) -> Any)? = lock.withLock {
            calls.append(fn)
            forms.append(args)
            return rest[fn]
        }
        let out = handler?(args) ?? JSONObject().put("exception", "x").put("errorcode", "invalidparameter")
        let text = (out as? JSONObject)?.toString() ?? (out as? JSONArray)?.toString() ?? "{}"
        return (url == MoodleLogin.YONSEI.restUrl ? 200 : 500, Data(text.utf8))
    }

    func get(_ url: String) async throws -> MoodleResponse {
        let hit: (Int, String?, String?, Data)? = lock.withLock {
            gets.append(url)
            return files[url.substringBefore("?")]
        }
        let (code, loc, type, data) = hit ?? (404, nil, "text/html", Data())
        let f = FileManager.default.temporaryDirectory.appendingPathComponent("fake-moodle-\(UUID().uuidString)")
        try data.write(to: f)
        return MoodleResponse(code: code, location: loc, contentType: type, file: f)
    }
}

struct MoodleBackendTests {
    let site = MoodleLogin.YONSEI
    let tk = "0123456789abcdef0123456789abcdef"

    func sec(_ iso: String) -> Int64 { Int64(ISO8601DateFormatter().date(from: iso)!.timeIntervalSince1970) }

    func cfg(_ plugin: String, _ name: String, _ value: String) -> JSONObject {
        JSONObject().put("plugin", plugin).put("subtype", "assignsubmission").put("name", name).put("value", value)
    }

    func fixture() -> FakeMoodleTransport {
        let f = FakeMoodleTransport()
        f.rest["core_webservice_get_site_info"] = { _ in JSONObject().put("userid", 77).put("fullname", "홍 길동").put("firstname", "길동") }
        f.rest["core_enrol_get_users_courses"] = { _ in
            JSONArray([JSONObject().put("id", 11).put("fullname", "자료구조").put("shortname", "CSI2103-01").put("idnumber", "2026_20_CSI2103_01"),
                       JSONObject().put("id", 5).put("fullname", "지난 학기").put("shortname", "X").put("idnumber", "2026_10_X")])
        }
        f.rest["gradereport_overview_get_course_grades"] = { _ in JSONObject().put("grades", JSONArray([JSONObject().put("courseid", 11).put("grade", "88.00")])) }
        f.rest["mod_assign_get_assignments"] = { a in
            let cid = Int64(a["courseids[0]"] ?? "") ?? 0
            let list: [JSONObject] = cid != 11 ? [] : [
                JSONObject().put("id", 101).put("cmid", 9101).put("name", "과제1").put("duedate", self.sec("2026-11-18T14:59:00Z")).put("grade", 100)
                    .put("configs", JSONArray([self.cfg("file", "enabled", "1"), self.cfg("file", "filetypeslist", ".pdf, .hwp document")])),
                JSONObject().put("id", 102).put("cmid", 9102).put("name", "과제2").put("duedate", self.sec("2026-11-19T14:59:00Z")).put("grade", 100)
                    .put("configs", JSONArray([self.cfg("file", "enabled", "1")])),
                JSONObject().put("id", 103).put("cmid", 9103).put("name", "과제3").put("duedate", self.sec("2026-11-10T14:59:00Z")).put("grade", 10),
            ]
            return JSONObject().put("courses", JSONArray([JSONObject().put("id", cid).put("assignments", JSONArray(list))]))
        }
        f.rest["gradereport_user_get_grade_items"] = { _ in
            JSONObject().put("usergrades", JSONArray([JSONObject().put("gradeitems", JSONArray([
                JSONObject().put("itemname", "과제3").put("itemtype", "mod").put("itemmodule", "assign").put("iteminstance", 103).put("cmid", 9103)
                    .put("graderaw", 9.5).put("gradeformatted", "9.50").put("grademax", 10),
                JSONObject().put("itemname", JSONObject.NULL).put("itemtype", "course").put("graderaw", 9.5).put("gradeformatted", "9.50").put("grademax", 110),
            ]))]))
        }
        f.rest["mod_assign_get_submission_status"] = { a in
            let sub: JSONObject
            switch a["assignid"] {
            case "101": sub = JSONObject().put("status", "submitted").put("timemodified", self.sec("2026-11-19T01:00:00Z")).put("plugins", JSONArray([
                JSONObject().put("type", "file").put("fileareas", JSONArray([JSONObject().put("files", JSONArray([
                    JSONObject().put("filename", "report.pdf").put("filesize", 0).put("mimetype", "application/pdf")
                        .put("fileurl", "https://ys.learnus.org/webservice/pluginfile.php/1/assignsubmission_file/submission_files/5/report.pdf")]))]))]))
            case "102": sub = JSONObject().put("status", "draft").put("timemodified", self.sec("2026-11-19T00:00:00Z"))
            default: sub = JSONObject().put("status", "submitted").put("timemodified", self.sec("2026-11-09T00:00:00Z"))
            }
            return JSONObject().put("lastattempt", JSONObject().put("submission", sub))
        }
        f.rest["core_course_get_contents"] = { a in
            guard a["courseid"] == "11" else { return JSONArray() }
            return JSONArray([JSONObject().put("id", 300).put("name", "1주차").put("modules", JSONArray([
                JSONObject().put("id", 7001).put("modname", "ubfile").put("url", "https://ys.learnus.org/mod/ubfile/view.php?id=7001").put("uservisible", true)
                    .put("contents", JSONArray([JSONObject().put("type", "file").put("filename", "강의1.pdf").put("filesize", 5).put("mimetype", "application/pdf")
                        .put("fileurl", "https://ys.learnus.org/webservice/pluginfile.php/555/mod_ubfile/content/0/a.pdf?forcedownload=1")])),
                JSONObject().put("id", 7002).put("modname", "folder").put("uservisible", false)
                    .put("contents", JSONArray([JSONObject().put("type", "url").put("filename", "x"),
                                                JSONObject().put("type", "file").put("filename", "풀이.zip").put("filesize", 9).put("fileurl", "https://ys.learnus.org/pluginfile.php/9/b.zip")])),
                JSONObject().put("id", 7003).put("modname", "vod").put("contents", JSONArray([JSONObject().put("type", "file").put("filename", "v.mp4")])),
                JSONObject().put("id", 7004).put("modname", "ubboard").put("name", "공지사항"),
            ]))])
        }
        f.rest["core_course_get_course_module"] = { a in JSONObject().put("cm", JSONObject().put("id", Int64(a["cmid"] ?? "") ?? 0).put("course", 11)) }
        return f
    }

    func client(_ f: FakeMoodleTransport) throws -> EtlClient {
        try EtlClient(tk, lms: MoodleBackend(token: tk, site: site, transport: f))
    }

    @Test func coursesAndCurrentTerm() async throws {
        let f = fixture()
        let c = try client(f)
        let courses = try await c.getAll(CourseAssignments.COURSES_PATH)
        #expect(courses.map { $0.optLong("id") } == [11, 5])
        #expect(EtlLogic.currentCourses(courses).map { $0.optLong("id") } == [11])
        #expect(courses[0].optString("html_url") == "https://ys.learnus.org/course/view.php?id=11")
        let me = try await c.getObject("/api/v1/users/self")
        #expect(me.optString("name") == "홍 길동")
        // 토큰은 REST 본문에만 간다.
        #expect(f.forms.allSatisfy { $0["wstoken"] == tk })
    }

    @Test func assignmentsMapToCanvas() async throws {
        let c = try client(fixture())
        let list = try await c.getAll("/api/v1/courses/11/assignments?include[]=submission")
        #expect(list.map { $0.optLong("id") } == [101, 102, 103])
        let a1 = list[0], a2 = list[1], a3 = list[2]
        #expect(a1.optJSONObject("submission")?.optString("workflow_state") == "submitted")
        #expect(a1.optJSONObject("submission")?.optBoolean("late") == true)
        #expect(a1.optJSONArray("allowed_extensions")?.optString(0) == "pdf")
        #expect(a1.optString("html_url") == "https://ys.learnus.org/mod/assign/view.php?id=9101")
        #expect(a2.optJSONObject("submission")?.optString("workflow_state") == "unsubmitted") // 초안은 미제출
        #expect(EtlLogic.isMissing(a2, ISO8601DateFormatter().date(from: "2026-11-20T03:00:00Z")!))
        #expect(a3.optJSONObject("submission")?.optString("workflow_state") == "graded")
        #expect(a3.optDouble("points_possible") == 10)
        let gb = try await c.get("/api/v1/courses/11/grade_items") as? JSONArray
        #expect(gb?.optJSONObject(1)?.optString("name") == "과목 합계")
    }

    @Test func filesAndSiteFileIds() async throws {
        let c = try client(fixture())
        let files = try await c.getAll("/api/v1/courses/11/files?per_page=100")
        #expect(files.map { $0.optLong("id") } == [7_001_000, 7_002_001])
        #expect(files[1].optBoolean("locked_for_user"))
        let one = try await c.getObject("/api/v1/files/7001000") // 과목을 모르면 모듈로 찾는다
        #expect(one.optString("display_name") == "강의1.pdf")
        let list = { try await c.getAll("/api/v1/courses/11/files?per_page=100") }
        let page = try await MoodleCanvas.siteFileId("https://ys.learnus.org/mod/ubfile/view.php?id=7001", site, 11, list)
        #expect(page?.0 == 7_001_000)
        let plugin = try await MoodleCanvas.siteFileId("https://ys.learnus.org/pluginfile.php/9/b.zip", site, 11, list)
        #expect(plugin?.0 == 7_002_001)
        #expect(try await MoodleCanvas.siteFileId("7001", site, 11, list)?.0 == 7_001_000) // 모듈 번호
        #expect(try await MoodleCanvas.siteFileId("7001000", site, 11, list) == nil) // 이미 파일 id
        #expect(try await MoodleCanvas.siteFileId("https://myetl.snu.ac.kr/files/1", site, 11, list) == nil)
        let shaped = MoodleCanvas.filesForAssistant(JSONObject().put("files", JSONArray([JSONObject().put("id", 7_001_000).put("url", "https://ys.learnus.org/mod/ubfile/view.php?id=7001")])), 11)
        let f0 = shaped.optJSONArray("files")?.optJSONObject(0)
        #expect(f0?.has("url") == false && f0?.optString("page_url").hasPrefix("https://ys.learnus.org/mod/ubfile/") == true)
        #expect(f0?.optJSONObject("download_args")?.optLong("course_id") == 11)
    }

    @Test func allowlistAndUnknownPaths() async throws {
        #expect(MoodleBackend.allowed("core_course_get_contents"))
        #expect(!MoodleBackend.allowed("core_course_view_course"))
        #expect(!MoodleBackend.allowed("mod_assign_save_submission"))
        #expect(!MoodleBackend.allowed("mod_ubboard_get_articles"))
        let f = fixture()
        let c = try client(f)
        await #expect(throws: EtlException.self) { try await c.lms!.call("mod_assign_submit_for_grading") }
        #expect(!f.calls.contains("mod_assign_submit_for_grading")) // 보내기 전에 막는다
        #expect((try await c.getAll("/api/v1/announcements?context_codes[]=course_11")).isEmpty)
        await #expect(throws: EtlException.self) { try await c.get("/api/v1/users/self/tokens") }
    }

    @Test func downloadAddsTokenOnlyInsideSite() async throws {
        let f = fixture()
        f.files["https://ys.learnus.org/webservice/pluginfile.php/9/b.zip"] = (302, "https://ys.learnus.org/webservice/pluginfile.php/9/c.zip", nil, Data())
        f.files["https://ys.learnus.org/webservice/pluginfile.php/9/c.zip"] = (200, nil, "application/zip", Data("PK".utf8))
        f.files["https://ys.learnus.org/webservice/pluginfile.php/8/x.zip"] = (302, "https://evil.example/x.zip", nil, Data())
        f.files["https://ys.learnus.org/webservice/pluginfile.php/7/e.json"] = (200, nil, "application/json", Data(#"{"errorcode":"invalidtoken","exception":"x"}"#.utf8))
        let c = try client(f)
        let dest = FileManager.default.temporaryDirectory.appendingPathComponent("moodle-dl-\(UUID().uuidString).zip")
        defer { try? FileManager.default.removeItem(at: dest) }
        let d = try await c.download("https://ys.learnus.org/pluginfile.php/9/b.zip", to: dest)
        #expect(d.bytes == 2)
        #expect(f.gets.allSatisfy { $0.hasPrefix("https://ys.learnus.org/") && $0.contains("token=") })
        await #expect(throws: EtlException.self) { try await c.download("https://ys.learnus.org/pluginfile.php/8/x.zip", to: dest) }
        #expect(!f.gets.contains { $0.contains("evil.example") })
        await #expect(throws: EtlAuthException.self) { try await c.download("https://ys.learnus.org/webservice/pluginfile.php/7/e.json", to: dest) }
        await #expect(throws: EtlException.self) { try await c.download("https://evil.example/a.pdf", to: dest) }
    }
}

struct MoodleBoardTests {
    let y = MoodleLogin.YONSEI
    let k = MoodleLogin.KAIST
    let today = DayDate.of(2026, 12, 5)
    let listUrl = "https://ys.learnus.org/mod/ubboard/view.php?id=77"

    @Test func allowedPaths() {
        #expect(MoodleBoard.allowed("https://ys.learnus.org/mod/ubboard/view.php?id=77", y))
        #expect(MoodleBoard.allowed("https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=12345", y))
        for bad in [
            "http://ys.learnus.org/mod/ubboard/view.php?id=77",
            "https://evil.org/mod/ubboard/view.php?id=77",
            "https://klms.kaist.ac.kr/mod/ubboard/view.php?id=77",
            "https://u:p@ys.learnus.org/mod/ubboard/view.php?id=77",
            "https://ys.learnus.org:8443/mod/ubboard/view.php?id=77",
            "https://ys.learnus.org/mod/ubboard/action.php?id=77&bwid=1",
            "https://ys.learnus.org/mod/ubboard/write.php?id=77",
            "https://ys.learnus.org/mod/ubboard/view.php?id=77&action=delete",
            "https://ys.learnus.org/mod/ubboard/view.php?id=abc",
            "https://ys.learnus.org/mod/ubboard/view.php?id=1&id=2",
            "https://ys.learnus.org/mod/ubboard/../../login/index.php",
            "https://ys.learnus.org/mod/ubboard/%2e%2e/view.php?id=1",
            "https://ys.learnus.org/mod/forum/view.php?id=77",
            "javascript://ys.learnus.org/mod/ubboard/view.php?id=77",
        ] { #expect(!MoodleBoard.allowed(bad, y), "\(bad)") }
        #expect(MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/article.php?id=5&bwid=9", k))
        #expect(!MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/article_delete.php?id=5&bwid=9", k))
        #expect(!MoodleBoard.allowed("https://klms.kaist.ac.kr/mod/courseboard/action.php?id=5", k))
    }

    @Test func noticeBoardsFromContents() {
        let mods = JSONArray([
            JSONObject().put("id", 10).put("modname", "ubboard").put("name", "공지사항"),
            JSONObject().put("id", 11).put("modname", "ubboard").put("name", "질문 게시판"),
            JSONObject().put("id", 12).put("modname", "courseboard").put("name", "Notice"),
            JSONObject().put("id", 13).put("modname", "forum").put("name", "Announcements"),
            JSONObject().put("id", 14).put("modname", "ubboard").put("name", "공지(숨김)").put("uservisible", false),
        ])
        let b = MoodleBoard.noticeBoards(5, JSONArray([JSONObject().put("modules", mods)]))
        #expect(b.map(\.cmid) == [10, 12])
        #expect(b[0].url(y) == "https://ys.learnus.org/mod/ubboard/view.php?id=10")
        #expect(MoodleBoard.noticeBoards(5, JSONObject()).isEmpty)
    }

    let ubList = """
        <html><body><div role="main"><table class="table ubboard_table">
        <thead><tr><th>번호</th><th>제목</th><th>작성자</th><th>날짜</th><th>조회</th></tr></thead>
        <tbody>
        <tr><td>공지</td><td class="tal"><a href="https://ys.learnus.org/mod/ubboard/article.php?id=77&amp;bwid=501">중간고사 시험 안내</a></td><td>홍길동</td><td>2026-12-04</td><td>31</td></tr>
        <tr><td>2</td><td class="tal"><a href="/mod/ubboard/article.php?id=77&bwid=502">강의자료 &amp; 참고</a> <span class="new">N</span></td><td>김교수</td><td>2026-11-20</td><td>5</td></tr>
        <tr><td>1</td><td><a href="javascript:void(0)">숨은 글</a></td><td>x</td><td>2026-11-01</td><td>1</td></tr>
        </tbody></table>
        <div class="pagination"><a href="#" onclick="go(2)">2</a></div></div></body></html>
        """

    @Test func ubboardList() throws {
        let rows = try #require(MoodleBoard.list(ubList, listUrl, y, today: today))
        #expect(rows.map(\.id) == [501, 502])
        #expect(rows[0].title == "중간고사 시험 안내" && rows[0].writer == "홍길동" && rows[0].date == DayDate.of(2026, 12, 4))
        #expect(rows[0].url == "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=501")
        #expect(rows[1].title == "강의자료 & 참고")
        #expect(rows[1].url == "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=502")
    }

    @Test func emptyAndUnreadable() throws {
        let empty = #"<table class="ubboard_table"><thead><tr><th>번호</th><th>제목</th><th>작성자</th><th>날짜</th><th>조회</th></tr></thead><tbody><tr><td colspan="5">등록된 글이 없습니다.</td></tr></tbody></table>"#
        #expect(MoodleBoard.list(empty, listUrl, y, today: today) == [])
        let noHead = #"<table class="ubboard_table"><tr><td>1</td><td><a href="article.php?id=77&bwid=9">제목</a></td><td>나</td><td>2026.12.01</td><td>0</td></tr></table>"#
        let r = try #require(MoodleBoard.list(noHead, listUrl, y, today: today)?.first)
        #expect(r.id == 9 && r.date == DayDate.of(2026, 12, 1) && r.writer == "나")
        #expect(MoodleBoard.list("<html><body><p>점검 중</p></body></html>", listUrl, y, today: today) == nil)
        #expect(MoodleBoard.list("<table><tr><th>이름</th><th>값</th></tr><tr><td>a</td><td>b</td></tr></table>", listUrl, y, today: today) == nil)
    }

    @Test func tolerantEnglishHeaders() throws {
        let html = #"""
            <div><table class="layout"><tr><th>Title</th></tr><tr><td>menu</td></tr></table>
            <table class="board-list"><thead><tr><th>No</th><th>Writer</th><th>Title</th><th>Hit</th><th>Date</th></tr></thead><tbody>
            <tr><td>3</td><td>Prof. Lee</td><td><a href="/mod/courseboard/article.php?id=5&amp;aid=77">Midterm exam room</a></td><td>10</td><td>12-03</td></tr>
            </tbody></table></div>
            """#
        let r = try #require(MoodleBoard.list(html, "https://klms.kaist.ac.kr/mod/courseboard/view.php?id=5", k, today: today)?.first)
        #expect(r.id == 77 && r.writer == "Prof. Lee" && r.title == "Midterm exam room" && r.date == DayDate.of(2026, 12, 3))
    }

    @Test func dates() {
        #expect(MoodleBoard.date("2026-12-04", today: today) == DayDate.of(2026, 12, 4))
        #expect(MoodleBoard.date("26.12.04", today: today) == DayDate.of(2026, 12, 4))
        #expect(MoodleBoard.date("12-31", today: today) == DayDate.of(2025, 12, 31))
        #expect(MoodleBoard.date("14:05", today: today) == today)
        #expect(MoodleBoard.date("어제", today: today) == nil)
        #expect(MoodleBoard.dateTime("2026-12-04 14:30", today: today) == ISO8601DateFormatter().date(from: "2026-12-04T05:30:00Z"))
        #expect(MoodleBoard.dateTime("2026-12-04", today: today) == nil)
    }

    @Test func article() throws {
        let html = #"""
            <html><body><div class="ubboard_view"><div class="well">
            <div class="subject">중간고사 시험 안내</div>
            <div class="info"><div class="writer">작성자 : 홍길동</div><div class="date">2026-12-04 14:30</div><div class="hit">조회 31</div></div>
            <div class="content"><div class="text_to_html"><p>시험은 12월 10일(수) 19:00</p><p>장소: 공학관 101<br>계산기 지참</p><script>var x = 1;</script></div></div>
            </div><form method="post" action="/mod/ubboard/action.php"><input type="hidden" name="sesskey" value="S"></form></div></body></html>
            """#
        let a = try #require(MoodleBoard.article(html, today: today))
        #expect(a.title == "중간고사 시험 안내" && a.writer == "홍길동")
        #expect(a.postedAt == ISO8601DateFormatter().date(from: "2026-12-04T05:30:00Z"))
        #expect(a.text == "시험은 12월 10일(수) 19:00\n\n장소: 공학관 101\n계산기 지참")
        #expect(!a.description.contains("시험"))
        #expect(MoodleBoard.article("<html><body><div>로그인하세요</div></body></html>", today: today) == nil)
        let other = #"<div id="region-main"><h3 class="title">휴강 안내</h3><span class="date">2026.12.05 09:00</span><div class="board_content">내일 휴강</div></div>"#
        let b = try #require(MoodleBoard.article(other, today: today))
        #expect(b.title == "휴강 안내" && b.text == "내일 휴강" && b.postedAt != nil)
    }

    @Test func sessionEnded() {
        let art = "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=1"
        #expect(MoodleBoard.sessionEnded(code: 303, location: "https://ys.learnus.org/login/index.php", body: nil, pageUrl: art, y))
        #expect(MoodleBoard.sessionEnded(code: 302, location: "/login.php", body: nil, pageUrl: art, y))
        #expect(MoodleBoard.sessionEnded(code: 302, location: "https://infra.yonsei.ac.kr/sso/login", body: nil, pageUrl: art, y))
        #expect(MoodleBoard.sessionEnded(code: 200, location: nil, body: #"<html><body id="page-login-index" class="x">"#, pageUrl: art, y))
        #expect(!MoodleBoard.sessionEnded(code: 303, location: "https://ys.learnus.org/course/view.php?id=3", body: nil, pageUrl: art, y))
        #expect(!MoodleBoard.sessionEnded(code: 302, location: nil, body: nil, pageUrl: art, y))
        #expect(!MoodleBoard.sessionEnded(code: 404, location: nil, body: nil, pageUrl: art, y))
        #expect(!MoodleBoard.sessionEnded(code: 200, location: nil, body: ubList, pageUrl: listUrl, y))
    }

    @Test func canvasShape() {
        let row = MoodleBoard.Row(id: 501, title: "중간고사 시험 안내", writer: "홍길동", date: DayDate.of(2026, 12, 4),
                                  url: "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=501")
        let c = MoodleBoard.canvas(row, 3, body: nil, postedAt: nil)
        #expect(c.optString("context_code") == "course_3")
        #expect(c.optString("posted_at") == "2026-12-03T15:00:00Z")
        #expect(c.optString("message") == "")
        #expect(Queries.announcementCategory(row.title, nil) == .EXAM)
    }
}

/// 앱 안 학교 브라우저: 열 주소, 이동 규칙, 쿠키 넣기, 다시 로그인하고 원래 글로 돌아가기.
struct MoodleBrowseTests {
    let y = MoodleLogin.YONSEI
    let art = "https://ys.learnus.org/mod/ubboard/article.php?id=7&bwid=99"

    @Test func opensOnlyThisSite() {
        #expect(MoodleBrowse.opens(art, y))
        #expect(!MoodleBrowse.opens("http://ys.learnus.org/mod/ubboard/article.php?id=7", y))
        #expect(!MoodleBrowse.opens("https://infra.yonsei.ac.kr/sso/login", y))
        #expect(!MoodleBrowse.opens(art, MoodleLogin.KAIST))
        #expect(!MoodleBrowse.opens(art, nil)) // 서울대·가상 eTL
    }

    @Test func navigation() {
        #expect(MoodleBrowse.navigation(art, y) == .load)
        #expect(MoodleBrowse.navigation("https://infra.yonsei.ac.kr/sso/login", y) == .load)
        #expect(MoodleBrowse.navigation("https://www.youtube.com/watch?v=1", y) == .safari)
        #expect(MoodleBrowse.navigation("https://other.learnus.org/x", y) == .safari)
        #expect(MoodleBrowse.navigation("https://u:p@ys.learnus.org/", y) == .block)
        #expect(MoodleBrowse.navigation("http://ys.learnus.org/", y) == .block)
        #expect(MoodleBrowse.navigation("javascript:alert(1)", y) == .block)
        #expect(MoodleBrowse.navigation("moodlemobile://token=abc", y) == .block)
        #expect(MoodleBrowse.navigation("passni://auth?x=1", y) == .externalApp)
        let k = MoodleLogin.KAIST
        #expect(MoodleBrowse.navigation("https://sso.kaist.ac.kr/auth", k) == .load)
        #expect(MoodleBrowse.navigation("https://portal.kaist.ac.kr/", k) == .safari)
    }

    @Test func cookiesRoundTrip() {
        let c = MoodleBrowse.cookies("MoodleSessionys=abc; x=1=2; =bad; noeq", y)
        #expect(c.map(\.name) == ["MoodleSessionys", "x"])
        #expect(c.count == 2 && c[1].value == "1=2")
        #expect(c.allSatisfy { $0.domain == "ys.learnus.org" && $0.isSecure && $0.path == "/" })
        #expect(EtlLoginLogic.cookieHeader(c, for: y.base + "/") == "MoodleSessionys=abc; x=1=2")
        #expect(MoodleBrowse.cookies(nil, y).isEmpty)
    }

    @Test func reloginReturnsToTargetOnce() {
        var r = MoodleBrowse.Relogin(target: art)
        #expect(r.pageFinished(art, y) == .none) // 세션이 살아 있으면 그대로
        #expect(r.pageFinished("https://ys.learnus.org/login.php", y) == .login)
        #expect(r.pageFinished("https://infra.yonsei.ac.kr/sso/login", y) == .login)
        #expect(r.pageFinished("https://ys.learnus.org/passni/sso/spLogin.php", y) == .none) // SSO 처리 단계
        #expect(r.pageFinished("https://ys.learnus.org/", y) == .loggedIn(goTo: art))
        #expect(r.pageFinished(art, y) == .none)
        // 또 끝나서 다시 로그인하면 쿠키는 다시 저장하되 원래 주소로는 다시 가지 않는다.
        #expect(r.pageFinished("https://ys.learnus.org/login/index.php", y) == .login)
        #expect(r.pageFinished("https://ys.learnus.org/my/", y) == .loggedIn(goTo: nil))
    }

    @Test func reloginLandingOnTargetNeedsNoJump() {
        var r = MoodleBrowse.Relogin(target: art)
        #expect(r.pageFinished("https://ys.learnus.org/login.php", y) == .login)
        #expect(r.pageFinished(art + "#top", y) == .loggedIn(goTo: nil))
        let k = MoodleLogin.KAIST
        let target = "https://klms.kaist.ac.kr/mod/courseboard/article.php?id=1&bwid=2"
        var rk = MoodleBrowse.Relogin(target: target)
        #expect(rk.pageFinished("https://klms.kaist.ac.kr/login/ssologin.php", k) == .login)
        #expect(rk.pageFinished("https://sso.kaist.ac.kr/auth/twofactor", k) == .login)
        #expect(rk.pageFinished("https://klms.kaist.ac.kr/my/", k) == .loggedIn(goTo: target))
    }
}

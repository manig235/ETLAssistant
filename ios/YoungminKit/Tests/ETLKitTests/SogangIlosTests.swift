import Foundation
import Testing
@testable import ETLKit

/// 서강대학교 eClass(ILOS, 2026-12-19, Android `SogangSchoolTest`와 같은 조각·같은 기대값): 학교 값, 로그인 착지, 요청 허용 표, 세션 끝 판정,
/// 화면 조각 읽기, Canvas 경로 바꾸기. 조각은 학생 브라우저 골격 보고서(`docs/sogang.md`)의 태그·class 구조를 따라 손으로 만든 것이다.
/// 응답기의 정적 상태(세션·마감 기록·쿠키 저장)를 바꾸므로 직렬로 돈다.
@Suite(.serialized) final class SogangIlosTests {
    init() { Self.resetStatics() }
    deinit { Self.resetStatics() }

    static func resetStatics() {
        IlosBackend.reset()
        IlosBackend.detailStore = nil
        IlosBackend.onCookieChange = nil
    }

    // MARK: 학교 값·로그인

    @Test func schoolValues() {
        let s = School.sogang
        #expect(School.byId("sogang") == s)
        #expect(s.lmsName == "서강대학교 eClass" && s.lmsLabel == "서강대학교 eClass")
        #expect(s.origin == "https://cyber.sogang.ac.kr")
        #expect(s.courseUrl(5) == IlosLogin.MAIN_URL)
        #expect(s.cookieSession && s != .snu && !s.canvasApi && s.moodle == nil)
        #expect(School.snu.canvasApi && School.korea.canvasApi && !School.yonsei.canvasApi)
        #expect(!s.meal && !s.newFileAlerts && School.korea.newFileAlerts && School.snu.newFileAlerts)
        #expect(["etl_get", "etl_syllabus", "etl_boards", "snu_menu"].allSatisfy { s.hiddenTools.contains($0) })
        #expect(s.cookieSsoName == "서강대" && School.korea.cookieSsoName == "고려대")
        #expect(s.emblem == "SG" && s.schoolName == "서강대학교")
        #expect(SchoolMode.tokenKey(.sogang) == "sogang_session_blob")
        // "eClass"는 받침 없이 읽힌다.
        #expect(s.lms("eTL이 준 분포, eTL 토큰을 확인") == "서강대학교 eClass가 준 분포, 서강대학교 eClass 로그인 정보를 확인")
        #expect(!s.noLoginError.contains("토큰") && !s.authNoticeTitle.contains("토큰"))
        #expect(s.ownsUrl(IlosLogin.MAIN_URL) && !s.ownsUrl("https://eclass.sogang.ac.kr/ilos/main/main_form.acl"))
    }

    @Test func loginNavigationAndLanding() {
        #expect(IlosLogin.navigation(IlosLogin.START_URL) == .load)
        #expect(IlosLogin.navigation("https://saint.sogang.ac.kr/irj/portal") == .load)
        #expect(IlosLogin.navigation("https://www.google.com/") == .browser)
        #expect(IlosLogin.navigation("https://sogang.ac.kr.evil.com/") == .browser)
        #expect(IlosLogin.navigation("http://cyber.sogang.ac.kr/ilos/main/main_form.acl") == .block)
        #expect(IlosLogin.navigation("javascript:alert(1)") == .block)
        #expect(IlosLogin.isLanding("https://cyber.sogang.ac.kr/ilos/main/main_form.acl"))
        #expect(IlosLogin.isLanding("https://cyber.sogang.ac.kr/ilos/main/main_form.acl?x=1"))
        for u in [IlosLogin.START_URL, "https://eclass.sogang.ac.kr/ilos/main/main_form.acl", "http://cyber.sogang.ac.kr/ilos/main/main_form.acl",
                  "https://u:p@cyber.sogang.ac.kr/ilos/main/main_form.acl", "https://cyber.sogang.ac.kr:8443/ilos/main/main_form.acl", nil] as [String?] {
            #expect(!IlosLogin.isLanding(u), "\(u ?? "nil")")
        }
        // JSESSIONID는 Path=/ilos라 쿠키는 /ilos 아래 주소로 읽는다.
        #expect(IlosLogin.MAIN_URL.hasPrefix("https://cyber.sogang.ac.kr/ilos/"))
    }

    @Test func cookieValuesAreRedacted() {
        let cookie = "JSESSIONID=ABCDEF0123456789; fromSaint=Y; SCOUTER=x7s2h7p97ah7ds"
        #expect(KoreaCanvas.isPlausibleCookie(cookie))
        let secrets = EtlClient.secrets(cookie, cookie: true)
        #expect(secrets.contains(cookie) && secrets.contains("ABCDEF0123456789") && secrets.contains("x7s2h7p97ah7ds") && !secrets.contains("Y"))
        #expect(EtlClient.secrets("tok", cookie: false) == ["tok"] && EtlClient.secrets(nil).isEmpty)
    }

    /// 서버가 빼먹는 중간 인증서(Android `res/raw/sectigo_public_server_ca_ov_r36.pem`과 같은 값).
    @Test func bundledIntermediate() {
        #expect(IlosTrust.intermediate != nil)
        #expect(IlosTrust.intermediateSha256 == "65:42:D1:76:BE:D5:0F:19:3C:0C:E2:97:AE:44:EC:D8:A0:A8:6B:EC:2E:DE:68:27:69:34:40:59:B4:E7:85:30")
        #expect(IlosTrust.applies("cyber.sogang.ac.kr") && IlosTrust.applies("ECLASS.sogang.ac.kr.") && !IlosTrust.applies("saint.sogang.ac.kr")
                && !IlosTrust.applies("myetl.snu.ac.kr"))
    }

    // MARK: 허용 표

    @Test func allowList() {
        let ok = IlosBackend.allowed
        #expect(ok("POST", "/ilos/cls/st/co/eclass_room2.acl", ["KJKEY", "returnData", "returnURI", "encoding"]))
        #expect(ok("POST", "/ilos/cls/st/notice/notice_list.acl", ["display", "SCH_VALUE", "ODR", "encoding"]))
        #expect(ok("POST", "/ilos/cls/st/co/efile_list.acl", ["ud", "ky", "pf_st_flag", "CONTENT_SEQ", "encoding"]))
        #expect(ok("GET", "/ilos/cls/st/report/report_view_form.acl?RT_SEQ=1&encoding=utf-8", []))
        #expect(ok("GET", "/ilos/co/efile_download.acl?FILE_SEQ=1&CONTENT_SEQ=2", []))
        // 표에 없는 칸, 다른 방식, 표에 없는 경로
        #expect(!ok("POST", "/ilos/cls/st/notice/notice_list.acl", ["display", "BRD_ID"]))
        #expect(!ok("GET", "/ilos/cls/st/co/eclass_room2.acl", []))
        #expect(!ok("POST", "/ilos/main/main_form.acl", ["encoding"]))
        #expect(!ok("PUT", "/ilos/cls/st/activity/activity_list.acl", []))
        // 쓰기·읽음 표시·활동 핑·쪽지·로그아웃은 막는다.
        for p in ["/ilos/co/activity_continue_update.acl", "/ilos/cls/st/notice/notice_confirm.acl", "/ilos/cls/st/co/cmmt_insert.acl",
                  "/ilos/cls/st/report/report_delete.acl", "/ilos/cls/st/report/report_submit_check.acl", "/ilos/co/artl_autosave.acl",
                  "/ilos/message/msg_send_form.acl", "/ilos/lo/logout.acl", "/ilos/cls/st/board/open_material_insert_pop.acl",
                  "/ilos/cls/st/qna/qna_update_pop.acl", "/ilos/co/../cls/st/co/eclass_room2.acl", "/other/eclass_room2.acl"] {
            #expect(!ok("POST", p, ["encoding"]), "\(p)")
            #expect(!ok("GET", p, []), "\(p)")
        }
        // 표의 모든 경로가 쓰기 낱말 검사를 통과한다.
        for (p, fields) in IlosBackend.POST_ALLOW { #expect(ok("POST", p, fields), "\(p)") }
        for p in IlosBackend.GET_ALLOW { #expect(ok("GET", p, []), "\(p)") }
    }

    // MARK: 세션 끝

    @Test func sessionEnded() {
        // 익명 GET /ilos/main/main_form.acl 응답(2026-12-19, 공개 문구).
        let script = """
        <script type="text/javascript">
        alert("접속이 종료 되었습니다. 다시 로그인 하세요.");
        try {
          window.top.location.href="/ilos/main/member/login_form.acl";
        } catch (e) {
          window.top.location.href="/ilos/main/member/login_form.acl";
        }
        </script>
        """
        #expect(IlosParse.sessionEnded(code: 200, location: nil, body: script))
        // 익명 POST eclass_room2.acl 응답 모양.
        #expect(IlosParse.sessionEnded(code: 200, location: nil, body: "\n\n{\"isError\":true,\"message\":\"Session has been disconnected.\",\"messageCode\":\"E_NOSESSION\",\"count\":0}"))
        #expect(IlosParse.sessionEnded(code: 302, location: "https://cyber.sogang.ac.kr/ilos/main/member/login_form.acl", body: nil))
        #expect(IlosParse.sessionEnded(code: 302, location: "https://saint.sogang.ac.kr/", body: nil))
        #expect(!IlosParse.sessionEnded(code: 200, location: nil, body: MAIN))
        #expect(!IlosParse.sessionEnded(code: 200, location: nil, body: "{\"isError\":false,\"lectType\":\"1\",\"returnURL\":\"/ilos/cls/st/submain/submain_form.acl\"}"))
    }

    // MARK: 화면 조각

    @Test func parseCourses() {
        let cs = IlosParse.courses(MAIN)
        #expect(cs.count == 2)
        #expect(cs[0].kj == "KJ0000000000001A" && cs[0].name == "회로이론" && cs[0].code == "EEE2001-01")
        #expect(IlosParse.termName(cs[0].year, cs[0].termCode, cs[0].termText) == "2026년 2학기")
        #expect(cs[1].name == "Intro to CS") // card_title 없으면 title
        #expect(IlosParse.termName("2026", "1", nil) == "2026년 1학기")
        #expect(IlosParse.termName("2026", "W", "계절") == "2026년 동계")
        #expect(IlosParse.termName("2026", "9", nil) == "2026년")
        #expect(IlosParse.termName(nil, "2", nil) == nil)
        #expect(EtlLogic.termRank("2026년 2학기") == EtlLogic.termRank(IlosParse.termName("2026", "2", nil)))
    }

    @Test func parseActivities() {
        let acts = IlosParse.activities(ACTIVITIES)
        #expect(acts.map(\.type) == ["lecture_material", "report", "report", "zoom"])
        guard acts.count == 4 else { return }
        #expect(acts[0].num == "501" && acts[0].attachments == 2 && acts[0].week == 1)
        #expect(acts[1].isReport && acts[1].submitted && acts[1].num == "7001" && acts[1].title == "과제 1")
        #expect(!acts[2].submitted) // not_submit
        #expect(acts[2].num == "7002") // id가 숫자가 아니면 onclick 인자
        #expect(acts[2].unread)
        #expect(!acts[3].submitted) // submit_check도 not_submit도 없으면 미제출
    }

    @Test func parseDates() {
        let d = DayDate(year: 2026, month: 12, day: 10)!
        typealias DT = IlosParse.DateTime
        #expect(IlosParse.dateTimes("2026.12.10 오후 3:21") == [DT(d, IlosParse.Time(15, 21))])
        #expect(IlosParse.dateTimes("2026-12-10 15:21:30") == [DT(d, IlosParse.Time(15, 21))])
        #expect(IlosParse.dateTimes("2026.12.10 오전 12:05") == [DT(d, IlosParse.Time(0, 5))])
        #expect(IlosParse.dateTimes("2026년 12월 10일 (목) 23:59") == [DT(d, IlosParse.Time(23, 59))])
        #expect(IlosParse.dateTimes("2026.12.10") == [DT(d, nil)])
        #expect(IlosParse.dateTimes("2026.12.01 09:00 ~ 2026.12.10 23:59").count == 2)
        #expect(IlosParse.instant(DT(d, nil), endOfDay: true) == instant("2026-12-10T14:59:59Z"))
    }

    @Test func parseReport() {
        let r = IlosParse.report(REPORT)
        #expect(r.title == "과제 1 보고서")
        #expect(r.start == instant("2026-12-01T00:00:00Z")) // 09:00 KST
        #expect(r.due == instant("2026-12-10T14:59:00Z")) // 23:59 KST, 지각 칸은 무시
        #expect(r.points == 20)
        #expect(r.text.hasPrefix("설명 첫 줄") && r.text.contains("둘째 줄") && !r.text.contains("제출 내용"))
        #expect(r.efile?.fields == ["ud": "stu01", "ky": "KJ0000000000001A", "pf_st_flag": "2", "CONTENT_SEQ": "88001"])
        // 마감 칸이 따로 있으면 그 값.
        let explicit = IlosParse.report(#"<table class="bbsview"><tr><th>마감일</th><td>2026.11.30 오후 6:00</td></tr></table>"#)
        #expect(explicit.due == instant("2026-11-30T09:00:00Z"))
        #expect(explicit.efile == nil)
    }

    @Test func parseNotices() {
        let rows = IlosParse.notices(NOTICES)
        #expect(rows.count == 2)
        guard rows.count == 2 else { return }
        #expect(rows[0].num == "1234567" && rows[0].title == "중간고사 안내")
        #expect(rows[0].unread && !rows[1].unread)
        #expect(rows[0].postedAt == instant("2026-12-09T06:21:00Z"))
        #expect(!IlosParse.hasEmptyMarker(NOTICES))
        #expect(IlosParse.hasEmptyMarker(#"<div class="empty_content list_error_msg font_headline5">등록된 글이 없습니다</div>"#))
        let v = IlosParse.notice(NOTICE_VIEW)
        #expect(v.title == "중간고사 안내" && v.writer == "김교수")
        #expect(v.postedAt == instant("2026-12-09T06:21:00Z"))
        #expect(v.text.contains("12월 15일") && v.text.contains("\n"))
        #expect(v.efile?.fields["CONTENT_SEQ"] == "99001")
    }

    @Test func parseFiles() {
        let files = IlosParse.efiles(EFILES)
        #expect(files.count == 1) // 이름 링크와 받기 아이콘은 같은 파일
        guard let f = files.first else { return }
        #expect(f.name == "1주차 강의자료.pdf" && f.sizeText == "2.1MB" && f.fileSeq == "5551")
        #expect(f.path.hasPrefix("/ilos/co/efile_download.acl?FILE_SEQ=5551"))
        #expect(IlosParse.downloadPath("https://evil.example.com/ilos/co/efile_download.acl?x") == nil)
        #expect(IlosParse.downloadPath("/ilos/co/other.acl") == nil)
        #expect(IlosParse.sizeBytes("2.1MB") == 2_202_009)
    }

    @Test func stableIds() {
        #expect(IlosParse.stableId("7001") == 7001)
        let kj = IlosParse.stableId("KJ0000000000001A")
        #expect(kj == IlosParse.stableId("KJ0000000000001A"))
        #expect(kj >= IlosParse.HASHED_BASE && kj < (Int64(1) << 53)) // JS 정수 안
        #expect(IlosParse.stableId("1234567890123") >= IlosParse.HASHED_BASE) // 13자리 숫자는 해시
    }

    // MARK: 응답기

    final class Fake: IlosTransport, @unchecked Sendable {
        let routes: @Sendable (String, String, String?) -> (Int, String)
        private let lock = NSLock()
        private var _log: [String] = []
        private var _cookies: [String] = []
        private var _setCookie: [String] = []
        var log: [String] { lock.withLock { _log } }
        var cookies: [String] { lock.withLock { _cookies } }
        func setCookie(_ c: [String]) { lock.withLock { _setCookie = c } }
        init(_ routes: @escaping @Sendable (String, String, String?) -> (Int, String)) { self.routes = routes }

        func send(_ method: String, _ url: String, cookie: String, form: String?, toFile: Bool) async throws -> IlosResponse {
            #expect(url.hasPrefix("https://cyber.sogang.ac.kr/ilos/"))
            let path = String(url.dropFirst(IlosLogin.ORIGIN.count))
            let sc: [String] = lock.withLock {
                _log.append("\(method) \(path.substringBefore("?"))")
                _cookies.append(cookie)
                defer { _setCookie = [] }
                return _setCookie
            }
            let (code, body) = routes(method, path, form)
            let type = path.hasPrefix(IlosParse.DOWNLOAD_PATH) && code == 200 && !body.hasPrefix("<") ? "application/pdf" : "text/html;charset=utf-8"
            let location = (300...399).contains(code) ? body : nil
            if toFile {
                let f = FileManager.default.temporaryDirectory.appendingPathComponent("ilos-test-\(UUID().uuidString)")
                try Data(body.utf8).write(to: f)
                return IlosResponse(code: code, location: location, contentType: type, setCookies: sc, file: f)
            }
            return IlosResponse(code: code, location: location, contentType: type, setCookies: sc, body: Data(body.utf8))
        }
    }

    @Sendable static func site(_ method: String, _ path: String, _ form: String?) -> (Int, String) {
        let p = path.substringBefore("?")
        switch true {
        case method == "GET" && p == IlosLogin.MAIN_PATH: return (200, MAIN)
        case p == "/ilos/cls/st/co/eclass_room2.acl": return (200, "{\"isError\":false,\"lectType\":\"1\",\"returnURL\":\"/ilos/cls/st/submain/submain_form.acl\"}")
        case p == "/ilos/cls/st/activity/activity_list.acl": return (200, ACTIVITIES)
        case p == "/ilos/cls/st/notice/notice_list.acl": return (200, NOTICES)
        case p == "/ilos/cls/st/notice/notice_view_pop.acl": return (200, NOTICE_VIEW)
        case p == "/ilos/cls/st/report/report_view_form.acl": return (200, REPORT)
        case p == IlosBackend.MATERIAL_VIEW: return (200, REPORT.replacingOccurrences(of: "88001", with: "88002"))
        case p == "/ilos/cls/st/co/efile_list.acl": return (200, EFILES)
        case p == IlosParse.DOWNLOAD_PATH: return (200, "%PDF-1.4 hello")
        default: return (404, "")
        }
    }

    let cookie = "JSESSIONID=SECRETSESSION0001; fromSaint=Y"
    var kjId: Int64 { IlosParse.stableId("KJ0000000000001A") }

    func arr(_ v: Any) -> [JSONObject] {
        guard let a = v as? JSONArray else { return [] }
        return (0..<a.length()).compactMap { a.optJSONObject($0) }
    }

    /// 던진 오류(없으면 nil).
    func failure(_ body: () async throws -> Any) async -> Error? {
        do { _ = try await body(); return nil } catch { return error }
    }

    func tmp() -> URL { FileManager.default.temporaryDirectory.appendingPathComponent("ilos-out-\(UUID().uuidString)") }

    @Test func canvasPaths() async throws {
        let t = Fake(Self.site)
        let b = IlosBackend(cookie: cookie, transport: t)
        let courses = arr(try await b.get("/api/v1/courses?enrollment_state=active&include[]=term&per_page=100"))
        #expect(courses.count == 2)
        #expect(courses.first?.optLong("id") == kjId)
        #expect(courses.first?.optJSONObject("term")?.str("name") == "2026년 2학기")
        #expect(EtlLogic.currentCourses(courses).count == 1) // 1학기 과목은 지난 학기

        let assigns = arr(try await b.get("/api/v1/courses/\(kjId)/assignments?include[]=submission&order_by=due_at&per_page=100"))
        #expect(assigns.count == 2)
        guard assigns.count == 2 else { return }
        #expect(assigns[0].optLong("id") == 7001)
        #expect(assigns[0].str("due_at") == "2026-12-10T14:59:00Z")
        #expect(EtlLogic.isSubmitted(assigns[0]) && !EtlLogic.isSubmitted(assigns[1]))
        // 과목 화면 요청은 강의실에 들어간 다음에만.
        let log = t.log
        let enter = log.firstIndex(of: "POST /ilos/cls/st/co/eclass_room2.acl") ?? -1
        #expect(enter >= 0 && enter < (log.firstIndex(of: "POST /ilos/cls/st/activity/activity_list.acl") ?? -1))
        #expect((log.firstIndex(of: "GET /ilos/cls/st/report/report_view_form.acl") ?? -1) > enter)
        #expect(t.cookies.allSatisfy { $0 == cookie })

        // 공지는 같은 과목 묶음에서 이미 받아 둔 목록 + 본문. 기간 밖은 뺀다.
        let before = t.log.count
        let anns = arr(try await b.get("/api/v1/announcements?context_codes[]=course_\(kjId)&start_date=2026-12-01&end_date=2026-12-20&per_page=50"))
        #expect(anns.count == 1)
        let n = anns.first
        #expect(n?.str("context_code") == "course_\(kjId)")
        #expect(n?.optBoolean("body_opened") == true && n?.str("message")?.contains("12월 15일") == true)
        #expect(n?.optJSONObject("author")?.str("display_name") == "김교수")
        #expect(!t.log.dropFirst(before).contains("POST /ilos/cls/st/notice/notice_list.acl")) // 5분 안이면 목록을 다시 받지 않는다

        // 파일: 첨부가 있는 활동의 보기 화면 → 첨부 목록 → 받기.
        let files = arr(try await b.get("/api/v1/courses/\(kjId)/files?per_page=100"))
        #expect(files.count == 1)
        guard let f = files.first else { return }
        #expect(f.optLong("id") == 5551)
        let byId = try await b.get("/api/v1/files/5551") as? JSONObject
        #expect(byId?.toString() == f.toString())
        let out = tmp()
        defer { try? FileManager.default.removeItem(at: out) }
        let d = try await b.download(f.str("url") ?? "", to: out, maxBytes: 1 << 20)
        #expect(String(decoding: try Data(contentsOf: out), as: UTF8.self) == "%PDF-1.4 hello")
        #expect(d.bytes == 14)
        // 모르는 경로는 404(다른 호스트로 넘기지 않음), 밖 주소는 받지 않는다.
        let unknown = await failure { try await b.get("/api/v1/users/self/activity_stream") } as? EtlException
        #expect(unknown?.kind == "http-404")
        let outside = await failure { try await b.download("https://evil.example.com/ilos/co/efile_download.acl?FILE_SEQ=1", to: out, maxBytes: 100) }
        #expect(outside is EtlException)
    }

    @Test func sessionEndBecomesAuthErrorWithoutCookie() async {
        let t = Fake { m, p, f in p.hasPrefix(IlosLogin.MAIN_PATH) ? (200, "<script>window.top.location.href=\"/ilos/main/member/login_form.acl\";</script>") : SogangIlosTests.site(m, p, f) }
        do {
            _ = try await IlosBackend(cookie: cookie, transport: t).get("/api/v1/users/self")
            Issue.record("세션 끝인데 오류가 없었어요")
        } catch let e as EtlAuthException {
            #expect(!e.message.contains("SECRETSESSION0001") && e.message.contains("다시 로그인"))
        } catch {
            Issue.record("EtlAuthException이 아니에요: \(error)")
        }
        // 강의실 들어가기 JSON의 E_NOSESSION도.
        IlosBackend.reset()
        let t2 = Fake { m, p, f in p.hasPrefix("/ilos/cls/st/co/eclass_room2.acl") ? (200, "{\"isError\":true,\"messageCode\":\"E_NOSESSION\"}") : SogangIlosTests.site(m, p, f) }
        let ended = await failure { try await IlosBackend(cookie: self.cookie, transport: t2).get("/api/v1/courses/\(self.kjId)/assignments") }
        #expect(ended is EtlAuthException)
    }

    @Test func enterFailureIsNotAuth() async {
        let t = Fake { m, p, f in p.hasPrefix("/ilos/cls/st/co/eclass_room2.acl") ? (200, "{\"isError\":true,\"messageCode\":\"E_NOAUTH\"}") : SogangIlosTests.site(m, p, f) }
        do {
            _ = try await IlosBackend(cookie: cookie, transport: t).get("/api/v1/courses/\(kjId)/assignments")
            Issue.record("오류가 없었어요")
        } catch let e as EtlException {
            #expect(!(e is EtlAuthException) && e.kind == "forbidden")
        } catch {
            Issue.record("\(error)")
        }
    }

    @Test func downloadRefusesErrorPagesAndOffsiteRedirects() async {
        let url = IlosLogin.ORIGIN + "/ilos/co/efile_download.acl?FILE_SEQ=1&CONTENT_SEQ=2"
        let out = tmp()
        defer { try? FileManager.default.removeItem(at: out) }
        let f = Fake { m, p, form in p.hasPrefix(IlosParse.DOWNLOAD_PATH) ? (200, "<script>alert('권한이 없습니다');history.back();</script>") : SogangIlosTests.site(m, p, form) }
        let refused = await failure { try await IlosBackend(cookie: self.cookie, transport: f).download(url, to: out, maxBytes: 100) } as? EtlException
        #expect(refused?.kind == "http-403")
        #expect(!FileManager.default.fileExists(atPath: out.path))
        IlosBackend.reset()
        let r = Fake { m, p, form in p.hasPrefix(IlosParse.DOWNLOAD_PATH) ? (302, "https://files.example.com/x.pdf") : SogangIlosTests.site(m, p, form) }
        let offsite = await failure { try await IlosBackend(cookie: self.cookie, transport: r).download(url, to: out, maxBytes: 100) } as? EtlException
        #expect(offsite?.message.contains("밖") == true)
        #expect(r.log.count == 1) // 밖 주소로는 요청하지 않았다
    }

    @Test func requestBudget() async {
        let t = Fake(Self.site)
        let b = IlosBackend(cookie: cookie, transport: t)
        var budget: EtlException?
        for _ in 0...IlosBackend.MAX_REQUESTS {
            // 과제 하나는 부를 때마다 보기 화면을 새로 연다(요청 1번).
            do { _ = try await b.get("/api/v1/courses/\(kjId)/assignments/7001") } catch { budget = error as? EtlException; break }
        }
        #expect(budget?.kind == "budget")
        #expect(t.log.count == IlosBackend.MAX_REQUESTS)
    }

    @Test func detailStoreSkipsRecentReports() async throws {
        let mem = InMemoryStore()
        IlosBackend.detailStore = mem
        let t = Fake(Self.site)
        _ = try await IlosBackend(cookie: cookie, transport: t).get("/api/v1/courses/\(kjId)/assignments")
        #expect(t.log.filter { $0 == "GET /ilos/cls/st/report/report_view_form.acl" }.count == 2)
        #expect(mem.string("rt:7001") != nil)
        // 새 프로세스(메모리 기억 없음): 하루 안에 읽은 과제는 다시 열지 않고 남긴 마감을 쓴다.
        IlosBackend.reset()
        let t2 = Fake(Self.site)
        let list = arr(try await IlosBackend(cookie: cookie, transport: t2).get("/api/v1/courses/\(kjId)/assignments"))
        #expect(!t2.log.contains { $0.contains("report_view_form") })
        #expect(list.first?.str("due_at") == "2026-12-10T14:59:00Z")
    }

    final class Box: @unchecked Sendable {
        private let lock = NSLock()
        private var _value: String?
        var value: String? { lock.withLock { _value } }
        func set(_ v: String) { lock.withLock { _value = v } }
    }

    @Test func rotatedCookieIsMergedAndReported() async throws {
        let saved = Box()
        IlosBackend.onCookieChange = { saved.set($0) }
        let t = Fake(Self.site)
        t.setCookie(["JSESSIONID=NEWSESSION0002; Path=/ilos; HttpOnly"])
        let b = IlosBackend(cookie: cookie, transport: t)
        _ = try await b.get("/api/v1/courses")
        _ = try await b.get("/api/v1/courses/\(kjId)/assignments")
        let last = t.cookies.last ?? ""
        #expect(last.contains("JSESSIONID=NEWSESSION0002") && !last.contains("SECRETSESSION0001"))
        #expect(saved.value == "JSESSIONID=NEWSESSION0002; fromSaint=Y")
    }

    /// 서강대 클라이언트는 응답기로만 간다(서울대 eTL로 연결을 열지 않고, 쿠키를 Canvas 헤더로 쓰지 않는다).
    @Test func clientUsesResponder() throws {
        let c = try EtlClient(cookie, school: .sogang)
        #expect(c.ilos != nil && c.lms == nil && c.responder && !c.cookieAuth && !c.learningX)
        #expect(c.origin == IlosLogin.ORIGIN)
        let k = try EtlClient(cookie, school: .korea)
        #expect(k.ilos == nil && k.cookieAuth && !k.responder)
    }
}


// MARK: 조각(Android `SogangSchoolTest`와 같은 글)

private let MAIN = #"""
<html><body><section class="body"><div class="term_wrap"><p class="font_subtitle1 container_subtitle">2학기</p>
<ul class="main_card_list">
<li><a id="kj_1" class="sub_open" href="javascript:void(0);" onclick="eclassRoom('KJ0000000000001A'); return false;" title="회로이론(EEE2001-01)" kj="KJ0000000000001A" kj_year="2026" kj_term="2" kj_auth="S" target="_self">
<div class="card_top"><div class="top_text_wrap"><div class="card_title font_subtitle1">회로이론</div><div class="card_info font_caption3">EEE2001-01</div><div class="card_text font_subtitle5">김교수</div></div></div>
<div class="card_bottom"><div class="progress_bottom"><script>lectureProgressView(1);</script></div></div></a></li>
</ul></div>
<div class="term_wrap"><p class="container_subtitle">지난 학기</p><ul><li><a id="kj_2" class="sub_open" title="Intro to CS" kj="KJ0000000000002B" kj_year="2026" kj_term="1" kj_auth="S">
<div class="card_info">CSE1001</div></a></li></ul></div></section></body></html>
"""#

private let ACTIVITIES = #"""
<html><body><div class="error_message font_subtitle2">등록된 활동이 없습니다.</div>
<div id="activity_week_1" class="activity_week font_subtitle5" data-week="1">1주차</div>
<a id="class_menu_lecture_material_501" class="activity activity_lecture_material week_1 status_3" href="#" onclick="viewActivityPage('lecture_material','501','1', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon lecture_material">자료</span><div class="submit_check_outer"><div class="submit_check"></div></div></div>
<div class="activity_title font_subtitle2">Lecture 1</div></div><div class="activity_attach_container"><div class="font_subtitle5 file">2</div></div></a>
<a id="class_menu_report_7001" class="activity activity_report1 week_2 status_3" href="#" onclick="viewActivityPage('report','7001','2', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon report1">과제</span><div class="submit_check_outer"><div class="submit_check"></div></div></div>
<div class="activity_title font_subtitle2">과제 1</div></div><div class="activity_info_container"><div class="activity_info"><div class="activity_info_title">마감</div><div class="activity_info_text">종료</div></div></div></a>
<a id="class_menu_report_x" class="activity activity_report1 week_3 status_2 not_submit" href="#" onclick="viewActivityPage('report', '7002', '3', event);">
<div class="activity_top"><div class="activity_dv"><span class="menu_icon report1">과제</span><div class="submit_check_outer"></div></div>
<div class="activity_title font_subtitle2 unread">과제 2</div></div></a>
<a id="class_menu_zoom_9" class="activity activity_zoom week_3 status_3" href="#" onclick="viewActivityPage('zoom','9','3', event);">
<div class="activity_top"><div class="activity_title font_subtitle2">Zoom</div></div></a>
</body></html>
"""#

private let REPORT = #"""
<html><head><script>
function fileList(){ $.ajax({url:"/ilos/cls/st/co/efile_list.acl", type:"POST", data:{ ud : "stu01", ky : "KJ0000000000001A", pf_st_flag : "2", CONTENT_SEQ : "88001", encoding : "utf-8" }}); }
</script></head><body><section class="container"><article class="article"><div class="view_header"><div class="view_title_wrap"><div class="view_title"><span class="font_headline2">과제 1 보고서</span></div></div></div>
<div class="view_body"><table class="bbsview"><caption>과제 정보</caption><tbody>
<tr><th scope="row">제출방식</th><td class="font_body2">파일</td></tr>
<tr><th scope="row">배점</th><td class="font_body2">20점</td></tr>
<tr><th scope="row">제출기간</th><td><div class="font_body2">2026.12.01 09:00 ~ 2026.12.10 23:59</div></td></tr>
<tr><th scope="row">지각제출기간</th><td><div class="font_body2">2026.12.10 23:59 ~ 2026.12.12 23:59</div></td></tr>
<tr><td class="textviewer font_body1" colspan="2"><div class="editor_content"><p>설명 첫 줄</p><p>둘째 줄</p></div><div id="tbody_file" class="attach_container"></div></td></tr>
</tbody></table></div>
<div class="view_body" id="submit_form"><div class="inner_content_wrap"><div class="font_body2 content editor_content"><p>제출 내용</p></div></div></div></article></section></body></html>
"""#

private let NOTICES = #"""
<html><body>
<button class="board_list_wrap" type="button" onclick="noticeViewPop('1234567');" data-num="1234567"><div class="is_read unread"></div>
<div class="board_list"><div class="board_list_top"><div class="board_title"><div class="font_subtitle1">중간고사 안내</div></div><div class="board_text font_body1">시험은 12월 15일 ...</div></div></div>
<div class="board_list_bottom"><div class="board_list_bottom_left"><div class="board_list_info"><div class="board_list_title">조회</div><div class="board_list_text">12</div></div></div>
<div class="board_list_bottom_right"><div class="reg_info font_caption1">2026.12.09 오후 3:21</div></div></div></button>
<button class="board_list_wrap" type="button" onclick="noticeViewPop('1234500');" data-num="1234500"><div class="is_read"></div>
<div class="board_list"><div class="board_title"><div class="font_subtitle1">개강 안내</div></div><div class="board_text">첫 수업</div></div>
<div class="reg_info">2026-09-01 10:00:00</div></button>
<div class="file_paging"><button class="paging_num_btn on">1</button></div></body></html>
"""#

private let NOTICE_VIEW = #"""
<html><head><script>$.ajax({url:"/ilos/cls/st/co/efile_list.acl", data:{ud:'stu01', ky:'KJ0000000000001A', pf_st_flag:'2', CONTENT_SEQ:'99001', encoding:'utf-8'}});</script></head><body>
<header class="dialog_header"><div class="view_title_wrap"><div class="view_title"><span class="font_headline2">중간고사 안내</span></div></div></header>
<article class="dialog_contents"><table class="bbsview"><tbody>
<tr><th scope="row">작성자</th><td>김교수</td></tr><tr><th scope="row">작성일</th><td>2026.12.09 오후 3:21</td></tr>
<tr><th scope="row">공지종료일</th><td><div>2026.12.31</div></td></tr><tr><th scope="row">조회수</th><td class="count"><span class="view">12</span></td></tr>
<tr><td class="textviewer font_body2" colspan="2"><div class="editor_content"><p>시험은<br>12월 15일 10시입니다.</p></div></td></tr>
</tbody></table></article></body></html>
"""#

private let EFILES = #"""
<html><body><div class="attach_title font_subtitle2">첨부파일</div><ul class="attach_list"><li><div class="file_icon icon_PDF"></div>
<div class="file_info_wrap"><div class="file_info"><div class="file_title">
<a class="font_subtitle3 file_down" href="/ilos/co/efile_download.acl?FILE_SEQ=5551&amp;CONTENT_SEQ=88001&amp;ky=KJ0000000000001A&amp;ud=stu01&amp;pf_st_flag=2" target="file_down" title="파일 다운로드">1주차 강의자료.pdf</a>
<span class="font_caption1 file_size">2.1MB</span></div>
<div class="attach_button_wrap"><a class="icon_download attach_button_icon" href="/ilos/co/efile_download.acl?FILE_SEQ=5551&amp;CONTENT_SEQ=88001&amp;ky=KJ0000000000001A&amp;ud=stu01&amp;pf_st_flag=2" title="파일 다운로드"><span class="hidden_txt">파일 다운로드</span></a></div>
</div></div></li></ul><iframe name="file_down"></iframe></body></html>
"""#

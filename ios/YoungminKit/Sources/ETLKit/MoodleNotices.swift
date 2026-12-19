import Foundation

/// Moodle 학교(연세대 LearnUs·KAIST KLMS)의 공지 읽기(Kotlin `etl/MoodleNotices.kt`). 공지 게시판은 웹 화면뿐이라 REST 토큰으로는 못 읽고,
/// 로그인 시트(`MoodleLoginSheet`)가 정리하기 전에 잡아 둔 **그 사이트의 웹 세션 쿠키**로 GET한다. 화면 읽기 규칙은 [MoodleBoard].
///
/// - 쿠키는 비밀값: 학교별 Keychain([sessionSlot])에만 두고 로그·오류·도구 결과에 넣지 않는다. 그 사이트 호스트의
///   허용 경로([MoodleBoard.allowed])에만 보내고 리다이렉트는 따라가지 않는다. 로그인 화면으로 가면 세션 끝: 쿠키를 지우고 [SessionEnded].
/// - 언제 읽나: 홈 새로 받기(NotifyKit `MoodleHomeNotices`)와 비서 도구([forTool], [items])뿐. 백그라운드 확인은 읽지 않는다. 새 공지 알림 없음.
/// - 본문(글 GET은 그 글 조회수를 1 올린다)은 비서가 `announcement_id`로 물을 때, 그리고 제목이 시험·과제·보강·휴강 같은 일정 공지면
///   홈 새로 받기 때 자동으로 연다. 한 글은 한 번만 연다(본문 캐시 `moodle_notices`).
public enum MoodleNotices {

    public static let UNREADABLE = "공지를 읽지 못했어요"
    public static let CACHE_NAMESPACE = "moodle_notices"
    /// 한 번 새로 받을 때 자동으로 여는 일정 공지 본문 수(열 때마다 조회수가 1 오른다).
    static let AUTO_OPEN_MAX = 5
    static let MAX_BODIES = 300
    static let MAX_PAGE = 2 << 20

    public final class SessionEnded: EtlException, @unchecked Sendable {
        public init(_ lms: String) {
            super.init("공지를 보려면 앱에서 \(lms)에 다시 로그인해야 해요. 홈의 새 공지에서 \"다시 로그인\"을 누르거나 설정에서 다시 로그인해 주세요", kind: "session")
        }
    }

    /// 지금 학교의 Moodle 사이트(서울대·가상 eTL이면 nil).
    public static func site() -> MoodleLogin.Site? { StudyDataProfile.isDemo ? nil : School.current.moodle }

    /// 학교별 웹 세션 쿠키 저장소(Keychain). **저장 키를 바꾸지 말 것.**
    public static func sessionSlot(_ site: MoodleLogin.Site, store: SecretStore = KeychainSecretStore()) -> SecretSlot {
        SecretSlot(store: store, blobKey: "\(site.id)_web_session_blob")
    }

    /// 로그인 화면이 웹 저장소를 지우기 전에 잡은 그 사이트 쿠키를 저장한다. 비었거나 이상하면 지운다.
    public static func saveSession(_ site: MoodleLogin.Site, _ cookie: String?) {
        let c = cookie?.kTrim
        let ok = c.map { !$0.isEmpty && $0.utf8.count < 8192 && !$0.contains("\r") && !$0.contains("\n") } ?? false
        if ok, let c { try? sessionSlot(site).save(c) } else { try? sessionSlot(site).clear() }
    }

    /// 홈에 "공지를 보려면 다시 로그인해 주세요"를 보일 때: Moodle 학교에 로그인돼 있는데 웹 세션이 없다.
    public static func needsLogin(hasToken: Bool) -> Bool {
        guard let site = site() else { return false }
        return hasToken && !sessionSlot(site).has()
    }

    /// 모든 학교의 웹 세션과 공지 본문 캐시를 지운다(연결 해제·학교 바꾸기).
    public static func clear() {
        for s in School.allCases.compactMap(\.moodle) { try? sessionSlot(s).clear() }
        let cache = UserDefaultsStore(namespace: CACHE_NAMESPACE, defaults: .standard)
        for k in cache.keys() { cache.remove(k) }
    }

    // MARK: 홈

    /// 홈 새로 받기용: 받은 과목의 공지 목록(Canvas 모양)과 일정 공지 본문. 서울대·세션 없음·세션 끝이면 nil(홈이 다시 로그인 버튼을 보인다).
    /// 둘째 값은 읽지 못한 과목 문구.
    public static func homeItems(token: String, courses: [(Int64, String)], now: Date, days: Int,
                                 isSchedule: (String) -> Bool) async throws -> (items: [JSONObject], failed: String?)? {
        guard let site = site(), let cookie = sessionSlot(site).load() else { return nil }
        let today = DayDate(now)
        do {
            let listing = try await list(site, token, cookie, courses, today)
            let cutoff = today.plusDays(-days)
            var budget = AUTO_OPEN_MAX
            let cache = bodies()
            var items: [JSONObject] = []
            for (r, cid) in listing.rows where !(r.date.map({ $0 < cutoff }) ?? false) {
                var b = body(cache, r.id)
                if b == nil && budget > 0 && isSchedule(r.title) {
                    budget -= 1
                    b = try await open(site, cookie, r, today)
                }
                items.append(MoodleBoard.canvas(r, cid, body: b?.text, postedAt: b?.postedAt))
            }
            return (items, listing.failed.isEmpty ? nil : "\(UNREADABLE): \(listing.failed.joined(separator: ", "))")
        } catch is SessionEnded {
            return nil
        } catch let e as EtlAuthException {
            throw e
        } catch let e as EtlException {
            return ([], "\(UNREADABLE) (\(e.message))")
        }
    }

    // MARK: 비서

    /// `etl_announcements`: 이번 학기(또는 [course]) 공지 게시판 첫 쪽의 제목·날짜·작성자, 이미 연 본문.
    /// [articleId]면 그 글 하나의 본문(캐시에 없을 때만 GET → 조회수 1).
    public static func forTool(token: String, client: EtlClient, days: Int, course: Int64?, articleId: Int64?) async throws -> JSONObject {
        guard let site = site() else { throw EtlException(EtlClient.LMS_ONLY) }
        guard let cookie = sessionSlot(site).load() else { throw SessionEnded(site.lmsName) }
        let courses = try Queries.coursesFor(try await client.getAll(CourseAssignments.COURSES_PATH), course)
            .map { ($0.optLong("id"), $0.str("name") ?? "") }
        let names = Dictionary(courses, uniquingKeysWith: { a, _ in a })
        let today = DayDate(Date())
        let listing = try await list(site, token, cookie, courses, today)
        let cache = bodies()
        if let articleId {
            guard let (row, cid) = listing.rows.first(where: { $0.0.id == articleId }) else {
                throw EtlException("공지 \(articleId) 을(를) 공지 게시판 첫 쪽에서 찾지 못했어요. etl_announcements로 id를 다시 확인하세요")
            }
            var b = body(cache, row.id)
            if b == nil { b = try await open(site, cookie, row, today) }
            guard let b else { throw EtlException("\(UNREADABLE)(연결 실패). 잠시 뒤 다시 시도해 주세요", kind: "network") }
            if b.text.isEmpty { throw EtlException("\(UNREADABLE): 그 글의 본문을 찾지 못했어요. \(row.url) 에서 직접 확인해 주세요") }
            return JSONObject().put("announcement", rowJson(row, cid, names, b))
        }
        let cutoff = today.plusDays(-days)
        let rows = listing.rows.filter { !($0.0.date.map { $0 < cutoff } ?? false) }
            .sorted { ($0.0.date ?? today) > ($1.0.date ?? today) }
            .map { rowJson($0.0, $0.1, names, body(cache, $0.0.id)) }
        let out = JSONObject().put("days", days).put("count", rows.count).put("announcements", JSONArray(rows))
            .put("note", "공지 게시판 첫 쪽의 제목·날짜·작성자예요. body_opened=false인 글의 본문이 필요하면 announcement_id로 한 글씩 연다(열면 그 글 조회수가 1 오른다). 필요한 글만 연다.")
        if !listing.failed.isEmpty { out.put("errors", JSONArray(listing.failed.map { "\($0): \(UNREADABLE)" })) }
        return out
    }

    /// `etl_digest`용 Canvas 모양 공지(목록 + 이미 연 본문, 새로 열지 않음).
    public static func items(token: String, courses: [JSONObject]) async throws -> [JSONObject] {
        guard let site = site() else { return [] }
        guard let cookie = sessionSlot(site).load() else { throw SessionEnded(site.lmsName) }
        let listing = try await list(site, token, cookie, courses.map { ($0.optLong("id"), $0.str("name") ?? "") }, DayDate(Date()))
        if listing.rows.isEmpty && !listing.failed.isEmpty { throw EtlException("\(UNREADABLE): \(listing.failed.joined(separator: ", "))") }
        let cache = bodies()
        return listing.rows.map { r, cid in
            let b = body(cache, r.id)
            return MoodleBoard.canvas(r, cid, body: b?.text, postedAt: b?.postedAt)
        }
    }

    private static func rowJson(_ r: MoodleBoard.Row, _ cid: Int64, _ names: [Int64: String], _ b: Body?) -> JSONObject {
        let o = JSONObject().put("id", r.id).put("course_id", cid).put("course", names[cid] ?? String(cid)).put("title", r.title)
            .put("posted", (b?.postedAt.map { EtlLogic.fmtKst($0) } ?? r.date?.iso) ?? JSONObject.NULL)
            .put("author", r.writer ?? JSONObject.NULL).put("url", r.url).put("body_opened", b != nil)
        if let b { o.put("text", b.text.kTake(Queries.ANNOUNCEMENT_LIMIT)) }
        return o
    }

    // MARK: 읽기

    struct Listing { let rows: [(MoodleBoard.Row, Int64)]; let failed: [String] }

    /// 과목마다 공지 게시판 목록 1쪽. 읽지 못한 과목은 [Listing.failed]. 세션 끝·토큰 거부는 던진다.
    static func list(_ site: MoodleLogin.Site, _ token: String, _ cookie: String, _ courses: [(Int64, String)], _ today: DayDate,
                     transport: MoodleTransport = MoodleHttpTransport.shared) async throws -> Listing {
        let backend = MoodleBackend(token: token, site: site, transport: transport)
        var rows: [(MoodleBoard.Row, Int64)] = []
        var failed: [String] = []
        for (cid, name) in courses {
            do {
                for b in MoodleBoard.noticeBoards(cid, try await backend.contents(cid)) {
                    let url = b.url(site)
                    if let got = MoodleBoard.list(try await html(site, url, cookie), url, site, today: today) {
                        for r in got where !rows.contains(where: { $0.0.id == r.id }) { rows.append((r, cid)) }
                    } else if !failed.contains(name) { failed.append(name) }
                }
            } catch let e as SessionEnded {
                throw e
            } catch let e as EtlAuthException {
                throw e
            } catch is EtlException {
                if !failed.contains(name) { failed.append(name) }
            }
        }
        return Listing(rows: rows, failed: failed)
    }

    /// 글 하나를 열어 본문을 캐시에 남긴다. 연결 실패면 남기지 않고(다음에 다시) nil, 그 밖의 실패는 빈 본문으로 남겨 다시 열지 않는다.
    private static func open(_ site: MoodleLogin.Site, _ cookie: String, _ row: MoodleBoard.Row, _ today: DayDate) async throws -> Body? {
        let article: MoodleBoard.Article?
        do {
            article = MoodleBoard.article(try await html(site, row.url, cookie), today: today)
        } catch let e as SessionEnded {
            throw e
        } catch let e as EtlException {
            if e.kind == "network" || e.kind == "timeout" { return nil }
            article = nil // 열었지만 못 읽음(오류 화면 등): 빈 본문으로 남겨 다시 GET하지 않는다
        }
        return remember(row.id, article)
    }

    /// GET 하나. 세션 끝이면 쿠키를 지우고 [SessionEnded], 2xx가 아니면 [EtlException].
    private static func html(_ site: MoodleLogin.Site, _ url: String, _ cookie: String) async throws -> String {
        guard MoodleBoard.allowed(url, site), let u = URL(string: url) else { throw EtlException("\(site.lmsName)에서 허용하지 않은 주소예요", kind: "forbidden") }
        var req = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(EtlClient.READ_TIMEOUT_MS) / 1000)
        req.httpShouldHandleCookies = false
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        req.setValue("text/html", forHTTPHeaderField: "Accept")
        let data: Data
        let resp: URLResponse
        do {
            // 리다이렉트를 따라가지 않는 세션. User-Agent는 기본값 그대로(위장하지 않는다).
            (data, resp) = try await EtlClient.gated { try await EtlClient.jsonSession.data(for: req) }
        } catch {
            if error is CancellationError { throw error }
            throw EtlException("\(site.lmsName) 연결 실패(\(EtlClient.errorName(error)))", kind: EtlClient.ioKind(error))
        }
        let http = resp as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        let body = (200...299).contains(code) ? String(decoding: data.prefix(MAX_PAGE), as: UTF8.self) : nil
        if MoodleBoard.sessionEnded(code: code, location: http?.value(forHTTPHeaderField: "Location"), body: body, pageUrl: url, site) {
            saveSession(site, nil)
            throw SessionEnded(site.lmsName)
        }
        guard let body else { throw EtlException("\(site.lmsName) 게시판 응답 \(code)", kind: "http-\(code)") }
        return body
    }

    // MARK: 본문 캐시

    struct Body { let text: String; let postedAt: Date? }

    private static var cacheStore: UserDefaultsStore { UserDefaultsStore(namespace: CACHE_NAMESPACE, defaults: .standard) }
    private static let cacheLock = NSLock()

    private static func bodies() -> JSONObject { (try? JSONObject(cacheStore.string("bodies") ?? "{}")) ?? JSONObject() }

    private static func body(_ o: JSONObject, _ id: Int64) -> Body? {
        guard let b = o.optJSONObject(String(id)) else { return nil }
        let at = b.optLong("at")
        return Body(text: b.optString("t"), postedAt: at > 0 ? Date(timeIntervalSince1970: TimeInterval(at) / 1000) : nil)
    }

    private static func remember(_ id: Int64, _ a: MoodleBoard.Article?) -> Body {
        cacheLock.withLock {
            let o = bodies()
            let at = a?.postedAt.map { Int64($0.timeIntervalSince1970 * 1000) } ?? 0
            o.put(String(id), JSONObject().put("t", a?.text ?? "").put("at", at).put("o", Int64(Date().timeIntervalSince1970 * 1000)))
            if o.length() > MAX_BODIES {
                let old = o.keys().sorted { (o.optJSONObject($0)?.optLong("o") ?? 0) < (o.optJSONObject($1)?.optLong("o") ?? 0) }
                for k in old.prefix(o.length() - MAX_BODIES) { o.remove(k) }
            }
            cacheStore.set(o.toString(), for: "bodies")
        }
        return Body(text: a?.text ?? "", postedAt: a?.postedAt)
    }
}

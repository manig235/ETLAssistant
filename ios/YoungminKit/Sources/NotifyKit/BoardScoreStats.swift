import Foundation
import ETLKit

/// 성적 화면에서 현재 학기 게시판(LearningX)의 성적 공지를 읽는다(Kotlin `notify/BoardScoreStats.kt`). 본문은 데이터로만 파싱하며 실행하지 않는다.
/// 공지 게시판이나 공지로 표시된 글만, 비밀글·답글 제외, 과목당 본문 [MAX_POSTS]개·게시판당 [MAX_PAGES]쪽.
public enum BoardScoreStats {
    /// [files]: 성적 글에 붙은 xlsx·csv(받기·읽기는 [GradeFileSync]).
    public struct Result: @unchecked Sendable {
        public var entries: [ScoreStatEntry]
        public var errors: [String]
        public var files: [(GradeFileSource, GradeFileRef)]
    }

    private static let CANDIDATE = KRegex(#"성적|점수|채점|통계|분포|결과|\bgrades?\b|\bscores?\b|\bresults?\b|\bQ[123]\b"#, .ignoreCase)
    private static let NOTICE_BOARD = KRegex("공지|notice|announcement", .ignoreCase)
    private static let MAX_PAGES = 10
    private static let MAX_POSTS = 40
    /// 받아 둔 과제 목록이 이보다 오래됐으면 화면을 열 때 새로 받는다(내 일정 화면과 같은 기준).
    public static let SNAPSHOT_MAX_AGE_MS: Int64 = 3 * 3_600_000
    /// 공지 120일분·게시판을 다시 훑는 간격. 게시판은 과목마다 여러 요청이 들어 화면을 열 때마다 하지 않는다.
    public static let SCAN_INTERVAL_MS: Int64 = 6 * 3_600_000

    /// 성적 통계 화면을 열 때 뒤에서 새로 받을지. 수동 새로고침은 이 판정 없이 언제나 받는다.
    public static func shouldAutoRefresh(_ cachedAt: Int64?, _ scannedAt: Int64?, _ now: Int64) -> Bool {
        guard let cachedAt, let scannedAt else { return true }
        return now - cachedAt > SNAPSHOT_MAX_AGE_MS || now - scannedAt > SCAN_INTERVAL_MS || scannedAt > now
    }

    public static func fetch(_ client: BoardClient, _ courses: [CourseRef], _ assignments: [AssignmentItem], _ now: Date) async throws -> Result {
        try await fetch(courses, assignments, now,
                        boards: { try await client.boards($0) },
                        posts: { try await client.posts($0, $1, $2, "") },
                        post: { try await client.post($0, $1, $2, structuredText: true) })
    }

    /// 의존성을 함수로 받아 페이지 이동·일부 실패·게시판 출처 구분을 네트워크 없이 검증한다.
    static func fetch(_ courses: [CourseRef], _ assignments: [AssignmentItem], _ now: Date,
                      boards: (Int64) async throws -> JSONObject,
                      posts: (Int64, Int64, Int) async throws -> JSONObject,
                      post: (Int64, Int64, Int64) async throws -> JSONObject) async throws -> Result {
        var entries: [ScoreStatEntry] = []
        var errors: [String] = []
        var files: [(GradeFileSource, GradeFileRef)] = []
        for course in courses {
            do {
                let list = try await boards(course.id).optJSONArray("boards") ?? JSONArray()
                // 과목마다 본문은 [MAX_POSTS]개, 게시판마다 목록은 [MAX_PAGES]쪽까지. 넘치면 일부만 읽었다고 알린다.
                var budget = MAX_POSTS
                var partial = false
                boardLoop: for i in 0..<list.length() {
                    guard let board = list.optJSONObject(i) else { continue }
                    let bid = board.optLong("board_id")
                    if bid <= 0 { continue }
                    if budget <= 0 { partial = true; break boardLoop }
                    // 익명 토론 게시판에도 교수·조교가 공지로 고정한 성적 글이 있다. 그 밖의 학생 글은 읽지 않는다.
                    let noticeBoard = !board.optBoolean("anonymous") && NOTICE_BOARD.containsMatchIn(board.optString("title"))
                    do {
                        var page = 1
                        var seen = Set<Int64>()
                        pages: while true {
                            let response = try await posts(course.id, bid, page)
                            let items = response.optJSONArray("posts") ?? JSONArray()
                            if items.length() == 0 { break }
                            for j in 0..<items.length() {
                                guard let item = items.optJSONObject(j) else { continue }
                                if !noticeBoard && !item.optBoolean("notice") { continue }
                                let pid = item.optLong("post_id")
                                if pid <= 0 || !seen.insert(pid).inserted || !candidate(item) { continue }
                                if budget <= 0 { partial = true; break pages }
                                budget -= 1
                                do {
                                    let body = try await post(course.id, bid, pid)
                                    entries += parse(course, bid, pid, body, assignments, now)
                                    for f in GradeFiles.fromBoard(body.optJSONArray("attachments")) {
                                        files.append((GradeFileSource(course.id, course.name, "board", pid, bid, body.optString("title")), f))
                                    }
                                } catch let e as EtlAuthException {
                                    throw e
                                } catch is EtlException {
                                    errors.append("\(course.name): 성적 게시글을 읽지 못했어요")
                                }
                            }
                            let last = response.optInt("last_page", page)
                            if page >= last { break }
                            if page >= MAX_PAGES { partial = true; break }
                            page += 1
                        }
                    } catch let e as EtlAuthException {
                        throw e
                    } catch is EtlException {
                        errors.append("\(course.name): 게시판을 읽지 못했어요")
                    }
                }
                if partial { errors.append("\(course.name): 성적 게시글이 많아 일부만 확인했어요") }
            } catch let e as EtlAuthException {
                throw e
            } catch let e as EtlException {
                if e.kind != "no-board" { errors.append("\(course.name): 게시판을 읽지 못했어요") }
            }
        }
        var ids = Set<String>()
        var fileKeys = Set<String>()
        var errSeen = Set<String>()
        return Result(entries: entries.filter { ids.insert($0.id).inserted },
                      errors: errors.filter { errSeen.insert($0).inserted },
                      files: files.filter { fileKeys.insert($0.0.tag + String($0.1.fileId)).inserted })
    }

    static func candidate(_ p: JSONObject) -> Bool {
        !p.optBoolean("secret") && !p.optBoolean("reply") &&
            (CANDIDATE.containsMatchIn(p.optString("title")) || ScoreStatsParser.examKey(p.optString("title")) != nil)
    }

    static func parse(_ course: CourseRef, _ bid: Int64, _ pid: Int64, _ post: JSONObject, _ assignments: [AssignmentItem], _ now: Date) -> [ScoreStatEntry] {
        let title = post.optString("title")
        let text = post.optString("text")
        if !Queries.mayHaveScoreStats(title, text) { return [] }
        var announcement = AnnouncementItem(pid, course.id, course.name, title, now, nil, text)
        announcement.scoreStats = true
        announcement.parsedStats = ScoreStatsParser.parse(title, text)
        return ScoreStatsAuto.entries(announcement, assignments, now.epochMilli).map { e in
            var c = e
            let prefix = "ann:\(pid):"
            let rest = e.id.range(of: prefix).map { String(e.id[$0.upperBound...]) } ?? e.id
            c.id = "board:\(course.id):\(bid):\(pid):\(rest)"
            c.sourceAnnouncementId = nil
            c.sourceBoardId = bid
            c.sourcePostId = pid
            return c
        }
    }
}

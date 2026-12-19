import Foundation
import Testing
import ETLKit
@testable import NotifyKit

/// Moodle 학교 공지: 화면이 보이는 동안 20분마다, 다시 들어오면 5분 기준(Android `HomeLogicTest.moodleNoticesPollOnlyWhileSessionLivesAndGapPassed`).
@Suite struct MoodleNoticePollTests {
    @Test func pollOnlyWhileSessionLivesAndGapPassed() {
        let n: Int64 = 1_796_000_000_000
        let poll = HomeLogic.NOTICE_POLL_MS
        #expect(HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: false, lastMs: nil, nowMs: n, gapMs: poll))
        #expect(!HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: false, lastMs: n - poll + 1, nowMs: n, gapMs: poll))
        #expect(HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: false, lastMs: n - poll, nowMs: n, gapMs: poll))
        #expect(HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: false, lastMs: n + 60_000, nowMs: n, gapMs: poll)) // 시계가 뒤로
        #expect(HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: false, lastMs: n - HomeLogic.NOTICE_RESUME_MS, nowMs: n, gapMs: HomeLogic.NOTICE_RESUME_MS))
        #expect(!HomeLogic.noticesDue(moodle: true, sessionEnded: true, fullRefreshComing: false, lastMs: nil, nowMs: n, gapMs: poll)) // 세션 끝
        #expect(!HomeLogic.noticesDue(moodle: false, sessionEnded: false, fullRefreshComing: false, lastMs: nil, nowMs: n, gapMs: poll)) // 서울대
        #expect(!HomeLogic.noticesDue(moodle: true, sessionEnded: false, fullRefreshComing: true, lastMs: nil, nowMs: n, gapMs: poll)) // 전체 새로 받기
    }

    /// 게시판 공지(Canvas 모양)가 기존 공지 매핑·일정 초안으로 그대로 들어간다(제목만으로 일정 공지 → 본문 자동 열기).
    @Test func boardRowsFeedExistingMapping() {
        let row = MoodleBoard.Row(id: 501, title: "중간고사 시험 안내", writer: "홍길동", date: DayDate.of(2026, 12, 4),
                                  url: "https://ys.learnus.org/mod/ubboard/article.php?id=77&bwid=501")
        let now = ISO8601DateFormatter().date(from: "2026-12-05T03:00:00Z")!
        let a = SnapshotFetcher.mapAnnouncements([MoodleBoard.canvas(row, 3, body: "12월 10일 19:00 시험", postedAt: nil)], [3: "회로이론"], now, 7)
        #expect(a.count == 1 && a.first?.id == 501 && a.first?.courseName == "회로이론")
        #expect(a.first.flatMap { ScheduleDrafts.fromAnnouncement($0) } != nil)
    }
}

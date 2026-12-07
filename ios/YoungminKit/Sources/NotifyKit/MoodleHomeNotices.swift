import ETLKit
import Foundation

/// Moodle 학교(연세대 LearnUs·KAIST KLMS)의 홈 공지(Kotlin `MoodleNotices.forHome`·`HomeData.refreshNotices`).
/// 공지는 웹 세션으로 홈 새로 받기·화면이 보이는 동안의 공지 새로 받기에서만 읽는다(백그라운드 확인·알림 없음). 서울대는 지나간다.
public enum MoodleHomeNotices {

    /// 받은 과제 [s]에 공지 목록(최근 [days]일)을 붙이고, 일정 공지는 본문을 열어 "등록할 공지"에 넣는다.
    /// 서울대·세션 없음·세션 끝이면 [s] 그대로(홈이 다시 로그인 버튼을 보인다). 둘째 값은 읽지 못한 과목 문구.
    public static func attach(token: String, _ s: Snapshot, now: Date, days: Int, pending: PendingNoticeStore?) async throws -> (Snapshot, String?) {
        guard let got = try await MoodleNotices.homeItems(token: token, courses: s.courses.map { ($0.id, $0.name) }, now: now, days: days,
                                                         isSchedule: { Queries.announcementCategory($0, nil) != nil }) else { return (s, nil) }
        let names = Dictionary(s.courses.map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
        let anns = SnapshotFetcher.mapAnnouncements(got.items, names, now, days)
        pending?.record(anns, now)
        var out = s
        out.announcements = anns
        return (out, got.failed)
    }

    /// 공지만 새로 받는다(채팅 화면이 보이는 동안 20분마다·다시 들어왔을 때). 과목 목록 GET 하나 + [attach]로 받고 받아 둔 공지에만 합친다.
    /// 서울대·가상 eTL·웹 세션 없음·받아 둔 정보 없음이면 아무것도 하지 않는다. 문제가 있으면 화면에 보일 문구.
    public static func refresh(token: String, client: EtlClient, cache: SnapshotCache, pending: PendingNoticeStore?, now: Date = Date()) async -> String? {
        guard MoodleNotices.site() != nil, !MoodleNotices.needsLogin(hasToken: true), cache.load() != nil else { return nil }
        do {
            let courses = try await CourseAssignments.currentCourses(client).map { CourseRef($0.optLong("id"), $0.optString("name")) }
            let (s, error) = try await attach(token: token, Snapshot(now, [], [], [], courses), now: now, days: Int(HomeLogic.NOTICE_DAYS), pending: pending)
            cache.saveAnnouncements(s.announcements, now.epochMilli)
            return error
        } catch is EtlAuthException {
            return School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 토큰을 다시 저장하세요")
        } catch let e as EtlException {
            return "\(MoodleNotices.UNREADABLE) (\(e.message))"
        } catch {
            return "\(MoodleNotices.UNREADABLE)(\(type(of: error)))"
        }
    }
}

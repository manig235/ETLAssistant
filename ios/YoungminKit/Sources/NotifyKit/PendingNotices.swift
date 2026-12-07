import Foundation
import ETLKit

/// 아직 넣지 않은 시험·과제·동영상 강의·보강·휴강 공지. 알림 확인 때 받은 공지 중 그런 공지만 작게 남겨 두고(최대 100개),
/// 채팅·홈의 칩 "등록할 공지 N개"로 보여 준다. 화면을 열 때 네트워크 요청은 하지 않는다.
/// 앱을 깔기 전·eTL을 잇기 전에 올라온 공지는 eTL을 이은 뒤 첫 확인에서 한 번 120일 치를 받아 채운다([PendingNoticeStore.backfill], 2026-12-03;
/// 2026-12-05부터 시험 말고 과제·보강·휴강도 — 그것들은 [PendingNoticesLogic.live]가 14일로 자른다). 홈 새로고침이 받은 7일 공지도 더한다.
public struct PendingNotice: Hashable, Sendable {
    public var id: Int64
    public var courseId: Int64
    public var courseName: String
    public var title: String
    /// epoch millis.
    public var postedAt: Int64
    public var kind: MyKind
    /// [ScheduleDraft.toJson].
    public var draft: String
    /// "일정 정리 부탁"으로 입력창에 채울 문구.
    public var prefill: String

    public init(_ id: Int64, _ courseId: Int64, _ courseName: String, _ title: String, _ postedAt: Int64, _ kind: MyKind, _ draft: String, _ prefill: String) {
        self.id = id
        self.courseId = courseId
        self.courseName = courseName
        self.title = title
        self.postedAt = postedAt
        self.kind = kind
        self.draft = draft
        self.prefill = prefill
    }
}

public enum PendingNoticesLogic {
    public static let MAX = 100
    /// 보관 기간(밀리초, 14일).
    public static let KEEP_MS: Int64 = 14 * 24 * 3600 * 1000
    /// 날짜를 못 찾은 시험 공지를 보이는 기간(밀리초, 30일).
    public static let EXAM_UNDATED_KEEP_MS: Int64 = 30 * 24 * 3600 * 1000
    /// 지난 시험 공지를 처음 한 번 채울 때 거슬러 보는 날 수.
    public static let BACKFILL_DAYS = 120

    /// 공지 목록에서 시험·과제·동영상 강의·보강·휴강 공지를 골라 저장 목록에 더한다(같은 ID는 새 값으로, [live]가 아닌 것은 버림, 최신순 [MAX]개).
    public static func add(_ list: [PendingNotice], _ anns: [AnnouncementItem], _ now: Date) -> [PendingNotice] {
        let fresh = anns.compactMap { a -> PendingNotice? in
            guard let d = ScheduleDrafts.fromAnnouncement(a) else { return nil }
            return PendingNotice(a.id, a.courseId, a.courseName, a.title, a.postedAt.epochMilli, d.kind, d.toJson(), d.prefill)
        }
        let ids = Set(fresh.map(\.id))
        let merged = (fresh + list.filter { !ids.contains($0.id) }).filter { live($0, now) }
        return Array(stableSorted(merged) { $0.postedAt > $1.postedAt }.prefix(MAX))
    }

    /// 시험이 끝나는 때: 끝 시각, 없으면 시작 시각, 날짜만 찾았으면 그날(KST)이 끝날 때. 날짜를 못 찾았으면 nil.
    public static func examOver(_ d: ScheduleDraft?) -> Date? {
        guard let d else { return nil }
        return d.end ?? d.start ?? d.day?.plusDays(1).startOfDay
    }

    /// 아직 보일 수 있는가. 시험 공지는 날짜를 찾았으면 공지가 오래됐어도 시험이 끝나기 전까지([examOver]),
    /// 못 찾았으면 공지 30일. 그 밖(과제·동영상 강의·보강·휴강)은 공지 14일.
    public static func live(_ p: PendingNotice, _ now: Date) -> Bool {
        if p.kind != .EXAM { return p.postedAt >= now.epochMilli - KEEP_MS }
        guard let over = examOver(ScheduleDraft.fromJson(p.draft)) else { return p.postedAt >= now.epochMilli - EXAM_UNDATED_KEEP_MS }
        return over > now
    }

    /// 같은 과목·같은 날(KST)의 시험을 내 일정에 이미 넣었는가(공지에서 넣지 않았어도). 과목은 시험의 과목 칸(비면 제목)을
    /// 공지 과목명과 [TimetableLogic.sameCourse]로 맞춘다(내 마감에는 과목 ID가 없다).
    public static func examTaken(_ p: PendingNotice, _ mine: [MyDeadline]) -> Bool {
        guard p.kind == .EXAM, let d = ScheduleDraft.fromJson(p.draft), let date = d.start.map({ DayDate($0) }) ?? d.day else { return false }
        return mine.contains { m in
            m.isExam && DayDate(m.due) == date && TimetableLogic.sameCourse(m.course.isEmpty ? m.title : m.course, p.courseName)
        }
    }

    /// 보여 줄 공지: [live], 같은 공지로 넣은 내 마감·시간표 보강·휴강이 없고([registered]), 같은 날 같은 과목 시험을 넣지 않았고([examTaken]),
    /// 무시하지 않았고, 숨긴 과목·알림 끈 과목이 아닌 것. 최신순.
    public static func targets(_ list: [PendingNotice], registered: Set<Int64>, ignored: Set<Int64>, excludedCourse: (Int64) -> Bool, now: Date,
                               mine: [MyDeadline] = []) -> [PendingNotice] {
        stableSorted(list.filter {
            live($0, now) && !registered.contains($0.id) && !ignored.contains($0.id) && !excludedCourse($0.courseId) && !examTaken($0, mine)
        }) { $0.postedAt > $1.postedAt }
    }

    /// 자동으로 띄울까: 켜져 있고, 업데이트 팝업이 뜨는 실행이 아니고, 아직 본 적 없는 공지가 있을 때만.
    public static func shouldAutoShow(_ targets: [PendingNotice], seen: Set<Int64>, enabled: Bool, updatePromptShowing: Bool) -> Bool {
        enabled && !updatePromptShowing && targets.contains { !seen.contains($0.id) }
    }

    public static func toJson(_ list: [PendingNotice]) -> String {
        let a = JSONArray()
        for p in list {
            a.put(JSONObject().put("id", p.id).put("cid", p.courseId).put("course", p.courseName).put("title", p.title).put("at", p.postedAt)
                .put("kind", p.kind.id).put("draft", p.draft).put("prefill", p.prefill))
        }
        return a.toString()
    }

    public static func fromJson(_ s: String?) -> [PendingNotice] {
        guard let a = try? JSONArray(s ?? "[]") else { return [] }
        return (0..<a.length()).compactMap { i in
            guard let o = a.optJSONObject(i) else { return nil }
            return PendingNotice(o.optLong("id"), o.optLong("cid"), o.optString("course"), o.optString("title"), o.optLong("at"),
                                 MyKind.parse(o.optString("kind")) ?? .DEADLINE, o.optString("draft"), o.optString("prefill"))
        }
    }

    /// 저장된 ID 목록(순서 유지).
    public static func idList(_ s: String?) -> [Int64] {
        guard let a = try? JSONArray(s ?? "[]") else { return [] }
        return distinct((0..<a.length()).map { a.optLong($0) })
    }

    public static func ids(_ s: String?) -> Set<Int64> { Set(idList(s)) }
}

/// 등록 안 한 공지 저장소(Kotlin prefs `pending_notices`: `items`, `ignored`, `seen`, `backfilled`).
public final class PendingNoticeStore: @unchecked Sendable {
    private let prefs: KeyValueStore
    private let lock = NSRecursiveLock()

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: "pending_notices")) { self.prefs = prefs }

    public func load() -> [PendingNotice] { lock.withLock { PendingNoticesLogic.fromJson(prefs.string("items")) } }

    public func record(_ anns: [AnnouncementItem], _ now: Date) {
        if anns.isEmpty { return }
        lock.withLock { prefs.set(PendingNoticesLogic.toJson(PendingNoticesLogic.add(load(), anns, now)), for: "items") }
    }

    /// 지난 시험 공지를 채웠는가. eTL 연결 해제(`EtlDisconnect`, `items`·`backfilled`)가 지운다. 가상 eTL은 저장소가 따로라 끝낼 때 통째로 지워진다.
    public func backfilled() -> Bool { prefs.string("backfilled") == "1" }

    /// 지난 공지 채우기(더하고 채움 표시, 시험 말고는 [PendingNoticesLogic.live]가 14일로 자른다). 알림·공지 기준선·중복 방지 기록은 건드리지 않는다.
    public func backfill(_ anns: [AnnouncementItem], _ now: Date) {
        lock.withLock {
            prefs.set(PendingNoticesLogic.toJson(PendingNoticesLogic.add(load(), anns, now)), for: "items")
            prefs.set("1", for: "backfilled")
        }
    }

    public func ignored() -> Set<Int64> { PendingNoticesLogic.ids(prefs.string("ignored")) }
    public func seen() -> Set<Int64> { PendingNoticesLogic.ids(prefs.string("seen")) }

    /// 무시: 다시 보이지 않는다.
    public func ignore(_ id: Int64) {
        lock.withLock {
            let list = distinct(PendingNoticesLogic.idList(prefs.string("ignored")) + [id])
            prefs.set(JSONArray(Array(list.suffix(200))).toString(), for: "ignored")
        }
    }

    /// 본 것으로 표시(새 공지가 생길 때까지 자동으로 다시 뜨지 않는다).
    public func markSeen(_ ids: [Int64]) {
        lock.withLock {
            let list = distinct(PendingNoticesLogic.idList(prefs.string("seen")) + ids)
            prefs.set(JSONArray(Array(list.suffix(200))).toString(), for: "seen")
        }
    }

    /// 지금 보여 줄 공지(숨긴 과목·알림 끈 과목 제외). [registered]는 같은 공지로 넣은 내 마감·보강/휴강의 공지 ID
    /// (안드로이드 `DraftIntents.registeredIds`: 내 마감의 [MyDeadline.sourceAnnouncementId] + 보강·휴강의 `sourceAnnouncementId`).
    /// [mine]: 내 마감(같은 과목·같은 날 시험이 있으면 그 시험 공지는 등록한 것으로 본다).
    public func targets(courses: CourseFilter, registered: Set<Int64>, mine: [MyDeadline] = [], now: Date = Date()) -> [PendingNotice] {
        PendingNoticesLogic.targets(load(), registered: registered, ignored: ignored(), excludedCourse: { courses.muted($0) }, now: now, mine: mine)
    }

    /// 같은 공지로 이미 넣은 항목의 공지 ID(안드로이드 `DraftIntents.registeredIds`).
    public static func registeredIds(mine: [MyDeadline], changes: [TimetableLogic.Change]) -> Set<Int64> {
        Set(mine.compactMap(\.sourceAnnouncementId) + changes.compactMap(\.sourceAnnouncementId))
    }
}

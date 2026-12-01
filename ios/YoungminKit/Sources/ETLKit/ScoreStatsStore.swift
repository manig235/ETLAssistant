import Foundation

/// 폰 안 성적 통계 저장소(Kotlin `ScoreStatsStore`, prefs `score_stats`). eTL 연결 해제([EtlDisconnect]) 때 통째로 지운다.
public final class ScoreStatsStore: @unchecked Sendable {
    public static let NAMESPACE = "score_stats"
    private static let KEY = "state"
    private static let SCANNED_AT = "scanned_at"

    private let prefs: KeyValueStore
    private let lock = NSRecursiveLock()

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: ScoreStatsStore.NAMESPACE)) { self.prefs = prefs }

    public func state() -> ScoreStats.State { lock.withLock { ScoreStats.fromJson(prefs.string(Self.KEY)) } }
    public func load() -> [ScoreStatEntry] { state().items }
    public func rows() -> [ScoreRow] { ScoreStats.rows(load()) }

    private func save(_ s: ScoreStats.State) { prefs.set(ScoreStats.toJson(s), for: Self.KEY) }

    /// eTL 과제 목록에서 받은 통계를 합친다. 바뀐 것이 없으면 쓰지 않는다.
    public func syncEtl(_ fresh: [ScoreStatEntry]) {
        if fresh.isEmpty { return }
        lock.withLock {
            let before = state()
            let after = ScoreStats.mergeEtl(before, fresh)
            func noTime(_ list: [ScoreStatEntry]) -> [ScoreStatEntry] { list.map { var e = $0; e.fetchedAt = 0; return e } }
            if noTime(after.items) != noTime(before.items) { save(after) }
        }
    }

    /// 같은 id가 있으면 바꾼다.
    public func upsert(_ e: ScoreStatEntry) {
        lock.withLock {
            var s = state()
            s.items = ScoreStats.trim(s.items.filter { $0.id != e.id } + [e])
            save(s)
        }
    }

    /// 자동으로 읽은 항목(공지·게시판·성적 파일): 같은 id가 이미 있거나(사용자가 고쳤을 수 있음) 지운 적이 있으면 넣지 않는다.
    public func addNew(_ items: [ScoreStatEntry]) {
        lock.withLock {
            var s = state()
            var seen = Set(s.items.map(\.id)).union(s.hidden)
            var fresh: [ScoreStatEntry] = []
            for e in items where !seen.contains(e.id) {
                seen.insert(e.id)
                fresh.append(e)
            }
            if fresh.isEmpty { return }
            s.items = ScoreStats.trim(s.items + fresh)
            save(s)
        }
    }

    /// 내 점수·만점을 고친다(eTL 항목은 고칠 수 없다). nil이면 비운다.
    @discardableResult
    public func setMyScore(_ id: String, _ my: Double?, _ points: Double?) -> Bool {
        lock.withLock {
            var s = state()
            guard s.items.contains(where: { $0.id == id && $0.source != .ETL }) else { return false }
            s.items = s.items.map { e in
                guard e.id == id else { return e }
                var c = e
                c.myScore = my
                c.pointsPossible = points
                return c
            }
            save(s)
            return true
        }
    }

    /// 지운 항목을 돌려준다. eTL·공지·게시판·성적 파일 자동 항목은 다음 확인 때 다시 들어오지 않게 기억한다.
    /// 사용자가 직접 올린 파일(`upload:`)은 기억하지 않는다(다시 올리면 다시 넣는다).
    @discardableResult
    public func delete(_ ids: [String]) -> [ScoreStatEntry] {
        lock.withLock {
            let s = state()
            let set = Set(ids)
            let gone = s.items.filter { set.contains($0.id) }
            if gone.isEmpty { return gone }
            let remember = gone.filter { $0.source == .ETL || $0.id.hasPrefix("ann:") || $0.id.hasPrefix("board:") || $0.id.hasPrefix("xlsx:") }
            save(ScoreStats.State(s.items.filter { !set.contains($0.id) }, hidden: s.hidden.union(remember.map(\.id))))
            return gone
        }
    }

    /// 성적 통계 화면이 공지 120일분·게시판까지 마지막으로 훑은 시각(epoch ms). 화면을 열 때마다 게시판을 다시 훑지 않게 한다.
    public func scannedAt() -> Int64? { prefs.int64(Self.SCANNED_AT).flatMap { $0 > 0 ? $0 : nil } }
    public func markScanned(_ ms: Int64) { prefs.set(ms, for: Self.SCANNED_AT) }

    public func clear() { lock.withLock { for k in prefs.keys() { prefs.remove(k) } } }
}

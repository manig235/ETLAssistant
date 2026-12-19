import Foundation
import ETLKit

// 비서 쓰기 권한(Kotlin `etl/WritePolicy.kt` + `WritePolicySettings.kt` + `AiWriteApproval.kt`의 `WriteRunner`).
// 설정에서 범위마다 끔 / 매번 확인 / 추가는 자동을 고른다. 파일 만들기·성적 통계는 끔/켬만(켬이면 확인 없이 바로).

/// 쓰기 범위. [direct]: 끔이 아니면 확인 창·채팅 화면·자동 한도 없이 바로 하는 종류. 비어 있으면 끔/매번 확인/추가는 자동 셋 중에서 고른다.
/// 파일 만들기는 새 파일 추가만(2026-11-28), 성적 통계는 폰 안 참고 데이터라 저장·고치기·지우기 모두(2026-11-30 사용자 결정).
/// 저장 키는 Kotlin 이름 그대로(`DEADLINES` …).
public enum WriteScope: String, CaseIterable, Sendable {
    // 2026-11-30 사용자 결정: 내 마감·시험과 보강·휴강의 추가는 기본으로 자동(한 턴 5개). 설정에서 직접 고른 값은 그대로 둔다.
    case deadlines = "DEADLINES", timetable = "TIMETABLE", calendar = "CALENDAR", files = "FILES", scores = "SCORES"

    public var label: String {
        switch self {
        case .deadlines: "내 마감·시험"
        case .timetable: "시간표 보강·휴강"
        case .calendar: "캘린더 일정"
        case .files: "파일 만들기"
        case .scores: "성적 통계"
        }
    }

    public var direct: Set<WriteKind> {
        switch self {
        case .files: [.add]
        case .scores: Set(WriteKind.allCases)
        default: []
        }
    }

    public var onLabel: String {
        switch self {
        case .files: "켬(바로 만들기)"
        case .scores: "켬(바로 저장)"
        default: "켬"
        }
    }

    public var defaultMode: WriteMode { self == .deadlines || self == .timetable ? .autoAdd : .ask }

    /// 확인 창을 거칠 수 있는 범위인가(바로 하는 종류가 하나도 없음). 설정은 끔/켬 둘뿐이면 false.
    public var reviewed: Bool { direct.isEmpty }
}

public enum WriteKind: CaseIterable, Sendable { case add, update, delete }

public enum WriteMode: String, CaseIterable, Sendable {
    case off = "OFF", ask = "ASK", autoAdd = "AUTO_ADD"

    public var label: String {
        switch self {
        case .off: "끔(읽기만)"
        case .ask: "매번 확인"
        case .autoAdd: "추가는 자동"
        }
    }

    public static func parse(_ value: String?) -> WriteMode { value.flatMap(WriteMode.init(rawValue:)) ?? .ask }
}

public enum WritePolicy {
    public enum Decision: Sendable { case deny, ask, auto }
    public static let MAX_AUTO_PER_TURN = 5

    /// 확인 창·채팅 화면·자동 한도와 무관하게 바로 해도 되는 쓰기인가(끔이 아니고 [WriteScope.direct]에 든 종류만).
    public static func direct(_ scope: WriteScope, _ kind: WriteKind, _ mode: WriteMode) -> Bool {
        scope.direct.contains(kind) && mode != .off
    }

    /// 설정 화면에서 고를 수 있는 모드. 확인을 거치지 않는 범위는 끔/켬 둘뿐이다(켬은 ASK로 저장).
    public static func choices(_ scope: WriteScope) -> [WriteMode] { scope.reviewed ? WriteMode.allCases : [.off, .ask] }

    /// 저장값을 설정 화면에 보일 모드로(확인을 거치지 않는 범위의 예전 AUTO_ADD는 켬으로 보인다).
    public static func shown(_ scope: WriteScope, _ mode: WriteMode) -> WriteMode { !scope.reviewed && mode != .off ? .ask : mode }

    public static func label(_ scope: WriteScope, _ mode: WriteMode) -> String { !scope.reviewed && mode != .off ? scope.onLabel : mode.label }

    /// 저장값([raw], 설정에서 직접 고른 것만 저장된다) → 모드. 고른 적 없으면 범위의 기본값, 알 수 없는 값은 매번 확인.
    public static func stored(_ scope: WriteScope, _ raw: String?) -> WriteMode { raw == nil ? scope.defaultMode : WriteMode.parse(raw) }

    public static func decide(_ mode: WriteMode, _ kind: WriteKind, _ autoUsedThisTurn: Int) -> Decision {
        switch mode {
        case .off: .deny
        case .ask: .ask
        case .autoAdd: kind == .add && (0..<MAX_AUTO_PER_TURN).contains(autoUsedThisTurn) ? .auto : .ask
        }
    }

    public struct Operation: Hashable, Sendable {
        public let scope: WriteScope
        public let kind: WriteKind
    }

    /// 도구 이름 → 쓰기 범위·종류. 읽기 도구는 nil.
    public static func operation(_ tool: String) -> Operation? {
        switch tool {
        case "my_deadline_add": Operation(scope: .deadlines, kind: .add)
        case "my_deadline_update": Operation(scope: .deadlines, kind: .update)
        case "my_deadline_delete": Operation(scope: .deadlines, kind: .delete)
        case "timetable_change_add": Operation(scope: .timetable, kind: .add)
        case "timetable_change_delete": Operation(scope: .timetable, kind: .delete)
        case "calendar_add": Operation(scope: .calendar, kind: .add)
        case "calendar_update": Operation(scope: .calendar, kind: .update)
        case "calendar_delete": Operation(scope: .calendar, kind: .delete)
        case "make_pdf": Operation(scope: .files, kind: .add)
        case "score_stats_save": Operation(scope: .scores, kind: .add)
        case "score_stats_delete": Operation(scope: .scores, kind: .delete)
        default: nil
        }
    }

    /// 꺼진 범위의 도구를 부르면 모델에게 보이는 문구(켜는 곳을 알린다).
    static func offMessage(_ scope: WriteScope) -> String { "설정에서 비서의 \(scope.label) 변경이 꺼져 있어요" }
}

/// 한 턴의 자동 추가 한도(범위를 합쳐 [WritePolicy.MAX_AUTO_PER_TURN]개). 대화마다 따로 답하므로 대화([key] = `ToolOrigin.chatId`)마다 센다.
/// 대화를 모르는 호출은 키 ""를 쓰고, 그 키로 턴이 시작된 적이 없으면 자동으로 쓰지 않는다.
public final class WriteTurnBudget: @unchecked Sendable {
    public struct Permit: Sendable {
        public let decision: WritePolicy.Decision
        let key: String
        let turn: Int64
    }
    private final class Active {
        let turn: Int64
        var used = 0
        init(_ turn: Int64) { self.turn = turn }
    }
    private let lock = NSLock()
    private var seq: Int64 = 0
    private var active: [String: Active] = [:]

    public init() {}

    public func beginTurn(_ key: String = "") { lock.withLock { seq += 1; active[key] = Active(seq) } }
    public func endTurn(_ key: String = "") { lock.withLock { seq += 1; active[key] = nil } }
    public func endAll() { lock.withLock { seq += 1; active.removeAll() } }

    public func claim(_ mode: WriteMode, _ kind: WriteKind, _ key: String = "") -> Permit {
        lock.withLock {
            let a = active[key]
            let decision = WritePolicy.decide(mode, kind, a?.used ?? WritePolicy.MAX_AUTO_PER_TURN)
            if decision == .auto { a?.used += 1 }
            return Permit(decision: decision, key: key, turn: a?.turn ?? -1)
        }
    }

    public func isCurrent(_ permit: Permit) -> Bool {
        lock.withLock { permit.turn >= 0 && active[permit.key]?.turn == permit.turn }
    }
}

/// 비서가 만드는 항목의 ID(밀리초). 병렬 도구 호출이 같은 밀리초에 준비해도 겹치지 않게 한다(Kotlin `AssistantWriteIds`).
enum AssistantWriteIds {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var last: Int64 = 0
    static func next(_ nowMs: Int64) -> Int64 { lock.withLock { last = max(nowMs, last + 1); return last } }
}

/// 비서 쓰기 권한 저장(prefs `assistant_write_policy`, 키는 범위 이름). 설정에서 직접 고른 값만 저장한다.
public final class WritePolicySettings: @unchecked Sendable {
    public static let NAMESPACE = "assistant_write_policy"
    private let prefs: KeyValueStore

    public init(_ prefs: KeyValueStore = UserDefaultsStore(namespace: WritePolicySettings.NAMESPACE)) { self.prefs = prefs }

    /// 고른 적 없으면 [WriteScope.defaultMode].
    public func mode(_ scope: WriteScope) -> WriteMode { WritePolicy.stored(scope, prefs.string(scope.rawValue)) }

    /// 자동 추가는 사용자 동의([consented])가 있어야 저장한다(없으면 저장하지 않고 false).
    @discardableResult
    public func save(_ scope: WriteScope, _ mode: WriteMode, consented: Bool = false) -> Bool {
        guard mode != .autoAdd || consented else { return false }
        prefs.set(mode.rawValue, for: scope.rawValue)
        return true
    }

    public func toolEnabled(_ name: String) -> Bool { WritePolicy.operation(name).map { mode($0.scope) != .off } ?? true }
}

/// 쓰기 하나의 판정·실행 순서(Kotlin `WriteRunner`). [modeOf]는 실행 직전에 다시 읽는다(확인 창이 열린 동안 설정이 바뀔 수 있다).
public struct WriteRunner: Sendable {
    let gate: WriteApprovalGate
    let budget: WriteTurnBudget

    public init(_ gate: WriteApprovalGate, _ budget: WriteTurnBudget) {
        self.gate = gate
        self.budget = budget
    }

    private func requireEnabled(_ scope: WriteScope, _ modeOf: (WriteScope) -> WriteMode) throws {
        if modeOf(scope) == .off { throw EtlException(WritePolicy.offMessage(scope)) }
    }

    /// 거절은 [EtlException](모델에게 그대로 보이는 문구)으로 던진다. [origin]은 부른 대화(모르면 nil).
    public func run<T>(_ scope: WriteScope, _ kind: WriteKind, modeOf: (WriteScope) -> WriteMode, origin: String?,
                       _ operation: String, _ details: String, _ action: () throws -> T) async throws -> T {
        do {
            let mode = modeOf(scope)
            if WritePolicy.direct(scope, kind, mode) {
                // 사용자가 요청한 폰 안 파일·참고 데이터: 확인 창·채팅 화면·자동 한도 없이 바로(2026-11-28, 2026-11-30).
                try requireEnabled(scope, modeOf)
                return try action()
            }
            let permit = budget.claim(mode, kind, origin ?? "")
            switch permit.decision {
            case .deny:
                try requireEnabled(scope, modeOf)
                throw EtlException("변경이 취소되었어요")
            case .ask:
                return try await gate.execute(operation, details, destructive: kind != .add) {
                    try requireEnabled(scope, modeOf)
                    return try action()
                }
            case .auto:
                return try gate.executeAutomatic {
                    if !budget.isCurrent(permit) || modeOf(scope) != .autoAdd { throw WriteApprovalGate.Denied() }
                    return try action()
                }
            }
        } catch let e as WriteApprovalGate.Denied {
            throw EtlException(e.message)
        }
    }
}

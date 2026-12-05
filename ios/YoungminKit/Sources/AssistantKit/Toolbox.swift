import Foundation
import ChatKit
import ETLKit
import NotifyKit

/// 비서 도구 상자(Kotlin `EtlTools` + `EtlService`). **eTL에 대해서는 전부 읽기 전용**(GET만 보낸다).
/// 쓰기 도구(`my_deadline_*`, `timetable_change_*`)는 폰 안의 데이터만 바꾸고, 비서 쓰기 권한([WritePolicy]: 끔·매번 확인·추가는 자동)대로
/// 화면 승인([WriteApprovalGate])을 받거나 한 턴 5개까지 자동으로 쓰며,
/// 바꿀 때마다 채팅에 한 줄로 알린다([EtlEvents.notice]).
///
/// 앱 연결: `extension Toolbox: AssistantToolbox {}` — `instructions`, `toolDefinitions`, `run(name:arguments:)`가 앱 계약과 같다.
public final class Toolbox: @unchecked Sendable {
    let tokens: @Sendable () -> String?
    let makeClient: @Sendable (String) throws -> EtlClient
    let approvals: WriteApprovalGate
    let myDeadlines: MyDeadlineStore
    let timetableStore: TimetableStore
    let timetableChanges: TimetableChangeStore
    /// 비서용 작업 폴더(`etl-files`). 결과의 `workspace_path`는 `etl-files/<이름>`이다.
    let workspace: URL
    /// 사용자용 사본 폴더(nil이면 `EtlDownloads.userDirectory` = `Documents/etl`).
    let userDirectory: URL?
    /// 결과의 `saved_to`에 쓰는 사용자 사본 위치 표시(안드로이드 `Download/etl/<이름>` 자리).
    let userFolderLabel: String
    let clock: @Sendable () -> Date
    /// 설정 "공개 기출 자료 찾기"(기본 켬). 꺼져 있으면 study_* 도구가 켜는 방법을 알려 주는 오류를 돌려준다.
    let studyEnabled: @Sendable () -> Bool
    /// 공개 기출 자료 사이트 클라이언트(테스트에서 가짜 세션을 넣는다).
    let study: StudyClient
    /// 학식 메뉴(받아 둔 메뉴 + 생협 식단 페이지). 앱의 학식 알림과 같은 저장소.
    let meals: MealMenuService
    /// 학식 알림 설정(고른 식당을 결과에 favorite로 표시).
    let mealSettings: @Sendable () -> MealSettings
    /// 사용자가 앱에서 숨긴 eTL 과제(2026-11-30). etl_assignments·etl_digest가 기본으로 빼고 hidden_count만 준다.
    let hiddenAssignments: @Sendable () -> HiddenAssignments
    /// 비서 쓰기 권한(설정 "비서 쓰기 권한", Kotlin `WritePolicySettings.mode`). 도구 목록과 쓰기 직전에 읽는다.
    let writeModes: @Sendable (WriteScope) -> WriteMode
    /// 성적 통계(폰 안). `etl_grades`가 받은 분포도 여기에 저장한다.
    let scoreStats: ScoreStatsStore
    /// 받아 둔 과제 목록(성적 통계 저장 때 과목 이름 찾기).
    let scoreSnapshot: SnapshotCache

    static let MAX_GET_CHARS = 200_000
    static let DETAIL_LIMIT = 40

    /// - Parameters:
    ///   - tokens: eTL 토큰(기본: Keychain `TokenStore`). 결과에서 이 값은 `***`로 가린다.
    ///   - makeClient: 토큰으로 eTL 클라이언트를 만든다(테스트에서 가짜 세션을 넣는다).
    ///   - approvals: 쓰기 승인 게이트(기본: 앱 전체 [AiWriteApproval.gate]).
    public init(tokens: @escaping @Sendable () -> String? = { TokenStore().load() },
                makeClient: @escaping @Sendable (String) throws -> EtlClient = { try EtlClient($0) },
                approvals: WriteApprovalGate = AiWriteApproval.gate,
                myDeadlines: MyDeadlineStore = MyDeadlineStore(),
                timetableStore: TimetableStore = TimetableStore(),
                timetableChanges: TimetableChangeStore = TimetableChangeStore(),
                workspace: URL = EtlDownloads.workspaceDirectory,
                userDirectory: URL? = nil,
                userFolderLabel: String = EtlDownloads.userFolderLabel,
                clock: @escaping @Sendable () -> Date = { Date() },
                studyEnabled: @escaping @Sendable () -> Bool = { StudySettings().enabled },
                study: StudyClient = StudyClient(),
                meals: MealMenuService = MealMenuService(),
                mealSettings: @escaping @Sendable () -> MealSettings = { MealSettingsStore().load() },
                hiddenAssignments: @escaping @Sendable () -> HiddenAssignments = { CourseFilterStore().hidden() },
                writeModes: @escaping @Sendable (WriteScope) -> WriteMode = { WritePolicySettings().mode($0) },
                scoreStats: ScoreStatsStore = ScoreStatsStore(),
                snapshot: SnapshotCache = SnapshotCache()) {
        self.tokens = tokens
        self.makeClient = makeClient
        self.approvals = approvals
        self.myDeadlines = myDeadlines
        self.timetableStore = timetableStore
        self.timetableChanges = timetableChanges
        self.workspace = workspace
        self.userDirectory = userDirectory
        self.userFolderLabel = userFolderLabel
        self.clock = clock
        self.studyEnabled = studyEnabled
        self.study = study
        self.meals = meals
        self.mealSettings = mealSettings
        self.hiddenAssignments = hiddenAssignments
        self.writeModes = writeModes
        self.scoreStats = scoreStats
        self.scoreSnapshot = snapshot
    }

    // MARK: 앱 계약

    /// AGENTS.md(말투 지침 제외: 앱의 ChatController가 `ChatSettings.toneInstructions()`를 붙인다).
    private var profileInstructions: String {
        StudyDataProfile.isDemo ? "\n현재 가상 eTL 테스트 모드다. 과목·과제·공지·파일은 가상 데이터이며 실제 학교 정보라고 말하지 않는다. 기존 도구로 조회하고 답한다. 내 마감·시험·휴강 변경은 가상 저장소에만 적용되지만 비서 쓰기 권한 설정(확인·자동 추가)은 실제와 같게 따른다. 실제 캘린더 연결은 이 모드에서 사용하지 않는다.\n" : ""
    }
    /// 학교별 지침: 서울대는 원래 지침, Moodle 학교는 [AgentsMoodle]이 그 학교에 맞게 줄인 것.
    public var instructions: String { AgentsMoodle.derive(AssistantInstructions.agents, School.current) + profileInstructions }

    /// 말투 지침까지 붙인 지침.
    public func instructions(casualTone: Bool) -> String {
        AgentsMoodle.derive(AssistantInstructions.agents, School.current) + "\n" + AssistantInstructions.toneInstructions(casual: casualTone) + profileInstructions
    }

    /// 등록한 도구 정의(이름·설명·스키마는 안드로이드와 같다). 지금 학교에서 못 쓰는 도구는 뺀다.
    public var specs: [ToolSpec] { ToolSpecs.forSchool(School.current) }

    /// Responses API 함수 도구 정의. 비서 쓰기 권한이 끔인 범위의 도구와 이 학교에서 못 쓰는 도구는 뺀다(Kotlin `EtlTools.tools`).
    public var toolDefinitions: [FunctionTool] { specs.filter { toolEnabled($0.name) }.map(\.functionTool) }

    /// 쓰기 권한이 끔인 범위의 도구가 아니면 true(읽기 도구는 늘 true).
    func toolEnabled(_ name: String) -> Bool { WritePolicy.operation(name).map { writeModes($0.scope) != .off } ?? true }

    /// 앱 `AssistantToolbox.run(name:arguments:)`와 같은 모양.
    public func run(name: String, arguments: String) async -> ToolOutput { await run(name: name, argumentsJSON: arguments) }

    /// 도구 하나를 실행한다. 결과는 언제나 JSON 글이고(오류는 `{"error": …}`), 모델에게 주기 전에
    /// 서명 링크·비밀 키·eTL 토큰을 가린다([EtlLogic.modelText]).
    public func run(name: String, argumentsJSON: String) async -> ToolOutput {
        let out = await runUnlogged(name: name, argumentsJSON: argumentsJSON)
        // 진단 로그: 도구 이름·인자 키·오류 문구만(인자 값·결과 본문은 남기지 않는다).
        let keys = ((try? JSONObject(argumentsJSON.isEmpty ? "{}" : argumentsJSON))?.keys().sorted() ?? []).joined(separator: ",")
        let error = out.text.hasPrefix("{\"error\"") ? String(out.text.prefix(300)) : "ok"
        DiagLog.logger.notice("tool \(name, privacy: .public)(\(keys, privacy: .public)) -> \(error, privacy: .public)")
        return out
    }

    private func runUnlogged(name: String, argumentsJSON: String) async -> ToolOutput {
        let secrets = [tokens()].compactMap { $0 }
        func fail(_ message: String) -> ToolOutput {
            ToolOutput(text: EtlLogic.modelText(JSONObject().put("error", message), secrets))
        }
        guard ToolSpecs.names.contains(name) else {
            return fail(ToolSpecs.deferred.contains(name) ? "이 도구는 아직 iOS 앱에 없습니다: \(name)" : "알 수 없는 도구입니다: \(name)")
        }
        // 이 학교에서 못 보는 도구(목록에도 없다).
        if School.current.hiddenTools.contains(name) { return fail("알 수 없는 도구입니다: \(name)") }
        let raw = argumentsJSON.kt
        let args: JSONObject
        if raw.isEmpty {
            args = JSONObject()
        } else {
            do { args = try JSONObject(raw) } catch { return fail("도구 인자를 JSON 객체로 읽을 수 없습니다") }
        }
        do {
            // 꺼 둔 범위는 도구 목록에서 빠지지만, 이미 알려진 호출(목록을 받은 뒤 끈 경우)도 여기서 거절한다.
            if let op = WritePolicy.operation(name), writeModes(op.scope) == .off { throw EtlException(WritePolicy.offMessage(op.scope)) }
            let out = try await call(name, args)
            // 이미지를 돌려주는 도구(etl_view_image)는 ToolOutput을 바로 돌려준다. 글은 똑같이 가린다.
            if var direct = out as? ToolOutput {
                direct.text = EtlLogic.modelText(direct.text, secrets)
                return direct
            }
            return ToolOutput(text: EtlLogic.modelText(out, secrets))
        } catch let e as EtlException {
            return fail(School.current.lms(e.message))
        } catch let e as CatalogError {
            return fail(e.message)
        } catch is CancellationError {
            return fail("요청이 취소되었습니다")
        } catch {
            return fail((error as? LocalizedError)?.errorDescription ?? "도구 실행 중 오류가 났습니다")
        }
    }

    private func call(_ name: String, _ args: JSONObject) async throws -> Any {
        switch name {
        case "etl_digest":
            let out = try await digest(client(), min(max(args.optInt("days", 7), 1), 60), min(max(args.optInt("ann_days", 1), 1), 30))
            return hiddenAssignments().applyToResult(out, ["upcoming", "missing"], includeHidden: args.optBoolean("include_hidden", false))
        case "etl_courses": return Queries.coursesResult(try await client().getAll(CourseAssignments.COURSES_PATH))
        case "etl_assignments":
            let out: JSONObject
            if args.has("status") {
                out = try await statusAssignments(client(), args)
            } else {
                out = try await assignments(client(), AssignmentQuery.Range.parse(args.optString("range", "this_week")), args.optInt("days", 7),
                                            args.optBoolean("include_submitted", true), try optId(args, "course_id"))
            }
            return hiddenAssignments().applyToResult(out, ["assignments"], includeHidden: args.optBoolean("include_hidden", false))
        case "etl_announcements":
            if School.current.moodle != nil {
                let days = min(max(args.optInt("days", Queries.DEFAULT_ANNOUNCEMENT_DAYS), 1), Queries.MAX_ANNOUNCEMENT_DAYS)
                return try await MoodleNotices.forTool(token: tokens() ?? "", client: client(), days: days,
                                                       course: try optId(args, "course_id"), articleId: try optId(args, "announcement_id"))
            }
            return try await announcements(client(), args.optInt("days", Queries.DEFAULT_ANNOUNCEMENT_DAYS), try optId(args, "course_id"))
        case "etl_grades": return try await grades(client(), try optId(args, "course_id"))
        case "etl_files": return try await files(client(), try id(args, "course_id"))
        case "etl_assignment": return try await assignment(client(), try id(args, "course_id"), try id(args, "assignment_id"))
        case "etl_search_files": return try await searchFiles(client(), try id(args, "course_id"), args.optString("term", ""))
        case "etl_download": return try await downloadFile(client(), args.optString("file_id_or_url", ""), args.optBoolean("save_to_phone", true), args)
        case "etl_verify_submission": return try await verify(client(), try id(args, "course_id"), try id(args, "assignment_id"))
        case "my_deadlines": return myDeadlinesList(args)
        case "my_deadline_add": return try await myDeadlineAdd(args)
        case "my_deadline_update": return try await myDeadlineUpdate(args)
        case "my_deadline_delete": return try await myDeadlineDelete(args)
        case "timetable_change_add": return try await timetableChangeAdd(args)
        case "timetable_change_delete": return try await timetableChangeDelete(args)
        case "etl_timetable": return try await timetable(client(), args)
        case "etl_syllabus":
            let attachment: Int? = (args.has("attachment") && !args.isNull("attachment")) ? args.optInt("attachment", -1) : nil
            return try await syllabus(client(), try id(args, "course_id"), attachment)
        case "etl_get": return try await getRaw(client(), args.optString("path", ""), args.optBoolean("all", false))
        default:
            // 2단계 도구 그룹(각자 파일). 맡지 않은 이름이면 nil.
            if let r = try await callFiles(name, args) { return r }
            if let r = try await callBoardPdf(name, args) { return r }
            if let r = try await callCalendar(name, args) { return r }
            if let r = try await callStudy(name, args) { return r }
            if let r = try await callMeal(name, args) { return r }
            if let r = try await callScore(name, args) { return r }
            throw EtlException("알 수 없는 도구입니다: \(name)")
        }
    }

    // MARK: 공통

    func client() throws -> EtlClient {
        guard let token = tokens() else { throw EtlException("eTL 토큰이 저장되어 있지 않습니다. 앱에서 토큰을 먼저 저장하세요.") }
        return try makeClient(token)
    }

    /// 인자의 양의 정수(숫자 또는 숫자 문자열).
    func id(_ args: JSONObject, _ key: String) throws -> Int64 {
        let n: Int64?
        switch args.opt(key) {
        case let v as Int64: n = v
        case let v as Int: n = Int64(v)
        case let v as Double: n = v.isFinite && abs(v) < 9.2e18 ? Int64(v) : nil
        case let v as String: n = Int64(v.kt)
        default: n = nil
        }
        guard let n, n > 0 else { throw EtlException("\(key) 가 필요합니다(양의 정수)") }
        return n
    }

    func optId(_ args: JSONObject, _ key: String) throws -> Int64? {
        (!args.has(key) || args.isNull(key)) ? nil : try id(args, key)
    }

    /// 문자열 인자(없거나 JSON null이면 nil).
    func str(_ args: JSONObject, _ key: String) -> String? {
        (!args.has(key) || args.isNull(key)) ? nil : args.optString(key)
    }

    /// 쓰기 하나를 비서 쓰기 권한대로 한다(Kotlin `AiWriteApproval.execute`): 끔이면 거절, 바로 하는 범위는 확인 없이,
    /// 추가는 자동이면 한 턴 5개까지 확인 없이(채팅 화면은 붙어 있어야 함), 그 밖은 화면 승인을 받은 뒤 [action]을 실행한다.
    func approve<T>(_ scope: WriteScope, _ kind: WriteKind, _ operation: String, _ details: String, _ action: () throws -> T) async throws -> T {
        try await WriteRunner(approvals, approvals.budget).run(scope, kind, modeOf: writeModes, origin: ToolOrigin.chatId, operation, details, action)
    }

    /// 작업 폴더 기준 상대 경로(`etl-files/…`, Kotlin `EtlFiles.relPath`).
    func relPath(_ file: URL) -> String {
        let base = workspace.standardizedFileURL.resolvingSymlinksInPath().path
        let full = file.standardizedFileURL.resolvingSymlinksInPath().path
        let rest = full.hasPrefix(base + "/") ? String(full.dropFirst(base.count + 1)) : file.lastPathComponent
        return "\(EtlDownloads.DIR)/\(rest)"
    }
}

// MARK: - Kotlin 문자열 보조

extension String {
    /// Kotlin `trim()`.
    var kt: String { trimmingCharacters(in: .whitespacesAndNewlines) }

    /// Kotlin `take(n)`(UTF-16 단위, 대리쌍은 자르지 않는다).
    func take16(_ n: Int) -> String {
        if utf16.count <= n { return self }
        var out = ""
        var used = 0
        for ch in self {
            let c = ch.utf16.count
            if used + c > n { break }
            out.append(ch)
            used += c
        }
        return out
    }

    /// Kotlin `ifEmpty { null }`.
    var nilIfEmpty: String? { isEmpty ? nil : self }

    /// Kotlin `isBlank()`.
    var isBlankK: Bool { kt.isEmpty }

    /// `java.net.URLEncoder.encode(s, "UTF-8")`(공백은 `+`).
    var formEncoded: String {
        var allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-*_")
        allowed.insert(" ")
        return (addingPercentEncoding(withAllowedCharacters: allowed) ?? "").replacingOccurrences(of: " ", with: "+")
    }
}

/// Kotlin `sortedWith`(안정 정렬).
func stableSorted<T>(_ list: [T], _ less: (T, T) -> Bool) -> [T] {
    list.enumerated().sorted { a, b in
        if less(a.element, b.element) { return true }
        if less(b.element, a.element) { return false }
        return a.offset < b.offset
    }.map(\.element)
}

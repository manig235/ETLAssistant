import Foundation

/// 설정의 "eTL 연결 해제". 토큰과, 앱이 eTL에서 **스스로** 받아 둔 캐시를 지운다.
///
/// 지우는 것:
/// - eTL 토큰, (게시판 세션 등) [Stores.extraCleanup]으로 넘긴 메모리 캐시
/// - 과제 목록 캐시(`etl_snapshot`), 새 과제·성적 비교 기준(`notify_watch`), 새 강의자료 비교용 과목별 파일 목록(`notify_files`)
/// - 서강대 eClass 과제 마감 기록(`ilos_cache`)과 그 세션의 메모리 기억
/// - 수강편람에서 받은 정규 시간표(`timetable`의 `weekly`), 비서용 강의계획서 첨부(`etl-files/syllabus/`)
/// - 성적 통계(`score_stats`): eTL 점수 분포와, 공지·게시판·성적 파일에서 읽거나 비서·사용자가 저장한 분포·내 점수 모두(성적 정보라 함께 지운다)
/// - 성적 파일 처리 기록·내 점수 보류 목록(`grade_files`), 내 행 찾기용 학번·이름(`student_id`), 받다 남은 성적 파일(`grade-files/`)
/// - "등록할 공지" 목록과 지난 시험 공지 채움 표시(`pending_notices`의 `items`·`backfilled`, 다시 이으면 다시 채운다. 무시한 공지 ID는 남긴다)
///
/// 남기는 것: 대화와 그 안의 파일, 알림 기록, 내 마감, 직접 넣은 수업·보강/휴강, `Documents/etl/`에 저장한 파일,
/// 알림 중복 방지 기록(`notify_state`), 캘린더 내보내기 매핑(`calendar_export`).
public enum EtlDisconnect {

    /// 지울 저장소들. 기본값은 안드로이드 prefs 이름과 같은 namespace의 UserDefaults 저장소.
    public struct Stores: @unchecked Sendable {
        public var snapshot: KeyValueStore
        public var notifyWatch: KeyValueStore
        public var notifyFiles: KeyValueStore
        public var timetable: KeyValueStore
        public var scoreStats: KeyValueStore
        public var gradeFiles: KeyValueStore
        public var studentId: KeyValueStore
        /// 등록할 공지(NotifyKit `PendingNoticeStore`).
        public var pendingNotices: KeyValueStore
        /// 성적 파일을 잠시 받아 읽는 폴더(`grade-files`). nil이면 앱 기본 폴더.
        public var gradeFilesDirectory: URL?
        /// 비서용 작업 폴더(`etl-files`).
        public var etlFilesDirectory: URL
        /// 그 밖에 지울 것(예: 게시판 세션 토큰). 다른 모듈이 채운다.
        public var extraCleanup: [() -> Void]

        public init(snapshot: KeyValueStore = UserDefaultsStore(namespace: "etl_snapshot"),
                    notifyWatch: KeyValueStore = UserDefaultsStore(namespace: "notify_watch"),
                    notifyFiles: KeyValueStore = UserDefaultsStore(namespace: "notify_files"),
                    timetable: KeyValueStore = UserDefaultsStore(namespace: "timetable"),
                    scoreStats: KeyValueStore = UserDefaultsStore(namespace: ScoreStatsStore.NAMESPACE),
                    gradeFiles: KeyValueStore = UserDefaultsStore(namespace: "grade_files"),
                    studentId: KeyValueStore = UserDefaultsStore(namespace: "student_id"),
                    pendingNotices: KeyValueStore = UserDefaultsStore(namespace: "pending_notices"),
                    gradeFilesDirectory: URL? = nil,
                    etlFilesDirectory: URL? = nil,
                    extraCleanup: [() -> Void] = []) {
            self.snapshot = snapshot
            self.notifyWatch = notifyWatch
            self.notifyFiles = notifyFiles
            self.timetable = timetable
            self.scoreStats = scoreStats
            self.gradeFiles = gradeFiles
            self.studentId = studentId
            self.pendingNotices = pendingNotices
            self.gradeFilesDirectory = gradeFilesDirectory
            self.etlFilesDirectory = etlFilesDirectory ?? EtlDownloads.workspaceDirectory
            self.extraCleanup = extraCleanup
        }
    }

    /// 성적 파일을 잠시 받아 읽는 앱 폴더 이름(백업 제외).
    public static let GRADE_FILES_DIR = "grade-files"

    private static func clearAll(_ s: KeyValueStore) { for k in s.keys() { s.remove(k) } }

    /// eTL 데이터 캐시만 지운다(토큰 제외). 순서상 토큰을 먼저 지운 뒤 부른다.
    public static func clearCaches(_ stores: Stores = Stores()) {
        for f in stores.extraCleanup { f() }
        // 서강대 eClass(ILOS) 세션의 메모리 기억과 과제 마감 기록(`ilos_cache`).
        IlosBackend.reset()
        if let ilos = IlosBackend.detailStore { clearAll(ilos) }
        clearAll(stores.snapshot)
        clearAll(stores.notifyWatch)
        clearAll(stores.notifyFiles)
        stores.timetable.remove("weekly")
        clearAll(stores.scoreStats)
        clearAll(stores.gradeFiles)
        clearAll(stores.studentId)
        stores.pendingNotices.remove("items")
        stores.pendingNotices.remove("backfilled")
        let fm = FileManager.default
        try? fm.removeItem(at: stores.gradeFilesDirectory ?? AppPaths.directory(GRADE_FILES_DIR))
        let root = stores.etlFilesDirectory
        try? fm.removeItem(at: root.appendingPathComponent(EtlDownloads.SYLLABUS_DIR, isDirectory: true))
        // 이전 빌드는 계획서 첨부를 etl-files/ 바로 아래 `syllabus-…`로 두었다.
        if let items = try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: [.isRegularFileKey]) {
            for f in items where f.lastPathComponent.hasPrefix("syllabus-") {
                if (try? f.resourceValues(forKeys: [.isRegularFileKey]))?.isRegularFile == true { try? fm.removeItem(at: f) }
            }
        }
        EtlEvents.dataChanged()
    }

    /// 토큰을 지우고 캐시를 지운다.
    public static func run(tokens: TokenStore = TokenStore(), stores: Stores = Stores()) throws {
        try tokens.clear()
        clearCaches(stores)
    }
}

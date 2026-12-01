import Foundation
import Testing
import ETLKit
@testable import NotifyKit

/// 성적 파일 자동 처리의 저장소와 흐름: 보류 목록(30일, 한 파일 한 번), 학번 저장, 다시 받아도 같은 실패만 처리 표시.
struct GradeFileSyncTests {
    private let src = GradeFileSource(101, "[가상] 회로이론", "ann", 1010, nil, "성적")

    private func sync() -> GradeFileSync {
        GradeFileSync(scores: ScoreStatsStore(InMemoryStore()), files: GradeFileStore(InMemoryStore()), ids: StudentIdStore(InMemoryStore()),
                      directory: FileManager.default.temporaryDirectory.appendingPathComponent("grade-files-\(UUID().uuidString)", isDirectory: true))
    }

    @Test func pendingListIsAskedOncePerFile() {
        let store = GradeFileStore(InMemoryStore())
        let f = GradeFileRef(7, "성적.xlsx")
        let p = GradeFilePending(GradeFiles.pendingKey(src, f), src, f, ["mid"], 1_000)
        store.addPending(p)
        store.addPending(p)
        #expect(store.pending(nowMs: 2_000).map(\.key) == [p.key])
        store.finish(p.key)
        #expect(store.pending(nowMs: 2_000).isEmpty)
        store.addPending(p) // 끝낸 파일은 다시 묻지 않는다
        #expect(store.pending(nowMs: 2_000).isEmpty)
        #expect(!store.processed("k"))
        store.markProcessed("k")
        #expect(store.processed("k"))
        store.clear()
        #expect(!store.processed("k"))
    }

    @Test func studentIdUsesManualFirstAndAsksOnlyWithoutRealId() {
        let ids = StudentIdStore(InMemoryStore())
        #expect(ids.identity().isEmpty)
        #expect(ids.needsManual)
        ids.setManual(" 2023-12345 ", "홍길동")
        #expect(ids.identity() == GradeSheet.Identity(["2023-12345"], "홍길동"))
        #expect(!ids.needsManual)
        ids.clear()
        #expect(ids.manualId == nil)
    }

    @Test func eTLIdentityIsFetchedOnceAWeek() async throws {
        let ids = StudentIdStore(InMemoryStore())
        let client = try EtlClient(FakeEtl.token)
        try await ids.refreshAuto(client)
        // 가상 eTL은 학번을 주지 않는다: 이름만 남고 학번을 물어본다.
        #expect(ids.identity().name == "가상 학생")
        #expect(ids.needsManual)
    }

    @Test func onlyRepeatableFailuresAreMarkedProcessed() async throws {
        let s = sync()
        let client = try EtlClient(FakeEtl.token)
        let pdf = GradeFileRef(5101, "성적.xlsx")      // 내용이 PDF: 형식 오류라 다시 받지 않는다
        let missing = GradeFileRef(999_999, "성적.xlsx") // 찾지 못함: 다음 확인 때 다시
        let saved = try await s.process(client, nil, [(src, pdf), (src, missing)], [], Date())
        #expect(saved.isEmpty)
        #expect(s.files.processed(GradeFiles.processedKey(src, pdf)))
        #expect(!s.files.processed(GradeFiles.processedKey(src, missing)))
        // 처리한 파일은 다시 받지 않는다(남은 것만, 한 번에 최대 3개).
        let again = try await s.process(client, nil, [(src, pdf)], [], Date())
        #expect(again.isEmpty)
        #expect(s.scores.load().isEmpty)
    }

    @Test func resolveWithoutConnectionOrPendingFails() async {
        let s = sync()
        #expect(await s.resolve("nope", studentId: "2023-12345", name: nil, client: nil, board: nil, assignments: []) == .failed("이미 정리된 항목이에요"))
        #expect(s.ids.manualId == "2023-12345")
        let f = GradeFileRef(7, "성적.xlsx")
        let p = GradeFilePending(GradeFiles.pendingKey(src, f), src, f, ["mid"], Date().epochMilli)
        s.files.addPending(p)
        #expect(await s.choose(p.key, GradeSheet.Candidate(0, 3, "x"), client: nil, board: nil, assignments: []) == .failed("eTL에 연결해 주세요"))
        s.dismiss(p.key)
        #expect(s.files.pending().isEmpty)
    }

    @Test func announcementsWithoutGradeFilesAreUntouched() async throws {
        let s = sync()
        let snap = Snapshot(Date(), [], [AnnouncementItem(1, 101, "c", "t", Date(), nil, "x")])
        let out = try await s.fromAnnouncements(try EtlClient(FakeEtl.token), nil, snap, Date())
        #expect(out == snap)
    }
}

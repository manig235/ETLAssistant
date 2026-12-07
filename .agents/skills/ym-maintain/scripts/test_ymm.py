import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ymm  # noqa: E402

HOUR = 3600.0


class TestRunLock(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_acquire_then_second_fails(self):
        self.assertEqual(ymm.acquire_run_lock(self.home, "r1", "claude", 1000.0)["run_id"], "r1")
        with self.assertRaises(ymm.RunLocked) as cm:
            ymm.acquire_run_lock(self.home, "r2", "codex", 1000.0 + HOUR)
        self.assertFalse(cm.exception.stale)
        self.assertEqual(cm.exception.info["run_id"], "r1")

    def test_stale_lock_reported(self):
        ymm.acquire_run_lock(self.home, "r1", "claude", 1000.0)
        with self.assertRaises(ymm.RunLocked) as cm:
            ymm.acquire_run_lock(self.home, "r2", "claude", 1000.0 + 13 * HOUR)
        self.assertTrue(cm.exception.stale)
        self.assertTrue((self.home / "run.lock").is_dir(), "오래된 잠금을 스스로 지우면 안 된다")

    def test_release_other_run_rejected(self):
        ymm.acquire_run_lock(self.home, "r1", "claude", 1000.0)
        with self.assertRaises(ymm.LockMismatch):
            ymm.release_run_lock(self.home, "r2")

    def test_release_then_acquire_ok(self):
        ymm.acquire_run_lock(self.home, "r1", "claude", 1000.0)
        ymm.release_run_lock(self.home, "r1")
        self.assertFalse((self.home / "run.lock").exists())
        self.assertEqual(ymm.acquire_run_lock(self.home, "r2", "codex", 2000.0)["run_id"], "r2")


def issue(number, *labels, assignees=(), body=""):
    return {"number": number, "title": f"t{number}", "body": body,
            "labels": [{"name": n} for n in labels],
            "assignees": [{"login": a} for a in assignees]}


def pr(number, body):
    return {"number": number, "body": body, "author": {"login": "x"}, "isDraft": False}


def reasons(result):
    return {s["number"]: s["reason"] for s in result["skipped"]}


class TestSelect(unittest.TestCase):
    def test_priority_then_number_order(self):
        r = ymm.select([
            issue(50, "bug", "bug: code", "priority: high", "platform: windows"),
            issue(10, "bug", "bug: code", "priority: medium", "platform: windows"),
            issue(20, "bug", "bug: code", "priority: high", "platform: windows"),
            issue(5, "bug", "bug: code", "platform: windows"),
        ], [])
        self.assertEqual([s["number"] for s in r["selected"]], [20, 50, 10, 5])
        self.assertEqual(r["selected"][0]["priority"], "high")
        self.assertIsNone(r["selected"][3]["priority"])

    def test_enhancement_and_flags_skipped(self):
        r = ymm.select([
            issue(1, "enhancement", "priority: high", "platform: repo"),
            issue(2, "bug", "bug: ux", "needs: device-check", "platform: ios"),
            issue(3, "bug", "bug: ux", "status: in-progress", "platform: ios"),
            issue(4, "bug", "bug: ux", "platform: ios", assignees=["someone"]),
        ], [])
        self.assertEqual(r["selected"], [])
        self.assertEqual(reasons(r), {1: "enhancement", 2: "needs: device-check",
                                      3: "status: in-progress", 4: "담당자 있음"})

    def test_linked_pr_excluded(self):
        issues = [issue(n, "bug", "bug: code", "platform: android") for n in (39, 40, 41, 42)]
        r = ymm.select(issues, [pr(50, "## What\nFixes #39"), pr(51, "closes #40"),
                                pr(52, "RESOLVED #41"), pr(53, "#42 참고")])
        self.assertEqual(reasons(r), {39: "열린 PR #50", 40: "열린 PR #51", 41: "열린 PR #52"})
        self.assertEqual([s["number"] for s in r["selected"]], [42])

    def test_missing_type_goes_to_triage(self):
        r = ymm.select([issue(99, "bug", "priority: high", "platform: android")], [])
        self.assertEqual(r["selected"], [])
        self.assertEqual(r["needs_triage"], [{"number": 99, "reason": "bug 유형 라벨 없음"}])

    def test_no_kind_label_skipped(self):
        r = ymm.select([issue(28), issue(29, "platform: android")], [])
        self.assertEqual(reasons(r), {28: "종류 라벨 없음", 29: "종류 라벨 없음"})

    def test_specialist_mapping(self):
        cases = {"bug: functional": "functional", "bug: ux": "ux", "bug: code": "code",
                 "bug: os-compat": "os-compat", "bug: security": "security"}
        issues = [issue(i, "bug", lab, "platform: android") for i, lab in enumerate(cases, 1)]
        issues.append(issue(9, "documentation", "platform: android"))
        got = {s["number"]: s["specialist"] for s in ymm.select(issues, [])["selected"]}
        self.assertEqual(got, {1: "functional", 2: "ux", 3: "code", 4: "os-compat", 5: "security", 9: "docs"})

    def test_verification_union(self):
        r = ymm.select([issue(7, "bug", "bug: code", "platform: shared", "platform: windows")], [])
        v = r["selected"][0]["verification"]
        self.assertEqual(v, {"android": ["ci", "qa"], "windows": ["unit", "qa"]})
        d = ymm.select([issue(8, "documentation", "platform: ios")], [])["selected"][0]
        self.assertEqual(d["verification"], {"ios": []})


def sel(number, priority="medium"):
    return {"number": number, "priority": priority}


class TestBatch(unittest.TestCase):
    def test_disjoint_issues_separate(self):
        b = ymm.batch([sel(1), sel(2)], {1: ["a.kt"], 2: ["b.kt"]})
        self.assertEqual([x["issues"] for x in b], [[1], [2]])
        self.assertEqual([x["batch"] for x in b], [1, 2])
        self.assertFalse(any(x["hot"] for x in b))

    def test_hot_files_and_overlap_merge(self):
        b = ymm.batch([sel(1), sel(2), sel(3), sel(4)],
                      {1: ["x/A.kt"], 2: ["x/A.kt", "y.kt"], 3: ["CLAUDE.md"], 4: ["docs/release.md", "z.kt"]})
        self.assertEqual([(x["issues"], x["hot"]) for x in b], [([1, 2], False), ([3, 4], True)])
        self.assertEqual(b[0]["files"], ["x/A.kt", "y.kt"])

    def test_version_files_are_hot(self):
        b = ymm.batch([sel(1), sel(2)], {1: ["app/build.gradle.kts"], 2: ["desktop/ui/package.json"]})
        self.assertEqual([(x["issues"], x["hot"]) for x in b], [([1, 2], True)])

    def test_transitive_overlap(self):
        b = ymm.batch([sel(1), sel(2), sel(3)], {1: ["a"], 2: ["a", "b"], 3: ["b"]})
        self.assertEqual([x["issues"] for x in b], [[1, 2, 3]])

    def test_order_follows_priority(self):
        selected = [sel(20, "high"), sel(50, "high"), sel(10, "medium"), sel(5, None)]
        b = ymm.batch(selected, {5: ["s"], 10: ["t"], 20: ["u", "s"], 50: ["v"]})
        self.assertEqual([x["issues"] for x in b], [[20, 5], [50], [10]])

    def test_issue_without_touches_is_its_own_batch(self):
        b = ymm.batch([sel(1), sel(2)], {1: ["a"]})
        self.assertEqual([x["issues"] for x in b], [[1], [2]])


class TestState(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_first_write_must_be_claimed(self):
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "functional-1", "fixing")
        st = ymm.write_state(self.home, "r1", 39, "functional-1", "claimed", branch="fix/windows-x-39")
        self.assertEqual((st["owner"], st["status"], st["branch"]), ("functional-1", "claimed", "fix/windows-x-39"))
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "code-2", "claimed")

    def test_owner_and_transition_enforced(self):
        ymm.write_state(self.home, "r1", 39, "functional-1", "claimed")
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "code-2", "fixing")
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "functional-1", "pr-opened")
        ymm.write_state(self.home, "r1", 39, "functional-1", "fixing")
        ymm.write_state(self.home, "r1", 39, "functional-1", "tested")
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "code-2", "qa-queued")
        st = ymm.write_state(self.home, "r1", 39, "conductor", "qa-queued")
        self.assertEqual((st["owner"], st["status"]), ("functional-1", "qa-queued"))
        ymm.write_state(self.home, "r1", 39, "conductor", "qa-passed")
        self.assertEqual(ymm.write_state(self.home, "r1", 39, "conductor", "pr-opened", pr=60)["pr"], 60)
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 39, "conductor", "fixing")

    def test_conductor_cannot_fix(self):
        ymm.write_state(self.home, "r1", 40, "code-1", "claimed")
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 40, "conductor", "fixing")

    def test_fields_merge(self):
        ymm.write_state(self.home, "r1", 39, "a", "claimed", branch="b1")
        st = ymm.write_state(self.home, "r1", 39, "a", "fixing", changed=["x.kt"])
        self.assertEqual((st["branch"], st["changed"]), ("b1", ["x.kt"]))
        self.assertIn("updated", st)

    def test_read_run_lists_all(self):
        ymm.write_state(self.home, "r1", 40, "a", "claimed")
        ymm.write_state(self.home, "r1", 39, "b", "claimed")
        ymm.write_state(self.home, "r2", 41, "c", "claimed")
        self.assertEqual([s["issue"] for s in ymm.read_run(self.home, "r1")], [39, 40])
        self.assertEqual(ymm.read_run(self.home, "none"), [])


class TestResource(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_second_acquire_false(self):
        self.assertTrue(ymm.acquire_resource(self.home, "android-emulator", "conductor"))
        self.assertFalse(ymm.acquire_resource(self.home, "android-emulator", "other"))
        ymm.release_resource(self.home, "android-emulator", "conductor")
        self.assertTrue(ymm.acquire_resource(self.home, "android-emulator", "other"))

    def test_release_by_other_rejected(self):
        ymm.acquire_resource(self.home, "windows-desktop", "conductor")
        with self.assertRaises(ymm.LockMismatch):
            ymm.release_resource(self.home, "windows-desktop", "intruder")

    def test_bad_resource_name_rejected(self):
        with self.assertRaises(ValueError):
            ymm.acquire_resource(self.home, "../escape", "conductor")


class TestReviewFixes(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_specialist_precedence(self):
        r = ymm.select([
            issue(1, "bug", "bug: code", "bug: security", "platform: android"),
            issue(2, "bug", "bug: ux", "bug: code", "platform: android"),
            issue(3, "bug", "bug: functional", "bug: os-compat", "platform: android"),
        ], [])
        got = {s["number"]: s["specialist"] for s in r["selected"]}
        self.assertEqual(got, {1: "security", 2: "ux", 3: "os-compat"})

    def test_closing_references_and_repo_qualified(self):
        issues = [issue(n, "bug", "bug: code", "platform: android") for n in (4, 5, 6)]
        prs = [pr(60, "fixes manig235/ETLAssistant#4"),
               dict(pr(61, "본문에 흔적 없음"), closingIssuesReferences=[{"number": 5}])]
        r = ymm.select(issues, prs)
        self.assertEqual(reasons(r), {4: "열린 PR #60", 5: "열린 PR #61"})

    def test_batch_level_specialist_and_verification(self):
        selected = ymm.select([
            issue(1, "bug", "bug: code", "priority: high", "platform: windows"),
            issue(2, "bug", "bug: ux", "priority: low", "platform: android"),
        ], [])["selected"]
        b = ymm.batch(selected, {1: ["a"], 2: ["a"]})
        self.assertEqual(len(b), 1)
        self.assertEqual(b[0]["specialist"], "ux")
        self.assertEqual(b[0]["specialists"], ["code", "ux"])
        self.assertEqual(b[0]["verification"], {"android": ["ci", "qa"], "windows": ["unit", "qa"]})

    def test_claim_first_active_comment_wins(self):
        c = lambda body, at: {"body": body, "createdAt": at}
        old_done = [c("유지보수 실행 ym-1이 맡았어요 (브랜치 x)", "2026-12-01T00:00:00Z"),
                    c("유지보수 실행 ym-1 종료: PR #9", "2026-12-01T01:00:00Z")]
        mine = c("유지보수 실행 ym-3이 맡았어요 (브랜치 y)", "2026-12-04T00:00:05Z")
        other_before = c("유지보수 실행 ym-2가 맡았어요 (브랜치 z)", "2026-12-04T00:00:01Z")
        other_after = c("유지보수 실행 ym-2가 맡았어요 (브랜치 z)", "2026-12-04T00:00:09Z")
        self.assertTrue(ymm.claim_won(old_done + [mine], "ym-3"))
        self.assertFalse(ymm.claim_won(old_done + [other_before, mine], "ym-3"))
        self.assertTrue(ymm.claim_won(old_done + [mine, other_after], "ym-3"))
        self.assertFalse(ymm.claim_won(old_done, "ym-3"), "내 댓글이 없으면 이긴 게 아니다")

    def _to_pr_opened(self, verification):
        ymm.write_state(self.home, "r1", 7, "ux-1", "claimed", verification=verification)
        for s in ("fixing", "tested"):
            ymm.write_state(self.home, "r1", 7, "ux-1", s)
        for s in ("qa-queued", "qa-passed", "pr-opened"):
            ymm.write_state(self.home, "r1", 7, "conductor", s)

    def test_ready_requires_all_verification(self):
        self._to_pr_opened({"android": ["ci", "qa"], "windows": ["unit", "qa"]})
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 7, "conductor", "pr-ready",
                            results={"windows": {"unit": "pass", "qa": "pass"}, "android": {"ci": "pass"}})
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 7, "conductor", "pr-ready",
                            results={"windows": {"unit": "pass", "qa": "pass"},
                                     "android": {"ci": "n/a", "qa": "pass"}})
        st = ymm.write_state(self.home, "r1", 7, "conductor", "pr-ready",
                             results={"windows": {"unit": "pass", "qa": "n/a"},
                                      "android": {"ci": "pass", "qa": "pass"}})
        self.assertEqual(st["status"], "pr-ready")

    def test_ci_failure_returns_to_specialist(self):
        self._to_pr_opened({"ios": ["ci"]})
        ymm.write_state(self.home, "r1", 7, "conductor", "ci-failed")
        ymm.write_state(self.home, "r1", 7, "ux-1", "fixing")

    def test_qa_queued_can_abandon(self):
        ymm.write_state(self.home, "r1", 8, "a", "claimed")
        for s in ("fixing", "tested"):
            ymm.write_state(self.home, "r1", 8, "a", s)
        ymm.write_state(self.home, "r1", 8, "conductor", "qa-queued")
        self.assertEqual(ymm.write_state(self.home, "r1", 8, "conductor", "abandoned")["status"], "abandoned")

    def test_replace_retries_when_target_open(self):
        import threading
        target = self.home / "x.json"
        target.write_text("{}", encoding="utf-8")
        handle = open(target, encoding="utf-8")
        threading.Timer(0.3, handle.close).start()
        ymm._write_json(target, {"a": 1})
        self.assertEqual(ymm._read_json(target), {"a": 1})
        self.assertEqual(list(self.home.glob("*.tmp*")), [])

    def test_replace_gives_up_cleanly(self):
        target = self.home / "y.json"
        target.write_text("{}", encoding="utf-8")
        with open(target, encoding="utf-8"):
            if os.name != "nt":
                self.skipTest("열린 파일 교체가 막히는 것은 Windows 동작")
            with self.assertRaises(ymm.StateError):
                ymm._write_json(target, {"a": 1}, retry_seconds=0.3)
        self.assertEqual(list(self.home.glob("*.tmp*")), [])


class TestPocFixes(unittest.TestCase):
    """첫 시험 실행(ym-20261204-182914, #17 → PR #55)에서 드러난 빈틈."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_refs_pr_counts_as_linked(self):
        # 완료 기준을 못 채운 draft PR은 Refs #N으로 건다. 다음 실행이 그 이슈를 다시 고르면 안 된다.
        issues = [issue(n, "bug", "bug: code", "platform: windows") for n in (17, 18, 19)]
        prs = [pr(55, "Refs #17"), pr(56, "references manig235/ETLAssistant#18"), pr(57, "preferences #19 아님")]
        r = ymm.select(issues, prs)
        self.assertEqual(reasons(r), {17: "열린 PR #55", 18: "열린 PR #56"})
        self.assertEqual([s["number"] for s in r["selected"]], [19])

    def test_batch_reports_open_pr_overlap(self):
        selected = ymm.select([issue(17, "bug", "bug: code", "platform: windows")], [])["selected"]
        prs = [{"number": 51, "files": [{"path": "desktop/ui/electron/main.cjs"}, {"path": "x.cjs"}]},
               {"number": 53, "files": [{"path": "desktop/AppController.kt"}]},
               {"number": 36, "files": [{"path": "desktop/Office.kt"}]}]
        b = ymm.batch(selected, {17: ["desktop/ui/electron/main.cjs", "./desktop/AppController.kt"]}, prs)
        self.assertEqual(b[0]["open_pr_overlap"],
                         [{"pr": 51, "files": ["desktop/ui/electron/main.cjs"]},
                          {"pr": 53, "files": ["desktop/AppController.kt"]}])
        self.assertEqual(ymm.batch(selected, {17: ["a"]}, prs)[0]["open_pr_overlap"], [])
        self.assertNotIn("open_pr_overlap", ymm.batch(selected, {17: ["a"]})[0], "PR 목록을 안 주면 칸이 없다")

    def _to_qa_queued(self, verification):
        ymm.write_state(self.home, "r1", 17, "code-1", "claimed", verification=verification)
        for s in ("fixing", "tested"):
            ymm.write_state(self.home, "r1", 17, "code-1", s)
        ymm.write_state(self.home, "r1", 17, "conductor", "qa-queued")

    def test_partial_qa_goes_to_pr_but_not_ready(self):
        self._to_qa_queued({"windows": ["unit", "qa"]})
        ymm.write_state(self.home, "r1", 17, "conductor", "qa-partial",
                        results={"windows": {"unit": "pass", "qa": "partial"}})
        ymm.write_state(self.home, "r1", 17, "conductor", "pr-opened")
        with self.assertRaises(ymm.StateError) as cm:
            ymm.write_state(self.home, "r1", 17, "conductor", "pr-ready")
        self.assertIn("windows.qa=partial", str(cm.exception))

    def test_unknown_result_value_rejected(self):
        self._to_qa_queued({"windows": ["unit", "qa"]})
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 17, "conductor", "qa-passed",
                            results={"windows": {"unit": "ok", "qa": "pass"}})
        with self.assertRaises(ymm.StateError):
            ymm.write_state(self.home, "r1", 17, "conductor", "qa-passed", results={"windows": "pass"})

    def test_note_without_status_change(self):
        self._to_qa_queued({"windows": ["unit", "qa"]})
        st = ymm.write_state(self.home, "r1", 17, "conductor", None, ci="pass")
        self.assertEqual(st["status"], "qa-queued")
        self.assertEqual(st["ci"], "pass")
        self.assertEqual(st["history"][-1]["note"], ["ci"])
        with self.assertRaises(ymm.StateError, msg="다른 전문 에이전트는 남의 이슈에 덧붙일 수 없다"):
            ymm.write_state(self.home, "r1", 17, "ux-2", None, x=1)
        with self.assertRaises(ymm.StateError, msg="처음 기록은 덧붙이기로 할 수 없다"):
            ymm.write_state(self.home, "r1", 99, "conductor", None, x=1)
        with self.assertRaises(ymm.StateError, msg="덧붙일 것이 없으면 거절"):
            ymm.write_state(self.home, "r1", 17, "conductor", None)

    def test_draft_left_for_humans_is_handed_off(self):
        self._to_qa_queued({"windows": ["unit", "qa"]})
        ymm.write_state(self.home, "r1", 17, "conductor", "qa-skipped")
        ymm.write_state(self.home, "r1", 17, "conductor", "pr-opened")
        st = ymm.write_state(self.home, "r1", 17, "conductor", "handed-off", reason="4시간 측정 남음")
        self.assertEqual(st["status"], "handed-off")
        with self.assertRaises(ymm.StateError, msg="handed-off는 끝 상태"):
            ymm.write_state(self.home, "r1", 17, "conductor", "fixing")
        with self.assertRaises(ymm.StateError, msg="PR 없이 넘길 수는 없다"):
            ymm.write_state(self.home, "r1", 18, "a", "claimed")
            ymm.write_state(self.home, "r1", 18, "conductor", "handed-off")


class TestTriageSkips(unittest.TestCase):
    def test_triage_skips_excluded(self):
        # ym-triage의 maintain-skips 결과({번호: 이유})에 있는 이슈는 고르지 않는다.
        issues = [issue(n, "bug", "bug: code", "platform: windows") for n in (1, 2)]
        r = ymm.select(issues, [], skips={"2": "점검: 해결됨"})
        self.assertEqual([s["number"] for s in r["selected"]], [1])
        self.assertEqual(reasons(r), {2: "점검: 해결됨"})
        self.assertEqual([s["number"] for s in ymm.select(issues, [])["selected"]], [1, 2])


class TestCli(unittest.TestCase):
    def test_korean_messages_are_utf8(self):
        import subprocess
        with tempfile.TemporaryDirectory() as home:
            env = dict(os.environ, YMM_HOME=home)
            env.pop("PYTHONIOENCODING", None)
            env.pop("PYTHONUTF8", None)
            script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ymm.py")
            run = lambda *a: subprocess.run([sys.executable, script, *a], env=env, capture_output=True)
            self.assertEqual(run("lock", "--run-id", "a", "--runtime", "claude").returncode, 0)
            second = run("lock", "--run-id", "b", "--runtime", "claude")
            self.assertEqual(second.returncode, 1)
            self.assertIn("실행 중인 유지보수가 있어요", second.stderr.decode("utf-8"))

    def test_lock_generates_run_id(self):
        import json
        import subprocess
        with tempfile.TemporaryDirectory() as home:
            env = dict(os.environ, YMM_HOME=home)
            script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ymm.py")
            out = subprocess.run([sys.executable, script, "lock", "--runtime", "codex"], env=env, capture_output=True)
            self.assertEqual(out.returncode, 0, out.stderr.decode("utf-8"))
            run_id = json.loads(out.stdout.decode("utf-8"))["run_id"]
            self.assertRegex(run_id, r"^ym-\d{8}-\d{6}$")

    def test_claim_check_says_when_my_comment_missing(self):
        import json
        import subprocess
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "c.json")
            with open(path, "w", encoding="utf-8") as f:
                json.dump({"comments": []}, f)
            script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ymm.py")
            out = subprocess.run([sys.executable, script, "claim-check", "--run-id", "ym-1", "--comments", path],
                                 capture_output=True)
            self.assertEqual(out.returncode, 1)
            self.assertIn("내 맡기 댓글을 찾지 못했어요", out.stderr.decode("utf-8"))

    def test_state_and_resource_commands(self):
        import json
        import subprocess
        with tempfile.TemporaryDirectory() as home:
            env = dict(os.environ, YMM_HOME=home)
            script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ymm.py")
            run = lambda *a: subprocess.run([sys.executable, script, *a], env=env, capture_output=True)
            ok = run("state", "set", "--run-id", "r1", "--issue", "39", "--owner", "functional-1",
                     "--status", "claimed", "--field", "branch=fix/windows-x-39", "--field", 'changed=["a.kt"]')
            self.assertEqual(ok.returncode, 0, ok.stderr.decode("utf-8"))
            bad = run("state", "set", "--run-id", "r1", "--issue", "39", "--owner", "code-2", "--status", "fixing")
            self.assertEqual(bad.returncode, 1)
            self.assertIn("functional-1", bad.stderr.decode("utf-8"))
            shown = json.loads(run("state", "show", "--run-id", "r1").stdout.decode("utf-8"))
            self.assertEqual((shown[0]["branch"], shown[0]["changed"]), ("fix/windows-x-39", ["a.kt"]))
            self.assertEqual(run("resource", "acquire", "--name", "android-emulator", "--holder", "c").returncode, 0)
            self.assertEqual(run("resource", "acquire", "--name", "android-emulator", "--holder", "d").returncode, 1)
            self.assertEqual(run("resource", "release", "--name", "android-emulator", "--holder", "c").returncode, 0)

    def test_concurrent_claims_only_one_wins(self):
        # 읽기와 쓰기 사이를 일부러 늘려, 잠금이 없으면 여러 에이전트가 같은 이슈를 맡게 되는 경합을 재현한다.
        import threading
        from unittest import mock
        real_read = ymm._read_json

        def slow_read(path):
            data = real_read(path)
            time.sleep(0.05)
            return data

        with tempfile.TemporaryDirectory() as home, mock.patch.object(ymm, "_read_json", slow_read), \
                mock.patch.object(ymm.Path, "exists", lambda p: (time.sleep(0.05), os.path.exists(p))[1]):
            start = threading.Barrier(8)
            wins, errors = [], []

            def claim(i):
                start.wait()
                try:
                    ymm.write_state(Path(home), "r1", 39, f"agent-{i}", "claimed")
                    wins.append(i)
                except ymm.StateError:
                    pass
                except Exception as e:  # 잠금이 없으면 임시 파일 충돌 같은 예외로도 드러난다
                    errors.append(repr(e))

            threads = [threading.Thread(target=claim, args=(i,)) for i in range(8)]
            for t in threads:
                t.start()
            for t in threads:
                t.join(timeout=60)
            self.assertEqual(errors, [])
            self.assertEqual(len(wins), 1, wins)


if __name__ == "__main__":
    unittest.main()

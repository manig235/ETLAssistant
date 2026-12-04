import os
import sys
import tempfile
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


if __name__ == "__main__":
    unittest.main()

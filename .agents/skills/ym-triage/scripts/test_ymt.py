import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ymt  # noqa: E402

DAY = 86400.0


def issue(number, body="", updated="2026-12-04T00:00:00Z", labels=()):
    return {"number": number, "title": f"t{number}", "body": body, "updatedAt": updated,
            "labels": [{"name": n} for n in labels]}


class TestCitedPaths(unittest.TestCase):
    def test_plain_paths_and_permalinks(self):
        body = ("근거 `desktop/ui/electron/main.cjs:315` 와 "
                "https://github.com/manig235/ETLAssistant/blob/6fbceb3/desktop/src/main/kotlin/a/Agenda.kt#L191 "
                "그리고 app/src/main/java/kr/x/RunService.kt L47, 문서 docs/privacy-policy.md")
        self.assertEqual(ymt.cited_paths(body), [
            "app/src/main/java/kr/x/RunService.kt",
            "desktop/src/main/kotlin/a/Agenda.kt",
            "desktop/ui/electron/main.cjs",
            "docs/privacy-policy.md",
        ])

    def test_korean_particle_right_after_path(self):
        body = "desktop/ui/electron/main.cjs의 315행, a/Agenda.kt에서, CLAUDE.md만"
        self.assertEqual(ymt.cited_paths(body), ["CLAUDE.md", "a/Agenda.kt", "desktop/ui/electron/main.cjs"])

    def test_ignores_urls_to_other_hosts_and_bare_names(self):
        body = "https://developer.android.com/guide/foo.md 와 그냥 main.cjs, CLAUDE.md"
        self.assertEqual(ymt.cited_paths(body), ["CLAUDE.md"])


class TestPlan(unittest.TestCase):
    HEAD = "h2"

    def changed(self, since):
        return {"h1": {"desktop/ui/electron/main.cjs"}, "h0": set()}[since]

    def test_new_issue_is_checked(self):
        r = ymt.plan([issue(1, "x/a.kt")], {}, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"], [{"number": 1, "reason": "처음 점검"}])

    def test_unchanged_files_skipped_changed_files_rechecked(self):
        state = {"1": {"sha": "h0", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"},
                 "2": {"sha": "h1", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"}}
        issues = [issue(1, "desktop/ui/electron/main.cjs"), issue(2, "desktop/ui/electron/main.cjs")]
        r = ymt.plan(issues, state, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"], [{"number": 2, "reason": "인용 파일이 바뀜: desktop/ui/electron/main.cjs"}])
        self.assertEqual(r["skip"], [{"number": 1, "verdict": "유효", "checked_sha": "h0"}])

    def test_claude_md_alone_does_not_trigger(self):
        # CLAUDE.md는 거의 모든 커밋이 고친다. 그것만 바뀌었으면 다시 점검하지 않는다.
        state = {"1": {"sha": "h1", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"}}
        changed = lambda since: {"CLAUDE.md"}
        r = ymt.plan([issue(1, "CLAUDE.md 와 a/b.kt")], state, self.HEAD, changed, now=10 * DAY)
        self.assertEqual(r["check"], [])
        changed = lambda since: {"CLAUDE.md", "a/b.kt"}
        r = ymt.plan([issue(1, "CLAUDE.md 와 a/b.kt")], state, self.HEAD, changed, now=10 * DAY)
        self.assertEqual(r["check"][0]["reason"], "인용 파일이 바뀜: a/b.kt")

    def test_only_noisy_citation_uses_week_rule(self):
        state = {"1": {"sha": "h1", "at": 1 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"}}
        r = ymt.plan([issue(1, "CLAUDE.md만 인용")], state, self.HEAD, lambda s: {"CLAUDE.md"}, now=10 * DAY)
        self.assertEqual(r["check"], [{"number": 1, "reason": "인용 파일 없음, 7일 지남"}])

    def test_edited_issue_rechecked(self):
        state = {"1": {"sha": "h0", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-01T00:00:00Z"}}
        r = ymt.plan([issue(1, "a/b.kt", updated="2026-12-05T00:00:00Z")], state, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"][0]["reason"], "이슈가 고쳐짐")

    def test_comment_only_update_not_rechecked(self):
        # 댓글(점검 결과 댓글 포함)만 달려도 updatedAt은 바뀐다. 본문이 같으면 다시 보지 않는다.
        body = "a/b.kt"
        state = {"1": {"sha": "h0", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-01T00:00:00Z",
                       "body_sha": ymt.body_sha(body)}}
        r = ymt.plan([issue(1, body, updated="2026-12-07T00:00:00Z")], state, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"], [])
        r = ymt.plan([issue(1, body + " 더", updated="2026-12-07T00:00:00Z")], state, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"][0]["reason"], "이슈 본문이 고쳐짐")

    def test_no_cited_paths_rechecked_after_a_week(self):
        state = {"1": {"sha": "h0", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"},
                 "2": {"sha": "h0", "at": 1 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"}}
        r = ymt.plan([issue(1, "본문만"), issue(2, "본문만")], state, self.HEAD, self.changed, now=10 * DAY)
        self.assertEqual(r["check"], [{"number": 2, "reason": "인용 파일 없음, 7일 지남"}])

    def test_all_flag_and_unknown_sha(self):
        state = {"1": {"sha": "gone", "at": 9 * DAY, "verdict": "유효", "issue_updated": "2026-12-04T00:00:00Z"}}

        def changed(since):
            raise ymt.GitError("unknown")
        r = ymt.plan([issue(1, "a/b.kt")], state, self.HEAD, changed, now=10 * DAY)
        self.assertEqual(r["check"][0]["reason"], "지난 점검 커밋을 찾지 못함")
        r = ymt.plan([issue(1, "a/b.kt")], state, self.HEAD, self.changed, now=10 * DAY, everything=True)
        self.assertEqual(r["check"][0]["reason"], "--all")


class TestRecord(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_record_and_reject_unknown_verdict(self):
        ymt.record(self.home, 17, "부분 해결", "abc", "2026-12-04T00:00:00Z", ["a.kt:1"], now=5.0)
        st = ymt.load_state(self.home)
        self.assertEqual(st["17"]["verdict"], "부분 해결")
        self.assertEqual(st["17"]["evidence"], ["a.kt:1"])
        with self.assertRaises(ValueError):
            ymt.record(self.home, 17, "아마 유효", "abc", "x", [], now=6.0)

    def test_record_from_issue_list_keeps_body_hash(self):
        issues = self.home / "I.json"
        issues.write_text('[{"number": 7, "body": "본문", "updatedAt": "2026-12-08T00:00:00Z"}]', encoding="utf-8")
        rec = ymt.record(self.home, 7, "유효", "abc", None, [], now=1.0, issues_file=issues)
        self.assertEqual(rec["body_sha"], ymt.body_sha("본문"))
        self.assertEqual(rec["issue_updated"], "2026-12-08T00:00:00Z")
        with self.assertRaises(ValueError):
            ymt.record(self.home, 8, "유효", "abc", None, [], now=1.0, issues_file=issues)

    def test_skip_verdicts_for_maintain(self):
        for n, v in ((1, "유효"), (2, "해결됨"), (3, "판단 불가"), (4, "무효/의도된 동작"), (5, "부분 해결")):
            ymt.record(self.home, n, v, "abc", "x", [], now=1.0)
        self.assertEqual(ymt.maintain_skips(ymt.load_state(self.home)),
                         {"2": "점검: 해결됨", "3": "점검: 판단 불가", "4": "점검: 무효/의도된 동작"})


class TestCli(unittest.TestCase):
    def test_record_cli_utf8(self):
        with tempfile.TemporaryDirectory() as home:
            env = dict(os.environ, YMT_HOME=home, PYTHONIOENCODING="cp949")
            script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ymt.py")
            p = subprocess.run([sys.executable, script, "record", "--issue", "3", "--verdict", "아마",
                                "--sha", "a", "--issue-updated", "x"], env=env, capture_output=True)
            self.assertEqual(p.returncode, 1)
            self.assertIn("모르는 판정", p.stderr.decode("utf-8"))
            p = subprocess.run([sys.executable, script, "record", "--issue", "3", "--verdict", "유효",
                                "--sha", "a", "--issue-updated", "x", "--evidence", "a.kt:1"], env=env, capture_output=True)
            self.assertEqual(p.returncode, 0, p.stderr.decode("utf-8"))
            p = subprocess.run([sys.executable, script, "show"], env=env, capture_output=True)
            self.assertEqual(json.loads(p.stdout.decode("utf-8"))["3"]["verdict"], "유효")


if __name__ == "__main__":
    unittest.main()

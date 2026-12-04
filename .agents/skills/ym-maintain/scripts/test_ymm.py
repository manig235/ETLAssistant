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

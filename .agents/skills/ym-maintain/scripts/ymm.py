"""ym-maintain 도우미: 실행 잠금, 이슈 선별, 묶음, 상태 기록, 자원 잠금.

경합이 생길 수 있는 결정을 여기서만 내린다. 표준 라이브러리만 쓴다.
모든 명령은 stdout에 JSON 하나를 쓰고, 실패하면 종료 코드 1과 stderr 한국어 한 줄.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

STALE_SECONDS = 12 * 3600


class RunLocked(Exception):
    def __init__(self, info: dict, stale: bool):
        super().__init__(info.get("run_id", "?"))
        self.info = info
        self.stale = stale


class LockMismatch(Exception):
    pass


def common_dir(cwd: str | None = None) -> Path:
    env = os.environ.get("YMM_HOME")
    if env:
        home = Path(env)
    else:
        out = subprocess.run(
            ["git", "rev-parse", "--path-format=absolute", "--git-common-dir"],
            cwd=cwd, check=True, capture_output=True, text=True,
        ).stdout.strip()
        home = Path(out) / "ym-maintain"
    home.mkdir(parents=True, exist_ok=True)
    return home


def _write_json(path: Path, data: dict) -> None:
    tmp = path.with_name(path.name + f".tmp{os.getpid()}")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, path)


def _read_json(path: Path) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def acquire_run_lock(home: Path, run_id: str, runtime: str, now: float) -> dict:
    lock = home / "run.lock"
    try:
        os.mkdir(lock)
    except FileExistsError:
        info = _read_json(lock / "info.json")
        started = float(info.get("started", 0))
        raise RunLocked(info, now - started > STALE_SECONDS)
    info = {"run_id": run_id, "runtime": runtime, "started": now, "pid": os.getpid()}
    _write_json(lock / "info.json", info)
    return {"ok": True, "run_id": run_id}


def release_run_lock(home: Path, run_id: str) -> None:
    lock = home / "run.lock"
    if not lock.exists():
        return
    info = _read_json(lock / "info.json")
    if info.get("run_id") != run_id:
        raise LockMismatch(f"다른 실행의 잠금이에요(run {info.get('run_id')})")
    shutil.rmtree(lock)


# ---- 이슈 선별 --------------------------------------------------------------

PRIORITY_RANK = {"high": 0, "medium": 1, "low": 2, None: 3}
SPECIALISTS = {
    "bug: functional": "functional",
    "bug: ux": "ux",
    "bug: code": "code",
    "bug: os-compat": "os-compat",
    "bug: security": "security",
}
# 플랫폼별 필요한 검증. shared(app/src/main/java 공용 코드)는 Android와 Windows 백엔드가 함께 컴파일한다.
VERIFICATION = {
    "android": ["ci", "qa"],
    "windows": ["unit", "qa"],
    "ios": ["ci"],
    "repo": ["ci"],
}
PLATFORM_EXPAND = {"shared": ["android", "windows"]}
LINKED_PR = re.compile(r"(?i)\b(?:fix(?:es|ed)?|close[sd]?|resolve[sd]?)\s+#(\d+)\b")


def _labels(issue: dict) -> set[str]:
    return {lab["name"] if isinstance(lab, dict) else str(lab) for lab in issue.get("labels") or []}


def _linked_prs(prs: list[dict]) -> dict[int, int]:
    linked: dict[int, int] = {}
    for p in sorted(prs, key=lambda p: p["number"]):
        for m in LINKED_PR.finditer(p.get("body") or ""):
            linked.setdefault(int(m.group(1)), p["number"])
    return linked


def select(issues: list[dict], prs: list[dict]) -> dict:
    linked = _linked_prs(prs)
    selected, skipped, triage = [], [], []
    for issue in issues:
        n = issue["number"]
        labels = _labels(issue)
        priority = next((p for p in ("high", "medium", "low") if f"priority: {p}" in labels), None)
        platforms = sorted(lab.split(": ", 1)[1] for lab in labels if lab.startswith("platform: "))

        if "bug" not in labels and "documentation" not in labels:
            reason = "enhancement" if "enhancement" in labels else "종류 라벨 없음"
            skipped.append({"number": n, "reason": reason})
            continue
        reason = None
        if "needs: device-check" in labels:
            reason = "needs: device-check"
        elif "status: in-progress" in labels:
            reason = "status: in-progress"
        elif issue.get("assignees"):
            reason = "담당자 있음"
        elif n in linked:
            reason = f"열린 PR #{linked[n]}"
        if reason:
            skipped.append({"number": n, "reason": reason})
            continue

        if "bug" in labels:
            types = [SPECIALISTS[lab] for lab in sorted(labels) if lab in SPECIALISTS]
            if not types:
                triage.append({"number": n, "reason": "bug 유형 라벨 없음"})
                continue
            specialist = types[0]
        else:
            specialist = "docs"
        if not platforms:
            triage.append({"number": n, "reason": "platform 라벨 없음"})
            continue

        targets = sorted({t for p in platforms for t in PLATFORM_EXPAND.get(p, [p])})
        verification = {t: ([] if specialist == "docs" else list(VERIFICATION.get(t, ["ci"]))) for t in targets}
        selected.append({"number": n, "title": issue.get("title", ""), "priority": priority,
                         "specialist": specialist, "platforms": platforms, "verification": verification})

    selected.sort(key=lambda s: (PRIORITY_RANK[s["priority"]], s["number"]))
    return {"selected": selected, "skipped": skipped, "needs_triage": triage}


# ---- 묶음 -------------------------------------------------------------------

# 전문 에이전트가 고치지 않는 공용 문서·버전 파일. 건드리는 이슈는 모두 한 묶음(직렬)으로 모은다.
HOT_FILES = {"CLAUDE.md", "docs/release.md", "app/build.gradle.kts", "desktop/ui/package.json"}
HOT = "<hot>"


def _norm(path: str) -> str:
    path = path.replace("\\", "/").strip()
    return path[2:] if path.startswith("./") else path


def batch(selected: list[dict], touches: dict[int, list[str]]) -> list[dict]:
    order = [s["number"] for s in selected]
    files = {n: sorted({_norm(f) for f in touches.get(n, touches.get(str(n), []))}) for n in order}
    parent = {n: n for n in order}

    def find(n: int) -> int:
        while parent[n] != n:
            parent[n] = parent[parent[n]]
            n = parent[n]
        return n

    owner: dict[str, int] = {}
    for n in order:
        keys = list(files[n]) + ([HOT] if HOT_FILES & set(files[n]) else [])
        for key in keys:
            if key in owner:
                parent[find(n)] = find(owner[key])
            else:
                owner[key] = n

    groups: dict[int, list[int]] = {}
    for n in order:
        groups.setdefault(find(n), []).append(n)
    result = []
    for i, members in enumerate(sorted(groups.values(), key=lambda m: order.index(m[0])), 1):
        touched = sorted({f for n in members for f in files[n]})
        result.append({"batch": i, "issues": members, "files": touched, "hot": bool(HOT_FILES & set(touched))})
    return result


# ---- CLI -------------------------------------------------------------------

def _out(data) -> None:
    sys.stdout.write(json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def _load(path: str):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def _fail(message: str) -> int:
    sys.stderr.write(message + "\n")
    return 1


def main(argv: list[str] | None = None) -> int:
    # Windows 콘솔 기본(cp949 등)이면 한국어가 깨진다. 에이전트가 읽으므로 항상 UTF-8로 쓴다.
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(prog="ymm")
    sub = p.add_subparsers(dest="cmd", required=True)
    lk = sub.add_parser("lock")
    lk.add_argument("--run-id", required=True)
    lk.add_argument("--runtime", required=True, choices=["claude", "codex"])
    ul = sub.add_parser("unlock")
    ul.add_argument("--run-id", required=True)
    se = sub.add_parser("select")
    se.add_argument("--issues", required=True)
    se.add_argument("--prs", required=True)
    ba = sub.add_parser("batch")
    ba.add_argument("--selected", required=True, help="select 결과 JSON(전체 또는 selected 목록)")
    ba.add_argument("--touches", required=True, help='{"39": ["경로", …]} 모양 JSON')
    a = p.parse_args(argv)
    if a.cmd == "select":
        _out(select(_load(a.issues), _load(a.prs)))
        return 0
    if a.cmd == "batch":
        chosen = _load(a.selected)
        if isinstance(chosen, dict):
            chosen = chosen["selected"]
        touches = {int(k): v for k, v in _load(a.touches).items()}
        _out(batch(chosen, touches))
        return 0
    home = common_dir()
    try:
        if a.cmd == "lock":
            _out(acquire_run_lock(home, a.run_id, a.runtime, time.time()))
        elif a.cmd == "unlock":
            release_run_lock(home, a.run_id)
            _out({"ok": True})
    except RunLocked as e:
        rid = e.info.get("run_id", "?")
        if e.stale:
            hours = int((time.time() - float(e.info.get("started", 0))) // 3600)
            return _fail(f"오래된 잠금이에요(run {rid}, {hours}시간 전). 지워도 되는지 확인하세요: {home / 'run.lock'}")
        return _fail(f"실행 중인 유지보수가 있어요(run {rid})")
    except LockMismatch as e:
        return _fail(str(e))
    return 0


if __name__ == "__main__":
    sys.exit(main())

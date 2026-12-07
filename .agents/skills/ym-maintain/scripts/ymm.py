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
import threading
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


class StateError(Exception):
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


def _write_json(path: Path, data: dict, retry_seconds: float = 5.0) -> None:
    # Windows는 다른 프로세스가 대상 파일을 열어 두면 os.replace가 PermissionError를 낸다. 잠깐 다시 시도한다.
    tmp = path.with_name(path.name + f".tmp{os.getpid()}-{threading.get_ident()}")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    deadline = time.monotonic() + retry_seconds
    while True:
        try:
            os.replace(tmp, path)
            return
        except PermissionError:
            if time.monotonic() > deadline:
                tmp.unlink(missing_ok=True)
                raise StateError(f"다른 프로그램이 파일을 쓰고 있어 저장하지 못했어요: {path}")
            time.sleep(0.05)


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
# 유형 라벨이 둘 이상이면 앞의 것이 맡는다. 보안 규칙(비공개 판단)과 UX 규칙(QA 필수)이 빠지지 않게.
SPECIALIST_ORDER = ["security", "ux", "os-compat", "functional", "code", "docs"]
# Refs #N: 완료 기준을 다 못 채운 draft PR. 이슈를 닫지 않지만 다음 실행이 다시 고르면 안 된다.
LINKED_PR = re.compile(r"(?i)\b(?:fix(?:es|ed)?|close[sd]?|resolve[sd]?|refs?|references)\s+(?:[\w.-]+/[\w.-]+)?#(\d+)\b")


def _labels(issue: dict) -> set[str]:
    return {lab["name"] if isinstance(lab, dict) else str(lab) for lab in issue.get("labels") or []}


def _linked_prs(prs: list[dict]) -> dict[int, int]:
    linked: dict[int, int] = {}
    for p in sorted(prs, key=lambda p: p["number"]):
        numbers = [int(m.group(1)) for m in LINKED_PR.finditer(p.get("body") or "")]
        # GitHub 화면에서 손으로 연결한 PR은 본문에 흔적이 없다. gh의 closingIssuesReferences로 함께 본다.
        numbers += [int(ref["number"]) for ref in p.get("closingIssuesReferences") or [] if "number" in ref]
        for n in numbers:
            linked.setdefault(n, p["number"])
    return linked


def select(issues: list[dict], prs: list[dict], skips: dict | None = None) -> dict:
    """skips: ym-triage `maintain-skips` 결과({번호: 이유}). 이미 해결됐거나 기기 없이는 못 고치는 이슈."""
    linked = _linked_prs(prs)
    skips = {int(k): v for k, v in (skips or {}).items()}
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
        elif n in skips:
            reason = skips[n]
        if reason:
            skipped.append({"number": n, "reason": reason})
            continue

        if "bug" in labels:
            types = {SPECIALISTS[lab] for lab in labels if lab in SPECIALISTS}
            if not types:
                triage.append({"number": n, "reason": "bug 유형 라벨 없음"})
                continue
            specialist = min(types, key=SPECIALIST_ORDER.index)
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


def _pr_files(p: dict) -> set[str]:
    return {_norm(f["path"] if isinstance(f, dict) else str(f)) for f in p.get("files") or []}


def batch(selected: list[dict], touches: dict[int, list[str]], open_prs: list[dict] | None = None) -> list[dict]:
    order = [s["number"] for s in selected]
    by = {s["number"]: s for s in selected if "specialist" in s}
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
        entry = {"batch": i, "issues": members, "files": touched, "hot": bool(HOT_FILES & set(touched))}
        info = [by[n] for n in members if n in by]
        if info:
            # 묶음 하나 = 브랜치·PR 하나. 담당은 SPECIALIST_ORDER가 앞인 유형, 검증은 모든 이슈의 합.
            kinds = sorted({x["specialist"] for x in info if x.get("specialist")}, key=SPECIALIST_ORDER.index)
            verification: dict[str, list[str]] = {}
            for x in info:
                for platform, checks in (x.get("verification") or {}).items():
                    merged = verification.setdefault(platform, [])
                    merged.extend(c for c in checks if c not in merged)
            entry.update(specialist=kinds[0] if kinds else None, specialists=sorted(kinds),
                         verification=dict(sorted(verification.items())))
        if open_prs is not None:
            # 다른 열린 PR과 같은 파일을 고치면 먼저 머지되는 쪽에 따라 충돌한다. 막지 않고 계획표·지시에 알린다.
            mine = set(touched)
            entry["open_pr_overlap"] = [{"pr": p["number"], "files": sorted(mine & _pr_files(p))}
                                        for p in sorted(open_prs, key=lambda p: p["number"]) if mine & _pr_files(p)]
        result.append(entry)
    return result


# ---- 맡기 확인 --------------------------------------------------------------

CLAIM_RE = re.compile(r"유지보수 실행 (ym-[\w-]+)(?:이|가) 맡았어요")
RELEASE_RE = re.compile(r"유지보수 실행 (ym-[\w-]+) (?:종료|물러남)")


def claim_won(comments: list[dict], run_id: str) -> bool:
    """이슈 댓글을 보고, 아직 끝나지 않은 맡기 댓글 중 가장 먼저 단 것이 내 실행인지 본다."""
    released = {m.group(1) for c in comments for m in RELEASE_RE.finditer(c.get("body") or "")}
    claims = sorted((c.get("createdAt", ""), m.group(1)) for c in comments
                    for m in CLAIM_RE.finditer(c.get("body") or "") if m.group(1) not in released)
    return bool(claims) and claims[0][1] == run_id


# ---- 상태 기록 --------------------------------------------------------------

TRANSITIONS = {
    "claimed": {"fixing", "abandoned"},
    "fixing": {"tested", "test-failed", "abandoned"},
    "tested": {"qa-queued", "qa-n/a", "abandoned"},
    "test-failed": {"fixing", "abandoned"},
    "qa-queued": {"qa-passed", "qa-partial", "qa-skipped", "qa-failed", "abandoned"},
    "qa-failed": {"fixing", "abandoned"},
    "qa-passed": {"pr-opened", "abandoned"},
    "qa-partial": {"pr-opened", "abandoned"},  # 일부만 확인(예: 메모리는 쟀지만 화면은 못 봄). ready 불가.
    "qa-skipped": {"pr-opened", "abandoned"},
    "qa-n/a": {"pr-opened", "abandoned"},
    # PR은 항상 draft로 만든다. CI·QA가 모두 통과해야 pr-ready(gh pr ready).
    "pr-opened": {"pr-ready", "ci-failed", "handed-off", "abandoned"},
    "ci-failed": {"fixing", "handed-off", "abandoned"},
    "pr-ready": set(),
    # 실행을 끝낼 때 draft로 남긴 PR(검증이 남음). 사람이 이어받는다.
    "handed-off": set(),
    "abandoned": set(),
}
STATUSES = set(TRANSITIONS)
CONDUCTOR = "conductor"
# 지휘자는 남의 이슈라도 QA 판정·PR·CI 판정·포기만 쓴다. 수정(fixing 등)은 맡은 전문 에이전트만.
# owner는 스스로 밝히는 값이라 강제가 아니라 협조 규약이다.
CONDUCTOR_STATUSES = {"qa-queued", "qa-passed", "qa-partial", "qa-skipped", "qa-n/a", "qa-failed",
                      "pr-opened", "pr-ready", "ci-failed", "handed-off", "abandoned"}
RESULT_VALUES = {"pass", "fail", "partial", "skipped", "n/a"}


def _check_results(results) -> None:
    if results is None:
        return
    if not isinstance(results, dict) or not all(isinstance(v, dict) for v in results.values()):
        raise StateError('results는 {"플랫폼": {"검증": "값"}} 모양이어야 해요')
    bad = [f"{p}.{c}={v}" for p, checks in results.items() for c, v in checks.items() if v not in RESULT_VALUES]
    if bad:
        raise StateError(f"모르는 검증 결과예요: {', '.join(bad)} (쓸 수 있는 값: {', '.join(sorted(RESULT_VALUES))})")


def _ready_problems(state: dict) -> list[str]:
    verification = state.get("verification")
    if not isinstance(verification, dict) or not verification:
        return ["verification 칸이 없어요(claimed 때 select 결과의 verification을 넣으세요)"]
    results = state.get("results") or {}
    problems = []
    for platform, checks in verification.items():
        for check in checks:
            got = (results.get(platform) or {}).get(check)
            ok = {"pass", "n/a"} if check == "qa" else {"pass"}
            if got not in ok:
                problems.append(f"{platform}.{check}={got or '없음'}")
    return problems
SAFE_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")


def _safe(name: str, what: str) -> str:
    if not SAFE_NAME.match(name) or ".." in name:
        raise ValueError(f"{what} 이름이 올바르지 않아요: {name!r}")
    return name


class _DirLock:
    """mkdir 기반 짧은 잠금. 같은 상태 파일을 동시에 읽고 고쳐 쓰는 것을 막는다."""

    def __init__(self, path: Path, timeout: float = 10.0):
        self.path, self.timeout = path, timeout

    def __enter__(self):
        deadline = time.monotonic() + self.timeout
        while True:
            try:
                os.mkdir(self.path)
                return self
            except (FileExistsError, PermissionError):  # Windows: 지우는 중인 폴더는 PermissionError
                if time.monotonic() > deadline:
                    raise StateError(f"상태 파일 잠금을 얻지 못했어요: {self.path}")
                time.sleep(0.05)

    def __exit__(self, *exc):
        os.rmdir(self.path)


def write_state(home: Path, run_id: str, issue: int, owner: str, status: str | None, **fields) -> dict:
    """status가 None이면 상태는 그대로 두고 fields만 덧붙인다(CI 결과 같은 기록용)."""
    _check_results(fields.get("results"))
    if status is None:
        return _note_state(home, run_id, issue, owner, fields)
    if status not in STATUSES:
        raise StateError(f"모르는 상태예요: {status}")
    run_dir = home / "runs" / _safe(run_id, "run")
    run_dir.mkdir(parents=True, exist_ok=True)
    path = run_dir / f"{int(issue)}.json"
    with _DirLock(run_dir / f"{int(issue)}.lock"):
        current = _read_json(path) if path.exists() else None
        if current is None:
            if status != "claimed":
                raise StateError(f"#{issue}: 처음 기록은 claimed여야 해요")
            state = {"issue": int(issue), "run_id": run_id, "owner": owner, "status": "claimed", "history": []}
        else:
            if current.get("status") == "claimed" and status == "claimed":
                raise StateError(f"#{issue}: 이미 {current.get('owner')}가 맡았어요")
            allowed_writer = owner == current.get("owner") or (owner == CONDUCTOR and status in CONDUCTOR_STATUSES)
            if not allowed_writer:
                raise StateError(f"#{issue}: {current.get('owner')}가 맡은 이슈라 {owner}는 {status}를 쓸 수 없어요")
            if status not in TRANSITIONS.get(current.get("status"), set()):
                raise StateError(f"#{issue}: {current.get('status')} → {status} 전이는 허용되지 않아요")
            if status == "pr-ready":
                problems = _ready_problems({**current, **fields})
                if problems:
                    raise StateError(f"#{issue}: 검증이 끝나지 않아 ready로 바꿀 수 없어요: {', '.join(problems)}")
            state = current
            state["status"] = status
        state.update(fields)
        state["updated"] = time.time()
        state.setdefault("history", []).append({"status": status, "by": owner, "at": state["updated"]})
        _write_json(path, state)
        return state


def _note_state(home: Path, run_id: str, issue: int, owner: str, fields: dict) -> dict:
    if not fields:
        raise StateError(f"#{issue}: 덧붙일 --field가 없어요")
    run_dir = home / "runs" / _safe(run_id, "run")
    path = run_dir / f"{int(issue)}.json"
    run_dir.mkdir(parents=True, exist_ok=True)
    with _DirLock(run_dir / f"{int(issue)}.lock"):
        state = _read_json(path) if path.exists() else None
        if not state:
            raise StateError(f"#{issue}: 아직 기록이 없어요. 처음 기록은 claimed여야 해요")
        if owner not in (state.get("owner"), CONDUCTOR):
            raise StateError(f"#{issue}: {state.get('owner')}가 맡은 이슈라 {owner}는 덧붙일 수 없어요")
        state.update(fields)
        state["updated"] = time.time()
        state.setdefault("history", []).append({"note": sorted(fields), "by": owner, "at": state["updated"]})
        _write_json(path, state)
        return state


def read_run(home: Path, run_id: str) -> list[dict]:
    run_dir = home / "runs" / _safe(run_id, "run")
    if not run_dir.is_dir():
        return []
    states = [_read_json(p) for p in run_dir.glob("*.json")]
    return sorted((s for s in states if s), key=lambda s: s.get("issue", 0))


# ---- 자원 잠금 --------------------------------------------------------------

def acquire_resource(home: Path, name: str, holder: str) -> bool:
    locks = home / "locks"
    locks.mkdir(parents=True, exist_ok=True)
    lock = locks / _safe(name, "자원")
    try:
        os.mkdir(lock)
    except FileExistsError:
        return False
    _write_json(lock / "holder.json", {"holder": holder, "since": time.time()})
    return True


def release_resource(home: Path, name: str, holder: str) -> None:
    lock = home / "locks" / _safe(name, "자원")
    if not lock.exists():
        return
    info = _read_json(lock / "holder.json")
    if info.get("holder") != holder:
        raise LockMismatch(f"{name}은 {info.get('holder')}가 잡고 있어요")
    shutil.rmtree(lock)


# ---- CLI -------------------------------------------------------------------

def _out(data) -> None:
    sys.stdout.write(json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def _load(path: str):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def _fields(pairs: list[str]) -> dict:
    fields = {}
    for pair in pairs:
        key, sep, value = pair.partition("=")
        if not sep or not key:
            raise ValueError(f"--field는 key=value 모양이어야 해요: {pair!r}")
        if key in {"issue", "run_id", "owner", "status", "history", "updated"}:
            raise ValueError(f"{key}는 --field로 바꿀 수 없어요")
        try:
            fields[key] = json.loads(value)
        except ValueError:
            fields[key] = value
    return fields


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
    lk.add_argument("--run-id", help="없으면 ym-YYYYMMDD-HHMMSS로 만들어 출력")
    lk.add_argument("--runtime", required=True, choices=["claude", "codex"])
    cc = sub.add_parser("claim-check")
    cc.add_argument("--run-id", required=True)
    cc.add_argument("--comments", required=True, help="gh issue view N --json comments 결과 JSON")
    ul = sub.add_parser("unlock")
    ul.add_argument("--run-id", required=True)
    se = sub.add_parser("select")
    se.add_argument("--issues", required=True)
    se.add_argument("--prs", required=True)
    se.add_argument("--skips", help="ym-triage `ymt.py maintain-skips` 결과 JSON(없으면 점검 결과를 쓰지 않음)")
    ba = sub.add_parser("batch")
    ba.add_argument("--selected", required=True, help="select 결과 JSON(전체 또는 selected 목록)")
    ba.add_argument("--touches", required=True, help='{"39": ["경로", …]} 모양 JSON')
    ba.add_argument("--prs", help="gh pr list --json number,files 결과. 주면 묶음마다 open_pr_overlap을 붙인다")
    st = sub.add_parser("state").add_subparsers(dest="action", required=True)
    ss = st.add_parser("set")
    ss.add_argument("--run-id", required=True)
    ss.add_argument("--issue", required=True, type=int)
    ss.add_argument("--owner", required=True)
    ss.add_argument("--status", choices=sorted(STATUSES), help="없으면 상태는 그대로 두고 --field만 덧붙인다")
    ss.add_argument("--field", action="append", default=[], help="key=value, 값은 JSON이면 JSON으로 읽음")
    sh = st.add_parser("show")
    sh.add_argument("--run-id", required=True)
    rs = sub.add_parser("resource").add_subparsers(dest="action", required=True)
    for name in ("acquire", "release"):
        r = rs.add_parser(name)
        r.add_argument("--name", required=True)
        r.add_argument("--holder", required=True)
    a = p.parse_args(argv)
    if a.cmd == "select":
        _out(select(_load(a.issues), _load(a.prs), _load(a.skips) if a.skips else None))
        return 0
    if a.cmd == "batch":
        chosen = _load(a.selected)
        if isinstance(chosen, dict):
            chosen = chosen["selected"]
        touches = {int(k): v for k, v in _load(a.touches).items()}
        _out(batch(chosen, touches, _load(a.prs) if a.prs else None))
        return 0
    if a.cmd == "claim-check":
        comments = _load(a.comments)
        if isinstance(comments, dict):
            comments = comments.get("comments", [])
        won = claim_won(comments, a.run_id)
        _out({"won": won})
        if won:
            return 0
        mine = any(m.group(1) == a.run_id for c in comments for m in CLAIM_RE.finditer(c.get("body") or ""))
        if not mine:
            return _fail("내 맡기 댓글을 찾지 못했어요. 댓글이 달렸는지 확인하고 다시 확인하세요")
        return _fail("다른 실행이 먼저 맡았어요. 이 이슈에서 물러나세요")
    home = common_dir()
    try:
        if a.cmd == "lock":
            run_id = a.run_id or time.strftime("ym-%Y%m%d-%H%M%S")
            _out(acquire_run_lock(home, _safe(run_id, "run"), a.runtime, time.time()))
        elif a.cmd == "unlock":
            release_run_lock(home, a.run_id)
            _out({"ok": True})
        elif a.cmd == "state" and a.action == "set":
            _out(write_state(home, a.run_id, a.issue, a.owner, a.status, **_fields(a.field)))
        elif a.cmd == "state" and a.action == "show":
            _out(read_run(home, a.run_id))
        elif a.cmd == "resource" and a.action == "acquire":
            if not acquire_resource(home, a.name, a.holder):
                return _fail(f"{a.name}은 다른 작업이 쓰고 있어요")
            _out({"ok": True})
        elif a.cmd == "resource" and a.action == "release":
            release_resource(home, a.name, a.holder)
            _out({"ok": True})
    except (StateError, ValueError) as e:
        return _fail(str(e))
    except RunLocked as e:
        rid = e.info.get("run_id", "?")
        if e.stale:
            hours = int((time.time() - float(e.info.get("started", 0))) // 3600)
            return _fail(f"오래된 잠금이에요(run {rid}, {hours}시간 전). 지워도 되는지 확인하세요: {home / 'run.lock'}")
        return _fail(f"실행 중인 유지보수가 있어요(run {rid})")
    except LockMismatch as e:
        return _fail(str(e))
    except OSError as e:
        return _fail(f"파일 작업이 실패했어요({type(e).__name__}): {e}. 상태 파일을 손으로 고치지 말고 잠시 뒤 다시 실행하세요")
    return 0


if __name__ == "__main__":
    sys.exit(main())

"""ym-triage 도우미: 어느 이슈를 다시 점검할지 고르고, 판정을 기록한다.

이 스킬의 행위는 하나다: 열린 이슈가 지금 main에서도 유효한지 판정한다(읽기 전용).
판정 기록(state.json)이 다른 스킬과의 계약이다. 표준 라이브러리만 쓴다.
모든 명령은 stdout에 JSON 하나를 쓰고, 실패하면 종료 코드 1과 stderr 한국어 한 줄.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path
from typing import Callable

# 판정 값. 계약이므로 바꾸면 이 값을 읽는 스킬(ym-maintain 등)도 함께 고친다.
VERDICTS = ("유효", "유효(근거 갱신 필요)", "부분 해결", "해결됨", "무효/의도된 동작", "판단 불가")
# ym-maintain이 고르지 말아야 할 판정(고칠 것이 없거나, 기기 없이는 고칠 수 없음).
MAINTAIN_SKIP = ("해결됨", "무효/의도된 동작", "판단 불가")
NO_CITATION_RECHECK_SECONDS = 7 * 86400
# 거의 모든 커밋이 고치는 파일. 이것만 바뀌었으면 다시 점검하지 않는다(인용은 배경 설명인 경우가 대부분).
NOISY = {"CLAUDE.md"}

EXT = r"(?:kt|kts|java|swift|cjs|mjs|js|ts|tsx|md|yml|yaml|py|ps1|sh|json|rs|xml|gradle|toml|txt|plist|html|css)"
PERMALINK = re.compile(r"https://github\.com/manig235/ETLAssistant/blob/[^/\s]+/([\w./-]+\." + EXT + r")")
# 경로는 ASCII만. 한국어 조사가 바로 붙어도("main.cjs의") 끝을 찾도록 \w(한글 포함)를 쓰지 않는다.
PATH = re.compile(r"(?<![A-Za-z0-9_/.:-])((?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+\." + EXT + r"|[A-Z][A-Za-z0-9_-]*\.md)(?![A-Za-z0-9_])")
URL = re.compile(r"https?://\S+")


class GitError(Exception):
    pass


def home_dir() -> Path:
    env = os.environ.get("YMT_HOME")
    if env:
        home = Path(env)
    else:
        out = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"],
                             check=True, capture_output=True, text=True).stdout.strip()
        home = Path(out) / "ym-triage"
    home.mkdir(parents=True, exist_ok=True)
    return home


def cited_paths(body: str) -> list[str]:
    """이슈 본문이 인용한 저장소 파일 경로(고정 링크 포함). 다른 사이트 주소는 무시한다."""
    paths = {m.group(1) for m in PERMALINK.finditer(body)}
    rest = URL.sub(" ", body)
    paths |= {m.group(1) for m in PATH.finditer(rest)}
    return sorted(p[2:] if p.startswith("./") else p for p in paths)


def body_sha(body: str) -> str:
    # 줄 끝(CRLF/LF) 차이는 본문 수정으로 보지 않는다.
    return hashlib.sha256((body or "").replace(chr(13) + chr(10), chr(10)).encode("utf-8")).hexdigest()


def plan(issues: list[dict], state: dict, head: str, changed_since: Callable[[str], set[str]],
         now: float, everything: bool = False) -> dict:
    """다시 점검할 이슈(check)와 지난 판정을 그대로 쓸 이슈(skip)를 나눈다."""
    check, skip = [], []
    for issue in sorted(issues, key=lambda i: i["number"]):
        n = issue["number"]
        rec = state.get(str(n))
        reason = None
        if everything:
            reason = "--all"
        elif not rec:
            reason = "처음 점검"
        elif rec.get("body_sha"):
            # 본문으로 비교한다. updatedAt은 댓글(점검 결과 댓글 포함)·라벨만 바뀌어도 바뀐다.
            if body_sha(issue.get("body") or "") != rec["body_sha"]:
                reason = "이슈 본문이 고쳐짐"
        elif issue.get("updatedAt", "") > rec.get("issue_updated", ""):
            reason = "이슈가 고쳐짐"  # 본문 해시가 없는 옛 기록
        if not reason and rec and not everything:
            cited = [c for c in cited_paths(issue.get("body") or "") if c not in NOISY]
            if not cited:
                if now - float(rec.get("at", 0)) > NO_CITATION_RECHECK_SECONDS:
                    reason = "인용 파일 없음, 7일 지남"
            elif rec.get("sha") != head:
                try:
                    hit = sorted(set(cited) & changed_since(rec["sha"]))
                except GitError:
                    hit, reason = [], "지난 점검 커밋을 찾지 못함"
                if hit:
                    reason = "인용 파일이 바뀜: " + ", ".join(hit)
        if reason:
            check.append({"number": n, "reason": reason})
        else:
            skip.append({"number": n, "verdict": rec["verdict"], "checked_sha": rec["sha"]})
    return {"head": head, "check": check, "skip": skip}


def load_state(home: Path) -> dict:
    try:
        return json.loads((home / "state.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def record(home: Path, issue: int, verdict: str, sha: str, issue_updated: str | None,
           evidence: list[str], now: float, note: str = "", issues_file: Path | None = None) -> dict:
    """issues_file(plan에 준 이슈 목록)을 주면 본문 해시와 updatedAt을 거기서 읽는다(권장)."""
    if verdict not in VERDICTS:
        raise ValueError(f"모르는 판정이에요: {verdict!r} (쓸 수 있는 값: {', '.join(VERDICTS)})")
    entry = {"verdict": verdict, "sha": sha, "at": now, "issue_updated": issue_updated,
             "evidence": evidence, "note": note}
    if issues_file is not None:
        found = [i for i in json.loads(Path(issues_file).read_text(encoding="utf-8")) if i.get("number") == int(issue)]
        if not found:
            raise ValueError(f"이슈 목록에 #{issue}가 없어요: {issues_file}")
        entry.update(issue_updated=found[0].get("updatedAt", ""), body_sha=body_sha(found[0].get("body") or ""))
    elif not issue_updated:
        raise ValueError("--issues 또는 --issue-updated가 필요해요")
    state = load_state(home)
    state[str(int(issue))] = entry
    tmp = home / f"state.json.tmp{os.getpid()}"
    tmp.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, home / "state.json")
    return state[str(int(issue))]


def maintain_skips(state: dict) -> dict[str, str]:
    """ym-maintain select에 넘길 '고르지 않을 이슈' 목록: {번호: 이유}."""
    return {n: f"점검: {r['verdict']}" for n, r in sorted(state.items(), key=lambda kv: int(kv[0]))
            if r.get("verdict") in MAINTAIN_SKIP}


def _git_changed(since: str) -> set[str]:
    p = subprocess.run(["git", "diff", "--name-only", f"{since}..origin/main"], capture_output=True, text=True)
    if p.returncode != 0:
        raise GitError(p.stderr.strip())
    return {line.strip() for line in p.stdout.splitlines() if line.strip()}


def _git_head() -> str:
    return subprocess.run(["git", "rev-parse", "origin/main"], check=True, capture_output=True, text=True).stdout.strip()


def _fail(message: str) -> int:
    sys.stderr.write(message + "\n")
    return 1


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(prog="ymt")
    sub = p.add_subparsers(dest="cmd", required=True)
    pl = sub.add_parser("plan", help="다시 점검할 이슈 고르기(git fetch 뒤 origin/main 기준)")
    pl.add_argument("--issues", required=True, help="gh issue list --json number,title,body,updatedAt,labels 결과")
    pl.add_argument("--all", action="store_true", help="지난 판정을 무시하고 모두 점검")
    rc = sub.add_parser("record", help="판정 하나 기록")
    rc.add_argument("--issue", required=True, type=int)
    rc.add_argument("--verdict", required=True)
    rc.add_argument("--sha", required=True, help="점검한 main 커밋")
    rc.add_argument("--issues", help="plan에 준 이슈 목록 JSON. 본문 해시·updatedAt을 여기서 읽는다(권장)")
    rc.add_argument("--issue-updated", help="--issues가 없을 때 이슈의 updatedAt(옛 방식, 댓글만 달려도 다시 점검됨)")
    rc.add_argument("--evidence", action="append", default=[], help="file:line 또는 커밋, 여러 번")
    rc.add_argument("--note", default="")
    sub.add_parser("show", help="모든 판정")
    sub.add_parser("maintain-skips", help="ym-maintain이 고르지 말아야 할 이슈 {번호: 이유}")
    a = p.parse_args(argv)
    try:
        home = home_dir()
        if a.cmd == "plan":
            issues = json.loads(Path(a.issues).read_text(encoding="utf-8"))
            out = plan(issues, load_state(home), _git_head(), _git_changed, time.time(), a.all)
        elif a.cmd == "record":
            out = record(home, a.issue, a.verdict, a.sha, a.issue_updated, a.evidence, time.time(), a.note,
                         Path(a.issues) if a.issues else None)
        elif a.cmd == "show":
            out = load_state(home)
        else:
            out = maintain_skips(load_state(home))
    except ValueError as e:
        return _fail(str(e))
    except (OSError, subprocess.CalledProcessError) as e:
        return _fail(f"실행하지 못했어요({type(e).__name__}): {e}")
    sys.stdout.write(json.dumps(out, ensure_ascii=False, indent=2) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())

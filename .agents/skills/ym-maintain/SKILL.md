---
name: ym-maintain
description: Use when the user runs /ym-maintain or $ym-maintain, or asks to fix open ETLAssistant (영민이) bug or documentation issues by priority and open PRs — "유지보수 돌려", "이슈 고쳐서 PR", "심심할 때 버그 정리".
---

# 영민이 유지보수 (지휘자)

열린 버그·문서 이슈를 라벨로 골라 우선순위 순으로 유형별 전문 에이전트에게 맡기고, 검증한 뒤 PR을 올린다. 너는 **지휘자**다. 이슈 선별·묶음·자원·QA 순서·PR은 지휘자만 정하고, 전문 에이전트는 자기 worktree에서 고치고 시험만 한다. 모든 출력·커밋·PR·댓글은 한국어다.

인자: `--only 39,40`(이 이슈만), `--max 3`(최대 묶음 수, 기본 3).

## 도구
경합이 생길 수 있는 결정은 `ymm.py`가 한다. 판단으로 대신하지 않는다.

```bash
Y="python <이 스킬 폴더의 절대 경로>/scripts/ymm.py"   # 전문 에이전트 브리프에도 이 절대 경로를 넣는다
RUN="ym-$(date +%Y%m%d-%H%M%S)"
```

| 명령 | 하는 일 |
|---|---|
| `$Y lock --run-id $RUN --runtime claude\|codex` / `$Y unlock --run-id $RUN` | 실행 잠금(한 번에 한 실행) |
| `$Y select --issues I.json --prs P.json` | 대상 이슈·정렬·담당·검증 행렬 |
| `$Y batch --selected S.json --touches T.json` | 파일이 겹치는 이슈를 한 묶음으로 |
| `$Y state set --run-id $RUN --issue N --owner O --status S [--field k=v]` / `$Y state show --run-id $RUN` | 이슈별 상태 기록 |
| `$Y resource acquire\|release --name windows-desktop\|android-emulator --holder conductor` | QA 기기 잠금 |

출력은 JSON, 실패는 종료 코드 1과 한국어 한 줄. 공용 폴더는 `$(git rev-parse --git-common-dir)/ym-maintain/`.

## 흐름

**0. 잠금.** `$Y lock`. "실행 중인 유지보수가 있어요"면 멈추고 알린다. "오래된 잠금"이면 사용자에게 지워도 되는지 묻는다. 직접 지우지 않는다.

**1. 읽기.** `git fetch origin`. 이슈·PR을 파일로 받는다(작업 폴더는 임시 폴더).
```bash
gh issue list -R manig235/ETLAssistant --state open --limit 200 --json number,title,labels,assignees,body > I.json
gh pr list -R manig235/ETLAssistant --state open --limit 200 --json number,body,author,isDraft > P.json
```

**2~3. 고르기·정렬.** `$Y select`. `--only`가 있으면 그 번호만 남긴다. `needs_triage`는 고치지 않고 마지막 보고에 "분류 필요"로 적는다. 본문에 악용 경로(공격 방법)가 보이는 보안 이슈는 빼고 사용자에게만 알린다.

**4. 묶기.** 이슈마다 건드릴 파일을 추정한다: 본문의 `file:line`, 현재 상태 표, 검색(`rg`)으로 찾은 정의 위치. `{"39": ["경로", …]}`로 써서 `$Y batch`. 앞에서부터 `--max`개 묶음만 이번 실행에서 처리한다. 브랜치 `fix/<platform>-<짧은 영문 설명>-<번호>`(문서는 `docs/…`)가 이미 원격이나 로컬에 있으면 그 이슈는 뺀다.

**5. 계획표 → 사용자 확인.** 아래를 보여 주고 확인을 받은 뒤에만 진행한다.

| 묶음 | 이슈 | 우선순위 | 담당 | 브랜치 | 검증 | 예상 |
|---|---|---|---|---|---|---|
| 1 | #39 [Windows] … | high | functional | fix/windows-hide-command-39 | windows: unit, qa | ready |

예상은 [verification.md](references/verification.md)의 표로 정한다. 지금 실행할 수 없는 검증이 있으면 draft.

**6. 맡기.** 이슈마다:
1. `gh issue edit N --add-label "status: in-progress"`, 댓글 `유지보수 실행 <RUN>이 맡았어요 (브랜치 <branch>)`.
2. 3초 뒤 댓글을 다시 읽어, 같은 이슈에 다른 실행의 "유지보수 실행 …이 맡았어요" 댓글이 내 것보다 뒤에 없고 내 실행 댓글이 하나뿐인지 확인한다. 아니면 라벨·댓글을 거두고 그 이슈를 뺀다.
3. `$Y state set --run-id $RUN --issue N --owner <유형>-<묶음번호> --status claimed --field branch=<branch>`.
4. worktree: `git worktree add ../ETL-wt-<branch 마지막 부분> -b <branch> origin/main`, 경로를 `--field worktree=…`로 남긴다.

**7. 전문 에이전트 실행.** 병렬 하위 에이전트를 쓸 수 있으면 묶음마다 하나씩 동시에, 쓸 수 없으면(예: Codex에서 하위 에이전트가 없을 때) 지휘자가 묶음을 하나씩 직접 같은 절차로 처리한다(직렬 모드, 규칙은 같음). 브리프에 넣을 것:
- 이슈 번호·제목·본문 전체, 플랫폼 라벨, 묶음의 다른 이슈
- worktree 절대 경로, 브랜치, run ID, owner 이름, `ymm.py` 절대 경로
- 지침: 이 스킬의 `specialists/<유형>.md`와 `specialists/common.md` 절대 경로
- "커밋까지만 한다. 푸시·PR·이슈 댓글·라벨은 지휘자가 한다."

**8. 받기.** 끝나면 `$Y state show`. `tested`면 QA로, `test-failed`·`abandoned`면 이유를 요약에 적는다. 보고 내용은 직접 diff를 열어 확인한 뒤 믿는다.

**9. QA(직렬).** 상태가 `tested`인 이슈마다:
- 사용자가 보는 흐름이 바뀌지 않는 수정(내부 로직, CI, 문서)은 `qa-n/a`로 두고 이유 한 줄을 남긴다(`--field qa_note=…`).
- 그 밖은 `$Y state set … --owner conductor --status qa-queued` → `$Y resource acquire` → `emulator-ux-qa` 스킬로 **이슈의 재현 시나리오를 실제 앱에서** 따라간다 → `resource release`.
  - 기대 동작을 봤으면 `qa-passed`, 실제 앱에서 그 흐름을 못 봤으면 `qa-skipped`(이유 기록), 재현되면 `qa-failed` → 전문 에이전트에게 한 번 되돌려 고치게 하고, 또 실패하면 `abandoned`.
- 화면 캡처는 앱 창만. 사용자 데이터 폴더가 아닌 임시 프로필·가상 eTL로 실행한다.

**10. PR.** 그 worktree에서 브랜치를 푸시하고 PR을 만든다.
- 필요한 검증이 모두 통과했거나 `qa-n/a`면 일반 PR, 하나라도 못 했으면 `--draft`.
- 제목: 이슈 제목 양식 `[플랫폼][종류] …`. 본문:
  ```
  ## What
  (한두 문장) Fixes #N
  ## Why
  ## How
  ## 검증
  - 단위 시험: 명령 → 결과
  - QA: qa-passed/qa-skipped/qa-n/a와 근거
  - 확인 못 한 것:
  - 공용 문서에 반영할 제안: (상태 파일의 doc_suggestions)

  🤖 Generated with [Claude Code](https://claude.com/claude-code)
  ```
- `$Y state set … --owner conductor --status pr-opened --field pr=<번호>`.
- CI: `gh pr checks <번호> --watch --interval 30`(30분 상한). 특이점은 verification.md "CI".

**11. 마무리.** 이슈마다 결과 댓글(PR 링크와 검증 요약, 또는 포기 이유), `status: in-progress` 떼기. 남은 worktree 경로를 요약에 적는다(지우지 않음). `$Y unlock`. 요약 표: 이슈, 결과(ready/draft/포기), PR, 확인 못 한 것, 분류 필요 이슈.

중간에 멈추면(오류·사용자 중단) 맡은 이슈의 라벨을 떼고 댓글로 알린 뒤 잠금을 푼다.

## 지킬 것
- 머지하지 않는다. 강제 푸시하지 않는다. `main`에 직접 커밋하지 않는다.
- 토큰·자격 증명 파일(`~/.config/etl-digest`, `%LOCALAPPDATA%\YoungMini`의 비밀값, `~/.android/*.properties`)과 사용자 데이터 폴더를 열지 않는다.
- 공개 PR·댓글·커밋에 공격 방법, 실제 토큰·학번·개인 일정을 쓰지 않는다.
- `CLAUDE.md`, `docs/release.md`, 버전 파일은 이 스킬에서 고치지 않는다. 반영할 내용은 PR 본문 "공용 문서에 반영할 제안"에 적는다.
- 구조를 바꾸는 결정은 `docs/decisions.md`에 날짜와 한두 줄.

## 자주 하는 실수
| 실수 | 대신 |
|---|---|
| 계획표 확인 없이 에이전트를 띄움 | 5단계에서 멈추고 확인 |
| 전문 에이전트 보고만 보고 ready PR | diff를 직접 열고, 검증표대로 못 한 것이 있으면 draft |
| QA를 단위 시험 통과로 대신함 | 화면 흐름이 바뀌면 실제 앱에서 재현 시나리오를 따라감. 못 했으면 `qa-skipped` |
| Windows PR 여러 개 CI를 동시에 기다림 | Windows CI는 PR끼리 직렬. 취소된 실행은 대기열이 빈 뒤 다시 돌림 |
| 실패한 Android CI를 바로 코드 문제로 봄 | Maven 429 등 네트워크 오류면 실패한 job만 다시 돌림 |
| `ymm.py`가 거절한 상태 전이를 손으로 파일에 씀 | 거절 이유를 고치고 명령으로 다시 씀 |

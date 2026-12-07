---
name: ym-critique
description: Use when reviewing ETLAssistant (영민이) code, a commit range, a PR, or an issue draft for problems — "코드베이스 검사", "이슈 검사", "크리틱", "리뷰", "점검", "PR 봐줘", or before filing GitHub issues. Covers Android, iOS, and Windows desktop.
---

# 영민이 크리틱

코드·PR·이슈 초안을 **다섯 기준(기능 / UX·디자인 / 코드 / OS 호환 / 보안·개인정보)**으로 훑고, 근거 수준을 밝힌 결과표와 이슈 초안을 만든다. 모든 출력은 한국어다.

## 1. 범위 정하기
대상을 하나로 고정하고 결과 맨 위에 적는다.

| 대상 | 기준 잡기 |
|---|---|
| 코드베이스 변화 | `git pull --ff-only` 뒤 `git log --oneline <지난 기준>..HEAD`, `git diff --dirstat=files,5` |
| PR | `gh pr view N --json files,body`, `gh pr diff N` |
| 이슈 초안·열린 이슈 | 본문 + 본문이 가리키는 `file:line`을 지금 main에서 다시 연다 |

플랫폼을 나눠 본다: `app/`(Android) · `ios/` · `desktop/`(Windows: `ui/electron`, `ui/src`, Kotlin 백엔드). `app/src/main/java`의 공용 파일은 Windows 백엔드도 컴파일하므로 **두 플랫폼 영향**으로 적는다.

## 2. 다섯 기준으로 보기
각 기준의 질문 목록은 [checklist.md](references/checklist.md)에 있다. 대상과 관계있는 항목만 고르되, **다섯 기준 모두 "봤음/해당 없음"을 표시**한다. 빈 기준이 있으면 결과표에서 바로 드러나야 한다.

넓으면 기준별 또는 플랫폼별로 하위 에이전트에 나눠 맡긴다. 맡길 때는 이 파일과 checklist.md 경로, 범위, "근거 수준을 표시하라"를 함께 준다. 돌아온 결과는 **직접 열어 확인하기 전까지 '에이전트 확인'**으로 둔다.

## 3. 발견마다 반드시 채울 것
| 칸 | 내용 |
|---|---|
| 기준 | 기능 / UX / 코드 / OS / 보안 (여럿이면 주된 것 하나). 문서만 틀린 것은 `문서` |
| 플랫폼 | Android · iOS · Windows · 공용 |
| 위치 | 지금 main 기준 `file:line` (줄 번호를 옮겨 적기 전에 다시 연다) |
| 근거 수준 | **직접**(내가 코드를 열어 봄) / **에이전트**(하위 에이전트 보고만) / **실측**(실행·측정) / **추정** |
| 의도 확인 | `git log -S`/`git blame`, CLAUDE.md "이미 내린 결정", `docs/decisions.md`에서 의도된 동작인지. 의도된 결정이면 버그가 아니라 "문서·안내 불일치"인지 본다 |
| 중복 | `gh issue list --state all --search "<핵심어>"`, 열린 PR에 이미 고치는 중인지 |
| 심각도 | 높음(데이터 손실·보안·핵심 기능 실패) / 중간(자주 겪는 오류·자원 낭비) / 낮음(드문 경우·문서) |
| 기기 확인 | 코드만으로 결론 낼 수 없고 실제 기기·OS에서 먼저 봐야 하면 "필요" → 이슈에 `needs: device-check` |
| 공개 여부 | 공개 가능 / **비공개**(악용 경로가 보이는 보안 항목) |

## 4. 결과 내기
1. 요약 3줄: 범위, 기준별 발견 수, 가장 급한 것.
2. 결과표: 위 칸 그대로, 심각도 순.
3. 기준별 "봤지만 문제 없음"을 한 줄씩(검토 범위를 증명).
4. 이슈로 올릴 것은 [issue-template.md](references/issue-template.md) 양식으로 초안. 비공개 항목은 공개 초안에 넣지 않고 따로 로컬 파일로만 둔다.

## 지킬 것
- 토큰·자격 증명 파일(`~/.config/etl-digest`, `%LOCALAPPDATA%\YoungMini`의 비밀값, `~/.android/*.properties`)은 열지 않는다.
- 공개 이슈·PR·커밋에 공격 방법, 우회 경로, 실제 토큰·학번·개인 일정을 쓰지 않는다.
- 이슈 등록·커밋·푸시는 사용자가 요청할 때만. 먼저 초안을 보여 준다.
- 구조를 바꾸는 결정을 발견하면 `docs/decisions.md`에 날짜와 한두 줄.

## 자주 하는 실수
| 실수 | 대신 |
|---|---|
| 하위 에이전트 보고를 그대로 "확인됨"으로 적음 | 직접 열어 본 것만 **직접**, 나머지는 **에이전트** |
| 예전 초안의 줄 번호를 그대로 씀 | pull 뒤 다시 열어 고친다 |
| 의도된 결정(예: 사용자 결정 커밋)을 버그로 올림 | 의도 확인 칸을 먼저 채우고, 맞으면 "안내·문서 불일치"로 |
| 공용 코드를 한 플랫폼 문제로 적음 | `app/src/main/java` 공용 파일은 Android+Windows |
| 개수·목록을 세지 않고 말함 | 표에 적은 개수와 본문 숫자를 맞춘다 |
| UX·OS 기준을 코드만 보고 "문제 없음" | 화면·기기 확인이 필요하면 "기기 확인 필요"로 남기고 `emulator-ux-qa` 스킬로 넘긴다 |

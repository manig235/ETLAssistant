# 이슈 양식 (고정)

기준 예시: 버그·정합성 #4, #6, #7, #15, #16 · CI #5 · 기능 제안 #8, #22 · 저장소 설정 #11, #14.

## 제목
`[플랫폼][종류] 무엇이 문제인지 한 줄`
- 플랫폼: `Android`, `iOS`, `Windows`, `범OS`, `저장소`, `저장소 설정`
- 종류: `버그`, `정합성`, `개인정보`, `안정성`, `보안 보강`, `문서`, `CI`, 기능 제안은 `[기능 제안]`만

## 라벨
- 종류 하나: `bug` / `enhancement` / `documentation`
- 우선순위 하나: `priority: high` / `priority: medium` / `priority: low`
- `bug`면 유형 하나(크리틱 기준과 같음, 유지보수 스킬이 담당을 정하는 데 씀):

  | 크리틱 기준 | 라벨 |
  |---|---|
  | 기능 | `bug: functional` |
  | UX·디자인 | `bug: ux` |
  | 코드(정합성·안정성·성능·동시성·CI) | `bug: code` |
  | OS 호환 | `bug: os-compat` |
  | 보안·개인정보(공개 가능한 것만) | `bug: security` |
- 플랫폼 하나 이상: `platform: android` / `ios` / `windows` / `shared`(`app/src/main/java` 공용 코드) / `repo`
- 재현 시나리오가 "기기 확인 필요"면 `needs: device-check`(유지보수 자동 수정에서 빠짐)
- `status: in-progress`는 유지보수 실행이 붙이고 뗀다. 직접 붙이지 않는다.

## 버그·정합성·설정 본문
```markdown
## 요약
2~3문장. 무엇이, 누구에게, 언제 문제인지.

## 현재 상태
`file:line`과 동작. 여러 곳이면 표.

## 왜 이슈로 올리나
**굵은 한 줄 이유.** 설명. 의도 확인: git log/blame·CLAUDE.md 결정을 확인한 결과.

## 근거
(실측이면 조건과 수치. 근거 수준: 직접 / 에이전트 / 실측)

## 재현 시나리오
1. …
(직접 재현하지 못했으면 "코드 경로로 확인"이라고 적는다)

## 제안
1. …
(필요하면 짧은 코드 조각)

## 완료 기준
- …

## 우선순위
높음/중간/낮음. 한 줄 이유.
```

## 기능 제안 본문
```markdown
## What
## Why
## How
### 현재 구조와 추가할 곳
(텍스트 그림, 추가 위치에 ★ 표시)
### 지킬 것 / 조사할 것
## 우선순위
```

## 문체
짧은 평서문("~다"). 확인한 것과 추정을 나눠 쓴다. 보안 항목은 공격 방법을 쓰지 않는다.

## 등록
```bash
gh issue create -R manig235/ETLAssistant --title "<제목>" \
  --label "<종류>" --label "<priority: …>" --body-file <초안 파일>
```
올리기 전에 사용자 확인. 올린 뒤 `gh issue view N --json title,labels`로 확인.

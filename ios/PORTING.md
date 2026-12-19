# 영민이 iOS 포팅 규칙

안드로이드 원본(Kotlin)은 같은 저장소의 루트(이하 `$ANDROID`, `ios/`에서 보면 `..`)에 있다. 원본 Kotlin 소스는 `$ANDROID/app/src/main/java/kr/snu/etlassistant/`, 테스트는 `$ANDROID/app/src/test/java/kr/snu/etlassistant/`.
iOS 판은 안드로이드 0.3.3 기준으로 옮겼다. iOS 작업은 `ios/` 안에서만 하고 안드로이드 파일은 고치지 않는다.

## 구조

- `YoungminKit/` — 플랫폼 독립 로직(Swift 패키지, iOS 17 / macOS 14). UIKit·SwiftUI를 import하지 않는다.
  - `ETLKit` ← Kotlin `etl` 패키지 (eTL 클라이언트, 판정 로직, 수강편람 시간표, 저장소 인터페이스)
  - `NotifyKit` ← Kotlin `notify` 패키지의 순수 로직 (내 마감, 일정 모음, 알림 계획, 브리핑, 과목 필터 …). ETLKit에 의존
  - `ChatKit` ← Kotlin `chat`·`codex`의 순수 로직 (대화 모델·저장, 마크다운·수식 파싱, 답변 신고 `AnswerReport`·`DevContact`) + 새 AI 엔진(OpenAI Responses API) + ChatGPT 로그인(PKCE)
  - `AssistantKit` ← Kotlin `EtlTools`·`AiWriteApproval`·`WritePolicy`(비서 쓰기 권한)·`CodexConfig`(지침) — 비서 도구 정의·실행. ETLKit·NotifyKit·ChatKit에 의존
- `Youngmin/` — iOS 앱 타깃(SwiftUI 화면, iOS 서비스: 알림·Keychain·로그인 시트·백그라운드 작업). Xcode 동기화 폴더라 파일만 추가하면 프로젝트에 들어간다.

## 규칙

1. **1:1로 옮긴다.** Kotlin 타입·함수 이름을 그대로 쓴다(`AssignmentItem`, `MyDeadline`, `EtlLogic.isSubmitted` …). Kotlin `object`는 Swift `enum`(정적 멤버) 또는 `final class`, `data class`는 `struct`(+`Codable, Hashable, Sendable` 가능하면).
   동작(경계값, 한국어 문구, 정렬, 시간대)을 바꾸지 않는다. 한국어 사용자 문구는 원문 그대로.
2. 다른 모듈에서 쓰는 선언은 `public`. 구조체의 public memberwise init은 직접 써 준다.
3. 시간: Kotlin `Instant` → `Date`, `LocalDate` → `DayDate`(ETLKit `Time.swift`, KST 기준 연·월·일), `DayOfWeek` → `Weekday`(1=월…7=일, ISO). 시간대는 원본처럼 `Asia/Seoul` 고정(`EtlLogic.kst`). 날짜 계산은 `Calendar(identifier: .gregorian)` + KST.
4. JSON: 원본은 `org.json`을 쓴다. Swift에서는 `JSONSerialization` 기반의 작은 헬퍼(`JSONValue` 또는 `[String: Any]`)나 `Codable`을 쓴다. 저장 형식(키 이름)은 원본과 같게.
5. 저장: SharedPreferences → `KeyValueStore`(ETLKit `Storage.swift`). 비밀값(eTL 토큰, ChatGPT 토큰, API 키) → `SecretStore`(Keychain 구현 `KeychainSecretStore`). 파일 → 앱 Application Support 아래 하위 폴더(`AppPaths`).
6. 네트워크: `URLSession` + async/await. 리다이렉트·헤더 규칙(토큰은 eTL 원본 호스트에만, 리다이렉트에는 Authorization 안 붙임)을 원본대로 지킨다. 테스트에서 실제 네트워크를 쓰지 않는다.
7. 외부 라이브러리 금지(SwiftPM 의존성 추가 금지).
8. 테스트: Swift Testing(`import Testing`, `@Test`, `#expect`). 원본의 해당 Kotlin 테스트를 같은 사례로 옮긴다. `cd YoungminKit && swift test` 로 macOS에서 돈다.
9. Swift 5 언어 모드. 동시성 경고를 줄이려고 공유 가변 상태는 `actor` 또는 `final class` + 잠금, 값 타입은 `Sendable`.
10. 맡은 폴더 밖의 파일은 고치지 않는다. 다른 모듈의 타입이 필요하면 그 모듈의 public API를 쓴다(없으면 보고).

## 빌드·확인

- 로직: `cd ios/YoungminKit && swift build && swift test`
- 앱(iOS 시뮬레이터): `cd ios && xcodebuild -project Youngmin.xcodeproj -scheme Youngmin -destination 'platform=iOS Simulator,name=iPhone 17' -derivedDataPath build/DerivedData build`
  (여러 작업이 동시에 빌드하면 DerivedData가 겹친다. 앱 빌드는 화면 작업만, 각자 `-derivedDataPath build/DD-<작업이름>`을 쓴다.)

## iOS에서 바뀌는 것 (확정)

- AI: Codex 실행 파일·로컬 프록시·MCP 서버 대신 **OpenAI Responses API를 앱이 직접 호출**한다. 인증은 "ChatGPT로 계속하기"(OpenAI Sign in with ChatGPT, 오픈소스·로컬 앱 경로, scope `chatgpt.tokens.use.direct`, 사용자 ChatGPT 플랜 과금)가 기본, OpenAI API 키가 예비. 도구 정의·지침(AGENTS.md)·쓰기 승인은 그대로 옮긴다.
- 업데이트 확인(GitHub APK)은 iOS에 없다(App Store/TestFlight).
- 1단계 범위 밖이던 캘린더 연동, 홈 화면 위젯, 공유 받기, PDF 만들기, hwp 읽기, LearningX 게시판, 받은 파일 자동 정리는 이후 단계에서 옮겼다.
- 비서 쓰기 권한(Android `WritePolicy`)과 AI 답변 신고(Android `AnswerReport`)는 2026-12-02에 옮겼다. 다른 점: 도구 목록은 대화를 시작할 때 엔진에 넘기므로
  꺼 둔 도구를 다시 켜면 새 대화부터 보인다(Android는 채팅 화면을 다시 열 때). 신고 메일은 기기에 메일 계정이 있으면 앱 안 작성 화면(`MFMailComposeViewController`),
  없으면 `mailto:`, 둘 다 안 되면 클립보드 복사 + 주소·오픈채팅 안내. 본문의 배포 경로는 "iOS".
- 성적 통계(2026-12-02, Android 2026-11-28~12-02 이식): eTL 분포(`score_statistics`)·성적 공지 파서·게시판 성적 공지·성적 파일(xlsx·CSV) 자동 읽기·
  "파일 올려 분석"·과목별 보기·비서 도구(`score_stats`, `score_stats_save`, `score_stats_delete`). Kotlin → Swift:
  `etl/ScoreStats.kt`·`ScoreStatsStore.kt`·`ScoreSummary.kt`·`ScoreStatsParser.kt`·`GradeSheet.kt`·`GradeFiles.kt`·`XlsxText.kt`(시트 읽기만) → ETLKit 같은 이름,
  "파일 올려 분석"의 순수 부분 → ETLKit `GradeUpload.swift`, `notify/GradeFileSync.kt`(StudentIdStore·GradeFileStore 포함)·`BoardScoreStats.kt`·`ScoreStatsAuto.kt` → NotifyKit,
  `etl/ScoreStatsTools.kt` → AssistantKit `ToolboxScoreStats.swift`, `chat/ScoreStatsActivity.kt` → 앱 `UI/ScoreStats/`.
  쓰기(`score_stats_save`·`score_stats_delete`)는 Android처럼 쓰기 권한 "성적 통계"(`.scores`, 끔/켬만, 켬이면 확인 창 없이 바로)를 따른다.
  다른 점:
  xlsx XML은 `XMLParser`로 읽고(DTD·엔티티 선언은 문자열 검사로 먼저 거부), 성적 파일은 Android `FileDownloadResolver` 대신 파일 단건 → 공지 첨부/게시글 첨부 순으로만 찾는다.
  성적 파일 이름을 누르면 파일 앱의 영민이 폴더에 받아 Quick Look으로 연다(공유는 Quick Look의 공유 버튼). 알림 기록의 "통계 저장됨 · 보기"는 iOS 알림 기록에 버튼 정보가 없어 옮기지 않았다.
  "파일 올려 분석"은 Android(4178da5)와 같은 흐름·문구·id·과목 칩(인식한 과목 포함)이다. 다른 점: 고른 파일을 메모리로 한 번에 읽어(xlsx도 임시 파일 없이) 표로 만들고,
  MIME은 UTType의 `preferredMIMEType`에서 얻는다. 사진·PDF는 `ChatController.saveUpload`로 새 대화에 첨부한다(Android `ShareInbox` 대신).
  성적 통계·학번·보류 목록은 다른 앱 설정처럼 UserDefaults에 있어 iCloud·컴퓨터 백업에 들어간다(Android는 백업에서 모두 뺀다).

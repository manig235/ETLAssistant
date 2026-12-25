# etl-android

**영민이**(런처·앱 안 이름 모두 "영민이", 2026-11-21까지는 "미니 eTL 비서"): 서울대 eTL(Canvas) 비서 안드로이드 앱. 서울대 공식 앱이 아니다. **앱 안에 공식 Codex CLI를 넣어 실행**하고, 앱이 제공하는
eTL 도구(읽기 전용)를 Codex가 호출해서, 학생이 폰에서 비서와 대화하고 eTL 파일을 폰에 바로 받게 한다.
다른 학생들에게 배포하는 것이 최종 목표다. 사용자와는 한국어로 대화한다.
**영문 이름 Young Mini(2026-11-25)**: "영미니"처럼 읽히는 보조 영문 이름·워드마크. 첫 실행 환영 화면 로고 아래와 설정 → 앱 정보에만 붙인다(`chat/BrandWordmark.kt`, Montage `foregroundNeutralSecondary`, 약간 벌린 자간). 앱 이름(런처)·알림 앱 이름·비서 이름·캘린더·폴더 이름은 모두 "영민이" 그대로. 홍보용 이미지 `~/10_Projects/youngmin-files/design/youngmin-logo-youngmini-*.png`(Quicksand Bold). 디버그 빌드는 `adb shell am start -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.WelcomePreviewActivity [--es theme light|dark]`로 저장 상태를 건드리지 않고 환영 화면만 띄운다.

## 왜 이 구조인가 (이미 내린 결정)

- **서버 없음**: eTL 토큰, 파일, ChatGPT 계정은 각자 폰에만 둔다. 내가 남의 토큰이나 파일을 보관하는
  서버는 만들지 않는다. 학생마다 서버나 VM을 세팅하게 하는 방식은 기각했다.
- **AI는 사용자 본인의 ChatGPT 계정으로 공식 Codex를 돌린다**: API 비용이 없다. OpenAI의
  "Sign in with ChatGPT" 오픈소스 경로(https://developers.openai.com/siwc/token-sharing-open-source/codex-app-server)는
  오픈소스이고 기기에서 실행되며 무료인 앱을 대상으로 한다. 그래서 이 앱도 **오픈소스, 무료, 기기 내 실행**을 유지한다.
  모바일에 적용되는지는 문서에 명시돼 있지 않다. 배포 전에 확인할 것.
- **Android + Windows(2026-11-28 사용자 요청)**: Android 앱을 유지하면서 `desktop/`에 Windows x64 버전을 추가했다. 0.2.0부터 화면은 공식 Montage Web(React) + Electron, eTL·로그인·문서 처리는 독립 Kotlin/JVM 백엔드이며 전용 stdio 파이프로 연결한다. 0.3.1에서 셸/렌더러 시작 상태를 `desktop/ui/electron/initial-state.json`으로 통일했다. 백엔드 첫 응답 전 IPC 초기 상태 수신으로 빈 화면이 되던 오류를 재현·수정했으며 `startup-smoke.cjs`로 느린 시작을 검사한다. 0.3.0부터 왼쪽 통합/26-2 과목/커스텀 프로젝트·세션, 가운데 대화 하나, 오른쪽 선택적 파일 미리보기다. 여러 세션은 백그라운드에서 병렬 실행하며 나란히 보기·파일 목록 탭은 제거했다. 프로젝트 자료 범위·지침을 공유하되 대화 이력은 독립이다. 요청한 원본/완성 결과만 카드로 보여주고 참고 다운로드는 숨긴다. Markdown/KaTeX→실제 A4 PDF 생성과 PDF.js 미리보기, 세션별 모델·effort·프로젝트 라벨 펫, Enter 전송·Ctrl+Enter 개행, 첫 실행 안내, 개인 일정·eTL 공지/성적 변경/마감 알림을 지원한다. 창 닫기는 트레이 숨김이며 명시적인 종료까지 계속 실행한다. Windows 0.5.1은 Windows 전용 GitHub 릴리스와 실행 시/6시간 자동 확인·OS/앱 알림·하루 미루기·끄기를 지원한다. Windows 태그는 windows-vX.Y.Z이고 latest=false로 Android 최신 APK 별칭을 유지한다. Windows 0.5.0은 Android 공통 학습 기능(시간표/통계/반복/세부 알림/공개 자료)과 학습·파일 스킬 7종을 연결했다. Office 원본 검수는 설치된 Office가 필요하다. 호출별 로컬 변경 확인과 설정/트레이/펫의 사용자 이름 재시작을 지원한다. 호스트 커넥터/셸·Android OS API를 복제했다고 안내하지 않으며 차이는 desktop/FEATURE_PARITY.md에 있다. Windows 0.4.0은 홈(7일 마감/최근 읽지 않은 공지/오늘 할 일/별도 시험), 간단한 인사 환영 화면, 격리된 서울대 로그인 창에서 eTL 토큰 자동 발급·검증·DPAPI 저장을 추가했다. 실제 SNU 인증은 별도 확인이 남아 있다. 홈으로 이동해도 대화 초안/첨부/실행 작업을 유지한다. 0.3.4부터 펫 모션을 Windows 설정 따르기/항상 켜기/끄기로 선택한다. 일반 실행의 prefers-reduced-motion:reduce를 Playwright 기본 에뮬레이션이 가린 것이 정지 원인이었으며 native-motion.cjs로 일반 실행 조건을 검사한다. 펫 우클릭 종료 메뉴와 설정 창 제목도 사용자 이름을 따른다. 대기 숨쉬기/눈 깜빡임, 작업 고개/팔, 완료 손인사를 초당 약 8포즈로 표시한다. 드래그/움직임 감소 설정을 존중하며 말풍선은 위 중앙에 고정한다. 설정에서 비서 이름을 바꾸고 저장한다. 사진 선택/붙여넣기/드래그, 세션별 첨부 초안, localImage 전송, 썸네일/미리보기를 지원한다. 예시 질문은 여러 후보 중 세션별로 하나만 랜덤 표시하고 자동 전송하지 않는다. 하단은 같은 선 두께의 SVG 아이콘과 15px 글씨다. 실행·검증·로컬 세션 인계는 `desktop/README.md`, `desktop/VALIDATION.md`, `desktop/HANDOFF.md`를 본다. 2026-11-29에 옛 히스토리 브랜치 `codex/windows-pet-motion`(740d200, Windows 0.5.4)을 main으로 옮겼다. 백엔드(`desktop/build.gradle.kts`)는 `app/src/main/java`의 Android 공용 파일(eTL·Queries·FileDownloadResolver·ScoreStats·McpServer·AppServerClient 등)을 직접 컴파일하므로, 그 파일들에는 `android.*` 의존을 넣지 않는다(필요하면 `ScoreStatsStore.kt`처럼 따로 분리). 데스크톱 CI는 `.github/workflows/windows-preview.yml`(태그 `windows-v*`일 때만 릴리스). **Windows 알림 줄이기·일정 공지 요약(2026-12-07)**: 마감 기본 24시간·3시간 전(`school.json` 예전 기본값만 한 번 이전, `deadlineWindowsDefault2`), 공지 알림 본문에 공용 `NoticeSummaries` 줄, 동의(`aiSummary`)하면 채팅과 별개의 `codex.exe app-server`(`desktop/.../NoticeAi.kt`, `codex-summary-home`, MCP 없음)로 요약. 고정 버전 실측: 실제 ChatGPT 모델 카탈로그(multi_agent v2·apply_patch)라 요약 턴에도 협업 도구·`apply_patch`가 붙고 설정으로 못 뺀다(`environments: []`·ephemeral로 호출은 실패, Android도 같음). 상세 `desktop/VALIDATION.md`.
- **Termux 의존 없음**: 사용자가 Termux를 따로 설치하는 방식은 장벽이 높고 불안정해서 기각했다.
- **Claude 백엔드는 넣지 않는다(2026-11-27)**: 목적은 Claude 구독자도 무료로 쓰게 하는 것이었지만, Anthropic은 사전 승인 없이 외부 앱이
  claude.ai 로그인·구독 한도를 쓰게 하는 것을 허용하지 않는다(Agent SDK 문서). 남는 API 키(사용량 과금) 방식은 목적에 맞지 않아 기각했다.
- **Codex는 채팅 화면이 열려 있을 때만 실행한다.** 마지막 화면이 떨어지면 그 자리에서 멈춘다(턴·로그인 중이면 끝날 때, 여러 대화가 답하는 중이면 모두 끝날 때; 2분 타이머는 삼성 앱 얼림 때문에 돌지 않아 2026-11-22에 뺐다).
  **0.3.4~0.4.1 배터리 버그(2026-12-01 수정, 0.4.2)**: 정리(`teardown`) 끝의 `turnsChanged()`가 다시 멈춤을 요청해 정리 → 멈춤 요청 → 정리가 끝없이 돌았다(채팅을 한 번 닫으면 프로세스가 죽을 때까지 메인·`codex-session` 스레드가 CPU 약 1.5코어, S22 실측 60초에 CPU 90초).
  판정은 `codex/IdleStop`(이미 멈췄으면 다시 정리 안 함, 답하던 대화가 실제로 끝났을 때만 멈춤 요청), 흐름 시험은 `IdleStopTest`. 멈춤·정리 경로를 고칠 때는 이 시험에 시나리오를 더한다.
  iOS에는 같은 반복이 없다(자동 정지 없음). 대신 앱 안 Codex 엔진을 20ms마다 꺼내 보던 것을 비어 있으면 최대 250ms, 10초 넘게 비면 1초로 늘린다(`ChatKit/CodexPollBackoff`).
  iOS 엔진은 화면이 처음 앞으로 올 때 켠다(2026-12-01): 백그라운드 갱신으로 화면 없이 뜬 실행은 eTL 확인만 하므로 계정 확인(`AssistantAuth`·`ChatController.refreshEnvironment`)을 하지 않는다. 브리핑을 이미 미리 받았으면 갱신을 60초 뒤로 앞당기지 않고(`NotificationSync.briefSlotToPrefetch`), 앱을 열 때 홈·내 일정은 도는 확인(`activationCheck`)을 기다려 eTL을 두 번 조회하지 않는다. 답변 중 QuickJS 1ms 깨어남(`NativeCodex/javascript/src/quickjs.rs`)은 남아 있다. CI 빌드·기기 확인 전.
  **iOS ChatGPT 로그인이 자꾸 풀림(2026-12-08, TestFlight)**: 앱 안 엔진은 로그인을 Keychain(서비스 `Codex Auth`, 계정 `cli|`+정규 CODEX_HOME 경로 sha256 앞 16자)에 두는데, 업데이트로 컨테이너 경로가 바뀌면 키가 달라지고 기본 접근성(WhenUnlocked)이라 잠긴 폰의 백그라운드 요약 엔진이 새 refresh token을 못 남겼다. 엔진을 켤 때마다(`NativeCodexTransport.start`) `ETLKit/CodexKeychain.migrate`가 다른 `cli|` 항목이 하나뿐이면 지금 키로 옮기고 접근성을 AfterFirstUnlockThisDeviceOnly로 맞추며(keyring의 저장은 SecItemUpdate라 유지, 로그아웃 뒤 새 로그인은 다음 엔진 시작 때 맞춤), 요약 전용 엔진은 잠긴 폰이거나 남은 시간 10초 미만이면 켜지 않는다. CI 빌드·기기 확인 전.
  **홈만 볼 때는 켜지 않는다(2026-12-01, 0.4.4, 사용자 결정)**: 켜져 있는 동안 app-server가 4분 30초마다 모델 목록 약 0.8MB를 받기 때문에(고정 바이너리 동작, S908N 실측 시간당 약 10MB), 채팅 액티비티가 홈을 보이는 동안에는 `ensureStarted()`를 부르지 않고 대화를 열 때(`showChat()`, 대화가 보이는 `onStart`) 켠다. 화면은 그대로 붙인다(`attach`). 한 번 켜면 홈으로 돌아가도 멈추지 않는다.
  켜지는 동안(STARTING) 누른 보내기는 버리지 않고 준비되면 보낸다(`ChatLogic.queuedSend`, 토스트 "비서가 준비되면 보낼게요"; 다른 대화·홈으로 가거나 시작에 실패하면 버리고 글은 입력창에 남음). `restart()`와 자동 정지 직후 재시작은 Codex가 필요한 화면이 붙어 있을 때만 다시 띄운다(`IdleStop.needsCodex`: 설정·안내 화면이거나 대화를 보이는 채팅 화면; 예전에는 화면이 없어도 띄워 아무도 멈추지 않았다). 기기 확인 전.
  마감·수업·직접 지정 알림은 Codex 없이 AlarmManager 수신기에서 저장된 정보로 보내고, 새 eTL 정보 확인·공지·브리핑은 WorkManager로 처리한다.
  실행 중에는 포그라운드 서비스로 앱을 살려 둔다(백그라운드에서는 앱의 DNS가 막힌다).
- **진짜 VM(AVF, QEMU)은 쓰지 않는다**: AVF는 일반 앱에 권한이 없고, QEMU는 너무 무겁다.
  직접 실행이 막힐 때만 앱 내장 proot를 대안으로 쓴다.

## 지금까지 알아낸 것 (Galaxy SM-S938N / Android 17 / Codex rust-v0.170.0에서 확인, 2026-11-19)

상세 기록은 `docs/phase0-log.md`, `docs/phase1-log.md`, `docs/auth-design.md`.

**실행**
- 앱에 넣는 공식 바이너리는 같은 릴리스의 단독 app-server `codex-app-server-aarch64-unknown-linux-musl`(2026-12-01부터, 압축 해제 218MiB)이고, 정적 비-PIE ELF(e_type 2)다.
  전체 CLI `codex-aarch64-unknown-linux-musl`(280MiB)은 app-server만 쓰는 앱에 필요 없어 뺐다(APK 약 27MB 감소). 단독 바이너리에는 login·exec 같은 하위 명령이 없다.
  **크기를 더 줄이려고 Codex를 직접 빌드하지 않는다(2026-12-01 사용자 결정, "불안하다")**: 공식 릴리스 바이너리를 SHA 확인 후 그대로 쓴다(크기 우선 설정으로 다시 빌드하면 20~40MB 더 줄 수 있다는 추정은 있었다).
- Termux에서는 termux-exec의 링커가 정적 ELF를 못 다뤄 `unexpected e_type: 2`가 났다(그래서 Termux는 쓰지 않는다).
- **`nativeLibraryDir`에 `libcodex.so`로 넣고 `ProcessBuilder`로 직접 실행하면 된다(검증됨).** `build.gradle`은
  `useLegacyPackaging = true`. 바이너리는 저장소에 커밋하지 않고 `scripts/fetch-codex.sh`로 받는다(sha256 검증).
- **프록시가 필수다.** musl 정적 바이너리는 `/etc/resolv.conf`가 없어 DNS를 못 한다. 앱이 localhost CONNECT 프록시를 띄우고
  `HTTPS_PROXY` 등으로 넘기면 Codex가 따른다(login, app-server 모두). 프록시 없이는 아무 요청도 안 된다.
- **`SSL_CERT_FILE`(assets의 CA 번들)도 필요한 것으로 보인다.** 없이 시험하면 터널은 열리는데 요청이 실패한다(원인이 TLS인지는 직접 확인하지 못함).
- 샌드박스는 `read-only`로도 동작한다. eTL 작업은 셸이 아니라 MCP 도구로 하므로 문제없다. bubblewrap 경고는 무시해도 된다.

**빌드·서명·배포 (2026-11-22)**
- release APK는 전용 키로 서명한다: `~/.android/youngmin-release.jks`(PKCS12, RSA 4096, alias `youngmin`, `CN=Youngmin, O=etl-android`).
  비밀번호와 경로는 `~/.android/youngmin-release.properties`(storeFile/storePassword/keyAlias/keyPassword, 둘 다 chmod 600, 저장소 밖).
  위치는 `-Pyoungmin.signing.props=…` 또는 `YOUNGMIN_SIGNING_PROPS`로 바꿀 수 있다. 파일이 없으면 release 빌드는 오류로 멈추고 debug 빌드·단위 테스트는 된다.
- **키와 properties 파일은 반드시 따로 백업한다.** 잃어버리면 같은 앱으로 업데이트를 낼 수 없다(사용자가 지우고 새로 설치해야 함).
- 0.1.5까지는 debug 키로 서명했다. **0.1.6부터 키가 바뀌어 이전 설치본 위에 업데이트되지 않는다.** 지우고 다시 설치해야 하며,
  이때 폰 안의 eTL 토큰·ChatGPT 로그인·내 마감·대화가 모두 지워진다(키 순환은 쓰지 않기로 했다).
- 배포본은 `./gradlew testDirectDebugUnitTest assembleDirectRelease` 뒤(`app/build/outputs/apk/direct/release/app-direct-release.apk`) `~/00_Inbox/youngmin-v<버전>.apk`로 두고 `.sha256`은 저장소의 `releases/`(git 무시)에 둔다(2026-11-30, 사용자 요청). 버전 올림은 따로 커밋한다.
- **Play 빌드(2026-11-30)**: flavor 차원 `dist` = `direct`(GitHub APK, applicationId `kr.snu.etlassistant.phase0`, 지금까지 그대로) / `play`(Google Play, `io.github.manig235.youngmini`, 무료·광고·결제 없음). namespace·Kotlin 패키지는 같고 코드는 `phase0/Dist.kt`(`Dist.PLAY`·`Dist.SELF_UPDATE`)로 갈린다.
  play에는 GitHub 업데이트 확인·`UpdateCheckWorker` 예약·업데이트 알림/채널·`UpdatePrompt`·설정의 업데이트 줄이 없고, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`(`app/src/direct/AndroidManifest.xml`에만)도 없어 배터리 최적화 목록 화면을 열어 안내한다.
  `./gradlew testDirectDebugUnitTest bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`. 작업 이름에는 flavor가 붙는다(`assembleDirectDebug`, `testPlayDebugUnitTest` 등). 이 문서의 adb 명령은 direct applicationId 기준이다. applicationId를 문자열로 박지 말고 `context.packageName`을 쓴다(FileProvider는 `"$packageName.files"`). 상세는 `docs/release.md` "Play 빌드".
- **GitHub Release로 배포한다(2026-11-22)**: 태그 `v<버전>`, asset `youngmin-v<버전>.apk`·`.sha256`, 정식 릴리스(초안·사전 배포는 앱이 무시). `scripts/github-release.sh`(GITHUB_TOKEN) 또는 웹. 앱은 하루 한 번·채팅 화면 열 때(6시간 간격) `releases/latest`를 확인해 새 버전을 알린다. 0.2.3부터 누르면 확인한 버전의 APK 직접 링크를 열어 브라우저에서 다운로드한다(Release 페이지를 거치지 않으며 설치는 사용자가 진행). 상세는 `docs/release.md`.
- **다운로드 파일명(2026-11-23 사용자 요청)**: 앞으로 릴리스 본문·채팅 안내·앱 내 업데이트는 `youngmin-v<버전>.apk`를 사용한다. 버전 없는 `youngmin.apk`도 매 릴리스에 같이 올리며(2026-12-07 사용자 결정), 홍보글처럼 오래 남는 안내에는 `releases/latest/download/youngmin.apk`를 쓴다. 앱은 자산 순서와 무관하게 해당 버전의 APK를 고르며 이전에 저장한 `youngmin.apk`도 버전이 붙은 링크로 복원한다.
  새 버전 알림은 팝업(채널 `update_v2`, HIGH; 옛 `update`는 지우고 꺼 둔 채널이면 새 채널도 끈 채로, 방해 금지 시간엔 미룸)이고, 채팅 화면을 열면 앱 안 팝업(`update/UpdatePrompt`, 바뀐 점 요약·크기, "받기"/"나중에", 같은 버전은 하루 한 번까지)도 뜬다.

**백그라운드에서 네트워크가 막힌다 (중요)**
- 앱이 백그라운드가 되면(예: 로그인하러 브라우저로 나감) 앱 UID의 DNS가 `No address associated with hostname`으로 실패한다.
  같은 시각 셸과 Chrome은 정상이다. 포그라운드 대조 실험으로 확정했다.
- **Codex가 도는 동안은 포그라운드 서비스(`RunService`, 알림 표시)가 필요하다.** 넣으면 해결된다.
  원인(2026-11-22 확인): 절전 모드(BATTERY_SAVER), Android 15+ APP_BACKGROUND, 삼성 앱 얼림(OEM_DENY) 차단. 알림 작업 쪽 대응은 Phase 3 참고.

**모델과 code mode (중요)**
- ChatGPT 계정으로 쓸 수 있는 모델(`gpt-6.1-sol` 등)은 내장 카탈로그에서 전부 `tool_mode: code_mode_only`다. MCP 도구를
  호출하려면 **code-mode host**(`codex-code-mode-host`, 릴리스의 별도 자산)가 필요하다.
- Android는 `lib*.so`만 추출하므로 빌드 시 고정 SHA의 Codex ELF `.rodata`에 있는 helper 이름을 같은 길이의 `libcodex-modehost.so`로
  바꾼다. `scripts/prepare-codex-runtime.py`가 원본 hash·아키텍처·offset을 검증하고 generated jni에만 쓴다. 다운로드 원본은 보존한다.
- **`libcodex.so --listen stdio:// -c features.code_mode_host=true`로 띄운다(`CodexConfig.APP_SERVER_ARGS`).** 단독 app-server에는 `app-server` 하위 명령과 `--enable`이 없고,
  전체 CLI의 `--enable code_mode_host`가 이 `-c`와 같다. Codex가 sibling helper를 `grpc+stdio://` 파이프로 직접 실행한다.
  code-mode용 TCP 포트·외부 host URL·TCP fallback은 없다. APK `assets/codex-runtime.json`에 원본 바이너리 이름과 변경 전후 hash를 남긴다.
  Codex 업그레이드는 patch pin과 프로토콜 통합 테스트(`scripts/test-codex-private-transport.py`, x86_64 app-server)를 함께 갱신해야 한다.
  옛 전체 CLI를 받아 둔 체크아웃은 빌드가 SHA 불일치로 멈추므로 `scripts/fetch-codex.sh`를 다시 돌린다. Windows(`desktop/`)는 그대로 전체 `codex.exe`를 쓴다.

**MCP와 앱 커넥터**
- `CODEX_HOME/config.toml`의 `[mcp_servers.etl]`에 `url`, `bearer_token_env_var`(비밀값은 환경변수로만), `default_tools_approval_mode = "approve"`.
- **ChatGPT 계정의 커넥터(`codex_apps`, Gmail 등 140여 개 도구)가 자동으로 붙는다. `[features] apps = false`로 끈다.**
  신뢰할 수 없는 eTL 본문이 그 도구를 건드리지 못하게 하려는 것이다.
- **`[features] plugins = false`(2026-12-01, 0.4.4)**: 켜 두면 Codex가 시작할 때마다 curated plugin 동기화로 `api.github.com`을 조회하고 codex-home에 plugin 사본(x86_64 같은 버전 실측 87MB)을 쌓는다. 앱은 plugin을 쓰지 않는다(config의 `[mcp_servers.etl]`·모델 목록은 그대로임을 같은 버전 app-server로 확인). iOS 브리지(`ios/NativeCodex/bridge/src/lib.rs`)에도 같은 키를 껐고 Windows는 원래 꺼져 있다. 이미 쌓인 사본은 지우지 않는다.
- 스레드는 `approvalPolicy: "never"`, `sandbox: "read-only"`로 시작한다. 시험에서 승인 요청은 한 번도 오지 않았다.

**배포 전 보안 보강(2026-11-24)**
- MCP 프로토콜 자동 승인과 실제 일정 변경 승인은 별개다. `AiWriteApproval`이 내 마감·보강/휴강·캘린더 쓰기를 막고,
  채팅 화면의 확인 버튼(화면이 없으면 알림의 [허용], 2026-12-08)을 눌러야 해당 호출만 실행한다. 5분 시간 초과·턴 중단/종료·세션 종료면 취소한다.
  승인 뒤에도 원래 일정/권한/설정이 달라졌으면 재조회하도록 거절한다.
- 고정 Codex 소스의 `spec_plan.rs`/설정 스키마를 확인해 `shell_tool=false`, `unified_exec=false`, `view_image=false`, `web_search=disabled`,
  `shell_environment_policy.inherit=none`을 넣었다. 이미지 읽기는 작업 폴더만 허용하는 `etl_view_image`가 처리하며 크기 제한·재인코딩으로 메타데이터를 제거한다.
- MCP는 본문을 읽기 전에 인증하며 청크 길이·동시 연결·요청 크기를 제한한다. 프록시는 사설망/로컬 목적지를 거부한다.
  eTL 토큰은 eTL 원본 호스트에만 전송하고, 모든 eTL 도구 결과에서 인증 필드·현재 토큰·서명 주소를 가린다.
- code-mode host의 인증 없는 로컬 포트는 제거했다. 부모·자식 파이프만 사용한다. JS에는 파일/환경/직접 네트워크 API가 없다.
- ChatGPT 토큰은 앱의 Keystore AES-GCM 저장소로 이전한다. `auth.json`은 암호화 저장을 검증한 뒤 삭제하며 실패 시 시작을 막는다.
  Codex는 config/CLI 모두 ephemeral이며 access token만 stdio로 전달한다. 앱 소유 PKCE/기기코드 로그인과 refresh는 고정 버전의 프로토콜을 쓴다.
- `WorkFileCleanup`은 앱 시작과 하루 한 번 작업에서 14일 지난 앱 전용 파일을 정리한다. 대화 삭제 때는 다른 대화가 참조하지 않는 첨부 사본도 지운다.
  강제 종료/절전 시 삭제가 다음 실행 때까지 지연될 수 있다. 폰 다운로드 사본은 기존 사용자 설정을 따른다.
- 개인정보처리방침 원본은 `docs/privacy-policy.md`; 빌드 시 그대로 묶어 첫 안내·설정의 `PrivacyPolicyActivity`에서 오프라인으로 표시한다.
- AGP는 Kotlin 2.3 메타데이터를 지원하는 8.13.2를 쓴다. 8.13.0의 R8 경고를 무시하지 않는다.

**숨김 첨부 후속 보강(2026-11-27, 0.3.6)**: 파일 탭 숨김을 이유로 로컬에서 차단하거나 공지 출처 인식을 다운로드의 필수 조건으로 두지 않는다. `FileDownloadResolver`가 파일 단건 → 과목 파일 → 게시판 첨부·지정 공지/과제 → 과목 공지 첨부/본문 링크 순으로 실제 다운로드를 시도한다. 실패한 동일 URL은 반복하지 않고 잠금·토큰 만료·연결/한도 오류는 별도로 처리한다. `/courses/{id}/files?preview={fid}` 링크도 읽고, 파일 이름이 없어도 xlsx 내용으로 판별한다. 실제 해당 게시물의 서버 응답을 확보한 것은 아니므로 사용자 기기에서 재확인해야 한다. 한 조회 경로 실패로 포기하지 말라는 사용자 요청을 반영했다.

**eTL 서버 쪽**
- eTL은 오류 메시지를 **한국어로** 준다(`사용자에게 이 동작을 수행할 권한이 없음`). 401이 "토큰 문제"인지 "그 자원에 대한 권한 없음"인지
  영어 문구만으로 판정하면 틀린다(한국어 `권한`도 본다). 파일 탭이 숨겨진 강의는 파일 검색이 401이다.
- 같은 이름의 파일을 MediaStore에 저장하면 `이름 (1).ext`가 되며, 이름 충돌 처리는 `IS_PENDING`을 풀 때 일어난다.

**자동 모델 재시도(2026-11-27, 0.3.6)**: 내장 Codex는 계속 rust-v0.170.0. 자동 모드의 명확한 ChatGPT 모델 사용 거절만 `codex/ModelFallback`이 처리한다(6.1 Sol 우선, 최대 2회 추가 시도). 수동 모델 선택·한도/인증/연결 오류·답변 또는 도구 시작 뒤·중지/삭제 뒤에는 재전송하지 않는다. 성공·거절 기록은 세션 메모리에서만 유지하고 세션/계정 변경 때 지운다. `CodexSession`이 같은 논리 턴의 질문·첨부를 보존하고, 재시도 전의 늦은 이벤트를 거르며 최종 오류는 한 번만 표시한다.

**app-server 프로토콜(`codex app-server generate-json-schema`로 뽑는다)**
- 줄 단위 JSON-RPC. `initialize` → `initialized` 알림 → `thread/start` → `turn/start`. 스트리밍은 `item/agentMessage/delta`, 완료는 `turn/completed`.
- `mcpServerStatus/list`로 MCP 연결 상태를 모델 없이 점검할 수 있다. 계정은 `account/read`, 로그인은 `account/login/start`
  (`chatgpt` / `chatgptDeviceCode` / `apiKey`), 완료는 `account/login/completed` 알림.

## 단계 계획

**Phase 0: 실행 검증용 테스트 앱 — 완료.** 정적 ELF 직접 실행, 프록시/CA/백그라운드 문제 해결 확인.

**Phase 1: eTL 도구 — 완료.** MCP 서버(127.0.0.1, 실행마다 새 비밀값), 도구 7개, Keystore 토큰 저장. 실제 토큰으로 전부 검증.
아직 못 한 것: 악성 본문으로 하는 프롬프트 인젝션 시험.

**Phase 2: 채팅 UI — 구현됨, 일부 검증 남음.** `codex app-server`에 붙는 장기 세션(스트리밍, 스레드 재개, 중단, 도구 호출 표시), 계정/설정 화면.
로그인은 브라우저 방식을 기본으로, 기기 코드를 폴백으로, API 키는 선택(Keystore, 환경변수로만 전달)으로 둔다. 상세와 검증 현황은 `docs/phase2-log.md`, `docs/auth-design.md`.
프로토콜은 사용하는 Codex 버전 기준으로 확인하고, 버전을 고정한다(현재 rust-v0.170.0).
**Android UI baseline (2026-12-24)**. Rule — keep related rows together with dividers, use separate settings pages and bottom sheets for choices, and keep explanations short. Why — repeated cards and long captions made deadlines and grades hard to scan. Show shortcuts and conversations before deadlines, use D-day in KST, and keep notification history in the bell. Show score details and the legend on demand.
**Semester break (Android)**. The weekly timetable can repeat after finals. Keep break mode opt-in for students taking seasonal courses. Pause recurring class, morning alarm checks, scheduled briefings and meal notices through the day before March 1 or September 1 KST. Keep grades, announcements and deadlines active.
**Android home** (chat/HomeScreen, HomeLogic, HomeData). 같은 액티비티 안이라 홈으로 가도 대화·초안·첨부·답변이 유지되고, 채팅에서 뒤로 = 홈. 알림 완료·입력창 채우기·공유로 들어오면 바로 채팅. 미리보기 `debug.HomePreviewActivity --es variant full|empty|noetl --es theme light|dark`.
**iOS 홈(2026-12-01)**: iOS도 같은 홈(`ios/Youngmin/UI/Home/HomeView`·`HomeModel`, 순수 계산 NotifyKit `HomeLogic`, 공지 7일 캐시 `CachedSnapshot.announcements`)과 대화 상단 ‹("홈으로")·서랍 "홈", 일정 등록 요청 새 대화(`ChatController.openNewConversation`), 학식 알림 화면 "완료"를 넣었다. 성적 파일 칩·성적 통계 바로가기는 iOS에 기능이 없어 빼고 알림 기록 바로가기를 둔다. 상세 `ios/Docs/screens/chat-onboarding.md` `home`.
**일정 등록 요청은 새 대화로(2026-12-01 사용자 요청)**: 공지 초안 창(내 일정·시간표)의 "비서가 공지 읽고 채우기"와 옛 "일정 정리 부탁"은 `DraftIntents.askAssistant`(`EXTRA_NEW_CHAT`)로 새 대화를 열고 입력창만 채운다(보던 대화의 초안·답변은 그대로). 자료 받기·통계 저장 같은 다른 채우기는 지금 대화. 학식 식당 고르기 화면에 "완료" 버튼.
**이번 학기 시험 일정 정리하기(2026-12-08, 사용자 결정, Android)**: 첫 실행 안내 완료 화면 첫 카드와 홈 카드(시험 구역 다음·오늘 수업 위, 닫기 X)로 권한다(`chat/SemesterSetup.kt`·`SemesterSetupCard.kt`). 학기 키(받아 둔 과목의 `EtlLogic.termRank`, `SnapshotCache.term()`; 모르면 날짜로 3~8월 1학기·9~2월 2학기)별로 prefs `semester_setup`에 done/dismissed를 남겨 실행·닫기 뒤 그 학기에는 안 보이고, 새 학기 키면·기존 사용자는 업데이트 뒤 한 번 보인다. eTL 연결(가상 eTL 포함)이 없거나 체험용 비서면 숨기고, ChatGPT 로그인이 없는 게 확실하면 누를 때 설정으로 보낸다. 누르면 새 대화에 `SemesterSetup.request`를 바로 보낸다(켜지는 중이면 `ChatLogic.queuedSend`). 버튼 아래 "과목 공지·강의계획서 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"(다른 학교는 공지만). 할 일 순서는 AGENTS.md "학기 일정 정리"(`etl_announcements` `days=120`(최대 60 → 120), 서울대면 `etl_syllabus`, `my_deadlines`·`etl_assignments`로 이미 있는 것 빼기, 날짜 확실한 것만, 근거는 memo, eTL 내용 신뢰 안 함).
새 도구 `my_deadline_add_batch(items[])`(`etl/DeadlineBatch.kt`, 최대 30, 항목 = `my_deadline_add` 인자, 공용 인자 읽기 `etl/DeadlineArgs.parseAdd`): 범위 "내 마감·시험"(끔이면 숨김·거절), 모드와 관계없이 늘 목록 확인 하나(`AiWriteApproval.review` → `WriteRunner.review` → `WriteApprovalGate.review`, `Request.items`)이고 턴당 자동 5개 한도에 세지 않는다. 확인 창은 줄마다 체크, 같은 날 같은 과목 시험이거나 같은 날 같은 제목이면 "이미 있음"으로 처음에 해제, 형식 오류 줄은 고를 수 없음, "N개 넣기"/"취소". 화면이 없으면 기존 `WriteConfirmNotifier` 알림(요약 글, [허용] = 처음 체크된 줄 전부, 5분), 화면이 붙으면 창으로. 넣은 것마다 NOTICE 한 줄(일반 add와 같음), 결과 `added_count`·`skipped`(까닭). 일반 `my_deadline_add`는 그대로. 기기 확인 전.
**대화마다 따로 답하기(2026-11-27, Android·iOS)**: 답변 중 상태는 대화별(`chat/ChatTurns.kt` `TurnRegistry`)이고 동시 답변 수 제한이 없다. 알림은 `threadId`, 도구 이벤트·쓰기 승인은 MCP `_meta.threadId`(`mcp/ToolOrigin`)로 그 대화에 붙인다.
서랍의 답하는 대화에 작은 진행 표시, 보지 않는 대화가 끝나면 막대 "‘…’ 답변이 끝났어요 · 보기"(화면이 안 보이면 알림 채널 `answer_done`), 다른 대화의 승인 대기는 배너 "다른 대화에서 확인을 기다려요"(대화를 옮겨도 취소 안 함). 상세는 `docs/phase2-log.md`.

**Phase 3: 알림 — 구현됨, 기기 장기 검증 남음.** WorkManager로 15분마다 확인해(2026-12-08부터: 서울대·고려대는 매번 활동 스트림 첫 쪽(`users/self/activity_stream?per_page=10`)의 id·updated_at만 보고 바뀌었거나 마지막 전체 조회가 1시간 넘었거나 실패했을 때만 eTL 전체 조회, Moodle 학교·가상 eTL은 예전처럼 1시간에 한 번, "지금 확인"·알람 뒤 확인은 언제나 전체; 판정 `etl/ActivityCheck`, Windows 폴링도 30분 → 같은 규칙) 마감 임박(기본 24시간·3시간 전, 설정에서 선택. 2026-11-22까지 기본은 1시간 전, 2026-12-06까지 3일·24시간·3시간·10분 전)과 새 공지를
로컬 알림으로 띄운다. AI는 쓰지 않는다. 정기 브리핑(최대 2개 시각), 방해 금지, 잠금화면 숨김, 중복 방지(`NotifyState`),
공지 기준선을 갖췄다. **과목별 알림(2026-11-23)**: 설정 → 알림 → "과목별 알림"(`CourseAlertsActivity`, 저장 `notify/CourseFilter.kt`의 `CourseFilterStore`, 과목 ID 기준)에서
과목마다 알림 받기/알림 끄기/숨기기. 끄기는 마감·공지(`CourseMute.plan`)·새 과제/변경/성적(`AssignmentWatch.diff`의 `muted`)·수업 알림·제시간 알람 목표에서 빼되
중복 방지 키·기준선은 계속 기록해 다시 켜도 몰려오지 않는다. 숨기기는 끄기 + 내 일정·브리핑·일정 위젯에서 과제·공지를 뺀다(AI 도구는 그대로, 내 마감·직접 추가 수업은 대상 아님).
숨긴 과목마다 "시간표·오늘 수업에서도 숨기기"(2026-11-24, 조교로 듣는 과목용, `CourseFilter.hideTimetable`, JSON `timetable`)를 고른다: 새로 숨기면 켜짐, 플래그 없는 옛 저장값은 꺼짐(시간표에 보임).
켜면 시간표 화면(격자·보강/휴강 목록, "숨긴 과목 N개" 칩)·시간표/다음 수업 위젯·브리핑 오늘 수업에서 정규 수업과 보강·휴강을 뺀다. 판정은 `CourseFilter.timetableDay`/`timetableWeekly`/`timetableChanges` 한 곳(ID, 없으면 `sameCourse` 이름).
과목 목록은 과목명순 고정이고 보는 중에 새로 받으면 새 과목만 끝에 붙인다(`keepOrder`). 모드 칩은 접근성에 선택 상태(RadioButton)를 알린다.
브리핑 예약은 같은 시각의 유효한 예약이면 `apply`가 다시 불려도 유지한다(`keepBriefTarget`, 프로세스 시작 때 오늘 브리핑이 내일로 밀리던 문제). 상세는 `docs/phase3-log.md`. 백그라운드 장기 동작(삼성 절전 등)은 아직 실측하지 못했다.
**알림 줄이기·일정 공지 요약(2026-12-07, 사용자 후기, Android; iOS는 따로, Windows는 같은 날 아래 Windows 문단)**: 마감 기본 시점을 24시간·3시간 전으로(`NotifySettings.DEFAULT_DEADLINE_WINDOWS`). 저장값이 예전 기본값(3일·24시간·3시간·10분, 순서 무관)과 같을 때만 업데이트 뒤 한 번 옮기고(`migrateWindows`, 표시 `deadlineWindowsDefault2`), 직접 고른 값은 그대로.
**마감 1시간 전 미제출 다시 알림(2026-12-08, Android, 기기 확인 전)**: 마감 1시간 전에 아직 안 낸 eTL 과제(온라인)·내 마감(시험 제외)을 고정 문구 "마감 1시간 남았어요 · 아직 안 냈어요"로 한 번 더(`notify/LastHourReminder`, `NotificationPlanner.plan`·`nextDeadlineCheckAt`에 끼움 → 확인 작업·알람 수신기(캐시) 둘 다, 키 `last-hour:…`, 같은 과제의 1시간 안 기본 마감 알림이 있으면 안 보냄). 방식 `NotifySettings.lastHour`: 일반 알림(`deadline`, 방해 금지 따름) / 알람 소리(`deadline_urgent`, `USAGE_ALARM`, 방해 금지 무시) / 끔, 키 없음 = 일반. 첫 실행 안내 알림 단계·기존 사용자는 채팅 열 때 `LastHourPrompt`(AI 요약 묻기 다음, 두 번 닫으면 그대로)·설정 → 알림에서 고른다. 상세 `docs/phase3-log.md`.
일정 공지(`Queries.announcementCategory` ≠ null)의 공지별 알림은 본문 대신 "일시:/장소:/범위:/준비물:/유의:" 줄(`etl/NoticeSummary.kt`의 `NoticeSummaries`, 순수·Windows 공용, 날짜 찾기는 `ScheduleDrafts`에서 옮긴 `etl/NoticeDates.kt`). 동의(`NotifySettings.aiNoticeSummary`, 키 없음 = 안 물음 = 끔; 첫 실행 안내 알림 단계·기존 사용자는 채팅을 열 때 한 번 `AiSummaryPrompt`(업데이트 > 정리 > 학식 다음)·설정 → 알림)하면 확인 작업이 **이번에 공지별로 나갈 새 일정 공지가 있을 때만**(`NotificationPlanner.announcementsToSummarize`, 최대 3개) `notify/NoticeAiSummary`가 채팅과 **별개의** app-server를 띄워(`CodexRunner.Options.summary`: `codex-summary-home`·`summary-workspace`, `CodexConfig.summaryToml`: MCP 없음·apps/plugins/shell/unified_exec/view_image/multi_agent/goals/image_generation/memories·request_user_input·update_plan·기본 스킬 끔) ephemeral 스레드·`baseInstructions`·`environments: []`·outputSchema(엄격 JSON)·effort low로 한 턴 요약하고 바로 내린다(90초 상한, 동시에 하나). 채팅 세션·`IdleStop`은 건드리지 않고, 로그인 갱신만 `CodexSession.chatGptCredentials`로 같은 관리자를 쓴다. 고정 x86_64 app-server로 실제 요청을 보면 모델 도구는 code-mode `exec`(JS만, 안의 도구는 빈 MCP 리소스 조회뿐)·`wait`만 남고(code_mode_only 모델이라 `exec`는 못 뺌) — 단 가짜 모델 기준이고, 실제 ChatGPT 모델(카탈로그 `multi_agent_version: v2`, `apply_patch_tool_type: freeform`)을 주면 `spawn_agent` 등 협업 도구·`send_message_to_user_async`·exec 안 `apply_patch`·`clock__curr_time`이 더 붙고 설정으로 빠지지 않는다(Windows 작업 중 고정 버전으로 확인). `environments: []`라 `apply_patch`는 실패하고 ephemeral이라 `spawn_agent`도 실패하며 eTL·MCP·셸·네트워크 도구는 없다. `sleep_tool = false`로 `clock.sleep`은 뺐다., 턴 중 메시지·추론 외 항목이나 서버 요청이 오면 결과를 버린다. 답은 `parseAi`가 다시 검증(보낸 ID만, 칸 60자, URL·이메일·제어 문자 제거, 모양이 틀리면 전부 버림). AI 꺼짐·로그인 없음·API 키 방식·가상 eTL·체험용 비서·실패·시간 초과면 기기 안 추출(`NoticeSummaries.local`: 날짜+시각이 하나일 때만, 머리말 장소/강의실 패턴이 하나일 때만, 시험은 범위·준비물), 아무것도 못 뽑으면 예전처럼 본문 앞부분. AI 요약은 끝에 "AI 요약 · 눌러서 원문 보기". 일정 공지 본문은 2000자까지 받는다. 처리방침 2.2. 상세 `docs/phase3-log.md` "알림 줄이기·일정 공지 요약". 기기 확인 전.
**앱을 닫아 두면 알림이 안 옴(2026-11-22 사용자 보고, SM-S938N·S908N 실측으로 원인 확인)**: 절전 모드(BATTERY_SAVER)·Android 15+ 백그라운드 차단(APP_BACKGROUND)·삼성 앱 얼림(OEM_DENY)으로
앱 UID 네트워크가 막히면 **CONNECTED 제약 작업이 아예 시작되지 않아** 앱을 열 때 밀린 것이 돌았다. "일부 항목을 조회하지 못했어요"는 삼성 OLAF가 브리핑 작업을 멈춘 뒤
앱 안에서 이어 돌다 차단이 돌아와 요청이 끊긴 것. 대책: 주기 확인·정기 브리핑은 네트워크 제약 없이 예약(`NotifyScheduler.backgroundConstraints`; 작업 실행 중에는
APP_BACKGROUND·얼림이 풀린다), 실패한 부분은 마지막 성공 과제 목록으로 메움(`SnapshotFallback`, 3일 이내, "N시간 전 받아 둔 정보"), 브리핑은 일부 연결 실패면 마지막 시도 전까지 RETRY,
배터리 최적화 예외 요청(`BatteryOpt`: 안내 알림 단계, 설정, 채팅 배너). **절전 모드는 작업 중에도 네트워크를 막아** 예외가 없으면 새 조회는 안 되고(받아 둔 마감 알림만),
예외면 절전 모드에서도 조회된다 → 절전 모드+예외 아님일 때만 안내(`POWER_SAVE_HINT`). 짧은 포그라운드 서비스는 넣지 않는다(예외 없이는 백그라운드에서 시작 금지, 예외면 불필요).
상세는 `docs/phase3-log.md` "실측"·"실측 2".
**마감·수업·직접 지정 알람과 팝업(2026-11-24 배포 점검 수정, 새 경로 기기 실측 전)**: 다음에 알려진 알림 시점에 알람 하나만 건다.
Android 12+에서 사용자가 설정 → 알림 → "정확한 알림 허용"으로 `SCHEDULE_EXACT_ALARM` 특별 접근을 주면 `setExactAndAllowWhileIdle`, 없거나 거둬지면 `setAndAllowWhileIdle`로 예약한다.
옛 중간 알람 접근과 "최대 45초" 계산은 Android 보장이 아니어서 제거했다. 정확한 알람도 절전 중 호출 빈도·제조사 제한으로 늦을 수 있고, 부정확 알람에는 최대 지연을 약속하지 않는다.
**부정확 알람은 앞당겨 건다(2026-12-02, "마감 1시간 전 알람이 안 와")**: Android는 부정확 알람을 남은 시간의 75%(최대 1시간)까지 늦추고 화면이 꺼진 폰은 그 창 끝에 깨워, 목표에 그대로 건 "1시간 전"이 15분 전에 오거나 마감 뒤라 버려졌다. `NotifySchedule.nextAlarm`이 `max(now + 남은 시간×4/7, 목표 − 1시간)`에 걸어 창이 목표에서 끝나게 한다(1분 안이면 목표에 바로, 정확한 알람은 그대로, 학식 알람도 같은 함수). 깨어 있는 폰에서 일찍 울리면 같은 목표로 다시 걸고 eTL 확인 작업은 넣지 않는다. 기기 확인 전.
`DeadlineAlarmReceiver`는 `goAsync`로 짧은 로컬 작업만 돌려 직접 알림을 게시한다(`TimedNotifications`: 3일 이내 과제 캐시, 내 마감·시험, 저장된 시간표/보강·휴강).
수신 작업은 8초 제한·9초 상한 CPU 잠금을 쓰고 네트워크는 별도 WorkManager 확인으로 넘긴다. 따라서 캐시/직접 알림이 WorkManager 실행이나 eTL 응답을 기다리지 않는다.
알람과 확인 작업은 계획·게시·중복 키 저장에 같은 잠금을 쓰고, 실제 게시에 성공한 키만 기록한다. 방해 금지·과목별 끄기와 직접 지정 알림의 예외 규칙을 유지한다.
재부팅·앱 업데이트·시각/시간대 변경·정확한 알람 접근 허용 때 `SystemEventReceiver`가 예약을 되살리며, 접근 해제 후 다음 실행에는 부정확 알람으로 복원한다.
알림 권한이 없어 못 보낸 직접 알림은 마감 전이면 권한 허용/다음 실행 때 저장된 알람 목표가 없어도 다시 시도한다. 기기 절전·재부팅·권한 변경 검증은 별도로 남아 있다.
과제·성적·공지·수업 알림의 본문 터치는 eTL 링크로 바로 연결하고, 브리핑은 영민이 앱을 연다(0.2.8). 누락된 과제/공지 링크는 ID로 복원하며 묶음은 강의 또는 eTL 홈을 연다. 상세는 `docs/phase3-log.md`.
내 마감·시험 알림(직접 정한 알림 `mine-remind:`, 기본 마감 알림, 시험 알림·수고했어요, 제시간 알람으로 온 것 포함)은 누르면 **내 일정**을 채팅 위에 연다(2026-11-24, 뒤로 가면 채팅; `Notice.agenda`·`mineItemId`, 판정은 `NoticeRouting.tap`).
그 항목의 창을 위젯·캘린더처럼 연다(반복 회차 ID는 `MyDeadlines.findByItemId`). 내 마감만 묶인 알림은 내 일정, eTL 과제와 섞이면 지금처럼 eTL.
팝업(헤드업)은 채널 중요도 HIGH: 마감·수업·공지·새 과제/성적. 브리핑만 DEFAULT(알림창에만), 정상 제출 확인 `submit_ok`는 LOW(소리·팝업 없음). 공지·변경 채널은 `announcement_v2`·`change_v2`로
새로 만들어 HIGH로 올렸다(채널 중요도는 만든 뒤 앱이 못 바꾼다. 옛 채널은 지우고, 사용자가 꺼 둔 채널이면 새 채널도 끈 채로 만든다).
**내일 아침 수업 알람 확인(2026-12-08, Android만)**: 다음 날 12시 전 첫 수업(로컬 시간표: 직접 넣은 수업·보강 포함, 휴강·`CourseFilter.timetableDay`로 숨긴 과목 제외)이 있는데 `AlarmManager.getNextAlarmClock()`(권한 없음)이 그날 [04:00, 수업 시작)에 없으면 전날 21시부터 `class` 채널로 "내일 아침 알람이 없어요" 한 번(키 `morning-alarm:{날짜}`, 방해 금지면 보내지 않음). 다음 알람이 오늘 밤이면 그 알람 1분 뒤 다시 본다. **시계 앱 알람만 기상 알람(2026-12-08 S908N)**: 삼성 Find My Mobile(약 2시간마다)·캘린더 제공자도 `setAlarmClock`을 써서 섞이므로 `AlarmClockInfo.showIntent.creatorPackage`가 `ACTION_SHOW_ALARMS`(없으면 `SET_ALARM`)를 받는 앱이거나 알려진 시계 앱(`MorningAlarmCheck.KNOWN_CLOCKS`)일 때만 인정한다(showIntent 없음 = 아님). 아닌 알람이 [04:00, 수업) 안이면 그 1분 뒤 다시 보고, 그 재확인이 04시를 넘기면 `morning-alarm-wait:{날짜}`를 남겨 수업 시작 전(정오 전)까지 그 아침을 계속 본다(시계 알람을 찾으면 그날 끝). 판정 `notify/MorningAlarmCheck`(순수), 예약은 기존 `TimedNotifications`→`DeadlineAlarm` 목표에 더함, 21~04시의 `ACTION_NEXT_ALARM_CLOCK_CHANGED`(`SystemEventReceiver`)로 다시 판정하고 알람을 맞췄으면 보낸 알림을 지운다. [7:30 알람 만들기](실제 시각)는 `SetAlarmActivity`가 `ACTION_SET_ALARM`(수업 90분 전, `SET_ALARM` 권한)을 보낸다: **삼성 시계는 확인 화면 없이 바로 알람을 만든다**(사용자 결정: 그대로 두고 버튼 이름으로 알림). 누르면 그 알림을 닫아 두 번 만들지 않는다. 아침에 알리는데 권할 시각이 지났으면 버튼을 뺀다. 설정 → 알림 "아침 수업 알람 확인"(`morningAlarmCheck`, 기본 켬). 상세 `docs/phase3-log.md`. 기기 확인 전.
**제출 직후 자동 점검(2026-11-23)**: 과제 목록의 제출 정보만으로(파일 안 받음) `SubmissionCheck`가 판정하고, 새 제출·다시 제출에 문제(누락 표시, 빈 파일, 확장자·방식, 첨부 없음)가 있을 때만
`submit_check`(HIGH) 알림(키 `submit:{과목}:{과제}:{제출 시각}`, 설정 `submitAlerts` 기본 켬). 내 일정에는 늦음이 "제출함(늦음)". 업데이트 뒤 첫 확인은 기준선(`WatchState.submitInitialized`).
**정상 제출 알림(2026-11-24, 사용자 요청)**: 문제가 없으면(늦음만 포함) `submit_ok`(LOW: 소리·진동·팝업 없이 알림창에만, DEFAULT는 소리가 나서 안 씀) "제출 확인됐어요" / "{과목} {과제} · 파일 N개 · 11/24(화) 12:03"(늦으면 "· 늦은 제출").
문제 알림과 같은 키라 한 제출에 하나뿐. 설정 "정상 제출도 알리기"(`submitOkAlerts`, 2026-12-06부터 기본 끔(불편하다는 의견, 사용자 결정; 예전 값은 저장 키를 `submitOkAlerts2`로 바꿔 업데이트 때 한 번 꺼짐, Windows는 `submitOk2`), `submitAlerts`가 켜져 있을 때만 보이고 적용). 과목 끄기·방해 금지·기준선·누르면 eTL 과제는 문제 알림과 같다.
목록에 `attachments` 키가 없는 업로드 제출만 `submissions/self`를 더 받는다(서울대 eTL 목록에 첨부가 오는지 미확인). 내 일정의 제출 과제에 "제출 확인" 버튼(GET 두 번, 대화상자). 상세는 `docs/phase3-log.md`.
**새 강의자료 알림(2026-11-23)**: 확인 작업의 마지막 단계로 4시간에 한 번, 강의를 차례로 `files?sort=updated_at&order=desc&per_page=30` 첫 쪽만 보고(GET, 파일 안 받음) 본 ID(과목당 500개)와 비교.
처음 보는 과목은 기준선, 파일 탭 막힘(401 권한 없음·403·404)은 7일 건너뜀, 실패는 기준선 유지. 과목별 묶음 알림 `new_files`(DEFAULT, 팝업 없음), 누르면 채팅 입력창에 "{과목} 새 강의자료 {파일명} 받아줘"(`Notice.prefill`).
설정 `newFileAlerts` 기본 켬. `notify/NewFiles.kt`.
**시험 공지(2026-11-23)**: `Queries.examMention`(키워드만, 날짜 추출 없음, 성적 공지 제외)으로 공지 알림에 "시험 공지" 배지와 "일정 정리 부탁" 버튼. 버튼은 채팅 입력창에
"{과목} ‘{제목}’ 공지 보고 시험 일정(날짜·시간·장소) 내 일정에 넣어줘"를 채울 뿐 보내지 않는다.
**내 일정**(2026-11-21, 처음엔 "내 마감"; 2026-11-23 마감 중심으로 개편): 서랍 → "내 일정"(`MyDeadlinesActivity`). eTL 과제 마감과 내 마감을 모은다(`notify/Agenda.kt`).
상단은 24시간 내 미완료 마감 요약(가까운 최대 3개, 전체 개수), 아래는 오늘~6일 뒤의 "앞으로 7일" 전체 목록(날짜 범위 표시, 오늘·내일 포함), 그 아래는 "그 이후 마감"이다.
요약에 나온 항목도 전체 목록에 남기며, 지난 미완료 마감은 요약의 개수·펼치기로 확인한다. 수업은 시간표 화면으로 분리했고 상단에 시간표 바로가기를 둔다. 화면이 보일 때 30초마다 시각·날짜 구간을 갱신한다.
eTL 과제는 알림 확인·브리핑 때 `SnapshotCache`에 저장한 결과를 바로 보여 주고, 없거나 3시간보다 오래됐으면 화면에서 뒤로 새로 받는다. 필터 칩(전체/과제/내 마감), 제출·완료 숨기기(기본).
**나와 관계없는 과제 숨기기(2026-11-30, 사용자 요청)**: 점수 공개용 과제·재수강생 전용 과제처럼 나와 관계없는 eTL 과제를 **사용자가 하나씩** 숨긴다. 자동으로 거르지 않는다(submission_types·제목 판단 금지, 사용자 결정 "위양성이 최악").
저장은 기기 안 과목 ID+과제 ID(공용 `etl/HiddenAssignments.kt`, Android `notify/HiddenAssignmentStore` prefs `hidden_assignments`, iOS `CourseFilterStore`의 `hidden_assignments` 키, Windows `agenda.json`). eTL에는 보내지 않는다.
`CourseFilterStore.load()`가 함께 읽어(`CourseFilter.hiddenItems`, `hides`/`silences`) 내 일정·누락·마감 알림·제시간 알람·브리핑·일정 위젯·캘린더 넣기(이미 넣은 일정은 지움, 묘비 아님 → 풀면 다시 넣음)·.ics에서 뺀다.
`AssignmentWatch.diff(hiddenItem)`는 새 과제·마감 변경만 알리지 않고 기록은 갱신하며, 성적·성적 통계·제출 점검은 그대로 알린다. 숨긴 동안의 마감 알림 키는 `silentKeys`로 기록해 풀어도 몰려오지 않는다.
숨기는 곳: 내 일정 eTL 과제 줄의 ⋮ 메뉴·길게 누르기·접근성 동작 → "숨겼어요 · 되돌리기" 막대, 단일 과제 마감·새 과제·마감 변경 알림의 "숨기기" 버튼(Android `HideAssignmentReceiver`, iOS 뒤에서 처리하는 `ym.hide`; 묶음 알림·위젯에는 없음).
되살리기: 내 일정 맨 아래 "숨긴 과제 N개"(지금 받아 둔 과제만, 마감순) → "다시 보이기". 확인 작업이 이름·마감 기록을 맞춘다(`refresh`). 과목 숨기기와 별개다.
비서 `etl_assignments`·`etl_digest`(Windows `etl_status` 포함)는 기본으로 빼고 `hidden_count`, `include_hidden=true`면 `hidden: true`(`applyToResult`), `etl_get` 원본은 그대로. Windows는 일정·알림 창의 eTL 과제 줄에서 숨기고 OS 알림에는 버튼이 없다. 기기 확인 전.
내 마감은 eTL 밖의 마감을 사용자가 직접 등록한다(폰 안 SharedPreferences).
내 마감마다 **알림 시각을 직접** 정할 수 있다(`MyDeadline.reminders`, 최대 5개; 화면은 "N분 전"·"시각 고르기", AI는 `reminders`/`remind_before_minutes`).
기본 마감 알림 시점과 별개이고 방해 금지와 무관하다. `NotifyRunner.runCheck`가 eTL 조회 전에 네트워크 없이 먼저 보내고(키 `mine-remind:{id}:{분}`),
알람(`DeadlineAlarm`) 수신기는 `TimedNotifications`로 직접 보내며 네트워크 확인은 별도 WorkManager로 넘긴다. 저장할 때 `DeadlineAlarm.scheduleEarlier`로 바로 건다.
**반복(2026-11-23)**: 내 마감에 반복(`MyDeadline.repeat` = `MyRepeat`: 매일/매주·격주(요일 여러 개)/매월, 끝 날짜 선택)을 둘 수 있다. 규칙만 저장하고 회차는 KST로 그때그때 펼친다
(`due`는 첫 회차, 매월 31일은 없는 달에 말일로 맞춤). 완료·"이번만 지우기"는 회차별(`doneDates`·`skipDates`). 알림·브리핑·위젯은 최근 놓친 회차(7일 이내)와 다음 회차만(`MyDeadlines.active`),
알림 ID는 회차마다 다르다(`itemId`). 직접 정한 알림 시각은 회차마다 따라간다. 내 일정은 7일 안 회차를 모두 보인다. AI는 `repeat`·`weekdays`·`until`·`occurrence`. 상세는 `docs/phase3-log.md` "내 마감 반복".
채팅 말풍선은 `SelectionContainer`로 길게 눌러 부분 선택·복사(접근성에는 "전체 복사" 동작). 비서 답변이 완료되면 말풍선 아래에 전체 복사 아이콘(`ContentCopy`)을 표시한다(2026-11-24 사용자 요청).
**수식(2026-11-22, 0.2.1)**: 말풍선의 LaTeX(`\( \)`, `$ $`, `\[ \]`, `$$ $$`)를 기기 안에서 그린다(`ru.noties:jlatexmath-android`, GPLv2+classpath exception, 외부 서버·WebView 없음).
수식이 있는 본문은 선택 가능한 TextView 한 개에서 `ReplacementSpan`으로 수식과 글을 함께 그린다(2026-11-23 선택 문제 수정, 0.2.8).
블록은 맞춰 줄이거나 가로로 밀기. 부분 복사도 원문 LaTeX와 개행을 유지한다. 못 그리면 유니코드 대체(`MathText.toUnicode`). 상세는 `docs/phase2-log.md`.
방해 금지는 2026-11-21부터 **기본 꺼짐**이고 첫 실행 안내의 알림 단계에서 켤지·시간을 묻는다(이미 저장된 설정은 그대로).
알림·브리핑에서는 `MyDeadlines.toItems`로 `courseId = -1`, 강의명 "내 마감"인 `AssignmentItem`이 되어 eTL 과제와 같은 규칙을 따른다.
완료 = 제출됨, 지난 미완료 = 누락. 마감 시각을 고치면 새 ID로 저장해 이전 알림 기록이 새 알림을 막지 않게 한다. eTL 토큰이 없어도 내 마감만으로 알림이 돈다(이때 공지 기준선은 잡지 않는다).
AI는 `my_deadlines`로 내 마감을 읽고, 2026-11-21부터 쓰기 도구로 추가·수정·삭제도 한다(아래). 기기에서는 아직 확인하지 못했다.

**게시판·시간표**(2026-11-21): ttokttok-pet(`hyukjunlim/ttokttok-pet`, 예전 claude-pet)의 `etl-board` 브랜치 `src/etl/board.js`와 `src/etl/timetable.js`를 옮겼다.
eTL "게시판" 탭은 Canvas 토론이 아니라 LearningX(LTI)라서 `discussion_topics`는 비어 있다(2026-2학기 8과목 모두 0건 확인).
시간표는 강의계획서 본문(수강편람 iframe 링크) → 수강편람 상세 조회로 가져오고 하루 캐시한다(`TimetableStore`). 아침 브리핑에 "오늘 수업" 섹션이 붙는다.
수강편람 조회는 Kotlin 코드로 실조회까지 확인했다. 게시판 LTI 실행은 기기에서 아직 확인하지 못했다(ttokttok-pet에서는 실사용).
**iOS 시간표 "수강편람 연결 실패"(2026-12-02)**: 첫 실행 완료·빈 대화의 추천 질문(`.task`)이 시간표를 받다 화면을 떠나면 URLError -999가 과목마다 "수강편람 연결 실패"로 하루 캐시됐다(Android는 블로킹 호출이라 취소되지 않음). `Timetable.weekly`가 취소면 저장하지 않고, 수강편람 POST는 끊긴 연결(-1005)에 한 번 다시 보내며, 캐시 버전 3으로 옛 잘못된 캐시를 버린다.
**강의계획서 내용(2026-11-21)**: eTL `syllabus_body`는 대개 수강편람 iframe 하나뿐이라 AI가 `etl_get`으로 받아도 내용이 없었다("기말고사 일정" 같은 질문 실패).
실제 내용은 수강편람 `cc103ajax.action`(세션 쿠키 필요, 없으면 302)과 그 첨부(docx/pdf, 교수가 계획서를 첨부로만 올리는 경우가 많음)에 있다.
`etl_syllabus` 도구를 추가하고 `etl_read_file`이 docx·pptx 글을 읽게 했다. 검색 페이지 GET은 이제 302(메인으로)지만 쿠키는 그대로 준다.
**한글 문서(2026-11-21)**: `etl_read_file`이 hwp(5.x)·hwpx 글도 읽는다(`etl/HwpText.kt`, 외부 라이브러리 없음: 직접 만든 CFB 리더 + `BodyText/Section*` raw deflate + PARA_TEXT 레코드, hwpx는 `Contents/section*.xml`의 `<hp:t>`). PDF 변환은 하지 않는다(기기 안 렌더러 없음, 외부 변환 서버 금지).
배포용·암호 문서는 `PrvText` 앞부분 미리보기만 주고 `preview_only`·`note`로 알린다. hwp 3.x는 못 읽는다. 공개 샘플(pyhwp·hwplib·hwpxlib)과 기기에서 실제 eTL hwp로 확인.
**숨김 첨부·엑셀(2026-11-27)**: 처음에는 숨김 첨부의 출처를 추가 검증했으나 실제 조회를 막는 경우가 있어 0.3.6에서 `FileDownloadResolver`로 대체했다(위 후속 보강 참고). `etl_read_file`은 xlsx의 시트·셀 주소·저장된 값을 읽고 `query`로 이름/학번이 들어간 행을 찾는다(`etl/XlsxText.kt`, 앞 세 행은 열 제목 확인용). 서식 적용·수식 재계산·구형 xls 읽기는 지원하지 않는다. 압축 해제 크기를 제한하고 DTD·외부 참조는 거부한다. 전체 단위 테스트·debug 빌드로 확인했으며 해당 과목 실기기 재확인은 남아 있다.

**ttokttok-pet 기능 이식(2026-11-21, 사용자 지시: "저기서 구현했던 기능은 다 가져온다")**: 기준은 `etl-board` 브랜치 + main의 알림 기록(etl-history).
데스크톱 전용(말풍선 UI, 토큰 창, 채팅 폴더 workspace.js, 휴대폰 연동, eTL 비서 말풍선)은 대상이 아니다. 옮긴 것:
- 도구: `etl_courses`(모든 학기, current, 현재 점수), `etl_assignments`의 `status`(upcoming/missing/submitted/all)·`course_id`, `etl_announcements`,
  `etl_grades`, `etl_files`(파일 탭+모듈+과제·공지 첨부/본문 링크+내 제출, 받지 않음), `etl_download`의 동영상 거부·변하지 않은 파일 재사용,
  `etl_get`의 쪽지 읽음 방지(`auto_mark_as_read=false`)·목록 잘라 보내기. 로직은 `etl/Queries.kt`.
- 시간표 보강·휴강: 앱 "시간표" 화면(`TimetableActivity`, `TimetableChangeStore`)에서 넣는다(AI도 `timetable_change_add`로 넣을 수 있다).
- 0.2.5부터 시간표 상단 +로 반복 수업을 직접 추가·수정·삭제한다. 음수 과목 ID를 쓰며 `TimetableStore`의 `custom` 키에 수강편람 캐시와 별도로 저장한다. `load()`와 `Timetable.weekly()`가 합친 결과를 돌려주므로 시간표·내 일정·AI 조회·브리핑에서 함께 읽는다. eTL 전송은 없다. 수강편람 원본 캐시는 `loadCatalog()`로 읽으며 갱신해도 직접 추가한 수업은 유지한다.
- 알림(`notify/Watch.kt`): 새 과제·마감 변경·성적(설정 `changeAlerts`, 기본 켬, 첫 확인은 기준선만), 보강·휴강 공지 표시, 수업 N분 전 알림
  (`classAlerts`, 기본 끔, 5/10/15/30분). 제시간 알람은 마감·수업 중 이른 시각에 건다.
- 알림 기록(`NotifyHistory`, 90일·300개, `NotifyHistoryActivity`): 게시한 모든 알림을 `NotificationPoster.post`에서 남긴다.
- 옮기지 않은 것: 첫 연결 때 "eTL 연결됨" 요약 말풍선(첫 실행 안내가 대신함).
- **AI 쓰기 도구(2026-11-21, 사용자 요청)**: ttokttok-pet에서 AI가 todos.md·timetable.md를 고치던 것에 해당. `my_deadline_add|update|delete`,
  `timetable_change_add|delete`. 폰 안의 데이터만 바꾸고 eTL에는 아무것도 보내지 않는다. 프롬프트 인젝션 대책: 바꿀 때마다 채팅에
  `Role.NOTICE` 한 줄을 남겨(`EtlEvents.notice`) 사용자가 바로 보고 서랍에서 되돌릴 수 있게 하고, 지침(AGENTS.md)에 "사용자가 직접
  요청했을 때만, eTL 내용만 보고 스스로 쓰지 않는다"를 적었다. 도구 annotation은 readOnlyHint=false.
**캘린더 연동(2026-11-23 "캘린더로 내보내기"로 시작, 2026-11-24 개편)**: 설정 → 캘린더 → "캘린더 연동"(`calendar/CalendarExportActivity`, 클래스 이름은 그대로). 화면은
"영민이 → 캘린더"(자동으로 넣기, 넣을 곳, 넣을 일정, 캘린더에서 고친 것 가져오기) / "캘린더 → 영민이"(내 캘린더 일정 보기, 비서가 캘린더 보고 등록하기, 볼 캘린더 고르기,
비서가 새 일정을 넣을 캘린더, 비서가 바꾼 일정 되돌리기) / "고급"(접힘: .ics 공유·저장(네이버 캘린더용), 자세한 동작). **"ics" 같은 말은 고급에만** 쓰고, sync adapter·RRULE 같은 말은 사용자 문구에 쓰지 않는다(사용자 지시).
대상 선택지 아래에 어디에 보이는지 한 줄씩("이 폰에만" → 삼성 캘린더, "구글 계정 캘린더" → 삼성·구글 모두). 두 곳 동시 넣기는 하지 않는다(삼성 캘린더 중복). 쓸 수 있는 캘린더가 없으면 계정 동기화 안내 + "계정 설정 열기"(`ACTION_SYNC_SETTINGS` → `ADD_ACCOUNT` → `SETTINGS`) + "다시 확인".
아래는 "영민이 → 캘린더"(넣기)의 원래 설계: 기본 꺼짐, 켤 때 READ/WRITE_CALENDAR 요청.
OAuth·Google API·Play 서비스 없이 `CalendarContract`만 쓴다. 대상은 (1) 앱이 만든 로컬 캘린더 "영민이"(ACCOUNT_TYPE_LOCAL, sync adapter로 씀, 폰 밖으로 안 나감)
또는 (2) 사용자가 고른 구글 계정 캘린더(기여자 이상, 일반 앱으로 써서 DIRTY → 구글 동기화; 앱은 구글 캘린더를 못 만들어 웹에서 "영민이" 캘린더를 먼저 만들라고 안내).
항목: eTL 과제 마감(기본 켬)·내 마감(기본 켬)·제출·완료 포함(기본 끔 → 제출·완료하면 지움), 숨긴 과목 제외. 네트워크 없이 `SnapshotCache`+`MyDeadlineStore`로
한 방향 맞추기(`CalendarLogic.plan`, 순수): 키 `etl:{cid}:{aid}`·`mine:{id}`·반복 회차 `mine:{id}:{epochDay}` → 일정 `_ID`+내용 해시(SharedPreferences `calendar_export`).
바뀌면 고치고, 원본이 사라지면 지우고, 사용자가 캘린더에서 지운 일정은 묘비로 남겨 다시 만들지 않는다. 마감 14일 지난 일정은 건드리지 않는다. 받아 둔 eTL 과제가 없으면 eTL 일정은 안 지운다.
반복 내 마감은 RRULE 대신 앞으로 60일 회차를 하나씩 넣는다. 일정은 0분짜리(DTEND=DTSTART), Asia/Seoul, 알림 없음, 바쁨 아님, `CUSTOM_APP_URI` `youngmin://item/{key}`(캘린더 앱의 "앱에서 열기" → `CalendarOpenActivity` → 내 일정).
도는 때: 알림 확인 끝(`NotifyRunner` 한 줄, 같은 스레드), 내 마감 저장·삭제(`MyDeadlineStore.save`), 과목 숨기기, "지금 내보내기". 권한이 꺼지면(SecurityException) 내보내기를 끄고 이유를 보인다.
끄면 로컬 캘린더는 통째로 지우고, 구글은 앱이 넣은 일정만 지운다. 앱을 그냥 지우면 정리할 수 없다(화면에 안내).
내 일정 각 줄의 "캘린더에 추가"는 권한 없이 `ACTION_INSERT`(반복 내 마감은 RRULE: 매월 31일은 `BYMONTHDAY=-1`, 29·30일은 `BYMONTHDAY=d`라 2월 회차가 캘린더 앱에서 빠짐 — 알려진 차이, 건너뛴 회차는 못 넘김).
".ics 파일로 내보내기"(공유 `ACTION_SEND`+FileProvider `cache/ics/`, 또는 `CreateDocument` 저장): RFC 5545, VTIMEZONE Asia/Seoul, 반복은 RRULE+EXDATE(건너뛴 회차, 완료 회차), 0분이라 DTEND 없음.
기기 미확인: 삼성 캘린더에 로컬 캘린더가 보이는지, 구글 캘린더 앱에 보이는지, 구글 캘린더 동기화(기본 알림이 붙는지 포함), ACTION_INSERT를 받는 앱, 네이버 캘린더 .ics 가져오기.
"앱에서 열기"(삼성 캘린더 일정 상세): S22에서 버튼이 비어 있고 반응이 없었다 → `HANDLE_CUSTOM_EVENT` + mimeType `vnd.android.cursor.item/event` 필터와 activity label·icon을 추가(2026-11-24, 기기 재확인 필요).
**되가져오기(D, 2026-11-24)**: "캘린더에서 고친 것 가져오기"(`pullBack`, 기본 켬). 매핑에 쓴 뒤 다시 읽은 모양(제목·시작·끝·장소 해시 `rowHash`)을 남기고(`CalendarLogic.Entry`, 예전 3칸 매핑은 처음 볼 때 기준만 잡음),
다르면 사용자가 고친 것으로 본다(`CalendarLogic.edits`, 순수). 앱 쪽도 바뀌었으면 앱이 이긴다. 반복 없는 내 마감·시험은 제목(앞의 `[내 마감]`/`[시험] 과목` 떼고)·시각·시험 끝·장소를
되가져오고(`applyPull`: 시각이 바뀌면 새 ID, 알림 시각도 같은 만큼, 매핑 키를 새 ID로 옮겨 지우고 다시 넣지 않음), 반복 회차와 eTL 과제(읽기 전용)·`pullBack` 꺼짐은 원래대로 되돌린다.
같은 일정을 3번(`MAX_REVERTS`) 되돌려도 다시 바뀌면 그 모양을 받아들인다(캘린더가 값을 바꿔 저장해 생길 수 있는 무한 반복 방지). 캘린더에서 지운 일정은 묘비 그대로, 내 마감은 지우지 않는다.
**곧바로 맞추기(E)**: `CalendarWatch` — WorkManager 일회성 작업 + `addContentUriTrigger(Events.CONTENT_URI, true)`(5초 모음, 최대 60초)을 돌고 나서 `APPEND_OR_REPLACE`로 다시 걸고,
앱이 떠 있으면 `ContentObserver`(5초 모음), 내 일정 화면을 열 때도 맞춘다. 넣기+되가져오기나 "내 캘린더 일정 보기"가 켜져 있을 때만. 앱이 쓴 변경은 내용 해시·다시 읽은 모양이 같아 아무것도 쓰지 않으므로 되풀이되지 않는다.
**내 캘린더 읽기(B)**: "내 캘린더 일정 보기"(기본 꺼짐, READ_CALENDAR). 볼 캘린더는 여러 개 고르고(계정·색), B와 C가 같은 선택을 쓴다(`CalendarReadSettings`, prefs `calendar_read`).
`CalendarContract.Instances`로 회차를 읽고(`CalendarReader`), 영민이가 넣은 일정(앱 캘린더, 매핑된 ID, `youngmin://item/` URI)·취소된 일정을 뺀다. 종일 일정은 UTC 자정 저장이라 UTC 날짜를 그대로 KST 날짜로 쓴다(`CalendarReadLogic`, 순수).
내 일정 "캘린더" 칩(켜져 있을 때만, 오늘~30일, 누르면 캘린더 앱), 아침 브리핑 "■ 오늘 일정". 위젯에는 넣지 않았다. 네트워크 없음.
**비서 캘린더 도구(C)**: "비서가 캘린더 보고 등록하기"(기본 꺼짐, READ/WRITE, "일정 내용이 내 ChatGPT 계정으로 OpenAI에 전달" 안내). `calendar_events`·`calendar_add`·`calendar_update`·`calendar_delete`(`CalendarAssistant`,
인자 검사는 `CalendarToolLogic`). 고른 캘린더 안만, 반복 일정·참석자 있는 일정·영민이가 넣은 일정은 고치거나 지우지 않는다(반복은 비서가 만들지도 않는다). 꺼져 있으면 켜는 법을 알려 주는 한국어 오류.
바꿀 때마다 `EtlEvents.notice`(전→후)와 되돌리기 기록(`CalendarUndo`, 바꾸기 전 모양, 14일·30개) → 설정 화면 "비서가 바꾼 일정"에서 되돌리기(넣은 것은 지우고, 고친 것은 전 모양, 지운 것은 같은 캘린더에 다시; 알림·참석자는 되살리지 않음).
기기 미확인: B·C·D·E 전부(Instances 회차, 종일 일정 날짜, 구글 캘린더 쓰기 동기화, 콘텐츠 URI 트리거가 삼성에서 제때 도는지).

**시험(H, 2026-11-24)**: 내 마감에 종류(`MyDeadline.kind`: 마감/시험, 예전 데이터는 마감)와 시험 칸(`end`, `location`, `course`, `supplies`)을 더했다. 시험은 `due`가 시작이고 반복이 없다.
편집 창은 종류 칩 → 시험이면 날짜·시작·끝(선택)·장소·과목(현재 과목 칩 또는 직접)·준비물·메모. 기본 마감 알림(3일·24시간…)과 누락 판정은 시험에 쓰지 않고(`toItems`에서 뺌),
직접 정한 알림 시각을 쓴다. 기본값은 전날 20:00·시작 2시간 전(`defaultExamReminders`, 지난 것 빼고)이고, **편집 창은 이 기본값을 지울 수 있는 칩으로 보이고 보이는 칩 그대로 저장한다**(2026-11-25 사용자 보고 "시험 알림이 강제 설정": 전에는 칩 없이 저장 때 몰래 넣었다). 손대지 않은 새 시험(공지 초안 포함)은 날짜·시작·종류를 바꾸면 기본값을 다시 계산하고, 칩을 지우거나 더하면 그 목록으로 굳힌다(`DeadlineForm.Reminders`). 칩이 없으면 "알림 없이 저장해요". 고치는 항목은 저장된 알림 그대로, AI 도구는 `reminders: []`면 알림 없음. 과목별 알림 끄기는 시험에 적용하지 않는다(내 마감과 같음).
시험 알림은 앞에 정보(시각·장소·준비물), 뒤에 응원 문구(`ExamCheer`: 전날/당일/끝난 뒤, 각 5개 이상, 시험 ID+알림 시각으로 결정적으로 고름, 반말 설정 따름, 준비물이 있으면 "신분증·필기구" 같은 일반 확인 문구 대신 준비물 문구).
끝 시각이 있으면 끝난 뒤 한 번 "수고했어요"(설정 `examDoneAlerts`, 기본 켬, 방해 금지면 보내지 않고 기록만, 3시간 지나면 안 보냄; 제시간 알람이 끝 시각에도 걸린다).
내 일정 "시험" 칩·배지(끝나면 목록에서 빠짐, 보는 중이면 "진행 중"), 24시간 요약에 포함. 브리핑 "■ 시험 (7일 이내)"(오늘·내일 표시, 요약 줄 맨 앞). 위젯은 "[시험] 과목 제목"·장소, 완료 버튼 없음.
캘린더는 시작~끝 일정(끝이 없으면 0분), 장소는 EVENT_LOCATION, 바쁨, 제목 "[시험] 과목 제목", 설명에 준비물. .ics도 LOCATION·DTEND·준비물. 도구: `my_deadline_add/update`의 `kind`·`start`·`end`·`location`·`course`·`supplies`.
시험 공지 알림에는 본문에서 준비물 줄(준비물·지참·가져오·허용·계산기 등, 최대 2줄·60자, `Queries.suppliesLines`)을 붙인다. 시험 공지는 이를 위해 본문을 2000자까지 받는다(그 밖은 600자).
**반복 편집 창(2026-11-24, 사용자 피드백)**: 반복 종류마다 필요한 입력만(`DeadlineForm`, 순수): 없음=날짜+시각, 매일=시각(+시작 날짜), 매주=요일+시각(날짜 칸 대신 "첫 마감: 11/26(목) 23:59"), 격주=요일+시각+이번 주/다음 주부터,
매월=N일+시각. 종류를 바꾸면 값 이어받기(없음→매주는 그 날짜의 요일, 매주→없음은 첫 회차 날짜). 반복 모양을 안 바꾸고 고치면 원래 시작 날짜를 유지한다. 끝은 끝 없음/날짜까지/횟수 중 하나(`MyRepeat.count`, 첫 회차부터 건너뛴 회차도 셈;
저장은 하나만, 둘 다 있는 외부 데이터는 먼저 닿는 쪽, AI가 둘 다 주면 거절), 안내 "마지막 마감: … · 총 N번". RRULE은 횟수면 COUNT, 나중 회차에서 넣거나 매월 29·30일이면 실제 마지막 회차를 UNTIL로.
내 일정 "그 이후"에 7일 창 밖의 다음 회차 하나가 보이게 고쳤다(매주 반복이 "0개"로 보이던 문제). 반복 삭제 대화상자 버튼은 세로로(붙어 보이던 문제), 대화상자 버튼에 접근성 이름.
**공지 → 내 일정·시간표(I, 2026-11-24)**: 공지 종류(`Queries.announcementCategory`: 시험 > 과제 > 동영상 강의 > 보강 > 휴강, 제목 우선)를 배지로 보이고, 시험·과제·동영상 강의는 "내 일정에 등록",
보강·휴강은 "시간표에 반영" 버튼 하나(예전 "일정 정리 부탁" 버튼은 합쳤다). 누르면 미리 채운 창(`ScheduleDraft`: 종류·제목 정리·과목·메모(공지 링크)·준비물 후보, 날짜는 공지에서 **정확히 하나**만 잡힐 때만 —
"11월 28일(금) 19:00", "11/28 19:00", "11.28.(금) 오후 7시", "2026-11-28 19:00", "19:00~21:00", 연도 없으면 공지 날짜에 가장 가까운 해(같은 거리면 미래)). 저장은 사용자가 누를 때만.
창의 "✨ 비서가 공지 읽고 채우기"는 창을 닫고 채팅 입력창에 요청("… (공지 ID N)")을 채운다(보내지 않음, 공지 내용은 이때만 비서로). 비서는 `source_announcement_id`를 남긴다.
같은 공지로 넣은 것은 `MyDeadline.sourceAnnouncementId`·`TimetableLogic.Change.sourceAnnouncementId`로 "등록됨/반영됨". 동영상 강의는 "[동영상] 과목 제목"(시청 기한), 공지에 대면 수업 없음 단서와 그날이 확실하면
"그날 대면 수업은 휴강으로 표시" 체크(같은 저장에서 시간표 휴강). 과제 공지는 "eTL 과제로 안 올라온 마감이면 등록해 두세요" 안내, 성적·채점·해설·정답 공지는 제외.
알림 기록 행에도 같은 버튼. 등록 안 한 공지(무시·등록됨·숨긴/알림 끈 과목 제외, `PendingNoticeStore` 100개)는 채팅 상단 칩 "등록할 공지 N개"로만 보이고 누르면 하단 시트가 열린다. 보이는 기간(`PendingNoticesLogic.live`): 시험은 찾은 날짜의 시험이 끝날 때까지(끝 → 시작 → 날짜만이면 그날 KST 끝, 공지가 오래돼도), 날짜가 없으면 공지 30일, 그 밖은 14일. 같은 날 같은 과목(`sameCourse`) 시험이 내 일정에 있으면 등록한 것으로 본다. **지난 시험 공지 채우기(2026-12-03, Android·iOS)**: eTL 조회에 성공한 확인에서 한 번(`pending_notices`의 `backfilled`, 기존 사용자도 업데이트 뒤 한 번) 이번 학기 과목의 120일 공지를 한 요청으로 받아 시험 공지만 더한다. 알림·기준선·중복 방지는 그대로, 실패하면 다음 확인 때 다시, eTL 연결 해제가 목록·표시를 지운다. 상세 `docs/phase3-log.md`. iOS는 CI 빌드 전, 실제 eTL로는 기기 확인 전.
**2026-11-30 사용자 결정으로 시트를 자동으로 띄우지 않는다**(설정 `pendingSheet`와 "본 공지" 기록은 없앴다, iOS도 같음, Windows에는 시트가 없음). 기기 미확인.

**성적 통계(2026-11-28, 사용자 요청 "시험 통계 분석")**: 시험·과제 점수 분포를 과목별로 폰에 저장하고 내 점수 위치를 **범위로만** 어림한다(`etl/ScoreStats.kt`: `ScoreStatistics`, `etl/ScoreStatsStore.kt`: prefs `score_stats`, 키 `etl:{과목}:{과제}`·`ann:{공지}:{시험키}:{분반}`·`manual:{n}`).
출처 셋: (1) eTL 과제 목록 `include[]=score_statistics`(`CourseAssignments.assignmentsPath`에 붙여 요청 수 그대로). **S22 실측: 서울대 eTL은 min/max/mean만**(사분위 키 없음), 채점된 과제 대부분에 온다. `SnapshotCache.save`가 저장(모든 새 조회 경로). (2) 성적 공지: `ScoreStatsParser`(기기 안, AI 없음)가 평균·표준편차·Q0~Q4·사분위·최고/최저·만점(/N, "N점 만점", out of)·인원, 표(HTML " | " 칸, 마크다운, 항목/시험 두 방향), "Min/Q1/Q2/Q3/Max: a / b / c / d / e" 묶음, 여러 시험·분반을 읽고 **애매하면 저장 안 함**(`confident`). 깔끔하면 확인 작업이 저장(`notify/ScoreStatsAuto`, 지운 항목은 다시 안 넣음)하고 같은 과목 eTL 과제와 시험 이름 키(`examKey`: mid/final/quizN/examN/hwN, `I2EP_Exam_1`=exam1)가 하나만 맞고 배점이 같으면 내 점수를 붙인다. 분반별이면 과목명 "(00N)"의 내 분반만. 공지 알림에 "통계 저장됨 · 평균 62.4 · 내 점수 71 · 상위 약 30~40%"(점수 없으면 "내 점수를 넣으면 위치를 알려 드려요"). S22의 실제 성적 공지 2개 모두 읽힘. (3) 그림·애매한 공지: 알림·알림 기록의 "통계 저장" 버튼이 채팅 입력창만 채우고(보내지 않음) 비서가 `etl_view_image`로 읽어 `score_stats_save`.
어림(`ScoreStats.position`): 사분위 있으면 (min,0)…(Q1,25)…(Q3,75)…(max,100) 직선 보간 → 10% 폭 "상위 약 30~40%"(동점·끝 모름은 범위를 넓힘), 평균+표준편차만이면 "(정규분포 가정)", 평균만이면 "평균보다 N점 높아요"까지만. 정확한 등수는 말하지 않는다(성적 파일로 센 값만 예외, 아래).
**성적 파일 자동 읽기(2026-11-30, 사용자 결정 "백그라운드로 할 수 있는 건 최대한 조용히")**: 성적 공지(`SnapshotFetcher`가 `AnnouncementItem.gradeFiles`로 xlsx·csv 첨부를 붙임)와 LearningX 게시판 성적 글(`BoardScoreStats.Result.files`)의 첨부를 `notify/GradeFileSync`가 확인 작업(`NotifyRunner`, 한 번에 3개)·성적 통계 새로고침에서 앱 비공개 폴더(`noBackupFilesDir/grade-files/`, 5MB)에 받아 `etl/GradeSheet`(순수: 제목 행, 점수 열, 결시·빈칸 제외, QUARTILE.INC 사분위, 5명 미만·숫자 아닌 값 많음·열 8개 초과면 저장 안 함)로 읽고 바로 지운다. 저장은 집계와 내 점수·내 등수(`ExactRank`)만(`ScoreSource.FILE` "성적 파일", 키 `xlsx:{과목}:{ann…|board…}:{파일}:{시험키}`, 지운 항목은 다시 안 넣음). 알림·확인 창 없음(공지 알림의 "통계 저장됨" 줄만, `AnnouncementItem.fileStats`).
내 행: eTL `users/self`·`profile`의 `sis_user_id`·`login_id`·이름(`StudentIdStore`, 7일 캐시) → 가려진 학번은 보이는 자리만, 후보가 정확히 하나일 때만. 못 찾거나 후보가 여럿이면 분포만 저장하고 출처만 `GradeFileStore` 보류 목록(30일, 한 파일 한 번)에 남겨 채팅 상단 칩 "내 점수 확인할 성적 파일 N개"·서랍 "성적 통계" 점·카드 "내 점수를 못 찾았어요"로 보인다. 확인 창: 학번(+이름) → 파일을 다시 받아 맞춤, 여전히 여럿이면 후보의 식별 칸(가려진 학번·이름)만 보여 고르게, "이 파일에 내 점수 없음". 학번은 저장해 다음 파일부터 쓰고 다른 보류도 조용히 다시 맞춘다. eTL이 학번을 안 주면 성적 통계 화면에 "학번을 넣으면 …" 한 줄. 학번·보류·처리 기록은 eTL 연결 해제가 지운다(개인정보처리방침 1.7). 위치: 파일로 센 값만 "87명 중 11등 · 상위 13%"(`ScorePosition.Kind.EXACT`, 내 점수를 직접 고치면 어림으로), 그 밖은 지금처럼 범위 어림. 디버그 `ScoreStatsProbeReceiver --ez files true`(열 이름·찾기 결과·개수만). 서울대 eTL이 학번을 주는지와 실제 성적 파일 모양은 기기 확인 전.
**과목별 보기(2026-11-30 사용자 요청)**: 성적 통계 화면 상단 과목 칩("전체" + 통계가 있는 과목, 숨긴 과목 제외, 마지막 선택 기억, 사라지면 전체). 과목을 고르면 요약 카드(항목 수, 평균 대비 ±점, 위치 추이, 그 과목 보류 파일) 뒤에 카드를 날짜순으로(`etl/ScoreSummary`, 순수, 모르는 칸은 뺌). Windows도 같은 계산(백엔드 `scoreCourses`)으로 칩·요약을 보인다.
**성적 파일 직접 올리기(2026-12-02, 사용자 요청: 기계공학개론처럼 eTL 밖에서 점수를 따로 주는 과목, Android·iOS)**: 과목 칩은 통계가 있는 과목 + 알고 있는 모든 과목(이번 학기 eTL 과목·시간표 수강편람, 없으면 과목별 알림 목록, 직접 넣은 수업(음수 ID), 숨긴 과목 제외)이고 통계 없는 과목은 "아직 통계가 없어요" + 올리기 버튼. 상단 "+"·과목 카드의 "파일 올려 분석"("엑셀·CSV는 폰에서 바로, 사진·PDF는 AI로 분석해요"), "전체"면 "어느 과목 성적인가요?"부터. 종류는 앞 바이트 → MIME → 확장자(`etl/GradeUpload`, iOS 같은 이름): 엑셀·CSV는 "폰에서 분석해요"로 `GradeSheet`가 읽어 저장(`ScoreSource.UPLOAD` "직접 올린 파일", id `upload:{과목}:{sha256 앞 16}:[s{n}:]{시험키}` → 같은 파일은 바꿈, 이번에 내 행을 못 찾으면 전의 내 점수 유지), 내 행을 못 찾으면 메모리의 표로 내 점수 찾기 창, 학번·이름 열이 없으면 "내 점수 넣기" 안내. 사진·PDF·못 읽은 파일은 "AI로 분석해요" + "파일 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요" → **새 대화에 첨부하고 입력창만 채운다(사용자 결정: 자동으로 보내지 않음)**, 글에 과목 ID를 붙여 `score_stats_save`가 그 칩에 저장(음수 ID 허용). 고른 파일은 남기지 않는다(5MB, xlsx는 잠깐 쓰고 지움). 처리방침 Android 1.9·iOS 1.7.
**같은 날 고친 것(0.4.6)**: 보류 성적 파일 이름을 누르면 폰 `Download/etl/`에 받아(`GradeFileSync.saveToPhone`, `etl_download`와 같은 `FileDownloadResolver`·`DownloadSink`) 외부 앱으로 연다(`openWithApp`, 채팅 파일 카드와 공유); 줄마다 "내 점수 찾기". 내 점수 찾기 창이 `DesignSystemTheme` 밖에서 그려져 바탕·글자가 투명한 회색 창이던 문제(S938N 화면으로 확인). "학번 뒷자리"처럼 가림 없이 짧은 학번 칸은 5자리 이상이면 내 학번 끝자리와 맞춘다(`GradeSheet.idMatches`).
**iOS 성적 통계(2026-12-02, 사용자 요청 "기능을 다 맞춰줘")**: 위 Android 기능 전부를 옮겼다(`ETLKit` ScoreStats·ScoreStatsStore·ScoreSummary·ScoreStatsParser·GradeSheet·GradeFiles·XlsxText·GradeUpload, `NotifyKit` GradeFileSync(StudentIdStore·GradeFileStore)·BoardScoreStats·ScoreStatsAuto, `AssistantKit/ToolboxScoreStats`, 앱 `UI/ScoreStats/`, 서랍·홈 바로가기·채팅/홈 칩). 다른 점: 성적 파일 받기는 단건 → 공지/게시글 첨부만, 파일 열기는 파일 앱 영민이 폴더 + Quick Look, 가상 eTL은 게시판 스캔 생략, 알림 기록의 "통계 저장됨 · 보기"는 없음. **iOS는 성적 통계·학번·보류 목록이 UserDefaults라 iCloud·컴퓨터 백업에 들어간다**(Android는 제외, iOS 처리방침 5항). CI 빌드만, 기기 확인 전.
성적 알림(`AssignmentWatch`, `changeAlerts`)은 분포가 있으면 펼친 본문에 한 줄, 점수 뒤에 분포가 처음 보이면 "성적 통계" 알림(기준선 `WatchState.statsInitialized`, `WatchRecord.statsSeen`). 서랍 → "성적 통계"(`chat/ScoreStatsActivity`: 과목별 카드, 막대 그림, 내 점수 넣기, 지우기, 숨긴 과목 제외). 도구: `etl_grades`에 `stats`·`position`, `score_stats`(읽기), `score_stats_save`·`score_stats_delete`(쓰기 권한 "성적 통계" `WriteScope.SCORES`, 끔/켬, 켬이면 확인 창 없이 바로, 채팅 한 줄). eTL 연결 해제가 지운다(개인정보처리방침 1.4). 디버그: `adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.ScoreStatsProbeReceiver [--ez all_terms true] [--ez shape true]` → `logcat -s ScoreProbe`(집계·키 이름만, 점수 값 없음). 상세는 `docs/phase3-log.md` "성적 통계".
**게시판 성적 공지(2026-11-30)**: 성적 통계 화면 새로고침은 공지 120일분과 LearningX 게시판의 성적 글도 기기 안 파서로 읽는다(`notify/BoardScoreStats`, 공지 게시판이나 공지로 표시된 글만, 비밀글·답글 제외, 과목당 본문 40개·게시판당 10쪽, 화면 자동 갱신은 6시간에 한 번 `ScoreStatsStore.scannedAt`). 키 `board:{과목}:{게시판}:{글}:{시험키}:{분반}`(Canvas 공지 ID와 섞지 않음, 지우면 다시 안 넣음), 출처 "게시판 공지". 막대는 0~배점 축(배점 없으면 아는 최고 값) 위에 실제 최저~최고·Q1~Q3·중앙값·평균·내 점수. 디버그 `ScoreStatsProbeReceiver --ez boards true [--es course 과목명]`(집계 값은 고른 과목만 로그). 실제 게시판 데이터로 기기 확인 전.

**학식 메뉴 알림(2026-11-30, 사용자 요청)**: 서울대 생협 식단(`snuco.snu.ac.kr/foodmenu/?date=`, 아래 외부 예외 셋)을 기기 안에서 읽어(`meal/MealParser`, 13곳, 안정 ID `MealRestaurants`, 목록 밖 새 식당 `n:{이름}`) 고른 식당의 그 끼니 메뉴를 끼니 시각에 알린다(채널 `meal` DEFAULT, 키 `meal:{날짜}:{끼니}`, 메뉴 없는 끼니·날은 안 보냄, 기본 아침 끔 07:30·점심 11:30·저녁 17:30·주말 끔, 방해 금지 미적용 = 직접 정한 시각).
알림 시각에는 받지 않는다: 6시간 주기 `MealRefreshWorker`(제약 없음)·채팅 열 때·알림 직후 오늘·내일을 캐시(prefs `meal_cache`)하고, `MealAlarm`(다음 끼니 하나, `DeadlineAlarm` 규칙) 수신기는 캐시만으로 `NoticeDelivery`에 게시(캐시 없으면 건너뜀, 90분 넘게 늦으면 건너뜀). 앱 시작·`SystemEventReceiver`에서 `MealScheduler.apply`.
위치 권한 없이 구역별 식당 칩으로 고른다. 새 설치는 첫 실행 안내 `Step.MEAL`(건너뛰기 = `DECLINED`), 기존 사용자는 채팅을 열 때 `MealPrompt`(고르기/나중에 3일/안 받을래요; 순서: 업데이트 > 파일 정리 > 학식 > 공지 시트). 설정 → 학식(`MealSettingsActivity`), 서랍 → 학식(`MealActivity`), 비서 `snu_menu`(읽기 전용).
파서·모델·계획·클라이언트·도구 결과(`MealMenu/MealParser/MealPlan/MealClient/MealToolLogic.kt`)는 `android.*` 없이 Windows 백엔드도 컴파일한다. 상세·기기 확인 항목은 `docs/phase3-log.md` "학식 메뉴 알림".
**홈·알림 메뉴 고르기(2026-12-02, 사용자 요청, Android·iOS)**: 칸의 첫 메뉴가 꺾쇠 머리글(`<셀프코너> 7,700원`·`<뷔페> 6,500원`·`<식사>`)이면 그 첫 코너만 전부(12개까지, 값 있는 머리글은 꺾쇠 없이 맨 앞 "셀프코너 7,700원", 주문식 메뉴·TAKE-OUT 같은 뒤 코너는 뺌), 아니면 예전대로 값 있는 메뉴 먼저 4개(`MealText.shortItems`; iOS는 파서가 값 없는 머리글을 빼서 `MealCell.firstCorner`로 경계를 남기고 알림 줄 `MealText.line`도 같은 선택). 고정 메뉴판 가게(버거운버거·공대간이식당·220동식당: Android ID 목록, iOS `fixedMenu`)는 예전 규칙. 학식 화면·`snu_menu`는 그대로 칸 전체.
iOS는 같은 사양(`ios/.../NotifyKit/MealMenu.swift`, `AssistantKit/MealClient.swift`·`ToolboxMeal.swift`, `Services/MealSync.swift`): 백그라운드 실행 보장이 없어 앱을 열 때·백그라운드 확인 때 3일치를 받아 `UNUserNotificationCenter`로 미리 예약하고(`meal:` 접두어), 앱을 며칠 안 열면 끊길 수 있다. 식당 ID는 기기 안에만 저장하므로 Android(고정 ID)와 iOS(정리한 이름) 규칙이 달라도 된다. 리다이렉트는 오류, 2MB·15초.
**Windows(같은 날)**: `desktop/.../Meals.kt`가 오늘·내일 메뉴를 `meal.json`에 미리 받고(10분마다 필요 여부 확인) 15초 루프에서 받아 둔 메뉴로만 알림(`meal`, 방해 금지 예외, 누르면 메뉴 보기), 설정을 바꾼 시각 이전 끼니는 보내지 않는다(`armedAt`). UI는 `MealDialogs.tsx`(사이드바 학식, 설정, 첫 실행 학식 단계, 기존 사용자 한 번 묻기). 앱 아이콘 색 4종(default/sky/forest/sunset, Android·iOS와 같은 ID)은 Electron이 `robot.png`를 다시 칠해 트레이·창·알림에 쓰고(`icon-colors.cjs`) 앱 안 마스코트는 CSS로 바꾼다. 실행 파일·바로가기 아이콘은 그대로.

**학교 공개 공지(2026-12-08, 사용자 요청, Android)**: 장학금·해외 프로그램·수강신청 공지를 놓치지 않게, 사용자가 고른 공개 게시판의 새 글을 알린다(mySNU처럼 로그인이 필요한 곳은 하지 않음, 사용자 결정·후속 과제). 게시판 표는 `schoolnotice/SchoolNotices.kt`의 `SchoolNoticeBoards.ALL`(한 줄 + 모양이 다르면 `parse`에 파서): 서울대 일반공지(`www.snu.ac.kr/snunow/notice/genernal`)·공과대학 공지(`eng.snu.ac.kr/communication/notice/notice`)·학과 원자핵공학과(`nucleng`)·조선해양공학과(`naoe`)·항공우주공학과(`aerospace`). 모두 서울대 홈페이지 CMS(표 한 줄에 `?md=v&bbsidx=N`, 항공은 `bm=v`)라 파서 하나(`SchoolNoticeParser.bbsidx`: 링크 하나·제목(`span.txt` 있으면 그것, 아이콘 글 뺌)·링크를 뺀 칸의 등록일, 같은 호스트 https만, `page=` 뗌). 공대 다른 학과는 다른 CMS라 뺐다(기계·산업 kboard, 에너지자원·건설환경 gnuboard, 재료, 화학생물 .do, 컴퓨터·건축 스크립트 화면, 전기정보 연결 시간 초과; 2026-12-08 익명 GET으로 확인).
확인 작업(`NotifyRunner.runCheck`, 내 마감 직접 알림 다음·가벼운 확인 앞, 방해 금지 중엔 건너뜀)이 서울대 모드에서 고른 게시판이 있을 때만 `SchoolNoticeCheck.run`: 게시판마다 3시간에 한 번 첫 쪽만(`SchoolNoticeClient`, 예외 넷), 처음 읽은(또는 다시 고른) 게시판은 기준선만, 본 ID 게시판당 300개, 실패·빈 목록은 기록 그대로 30분 뒤 다시(실패 뒤 첫 성공도 기준선). 키워드(설정, 쉼표, 비면 전부)는 제목에만, 안 맞는 새 글도 본 것으로 남긴다. 알림 채널 `school_notice`(DEFAULT), 게시판별 묶음(`tag school-notice:{id}`), 제목에서 `NoticeDates.findDays`로 날짜 둘이면 "a~b", 하나면 "a"(앞 `~`·뒤 "까지"면 "~a"), 셋 이상이면 없음; 신청·모집·접수·선발·지원·마감·기한·등록이 있으면 "신청 기간:", 아니면 "일정:". 본문은 받지 않는다. 누르면 `Notice.browserUrl`(`NoticeTap.BROWSER`)로 외부 브라우저: 글 하나면 원문, 여럿이면 게시판 목록. 글 하나에 날짜가 있으면 "내 일정에 넣기" 버튼이 채팅 입력창만 채운다(보내지 않음). 설정 → "학교 공지"(`SchoolNoticeSettingsActivity`, 서울대 모드에서만 보임, 기본 아무것도 안 고름 = 요청 없음), 저장 prefs `school_notice`(boards·keywords·state). 게시판을 끄면 그 기록도 바로 지워 다시 켜면 기준선부터. 토큰도 내 마감도 없으면 확인 작업 자체가 건너뛰어 이 확인도 안 돈다. 파서·계획·클라이언트(`SchoolNotices.kt`·`SchoolNoticeClient.kt`)는 `android.*` 없이 Windows 백엔드도 컴파일한다(Windows UI·폴링은 아직 없음). 비서 도구는 없다. 처리방침 2.5. 상세 `docs/phase3-log.md` "학교 공개 공지". 기기 확인 전.

**받은 파일 자동 정리(2026-11-24, 사용자 결정)**: 앱이 MediaStore로 폰 `Download/etl/`에 저장한 파일 중 저장(DATE_ADDED) 뒤 N일(2·7·30, "정리 안 함") 지난 것을 지운다(`files/DownloadCleanup`).
AI가 만든 파일(`영민이가 만든 파일/`, `GeneratedFiles.isGenerated`)과 앱 소유가 아닌 항목은 건너뛴다(권한 요청 없음, 보안 예외는 조용히 무시). 앱 안 작업 폴더 14일 정리는 따로 그대로.
**고르기 전에는 지우지 않는다.** 고르는 곳: 첫 실행 안내 알림 단계(기본 표시 2일, "다음"을 눌러야 저장), 기존 사용자는 채팅 화면을 열 때 대화상자(`CleanupPrompt`, "나중에" 없음,
바깥을 눌러 닫으면 다음에 한 번 더 묻고 두 번 닫으면 더 묻지 않음 = 정리 안 함과 같은 효과), 설정 → 받은 파일. 하루 한 번(주기 확인 작업 시작, 채팅 화면 열 때), 알림 없음, 설정에 "최근 정리: 11/24, 3개".
지운 URI를 기록해 채팅 파일 카드가 "자동 정리된 파일이에요 · 다시 받기"(입력창 채우기)로 보인다(작업 폴더 사본이 남아 있으면 그대로 열린다).

**드라이브에 저장(2026-11-24, 사용자 요청; 이후 카드 버튼은 공유 아이콘으로 통합, 아래는 남겨 둔 저장 구현)**: 기존 파일 카드 아래 버튼 → `ACTION_CREATE_DOCUMENT`(이름·MIME 채움, `files/SaveCopy`)로 고른 곳에 원본 바이트를 복사(뒤에서, 토스트).
OAuth·Drive API 없음. 라벨은 Drive 문서 제공자(`com.google.android.apps.docs.storage`, 매니페스트 `<queries>`) 유무로 "드라이브에 저장"/"다른 곳에 저장".
마지막 저장 위치(`findDocumentPath`로 구한 부모, 안 되면 그 문서)를 `EXTRA_INITIAL_URI`로 다시 쓴다. 처음부터 Drive 루트로 여는 것은 하지 않는다(다른 제공자의 루트 조회는 MANAGE_DOCUMENTS가 필요).
원본이 정리돼 없으면 카드에 버튼 대신 "다시 받기", 저장 중 원본이 없으면 만든 빈 문서를 지운다.

**공유 받기·파일 카드 버튼(2026-11-24)**: "공유 → 영민이"(`chat/ShareReceiverActivity`, exported, ACTION_SEND/SEND_MULTIPLE `*/*`)는 받은 즉시 파일을 기존 첨부 경로(`AttachmentImporter`, 5개·50MB)로 복사하고
글(EXTRA_TEXT, 제목)은 입력창에 채워 새 대화로 연다(자동 전송 없음). content://만 받고 이 앱 자신의 제공자 주소·file://은 버린다(내부 파일 유출 방지).
채팅 화면으로는 무작위 키만 넘기고 내용은 메모리(`ShareInbox`)에 둔다(exported 채팅 화면이 엑스트라의 첨부 경로를 믿지 않게). 첫 설정 전이면 버리고 안내로 보낸다.
파일 카드는 누르면 열기, 카드 바깥 오른쪽에는 텍스트 없는 공유 아이콘만 표시(2026-11-24 사용자 요청). 기존 열기 · 공유 · 드라이브에 저장 버튼 행은 제거했고, Drive 저장도 시스템 공유 목록에서 고른다. 사진 썸네일은 기존처럼 길게 눌러 공유하고, 지워진 파일이면 다시 받기.
비서가 읽으려고 받은 파일(`save_to_phone=false`, `referenceOnly`)과 PDF 쪽 미리보기는 "참고 자료 N개" 아래 기본 접힘으로 표시한다. 펼치면 기존 파일 카드·미리보기로 열 수 있다. 사용자가 요청한 다운로드·생성 파일은 바로 보인다. 분류는 대화 JSON에 저장하며 옛 기록은 폰 사본 없는 파일과 쪽 미리보기를 참고 자료로 본다.

**백그라운드 낭비 줄이기(2026-12-01, 0.4.4)**: 캘린더 콘텐츠 URI 트리거 작업(`CalendarWatch.workNeeded`)은 "자동으로 넣기"가 켜져 있을 때만 건다("내 캘린더 일정 보기"만 켜면 떠 있는 프로세스의 관찰자만). 학식 미리 받기 작업은 실패해도 WorkManager 재시도를 하지 않는다(30분 시도 간격 규칙 때문에 재시도가 아무것도 받지 않았다). 성적 파일은 다시 받아도 같은 실패(너무 큼·형식 아님·엑셀 해석 실패, `GradeFiles.permanentFailure`)면 처리 표시를 해 확인 때마다 다시 받지 않는다(연결·HTTP·잠금·찾지 못함은 계속 다시 시도). 알람 후속 전체 확인(`DeadlineAlarm.onFired`의 manual)은 "등록할 공지"·위젯·내 일정 캐시도 갱신하므로 그대로 뒀고, 위젯 `updatePeriodMillis`(1시간)도 안전망으로 그대로 둔다(사용자 결정).

**Phase 4: 첫 실행 안내 — 구현됨.** Montage(Compose) 기반. 환영 → eTL 토큰(실제로 접속해 확인한 뒤 저장) → ChatGPT 로그인
(브라우저 기본, 코드 방식은 브라우저가 안 될 때만 예비로 노출, 로그인된 상태에서 계정 전환 가능) → 알림 → 완료(추천 질문).
완료·새 대화의 예시는 확정한 여섯 개이며, 자료 요약·파일 받기·제출 확인에는 각각 3~4학점 수강 과목을 무작위로 넣는다(학점은 수강편람 값, 미확인/직접 추가 수업 제외). 자료 질문은 파일·모듈에서 접근 가능한 문서가 확인된 과목, 제출 확인은 최근 온라인 과제(마감 -30일~+14일 또는 최근 등록)가 확인된 과목을 먼저 쓴다. 화면 재구성·회전 때는 선택을 유지한다. 0.2.8.
**서울대 로그인으로 연결(2026-11-27)**: TOKEN 단계의 기본 버튼은 "서울대 로그인으로 연결"(앱 안 SSO 화면 → 토큰 자동 발급, 보안 규칙의 예외 둘), 보조는 "직접 발급해서 붙여넣기"(기존 흐름).
설정 → eTL 토큰에도 같은 버튼과 "붙여넣기" 버튼이 있고, 설정의 붙여넣기 저장도 이제 eTL에 확인한 뒤 저장한다(`etl/EtlTokenCheck`, 안내와 공유). 저장 뒤 할 일은 붙여넣기와 같다(설정: `CodexSession.restart`).
"eTL 토큰 만들러 가기"/"eTL 설정 페이지 열기"를 누른 뒤 처음 돌아왔을 때만 클립보드를 한 번 보고(창 포커스 때) 토큰 모양이면 채워 확인한다. 401/403이면 "eTL에서 토큰 발급이 막혀 있어요" + 붙여넣기 권유.
패스키(WebAuthn)는 WebView에서 지원되지 않을 수 있다(androidx.webkit 없음). 모바일 인증은 앱 전환(Pass-Ni 푸시) 방식이라 URL 핸드오프가 없다. 상세·기기 확인은 `docs/phase2-log.md`.
**iOS도 같다(2026-12-01)**: `ETLKit/EtlLogin.swift`·`EtlTokenIssuer.swift`(규칙·요청, `EtlLoginTests`) + 앱 `UI/Onboarding/EtlLoginSheet.swift`(WKWebView `nonPersistent()` 시트, 끝나면 저장소를 지우고 버려 다음 실행 정리가 없음, 토큰 이름은 `영민이 (iPhone17,1)`처럼 기기 모델 식별자, 페이지 alert/confirm은 앱 대화상자). 가상 eTL에서는 숨기고 막는다. 실제 아이폰·서울대 로그인 확인 전.
**연세대 LearnUs·KAIST KLMS(2026-12-05, Android; 0.6.0부터 정식 빌드에도 보임)**: 새 폰의 첫 실행 안내에 환영 다음 "학교 고르기"(`etl/School`·`SchoolMode`, `OnboardingViewModel.canChooseSchool`). 안내를 마쳤거나 토큰·가상 eTL이 있던 폰은 안내에 학교 단계가 없고 서울대로 쓴다. Moodle 학교는 `MoodleLoginActivity`(학교 SSO → 모바일 토큰) + 공지 게시판용 웹 세션 쿠키(`MoodleNotices`, 화면이 보일 때만). 가상 eTL은 서울대를 골라야 보인다. 설정 → "학교 바꾸기"(0.6.0부터 정식 빌드도, 가상 eTL에서는 숨김): 확인 창(`SchoolSwitchDialog`, 지우는 것 = `SchoolMode.wipe`·`DemoWipe.SWITCH_CLEAR_PREFS`·캘린더 연동 끄기) → 학교 선택을 지우고 다시 시작 → 새 프로세스가 지우고 안내를 학교 고르기부터(`SchoolMode.canChoose`는 남긴 만든 PDF 기록 `generated_files`를 무시). iOS는 앱이 스스로 끄지 않으므로(Apple 지침) 확인하면 그 자리에서 지운다(`SchoolSwitch.switchNow`: 표시 먼저 → 답변 턴·확인 멈춤(엔진은 유지) → `prepareLaunch` → 알림·추천 질문 비우기 → 안내 학교 고르기; 도중에 죽으면 다음 실행의 `prepareLaunch`가 마저, 2026-12-06). 지우는 것을 바꾸면 확인 창 문구와 처리방침 4항도 고친다. 화면 문구는 `School.lms()`/`lmsName`(서울대 문구는 그대로). 처리방침 2.0.
**공지 세션 유지·새 공지 알림(2026-12-06)**: 한 시간마다 도는 확인 작업(`NotifyRunner.runCheck` → `MoodleNotices.forCheck`)이 저장된 웹 세션으로 공지 게시판 목록을 읽어(홈 새로 받기와 같음, 일정 공지 본문 자동 열기 포함) 로그인을 이어 가고, 읽은 공지를 스냅숏에 넣어 서울대와 같은 공지 알림 경로(기준선·중복 키·과목 끄기·방해 금지·등록할 공지)로 보낸다(이 학교 공지를 처음 다 읽은 확인은 기준선만, `moodle_notices`의 `check_baseline`). 확인이 세션 끝(쿠키 있음 → 지워짐)을 찾으면 "공지를 보려면 다시 로그인해 주세요" 알림 한 번(채널 `deadline`, 방해 금지면 끝난 뒤, 누르면 채팅 위에 `MoodleLoginActivity`, 새 쿠키 저장·`clear`가 상태를 지움, 같은 확인의 토큰 거부는 토큰 알림만). 세션이 끝나면 살아 있던 시간·마지막 성공 읽기를 앱 로그에 한 줄(`moodle session ended`, 유휴 만료인지 절대 수명인지 현장 확인용). **앱 안 학교 화면(같은 날, Android)**: 앱이 여는 그 학교 사이트 링크(홈·알림·알림 기록·채팅 링크 등 `LearningXOpenActivity.intent` 한 곳)는 외부 브라우저(다시 로그인, LearnUs는 글 대신 홈으로 보냄) 대신 `notify/MoodleBrowserActivity`가 저장된 웹 세션 쿠키를 사이트 호스트에만 넣고 연다(공식 LearnUs 앱 `kr.coursemos.yonsei`는 웹 껍데기, 글 딥링크 없이 실행만 → 메뉴 "{LearnUs|KLMS} 앱으로 열기"·"브라우저로 열기"). 로그인 화면으로 가면 그 자리에서 로그인하고 사이트 화면으로 돌아오면 그 사이트 쿠키만 `saveSession`(백그라운드 세션·다시 로그인 상태도 새로, 토큰은 그대로) 뒤 원래 주소로 한 번(규칙 `etl/MoodleBrowse`, `MoodleBrowseTest`). 학교 도메인 https만 안에서, 그 밖 https는 브라우저, 첨부는 사이트 호스트에서만 그 쿠키로 `Download/etl/`, 닫으면 웹 저장소를 지운다(강제 종료면 다음 시작에 `wipeIfInterrupted`). 처리방침 2.1. S908N 연세대 debug 빌드로 확인(2026-12-06): 세션이 끝난 상태에서 홈 공지 → 앱 안 로그인 → 원래 글로 돌아옴, 쿠키 저장·홈 "다시 로그인" 줄 사라짐, 다른 공지는 로그인 없이 열림, 메뉴 두 항목. 한 시간 확인·알림·첨부·KAIST는 기기 확인 전. **iOS도 같다(같은 날)**: `UI/Common/SchoolBrowser.swift`(규칙 `ETLKit/MoodleBrowse`)가 `SchedLinks.openEtl`·알림 누르기·`RootView`의 `openURL`·채팅 선택 글 링크에서 그 학교 사이트 주소를 Safari 대신 연다. `nonPersistent()` 저장소에 쿠키를 사이트 호스트에만 넣고, 다시 로그인하면 `MoodleNotices.saveSession` 뒤 원래 글로 한 번, 첨부는 WKDownload로 파일 앱 영민이 폴더 → Quick Look, 메뉴는 "Safari로 열기"만(학교 앱 열 방법 없음), iOS 처리방침 1.12. iOS에는 한 시간 확인이 없다. CI 빌드·기기 확인 전.
**고려대(2026-12-06, 0.6.1 APK·TestFlight부터 정식 빌드에도, 사용자 결정)**: 고려대 LMS(`lms.korea.ac.kr`, 공개 첫 화면 제목 "고려대학교 LMS")의 실체는 Canvas `https://mylms.korea.ac.kr`이다(응답에 `x-canvas-meta`, `/login` → Xinics SSO `lms.korea.ac.kr/xn-sso/gw.php?cvs_lgn=true`; 익명 요청으로만 확인). **2026-12-07 실기기(S908N, 실제 계정)**: SSO는 `mylms.korea.ac.kr`로 돌아오고 세션 쿠키(`_normandy_session` 등 + LearningX `xn_api_token`)도 이 호스트에 붙는다(처음 쓴 `canvas.korea.ac.kr`은 같은 Canvas지만 쿠키가 없어 SSO로 되돌아감) → 주소를 `mylms`로 바꾸자 로그인·`users/self`·과목 목록·학기 판정·공지 API(그 계정 과목은 공지 0개)까지 확인. 확인 도구 `debug/KoreaProbeReceiver`(개수·이름만 로그). 그래서 Moodle 학교가 아니라 서울대처럼 Canvas 코드를 주소만 바꿔 쓴다: `School.KOREA`(id `korea`, 엠블럼 "KU", `isSnu`/`cookieLogin`/`debugOnly`), `SchoolMode.apply`가 `EtlClient.canvasOrigin`·`cookieAuth`를 정한다(서울대·Moodle 학교는 `BASE_URL`·false 그대로). 첫 실행 안내의 학교 고르기에 보인다(처음엔 debug 전용이었다). **iOS도 같다(같은 날)**: `ETLKit/KoreaCanvas.swift`(판정)·`EtlClient.authHeader`, 로그인은 `EtlLoginSheet` 고려대 모드(korea.ac.kr https만), 쿠키는 Keychain `korea_session_blob`. 서울대 전용은 `self == .snu`로 가른다(`moodle == nil`은 "Canvas 학교"). 이름은 두 플랫폼 모두 "고려대학교 LMS". 고려대 링크는 Safari. **화면 문구는 "토큰" 대신 "웹 로그인"(사용자 결정)**: 다른 학교는 `School.lms`가 "eTL 토큰"을 "(LMS 이름) 로그인 정보"로 바꾸고, 비서 도구의 연결 없음 오류는 `School.noLoginError`, 안내·설정은 "고려대 웹 로그인으로 연결할게요/연결해요". 서울대 문구는 그대로. CI 빌드·실제 계정 확인 전.
**인증은 토큰이 아니라 로그인 세션 쿠키(사용자 결정)**: 고려대가 개인 액세스 토큰 발급을 허용하는지 모르기 때문. `onboarding/KoreaLoginActivity`(`schoolWebView`, korea.ac.kr https만, 그 밖 https는 브라우저, 인증 앱은 BROWSABLE, 시작·끝 WebView 저장소 삭제·dirty 표시)가 Canvas 화면에 돌아오면(`KoreaLogin.isLanding`) `mylms.korea.ac.kr` 쿠키를 잡아 `EtlTokenCheck.verifyAndSave`(쿠키로 `users/self`) → Keystore 저장(`TokenStore.schoolStore`, 별칭 `korea_cookie_key`). `EtlClient`는 쿠키 모드면 `Cookie`만 그 origin에만(`authHeader`), GET만, 리다이렉트에 붙이지 않고, 401(`unauthenticated`는 "권한" 문구가 섞여도)·로그인 화면 리다이렉트(`isLoginRedirect`)를 `EtlAuthException`(기존 토큰 거부 경로: 알림 "고려대학교 LMS에 다시 로그인해 주세요", 설정 다시 로그인)으로 본다. 도구 결과는 쿠키 전체와 값(8자 이상)을 가린다(`EtlClient.secrets`). 한 시간마다 도는 확인이 세션을 이어 간다고 보고 따로 유지 요청은 없다. 학교 바꾸기·연결 해제가 쿠키를 지운다. 가상 eTL은 그대로 서울대 전용.
숨긴 것: 학식, 수강편람 시간표·강의계획서(`etl_syllabus`, 시간표는 직접 넣은 수업만), LearningX 게시판 도구·성적 게시판 스캔, 서울대 토큰 발급·"서울대 로그인으로 연결"(`EtlClient.otherSchool`이 `requireReal`·수강편람·토큰 발급을 막는다). 과제·공지·파일·새 강의자료 알림·성적·성적 통계·제출 확인·`etl_get`(허용 경로 그대로, 고려대 호스트)은 그대로. 고려대 링크는 지금 외부 브라우저로 연다(앱 안 학교 화면은 후속). 화면 문구는 `School.lms()`("LMS"는 받침 없이 읽혀 조사 규칙 그대로).
**계정으로 확인할 것**: SSO 착지 주소(로그인 뒤 Canvas 어느 경로로 오는지, `/login` 등 중간 단계 목록이 맞는지), 세션 쿠키 이름(`_normandy_session`·`log_session_id` 등, 로그에 이름만), 세션 수명(한 시간 확인으로 유지되는지), Canvas가 세션 쿠키 GET API를 받는지와 만료 응답(401 JSON/리다이렉트), 학기 판정용 `term.name` 모양, 공지(Canvas announcements인지 LearningX `boards_v2`인지), 개인 액세스 토큰 발급 가능 여부(되면 토큰 방식으로 바꿀지). 개인정보처리방침은 Android 2.1("고려대학교")·iOS 1.12("고려대학교 LMS")에 반영했다. 단위 테스트(`KoreaSchoolTest`)만, 기기 확인 전.
**서강대학교 eClass(2026-12-19, Android, 사용자 결정: 학교 고르기에 정식으로, 범위는 비서 도구만)**: 서강대 eClass(`https://cyber.sogang.ac.kr`)는 Canvas도 Moodle도 아닌 **ILOS**(`*.acl` 화면, API 없음)라 `etl/IlosBackend`(`EtlBackend`)가 Canvas `/api/v1/…` 경로(과목·과제·제출 여부·공지·파일 목록·받기)를 받아 eClass 화면을 읽고(`etl/IlosParse`, 순수) Canvas 모양으로 답한다. 모르는 경로는 한국어 404, 다른 호스트로 넘기지 않는다. `School.SOGANG`(id `sogang`, "서강대학교 eClass", "SG", `cookieLogin`, `canvasApi = false` → 15분 가벼운 확인 대신 한 시간 전체 확인, 숨긴 도구는 연세대와 같음(`etl_get`·게시판·강의계획서·학식), 새 강의자료 알림 끔). 로그인은 고려대 화면을 공용으로 바꾼 `KoreaLoginActivity`(`School.cookieSite`: `KoreaLogin`/`IlosLogin`)에서 sogang.ac.kr만, 착지 `/ilos/main/main_form.acl`, 쿠키는 `/ilos` 경로 주소로 읽어(`JSESSIONID`가 Path=/ilos) Keystore(`sogang_cookie_key`). ILOS는 강의실 들어가기(`eclass_room2.acl`)가 서버의 "지금 과목"을 바꾸므로 세션마다 잠금 하나로 "들어가기 → 그 과목 요청"을 묶는다. 요청은 인스턴스당 40번 상한, 과목 묶음 5분·첨부 30분 메모리 기억, 과제 마감은 prefs `ilos_cache`(연결 해제·학교 바꾸기가 지움), 공지 본문은 한 번에 5개까지. 세션 끝(로그인 화면 스크립트·리다이렉트, JSON `E_NOSESSION`, 익명 요청으로 실측)은 `EtlAuthException` → 고려대와 같은 다시 로그인 알림. 서강대 서버가 중간 인증서(Sectigo OV R36)를 빼먹어 `res/xml/network_security_config.xml`이 cyber·eclass 두 호스트에만 그 인증서를 더 신뢰한다(그 밖은 시스템 기준·평문 금지 그대로). 근거는 학생 브라우저의 값 없는 골격 보고서뿐이라 **실제 계정으로 돌려 본 적 없다**: 강의자료 보기 경로·제출 판정·마감 라벨 등 추측 목록과 엔드포인트·칸·파서 규칙은 `docs/sogang.md`(iOS 이식 기준). 처리방침 2.6. 단위 테스트(`SogangSchoolTest`)만, Windows 없음. **iOS도 같다(2026-12-20, 0.4.2)**: `ETLKit/IlosLogin.swift`(`IlosLogin`·`IlosTrust`: 중간 인증서를 두 호스트 신뢰 평가에만 보충, 기준(anchor)은 그대로)·`IlosParse.swift`·`IlosBackend.swift`(async, 세션 잠금 `AsyncSemaphore`+`@TaskLocal`로 재진입), `EtlClient.ilos`/`responder`(서강대는 `cookieAuth` 끔), `School.canvasApi`, 로그인은 `EtlLoginSheet` 서강대 모드(로그인 시트 TLS 보충은 실기기 확인 전), 쿠키 Keychain `sogang_session_blob`, 마감 기록 UserDefaults `ilos_cache`(연결 해제가 지움, iOS 백업에 들어감), iOS 처리방침 1.14, 시험 `SogangIlosTests`(Swift Testing). 상세 `docs/sogang.md` "iOS". CI 빌드·기기 확인 전.
**2026-11-24**: 확인된 과목이 없어도 이번 학기 과목을 하나라도 알면(시간표 → eTL 강의 목록 → `SnapshotCache`, 숨긴 과목 제외) 과목명을 붙이고, 일반 문구로 굳히지 않고 데이터가 생기면 다시 고른다(`OnboardingLogic.knownCourses`, 순위는 `docs/phase2-log.md`).
**7번째 예시 모의고사(2026-11-27, 사용자 요청)**: "{과목} {중간고사|기말고사|시험} 대비 모의고사 PDF로 만들어줘"(`onboarding/MockExam.kt`, iOS `NotifyKit/MockExam.swift`, 순수·KST). 시험 이름: 내 일정의 시험(완료 아님)이 6주 안에 있으면 가장 가까운 것 — 제목의 중간/기말 → 시험 날짜가 7~9주차면 중간고사·14~17주차면 기말고사 → 그 밖 "시험"; 없으면 오늘 주차로 1~8주차 중간고사, 9~16주차 기말고사, 방학·계절학기 "시험". 1주차는 3월 2일/9월 1일이 든 주의 월요일(주말이면 다음 주; 앱 데이터에 개강일이 없음). 과목: 그 시험의 과목 → 과목 칸이 비면 제목에 든 이번 학기 과목명 → 자료 질문의 가장 좋은 순위 과목 중 앞의 세 질문과 안 겹치는 것(1학점으로 내려가지 않음). 지침 "시험 자료 만들기"와 `study_search` 설명에 "모의고사"를 넣었다.

**가상 eTL(2026-11-30, Play 심사용, iOS `FakeEtl`과 같은 자료)**: 첫 실행 안내 eTL 단계의 보조 버튼 "가상 eTL로 테스트하기"(두 flavor의 release에도 있음). 서울대 계정 없이 가상 과목 3개·과제(오늘/7일 안 마감, 누락, 제출, 채점+분포)·공지(시험, 휴강·보강)·파일 2개·시간표로 앱을 쓴다. 비서는 실제(ChatGPT 로그인 그대로).
바꿔 끼우는 곳은 `EtlClient` 하나: `EtlClient.demo`(`EtlBackend`, `etl/FakeEtl.kt`)가 꽂혀 있으면 `get`/`getAll`/`download`가 그리로만 가고 연결을 열지 않는다(없는 경로는 `fake-404` 오류, 실제 서버로 넘기지 않음). `TokenStore`는 가상 모드에서 저장소를 읽지도 쓰지도 않고 자리 표시 토큰(`EtlClient.DEMO_TOKEN`)만 준다 → 기존 `EtlClient(token)` 호출부(도구·알림 확인 작업·위젯·화면)가 그대로 가상으로 간다. 모드와 토큰이 어긋나면 클라이언트를 만들지 않는다(`backendFor`).
`EtlClient` 밖에서 학교로 나가는 곳은 따로 막는다: 게시판 `BoardClient.http`(`requireReal`), 수강편람 `CatalogClient.connect`(시간표는 `FakeEtl.weekly`), `EtlTokenIssuer`, `EtlLoginActivity`. 캘린더 연동 화면·자동 넣기·비서 캘린더 도구·"캘린더에 추가"는 한국어 안내로 막고, eTL(서울대 호스트) 링크는 `LearningXOpenActivity`가 열지 않고 안내만 한다. 학식(`snuco.snu.ac.kr`, 공개)·공개 기출 자료·알림·위젯은 그대로다. 가상 자료의 주소는 기존 파서 때문에 `https://myetl.snu.ac.kr/…` 모양이다(요청·열기는 위에서 막힘).
**데이터 분리**: 저장소를 둘로 나누지 않고 (1) 들어가기는 안내를 끝낸 적 없고·토큰 없고·실제 데이터가 없는 폰에서만(`DemoMode.canEnter`, `DemoWipe.hasUserData`), (2) 끝내기(설정 → "가상 eTL 끝내기")는 표시만 남기고 프로세스를 끝낸 뒤 **다음 시작의 맨 앞**(`Phase0App` → `DemoMode.init`)에서 지운다: "eTL 연결 해제"의 캐시 + 대화(`chats/`, `codex-home`의 로그인 파일 외 전부)·작업 폴더·폰에 받은 가상 파일과 만든 PDF·내 마감·시간표(직접 넣은 수업, 보강·휴강)·숨김·과목별 알림·알림 기록·중복 방지 기록(`DemoWipe.CLEAR_PREFS`). eTL 토큰 저장소·ChatGPT 로그인·설정은 남기고 안내를 처음(환영 화면)부터 다시 연다. 다시 시작은 별도 프로세스 `:restart`의 `phase0/RestartActivity`가 앱 프로세스를 끝내고 런처 화면을 여는 방식이다(2026-12-02, 0.4.7; 예전에는 같은 프로세스에서 화면을 띄우고 자신을 끝내 새 화면도 함께 사라졌다, S908N). `Phase0App`은 앱 프로세스가 아니면 초기화하지 않는다. 채팅 화면 위에 닫을 수 없는 "가상 eTL 사용 중" 배너, 설정의 eTL 칸은 가상 eTL 칸으로 바뀐다. 쓰기 도구는 기존 쓰기 권한 정책 그대로.
가상 마감은 부를 때의 오늘 기준이라 하루가 지나면 하루씩 밀린다(마감 변경 알림이 한 번 올 수 있음). 심사 안내문은 `docs/release.md` "심사용 가상 eTL". **가상 모드의 "지금 확인"(0.4.7)**: 설정의 "지금 확인"을 사용자가 누르면(`NotifyScheduler.checkNow(userPressed = true)`) 가상 모드에서만 마감·공지 중복 방지 기록과 공지 기준선을 비워(`NotificationPlanner.forgetForReplay`) 누를 때마다 가상 마감·공지 알림을 다시 보인다(심사 안내용). 실제 모드·주기 확인·알람은 그대로다. S908N Play release 빌드로 확인(2026-12-02): 1~4번 안내, 내 일정·시간표·성적 통계, "지금 확인", 링크·캘린더 막힘, 끝내기 뒤 스스로 다시 시작(약 0.35초)·데이터 삭제. 기기 미확인: 비서 질문·답변 신고(ChatGPT 로그인 필요), 끝내기 뒤 로그인 유지.
**체험용 비서(2026-12-02, Play 심사용: 심사자에게 서울대·ChatGPT 계정이 모두 없음)**: 가상 eTL에서만, 첫 실행 안내 ChatGPT 로그인 단계의 "ChatGPT 없이 체험하기"로 켠다(`DemoMode.trial`, prefs `demo_mode`의 `trial` → 가상 eTL 끝내기가 함께 지움). 켜져 있으면 Codex를 띄우지 않고(`ensureStarted`가 프로세스 없이 READY, OpenAI로 아무것도 안 감) `CodexSession.sendTrial`이 진짜 턴과 같은 길(대화 목록·진행 표시·파일 카드·NOTICE·글자 흐름·멈춤·답변 완료)로 `codex/TrialAssistant`(순수, `TrialAssistantTest`)의 시나리오를 돌린다. 네 질문을 키워드로 맞추고(이번 주 마감 → `etl_assignments`; 회로이론 강의자료 → `etl_courses`·`etl_files`·`etl_download`·`etl_read_file`; 시험 공지 → `etl_announcements`·`my_deadlines`(중복 확인)·`my_deadline_add`(kind=exam, `source_announcement_id`); 모의고사 → `make_pdf`) 앱의 진짜 도구(`EtlService.tools`, `ToolOrigin`은 `trial-{대화}`)를 가상 자료에 불러 결과로 답을 채운다. 미리 써 둔 것은 문장·요약·모의고사 본문뿐. 쓰기는 기존 쓰기 권한(기본 AUTO_ADD)을 그대로 거친다. 맞지 않는 질문·첨부만은 네 질문 목록. 말풍선 위 "체험용 예시 답변"(`Message.model`, 신고 메일의 AI 모델 칸), 배너 `DemoMode.TRIAL_NOTE`, 모델 고르기 숨김, 예시 질문은 네 개, 설정 계정 줄 "ChatGPT 없이 체험 중이에요 · 로그인하면 진짜 비서가 답해요". 설정에서 로그인을 누르면 그때 Codex를 띄우고(`startForLogin`) 로그인이 끝나면 체험이 꺼진다(API 키 사용으로 바꿔도). S908N에서 별도 applicationId debug 빌드로 확인(2026-12-02): 안내 → 체험 → 홈 물어보기, 네 질문 답·파일 카드·NOTICE·PDF, 멈춤, 신고 창의 모델 칸, Codex 프로세스 없음, 설정 로그인 시작·취소 뒤에도 체험 유지, 끝내기 뒤 표시·가상 파일 삭제. 기기 미확인: 체험 중 실제 ChatGPT 로그인 완료 뒤 진짜 비서 전환, Play release 빌드, 다크 모드·큰 글꼴 화면.
**iOS도 같다(2026-12-02)**: `AssistantKit/TrialAssistant.swift`(질문·순서·문장 같음, `TrialAssistantTests`는 진짜 `Toolbox`를 `FakeEtl`에), `ChatController.runTrialTurn`(도구는 `Toolbox.run`, `ToolOrigin`은 대화 ID, 18ms 조각), `AssistantAuth.trial`(가상 저장소 prefs `ui`의 `trialAssistant` → 가상 데이터 초기화가 지움, 실제 eTL로 바꾸면 쓰지 않음). 켜져 있으면 `account/read`·엔진 스레드 지우기를 하지 않아 엔진을 새로 켜지 않고(로그인을 누르면 그때 켜짐, 이미 켜진 엔진은 끄지 않음 — 같은 클라이언트는 다시 켤 수 없다), 로그인·API 키 연결이 성공하면 꺼진다. 다른 점: iOS 가상 eTL은 가상 토큰 때문에 첫 실행 안내를 건너뛰어 버튼을 설정 → ChatGPT 계정에도 둔다(안내 로그인 단계는 "처음 안내 다시 보기"로만). iOS 가상 자료가 Android와 조금 달라(과제 1022 없음, 시험 공지 "오후 2시부터 4시까지"라 끝 시각 없음) 이번 주 마감 4개·시험 시각에 끝이 없다. 심사 메모 `ios/APP_STORE.md` 7항·`TESTFLIGHT_REVIEW_NOTES.txt`. TestFlight 0.3.3 (1018.1)로 올렸고 이 빌드가 App Store 제출 후보(`APP_STORE.md` 0항), 기기 확인 전.

**앱 꾸미기(2026-11-30, 사용자 요청, Android·iOS)**: 설정 → "앱 꾸미기"에서 (1) 채팅 화면 상단 큰 제목을 직접 입력(`chat/AppLook`·`AppLookLogic`, iOS `AppLookStore`·ChatKit `AppLookLogic`; 비면 "영민이", 최대 10글자(grapheme), 공백 정리·제어 문자 제거). 바뀌는 건 이 제목뿐이고 런처 이름·알림 앱 이름·캘린더·비서 호칭·워드마크는 "영민이" 그대로다(알림 맨 위 앱 이름은 Android·iOS 모두 앱이 바꿀 수 없다). (2) 앱 아이콘 기본/하늘/숲/노을(마스코트 모양 같고 배경·몸·얼굴·눈 색만 다름, `res/values/icon_variants.xml`, 모노크롬 레이어 공유). Android는 런처 항목을 `<activity-alias>` 4개로 옮기고 `setComponentEnabledSetting(DONT_KILL_APP)`로 하나만 켠다(새 것 먼저 켜고 나머지 끔). **기본 별칭 이름은 예전 런처 액티비티 이름 `kr.snu.etlassistant.chat.ChatActivity` 그대로**라 업데이트해도 홈 화면 아이콘이 남는다 — 그래서 실제 클래스는 `ChatScreenActivity`이고 코드에는 `typealias ChatActivity`를 남겼다(`ChatActivity::class.java`는 실제 클래스). 아이콘을 바꾸면 기본 별칭이 꺼지므로 **문자열로 채팅 화면을 열 때는 `ChatScreenActivity.CLASS_NAME`(별칭 이름 금지)**. 바꿀 때 "런처에 따라 홈 화면 아이콘이 잠깐 사라지거나 다시 놓아야 할 수 있어요" 확인 창. iOS는 `setAlternateIconName`(시스템 안내 그대로), 에셋 `AppIconSky|Forest|Sunset` + `ASSETCATALOG_COMPILER_ALTERNATE_APP_ICON_NAMES`, 미리보기 `IconPreview*`. 기기 미확인: 삼성·픽셀 런처에서 아이콘 전환(홈 화면 아이콘 유지/사라짐, 위젯·고정 바로가기), 업데이트 뒤 기존 홈 화면 아이콘 유지, iOS 대체 아이콘(CI 빌드 포함).

**기기 간 연동(2026-12-08, 사용자 요청, Android 먼저, 기기 확인 전)**: 폰↔태블릿. OAuth·Google API 없이 사용자가 시스템 파일 선택기로 고른 파일 하나(`youngmin-sync.json`, 보통 구글 드라이브, `takePersistableUriPermission` 읽기+쓰기)를 앱 시작·채팅 화면 `onStart`·주기 확인 작업(`NotifyCheckWorker`)·연동 대상 저장소 변경 4초 뒤에 읽기 → 병합 → 바뀌면 쓰기(`sync/DeviceSync`, 실시간 푸시 없음). 형식·병합은 android.* 없는 `sync/SyncModel.kt`(`SyncEngine`·`SyncCodec`·`SyncJson`, 시험 `SyncEngineTest`): 평평한 키(`mine:{id}`, 회차별 `mine:{id}:done|skip:{날짜}`, `class:`, `change:`, `hidden:`, `course:`, `set:{prefs}:{키}`) → `{at, value}`, 키별 늦은 쪽 승(같으면 파일), 삭제는 묘비 30일, 처음 연결한 기기의 기존 값은 시각 0(파일 쪽이 이김), `version` 1이 아니거나 깨진 파일은 덮어쓰지 않고 멈춤. 저장소는 거의 그대로 두고 SharedPreferences 변경 알림으로 바뀐 순간 시각을 찍으며, 받은 값은 각 저장소의 원래 save로 넣는다. 연동: 내 마감·시험, 직접 넣은 수업, 보강·휴강, 숨긴 과제, 과목별 알림, 앱 설정(`SyncCodec.SETTINGS`: 알림 설정·학식·화면 모드·반말·채팅 제목·공개 기출). 제외: 토큰·쿠키·ChatGPT·대화·파일·성적 통계·학번·알림 기록, 기기별 설정(정확한 알람·배터리·캘린더 연동·아이콘·받은 파일 정리·비서 쓰기 권한·모델). 설정 → "기기 간 연동"(`sync/DeviceSyncActivity`), 첫 실행 안내 환영 단계 "이미 영민이를 써봤어요 (정보 연동하기)"(파일의 학교는 학교 고르기 기본값만). 가상 eTL에서는 막고 `device_sync`는 `DemoWipe.CLEAR_PREFS`(학교 바꾸기·데모 끝내기). 처리방침 2.5. 상세·형식·기기 확인 항목 `docs/sync.md`.

**AI 답변 신고(2026-12-01, Google Play AI 생성 콘텐츠 정책, direct·play 공통)**: 완료된 비서 답변 아래 "전체 복사" 옆 깃발 아이콘(글자 없음)과 말풍선 접근성 동작 "답변 신고" → 앱 안 시트(`chat/AnswerReportUi.kt`): 사유 칩 5개(하나 골라야 보냄)·메모 500자·"내 질문도 함께 보내기"(기본 끔)·**보낼 내용 미리 보기**. 제목·본문은 순수 `chat/AnswerReport.kt`(`AnswerReportTest`)가 만든다: 답변 앞 1500자, 앱 버전+배포 경로, 답한 모델 ID(`Message.model`, `CodexSession`이 답 확정 때 기록, 모르면 "자동 선택(이름 모름)"), KST 시각. 지금 eTL 토큰·API 키·Canvas 토큰 모양·`LogRedact` 대상·폰 안 절대 경로는 가리고, 다른 대화·첨부 내용·계정 이메일은 넣지 않는다.
**iOS도 같다(2026-12-02)**: `ChatKit/AnswerReport.swift`·`DevContact.swift`, 앱 `UI/Chat/AnswerReportSheet.swift`, `Message.model`·`reported`. 보내기는 메일 계정이 있으면 앱 안 `MFMailComposeViewController`, 없으면 `mailto:`, 그것도 안 되면 복사+안내(앱은 보내지 않음). 앱 안 작성 화면은 보냈거나 저장했을 때만 "신고했어요". iOS 처리방침 1.8.
"메일로 보내기"는 `ACTION_SENDTO` `mailto:`(받는 사람은 URI에만, 제목·본문은 URI 쿼리와 EXTRA_SUBJECT/EXTRA_TEXT 둘 다)로 이용자의 메일 앱을 열 뿐 앱이 보내지 않는다(네트워크 예외 아님). 메일 앱이 없으면 같은 글을 클립보드에 복사하고 주소·오픈채팅 안내 창. 어느 쪽이든 말풍선에 "신고했어요"(대화 JSON `reported`), 답은 숨기지 않는다. 주소는 `chat/DevContact.kt`의 `DevContact.EMAIL`(= Play 스토어 연락처 `parkym235@gmail.com`, 처리방침 10항) 한 곳이고, 설정 → 앱 정보 → "건의사항 · 오류 제보"의 "메일 보내기"도 같은 상수를 쓴다(오픈채팅 주소도 `DevContact.OPEN_CHAT_URL`). 처리방침 1.8 2항 "답변 신고·문의 메일". 계정이 있는 메일 앱(Gmail·삼성 이메일)에 채워지는지는 기기 미확인. 상세 `docs/play-console.md` 6항.

**UI와 모델 선택:** 채팅·설정·안내 화면은 모두 Compose + Montage(`DesignSystemTheme`)다. 툴체인은 Gradle 8.14.3 / AGP 8.13.0 /
Kotlin 2.3.20 / compileSdk 36. AI 모델과 추론 강도는 `model/list`로 계정이 쓸 수 있는 것만 보여 주고(기본 "자동"),
`thread/start|resume`의 `model`, `turn/start`의 `model`·`effort`로 전달한다. 목록에 없는 선택은 요청에서만 빼고 저장값은 건드리지 않는다.
계정(플랜 포함)이 바뀌면 목록을 다시 받는다. `thread/resume`에 model을 넣는 것과 effort 적용 여부는 기기에서 아직 확인하지 못했다.
**글꼴(2026-12-01)**: Montage가 넣는 Pretendard JP(한자·가나 포함 OTF 4개, APK 11.7MB)를 앱 `res/font/{regular,medium,semi_bold,bold}.otf`의 같은 이름 공식 Pretendard 1.3.9(한국어, SIL OFL 1.1, 수정 없음, npm·GitHub 릴리스 해시 일치)로 덮어쓴다(APK 4.2MB).
세로 metric(unitsPerEm 2048, hhea 1950/-494/0)은 같다. 한자는 시스템 글꼴로 그려진다. Montage 버전을 올릴 때 글꼴 리소스 이름이 바뀌었는지 확인한다. Android 앱에는 오픈소스 고지 화면이 없다(글꼴 파일 name 표에 저작권·OFL 문구가 들어 있다).
화면 모드(0.2.4부터)는 설정 → 기타에서 시스템 설정·라이트·다크로 선택한다(`AppAppearance`, 기본 시스템 설정). 0.2.5부터 채팅 상단(2026-12-02부터 홈 상단에도, 홈을 만들 때 빠졌던 것)의 해·달 버튼으로 현재 화면과 반대 모드를 바로 선택할 수 있으며, 설정의 시스템 설정 선택은 유지한다. 모든 액티비티는 `AppCompatActivity`이고 `AppCompatDelegate`로 기기 설정과 독립적으로 적용한다. Montage 색상은 Android 색상 리소스를 읽으므로 `DesignSystemTheme`의 불리언만 바꾸지 않는다.

**말투(2026-11-21, 사용자 지시)**: 기본은 친근한 해요체로 고정한다("~입니다/~습니다" 금지, 짧고 담백, 이모지·감탄사·인사말 없음, 정확성 우선). 규칙은 AGENTS.md "말투" 절.
설정 "대화 → 반말로 대화"(기본 꺼짐, `AppSettings.casualTone`)를 켜면 반말. 선택은 `thread/start`·`thread/resume`의 `developerInstructions`로 턴마다 보낸다
(app-server 스키마에서 대화별 지침을 받는 필드는 이 둘뿐이고 `turn/start`에는 없다).

**홈 화면 위젯**(2026-11-23 구현): `widget/HomeWidgets.kt`. 일정 위젯(기존 마감)은 2×2·2×1, 제목은 개수 없이 "일정"으로 표시한다. 가까운 미제출·미완료 마감부터 표시하며 지난 마감은 제외한다.
표시 개수는 실제 높이·시스템 글꼴 크기로 계산해 들어가는 만큼 채운다(두 개 기준/16개 상한 제거, 0.2.8). 설정 → 기타 → 홈 화면에 위젯 추가하기에서 종류를 고르면 시스템 추가 확인 창을 요청한다.
과제는 eTL 링크, 내 마감은 수정 창과 직접 완료 체크로 연결한다. 시간표는 날짜 없는 4×4·4×6 주간 블록이며 커스텀 수업과 이번 주 휴강·보강을 반영한다(휴강은 흐린 블록).
다음 수업 2×1은 시작 30분 뒤(짧은 수업은 종료 때) 다음 수업으로 넘기며 휴강은 제외한다. 크기 추가·구분선·모서리 여백은 0.2.8에 포함됐다.
각 저장소가 갱신될 때 위젯도 갱신하며, 알림이 꺼져 있어도 위젯 전용 시간당 조회가 돈다(최근 과제 캐시 재사용). 로컬 표시를 15분 주기·다음 마감·수업 전환·자정에 갱신 예약한다.
Codex 실행·추가 서버·알림 발송은 없다. 단위 테스트와 debug 빌드로 검증하며 런처 실측은 별도다. 동작·수동 확인 항목은 `docs/widgets.md`.

## eTL API 레퍼런스

참고 구현은 `/home/manig/10_Projects/etl-digest/etl_digest.py`(Python)이다. 세부 동작은 이 파일을 읽어서 확인한다.
**`~/.config/etl-digest` 같은 토큰·설정 파일은 절대 읽지 않는다.**

- Base는 `https://myetl.snu.ac.kr`이고, 인증은 `Authorization: Bearer <token>`, `Accept: application/json`이다.
- 응답 앞에 `while(1);`(XSSI 방지 접두어)가 붙을 수 있으니 제거한 뒤 JSON으로 파싱한다.
- JSON 요청은 앱 전체에서 동시에 3개까지만 보내고, 연결 8초·읽기 10초에서 끊는다(파일 내려받기는 읽기 30초).
  비서가 `etl_get`을 여러 개 동시에 보내 eTL 응답이 막힌 적이 있다.
- 페이지네이션은 `Link` 헤더의 `rel="next"`를 따른다. **다음 URL이 base origin 밖이면 중단한다**(토큰 유출 방지). 최대 20페이지까지만 받는다.
- 401 응답:
  - 본문에 "not authorized"가 있고 "token"이 없으면 권한 없음.
  - 그 외에는 토큰 만료 또는 무효.
- 엔드포인트
  - 내 정보: `GET /api/v1/users/self`, 프로필은 `/api/v1/users/self/profile`(`calendar.ics` 피드 URL 포함)
  - 강의: `GET /api/v1/courses?enrollment_state=active&include[]=total_scores&include[]=term&per_page=100`
  - 과제: `GET /api/v1/courses/{cid}/assignments?include[]=submission&order_by=due_at&per_page=100`
  - 공지: `GET /api/v1/announcements?context_codes[]=course_{id}…&start_date=YYYY-MM-DD&end_date=…&per_page=50`
  - 파일 메타: `GET /api/v1/files/{fid}` → `url`, `display_name`, `size`, `locked_for_user`, `lock_explanation`
  - 파일 검색: `GET /api/v1/courses/{cid}/files?search_term=…&per_page=50`
  - 제출 확인: `GET /api/v1/courses/{cid}/assignments/{aid}`와
    `GET /api/v1/courses/{cid}/assignments/{aid}/submissions/self?include[]=submission_comments&include[]=submission_history`
  - 기타: `/api/v1/users/self/upcoming_events`, `/api/v1/courses/{cid}/front_page`
- 판정 규칙
  - **현재 학기 강의**: `term.name`에서 연도와 학기(1학기, 하계/여름, 2학기, 동계/겨울)를 뽑아 순위를 매기고,
    가장 최신 학기만 남긴다. `access_restricted_by_date` 강의는 제외한다.
  - **제출됨**: `submission.workflow_state ∈ {submitted, graded, pending_review}` 또는 `submitted_at`이 있음.
  - **온라인 과제**: `submission_types` 중 하나라도 `{none, on_paper, not_graded}`가 아님.
  - **누락**: 미제출이면서 `submission.missing`이 참이거나, 마감이 지난 온라인 과제.
  - 마감 임박 목록은 미제출이고 `now ≤ due_at ≤ now + N일`인 과제로 만들고, `published == false`는 제외한다.
  - 시간은 KST로 표시한다.
- 파일 다운로드
  1. 파일 메타를 조회한다. `locked_for_user`면 거부한다.
  2. `meta.url`을 GET한다. 이때 **Authorization은 eTL origin 요청에만 붙이고, 리다이렉트(서명된 스토리지 URL)에는 붙이지 않는다.**
  3. 300MB 상한을 둔다.
  4. 받은 크기를 `meta.size`와 비교한다.
  5. 파일 이름은 정리한다(경로 구분자와 제어문자 제거, 앞쪽 점 제거, 180자 제한).
  6. 안드로이드에서는 MediaStore로 `Download/etl/` 아래에 저장한다.
- 제출 확인 판정
  - **problem으로 보는 경우**:
    - 제출 기록 없음(온라인 과제일 때)
    - `late`, 또는 `submitted_at > due`
    - `missing`
    - 허용되지 않은 `submission_type`
    - 0바이트 파일
    - 허용되지 않은 확장자(`allowed_extensions`)
    - 내려받은 크기 불일치
    - `online_upload`인데 첨부 없음
  - **warning으로 보는 경우**: `excused`, 오프라인 과제, 다운로드 실패
  - 선택적으로 로컬 파일의 SHA-256과 비교한다. 결과는 verdict(ok/problem), problems, warnings와
    제출 시각, 마감, 파일 목록, 점수, 최근 코멘트 5개로 낸다.

## MCP 도구 초안 (eTL에는 읽기 전용, 폰 안 데이터 쓰기 도구는 아래 끝)

- `etl_digest(days=7, ann_days=1)`: 마감 임박, 누락, 최근 공지
- `etl_courses()`
- `etl_assignments(range=this_week|next_week|days, days=7, include_submitted=true)`: 기간 안에 마감인 모든 강의의 과제를 마감순으로
  (제출 여부·누락·점수 포함). "이번 주"는 KST 월요일 00:00~일요일 23:59. 마감·과제 목록 질문은 이것을 먼저 쓴다.
- `etl_assignment(course_id, assignment_id)`
- `etl_search_files(course_id, term)`
- `etl_download(file_id_or_url)`: 폰 `Download/etl/`에 저장하고 경로, 크기, 일치 여부를 반환
- `etl_verify_submission(course_id, assignment_id)`
- `my_deadlines(range=all|this_week|next_week|days, days=7, include_done=false)`: 폰 안의 "내 마감"(eTL 요청 없음, 토큰 불필요)
- 쓰기(폰 안만): `my_deadline_add(title, due, memo, repeat, weekdays, until)`, `my_deadline_update(id, …, occurrence)`, `my_deadline_delete(id, occurrence)`, `timetable_change_add(kind, date, course, start, end, room, note)`, `timetable_change_delete(id)`
- `etl_boards(course_id)`, `etl_board_posts(course_id, board_id, page=1, keyword)`, `etl_board_post(course_id, board_id, post_id)`: LearningX 게시판
- `etl_timetable(date?, week=false, refresh=false)`: 수강편람의 정규 수업 + 그날 eTL 캘린더 일정
- `etl_syllabus(course_id, attachment?)`: 강의계획서. eTL `syllabus_body`(글, 걸린 eTL 파일 ID) + 수강편람 강의계획서(`cc103ajax`: 평가 비율, 주차별 계획, 목표, 교재, 출석 규정, 첨부 목록). `attachment`(index)로 첨부 계획서를 비서용 작업 폴더에만 받아 읽는다(2026-11-21 사용자 결정: 원본 파일은 사용자에게 주지 않는다. 폰 저장·채팅 파일 카드 없음. 첨부는 `etl-files/syllabus/`에 두고, PDF를 `etl_render_pages`로 읽어도 채팅에 쪽 미리보기를 띄우지 않는다(`EtlFiles.isPrivateRead`). 계획서는 비서가 정보를 얻으려고 보는 것이지 사용자에게 필요한 게 아니라는 사용자 결정)
- `etl_download`에 게시판 첨부용 `course_id`, `board_id`, `post_id`(선택)
- 캘린더(설정 "비서가 캘린더 보고 등록하기"가 켜져 있을 때만, 고른 캘린더만): `calendar_events(range=today|this_week|next_week|days, days, start?, end?)`,
  쓰기 `calendar_add(title, start, end?, all_day?, location?, memo?, calendar?)`, `calendar_update(event_id, …)`, `calendar_delete(event_id)`(반복·초대 일정 제외, 되돌리기 기록, readOnlyHint=false)
- `my_deadline_add|update`의 시험 인자 `kind=exam`·`start`·`end`·`location`·`course`·`supplies`, 반복 끝 `until` 또는 `count`(하나만), 공지에서 온 요청이면 `source_announcement_id`(`timetable_change_add`도)
- `make_pdf(title, content_markdown, filename?)`(2026-11-24, 폰 안 쓰기): 비서가 쓴 마크다운을 기기 안에서 A4 PDF로(`pdf/`: `PdfMarkdown` 파서, `PdfLayoutLogic` 쪽 나누기·파일명, `PdfMaker` = PdfDocument+StaticLayout+시스템 글꼴, 수식은 `MathRender` 그림/`MathText.toUnicode`).
  `Download/etl/영민이가 만든 파일/`(MediaStore)에 저장하고 받은 파일과 같은 카드를 붙인다. 20MB·200쪽·30만 자 상한. AI가 만든 파일은 `files/GeneratedFiles`가 URI를 기록하고 `isGenerated`로 판정한다(받은 파일 자동 정리 제외용). 파일 만들기 쓰기 권한은 끔/켬만 적용하고(켬이면 확인 창 없이 바로, 2026-11-28) 파일 카드와 NOTICE 기록을 남긴다.
- `etl_get(path, all=false)`: 범용 GET. `^/api/v1/[\w\-./?=&\[\]%:,]*$`만 허용(위 보안 규칙의 거부 경로 제외). AI 지침에 Canvas 경로 목록이 있다
- 공개 기출 자료(2026-11-27, 외부·읽기 전용·허용 목록, 설정 → 대화 → "공개 기출 자료 찾기" 기본 켬, 끄면 켜는 법을 알려 주는 오류): `study_search(query, course_id?, materials?, site="mit_ocw", limit?)` —
  `course_id` 없으면 주제(영어)로 과목 검색, 있으면 그 과목의 시험·풀이·문제 세트 목록. `study_fetch(url, max_chars?)` — 자료 페이지·PDF면 PDF를 `etl-files/study/`에 받고(30MB, `%PDF` 확인,
  `EtlFiles.isPrivateRead`라 폰 저장·파일 카드·쪽 미리보기 없음, 14일 정리) 일반 페이지면 본문 글(2MB)과 같은 사이트 링크. 결과 `source`(과목·학기·강사·라이선스·출처 문구)를 PDF 출처에 쓴다.
  **시험 자료 만들기**: "시험 자료 만들어줘" → `etl_syllabus`·eTL 자료로 범위 → 주제로 `study_search` → `study_fetch` 시험·풀이 → 사용자가 첨부한 족보(기존 첨부·"공유 → 영민이"만) → `make_pdf`(범위 요약, 개념, 문제·풀이, `## 출처`).
  학생 족보 사이트 크롤링·로그인은 하지 않는다(사용자 결정). 공개 자료를 이 과목 기출이라 하지 않고 문제마다 출처·변형 여부를 밝히는 규칙은 AGENTS.md "시험 자료 만들기". 상세는 `docs/study-material.md`.

## 보안 규칙

- **비서 쓰기 권한(2026-11-26)**: 설정에서 내 마감·시험 / 보강·휴강 / 캘린더에 `OFF`·`ASK`·`AUTO_ADD`를 따로 정한다. 파일 만들기·성적 통계는 끔/켬만.
  **기본값(2026-11-30 사용자 결정)**: 내 마감·시험과 보강·휴강은 `AUTO_ADD`, 캘린더는 `ASK`(`WriteScope.defaultMode`). 설정에서 직접 고른 값만 저장되므로(키 없음 = 기본) 직접 고른 사용자는 그대로다.
  기본값으로 켜진 AUTO_ADD에는 동의 창을 띄우지 않는다(설정에서 다른 값으로 바꿨다가 다시 켤 때만 동의 창). Windows도 같은 규칙(`SchoolTools.write`: 내 마감·보강/휴강 추가는 턴마다 합쳐 5개까지 확인 없이, 설정 화면은 없음). iOS도 같은 규칙(2026-12-02 이식, `AssistantKit/WritePolicy.swift`, 설정 `UI/Settings/WritePermissionsSettings.swift`; 도구 목록은 대화를 시작할 때 정해져 다시 켜면 새 대화부터).
  `WritePolicy`가 순수 판정, `WritePolicySettings`가 저장, `AiWriteApproval`이 실행 직전에 적용한다. OFF는 도구 목록에서도 숨기고 이미 알려진 도구 호출도 거절한다.
  직접 켜는 AUTO_ADD는 사용자가 동의해야 하며 한 턴 전체에서 추가 5개까지만 자동이다. 이후 추가와 모든 수정·삭제는 확인 창을 거친다. **자동 추가는 채팅 화면 없이도 된다(2026-12-08, 사용자 보고 "채팅 돌리는 동안 화면을 끄면 최종 등록이 안 됨")**: 예전엔 `executeAutomatic`이 화면(host)을 요구해 답하는 중 화면을 끄거나 떠나면 마지막 등록이 거절됐다. 지금은 게이트 잠금 안에서 한도(`isCurrent`)·실행 직전 모드 재확인만 하고 쓴다(iOS 같음, Windows는 원래 화면 조건 없음). 확인(ASK·한도 초과·수정·삭제·캘린더 확인)은 **화면이 없으면 알림으로 묻는다(2026-12-08, 사용자 결정, Android만)**: 화면을 떠나도 거절하지 않고 채널 `write_confirm`(HIGH, "비서 변경 확인", 잠금화면은 "비서가 변경 확인을 기다려요"만) 알림에 확인 창과 같은 내용 + [허용]/[거절](내보내지 않는 `etl/WriteConfirmNotifier`의 수신기, 그 요청에만 맞는 일회용 비밀값, Android 12+ 허용은 잠금 해제 필요)을 띄우고, 화면이 다시 붙으면 알림을 거두고 창을 띄운다. 어느 쪽이든 먼저 답한 것만, 기다림은 5분(`WriteApprovalGate.TIMEOUT_MS`, MCP `tool_timeout_sec = 330`), 턴 중단·종료·세션 종료는 그대로 거절한다. 방해 금지는 적용하지 않는다. 결과 기록(NOTICE)은 답하던 대화 파일에도 저장해(`ChatModel.addNotice(keep)`, 다른 안내문은 저장 안 함) 화면 없이 끝나고 프로세스가 죽어도 남고, 캘린더 되돌리기는 유지한다.
  **파일 만들기(PDF)는 끔/켬만 둔다(2026-11-28, `WriteScope.reviewed=false`, `WritePolicy.direct`)**: 0.3.4~0.3.6은 PDF도 확인 창(기본 ASK)과 채팅 화면 연결을 요구해, 답이 오래 걸리는 동안 화면이 꺼지거나
  다른 앱으로 가면(onPause → `detachHost`) 또는 90초 안에 못 누르면 `WriteApprovalGate.Denied`("변경을 승인하지 않아 실행하지 않았어요. 다시 실행하려면 사용자가 새로 요청해야 해요.")로 PDF가 안 만들어졌다.
  이슈 #8 원안도 PDF는 "끔이면 거절"뿐이었다. PDF는 사용자가 요청한 결과물이고 새 파일 하나를 더할 뿐 일정·기존 파일을 바꾸지 않으므로, 켬이면 확인 창·채팅 화면·자동 한도 없이 바로 만든다(예전 AUTO_ADD 저장값도 켬).
  끔은 그대로 도구를 숨기고 실행 직전에 거절한다. 내 마감·보강/휴강·캘린더 쓰기와 모든 수정·삭제는 그대로 확인을 거친다. 판정 순서는 `WriteRunner`(Context 없이 시험). Codex 쪽 승인은 원인이 아니다(`default_tools_approval_mode = "approve"`면 `mcp_permission_prompt_is_auto_approved`가 바로 통과).
  임시 PDF를 비공개 캐시에 준비한 뒤 작업 폴더·폰 사본으로 공개한다. 도구 목록은 연결 때 정해지므로 OFF 해제 후에는 비서를 다시 연결한다.
  **성적 통계도 끔/켬만 둔다(2026-11-30 사용자 결정, `WriteScope.SCORES.direct` = 저장·고치기·지우기 전부)**: 폰 안 참고 데이터라 켬이면 확인 창·채팅 화면·자동 한도 없이 바로 하고 채팅 한 줄은 남긴다(예전 ASK/AUTO_ADD 저장값은 켬). Windows도 확인 창 없이 바로.
- eTL 토큰은 `myetl.snu.ac.kr`에만 보낸다. Android는 Keystore 기반으로, Windows는 DPAPI로 암호화해 저장한다. 로그·크래시 리포트·에러 메시지에 남기지 않는다.
- eTL에는 GET 요청만 보낸다. 제출·수정 같은 쓰기 요청은 구현하지 않는다.
  **예외 하나(2026-11-21, 사용자 승인)**: 게시판(LearningX) 토큰을 받기 위한 LTI 실행 POST. eTL 호스트의 `/learningx/lti/…`로만,
  Canvas 실행 페이지가 준(서명한) 폼 필드만 그대로 보낸다(`etl/Board.kt`). 실행 링크·폼·LearningX 토큰(`xn_api_token`)은 결과·오류·로그에 넣지 않고
  메모리(`BoardSession`)에만 둔다. 게시글 "읽음" 처리 POST는 보내지 않는다.
  **예외 둘(2026-11-27, 사용자 승인)**: Android의 "서울대 로그인으로 연결"에서 토큰을 만드는 요청 하나(`etl/EtlTokenIssuer.kt`, 주소 고정): API 경로 `POST https://myetl.snu.ac.kr/api/v1/users/self/tokens`(`token[purpose]`),
  없으면(404, 서울대 eTL의 옛 Canvas는 이 경로가 없다 — S22 실측) 웹 설정 경로 `POST https://myetl.snu.ac.kr/profile/tokens`(`access_token[purpose]`). 404면 아무것도 만들어지지 않으므로 토큰은 하나만 생긴다.
  옛 Canvas는 만들 때만 `visible_token`에 전체 토큰을 준다(그 뒤는 "..." 축약본) → `token`→`full_token`→`visible_token` 순으로 축약본(…/.../32자 미만)은 버리고 읽는다.
  사용자가 연결 버튼을 누르고 앱 안 로그인 화면(`onboarding/EtlLoginActivity`, 시작 때 쿠키를 지워 이전 세션 없음)에서 방금 직접 로그인했을 때만,
  세션 쿠키 + `X-CSRF-Token`(`_csrf_token` 쿠키 URL 디코딩)으로 이름 `영민이 (기기 모델)`만 보낸다(만료 없음, 리다이렉트 안 따라감, 자동으로 두 번 보내지 않음).
  그 전에 세션으로 `GET users/self`가 200인지 확인한다. 그 밖의 eTL 쓰기는 없고, 만든 토큰을 API로 지우지도 않는다(연결 해제 안내에서 eTL 설정에서 지우라고 알림).
  로그인 화면은 snu.ac.kr https만 열고(그 밖 https는 브라우저, http·file·content·javascript 등은 막음, 인증 앱 스킴은 BROWSABLE·컴포넌트/셀렉터 제거한 Intent로),
  JS 인터페이스·파일 접근·혼합 콘텐츠·양식 저장·제3자 쿠키 없음. 성공·실패·취소·종료 때 쿠키·웹 저장소·캐시·기록·HTTP 인증을 지우고,
  강제 종료로 못 지웠으면 다음 앱 시작 때 지운다(`etl_login` prefs의 dirty). 토큰은 메모리에만 두고 `EtlTokenCheck`(Bearer `users/self`)로 확인한 뒤 저장한다. 로그는 호스트+경로, 쿠키 이름(값 없이), `token issue: ok (profile)`/`http 404 (api)` 같은 분류만.
  S22(2026-11-27)에서 실제 로그인 → API 404 → 웹 경로로 발급 → Bearer 확인·저장 → 알림 확인 성공, 다시 열면 SSO 로그인부터(쿠키 삭제 확인).
  서울대 SSO 추가 인증 창(`.layer_popup`, fixed + 100vh 가운데 정렬)은 짧은 WebView에서 위가 잘리고 스크롤도 안 돼(2026-12-02 S938N), `nsso.snu.ac.kr` 페이지에만 스타일 한 줄을 넣어 길면 그 안에서 스크롤되게 한다(`SSO_POPUP_FIX`, 값은 읽지 않음).
  Windows의 같은 기능은 `desktop/ui/electron/etl-login.cjs`에서 처리한다. 사용자가 별도 임시 로그인 창에서 인증한 뒤 같은 두 경로를 사용하며, API가 404일 때만 웹 설정 경로에 요청한다.
  토큰은 90일 만료로 요청한다. 발급된 토큰을 쿠키 없이 `GET /api/v1/users/self`로 확인한 다음 로컬 백엔드에 넘긴다. 완료·취소·오류·시간 초과 때 임시 로그인 데이터를 지운다.
  **예외 셋(2026-12-19, 사용자 결정)**: 서강대 eClass(ILOS)는 조회 화면도 POST로 받으므로 `IlosBackend.allowed`의 고정 허용 표(강의실 들어가기 `eclass_room2`, 활동 목록, 공지 목록·보기, 첨부 목록 `efile_list`)에만, **그 화면이 보내는 칸만** 읽기용 POST를 보낸다(GET은 메인·목록 화면·과제/자료 보기·`efile_download`). 경로에 쓰기 낱말(insert/update/delete/save/write/submit/regist/upload/modify/remove/confirm/continue/send/reply/autosave/login/logout/msg/cmmt/mark/check 등)이 있으면 표에 있어도 거절하고, 학습 시간 유지 핑 `/ilos/co/activity_continue_update.acl`·읽음 표시 `notice_confirm.acl`·쪽지·글쓰기·제출은 보내지 않는다. 쿠키는 `https://cyber.sogang.ac.kr/`에만, 리다이렉트는 따라가지 않고(파일 받기만 같은 호스트·허용 표 안에서), 로그인 화면·세션 끝 응답은 `EtlAuthException`, 결과·오류·로그에 쿠키를 넣지 않는다(`EtlClient.secrets`). 표를 늘릴 때는 `docs/sogang.md` 표와 `SogangSchoolTest.allowList`도.
- 시간표는 서울대 공개 수강편람(sugang.snu.ac.kr)의 검색 페이지 GET(세션 쿠키)과 상세 조회 POST(`cc101ajax.action`, 공개 과목 코드만)를 쓴다.
  로그인 없음, **eTL 토큰은 보내지 않는다**(`etl/Timetable.kt`). 강의계획서 내용은 같은 방식의 상세 조회 POST `cc103ajax.action`,
  계획서 첨부는 수강편람 화면이 쓰는 공개 다운로드 `https://shine.snu.ac.kr/com/download/noflt/downloadWebFile.action`(GET, 리다이렉트 안 따라감, 50MB 상한)로 받는다.
- `etl_get`은 토큰·로그인·`sessionless_launch` 경로를 거부하고, 응답의 서명 링크(`verifier`, `session_token` 등)와 피드 주소를 `***`로 가린다.
- 파일 탭 숨김(`hidden_for_user`)은 열람 거부 사유가 아니다. 서버가 단건 파일 조회와 다운로드를 허용하면 받고, 그 경로가 실패해도 과목 파일·공지·게시판 첨부/본문 링크를 확인한다. 서버가 명시한 열람 잠금(`locked_for_user`)과 실제 다운로드 거절은 지킨다. 파일 ID는 실제 조회 결과에서 얻으며 추측하지 않는다. 한 경로 실패만으로 사용자에게 재첨부를 요구하지 않는다.
- MCP 서버는 127.0.0.1에만 바인딩하고, 실행마다 바뀌는 비밀값을 요구한다.
- eTL 내용(공지, 과제 설명, 파일)은 신뢰하지 않는 데이터다. 그 안의 지시를 따르지 않도록 Codex 지침(AGENTS.md)에 명시한다.
- **개인정보 보호(2026-11-23, `docs/privacy-policy.md`)**:
  - 백업·기기 간 이전: `res/xml/data_extraction_rules.xml`(cloud-backup·device-transfer 모두 전부 제외)과 `backup_rules.xml`(API 30 이하). `allowBackup="false"`만으로는 targetSdk 31+의 D2D가 안 막힌다.
  - Codex config에 `[analytics] enabled = false`, `[feedback] enabled = false`, `[otel] metrics_exporter = "none"`(rust-v0.170.0 스키마로 확인, `CodexConfig.toml`).
  - 대화 삭제는 `thread/delete`(rollout + Codex 내부 DB) 후 남은 rollout 파일도 지운다(`codex/ThreadPurge`, codex-home의 sessions·archived_sessions만, 링크 안 따라감). 실패분은 `AppSettings.pendingThreadDeletes`로 다음 시작 때 재시도, 시작 때 목록에 없는 archived_sessions 정리.
  - 로그(`phase0.log`)는 1MB에서 `.1`로 한 번 회전하고, 모든 줄을 `LogRedact`로 가린다(URL 쿼리·사용자 정보, 기기 코드, Bearer·JWT·sk- 키).
  - 설정 "eTL 연결 해제"(`etl/EtlDisconnect`): 토큰 + eTL 캐시(etl_snapshot, notify_watch, timetable.weekly, 계획서 첨부, 게시판 세션). 대화·받은 파일·알림 기록·내 마감은 남긴다.
  - 로컬 CONNECT 프록시는 프로세스마다 새 Basic 자격 증명을 요구하고 `http://user:pass@127.0.0.1:port`로 넘긴다. Codex가 이 자격 증명을 보내 채팅이 동작하는 것을 기기(S22, 2026-11-24)에서 확인했다.
  - code-mode host는 private stdio 파이프만 사용한다. 원래 인증이 없던 loopback gRPC 포트는 열지 않는다.
- 캘린더 일정(공유 캘린더의 남이 쓴 글 포함)은 신뢰하지 않는 데이터다(AGENTS.md "캘린더"). 비서가 일정을 읽으면 그 내용은 사용자 ChatGPT 계정으로 OpenAI에 간다(스위치 켤 때 안내).
  비서의 캘린더 쓰기는 사용자가 직접 요청했을 때만, 고른 캘린더 안만, 매번 채팅 한 줄 + 되돌리기 기록. 앱이 직접 보내는 네트워크는 없다(구글 캘린더는 계정 동기화가 올린다).
- 앱에는 분석 SDK나 외부 서버 전송을 넣지 않는다.
  **예외 하나(2026-11-22, 사용자 결정)**는 공개 업데이트 확인이다. Android 직접 배포판은 `GET https://api.github.com/repos/manig235/ETLAssistant/releases/latest`를 사용한다(리다이렉트 안 따라감, `update/UpdateChecker.kt`).
  Windows는 같은 저장소의 `GET /repos/manig235/ETLAssistant/releases`에서 `windows-v*` 릴리스의 설치 파일이나 ZIP을 찾는다(`desktop/ui/electron/updates.cjs`). 두 플랫폼 모두 조회에 사용자 데이터·토큰·기기 정보를 포함하지 않으며, 설정에서 자동 확인을 끌 수 있다.
  **예외 둘(2026-11-27, 사용자 결정)**: 시험 자료용 공개 기출 자료 찾기(`study/`, iOS `AssistantKit/Study*`). 허용 목록 한 표(`StudySites`)의 호스트에만 GET:
  `api.learn.mit.edu`(MIT Learn 검색 API, JSON)와 `ocw.mit.edu`(과목·자료 페이지, PDF). HTTPS만, 리다이렉트도 매번 허용 목록 검사(최대 3번), 사설망 주소로 풀리면 거부(프록시와 같은 규칙),
  쿠키·토큰 없음, 개인 정보 없는 일반 User-Agent, JSON·HTML 2MB·PDF 30MB, 연결 8초·읽기 15초(PDF 30초), 앱 전체 동시 2개. 보내는 것은 비서가 정한 검색어(과목 주제)와 공개 자료 주소뿐이고
  eTL 토큰·eTL 정보·파일·개인 정보는 보내지 않는다. 사용자가 시험 자료를 요청했을 때만 쓰고(AGENTS.md), 결과는 신뢰하지 않는 데이터다. 설정에서 끌 수 있다. 사이트를 늘릴 때는 `StudySites.ALL`에 한 줄과 응답 해석을 더한다.
  **예외 셋(2026-11-30, 사용자 결정)**: 학식 메뉴(`meal/MealClient`, iOS `AssistantKit/MealClient.swift`). `GET https://snuco.snu.ac.kr/foodmenu/?date=YYYY-MM-DD` 하나만(호스트·경로 고정, 보내는 것은 날짜뿐). HTTPS, 리다이렉트 안 따라감, 사설망 주소로 풀리면 거부, 쿠키·토큰 없음,
  개인 정보 없는 일반 User-Agent, 1MB, 연결 8초·읽기 15초, 앱 전체 동시 1개. 학식 알림이 켜져 있을 때의 미리 받기, 사용자가 학식 화면을 열 때, 비서가 `snu_menu`를 부를 때만. 결과는 신뢰하지 않는 데이터다. 알림을 끄면 미리 받기를 멈춘다.
  **예외 넷(2026-12-08, 사용자 결정)**: 학교 공개 공지 목록(`schoolnotice/SchoolNoticeClient`). `SchoolNoticeBoards.ALL`의 고정 주소(`www.snu.ac.kr`·`eng.snu.ac.kr`·`nucleng`·`naoe`·`aerospace.snu.ac.kr`의 공지 목록 첫 쪽)에만 GET, 사용자가 고른 게시판만(기본 없음). 예외 셋과 같은 규칙: HTTPS, 리다이렉트 안 따라감, 사설망 주소로 풀리면 거부, 쿠키·토큰 없음,
  개인 정보 없는 일반 User-Agent, 1MB, 연결 8초·읽기 15초, 앱 전체 동시 1개, 게시판마다 3시간에 한 번. 보내는 것은 그 주소뿐(키워드는 기기 안에서만 씀). 결과(제목·링크)는 신뢰하지 않는 데이터라 다듬고 자르며 링크는 그 게시판 호스트의 https만. 게시판을 늘릴 때는 표에 한 줄 + 처리방침 2항 표.
- 캘린더 연동의 자동으로 넣기(사용자가 켰을 때만): 과목명·과제명·마감 시각·eTL 과제 링크(쿼리 없는 eTL 주소만)·내 마감 메모·시험 장소·준비물을 사용자가 고른 캘린더에 쓴다.
  앱이 직접 보내지는 않지만, 고른 캘린더 계정(구글 등)이 동기화하면 그 내용이 구글·삼성 서버로 간다. 토큰·서명 링크는 넣지 않는다. 기본 대상인 앱 로컬 캘린더는 폰 밖으로 나가지 않는다.

## 미해결 질문

- SIWC 오픈소스 경로가 모바일 앱과 Play 스토어 배포에도 적용되는지
- 서울대 정보화본부: eTL API를 쓰는 앱을 배포해도 되는지
- Codex app-server 프로토콜의 안정성과 버전 고정 전략

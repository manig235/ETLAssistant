# 검증 규칙과 명령

## PR 상태 정하기
PR은 항상 draft로 만든다. 아래 조건이 모두 채워져 `ymm.py state set … --status pr-ready --field results=…`가 성공해야 `gh pr ready`로 바꾼다(도구가 `verification`의 모든 칸을 검사한다: `qa`는 `pass` 또는 `n/a`, 그 밖은 `pass`만).

| 플랫폼 | 단위 시험 | QA | 일반 PR(ready) 조건 |
|---|---|---|---|
| Windows | 로컬(아래 "Windows", `unit`) | `emulator-ux-qa` Windows 실행기 | 둘 다 통과, 또는 시험 통과 + `qa-n/a` |
| Android | PR의 Android CI(로컬에서도 돌릴 수 있으면 돌림) | 로컬 에뮬레이터 `ym-api36` | CI 통과 + (`qa-passed` 또는 `qa-n/a`) |
| iOS | PR의 iOS CI | 할 수 없음(Windows PC) | CI 통과 + `qa-n/a`. 화면이 바뀌면 항상 draft |
| shared | Android와 Windows 둘 다 | 바뀐 화면이 있는 플랫폼 각각 | 둘 다 위 조건 |
| repo(CI·스크립트) | PR CI | `qa-n/a` | CI 통과 |
| 문서 | 코드와 대조 | `qa-n/a` | 대조 근거가 PR에 있음 |

- **qa-n/a**: 사용자가 보는 화면·문구·알림·흐름이 그대로인 수정(`ui_changed=false`). PR 본문에 "왜 화면 흐름이 안 바뀌는지" 한 줄.
- **qa-passed**: 이슈의 재현 시나리오를 실제 앱에서 따라가 기대 동작을 봤을 때만.
- **qa-partial**(결과 값 `partial`): 일부만 실제 앱에서 봤음(예: 대기 메모리와 저장 파일은 확인, 알림 탭 화면은 못 봄). `--field qa_note="본 것 / 못 본 것"`. ready 불가, draft.
- **qa-skipped**: 실제 앱에서 그 흐름을 볼 수 없었음(예: Windows에서 실제 eTL·ChatGPT 데이터가 필요한 흐름). fixture·가짜 서버 시험까지가 근거면 그렇게 적고 draft.
- 하나라도 못 한 검증이 있으면 draft. 본문 "확인 못 한 것"에 그대로 적는다. 실행을 끝낼 때 그 이슈는 `handed-off`로 끝낸다.
- 이슈의 완료 기준(본문 "완료 기준")을 못 채웠으면 검증이 모두 통과해도 PR 본문은 `Refs #N`이다. ready 여부는 검증 칸으로만 정한다.

## Windows (`desktop/`)
처음 한 번 환경 준비:
- JDK 17 툴체인이 필요하다(21만 있으면 실패). 설치된 JDK 17 경로를 `-Porg.gradle.java.installations.paths=<JDK17 경로>`로 넘긴다. 없으면 사용자에게 설치를 묻는다.
- `npm --prefix desktop/ui ci` 뒤 `desktop/ui/node_modules/electron/dist`가 비어 있으면 `node desktop/ui/node_modules/electron/install.js`.
- `npx --prefix desktop/ui playwright install chromium`(처음 한 번).

시험(CI와 같은 순서):
```bash
npm --prefix desktop/ui run build
npm --prefix desktop/ui test
python -m unittest discover -s desktop/scripts -p test_publish_windows_download.py
./gradlew -p desktop --no-daemon test
```
공용 코드(`app/src/main/java`)를 바꿨으면 Android 시험도 돌린다.

### Windows QA 준비
worktree의 코드로 앱을 띄우려면(시험 준비에 더해):
```bash
npm --prefix desktop/ui run build                     # desktop/ui/dist
./gradlew -p desktop --no-daemon stageWindows -Porg.gradle.java.installations.paths=<JDK17 경로>   # desktop/build/windows-stage/lib
```
런타임 폴더는 `jre`(JDK 17)와 `lib`(위 jar)를 담은 폴더이고, 앱은 `YOUNGMIN_DESKTOP_HOME`(런타임)·`YOUNGMIN_DATA_HOME`(데이터)을 읽는다. 아래 두 실행기가 이것을 맞춰 준다.

- 화면 흐름 확인: `emulator-ux-qa` 스킬의 Windows 실행기(`scripts/launch-etlassistant-windows.ps1`, Development 모드에 `-RuntimeHome`).
- 시간이 걸리는 확인(대기 메모리, 기록 정리·보관 기한): 이 스킬의 `scripts/windows-qa-run.ps1 -Worktree <wt> -Jdk <JDK17> -Out <임시 폴더> -Minutes <분> [-SeedDir <미리 넣을 파일 폴더>]`. `memory.csv`(1분마다 Electron 메인·JVM 전용 메모리)와 `data-after-1min`(1분 뒤 데이터 폴더의 JSON 기록만)를 남기고 끝나면 앱을 끈다. 한 번에 최대 30분 정도로 하고, 이슈가 요구하는 장시간 측정은 `unverified`에 남긴다. 미리 넣는 파일에 실제 토큰·개인 정보를 쓰지 않는다.

QA는 **임시 프로필**에서 실행한다. 사용자 데이터 폴더(`%LOCALAPPDATA%\YoungMini`)를 쓰지 않는다. 캡처는 앱 창만(전체 화면 캡처 금지). 자원 잠금 이름 `windows-desktop`.

## Android (`app/`)
- SDK는 `ANDROID_HOME`(이 PC: `%LOCALAPPDATA%\Android\Sdk`), AVD `ym-api36`(API 36, x86_64, WHPX).
- 처음 빌드 전 `bash scripts/fetch-codex.sh`(Codex 바이너리, sha256 검증). 옛 바이너리가 있으면 SHA 불일치로 빌드가 멈추므로 다시 받는다.
- 시험: `./gradlew --no-daemon testDirectDebugUnitTest testPlayDebugUnitTest`(CI는 lint와 assemble도 돈다).
- QA:
  ```bash
  "$ANDROID_HOME/emulator/emulator" -avd ym-api36 -no-snapshot-save &
  adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 5; done
  ./gradlew --no-daemon installDirectDebug
  ```
  첫 실행 안내에서 **가상 eTL로 테스트하기 → ChatGPT 없이 체험하기**로 실제 계정 없이 흐름을 본다. 화면만 따로 볼 때는 `debug.HomePreviewActivity`, `debug.WelcomePreviewActivity`(CLAUDE.md). 자원 잠금 이름 `android-emulator`. 끝나면 `adb emu kill`.
- 기기 차이(삼성 절전·앱 얼림 등)는 에뮬레이터로 확인되지 않는다. `unverified`에 남긴다.

## iOS (`ios/`)
이 PC에서 빌드·실행할 수 없다. PR의 iOS CI만 근거다.

## CI 특이점
- `gh pr checks <번호> --watch --interval 30`, 30분 상한.
- **Windows CI는 PR끼리 직렬이다.** job `concurrency.group: youngmin-windows-release`(대기 자리 1개)라 여러 PR을 동시에 올리면 대기 중이던 실행이 `cancelled`·`startup_failure`가 된다. Windows PR은 하나씩 기다리고, 취소된 실행은 대기열이 빈 뒤 `gh run rerun <run id>`.
- **Android CI의 Maven Central 429** 등 네트워크 오류는 코드 문제가 아니다. `gh run rerun <run id> --failed`로 실패한 job만 다시 돌린다.
- 같은 실패가 두 번 나면 코드 문제로 보고 전문 에이전트에게 되돌린다.

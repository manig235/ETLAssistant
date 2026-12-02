# 기기 선택과 실행

기기명을 많이 나열하는 것보다 화면 크기, 운영체제 제약과 입력 방식이 달라지는 조합을 고른다. 최소 지원 OS와 현재 테스트 가능한 최신 OS를 먼저 확인하고, 중간 버전은 해당 기능의 동작을 가르는 변경이 있을 때 추가한다. 저장소의 지원 정보와 실제 SDK 인벤토리를 기준으로 삼는다.

| 플랫폼 | 우선 확인할 조합 |
| --- | --- |
| Android | 작은 휴대폰, 일반 휴대폰, 큰 휴대폰, 태블릿. 지원할 경우 폴더블의 접힘과 펼침, 가로와 세로. 최소 지원 API와 최근 API. GMS가 필요한 흐름은 Google APIs 또는 Play 이미지 선택 |
| iOS와 iPadOS | 작은 iPhone, 일반 iPhone, 큰 iPhone, iPad. 지원할 경우 iPad 분할 화면, 가로와 세로, 글자 크기 확대. 최소 지원 런타임과 최근 설치 런타임 |
| Windows | 일반 창, 좁고 낮은 창, 최대화와 복원. 확대 배율과 키보드 탐색. 트레이 앱은 창 닫기와 완전 종료, 재시작 복원 |
| Linux 데스크톱 | Electron 개발 빌드. 실제 데스크톱 세션의 창 크기와 키보드 탐색, 필요 시 Xvfb에서 첫 실행과 상태 복원 |
| macOS 데스크톱 | Electron 개발 빌드. Mac의 키보드와 창 전환, 작은 창에서 확인. 호스트 아키텍처(Apple Silicon 또는 Intel)를 기록 |
| 웹 | Playwright가 설치한 Chromium, Firefox, WebKit 중 앱의 지원 범위. 작은 화면, 터치 프로필, 태블릿, 데스크톱. 브라우저 기기 프로필은 네이티브 앱과 실기기 결과에 포함하지 않는다 |

## Android

- `emulator -list-avds`로 등록 기기를 확인한다. `adb devices -l`로 실행 중인 인스턴스와 시리얼을 확인한다. 명령이 경로에 없다면 Android SDK의 `emulator`와 `platform-tools` 아래에서 바이너리를 찾는다.
- 이미 켜진 대상은 재사용할 수 있다. 필요하면 선택한 프로필을 `emulator -avd AVD_NAME`으로 실행하고, 새 인스턴스의 `emulator-NNNN` 시리얼을 확인한다. 하드웨어가 허용하는 이미지와 호스트 아키텍처에 맞는 프로필을 고른다. 새 프로필이 필요하면 Device Manager 또는 avdmanager list device로 기기 정의를 확인한다. 앱이 해당 플랫폼을 지원하면 Wear OS와 Android TV 프로필도 선택할 수 있다.
- `adb -s SERIAL shell getprop sys.boot_completed`가 `1`이 될 때까지 제한 시간을 두고 확인한다. 테스트 APK를 `adb -s SERIAL install -r APK_PATH`로 설치하고 프로젝트의 테스트 명령이나 `adb -s SERIAL shell am start -n PACKAGE/ACTIVITY`로 연다.
- ETLAssistant의 디버그 APK는 `./gradlew :app:assembleDirectDebug` 또는 `./gradlew :app:assemblePlayDebug`로 준비한다. Windows에서는 `.\gradlew.bat`을 사용한다. [앱 Gradle 설정](../../../../app/build.gradle.kts)의 최소 API와 ABI를 확인한다. 현재 APK는 `arm64-v8a`만 포함하므로 AVD가 이 ABI를 지원하는지 `adb -s SERIAL shell getprop ro.product.cpu.abilist`로 확인한다.
- Android Emulator 창이나 UI Automator로 조작한다. 스크린샷만 필요하면 `adb -s SERIAL shell screencap -p /sdcard/qa-screen.png` 후 `adb -s SERIAL pull /sdcard/qa-screen.png QA_ARTIFACT_DIR`로 수집한다. 로컬에서 뜬 화면만으로 실제 카메라·센서·제조사 UI의 동작을 단정하지 않는다.
- 본인 작업이 띄운 인스턴스만 필요 시 `adb -s SERIAL emu kill`로 종료한다. 이미 실행 중이던 인스턴스의 종료나 데이터 초기화는 별도 요청에 따른다.

## iOS와 iPadOS

- macOS와 Xcode가 있는 호스트에서 `xcrun simctl list devices available --json`을 확인한다. UDID를 선택하고 꺼져 있으면 `xcrun simctl boot UDID`로 켠 뒤 `xcrun simctl bootstatus UDID -b`로 준비 상태를 확인한다. `open -a Simulator`로 창을 표시할 수 있다.
- 설치된 런타임과 기기 유형은 `xcrun simctl list runtimes`와 `xcrun simctl list devicetypes`로 확인한다. 시뮬레이터용 `.app`을 `xcrun simctl install UDID APP_PATH`로 설치하고 `xcrun simctl launch UDID BUNDLE_ID`로 실행한다. 화면 조작은 시뮬레이터 창과 접근성 도구 또는 프로젝트 XCUITest를 사용한다. `xcrun simctl io UDID screenshot PATH`로 화면을 남긴다.
- ETLAssistant의 [시뮬레이터 스크립트](../../../../.github/scripts/ios-simulator.sh)는 기기를 선택해 테스트한 뒤 종료한다. 자동 선택 방식과 종료 범위를 확인하고, 팀원이 쓰는 기기와 구분된 테스트 시뮬레이터에서 실행한다.

## Windows ETLAssistant

- 배포 ZIP을 별도 폴더에 풀고 `YoungMini.exe`를 선택한다. 개발 빌드는 `desktop/ui/dist`가 빌드되어 있어야 하며, Electron 실행 파일과 앱 런타임 폴더를 준비한다. [Windows 빌드 안내](../../../../desktop/README.md)의 빌드 명령을 사용한다.
- 아래 스크립트 경로는 스킬 폴더를 기준으로 한다. PowerShell 7에서 배포본은 `./scripts/launch-etlassistant-windows.ps1 -PackagedExe PATH`로 실행한다. 개발 빌드는 `-ElectronExe PATH -AppDir PATH -RuntimeHome PATH`를 지정한다. 실행 결과의 `dataHome`을 테스트 세션 식별과 증거 보관에 사용한다.
- 상태 복원을 확인할 때는 앱의 설정이나 트레이에서 **재시작**을 선택한다. 실행 스크립트를 다시 호출하면 매번 새 임시 프로필이 만들어진다.
- 자동 시나리오는 `desktop/ui/tests/electron-smoke.cjs`, `updates-native.cjs`, `restart-native.cjs`의 현재 코드를 확인한다. 앱의 버튼 순서가 바뀌었으면 관찰한 흐름과 fixture의 단계가 일치하는지 확인한다. 기존 스크립트와 앱이 다르게 동작했다는 이유로 실제 앱의 UX 문제라고 단정하지 않는다.

## Linux와 macOS 데스크톱

Windows 배포 앱과 같은 Electron·JVM 소스를 호스트에서 개발 빌드로 띄운다. 창 크기, 온보딩, 설정, 로컬 대화 초안 복원을 확인할 수 있다. 로그인 영속성, Windows DPAPI, Windows 설치·업데이트, OS 알림과 트레이는 호스트별 검증 범위를 따로 기록한다. 로그인 없이 합성 데이터로 시작하고, 대화 실행을 검증해야 하는 경우에만 호스트 아키텍처에 맞는 테스트용 Codex 실행 파일을 `YOUNGMIN_CODEX`로 지정한다.

저장소 루트에서 호스트용 Node.js와 JDK 17을 준비한다. Linux는 설치한 JDK의 `JAVA_HOME`을 지정하고, macOS에서는 `export JAVA_HOME="$(/usr/libexec/java_home -v 17)"`로 찾을 수 있다.

```sh
npm --prefix desktop/ui ci
npm --prefix desktop/ui run build
./gradlew -p desktop stageWindows
bash .agents/skills/emulator-ux-qa/scripts/launch-etlassistant-unix.sh
```

- `stageWindows`는 이 경로에서 호스트 JVM이 실행할 JAR을 모으는 데 쓴다. 실행기가 세션마다 임시 데이터 폴더를 출력한다. 상태 보존은 앱의 **재시작**으로 검증한다.
- Linux에 데스크톱 세션이 없고 Xvfb가 설치돼 있다면 실행 명령 앞에 `xvfb-run -a`를 붙인다. 가상 디스플레이인지, X11·Wayland·WSLg 중 어느 환경에서 실행했는지 결과에 기록한다.
- macOS 네이티브 창은 로그인된 Mac 데스크톱 세션에서 확인한다. 같은 Mac에서 iPhone·iPad 앱을 확인할 때는 위의 iOS Simulator 절차를 사용한다.

## 브라우저

- 프로젝트 Playwright 설정과 실제 설치된 브라우저 채널을 확인한다. 내장 기기 목록에 있는 프로필과 필요한 화면 크기를 선택하고, 해당 엔진에서 화면과 입력 동작을 확인한다.
- 모바일 웹은 터치, 뷰포트, 기기 화면 배율, 화면 회전 여부를 기록한다. 브라우저별 차이를 보고할 때는 브라우저 엔진과 버전을 남긴다.

## 같은 시나리오를 여러 OS에서 비교하기

기기별 조작이 달라도 같은 사용자 목표와 완료 기준을 사용한다. 예를 들어 캐릭터를 표시하는 흐름이라면 전환 직전, 첫 표시, 안정된 화면을 비교한다. 화면 표시 방식이 다른 플랫폼은 먼저 해당 기능과 실제 진입점이 있는지 확인한다. 초기 프레임의 문제가 의심되면 정상 속도를 우선 기록하고, 부팅이나 렌더를 느리게 만든 재현은 그 조건을 함께 남긴다.

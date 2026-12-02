---
name: emulator-ux-qa
description: Run user-centered GUI QA for ETLAssistant on Windows, Linux and macOS desktop builds, Android Emulator, and iOS Simulator. Use to launch a test build, reproduce a UI issue, or compare the same user flow across devices with screenshots.
---

# 에뮬레이터 UX QA

실제 화면을 보며 사용자의 목표를 끝까지 수행하고, 관찰한 문제를 재현할 수 있게 기록한다.

1. 테스트할 빌드나 커밋, 사용자의 목표, 시작 상태를 확인한다. 대상 범위가 넓으면 [기기 선택 기준과 실행 방법](references/device-matrix.md)에서 앱이 지원하는 플랫폼과 현재 실행 가능한 기기를 고른다.
2. 설치된 테스트 도구와 대상 기기를 확인한 뒤 실행하거나 부팅한다. 전용 데이터 폴더나 테스트 계정으로 시작한다. 여러 기기가 연결된 명령에는 기기 시리얼 또는 UDID를 명시한다. 실기기나 기존 사용자 프로필은 그 대상을 지정해 요청받았을 때 사용한다.
3. 사용자가 보는 화면의 버튼, 키보드, 터치, 스크롤로 진행한다. 공통 스모크는 앱 실행, 온보딩 또는 첫 화면 진입, 앱을 다시 열었을 때 테스트 상태 복원을 확인한다. 사람의 판단이 필요한 부분은 접근성 트리와 실제 화면을 함께 본다. 자동화 API로 화면 조작을 생략한 단계는 결과에 표시한다.
4. 작은 화면과 일반 화면에서 주요 흐름을 확인하고, 앱 성격에 맞춰 화면 회전, 글자 확대, 키보드 탐색, 앱 재시작 등 필요한 변형을 추가한다. 같은 증상이 반복되는 기기는 결과를 묶고, 영향이 달라지는 경우 기기별로 기록한다.
5. 결과에는 빌드, 호스트, 기기 유형, OS/API, 화면 조건, 기대 동작과 관찰 동작을 남긴다. 실패는 최소 재현 단계와 스크린샷 경로를 붙인다. 계정·학번·개인 일정·토큰이 보이는 증거는 공개 파일이나 이슈에 첨부하지 않는다.

화면에 직접 접근할 수 있으면 접근성 이름을 우선해서 조작한다. Playwright Electron, UI Automator 또는 XCUITest로도 실제 창의 사용자 동작을 검증할 수 있다. 실행한 기기와 실행할 수 없었던 기기를 구분해 보고한다.

데스크톱 빌드는 [Windows 실행기](scripts/launch-etlassistant-windows.ps1) 또는 [Linux·macOS 개발 실행기](scripts/launch-etlassistant-unix.sh)로 임시 프로필에서 실행한다.

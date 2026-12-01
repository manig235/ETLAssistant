# iOS 보안 점검 (2026-11-30)

Android 점검 항목을 iOS로 옮겨 보고 iOS만의 부분(Keychain, App Group, 확장, URL 스킴, 내장 Codex)을 함께 봤다.
이 기록을 쓴 환경에는 Xcode·Swift·Rust가 없어 아무것도 컴파일하지 않았다. 고친 코드와 테스트는 Actions → **iOS**(`logic-tests`)로 확인한다.

## 고친 것

- **정규식 일치 범위로 앱이 꺼짐(높음)**: `KRegex.match`가 `Range(NSRange, in:)!`를 썼다. 이 변환은 글자(grapheme) 경계가 아니면 nil이라
  결합 문자 앞·Prepend 문자(U+0600) 뒤에서 끝나는 일치(공지의 `؀&amp;`, `1️⃣`)에서 프로세스가 끝났다. 엔티티 풀기(`htmlToText`)와
  모든 도구 결과의 서명 링크 가리기(`unsignText`)가 이 길에 있다. 스칼라 경계 범위(`KRegex.scalarRange`)로 바꿨다.
- **제곱 시간 정규식**: `<[^>]+>`류(HTML·docx·pptx·hwpx 태그)와 `[ \t]+\n`이 닫히지 않는 `<a<a<a…`·긴 공백에서 멈췄다.
  태그 안은 `[^<>]`, 공백은 줄 시작에서만, script/style 본문은 다음 여는 태그를 넘지 않게 했다.
- **docx·pptx 압축 해제 상한**: 부분 하나 8MB에 더해 전체 32MB·부분 1000개. hwpx 태그는 하나씩 처리(`forEachMatch`).
- **etl_get**: 쪽지 경로는 풀어서(`%35`, `/5/`, `/5.json`) 보고 기존 `auto_mark_as_read`를 모두 빼고 `false` 하나만 붙인다.
  토큰·로그인 거부 목록이 `tokens.json`, `login.json`도 막는다.
- **파일 이름**: `safeName`이 방향 제어·형식 문자를 지우고, 줄/문단 구분자·C1 제어문자는 `_`, 끝의 점·공백은 뗀다.
  받은 파일 형식은 정리한 이름의 확장자로 정하고 파일 카드는 정리한 이름을 보인다.
- **쓰기 확인 창**: 모델이 준 제목·장소·과목·보강 칸은 한 줄로 정리해 저장하고, 확인 창과 채팅 줄은 칸마다 한 줄로 보인다
  (가짜 "마감:"·"변경 후" 줄 방지). 캘린더 "변경 전"(공유 캘린더 글)도 같다.
- **첨부 목록**: 모델에게 보내는 `[사용자가 첨부함]` 목록의 경로에서 줄을 바꾸는 문자를 `_`로.
- **링크**: 링크 글이 주소와 다르고 eTL이 아니면 링크 뒤에 ` (호스트)`를 보인다. http/https만 링크가 되고 원격 그림은 불러오지 않는다(원래대로).
- **공개 자료·학식 주소 검사**: 100.64/10, 198.18/15, 192.0.0/24, 문서용 대역, Teredo를 막고 NAT64(64:ff9b::/96)·6to4·IPv4 호환 주소는 안의 IPv4로 판정.

회귀 테스트: `YoungminKit/Tests/*/SecurityHardeningTests.swift`.

## 확인했고 문제가 없던 것

- eTL 토큰은 `https://myetl.snu.ac.kr` 정확한 origin에만, 모든 URLSession이 리다이렉트를 따라가지 않거나(JSON·게시판·수강편람·공개 자료·학식·OpenAI)
  교차 origin이면 Authorization·Cookie를 뺀다(파일 받기). 쿠키 저장소·캐시 없음, 다음 쪽 링크는 정확한 origin 비교, 받기 크기는 받는 중에 끊는다.
- 도구 결과는 모두 `EtlLogic.modelText`(토큰·서명 매개변수·피드 주소·비밀 키 이름)를 거친다.
- 쓰기 도구 8개(내 마감 추가·수정·삭제, 보강·휴강 추가·삭제, 캘린더 추가·수정·삭제)는 설정 "비서 쓰기 권한"(Android `WritePolicy`와 같음, 2026-12-02)을 따른다.
  끔이면 도구 목록에서 빠지고 이미 알려진 호출도 거절한다. 매번 확인이면 화면 확인을 거치고, 확인은 보인 값을 담은 클로저에 묶이며 잠금 안에서 다시 확인한다.
  화면 이탈(뒤로 감·다른 화면)·답변 끝·멈춤·90초면 거절된다. "추가는 자동"(내 마감·보강/휴강 기본값)은 그 대화의 한 턴에 추가 5개까지만 확인 없이 하고,
  채팅 화면이 붙어 있어야 하며(같은 잠금 안에서 확인), 그 뒤 추가와 모든 수정·삭제는 확인을 거친다. `make_pdf`는 켬이면 확인 없이 만든다(아래).
- 외부에서 여는 길(`youngmin://`, 알림 버튼, 위젯 링크)은 화면 열기·eTL 주소 열기·공유 받은 내용 입력창 채우기뿐이다. 보내기·쓰기·대화 바꾸기·내부 파일 열기는 없다.
  알림·위젯이 여는 주소는 `https://myetl.snu.ac.kr/`로 시작해야 한다. 위젯 완료 인텐트는 `isDiscoverable = false`.
- 클립보드 토큰은 "붙여넣기"를 눌렀을 때만 읽고, 저장은 "확인하고 저장"(eTL 확인)에서만.
- 수식(4000자·깊이 40·400만 픽셀), PDF(30만 자·200쪽·20MB), QuickJS(셀마다 64MiB·스택 1MiB·120초, OS·파일·네트워크 모듈 없음), 브리지 FFI(문자열 소유권·핸들) 상한·수명.
- Keychain(`KeychainSecretStore`): `AfterFirstUnlockThisDeviceOnly`, 동기화 없음, 접근 그룹 없음. 앱 데이터 폴더와 `CODEX_HOME`은 백업 제외.
- 가상 eTL은 실행마다 고정되고 eTL·게시판·수강편람 실제 호스트로 나가지 않는다. 워크플로는 `contents: read`, 비밀값은 수동 실행·예약 실행에만.

## 추가: 서울대 로그인으로 연결 (2026-12-01)

Android "예외 둘"(CLAUDE.md 보안 규칙)을 그대로 옮겼다. eTL 쓰기는 토큰 만들기 POST 하나(`users/self/tokens`, 404일 때만 `/profile/tokens`)뿐이다.

- `EtlTokenIssuer.send`는 고정 주소 세 개와 메서드 짝만 허용하고, 가상 eTL이면 요청 전에 거절한다. 리다이렉트는 따라가지 않으며(세션 대리자),
  응답 주소가 보낸 주소와 다르면 본문을 버린다. 자동 재시도는 없다. 쿠키는 그 요청 주소에 맞는 것만 붙인다(서울대 SSO 호스트의 쿠키는 eTL 요청에 안 붙음).
- 로그인 시트: `nonPersistent()` 저장소, 스크립트 메시지 처리기·주입 스크립트 없음, 서울대 https만 화면에, 그 밖 https는 Safari, 인증 앱 스킴은 `UIApplication.open`,
  http·file·javascript·data·about 등은 막음, 다운로드 없음. 끝나면 저장소의 모든 자료를 지우고 웹 화면을 버린다(메모리 전용이라 앱이 강제로 끝나도 남지 않음).
- 토큰은 메모리에서 `EtlTokenCheck`(Bearer 확인) → Keychain. 결과 `description`은 토큰을 가린다. 로그는 호스트+경로, 쿠키 이름, 결과 분류만(`os.Logger` `.public`).
- 회귀 테스트: `YoungminKit/Tests/ETLKitTests/EtlLoginTests.swift`.

## 남은 것(후속)

- **내장 Codex의 ChatGPT 자격 증명 Keychain 접근 등급(중간)**: `keyring` 크레이트의 `apple-native`(`.github/scripts/prepare-ios-codex.py`)는
  접근 등급을 정하지 않아 iOS 기본값(`WhenUnlocked`, "이 기기에서만" 아님)으로 저장하는 것으로 보인다. 그러면 암호화된 백업·기기 이전에 포함되어
  개인정보처리방침 5항("이 기기에서만")과 어긋난다. 기기에서 항목 속성을 확인한 뒤 패치(`ThisDeviceOnly`)나 로그인 뒤 `SecItemUpdate`로 맞춘다.
- **마크다운 긴 줄(낮음)**: `MarkdownLite.inline`이 닫히지 않는 `[`, `\(`, `*a `가 많은 아주 긴 한 줄에서 제곱 시간이다(메인 스레드 렌더링).
  줄 길이 상한이나 "더 없음" 기억으로 선형화.
- **공유 받은 사진 크기(낮음)**: 사진은 50MB 상한에서 빠져 있고 앱이 통째로 읽는다(`ShareInbox`, `importFiles`).
- **Codex 작업 폴더(낮음)**: 엔진 cwd가 앱 데이터 폴더 전체(`AppPaths.root`)다. 엔진 파일 도구는 꺼져 있지만 빈 전용 폴더가 더 안전하다(스레드 재개 영향 확인 필요).
- **진단 로그(낮음)**: OpenAI 오류 응답 앞 400자와 도구 오류 문구를 `.public`으로 남긴다(토큰은 가려짐, 과목·파일 이름은 남을 수 있음).
- **eTL JSON 응답**은 16MB 검사 전에 통째로 받는다(낮음). DNS 재바인딩(검사한 주소와 실제 연결 주소가 다를 수 있음)은 Android와 같다.

## 결정이 필요한 것

- `make_pdf`는 iOS에서 켬이면 확인 창 없이 만든다(Android 2026-11-28 "켬이면 바로"와 같음). 2026-12-02부터 설정 "비서 쓰기 권한 → 파일 만들기"로 끌 수 있다.
- 캘린더 권한 문구(`NSCalendarsFullAccessUsageDescription`)에 "비서가 캘린더를 보면 내용이 내 ChatGPT 계정으로 OpenAI에 전달" 같은 설명을 넣을지(App Review 5.1.1).
- iOS에는 LearningX 로그인 창·클립보드 자동 저장이 없어 Android의 해당 항목은 해당 없음.
- 성적 통계·성적 파일 자동 읽기(2026-12-02 이식): 성적 파일(xlsx·csv, 5MB)은 앱 전용 폴더 `grade-files/`(백업 제외)에 받아 읽은 직후 지우고(남은 조각은 1시간 뒤 정리),
  집계·내 점수·내 등수만 저장한다. 다른 학생의 점수·학번은 저장·로그·비서 결과에 넣지 않는다. xlsx는 `<!DOCTYPE`·`<!ENTITY`가 있으면 해석 전에 거부하고
  `XMLParser.shouldResolveExternalEntities = false`, 부분 8MB·전체 32MB·시트 100·문자열 10만 상한, 시트 경로는 `xl/` 안만. 학번·이름(`student_id`)·보류 목록(`grade_files`)·
  성적 통계(`score_stats`)는 UserDefaults(앱 설정 저장소)에 두고 eTL 연결 해제가 지운다. UserDefaults는 iCloud·컴퓨터 백업에 들어간다(Android는 백업 제외;
  개인정보처리방침 5항에 적음, 다른 학생 정보는 들어가지 않음). "파일 올려 분석"은 엑셀·CSV를 메모리에서만 읽고 원본을 남기지 않으며,
  사진·PDF는 사용자가 "AI로 분석하기"를 누를 때만 새 대화의 첨부(작업 폴더, 14일 정리)로 붙인다(자동으로 보내지 않음).

# Google Play Console 입력 자료 (비공개 테스트)

2026-12-01 작성. `play` flavor(applicationId `io.github.manig235.youngmini`)를 Google Play **비공개 테스트**로 내기 위해 Play Console에 넣을 글과 답을 모았어요.
빌드 방법은 `docs/release.md` "Play 빌드", 심사용 가상 eTL은 같은 문서 "심사용 가상 eTL", 개인정보처리방침 원문은 `docs/privacy-policy.md`(2.3)예요.
Play Console 메뉴 이름은 화면 언어와 시기에 따라 조금 다를 수 있어요. 괄호 안 영어는 영어 화면의 이름이에요.

이 문서를 쓰면서 Play Console·GitHub Pages 등 외부에는 아무것도 로그인하거나 켜거나 올리지 않았어요.

## 0. 올릴 파일

| 항목 | 값 |
|---|---|
| 파일 | `~/10_Projects/youngmin-files/releases/youngmin-play-v0.6.0.aab` (135,099,224바이트, 2026-12-05 빌드, 연세대·KAIST 학교 고르기를 정식 빌드에. 데이터 보안·앱 액세스 글을 2항 메모대로 고친 뒤 올려요) |
| sha256 | `9b9d5b866d16e5306b992a4df8422fd6d54e8ce8fae50093a2e1e740278a18d6` (`releases/youngmin-play-v0.6.0.aab.sha256`, git 무시) |
| versionCode / versionName | 40 / 0.6.0 |
| targetSdk / minSdk | 36 / 26 (새 앱·업데이트는 2026-08-31부터 API 36 이상 필요) |
| ABI | arm64-v8a만. Play가 arm64 기기에만 배포해요 |
| 서명 | 업로드 키 `CN=Youngmin, O=etl-android`, SHA-256 `D4:55:CB:0F:A4:17:14:53:7E:82:60:D5:59:8F:8C:FF:DE:46:5A:53:4E:1D:31:18:B7:1B:A7:B1:F6:5E:32:02` |

**Play 앱 서명(Play App Signing).** 새 앱은 AAB와 Play 앱 서명을 써야 해요. 처음 AAB를 올릴 때 "Google에서 생성한 앱 서명 키 사용"(기본값)을 고르면, 이 AAB에 서명한 키(`~/.android/youngmin-release.jks`)가 **업로드 키**가 되고 사용자 폰에 깔리는 APK는 Google이 보관하는 앱 서명 키로 서명돼요. 업로드 키를 잃어버려도 Play Console에서 재설정을 요청할 수 있지만, GitHub APK(direct)는 같은 키를 **앱 서명 키**로 쓰므로 키 백업 규칙(CLAUDE.md)은 그대로예요.
GitHub APK는 같은 키로 서명하지만 applicationId가 `kr.snu.etlassistant.phase0`라서 Play 앱과는 **서로 다른 앱**이에요. 서로 업데이트되지 않고 데이터도 공유하지 않아요.

**Play에서 받은 앱이 비서를 실행하는지 먼저 확인하기.** Codex는 `nativeLibraryDir`에 풀린 `libcodex.so`를 직접 실행해요. AAB 안의 `.so`는 압축돼 있고(`useLegacyPackaging = true`) 매니페스트에 `extractNativeLibs="true"`가 있어 Play가 만든 APK도 설치 때 풀어야 정상이에요. bundletool 1.18.1로 이 AAB(0.4.3)에서 arm64·API 36 기기용 split을 만들어 보니 `base-arm64_v8a.apk`에 `libcodex.so`(단독 app-server)·`libcodex-modehost.so`가 압축(Defl)된 채 들어 있고 `base-master.apk` 매니페스트가 `extractNativeLibs=true`, versionCode 32였어요(2026-12-01, 0.4.1 AAB도 같은 결과). 다만 Play에서 받은 설치본으로 실제 실행해 보지는 않았어요. 비공개 테스트 전에 **내부 테스트(Internal testing)** 트랙에 같은 AAB를 올려 Play에서 설치하고 비서가 답하는지 확인하는 것을 권해요(내부 테스트는 14일 조건에 들어가지 않아요). bundletool로 로컬에서 Play식 APK를 만들어 확인해도 돼요.
0.5.0 AAB(매니페스트 39 / 0.5.0, `extractNativeLibs=true`, 2026-12-03)와 0.4.8 AAB(매니페스트 37 / 0.4.8, `extractNativeLibs=true`)와 0.4.7 AAB(매니페스트 0.4.7)도 번들 안의 두 파일·서명·버전을 확인했어요. 0.4.6 AAB(2026-12-02): 번들 안에 `base/lib/arm64-v8a/libcodex.so`·`libcodex-modehost.so`·`assets/codex-runtime.json`이 있고 업로드 키 서명이 맞아요. 같은 빌드를 S908N에 직접 설치한 것(Play 설치 아님)에서는 `extractNativeLibs=true`, `lib/arm64/`에 두 파일이 풀려 있고 `libcodex.so`가 앱의 자식 프로세스로 도는 것까지 봤어요. 0.4.6 AAB로 bundletool split 확인은 다시 하지 않았어요.
번들 크기는 약 135MB예요(0.4.1은 약 170MB). 실제 다운로드 크기는 Play Console의 앱 번들 탐색기(App bundle explorer)에서 확인해요(200MB를 넘으면 모바일 데이터 설치 때 경고가 떠요).

## 1. 스토어 등록정보 (Main store listing)

### 앱 만들기 (Create app) 화면

| 칸 | 넣을 값 |
|---|---|
| 앱 이름 | `영민이 - eTL 학습 비서` (15자, 한도 30자) |
| 기본 언어 | 한국어 – ko-KR |
| 앱 또는 게임 | 앱 |
| 무료 또는 유료 | 무료 (무료로 낸 앱은 나중에 유료로 바꿀 수 없어요) |
| 선언 | 개발자 프로그램 정책, 미국 수출 법규 확인 체크 |

앱 이름에 "서울대"·"ChatGPT"는 넣지 않는 것을 권해요. 메타데이터·사칭 정책상 공식 관계가 있는 것처럼 보일 수 있어서, 서울대는 자세한 설명에 "공식 앱이 아니에요"와 함께만 적어요. "무료", "최고" 같은 가격·순위 표현과 이모지도 제목·아이콘에 쓸 수 없어요. 런처에 보이는 이름은 그대로 "영민이"예요(스토어 이름과 달라도 돼요).

### 간단한 설명 (80자 이내)

```
eTL 과제·공지·강의자료를 물어보고 받는 학습 비서. 마감 알림과 시간표도 챙겨요.
```

47자예요.

### 자세한 설명 (4000자 이내)

1,340자예요.

```
영민이는 서울대학교 eTL(Canvas)을 쓰는 학생을 위한 학습 비서예요. 채팅으로 물어보면 eTL에서 과제·공지·강의자료·성적을 찾아 알려 주고, 필요한 파일은 폰에 바로 받아 줘요.

※ 서울대학교가 만들거나 운영하는 공식 앱이 아니에요.

■ 비서에게 이렇게 물어보세요
- "이번 주 마감 과제 알려줘": 모든 과목의 마감과 제출 여부를 한 번에 보여 줘요.
- "최근 강의자료 받아서 요약해줘": 파일을 받아 PDF·워드·파워포인트·한글(hwp)·엑셀 내용을 읽고 정리해요.
- "최근 과제가 제대로 제출됐는지 확인해줘": 제출 파일과 시각을 점검해요.
- "기말고사 대비 정리 PDF 만들어줘": 강의계획서와 강의자료로 범위를 잡고, 공개된 MIT OpenCourseWare 기출을 출처와 함께 참고해 PDF로 만들어요.
- 강의계획서, 과목 게시판 글, 수업 시간과 강의실도 물어볼 수 있어요.
- "다음 주 수요일 7시 스터디 일정 넣어줘"처럼 부탁하면 폰 안의 내 일정에 넣어요.

■ 알림과 일정
- 마감 임박, 새 공지, 새 과제, 성적, 새 강의자료 알림(과목마다 끄기 가능)
- 과제를 내면 빠진 파일이나 형식 문제가 없는지 자동으로 점검
- 내 일정: eTL 마감과 직접 넣은 마감·시험을 한곳에
- 시간표(보강·휴강 반영)와 홈 화면 위젯
- 성적 통계: 공개된 평균·분포로 내 점수가 어디쯤인지 어림
- 학식 메뉴 알림(서울대 생협 식단)
- 원하면 휴대폰 캘린더에 마감을 넣어요

■ 필요한 것
- eTL 연결: 앱 안에서 서울대 로그인으로 연결하거나, eTL 설정에서 만든 액세스 토큰을 붙여 넣어요.
- 비서 기능: 본인의 ChatGPT 계정으로 로그인해요. 앱 안에 OpenAI의 공식 Codex가 들어 있고, 비서는 본인 계정으로 동작해요. 로그인하지 않아도 알림·일정·시간표는 쓸 수 있어요.
- 서울대 계정이 없으면 첫 화면의 "가상 eTL로 테스트하기"로 가상 과목을 둘러볼 수 있어요.

■ 개인정보
- 개발자는 서버를 운영하지 않고, 이용자 정보를 받아 보거나 보관하지 않아요.
- eTL 토큰과 로그인 정보는 휴대폰에 암호화해 저장하고, eTL 토큰은 서울대 eTL에만 보내요.
- 비서에게 한 질문, 첨부한 사진·파일, 비서가 이용자를 위해 eTL에서 읽은 내용은 본인 ChatGPT 계정으로 OpenAI에 전송돼요.
- eTL에 글을 쓰거나 과제를 제출하지 않아요.
- 광고, 분석 도구, 결제가 없어요.

■ 무료 · 오픈소스
영민이는 무료이고 소스 코드가 공개되어 있어요(Apache License 2.0).
https://github.com/manig235/ETLAssistant

문의와 오류 제보: 앱 설정 → 건의사항 · 오류 제보
```

### 영어판 (선택, 번역 관리 → en-US 추가)

- 앱 이름: `Young Mini - eTL Assistant` (26자). CLAUDE.md의 보조 영문 이름 Young Mini를 썼어요.
- 간단한 설명: `Study assistant for SNU eTL: assignments, notices, files and deadline alerts.` (77자)
- 자세한 설명(960자):

```
Young Mini (영민이) is a study assistant for students who use eTL, the Canvas-based learning system of Seoul National University (SNU). It is not an official SNU app.

- Ask in chat about assignments, announcements, lecture files and grades, and download course files to your phone.
- Deadline, announcement, grade and new-file notifications, a combined schedule, timetable, home screen widgets and cafeteria menu alerts.
- Connect eTL by signing in with your SNU account inside the app or by pasting an eTL access token.
- The assistant runs OpenAI's official Codex on your phone with your own ChatGPT account. Your questions, attachments and the eTL content the assistant reads for you are sent to OpenAI under your account.
- No developer server, no ads, no analytics. Free and open source (Apache License 2.0): https://github.com/manig235/ETLAssistant
- The app is in Korean. Without an SNU account you can try a demo with fictional courses ("가상 eTL로 테스트하기").
```

영어 화면용 스크린샷은 따로 없어도 돼요(없으면 기본 언어 것이 보여요).

### 앱 카테고리 (스토어 설정 → Store settings)

**교육(Education)을 권해요.** 쓰는 사람이 학생이고, 앱이 하는 일 대부분이 수업(과제, 강의자료, 시험 대비, 성적, 시간표)이에요. 학생이 "eTL", "과제", "강의자료"로 찾을 때 교육 카테고리가 자연스러워요.
생산성(Productivity)도 틀리지 않지만(알림·일정·위젯), 일반 일정 앱들과 섞여요. 교육 카테고리를 골라도 타겟층이 만 18세 이상이면 가족 정책 의무는 생기지 않아요(3항).
태그는 선택이에요. 고를 수 있는 목록에서 학습·교육 관련 태그를 몇 개 골라요.

### 연락처 (스토어 설정 → 스토어 등록정보 연락처)

| 칸 | 넣을 값 |
|---|---|
| 이메일(필수, 스토어에 공개) | `parkym235@gmail.com` |
| 전화번호(선택) | 비워 둠 |
| 웹사이트(권장) | `https://github.com/manig235/ETLAssistant` |

이 주소는 앱 안 답변 신고·문의 메일이 가는 곳(`chat/DevContact.kt`의 `DevContact.EMAIL`)과 처리방침 10항의 메일과 같아요(2026-12-01 사용자 결정). 주소를 바꾸면 세 곳을 함께 바꾸고 새 빌드를 올려야 해요.

### 개인정보처리방침 URL (앱 콘텐츠 → 개인정보처리방침)

저장소 `manig235/ETLAssistant`는 **공개(PUBLIC)**이고 GitHub Pages는 꺼져 있어요(2026-12-01 `gh`로 확인). 세 가지 방법이 있어요. 아무것도 켜지 않았어요.

1. **GitHub 파일 페이지(지금 바로 가능, 비공개 테스트에 권장)**: `https://github.com/manig235/ETLAssistant/blob/main/docs/privacy-policy.md`
   로그인 없이 열리고 마크다운이 표로 보여요. 단점은 GitHub 화면이 둘러싸고, 파일을 옮기면 주소가 깨진다는 점이에요.
2. **GitHub Pages(정식 출시 전에 권장)**: 저장소 Settings → Pages → Deploy from a branch → `main` / `/docs` 로 켜면 `https://manig235.github.io/ETLAssistant/privacy-policy`(또는 `.html`)가 생겨요.
   다만 `docs/`의 다른 문서(개발 기록 등)도 모두 페이지로 공개돼요(저장소가 공개라 이미 보이는 내용이긴 해요). 처리방침만 내보내려면 `gh-pages` 같은 별도 브랜치에 처리방침 한 장만 두는 편이 깔끔해요. Jekyll이 문서 안 `{{ }}` 같은 글자 때문에 빌드에 실패할 수도 있어요.
3. raw 주소(`https://raw.githubusercontent.com/manig235/ETLAssistant/main/docs/privacy-policy.md`): 서식 없는 글자로만 보여서 권하지 않아요.

처리방침 1.8(2026-12-01)에서 Play 빌드와 어긋나던 두 곳을 고쳤어요. GitHub 업데이트 확인(2항 표·7항·8항 인터넷 줄)과 배터리 최적화 예외 요청 권한(8항)은 "GitHub 판만"이라고 적고, Google Play 판은 업데이트 확인을 하지 않고 배터리 최적화 설정 화면을 열어 안내만 한다고 밝혔어요. 같은 판에서 답변 신고·문의 메일(2항 "답변 신고·문의 메일", 10항 메일 주소)도 더했어요.

## 2. 데이터 보안 (Data safety)

### 기준

Google의 정의([answer/10787469](https://support.google.com/googleplay/android-developer/answer/10787469)):
- **수집(collect)** = 앱에서 사용자 데이터를 기기 밖으로 보내는 것. 개발자가 그 데이터를 보는지와 상관없어요. 앱에 들어 있는 라이브러리·SDK가 보내는 것도 포함해요("user data transmitted off device from your app by libraries and/or SDKs"). 휴대폰 안에서만 처리하는 데이터는 빠져요.
- **공유(share)** = 앱에서 수집한 데이터를 제3자에게 넘기는 것. 라이브러리·SDK가 제3자에게 바로 보내는 것도 포함해요. 예외: 개발자를 대신해 처리하는 서비스 제공업체, 법적 목적, "사용자가 직접 시작한 행동으로 사용자가 공유를 합리적으로 예상하는 경우 또는 눈에 띄는 공개·동의가 있는 경우", 완전 익명화.

영민이에 적용하면:
- 앱 안의 Codex(OpenAI 공식 프로그램)는 앱에 들어 있는 제3자 코드이고, 질문·첨부·비서가 읽은 eTL 정보를 기기 밖 OpenAI로 보내요. 개발자가 보지 않아도 **수집**이에요.
- OpenAI는 개발자를 대신해 일하는 서비스 제공업체가 아니에요(이용자 본인 계정으로, OpenAI 자체 약관에 따라 처리). 질문을 보내는 건 사용자가 시작한 행동이라 예외를 주장할 여지는 있어요. 하지만 비서가 도구로 eTL 자료를 스스로 읽어 보내는 부분은 매번 사용자가 고른 게 아니라서, **공유도 "예"로 적는 쪽(보수적)을 권해요.** 많이 적은 것은 문제가 되지 않지만 빠뜨리면 정책 위반이에요.
- 개발자 서버는 없어요. 위 "수집·공유"는 모두 OpenAI로 가는 것이에요. 개발자에게 오는 것은 이용자가 메일 앱에서 직접 보낸 답변 신고·문의 메일뿐이에요(아래 "신고 메일").

### 데이터 수집 및 보안 (첫 페이지)

| 질문 | 답 | 이유 |
|---|---|---|
| 앱에서 필수 사용자 데이터 유형을 수집하거나 공유하나요? | **예** | 위 기준대로 OpenAI 전송이 수집·공유예요 |
| 앱에서 수집하는 모든 사용자 데이터가 전송 중에 암호화되나요? | **예** | OpenAI·eTL·MIT·생협 등 외부 통신은 모두 HTTPS예요. 휴대폰 안의 127.0.0.1 프록시·MCP 통신은 기기 밖으로 나가지 않고, 프록시는 TLS 터널(CONNECT)만 이어요 |
| 계정 만들기 방법 | **앱에서 계정을 만들 수 없음** | 개발자가 제공하는 계정이 없어요. ChatGPT 계정은 OpenAI 것, eTL은 서울대 것이고 앱은 로그인만 해요. 그래서 계정 삭제 URL 요구([answer/13327111](https://support.google.com/googleplay/android-developer/answer/13327111): 개발자가 제공하는 계정이 대상)도 해당하지 않는다고 봐요. 외부 계정 로그인을 따로 묻는 칸이 나오면 사실대로 "예"(ChatGPT, 서울대 계정)로 답해요 |
| 사용자가 데이터 삭제를 요청할 수 있는 방법을 제공하나요? | **아니요** | 기기 밖으로 간 데이터는 OpenAI에 있고 개발자가 지울 수 없어요(처리방침 4항: OpenAI 계정에서 관리). 휴대폰 안의 데이터는 앱 안에서 지울 수 있지만, 이 질문은 수집한(기기 밖으로 간) 데이터에 대한 것이라 "예"라고 하면 과장이 돼요 |

### 데이터 유형

모두 **목적은 "앱 기능"만**, **임시 처리(ephemeral)는 "아니요"**로 답해요(OpenAI가 대화를 보관할 수 있고, Codex 기록도 폰에 남아요). 광고·분석·맞춤설정·개발자 커뮤니케이션은 고르지 않아요.

| Play 데이터 유형 | 수집 | 공유 | 필수/선택 | 무엇이 어디로 |
|---|---|---|---|---|
| 메시지 → 기타 인앱 메시지 | 예 | 예 | 필수 | 비서에게 한 질문과 대화. 앱의 핵심 기능이라 필수로 적어요(Google: 앱의 주요 기능에 필요하면 필수) |
| 파일 및 문서 → 파일 및 문서 | 예 | 예 | 선택 | 사용자가 첨부한 파일, 비서가 읽은 eTL 강의자료 내용·파일 이름 |
| 사진 및 동영상 → 사진 | 예 | 예 | 선택 | 사용자가 첨부하거나 찍은 사진(비서가 보려면 OpenAI로 감) |
| 캘린더 → 캘린더 일정 | 예 | 예 | 선택 | "비서가 캘린더 보고 등록하기"를 켰을 때 비서가 읽은 일정(제목·시간·장소·메모) |
| 개인 정보 → 기타 정보 | 예 | 예 | 필수 | 비서가 eTL에서 읽은 학업 정보(수강 과목, 과제·제출 여부, 공지, 성적, 시간표). 정의가 "그 밖의 개인 정보"라 여기에 넣어요 |
| 개인 정보 → 이름 | 예 | 예 | 선택 | 비서가 eTL 계정 정보(`users/self` 등)나 이름이 든 자료를 읽으면 같이 가요. `etl_get`은 이름을 가리지 않아요 |
| 개인 정보 → 이메일 주소 | 예 | 예 | 선택 | 위와 같음(eTL 프로필에 이메일이 있어요) |
| 개인 정보 → 사용자 ID | 예 | 예 | 필수 | ChatGPT 로그인으로 요청할 때 계정 ID(Codex 바이너리에 `chatgpt-account-id` 헤더 이름이 있어요), eTL 계정 정보의 학번·로그인 ID(비서가 읽을 때) |
| 앱 활동 → 기타 사용자 생성 콘텐츠 | 예 | 예 | 선택 | 직접 넣은 내 마감·시험·메모·직접 추가한 수업. 비서가 읽거나 쓸 때 OpenAI로 가요 |
| 기기 또는 기타 ID | 예 | 예 | 필수 | Codex 바이너리에 `x-codex-installation-id` 헤더 이름이 있어, 설치마다 만든 ID를 요청에 붙일 가능성이 있어요. 실제로 보내는지는 확인하지 못했지만 보수적으로 적어요 |

**적지 않는 것과 이유**
- 위치: 위치 권한이 없어요. 어느 통신이든 IP 주소는 상대 서버에 전달되지만, 앱은 IP로 위치를 알아내거나 쓰지 않아요.
- 앱 정보 및 성능(비정상 종료 로그, 진단): 진단 로그는 폰 안에만 있어요. Codex의 사용 통계·피드백·지표 내보내기는 설정으로 꺼 뒀어요(처리방침 2항).
- 웹 검색 기록·앱 내 검색 기록: 앱 안 서울대 로그인 화면은 snu.ac.kr만 여는 WebView이고(웹뷰 탐색은 신고 대상이 아님), 공개 기출 자료 찾기가 MIT로 보내는 것은 비서가 정한 영어 과목 주제어뿐이라 개인과 연결되지 않아요.
- eTL로 보내는 것: eTL 토큰과 조회 요청은 이용자 자신의 eTL 자료를 받아 오는 요청이에요. 인증 토큰은 Data safety 데이터 유형에 없고, 과목 번호·검색어 외 개인 데이터를 보내지 않아요.
- 캘린더 자동 넣기: 앱은 휴대폰의 캘린더 저장소에만 쓰고, 구글 계정 캘린더라면 휴대폰의 계정 동기화가 올려요. 앱이 기기 밖으로 보내지 않아요.
- 학식 메뉴(snuco.snu.ac.kr), 수강편람(sugang.snu.ac.kr): 날짜·공개 과목 코드만 보내요. 성적 파일(엑셀·CSV)은 폰 안에서 읽고 바로 지우며 OpenAI로 보내지 않아요. "파일 올려 분석"에서 사진·PDF를 "AI로 분석하기"로 넘기면 대화 첨부가 되고 이용자가 보낼 때만 OpenAI로 가요(위 표의 파일 및 문서·사진에 이미 들어 있어 답은 그대로예요, 처리방침 1.9).
- GitHub 업데이트 확인: Play 빌드에는 없어요.

**신고 메일(2026-12-01 추가, 보수적으로 본 판단).** 답변 신고와 설정의 "메일 보내기"는 앱이 보내지 않고, 보낼 내용을 채워 이용자의 메일 앱을 열(`ACTION_SENDTO`) 뿐이에요. 이용자가 메일 앱에서 보내기를 눌러야 이용자의 메일 서비스가 개발자(`parkym235@gmail.com`)에게 보내요. Google 정의의 "수집"은 앱이 기기 밖으로 보내는 것이라 이것만으로 새 항목이 생긴다고 보지는 않아요. 다만 보수적으로 "개발자가 받는다"고 보더라도 받는 내용(답변·질문·메모 = 기타 인앱 메시지, 보낸 사람 메일 주소 = 이메일 주소)은 위 표에서 이미 "수집: 예, 목적: 앱 기능"으로 적은 유형이라 **표의 답은 바뀌지 않아요.** 신고를 처리하는 일은 "앱 기능"에 들어가요(Google의 "개발자 커뮤니케이션"은 앱 소식·알림을 보내는 목적이라 해당하지 않아요). 개발자가 신고 메일을 지울 수는 있지만 OpenAI로 간 데이터는 지울 수 없으므로 "데이터 삭제 요청" 답도 그대로 "아니요"로 두는 것을 권해요(처리방침 2항·7항에 받은 메일 삭제 요청 방법은 적어 두었어요).

**0.6.0에서 콘솔에서 고칠 것(2026-12-05, 연세대 LearnUs·KAIST KLMS 추가).** 앱이 학교 LMS로 보내는 토큰·조회 요청·로그인 웹 세션 쿠키는 이용자 본인 자료를 받아 오는 인증 요청이라 위 "eTL로 보내는 것"과 같이 데이터 유형에 새로 넣을 것은 없다고 봐요. 비서가 LearnUs·KLMS에서 읽어 OpenAI로 보내는 정보(과목·과제·제출 상태·성적·파일·공지, 이름·계정 ID)는 위 표의 "개인 정보 → 기타 정보/이름/사용자 ID", "파일 및 문서"에 이미 들어 있어 **표의 답은 그대로**예요. 바꿀 것은 글뿐이에요:
- 첫 페이지 "계정 만들기 방법"의 외부 계정 로그인 칸이 나오면 "ChatGPT, 서울대 계정" → "ChatGPT, 학교 계정(서울대·연세대·KAIST)".
- 위 표 "개인 정보 → 기타 정보" 줄의 설명(이 문서만): "eTL에서 읽은" → "eTL·LearnUs·KLMS에서 읽은". "전송 중 암호화"의 외부 통신 목록에 LearnUs(ys.learnus.org)·KLMS(klms.kaist.ac.kr) 더하기(모두 HTTPS).
- 스토어 등록정보(1항)의 설명이 "서울대 eTL 비서"로만 돼 있으면 연세대·KAIST(비공식) 지원을 한 줄 더하고, "서울대학교 공식 앱이 아님"을 "서울대·연세대·KAIST 공식 앱이 아님"으로. 개인정보처리방침 URL은 그대로(2.0으로 바뀐 본문).
- "웹 검색 기록" 판단은 그대로예요(연세대·KAIST 로그인 화면도 그 학교 도메인만 여는 WebView). 처리방침의 개정 이력은 2.0.
- 앱 액세스(4항): 심사 안내 1번에 학교 고르기(서울대학교 선택)를 넣었어요. 콘솔의 안내 글도 같이 바꿔야 해요.

### 보안 관행 배지

- 전송 중 암호화: 예(위)
- 데이터 삭제 요청: 아니요(위)
- 가족 정책 준수, 독립 보안 검토: 해당 없음(고르지 않음)

### 처리방침과 맞는지

처리방침 2항 표(OpenAI로 가는 정보), 2항 "답변 신고·문의 메일"(개발자가 메일로 받는 것), 1항 아래 문단("eTL이나 OpenAI 응답 안에 이용자 이름 등이 들어 있을 수 있고 … OpenAI로 전송되는 대화·도구 결과에 포함될 수 있습니다"), 4항(OpenAI에 보낸 대화는 개발자가 지울 수 없음)과 같은 내용이에요. 처리방침에 "기기 ID"에 대한 문장은 없어요. Codex의 설치 ID를 실제로 보내는 것이 확인되면 처리방침 2항 OpenAI 줄에 "Codex 프로그램이 붙이는 설치 식별자"를 더해요.

## 3. 앱 콘텐츠 (App content)

### 콘텐츠 등급 (Content rating, IARC 설문)

- 이메일: IARC 연락용 메일(직접 넣기)
- 카테고리: **참고 자료, 뉴스 또는 교육(Reference, News, or Educational)**. 설문 화면의 카테고리 이름은 직접 확인해요.
- 답(모두 사실대로):

| 질문 주제 | 답 | 메모 |
|---|---|---|
| 폭력, 성적 콘텐츠, 욕설, 약물·술·담배, 도박, 공포 | 아니요 | 앱이 이런 내용을 담거나 목적으로 하지 않아요 |
| 사용자끼리 소통하거나 콘텐츠를 주고받는 기능 | 아니요 | 채팅 상대는 AI 비서이고, 다른 사용자와 연결되지 않아요 |
| 사용자 위치를 다른 사용자와 공유 | 아니요 | 위치를 쓰지 않아요 |
| 디지털 상품 구매 | 아니요 | 결제가 없어요 |
| 제한 없는 인터넷 접속(웹 브라우저) | 아니요 | 앱 안 WebView는 서울대 로그인(snu.ac.kr)만 열고, 다른 링크는 휴대폰 브라우저로 넘겨요 |
| AI 생성 콘텐츠·챗봇을 묻는 질문이 있으면 | 예 | 비서가 사용자 요청으로 글(필요하면 이미지)을 만들어요. 이 질문이 지금 설문에 있는지는 확인하지 못했어요 |

결과는 대부분 가장 낮은 등급(전체이용가/3+)일 거예요. 다르게 나오면 그대로 받아들이고, 의문이 있으면 인증서 메일의 링크로 IARC에 이의를 제기해요.

### 타겟층 및 콘텐츠 (Target audience and content)

- 타겟 연령: **만 18세 이상만** 고르는 것을 권해요.
  - 이유: 쓰는 사람이 대학생이에요. 만 13~17세를 고르면 지역에 따라 "어린이 포함"으로 보아 가족 정책(중립 연령 확인 등)이 붙을 수 있어요. AI 챗봇을 미성년자 대상으로 두면 심사가 더 까다로워져요. ChatGPT 약관도 18세 미만은 보호자 허락을 요구해요. 처리방침 9항(만 14세 미만 대상 아님)과도 맞아요.
  - 일찍 입학한 만 17세 학생도 있을 수 있지만, 타겟층은 "누구를 위해 만들었나"이지 설치 차단이 아니에요.
- "미성년자 액세스 제한(Restrict Minor Access)": 만 18세 이상만 고르면 켤 수 있어요. 켜면 Google이 미성년자로 판단한 계정은 찾거나 받을 수 없어요. 꼭 켤 필요는 없고, 성인 학생이 잘못 막힐 수 있어 **끄는 쪽**을 권해요(사용자 결정).
- 어린이의 관심을 끌 수 있는 앱인가 같은 추가 질문이 나오면: 아니요.

### 그 밖의 항목

| 항목 | 답 |
|---|---|
| 광고 (Ads) | 아니요, 앱에 광고가 없어요 |
| 광고 ID (Advertising ID) | 아니요. 병합 매니페스트에 `com.google.android.gms.permission.AD_ID`가 없어요 |
| 앱 액세스 (App access) | 일부 기능이 제한됨 → 4항 |
| 정부 앱 (Government apps) | 아니요 |
| 금융 기능 (Financial features) | 금융 기능을 제공하지 않음 |
| 건강 앱 (Health apps) | 건강 기능 없음 |
| 뉴스 앱 (News apps) | 아니요(eTL 공지를 보여 주지만 뉴스 앱이 아니에요) |
| 데이터 보안 (Data safety) | 2항 |
| 개인정보처리방침 | 1항 끝 |
| 포그라운드 서비스 권한 | 5항 |
| 그 밖의 선언(코로나19 등)이 보이면 | 해당 없음 |

## 4. 앱 액세스 (App access, 심사자용 안내)

"일부 기능이 제한됨(All or some functionality is restricted)"을 고르고 안내를 하나 더해요. 로그인 정보는 영어로 쓰라는 안내가 있으므로 아래 영어 글을 넣어요. 한국어판은 `docs/release.md` "심사 안내(한국어)"에 있어요.

- 안내 이름: `Demo mode (virtual eTL) and trial assistant`
- 사용자 이름 / 비밀번호: 비워 두거나 칸이 필수면 `Not required (see instructions)`
- 그 밖의 정보:

```
This app is an assistant for Seoul National University's learning system (eTL). Real use needs an SNU account, so the app includes a built-in demo mode ("가상 eTL", virtual eTL) with fictional courses. No SNU account or token is needed.

1. Install and open the app, then tap 시작하기 (Start). On the "어느 학교에 다니세요?" (Which school do you attend?) screen, choose 서울대학교 (Seoul National University) and tap 다음 (Next). The demo mode is only on the SNU path.
2. On the "eTL에 연결할게요" (Connect to eTL) screen, tap 가상 eTL로 테스트하기 (Test with virtual eTL) at the bottom, then 다음 (Next).
3. No ChatGPT account is needed for review: on the ChatGPT sign-in screen tap ChatGPT 없이 체험하기 (Try without ChatGPT) below the blue button; the guide moves to the next step. The assistant then runs only on the device, sends nothing to OpenAI, and answers the four questions in step 5 with predetermined example answers. We cannot provide a ChatGPT account because OpenAI's terms do not allow sharing account credentials.
   If you have your own ChatGPT account, you can instead tap ChatGPT로 로그인 (Sign in with ChatGPT); answers are then generated by the real model through that account (also later from Settings > ChatGPT 계정 (ChatGPT account)).
4. On the notification step tap 다음 (Next) or 나중에 할게요 (Later). On the cafeteria-menu step tap 건너뛰기 (Skip), or pick a cafeteria and tap 다음. Then tap 비서 시작하기 (Start). The home screen opens; type questions in the 영민이에게 물어보기 (Ask Young Mini) box at the bottom. A banner "가상 eTL 사용 중" (Using virtual eTL) stays at the top of the home and chat screens.
5. Without ChatGPT (trial assistant), ask these four questions in Korean; they are also shown as example questions in a new chat. Each one runs the app's real tools on the fictional data, so dates, titles, counts and file locations come from those results; only the wording is prewritten. Trial answers carry the label "체험용 예시 답변" (Example answer for trial). Any other question gets the list of these four.
   - "이번 주 마감 알려줘" (What is due this week?) - lists this week's fictional assignments with their submission status.
   - "회로이론 강의자료 받아서 요약해줘" (Download and summarise the Circuit Theory lecture file) - saves a sample PDF to Download/etl/ on the phone (a file card appears in the chat), reads it and summarises it.
   - "시험 공지 보고 내 일정에 넣어줘" (Read the exam announcement and add it to my schedule) - reads a fictional exam announcement, adds the exam (date, time, room, supplies) to the on-device "내 일정" (My schedule) list and logs it in the chat.
   - "회로이론 모의고사 PDF 만들어줘" (Make a Circuit Theory mock exam PDF) - creates a mock exam PDF with formulas on the device and attaches it as a file card.
   - While an answer is running the send button becomes a stop button. The flag icon (reporting, below) also works on trial answers.

   With ChatGPT, things to try (Korean or English):
   - "이번 주 마감 과제 알려줘" (What is due this week?) - lists fictional assignments with their submission status.
   - "회로이론 강의자료 찾아서 요약해줘" (Find and summarise the Circuit Theory lecture file) - downloads and reads a sample PDF.
   - "회로이론 기초 회로 연습 성적 알려줘" (Show my grade for the basic circuits exercise) - shows a score with class statistics.
   - "내일 오후 2시에 스터디 일정 추가해줘" (Add a study session tomorrow at 2 pm) - adds an item to the on-device "내 일정" list and logs it in the chat.

   Either way:
   - Side menu: 내 일정 (My schedule), 시간표 (Timetable), 성적 통계 (Score statistics). Settings > 알림 > "지금 확인" posts notifications for the fictional assignments and announcements (every time you tap it).
   - Reporting AI content: tap the flag icon under any assistant answer. An in-app form lets you pick a reason (offensive or harmful, dangerous advice, personal information, incorrect, other), add a note and preview exactly what will be sent; 메일로 보내기 (Send by email) fills the device's mail app addressed to the developer. The answer is then marked "신고했어요" (Reported).
6. To leave: Settings > 가상 eTL 끝내기 (End virtual eTL). Everything created in demo mode is deleted and the app restarts from the first-run guide.

In demo mode the app sends nothing to the university's eTL, board, course-catalog or login servers, does not write to the device calendar, and does not open eTL links. Connecting a real eTL account, the course board and calendar sync require an SNU account and cannot be exercised in demo mode.
```

`docs/release.md`의 영어 안내와 다른 점은 3번에 "계정을 줄 수 없는 이유"를 더한 것뿐이에요. release.md를 고칠 때 함께 맞춰요.

**위험.** Google 안내([answer/15748846](https://support.google.com/googleplay/android-developer/answer/15748846))는 다른 계정으로 로그인하는 앱이면 "계정 정보 전부와 자세한 안내"를 주라고 해요. 심사자에게 ChatGPT 계정이 없으면 "앱 액세스" 사유로 거절될 수 있어요. 그래서 2026-12-02에 가상 eTL 안의 "ChatGPT 없이 체험하기"(체험용 비서, 위 3·5번)를 더했어요: 계정 없이도 채팅으로 도구 호출·파일 받기·내 일정 추가·PDF 만들기·답변 신고를 볼 수 있어요(답은 미리 정한 예시). 그래도 거절되면 고를 수 있는 길:
- 그대로 다시 제출하며 OpenAI 약관상 계정을 줄 수 없고 AI 없이도 확인할 수 있는 기능을 설명한다.
- 심사 전용 OpenAI API 키(별도 프로젝트, 사용 한도를 낮게 건 키)를 안내에 적고 설정 → "OpenAI API 키 (고급)"에 넣게 한다. 사용량은 본인에게 청구되고, 내장 모델이 API 키로도 도구를 부르는지 기기에서 확인한 적이 없어요. 먼저 확인이 필요해요.
- 심사자에게 개인 ChatGPT 계정을 주는 것은 OpenAI 약관("You may not share your account credentials")에 어긋나서 권하지 않아요.

가상 eTL 경로는 release.md에 "기기 확인 전"으로 남아 있어요. 제출 전에 Play 빌드로 1~6번을 한 번 해 봐요.

## 5. 권한·선언

### 포그라운드 서비스 (앱 콘텐츠 → 포그라운드 서비스 권한)

targetSdk 34 이상이면 쓰는 포그라운드 서비스 유형마다 선언해야 해요([answer/13392821](https://support.google.com/googleplay/android-developer/answer/13392821)). 영민이는 `RunService` 하나, 유형 `dataSync`예요.

실제 동작(코드 확인, `phase0/RunService.kt`, `codex/CodexSession.kt`의 `turnsChanged`·`acquireLoginHold`):
- 사용자가 채팅에서 질문을 보내 **답변이 시작될 때**, 또는 사용자가 **ChatGPT 로그인을 시작할 때**만 켜져요. 예약 작업·서버·시스템이 켜지 않아요(알림 확인·학식 미리 받기는 WorkManager로 따로 돌고 포그라운드 서비스를 쓰지 않아요).
- 켜져 있는 동안 알림 "영민이가 일하는 중 / 작업이 끝나면 저절로 사라져요"(채널 "비서 실행 중", 중요도 낮음)를 보여요.
- 모든 답변과 로그인이 끝나면 바로 꺼져요. Android 15+의 dataSync 하루 6시간 한도에 닿으면 `onTimeout`에서 즉시 멈춰요.
- 이유: 앱이 백그라운드가 되면(다른 앱으로 가거나 화면이 꺼지거나 로그인하러 브라우저로 나가면) 앱의 네트워크·DNS가 막혀 진행 중인 답변과 파일 받기가 끊겼어요(CLAUDE.md "백그라운드에서 네트워크가 막힌다").

**고를 사용 사례:** `네트워크 전송: 업로드 또는 다운로드 (Network transfer: Upload or download)`. Google 표의 설명이 "데이터 가져오기 또는 서버 측 처리", 영상 요건이 "사용자가 업로드·다운로드·데이터 동기화·서버 측 처리를 시작하는 모습"이라, AI 답변(서버 측 처리)과 eTL 파일 받기에 맞아요.
"로컬 처리" 사용 사례는 맞지 않아요(처리는 서버에서 일어나요). Google은 사용자가 시작한 네트워크 전송에 "사용자 시작 데이터 전송 작업(user-initiated data transfer job)"을 권하기도 해서, 심사자가 왜 그것을 안 쓰는지 물을 수 있어요. 그때는 "응답이 스트리밍으로 이어지는 하위 프로세스(Codex)를 살려 두는 것이라 단일 전송 작업으로 나눌 수 없다"고 답해요.

**기능 설명(그대로 붙여 넣기):**

```
When the user sends a question in the chat screen, the app runs the bundled OpenAI Codex process. Codex sends the request to OpenAI's servers, where the answer is generated (server-side processing), streams the answer back, and, when the user asks for it, downloads course files from the university's learning system (eTL). The same happens while the user signs in to ChatGPT in the browser. A dataSync foreground service with a visible notification ("영민이가 일하는 중", "Young Mini is working") keeps this user-started network transfer running when the user switches to another app, turns the screen off, or leaves the app to sign in. The service starts only when the user sends a message or starts sign-in and stops as soon as all answers and sign-in finish. It is never started by a schedule, the system or a server.
```

(뜻: 사용자가 질문을 보내면 내장 Codex가 OpenAI 서버에 요청해 답을 만들고 받아 오며, 요청하면 eTL 파일을 받는다. ChatGPT 로그인 중에도 같다. 다른 앱으로 가거나 화면이 꺼져도 이어지도록 알림이 보이는 dataSync 서비스를 쓰고, 질문·로그인으로만 켜지고 끝나면 바로 꺼진다.)

**사용자 영향(작업이 미뤄지거나 중단되면):**

```
If the system defers or stops this work, the answer the user is waiting for stops partway and any file the user asked to download is not saved. The user has to return to the app and ask again, which also uses their ChatGPT usage limit again. A ChatGPT sign-in started in the browser cannot complete, because the app's network access is blocked while it is in the background. No stored data is lost or corrupted, but the task the user started is not completed.
```

(뜻: 미뤄지거나 멈추면 기다리던 답이 중간에 끊기고 요청한 파일이 저장되지 않는다. 다시 물어야 하고 ChatGPT 사용량도 다시 든다. 브라우저에서 시작한 로그인은 백그라운드에서 네트워크가 막혀 끝나지 않는다. 저장된 데이터가 망가지지는 않는다.)

**영상 링크:** YouTube "일부 공개(Unlisted)"로 올린 링크를 넣어요. 사용자가 폰에서 직접 찍어야 해요.

촬영 순서(30~90초, 세로 화면):
1. Play 빌드(내부/비공개 테스트에서 받은 것)를 가상 eTL로 설정하고 ChatGPT에 로그인해 둬요. 개인정보가 보이지 않게 설정 화면(계정 이메일)은 찍지 않아요. 앱 알림 권한은 켜 둬요.
2. 빠른 설정의 화면 녹화를 켜요("알림 보이기"/소리는 꺼도 돼요).
3. 영민이 채팅 화면을 열고, 알림창을 내려 "영민이가 일하는 중" 알림이 **없는** 것을 보여 줘요.
4. 입력창에 `회로이론 강의자료 찾아서 요약해줘`를 입력하고 보내기를 눌러요(사용자가 직접 시작하는 장면).
5. 바로 알림창을 내려 "영민이가 일하는 중 · 작업이 끝나면 저절로 사라져요" 알림이 생긴 것을 보여 줘요.
6. 홈 버튼으로 나가 다른 앱(시계 등)을 5~10초 써요. 알림창을 다시 내려 알림이 계속 있는 것을 보여 줘요.
7. 답이 끝나면 "‘…’ 답변이 끝났어요" 알림이 오고 "일하는 중" 알림이 사라진 것을 보여 줘요. 그 알림을 눌러 대화로 돌아와 요약과 받은 파일 카드를 보여 줘요.
8. (선택) 로그인 장면: 로그아웃 상태에서 "ChatGPT로 로그인" → 브라우저로 나가면 "일하는 중" 알림이 생기고, 로그인을 마치면 사라지는 것. 이메일이 보이는 부분은 가려요.

영상 위에 영어 자막(예: "User sends a question", "Foreground service notification appears", "User switches apps; answer keeps generating", "Answer finished; notification removed")을 넣으면 심사자가 이해하기 쉬워요.

### 정확한 알람

- 병합 매니페스트(playRelease)에는 `SCHEDULE_EXACT_ALARM`만 있고 `USE_EXACT_ALARM`은 없어요(`app/src/main/AndroidManifest.xml` 확인).
- Play 정책상 Play Console 선언이 필요한 것은 `USE_EXACT_ALARM`이에요. `SCHEDULE_EXACT_ALARM`은 사용자가 직접 허용하는 특별 접근이라 선언이 필요 없어요([answer/9888170](https://support.google.com/googleplay/android-developer/answer/9888170) "Exact Alarm Permission"). 영민이는 설정 → 알림 → "정확한 알림 허용"으로 사용자가 고를 때만 쓰고, 없으면 부정확 알람으로 동작해요.

### 배터리 최적화 예외

`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`는 `app/src/direct/AndroidManifest.xml`에만 있고, playRelease 병합 매니페스트에는 없어요(2026-12-01 확인). 선언할 것이 없어요.

### 그 밖의 권한 (playRelease 병합 매니페스트 기준)

| 권한 | 선언 | 메모 |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` | 없음 | 일반 권한 |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | 위 포그라운드 서비스 선언 | |
| `POST_NOTIFICATIONS` | 없음 | 첫 실행 안내 알림 단계에서 물어요 |
| `READ_CALENDAR`, `WRITE_CALENDAR` | 없음 | 위험 권한이라 실행 중 요청. 설정 → 캘린더 연동에서 기능을 켤 때만 물어요. Data safety의 캘린더 일정은 2항 |
| `SCHEDULE_EXACT_ALARM` | 없음 | 위 |
| `…youngmini.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | 없음 | androidx가 자동으로 넣는 서명 권한 |

쓰지 않는 것: 카메라 권한(사진 촬영은 카메라 앱에 맡김), 사진·동영상 권한(시스템 사진 선택기 사용, 그래서 사진·동영상 권한 선언 불필요), 위치, 연락처, 전체 파일 접근, `QUERY_ALL_PACKAGES`(`<queries>`는 Drive 문서 제공자 하나), 전체 화면 인텐트.

### 기기 및 네트워크 악용 정책

Codex 실행 파일(`libcodex.so`, `libcodex-modehost.so`)은 AAB 안에 들어 있고, 앱은 실행 코드를 내려받지 않아요. 정책이 막는 것은 Google Play 밖에서 dex·JAR·.so 같은 실행 코드를 받는 것과 Play 밖 방식의 자체 업데이트예요([answer/16273414](https://support.google.com/googleplay/android-developer/answer/16273414)). Play 빌드에는 GitHub 업데이트 확인·APK 받기 코드가 없어요(release dex에 `github.com` 문자열 없음, release.md "Play 빌드"). code-mode의 JS는 인터프리터 안에서만 돌아 예외에 해당해요. 비서가 받는 MIT PDF·eTL 파일은 실행 코드가 아니에요.

## 6. AI 생성 콘텐츠 정책 (결정: 메일 앱으로 보내기, 2026-12-01 구현)

### 정책

- 채팅이 앱의 중심인 "텍스트→텍스트 대화형 생성 AI 챗봇"은 대상이에요([answer/13985936](https://support.google.com/googleplay/android-developer/answer/13985936), [answer/14094294](https://support.google.com/googleplay/android-developer/answer/14094294)). 영민이는 비서와의 채팅이 핵심이고 이미지 생성 결과도 채팅에 붙어서 대상으로 봐야 해요("기존 기능을 AI로 돕는 생산성 앱" 예외에 기대기 어려워요).
- 요구: "Apps that generate content using AI **must** contain in-app user reporting or flagging features that allow users to report or flag offensive content to developers without needing to exit the app." 그리고 받은 신고를 필터링·관리에 쓰라고 해요(should).
- 개발자는 AI가 불쾌한 콘텐츠를 만들지 않도록 할 책임이 있어요. 영민이는 OpenAI 모델의 안전 장치에 기대고 있어요.

### 구현한 것 (2026-12-01, 1번 "메일 앱으로 보내기", direct·play 공통)

- **신고 아이콘**: 완료된 비서 답변 말풍선 아래 "전체 복사" 옆에 깃발 아이콘(글자 없음, 낭독 "답변 신고")과 말풍선의 접근성 동작 "답변 신고"(`chat/ChatComponents.kt` `MessageRow`). 답하는 중인 답에는 없어요.
- **신고 시트**(`chat/AnswerReportUi.kt` `AnswerReportSheet`, 앱 안 하단 시트): 사유 칩(불쾌하거나 해로움 / 위험한 안내 / 개인정보가 보임 / 사실과 다름 / 기타, 하나 골라야 보내기가 켜짐), 메모(선택, 500자), "내 질문도 함께 보내기"(기본 끔, 바로 앞 사용자 질문 500자와 첨부 개수만), 그리고 **보낼 내용 미리 보기**(받는 사람·제목·본문 전체). 본문은 사유, 메모, 그 답변 앞부분 1,500자, 앱 버전과 배포 경로(GitHub APK/Google Play), 답한 모델 ID(앱이 알 때만, 모르면 "자동 선택(이름 모름)"), 신고 시각(KST)이에요. eTL 토큰·다른 대화·파일 경로·첨부 내용·계정 이메일은 넣지 않고, 지금 eTL 토큰·API 키와 같은 값, Canvas 토큰 모양, `LogRedact`가 잡는 값(Bearer·JWT·sk- 키·URL 쿼리), 폰 안 절대 경로는 가려요.
- **보내기**: "메일로 보내기"가 `ACTION_SENDTO`(`mailto:parkym235@gmail.com?subject=…&body=…` + `EXTRA_SUBJECT`/`EXTRA_TEXT`, 받는 사람은 주소에만)로 이용자의 메일 앱을 열고, 토스트 "메일 앱에서 보내기를 누르면 신고가 전달돼요". 메일 앱이 없으면(`ActivityNotFoundException`) 같은 글(받는 사람·제목 포함)을 클립보드에 복사하고 주소와 "오픈채팅 열기"가 있는 안내 창(`ReportFallbackDialog`)을 띄워요. 어느 쪽이든 말풍선 아래에 "신고했어요"를 남기고(대화 JSON의 `reported`, 다시 열어도 유지) 답은 숨기지 않아요.
- **순수 로직**: `chat/AnswerReport.kt`(제목·본문 만들기, 자르기, 가리기, 질문 찾기)와 `chat/DevContact.kt`(주소 상수 `DevContact.EMAIL`, 오픈채팅 주소, `mailto:` 인코딩)는 android.* 없이 `AnswerReportTest`로 시험해요. 답한 모델 ID는 `CodexSession`이 답을 확정할 때 `Message.model`로 남겨요(대화 JSON `model`).
- **설정**: 앱 정보 → "건의사항 · 오류 제보" 창에 "메일 보내기"(같은 주소, 제목·앱 버전만 채움, 메일 앱이 없으면 주소 복사)를 "오픈채팅 열기" 옆에 더했어요.
- **문서**: 처리방침 1.8(2항 "답변 신고·문의 메일", 10항 메일), 4항 심사 안내·`docs/release.md` 심사 안내에 신고 방법 한 줄.
- **확인한 것**: 단위 테스트, 에뮬레이터(emulator-5554, direct debug)에서 아이콘·시트·미리 보기(라이트/다크)·질문 포함 체크·보내기 → Gmail이 열림(계정이 없어 환영 화면까지만)·메일 앱이 없을 때 복사·안내 창·"신고했어요" 저장. 실제 메일 앱(계정이 있는 Gmail, 삼성 이메일)에 받는 사람·제목·본문이 제대로 채워지는지는 아직 확인하지 못했어요.

### 검토한 방법(1번을 골랐어요)

모두 공통: 비서 답변 말풍선 아래(지금 "전체 복사" 아이콘 옆)에 "신고" 아이콘과 접근성 동작을 둬요. 누르면 앱 안 시트에서 사유(불쾌하거나 해로움 / 위험한 안내 / 개인정보가 보임 / 사실과 다름 / 기타)와 메모를 받고, **보낼 내용을 미리 보여 줘요**(그 답변 앞부분, 앱 버전, 모델 이름, 시각. 질문은 체크해야 포함). 보낸 뒤 말풍선에 "신고했어요"를 남기고, 답을 자동으로 숨기지는 않아요. 토큰·다른 대화는 넣지 않아요.

1. **메일 앱으로 보내기(서버 없음 규칙 유지, 구현 작음)**: 시트의 "보내기"가 `ACTION_SENDTO`(`mailto:` 스토어 연락처 메일, 제목·본문 채움)를 열어요. 사용자는 앱 안에서 신고를 시작하고, 메일 앱에서 보내기를 눌러요.
   - 장점: 개발자 서버·새 외부 전송이 없어요. 사용자가 보낼 내용을 직접 봐요.
   - 단점: 마지막 보내기가 메일 앱이라 "앱을 떠나지 않고"에 딱 맞는지 애매해요. 메일 앱이 없으면 2번으로 넘겨야 해요. 처리방침에 "신고 메일로 개발자가 받는 내용" 한 줄을 더해야 해요.
2. **복사 + 오픈채팅(지금 경로 재사용)**: 시트가 신고 글을 클립보드에 복사하고 오픈채팅을 열어요.
   - 장점: 구현이 가장 작고 지금 제보 창구 그대로예요.
   - 단점: 앱 밖, 카카오톡 필요, 사용자가 붙여 넣어야 해요. 정책 충족이 가장 약해서 단독으로는 권하지 않아요.
3. **앱 안에서 바로 전송**: 시트의 "보내기"가 개발자가 만든 외부 양식(예: Google Forms의 제출 주소)으로 HTTPS POST를 보내요.
   - 장점: 앱을 떠나지 않아 정책 문구에 가장 확실히 맞아요.
   - 단점: "서버 없음·외부 전송 최소" 규칙에 새 예외가 생겨요(개발자가 신고 내용을 실제로 받아요). 처리방침·CLAUDE.md 보안 규칙에 예외 넷을 적고, Data safety에 "개발자 수집(기타 인앱 메시지, 선택, 목적: 앱 기능)"을 더해야 해요. 양식 주소가 앱에 들어 있어 스팸을 받을 수 있어요.

정리: 1번(+메일 앱이 없을 때 복사·오픈채팅 안내)을 2026-12-01에 구현했어요. 심사가 "앱을 떠난다"를 이유로 거절하면 3번으로 옮기는 순서예요(그때는 처리방침·CLAUDE.md 보안 규칙·Data safety를 위 3번 설명대로 함께 고쳐야 해요).

## 7. 비공개 테스트 절차

새 개인 개발자 계정(2023-11-13 이후 생성)은 **비공개 테스트에 12명 이상이 14일 연속 참여**해야 프로덕션(정식 출시)을 신청할 수 있어요([answer/14151465](https://support.google.com/googleplay/android-developer/answer/14151465), 2026-11-30 확인). 내부 테스트는 세지 않아요. 14일 중간에 나갔다 다시 들어오면 그날부터 다시 세요.

### 순서

0. 계정 인증을 끝내요. 인증 전에는 앱 만들기나 출시가 막힐 수 있어요. 정확한 단계는 Play Console 안내를 따라요.
1. **앱 만들기**: 1항 표대로.
2. **대시보드의 "앱 설정" 할 일**: 스토어 등록정보(1항), 그래픽(9항), 스토어 설정(카테고리·연락처), 앱 콘텐츠 전부(2~5항). 하나라도 비면 출시를 검토에 보낼 수 없어요.
3. (권장) **내부 테스트**에 같은 AAB를 올려 본인 폰에 Play로 설치하고 비서가 답하는지 확인(0항).
4. **비공개 테스트 트랙**: 테스트 및 출시 → 테스트 → 비공개 테스트(Closed testing) → 트랙 관리(Manage track). 처음 만들어진 트랙(보통 "Alpha")을 그대로 써요.
5. **국가/지역**: 대한민국.
6. **테스터**: 테스터 탭에서
   - 이메일 목록 만들기(Create email list): 목록 이름(예: `youngmin-testers`)과 테스터가 폰 Play 스토어에 쓰는 구글 계정 주소. 목록당 2,000명까지예요. CSV는 BOM 없는 UTF-8, 한 줄에 하나.
   - 또는 Google 그룹(`…@googlegroups.com`): 사람을 더할 때 콘솔을 고치지 않아도 돼서 편해요. 그룹에 먼저 가입해야 참여할 수 있어요.
   - **피드백 URL 또는 이메일**: 참여 페이지에 보여요. `https://open.kakao.com/o/sR3ebBYi`(지금 제보 창구) 또는 스토어 연락처 메일 `parkym235@gmail.com`.
   - 참여 링크(공유 가능한 링크)를 복사하고 변경사항 저장. 링크는 출시가 "게시됨" 상태가 된 뒤에 열려요(처음엔 몇 시간 걸릴 수 있어요).
7. **새 버전 만들기(Create new release)**:
   - Play 앱 서명: 처음이면 "Google에서 생성한 키 사용"으로 계속(0항).
   - App bundle 올리기: `~/10_Projects/youngmin-files/releases/youngmin-play-v0.4.9.aab`. 올린 뒤 버전 코드 38, 버전 이름 0.4.9인지 봐요. 앞 버전(36·37)을 이미 올렸다면 0.4.9(38)를 같은 트랙에 새 버전으로 올려요.
   - 버전 이름(Release name): `0.4.9 (38)`
   - 출시 노트:

```
<ko-KR>
Google Play 첫 테스트 버전이에요.
- eTL 과제·공지·강의자료·성적을 비서에게 묻고, 파일을 폰에 바로 받아요.
- 마감·새 공지·성적·새 강의자료 알림, 내 일정, 시간표, 홈 화면 위젯
- 성적 통계, 학식 메뉴 알림, 시험 대비 PDF 만들기
- 서울대 계정이 없으면 '가상 eTL'로 둘러볼 수 있고, ChatGPT 계정 없이도 비서를 체험할 수 있어요.
비서를 제대로 쓰려면 본인 ChatGPT 계정 로그인이 필요해요. GitHub에서 받은 영민이와는 별개 앱이라 eTL 연결과 로그인을 다시 해야 해요. 서울대학교 공식 앱이 아니에요.
</ko-KR>
```

   (312자, 언어당 한도 500자)
   - 앞 버전이 이미 **출시됐으면** 그대로 두고 새 버전으로 0.4.9(38)를 올리고 아래 업데이트용 출시 노트를 써요(출시 전 초안이나 거절된 출시면 번들만 0.4.9로 바꾸고 위 노트 그대로).

```
<ko-KR>
- 가상 eTL에서 ChatGPT 계정 없이도 비서를 체험할 수 있어요. 로그인 화면의 'ChatGPT 없이 체험하기'를 누르면 정해 둔 질문 네 개에 기기 안에서 예시로 답해요.
- 홈 화면 학식 카드와 끼니 알림에 대표 코너 메뉴가 빠짐없이 나와요(두레미담 셀프코너, 302동 뷔페 등).
- '가상 eTL 끝내기' 뒤 앱이 첫 안내부터 다시 열려요.
- 가상 eTL에서 '지금 확인'을 누를 때마다 가상 마감·공지 알림이 와요.
- 첫 실행 안내의 버튼에 화면 읽기용 이름을 붙였어요.
</ko-KR>
```

   컴퓨터 사용 에이전트용 지시문 `~/10_Projects/youngmin-files/store/play-console-cua-prompt.md`와 직접 올릴 때 쓰는 복사용 정리 `~/10_Projects/youngmin-files/store/play-v0.4.9-upload.md`(둘 다 저장소 밖)도 0.4.9(38)·앱 액세스 새 안내로 맞췄어요.
8. **검토 보내기**: 다음 → 오류·경고 확인 → 저장 → 게시 개요(Publishing overview)에서 "변경사항 검토 보내기". 비공개 테스트도 정책 검토를 받아요. 기간은 정해져 있지 않아요. 거절되면 메일과 콘솔의 사유대로 고쳐 다시 보내요.
9. 게시되면 참여 링크를 테스터에게 보내요(아래 초대 문구). **12명보다 넉넉히(15~20명)** 모아요. 중간에 나가는 사람이 있어도 12명이 남게요.
10. 테스트 중 새 빌드는 versionCode를 올려 같은 트랙에 새 버전으로 올려요(테스터 참여 상태는 그대로예요). 버전 올림은 direct와 같이 써요(`docs/release.md`).
11. **14일 뒤 프로덕션 신청**: 대시보드 → "프로덕션 신청(Apply for production)". 아래 질문에 답해요.

### 프로덕션 신청 질문(초안, 테스트 뒤 실제 내용으로 채우기)

세 부분이에요. 대괄호는 테스트 결과로 채워요. 지어내서 쓰지 않아요.

**비공개 테스트에 대해**
- 테스터 모집이 얼마나 쉬웠나: "서울대 재학생인 지인·수업 동기 [N]명에게 카카오톡으로 참여 링크를 보내 모았어요. [어려웠던 점]"
- 테스터가 기능을 얼마나 썼나: "[eTL 연결 방식별 인원], 비서 질문·파일 받기·알림·내 일정·시간표 사용 [관찰한 내용]"
- 테스터 행동이 실제 사용과 비슷했나: "실제 수강 중인 과목으로 매일 마감 알림을 받고 과제·자료를 물었어요 [근거]"
- 받은 피드백 요약과 수집 방법: "앱 안 제보(설정 → 건의사항 · 오류 제보의 메일·오픈채팅)와 비서 답변 신고 메일로 받았어요. [주요 피드백, 받은 답변 신고 수와 처리]"

**앱에 대해**
- 대상 사용자: "서울대학교 eTL을 쓰는 대학생(만 18세 이상)"
- 앱의 가치: "흩어진 eTL 과제·공지·강의자료를 채팅 한 번으로 찾고 파일을 폰에 받으며, 마감·공지·성적 알림과 시간표를 한곳에서 챙겨요. 서버 없이 폰 안에서 돌고, AI는 학생 본인 ChatGPT 계정을 써서 무료예요."
- 첫해 예상 설치 수: [범위 고르기. 서울대 재학생 규모를 생각하면 작은 범위가 현실적이에요]

**출시 준비에 대해**
- 테스트로 바꾼 점: "[버전별로 고친 것]"
- 출시 준비가 됐다고 본 근거: "[테스트 기간 중 치명적 오류 없음, 단위 테스트 9xx개 통과, 기기 확인 항목 등]"

### 테스터 초대 문구

```
영민이(서울대 eTL 비서) Google Play 비공개 테스트에 참여해 주세요.

1. 폰에서 아래 링크를 열고 "테스터 되기"를 눌러 주세요.
   <참여 링크>
2. 같은 화면의 "Google Play에서 다운로드"로 설치해 주세요.
   제가 등록한 구글 계정(이 메일을 받은 계정)으로 Play 스토어에 로그인돼 있어야 해요.
3. 참여한 날부터 14일 동안 테스트에서 나가지 말아 주세요. 앱을 지우거나 "테스트 그만두기"를 누르지 말고, 가끔 열어서 써 주세요.
   Google 정책상 12명이 14일 연속 참여해야 정식 출시를 신청할 수 있어요.

알아 둘 것
- 비서와 대화하려면 본인 ChatGPT 계정으로 로그인해야 해요. 로그인하지 않아도 알림·내 일정·시간표는 쓸 수 있어요.
- GitHub에서 받은 영민이(APK)는 지우지 않아도 돼요. Play 판은 패키지 이름이 달라 별개 앱으로 깔려요. 대신 Play 판에서 eTL 연결과 ChatGPT 로그인을 다시 해야 하고, 둘 다 켜 두면 마감·공지 알림이 두 번 올 수 있어요. 테스트하는 동안 한쪽 알림을 꺼 두면 편해요.
- 테스트 버전에는 Play 스토어 리뷰를 쓸 수 없어요. 의견과 오류는 앱 설정 → 건의사항 · 오류 제보(또는 <피드백 채널>)로 보내 주세요.
- 서울대학교 공식 앱이 아니에요. Android 8.0 이상, 64비트(arm64) 폰에서만 설치돼요.
```

"GitHub 판을 지우지 않아도 된다"의 근거: direct는 `kr.snu.etlassistant.phase0`, play는 `io.github.manig235.youngmini`로 applicationId가 달라 따로 설치돼요(CLAUDE.md "Play 빌드", release.md). 콘텐츠 제공자 authority도 모두 `${applicationId}`로 시작해 충돌하지 않아요(병합 매니페스트 확인). 둘 다 설치하면 런처에 "영민이"가 두 개 보이고, 둘 다 캘린더 자동 넣기를 켜면 "영민이" 캘린더가 두 개 생길 수 있어요.

## 8. 사용자가 할 일 (순서대로)

1. [ ] Play Console 계정 인증 끝내기.
2. [x] 6항 AI 신고 방법 정하기·구현(1번 메일 앱으로 보내기, 2026-12-01).
   [x] 신고 기능이 든 AAB를 다시 만들기: 지금 올릴 것은 v0.4.8(37), 0항. 예전 `youngmin-play-v0.4.0.aab`(29)는 신고 기능이 없으니 올리지 않아요.
3. [ ] 가상 eTL 경로를 Play 빌드로 기기에서 확인(4항 1~6번).
4. [ ] 개인정보처리방침 URL 정하기(1항 끝). Play 빌드 차이 두 줄은 처리방침 1.8에 반영했어요.
5. [x] 스토어 연락처 이메일 정하기: `parkym235@gmail.com`(앱 안 신고·문의 메일과 같은 주소).
6. [ ] 앱 만들기 → 스토어 등록정보·카테고리·연락처 입력(1항).
7. [ ] 그래픽 올리기(9항).
8. [ ] 앱 콘텐츠: 개인정보처리방침, 광고, 앱 액세스(4항), 콘텐츠 등급, 타겟층, 데이터 보안(2항), 정부·금융·건강·뉴스, 광고 ID.
9. [ ] 내부 테스트에 AAB 올려 Play 설치로 비서 실행 확인(0항).
10. [ ] 포그라운드 서비스 영상 찍어 YouTube 일부 공개로 올리고 선언 작성(5항).
11. [ ] 테스터 15~20명 구글 계정 모으기 → 이메일 목록 또는 Google 그룹.
12. [ ] 비공개 테스트 트랙: 국가, 테스터, 피드백 채널, AAB, 출시 노트 → 검토 보내기(7항).
13. [ ] 게시되면 초대 문구와 참여 링크 보내기. 12명 이상이 참여한 날짜 기록.
14. [ ] 14일 연속 유지 확인 → 프로덕션 신청(7항 질문).

### 미해결 질문 (CLAUDE.md "미해결 질문"과 이번에 생긴 것)

- **SIWC 오픈소스 경로가 모바일 앱과 Play 스토어 배포에도 적용되는지.** OpenAI 문서는 오픈소스·기기 내 실행·무료 앱을 대상으로 하지만 모바일 적용 여부는 명시돼 있지 않아요. 정식 출시 전에 OpenAI에 확인해야 해요.
- **서울대 정보화본부: eTL API를 쓰는 앱을 배포해도 되는지.** Play에 올리면 공개 범위가 커지므로 정식 출시 전에 물어보는 것을 권해요.
- Codex app-server 프로토콜의 안정성과 버전 고정 전략(그대로).
- 심사자가 ChatGPT 계정 없이 "앱 액세스"를 통과시켜 줄지(4항 위험).
- AI 신고 기능을 메일 앱으로 넘기는 방식(신고 작성·미리 보기는 앱 안, 마지막 보내기는 메일 앱)이 "앱을 떠나지 않고"로 인정되는지(6항). 거절되면 6항 3번으로 옮겨요.

## 9. 스토어 그래픽

`~/10_Projects/youngmin-files/store/play-screenshots/`에 아이콘(`app-icon-512.png`)·그래픽 이미지(`feature-graphic-1024x500.png`)·스크린샷 8장(`01-welcome.png`~`08-home-dark.png`, 각 1080×1920)이 준비돼 있어요(0.4.0 Play 빌드·가상 eTL로 찍음, 넣을 칸과 남은 일은 그 폴더 `README.md`). 채팅 화면 스크린샷은 없어요(에뮬레이터에서 비서가 안 돌아서, 실제 폰에서 찍어 하나와 바꾸는 것을 권해요). 규격([answer/9866151](https://support.google.com/googleplay/android-developer/answer/9866151)):

| 자산 | 규격 |
|---|---|
| 앱 아이콘 | 512×512px, 32비트 PNG(알파 포함), 1MB 이하 |
| 그래픽 이미지(Feature graphic) | 1024×500px, JPEG 또는 24비트 PNG(알파 없음) |
| 휴대전화 스크린샷 | 2~8장, PNG 또는 JPEG, 장당 8MB 이하, 각 변 320~3,840px, 긴 변이 짧은 변의 2.3배 이하. 9:16 세로 권장. 추천 노출을 받으려면 1080px 이상 4장 이상(세로면 최소 1080×1920) |

- 스크린샷은 가상 eTL 화면으로 찍어 실제 이름·학번·성적·계정 이메일이 나오지 않게 해요.
- 아이콘·그래픽에 "무료", 순위, 서울대 로고, ChatGPT·OpenAI 로고를 넣지 않아요(메타데이터·사칭 정책).

## 확인하지 못한 것

- Play가 AAB로 만든 APK에서 Codex가 실제로 실행되는지(0항. bundletool로 만든 split의 `.so` 포함·`extractNativeLibs=true`는 확인했고, Play 설치본 실행은 내부 테스트로 확인).
- IARC 설문에 지금 AI 관련 질문이 있는지와 정확한 카테고리 이름(3항).
- Data safety 양식의 계정 만들기·데이터 삭제 질문의 정확한 문구와 선택지(2항).
- Codex가 `x-codex-installation-id`·`chatgpt-account-id`를 우리 설정(ephemeral, 사용 통계 끔)에서도 실제로 보내는지. 바이너리에 헤더 이름이 있는 것만 확인했어요(2항).
- API 키 방식으로 내장 모델이 도구를 부르는지(4항 대안).
- 가상 eTL 경로 중 비서가 필요한 부분(질문 4개, "일하는 중" 알림, 답변 신고 메일, 끝내기 뒤 ChatGPT 로그인 유지). 2026-12-02 S908N·Play 빌드 0.4.6 확인 때 ChatGPT 로그인이 안 돼 있었어요. 그날 본 것: 1~4번 화면·버튼, 내 일정·시간표·성적 통계, "지금 확인"의 마감 알림 2개, eTL 링크·캘린더 막힘, 끝내기 뒤 데이터 삭제는 됐어요. 안내문과 달랐던 곳 중 버튼 이름·홈으로 열림은 4항 안내문을 고쳤고, 공지 알림 없음·끝내기 뒤 앱이 닫히기만 함은 0.4.7에서 앱을 고쳤어요(아래).
- 0.4.7에서 고치고 같은 폰(Play release 빌드를 직접 덮어 설치)으로 본 것: "가상 eTL 끝내기" 뒤 약 0.35초 만에 환영 화면으로 스스로 다시 열림(두 번), 가상 모드 "지금 확인"을 누를 때마다 마감 2건·공지 3건, 캘린더 안내 토스트가 두 줄 안에 보임, 첫 실행 안내의 글자 버튼이 화면 구조에 이름과 함께 나옴. 못 본 것: TalkBack 실제 읽기, Android 9 미만의 다시 시작, Play에서 받은 설치본.
- 0.4.8 AAB는 폰에 깔아 보지 않았어요. 0.4.7에 더한 홈·알림 학식 메뉴 선택은 단위 테스트로만 확인했어요.
- 접근성: 첫 실행 안내 밖의 Montage 글자 버튼(`WantedTextButton`, 약 105곳)과 설정 화면 스위치는 아직 접근성 이름이 빠져 있어요(누르는 노드에 글자가 안 붙음). Play 사전 출시 보고서에서 지적될 수 있어요.
- 비공개 테스트 검토에 걸리는 시간.
- 답변 신고 메일이 실제 메일 앱(계정이 로그인된 Gmail, 삼성 이메일 등)에 받는 사람·제목·본문이 제대로 채워지는지, 줄바꿈과 한글이 깨지지 않는지(6항). 에뮬레이터에서는 계정 없는 Gmail이 열리는 것과 메일 앱이 없을 때의 복사·안내 창까지만 확인했어요.

## 참고 링크

- 대상 API 수준: https://support.google.com/googleplay/android-developer/answer/11926878 , https://developer.android.com/google/play/requirements/target-sdk
- Play 앱 서명: https://support.google.com/googleplay/android-developer/answer/9842756
- 앱 크기 한도: https://support.google.com/googleplay/android-developer/answer/9859372
- 스토어 등록정보 글자 수·연락처: https://support.google.com/googleplay/android-developer/answer/9859152
- 메타데이터 정책: https://support.google.com/googleplay/android-developer/answer/9898842
- 그래픽 규격: https://support.google.com/googleplay/android-developer/answer/9866151
- 데이터 보안 양식: https://support.google.com/googleplay/android-developer/answer/10787469
- 계정 삭제 요건: https://support.google.com/googleplay/android-developer/answer/13327111
- 콘텐츠 등급: https://support.google.com/googleplay/android-developer/answer/188189 , https://support.google.com/googleplay/android-developer/answer/9898843
- 타겟층: https://support.google.com/googleplay/android-developer/answer/9867159
- 심사자 로그인 정보: https://support.google.com/googleplay/android-developer/answer/15748846
- 포그라운드 서비스 선언: https://support.google.com/googleplay/android-developer/answer/13392821
- 권한 정책(정확한 알람 포함): https://support.google.com/googleplay/android-developer/answer/9888170
- 기기 및 네트워크 악용: https://support.google.com/googleplay/android-developer/answer/16273414
- AI 생성 콘텐츠: https://support.google.com/googleplay/android-developer/answer/13985936 , https://support.google.com/googleplay/android-developer/answer/14094294
- 비공개 테스트 설정: https://support.google.com/googleplay/android-developer/answer/9845334
- 새 개인 계정 테스트 요건: https://support.google.com/googleplay/android-developer/answer/14151465
- OpenAI 이용약관(계정 공유 금지, 연령): https://openai.com/policies/terms-of-use/

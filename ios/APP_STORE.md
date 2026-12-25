# App Store 정식 제출 준비 (iOS "영민이")

App Store Connect에 넣을 값과 그렇게 고른 이유를 모았어요. 화면 조작은 컴퓨터 사용 에이전트 지시문 `~/10_Projects/youngmin-files/store/app-store-cua-prompt.md`가 이 문서의 값을 그대로 써요. Play 쪽 같은 문서는 `docs/play-console.md`, 개인정보 레이블 원본은 `ios/Docs/privacy-labels.md`, 배포 절차는 `ios/DISTRIBUTION.md`예요.
Apple 쪽 사실은 2026-12-02에 developer.apple.com에서 확인했고(맨 아래 근거), 확인하지 못한 것은 "확인 못 함"으로 적었어요.

## 0. 제출할 빌드 (결정됨)

| 항목 | 값 |
|---|---|
| 빌드 | **0.3.3 (1018.1)**. `iOS TestFlight` 실행 [46866594705](https://github.com/manig235/ETLAssistant/actions/runs/46866594705)(실행 번호 18), 커밋 `0c8077b`, 2026-12-02 11:15Z 업로드. 체험용 비서("ChatGPT 없이 체험하기")와 개인정보 매니페스트 고객 지원 포함. 업로드 경고 1개(90725: 2027년 4월부터 iOS 27 SDK로 빌드해야 함, 지금 제출에는 영향 없음) |
| 확인 | iOS CI 통과(실행 [46862871209](https://github.com/manig235/ETLAssistant/actions/runs/46862871209), 커밋 `39f90fe`; 빌드 커밋까지 iOS 파일 변경 없음). **실제 기기 확인 전(사용자 확인 필요)**: TestFlight로 iPhone·iPad에 받아 체험용 비서 네 질문과 가상 eTL 흐름을 본 뒤 내요 |
| 기기 | iPhone + iPad(`TARGETED_DEVICE_FAMILY = 1,2`), iOS 17.0 이상 |
| 번들 ID | `io.github.manig235.youngmini` (+ `.widgets`, `.share`) |
| 예전 후보 | 0.3.3 (1017.1, 실행 #17, 커밋 `7dcbe8a`). 실제 기기에서 확인했지만 체험용 비서가 없어요 |

App Store Connect에는 다른 TestFlight 빌드(실행 #7~#13)도 있을 수 있어요. **1018.1만** 고르고 나머지(1017.1 포함)는 건드리지 않아요. 1010.1까지는 아이폰 전용이에요.

## 1. 앱 정보 (App Information)

| 칸 | 값 | 이유 |
|---|---|---|
| 이름 | `영민이` (레코드의 이름 그대로, 바꾸지 않음) | 런처·앱 안 이름과 같아요. 이름은 심사 제출 전까지 고칠 수 있어요. 레코드 이름이 다르면 사용자에게 보고 |
| 부제(30자) | `eTL 과제·공지·강의자료 학습 비서` (20자) | Play 이름의 "eTL 학습 비서"를 부제로. 서울대·ChatGPT는 공식 관계처럼 보일 수 있어 이름·부제에 넣지 않아요 |
| 기본 언어 | 한국어 | 앱 화면이 한국어뿐이에요 |
| 카테고리 | 기본 **교육(Education)**, 보조 **생산성(Productivity)** | Play와 같은 판단(사용자가 학생, 기능 대부분이 수업). 보조는 알림·일정·위젯 |
| 콘텐츠 권한 | "타사 콘텐츠를 포함·표시·접근함" **예** → 권리 확인 체크는 **사용자 결정** | 이용자 본인 토큰으로 eTL 자료(교수 강의자료 등)를 보여 주고, MIT OpenCourseWare(CC BY-NC-SA, 출처 표시)와 생협 식단 공개 페이지를 읽어요. 체크는 개발자 명의의 법적 진술이라 사용자가 정해요 |
| 사용권 계약(EULA) | Apple 표준 EULA(기본값, 손대지 않음) | 오픈소스(Apache 2.0)라 별도 EULA가 필요 없어요 |
| 연령 등급 | 아래 | |

### 연령 등급 (Age Rating)

새 설문(2025~2026년 개편: In-App Controls, Capabilities, Mature Themes, Medical or Wellness, Sexuality or Nudity, Violence, Chance-Based Activities, 2026-11-16부터 Shared Location·Dating and Relationships)의 **모든 문항 "아니요(No)" / "없음(None)"**이에요. 근거는 Apple 정의(근거 4):

| 문항 | 답 | 이유 |
|---|---|---|
| Parental Controls, Age Assurance | 아니요 | 보호자 제어·나이 확인 기능 없음 |
| Unrestricted Web Access | **아니요** | "앱 안에서 아무 웹페이지나 탐색"이 아니에요. 앱 안 웹뷰는 서울대 로그인 시트(snu.ac.kr만)이고, ChatGPT 로그인은 시스템 인증 시트, 그 밖 링크는 Safari로 열어요(SFSafariViewController 없음) |
| User-Generated Content | 아니요 | Apple 정의는 "사용자가 만든 콘텐츠의 폭넓은 배포". 대화는 그 기기 안에만 있고 다른 사용자에게 퍼지지 않아요 |
| Messaging and Chat | **아니요** | 정의가 "사용자끼리 직접 소통". AI 비서와의 채팅은 사용자 간 소통이 아니에요 |
| Social Media, Shared Location, Advertising | 아니요 | 없음 |
| Mature Themes, Medical or Wellness, Sexuality or Nudity, Violence, Chance-Based Activities 전부 | 없음/아니요 | 앱이 그런 콘텐츠를 담지 않아요. 학식 메뉴는 식단 조언이 아니에요 |

계산 등급은 **4+**가 나와요. 다음 단계 "Age Categories and Override"에서 **Override to Higher Age Rating → 13+**로 올려요(2026-12-02 사용자 결정).
- 비서 기능은 ChatGPT 계정이 필요하고 OpenAI 이용약관 최소 나이가 13세예요(이번에 OpenAI 약관을 다시 확인하지는 못함). AI 답변은 OpenAI 필터를 거치지만 내용을 앱이 정하지 않아요.
- 다른 선택: 그대로 4+(Apple 계산값), 16+(처리방침 9항 "만 14세 미만 대상 아님"까지 덮음). 18+는 권하지 않아요(성인 콘텐츠가 없고 Play 타깃 연령 18+와 뜻이 달라요).
- 한국 등급(All/12+/15+/19+)은 설문 답으로 정해지고 위 답이면 "All"이에요. Override가 한국 표시에 어떻게 반영되는지는 Apple 문서에 없어요(확인 못 함).
- AI·챗봇 전용 문항은 Apple 문서에서 찾지 못했어요. 화면에 그런 문항이 나오면 멈추고 사용자에게 물어요.

## 2. 가격 및 사용 가능 여부 (Pricing and Availability)

| 칸 | 값 |
|---|---|
| 가격 | 무료(Free) |
| 국가·지역 | **대한민국만**(2026-12-02 사용자 결정) |
| 배포 방법 | 공개(Public) |
| Apple silicon Mac에서 사용 | **끔**("Make this app available" 해제) |
| Apple Vision Pro에서 사용 | 같은 칸이 있으면 **끔** |
| 사전 주문 | 안 함 |

국가: Play도 정식 출시 국가는 아직 정하지 않았고 비공개 테스트는 대한민국만이에요. 대한민국만이면 (1) EU 디지털서비스법(DSA) 판매자(trader) 신고가 필요 없고 (2) 중국 본토의 AI 서비스 신고·허가 문제를 피해요. 해외 유학생·교환학생도 서울대 eTL을 쓰므로 넓히고 싶으면 중국 본토는 빼요. EU를 넣으면 DSA 판매자 여부를 사용자가 답해야 해요.
Mac·Vision Pro: 아이폰·아이패드 앱은 손대지 않으면 Apple silicon Mac App Store에 나와요(Apple 문서는 해제를 opt-out으로 설명). 내장 Codex·백그라운드 갱신·위젯을 Mac·Vision Pro에서 시험하지 않았으니 꺼요. Vision Pro 쪽 기본값은 문서를 직접 확인하지 못했어요.

## 3. 앱 개인정보 보호 (App Privacy)

### Apple의 "수집"과 앱 안 Codex

Apple 정의: 기기 밖으로 보내서 **개발자 또는 제3자 파트너**가 실시간 처리에 필요한 시간보다 오래 볼 수 있게 하는 것이 "수집"이에요. 제3자 파트너에는 개발자가 앱에 넣은 다른 회사 코드(SDK 등)가 들어가요. 기기 안에서만 처리하는 데이터는 수집이 아니에요.
영민이는 OpenAI의 Codex 엔진(오픈소스)을 앱에 넣었고, 이 엔진이 질문·첨부·비서가 읽은 eTL 내용을 OpenAI로 보내며 OpenAI는 자기 방침대로 보관해요. "이용자가 고른 서비스에 본인 계정으로 보내는 클라이언트일 뿐"이라고 보고 "수집 안 함"을 고를 여지도 있지만, 지침 5.1.2(i)가 제3자 AI로 가는 데이터를 분명히 밝히라고 하므로 **수집으로 선언하는 쪽이 보수적**이에요. 2026-11-26 사용자 결정("가장 보수적으로, 애매하면 선언")대로 선언해요.
- 사용자와 연결(Linked): 전부 **예**(모든 전송이 본인 ChatGPT 계정·eTL 토큰으로 인증돼요).
- 추적(Tracking): 전부 **아니요**(다른 회사 데이터와 합치거나 광고·데이터 브로커에 넘기지 않음, IDFA·ATT 없음, 매니페스트 `NSPrivacyTracking = false`).

### 첫 질문과 URL

- 개인정보처리방침 URL: `https://github.com/manig235/ETLAssistant/blob/main/ios/Youngmin/Resources/privacy-policy.md` (공개 저장소, 로그인 없이 열림, iOS판 1.9)
- 사용자 개인정보 선택 URL(선택): 비워 둠
- "이 앱에서 데이터를 수집합니까?" → **예**

### 데이터 유형 (14개)

| App Store Connect 항목 | 목적 | 무엇이 어디로 |
|---|---|---|
| 사용자 콘텐츠 → 기타 사용자 콘텐츠 | 앱 기능, 기타 목적 | 채팅 질문, 첨부 문서, 비서가 읽은 eTL 내용, 켰을 때 비서가 읽은 캘린더 일정, 내 마감·메모 → OpenAI |
| 사용자 콘텐츠 → 사진 또는 비디오 | 앱 기능, 기타 목적 | 첨부한 사진(다시 인코딩해 위치 메타데이터 제거), eTL 이미지 → OpenAI |
| 사용자 콘텐츠 → 이메일 또는 문자 메시지 | 앱 기능, 기타 목적 | 요청하면 비서가 eTL 받은편지함(쪽지)·게시판 글을 읽어 OpenAI로 |
| 검색 기록 | 앱 기능, 기타 목적 | 파일·게시판 검색어 → eTL, 대화를 통해 OpenAI |
| 기타 데이터 → 기타 데이터 유형 | 앱 기능, 기타 목적 | 학업 정보(수강 과목, 점수, 제출 여부, 시간표) → OpenAI |
| 연락처 정보 → 이름 | 앱 기능 | eTL 프로필 이름(비서가 읽으면 OpenAI로) |
| 연락처 정보 → 이메일 주소 | 앱 기능 | ChatGPT 계정 이메일, eTL 프로필 이메일, 신고 메일의 보낸 사람 주소 |
| 식별자 → 사용자 ID | 앱 기능 | ChatGPT 계정 ID, eTL 사용자 ID·로그인 ID |
| 식별자 → 기기 ID | 앱 기능, 분석 | 설치마다 만든 임의 ID(Codex 설치 ID) → OpenAI. IDFA·IDFV 아님 |
| 사용 데이터 → 제품 상호작용 | 앱 기능, 분석 | 대화·턴 ID, 고른 모델, 도구 호출 → OpenAI |
| 사용 데이터 → 기타 사용 데이터 | 앱 기능, 분석 | 요청 수·토큰 사용량 → OpenAI |
| 진단 → 성능 데이터 | 앱 기능, 분석 | 요청 시각 정보 → OpenAI |
| 진단 → 기타 진단 데이터 | 앱 기능, 분석 | User-Agent(OS·버전), 요청 ID → OpenAI·서울대 |
| 사용자 콘텐츠 → 고객 지원 | 앱 기능 | 답변 신고·문의 메일(이용자가 메일 작성 화면에서 직접 보냄) → 개발자 |

모두 Linked 예, Tracking 아니요. "기타 목적"은 OpenAI가 이용자의 ChatGPT 데이터 설정에 따라 대화를 모델 개선에 쓸 수 있어서, "분석"은 OpenAI가 요청 메타데이터를 서비스 분석에 쓸 수 있어서 넣었어요(`ios/Docs/privacy-labels.md`). 선언하지 않는 것(충돌 데이터, 위치, 오디오, 연락처, 건강·금융·구매, 민감 정보, 브라우징 기록, 광고 데이터 등)과 이유도 그 문서에 있어요.

**고객 지원은 앱 안 답변 신고·문의 메일 때문에 넣어요.** 빌드 1018.1부터는 `PrivacyInfo.xcprivacy`와 `privacy-labels.md`도 고객 지원(`NSPrivacyCollectedDataTypeCustomerSupport`, 앱 기능, Linked)을 포함해 14개예요(예전 후보 1017.1은 13개). 신고 메일은 Apple의 선택 공개 조건 네 가지(추적·광고 아님, 드물고 선택적, 앱 화면에서 이용자가 매번 직접 보냄, 보낸 사람 계정이 작성 화면에 보임)를 대체로 만족해 빼도 된다고 볼 수 있지만, 개발자가 메일을 받아 보관하므로 "애매하면 선언" 원칙대로 넣어요.

### Play 데이터 보안 답과 다른 점

| 다른 점 | 이유 |
|---|---|
| Play의 캘린더 일정·파일 및 문서·기타 인앱 메시지·기타 사용자 생성 콘텐츠 | Apple에는 그 항목이 없어 "기타 사용자 콘텐츠" 하나로 들어가요 |
| Play의 개인 정보 → 기타 정보(학업 정보) | Apple "기타 데이터 유형" |
| iOS는 이메일 또는 문자 메시지·검색 기록·사용 데이터·진단을 선언, Play는 안 함 | 앱 동작은 같고 **판단 기준이 달라요.** iOS는 2026-11-26 "가장 보수적으로" 결정으로 OpenAI가 받을 수 있는 요청 메타데이터까지 넣었고, Play(2026-11-30)는 개인과 연결된 주요 유형만 넣었어요. iOS 쪽이 보수적이에요. 맞추려면 Play에 웹·앱 검색 기록과 앱 정보 및 성능을 더하는 쪽이 안전해요(이번 범위 밖) |
| 목적: iOS는 기타 목적·분석을 더함, Play는 앱 기능만 | 위와 같은 기준 차이 |
| Play의 "공유" | Apple에는 공유 질문이 없고 "추적"만 있어요(아니요) |
| 고객 지원 | Play에는 그런 유형이 없고 신고 내용은 이미 선언한 유형에 들어가 답이 그대로예요(play-console.md "신고 메일"). Apple은 전용 유형이 있어 넣어요 |
| 백업 | iOS는 UserDefaults 정보가 iCloud·컴퓨터 백업에 들어가요(처리방침 5항). Apple 백업은 개발자 수집이 아니라 레이블에는 영향이 없어요 |

### 처리방침과 어긋났던 곳 (2026-12-02 처리방침 1.9에서 고침)

- 처리방침 6항은 "내 마감·보강·휴강 … 추가·수정·삭제는 앱 확인 창에서 승인해야 실행"이라고 하지만, 이 빌드(커밋 `a43d3e6` 포함)는 2026-11-30 결정대로 **추가는 기본 자동(한 턴 5개까지)**이고 수정·삭제만 확인 창이에요. 설정 → 학습 데이터의 가상 eTL 안내 글("내 일정 변경도 승인한 뒤")도 같아요.
- 처리방침 8항은 카메라 권한을 요청하지 않는다고 하지만, 앱에는 사진 찍어 첨부하기(`ChatCameraPicker`)와 `NSCameraUsageDescription`이 있어요.
- 처리방침 URL은 GitHub `main`의 파일이라 스토어 링크는 바로 맞아져요. **2026-12-02에 처리방침 1.9로 위 두 곳을 고쳤어요**(앱에 묶인 사본은 빌드 1018.1부터).

## 4. 버전 페이지 (iOS 앱 0.3.3)

버전 번호가 `1.0` 등으로 만들어져 있으면 `0.3.3`으로 바꿔요(빌드의 버전과 같아야 빌드를 고를 수 있는 것으로 알지만 확인 못 함). "이번 버전의 새로운 기능"은 첫 버전에는 없어요.

### 프로모션 텍스트 (170자 이내, 102자)

```
eTL을 쓰는 학생을 위한 무료 학습 비서예요. 마감·공지·강의자료를 채팅으로 물어보고, 마감 알림과 시간표도 한곳에서 챙겨요. 서울대 계정이 없으면 가상 eTL로 둘러볼 수 있어요.
```

### 설명 (4000자 이내, 1,499자)

Play 설명을 iOS에 맞췄어요: 파일 앱의 영민이 폴더, 공유하기, 잠금 화면 위젯, API 키, 백그라운드 새로 고침에 따른 지연, "공식 Codex" 대신 "오픈소스 Codex 엔진"(iOS는 소스에서 빌드), 개발자가 받는 신고·문의 메일.

```
영민이는 서울대학교 eTL(Canvas)을 쓰는 학생을 위한 학습 비서예요. 채팅으로 물어보면 eTL에서 과제·공지·강의자료·성적을 찾아 알려 주고, 필요한 파일은 파일 앱의 영민이 폴더에 바로 받아 줘요.

※ 서울대학교가 만들거나 운영하는 공식 앱이 아니에요.

■ 비서에게 이렇게 물어보세요
- "이번 주 마감 과제 알려줘": 모든 과목의 마감과 제출 여부를 한 번에 보여 줘요.
- "최근 강의자료 받아서 요약해줘": 파일을 받아 PDF·워드·파워포인트·한글(hwp)·엑셀 내용을 읽고 정리해요.
- "최근 과제가 제대로 제출됐는지 확인해줘": 제출 파일과 시각을 점검해요.
- "기말고사 대비 정리 PDF 만들어줘": 강의계획서와 강의자료로 범위를 잡고, 공개된 MIT OpenCourseWare 기출을 출처와 함께 참고해 PDF로 만들어요.
- 강의계획서, 과목 게시판 글, 수업 시간과 강의실도 물어볼 수 있어요.
- "다음 주 수요일 7시 스터디 일정 넣어줘"처럼 부탁하면 기기 안의 내 일정에 넣어요.
- 다른 앱에서 공유하기로 파일이나 사진을 보내 물어볼 수 있어요.

■ 알림과 일정
- 마감 임박, 새 공지, 새 과제, 성적, 새 강의자료 알림(과목마다 끄기 가능). 새 정보 확인은 iOS의 백그라운드 앱 새로 고침에 따라 늦을 수 있어요.
- 과제를 내면 빠진 파일이나 형식 문제가 없는지 자동으로 점검
- 내 일정: eTL 마감과 직접 넣은 마감·시험을 한곳에
- 시간표(보강·휴강 반영)와 홈 화면·잠금 화면 위젯
- 성적 통계: 공개된 평균·분포로 내 점수가 어디쯤인지 어림
- 학식 메뉴 알림(서울대 생협 식단)
- 원하면 캘린더 앱에 마감을 넣어요

■ 필요한 것
- eTL 연결: 앱 안에서 서울대 로그인으로 연결하거나, eTL 설정에서 만든 액세스 토큰을 붙여 넣어요.
- 비서 기능: 본인의 ChatGPT 계정으로 로그인해요(OpenAI API 키도 쓸 수 있어요). 앱 안에 OpenAI의 오픈소스 Codex 엔진이 들어 있고, 비서는 본인 계정으로 동작해요. 로그인하지 않아도 알림·일정·시간표는 쓸 수 있어요.
- 연세대 LearnUs·KAIST KLMS도 첫 화면에서 학교를 골라 쓸 수 있어요(게시판·강의계획서·학식은 서울대만).
- 서울대 계정이 없으면 첫 화면에서 서울대학교를 고른 뒤 "가상 eTL로 테스트하기"로 가상 과목을 둘러볼 수 있어요.
- 앱 화면은 한국어예요.

■ 개인정보
- 개발자는 서버를 운영하지 않아요. 개발자가 받는 것은 이용자가 메일로 직접 보낸 신고·문의뿐이에요.
- eTL 토큰과 로그인 정보는 기기의 키체인에 저장하고, eTL 토큰은 서울대 eTL에만 보내요.
- 비서에게 한 질문, 첨부한 사진·파일, 비서가 이용자를 위해 eTL에서 읽은 내용은 본인 ChatGPT 계정으로 OpenAI에 전송돼요.
- eTL에 글을 쓰거나 과제를 제출하지 않아요.
- 광고, 분석 도구, 결제가 없어요.

■ 무료 · 오픈소스
영민이는 무료이고 소스 코드가 공개되어 있어요(Apache License 2.0).
https://github.com/manig235/ETLAssistant

문의와 오류 제보: 앱 설정 → 앱 정보 → 건의사항 · 오류 제보
```

### 키워드 (100바이트 이내, 97바이트)

```
마감알림,시간표,대학생,학식메뉴,시험공부,성적통계,과제관리,강의요약
```

Apple 규칙: 100**바이트**(한글 한 글자 3바이트), 키워드마다 **2글자 초과**, 앱 이름·회사 이름과 겹치지 않게, 다른 앱·회사 이름 금지. 그래서 "마감"·"공지" 같은 두 글자 낱말, 부제에 이미 있는 eTL·과제·공지·강의자료·학습·비서, 서울대·SNU·Canvas·ChatGPT는 넣지 않았어요(서울대는 설명에 "공식 앱이 아니에요"와 함께만).

### URL·저작권·연락처

| 칸 | 값 |
|---|---|
| 지원 URL(필수) | `https://github.com/manig235/ETLAssistant/blob/main/ios/Youngmin/Resources/privacy-policy.md` |
| 마케팅 URL(선택) | `https://github.com/manig235/ETLAssistant` |
| 저작권(필수) | `2026 <저작권자 이름>` **사용자가 채움** (Apple 형식: 연도 + 권리자, © 기호는 자동) |

지원 URL은 "실제 연락처로 이어져야" 해요. 지금 공개된 페이지 중 연락처(10항: 메일 `parkym235@gmail.com`, 오픈채팅)가 있는 것은 처리방침뿐이라 그것을 써요. 이슈 페이지에는 메일 주소가 없어요. 연락처·사용법만 담은 지원 페이지(예: GitHub Pages)를 따로 두는 편이 낫고, 만들지는 사용자 결정이에요.

### 영어 현지화

**넣지 않아요(권장).** 앱 화면이 한국어뿐이고 권장 국가가 대한민국뿐이라 영어 설명은 앱을 오해하게 할 수 있어요. 국가를 넓히면 Play의 영어 설명(`docs/play-console.md` "영어판")을 "phone"→"device"로 고쳐 쓰면 돼요. 심사 메모는 언어 상관없이 영어로 써요.

## 5. 스크린샷

Apple 규격(근거 1): **iPhone은 Dynamic Island 6.3"(1206×2622 또는 1179×2556) 한 장 이상이 필수**, iPad를 지원하면 **13" iPad(2064×2752, 2752×2064, 2048×2732, 2732×2048) 한 장 이상이 필수**, 크기마다 1~10장, PNG·JPEG, 알파 채널 없음. 11" iPad는 13"을 줄여 써요.
같은 페이지의 6.5"(1284×2778/1242×2688) 칸에는 "6.9"(Dynamic Island 대형) 스크린샷이 없으면 필수"라는 글도 있어 서로 어긋나요. App Store Connect가 6.9"·6.5" 칸을 요구하면 지금 가진 것으로는 못 채워요(아래).

`~/10_Projects/youngmin-files/store/app-store-screenshots/`에 넣은 것(모두 빌드와 같은 커밋 `7dcbe8a`의 `iOS` 실행 46730044719 시뮬레이터 화면, RGB·알파 없음, 하나씩 눈으로 확인):

| 폴더 | 파일(올릴 순서) | 크기 |
|---|---|---|
| `iphone-6.3/` | `01-home`, `02-chat`, `03-schedule`, `04-timetable`, `05-notifications`, `06-welcome` | 1206×2622 (iPhone 17 Pro) |
| `ipad-13/` | `01-home-portrait`, `02-chat-landscape`, `03-schedule-landscape`, `04-timetable-landscape` | 2064×2752 / 2752×2064 |

**판단: 첫 제출에는 쓸 만해요. 다만 가장 좋은 스토어 화면은 아니에요.**
- 화면은 디버그 빌드의 샘플 데이터(가짜 과목·과제, 예시 답변)예요. 실제 앱 화면·글꼴 그대로이고 개인정보는 없어요. 예시 답변은 비서가 실제로 하는 일(마감 정리·파일 받기)과 같아 "앱이 하는 일을 보여 줌" 요건에는 맞는다고 봐요.
- 약점: 아이폰 채팅 화면은 답변 중간에서 잘렸고 "폰에서 지워진 파일이에요 · 다시 받기" 카드가 보여요. 날짜가 화면마다 조금 어긋나요(일정의 "내일 · 12/2" 등). 아이폰 환영 화면은 안내 문단이 잘렸고 제목 "개발자는 개인정보를 수집하지 않아요"가 개인정보 레이블의 "수집" 목록과 엇갈려 보일 수 있어 맨 뒤에 두었어요(빼도 돼요).
- 뺀 것: 설정·위젯 안내(글뿐), 성적 통계(빈 화면), 다크 채팅(중복), iPad 환영 화면(디버그 전용 "샘플 데이터로 둘러보기" 링크가 보임).
- **더 좋게 하려면** 사용자가 실제 기기에서 가상 eTL + 실제 비서 답변으로 찍어 바꾸는 것을 권해요. 아이폰 17 Pro(6.3")에서 찍으면 그대로 1206×2622예요.
- **6.9"(1320×2868 등)·6.5" 원본은 없어요.** 늘려서 만들지 않았어요. 요구되면 iPhone 17 Pro Max(또는 같은 크기 시뮬레이터)로 따로 찍어야 해요.

## 6. 빌드

버전 페이지 "빌드" → **0.3.3 (1018.1)** 추가. Info.plist에 `ITSAppUsesNonExemptEncryption = false`가 있어 수출 규정 질문은 나오지 않아야 해요(HTTPS·OS 암호 기능만 사용, `ios/DISTRIBUTION.md`). 질문이 나오면 답하지 말고 사용자에게 보여요.

## 7. 앱 심사 정보 (App Review Information)

| 칸 | 값 |
|---|---|
| 로그인 필요(Sign-in required) | **해제(권장, 선택)** |
| 연락처 이름·전화(+82…)·이메일 | **사용자가 채움**(심사팀만 봄, 공개 안 됨) |
| 메모 | 아래 영어 글(3,839바이트, 한도 4,000바이트) |
| 첨부 | 없음(원하면 가상 eTL 흐름 화면 녹화를 붙이면 계정 없는 심사자에게 도움이 돼요) |

로그인 필요 칸: 체크하면 "만료되지 않는 데모 계정 아이디·비밀번호"를 넣어야 해요. 영민이는 자체 계정이 없고, 가상 eTL은 로그인이 필요 없고, AI는 심사자 본인 ChatGPT 계정(OpenAI 계정이라 개발자가 줄 수 없음)이라 넣을 계정이 없어요. 그래서 해제하고 메모로 설명해요. TestFlight 심사 메모(`TESTFLIGHT_REVIEW_NOTES.txt`)와 같은 방식이에요.

메모는 지금 코드로 다시 확인해 고쳤어요(2026-12-02, 체험용 비서). 빌드 1018.1(체험용 비서 포함, 실제 기기 확인 전) 기준이에요:
- **첫 화면은 학교 고르기예요(2026-12-06, 모든 판).** 서울대학교를 고르고 "다음"을 눌러야 가상 eTL/실제 eTL 고르기가 나와요(연세대·KAIST는 가상 eTL 없이 바로 실제 로그인). 메모 1항에 이 순서를 넣었어요.
- **가상 eTL은 첫 실행 안내를 건너뛰어요.** 가상 토큰이 처음부터 있어서(`TokenStore`, `OnboardingLogic.shouldSkip`) 데이터 고르기 → 곧바로 홈이에요. 예전 메모의 "시작하기 → eTL 단계 다음 → 로그인 → 알림 → 학식 → 비서 시작하기"는 이 모드에서 나오지 않아요(UI 시험 `testFakeEtlWithoutSchoolCredentials`도 곧바로 채팅 화면을 기대). 그래서 로그인·체험은 설정 → ChatGPT 계정에서 해요.
- **ChatGPT 없이 체험하기(체험용 비서)를 더했어요.** 심사자에게 ChatGPT 계정이 없어도 네 질문을 앱의 진짜 도구로 가상 자료에 돌려 답해요(OpenAI 전송 없음, Android `docs/release.md` "심사용 가상 eTL"과 같은 질문·문구). 버튼은 가상 eTL의 설정 → ChatGPT 계정과 첫 실행 안내 로그인 단계("처음 안내 다시 보기")에 있어요.
- 추가는 기본 자동(한 턴 5개), 수정·삭제는 확인 창("변경 승인"/"취소")이에요(`WritePolicy.defaultMode`). 글쓰기 제출 확인 예시는 바이트 한도 때문에 뺐어요. iOS에는 Android의 가상 모드 "지금 확인" 다시 보내기가 없어 넣지 않았어요.

```
Youngmin (영민이) is an unofficial, free, open-source study assistant for students of Seoul National University who use eTL (Canvas). The UI is Korean only. The app has no account system of its own and no developer server. Please review with the built-in virtual eTL data; no university account is needed.

1. Enter virtual eTL
On first launch, tap "서울대학교" (Seoul National University) and "다음" (Next), then tap "가상 eTL로 테스트하기" (Test with virtual eTL). (Yonsei/KAIST need real logins.) The virtual connection is preset, so the app opens on Home with a "가상 eTL" banner at the top. Courses, assignments, announcements, timetable and sample files are synthetic and stored on the device; the app does not contact university servers.
If the app was set to real eTL before: Settings (gear icon) > "학습 데이터" > "가상 eTL로 전환 예약", fully close the app and reopen it.

2. Choose how the assistant answers: Settings > "ChatGPT 계정"
A. No ChatGPT account: tap "ChatGPT 없이 체험하기" (Try without ChatGPT). The assistant then runs only on the device, sends nothing to OpenAI, and answers the four questions in 3A with predetermined example answers. The banner says "ChatGPT 없이 체험 중".
B. ChatGPT: tap "브라우저로 로그인" (Sign in using browser) and sign in on OpenAI's page with your own ChatGPT account (needs internet and Codex access; models and limits depend on the account). An OpenAI API key also works (Settings > "OpenAI API 키 (고급)"). We cannot provide ChatGPT credentials; they are personal OpenAI accounts. Signing in ends the trial.

3. Ask in the "영민이에게 물어보기" box on Home
A. Without ChatGPT (also the example questions in a new chat). Each runs the app's real tools on the virtual data, so dates, titles, counts and file locations come from the results; only the wording is prewritten. Answers carry the label "체험용 예시 답변" (Example answer for trial). Other questions get this list.
- "이번 주 마감 알려줘" (What is due this week?)
- "회로이론 강의자료 받아서 요약해줘" (Download and summarize the Circuit Theory lecture file): saves the sample PDF as a file card, reads and summarizes it.
- "시험 공지 보고 내 일정에 넣어줘" (Add the exam announcement to my schedule): adds the exam to menu > "내 일정" and logs a line in the chat.
- "회로이론 모의고사 PDF 만들어줘" (Make a Circuit Theory mock exam PDF): makes a PDF on the device.
B. With ChatGPT, for example:
- "수강 과목과 앞으로 7일 마감, 누락 과제를 알려줘." Lists courses, deadlines and missing work through the app's tools.
- "내일 오후 6시까지 가상 복습 일정을 추가해줘." Up to 5 new items per reply are added without asking and shown as a line in the chat. Then "방금 추가한 복습 일정을 삭제해줘." Edits and deletions always ask: "변경 승인" (Approve) or "취소" (Cancel).
While an answer runs, the send button becomes a stop button.

4. Disclosure and reporting
The first screen states that, with ChatGPT, questions, attachments and the eTL information the assistant reads are sent to OpenAI under the user's own account. Every finished answer, trial answers included, has a flag icon ("답변 신고"): a prefilled email to the developer that the user sends from the mail composer (or copied text without a mail account). The assistant only reads eTL and never submits or posts to it. Virtual mode does not use the real calendar or widget data. Our App Privacy answers are conservative: data the embedded OpenAI Codex engine sends to OpenAI under the user's account is declared as collected, although the developer runs no server.

5. Reset
Settings > "학습 데이터" > "가상 데이터 초기화 예약", then fully close and reopen the app. This clears virtual conversations, files, schedule entries and the trial setting, and keeps the ChatGPT sign-in.
```

## 8. 수출 규정·광고 식별자·출시

| 항목 | 값 |
|---|---|
| 수출 규정 | 빌드의 `ITSAppUsesNonExemptEncryption = false`로 처리. 질문이 나오면 멈춤 |
| 광고 식별자(IDFA) | 쓰지 않음. 묻는 칸이 나오면 "아니요" |
| 버전 출시 | **수동 출시(Manual)** 권장. 승인 뒤 "개발자 출시 대기"에서 사용자가 직접 출시 |
| 단계적 출시 | 업데이트에만 있는 기능이라 첫 버전에는 해당 없음 |
| 접근성 레이블(Accessibility) | 비워 둠. 아직 자발적이고, 선언하려면 그 기능으로 주요 작업을 모두 할 수 있어야 해서 따로 점검이 필요해요 |

## 9. 한국·지역별 선언 (모두 사용자 결정)

- **한국 전자상거래법 정보(Business → Agreements → Compliance → Korean Law, Account Holder·Admin만).** Apple 문서: 한국에 사는 개인·단체는 상품 페이지에 표시할 신원 정보를 Apple이 수집·확인해야 하고, 개인은 이메일과 사업자등록번호(BRN)를 넣어요. 유료 앱 계약을 맺지 않은 경우 BRN은 "표시하고 싶으면" 넣을 수 있다고만 적혀 있고, 무료 앱을 내는 개인 개발자가 꼭 해야 하는지와 기한·불이익은 문서에 없어요. 앱 제출 흐름 밖의 계정 단위 화면이라 에이전트는 들어가지 않고, 화면이 요구하면 멈춰요. 넣는다면 공개될 이메일은 `parkym235@gmail.com`이 맞는지 사용자가 정해요.
- **EU 디지털서비스법 판매자(trader) 여부**: EU에 배포할 때만 묻는 질문이에요. 대한민국만이면 해당 없음. 묻는 화면이 나오면 멈춰요.
- **한국 게임 등급 분류 번호(RCN)**: Apple 문서상 시뮬레이션 도박이 잦거나 강한 앱 등에만 필요해요. 해당 없음. 다른 지역 규정·허가 질문이 나오면 멈춰요.
- **콘텐츠 권한 체크(1항)**와 **국가(2항)**, **저작권 문구(4항)**도 사용자가 정해요.

## 10. 심사 위험

- **2.1(a) 데모 모드**: 지침은 데모 계정 대신 내장 데모 모드를 쓰려면 "Apple의 사전 승인"이 필요하다고 해요. 가상 eTL은 학교 계정을 대신하는 것이라 이 문장에 걸릴 수 있어요. 사전 승인을 받지 않았어요(`DISTRIBUTION.md`). 거절되면 Resolution Center에서 "학교 계정은 개발자가 만들 수 없고, 앱 기능은 가상 eTL에서 모두 동작한다"로 답해요.
- **심사자 ChatGPT 계정**: 심사자에게 Codex를 쓸 수 있는 ChatGPT 계정이 없으면 진짜 비서 답변은 못 봐요. 빌드 1018.1부터는 "ChatGPT 없이 체험하기"로 정해 둔 네 질문을 계정 없이 볼 수 있어요(답은 미리 쓴 문장 + 앱 도구 결과). API 키 경로도 메모에 적었어요. 개발자가 OpenAI 계정 정보를 건네는 것은 하지 않아요.
- **5.1.2(i) 제3자 AI 동의**: "제3자 AI로 개인 데이터를 보낼 때 분명히 밝히고 명시적 허락을 받아야" 해요. 환영 화면·데이터 고르기 화면이 OpenAI 전송을 밝히고 이용자가 직접 ChatGPT에 로그인하지만, 따로 "동의" 버튼은 없어요. 지적받으면 첫 전송 전 동의 화면을 넣은 빌드가 필요해요.
- **2.5.2·4.7 코드 실행**: 내장 Codex의 code mode는 모델이 만든 JS를 앱 안 QuickJS에서 돌려 앱 자신의 도구만 불러요(파일·네트워크 API 없음, 앱 기능을 바꾸지 않음). 실행 코드를 내려받지는 않아요. 문제 삼으면 이 설명으로 답해요.
- **4.8 Apple로 로그인**: 앱 자체 계정이 없고 eTL(교육 계정)·ChatGPT(특정 외부 서비스의 클라이언트) 로그인뿐이라 예외에 해당한다고 봐요.
- **1.2·4.7 AI 답변 신고**: 답변마다 깃발 신고가 있어요.
- **환영 화면 제목** "개발자는 개인정보를 수집하지 않아요"와 개인정보 레이블의 "수집" 목록이 엇갈려 보일 수 있어요. 메모 4항에서 설명했어요.

## 11. 확인하지 못한 것

- App Store Connect의 실제 상태: 레코드 이름·기본 언어, 1018.1이 처리 완료되어 고를 수 있는지, 다른 빌드 목록, 버전 번호를 0.3.3으로 바꿔야 하는지.
- 아이폰 스크린샷: 6.3"만으로 되는지, 6.9"/6.5"를 요구하는지(Apple 페이지 안에서 어긋남).
- 연령 등급 설문의 한국어 화면 문구, Override가 한국 등급 표시에 주는 영향, AI 관련 문항 유무.
- 개인 무료 앱 개발자에게 한국 전자상거래법 정보 입력이 필수인지.
- Apple Vision Pro 공개 기본값과 해제 위치.
- 데모 모드 사전 승인 절차, 심사자의 ChatGPT·Codex 사용 가능 여부, 5.1.2(i)를 지금 안내로 충족하는지, code mode에 대한 심사 판단.
- OpenAI 이용약관의 최소 나이(이번에 다시 보지 않음).
- 지원 URL로 처리방침 페이지가 한국 법상 연락처 요건(Apple 문구: 법이 요구하면 주소·메일·전화)을 채우는지.
- 스크린샷의 앱 화면은 디버그 빌드 샘플이라 Release 빌드 화면과 글자 하나하나까지 같은지는 비교하지 않았어요(디버그 전용 링크가 보이는 iPad 환영 화면은 뺐어요).

## 근거 (2026-12-02 확인)

1. 스크린샷 규격: https://developer.apple.com/help/app-store-connect/reference/app-information/screenshot-specifications
2. 버전 정보(프로모션 170자, 설명 4000자, 키워드 100바이트·2글자 초과, 지원 URL, 저작권, 심사 메모 4000바이트, 데모 계정, 출시 방식): https://developer.apple.com/help/app-store-connect/reference/app-information/platform-version-information
3. 앱 정보(이름 2~30자, 부제 30자, 콘텐츠 권한, EULA, 처리방침 URL, DSA, 한국 RCN): https://developer.apple.com/help/app-store-connect/reference/app-information/app-information
4. 연령 등급 값·정의(한국 등급 포함): https://developer.apple.com/help/app-store-connect/reference/app-information/age-ratings-values-and-definitions , 설정 절차(Override): https://developer.apple.com/help/app-store-connect/manage-app-information/set-an-app-age-rating
5. 연령 등급 개편 소식: https://developer.apple.com/news/upcoming-requirements?id=07242025a , https://developer.apple.com/news?id=tlur8uvi , https://developer.apple.com/news/?id=yxkh08us
6. 개인정보 레이블(수집·제3자 파트너·선택 공개·데이터 유형·목적): https://developer.apple.com/app-store/app-privacy-details/
7. 심사 지침(1.2, 2.1(a), 2.5.2, 4.7, 4.8, 5.1.1(v), 5.1.2(i)): https://developer.apple.com/app-store/review/guidelines/
8. 한국 전자상거래법 정보: https://developer.apple.com/help/app-store-connect/manage-compliance-information/manage-korea-compliance-information
9. Apple silicon Mac 공개: https://developer.apple.com/help/app-store-connect/manage-your-apps-availability/manage-availability-of-iphone-and-ipad-apps-on-macs-with-apple-silicon
10. 접근성 레이블(자발적): https://developer.apple.com/help/app-store-connect/manage-app-accessibility/overview-of-accessibility-nutrition-labels

# 서강대학교 eClass (ILOS) — 2026-12-19, Android · 2026-12-20, iOS

서강대 eClass(`https://cyber.sogang.ac.kr`, 같은 서버가 `eclass.sogang.ac.kr`로도 보임)는 Canvas도 Moodle도 아닌 **ILOS**(Xinics LMS, `*.acl` 화면)다.
API가 없어 앱이 eClass 화면(HTML·JSON 조각)을 읽어 Canvas 모양으로 바꿔 준다. iOS 이식은 이 문서를 따른다.

근거: 서강대 학생이 브라우저에서 돌린 골격 보고서 두 개(값은 지운 태그·class·폼 칸 이름 구조, `~/10_Projects/youngmin-files/notes/사캠v2.txt`, inbox 2026-12-19)와
익명 요청(로그인 화면·만료 응답·인증서). **실제 계정으로 앱을 돌려 본 적은 없다**(아래 "확인 안 된 것").

## 코드

| 파일 | 하는 일 |
|---|---|
| `etl/IlosLogin.kt` | 로그인 화면 규칙(`CookieLoginSite`): 시작 주소, 착지 판정, 쿠키 읽을 주소, sogang.ac.kr 판정 |
| `etl/IlosParse.kt` | 순수(android.* 없음): 화면 조각 읽기, 세션 끝 판정, 날짜, 안정 ID, Canvas 모양 JSON |
| `etl/IlosBackend.kt` | `EtlBackend`: Canvas `/api/v1/…` 경로를 받아 ILOS 요청으로 바꿈, 허용 표, 세션·직렬화, 기억, 요청 상한 |
| `onboarding/KoreaLoginActivity.kt` | 고려대·서강대 공용 웹 로그인 화면(`School.current.cookieSite`) |
| `res/xml/network_security_config.xml`, `res/raw/sectigo_public_server_ca_ov_r36.pem` | 빠진 중간 인증서 |
| 시험 `SogangSchoolTest` | 조각은 보고서 골격을 따라 손으로 만든 것 |

`School.SOGANG`: id `sogang`, 이름 "서강대학교 eClass", 엠블럼 "SG", `cookieLogin`(고려대처럼 세션 쿠키), `canvasApi = false`(Moodle처럼 응답기 학교),
숨긴 도구는 연세대와 같음(`etl_get`·게시판·강의계획서·학식), `meal = false`, `newFileAlerts = false`. 가상 eTL은 서울대 전용 그대로.

## 로그인

- 앱 안 WebView: 시작 `https://cyber.sogang.ac.kr/ilos/main/member/login_form.acl`(폼은 `/ilos/lo/login.acl`로 POST, saint.sogang.ac.kr 링크 있음).
- sogang.ac.kr과 하위 도메인의 https만 화면 안에서, 그 밖 https는 브라우저, 그 밖 스킴은 막음(`EtlLoginLogic.navigation`). 저장소 지우기·dirty 표시는 고려대와 같다.
- 착지: `https://cyber.sogang.ac.kr/ilos/main/main_form.acl`(포트·userinfo 없음). eclass 호스트로 돌아오면 착지로 보지 않는다(쿠키가 호스트별이라).
- 쿠키는 `CookieManager.getCookie(MAIN_URL)`로 읽는다. **`JSESSIONID`가 `Path=/ilos`라 origin만 주면 빠진다.**
- 확인: `EtlTokenCheck.verifyAndSave` → `users/self` → 응답기가 메인 화면을 받아 세션을 확인. 저장은 `TokenStore.schoolStore`(별칭 `sogang_cookie_key`).
- 서버가 `Set-Cookie`로 값을 바꾸면 세션의 쿠키 묶음에 합치고 `IlosBackend.onCookieChange`가 저장값을 바꾼다(`SchoolMode`).

## 요청 허용 표 (CLAUDE.md 보안 규칙 "eTL에는 GET만"의 예외 셋)

ILOS는 조회에도 POST를 쓴다. `IlosBackend.allowed(method, path, fields)`만 통과한 요청을 보낸다.

| 방식 | 경로 | 보내는 칸 | 쓰는 곳 |
|---|---|---|---|
| GET | `/ilos/main/main_form.acl` | – | 과목 목록, 세션 확인 |
| POST | `/ilos/cls/st/co/eclass_room2.acl` | `KJKEY`, `returnData=json`, `returnURI=/ilos/cls/st/submain/submain_form.acl`, `encoding=utf-8` | 강의실 들어가기(서버의 "지금 과목"을 바꿈) |
| POST | `/ilos/cls/st/activity/activity_list.acl` | `encoding` | 주차별 학습 활동 |
| GET | `/ilos/cls/st/activity/activity_form.acl` | – | 목록이 비었는데 "없음" 표시도 없을 때 화면을 한 번 열고 다시 |
| POST | `/ilos/cls/st/notice/notice_list.acl` | `display=20`, `SCH_VALUE=`, `ODR=`, `encoding` | 공지 목록 첫 쪽 |
| GET | `/ilos/cls/st/notice/notice_list_form.acl` | – | 위와 같은 재시도 |
| POST | `/ilos/cls/st/notice/notice_view_pop.acl` | `ARTL_NUM`, `encoding` | 공지 본문 |
| GET | `/ilos/cls/st/report/report_view_form.acl?RT_SEQ=…&encoding=utf-8` | – | 과제 기간·배점·설명·첨부 칸 |
| GET | `/ilos/cls/st/lecture_material/lecture_material_view_form.acl?ARTL_NUM=…` | – | **추측 경로**: 강의자료 첨부 칸. 실패하면 그 세션 동안 강의자료는 건너뜀 |
| POST | `/ilos/cls/st/co/efile_list.acl` | `ud`, `ky`, `pf_st_flag`, `CONTENT_SEQ`, (`TURNITIN_SEQ`), `encoding` | 첨부 목록 |
| GET | `/ilos/co/efile_download.acl?FILE_SEQ&CONTENT_SEQ&ky&ud&pf_st_flag` | – | 파일 받기 |

막는 것: 표에 없는 경로·방식·칸 전부, 그리고 표에 있어도 경로에 `insert update delete save write submit regist upload modify remove confirm continue send reply fwd autosave logout login msg message cmmt mark check`가 들어가면 거절(이중 장치).
특히 `/ilos/co/activity_continue_update.acl`(학습 시간 유지 핑), `notice_confirm.acl`(읽음 표시), 쪽지·댓글은 보내지 않는다.
쿠키는 `https://cyber.sogang.ac.kr/` 아래로만(`HttpTransport`가 확인), 리다이렉트는 따라가지 않고(파일 받기만 같은 호스트·허용 표 안에서 최대 `EtlClient.MAX_REDIRECTS`번), 다른 호스트로 가면 멈춘다.

## 세션 끝

`IlosParse.sessionEnded`: (1) 3xx가 로그인 화면·`/ilos/lo/`·saint로 감, (2) 본문이 `window.top.location.href="/ilos/main/member/login_form.acl"` 스크립트
(익명 GET 메인 실측: `alert("접속이 종료 되었습니다. 다시 로그인 하세요.")` 354바이트, POST는 같은 스크립트 영어 문구), (3) JSON `messageCode: "E_NOSESSION"`(익명 POST eclass_room2 실측).
→ `EtlAuthException`("다시 로그인") → 고려대와 같은 다시 로그인 알림 경로. 메시지에 쿠키를 넣지 않는다. 강의실 들어가기의 다른 `isError`는 `forbidden`(권한 없음, 토큰 문제 아님).

## 세션과 직렬화

ILOS는 상태가 있다: `eclass_room2.acl`이 서버 세션의 "지금 과목"을 바꾸고 활동·공지·첨부 화면은 그 과목 기준이다.
그래서 한 쿠키(세션)에 잠금 하나를 두고 "들어가기 → 그 과목 요청들"을 잠금 안에서 묶는다(`inCourse`). 같은 과목에 60초 안이면 다시 들어가지 않는다.
한 프로세스에는 세션 기억 하나만(쿠키가 바뀌면 새로). 비서 도구와 알림 확인이 동시에 돌아도 과목이 섞이지 않는다.

## 화면 → Canvas

| Canvas 경로 | ILOS |
|---|---|
| `users/self`, `users/self/profile` | 메인 화면(세션 확인), `{id:0, name:null}` |
| `courses` | 메인 `div.term_wrap` 안 `a.sub_open[kj][kj_year][kj_term]`: 이름 `div.card_title`(없으면 `title`), 코드 `div.card_info`, 학기 = `kj_year` + (`p.container_subtitle`의 학기 낱말, 없으면 `kj_term` 1/2/3·S/4·W) → "2026년 2학기"(`EtlLogic.termRank`가 읽는 모양) |
| `courses/{id}/assignments`, `…/{aid}`, `…/submissions/self` | 활동 목록의 `report*` 활동 + 과제 보기 화면 |
| `announcements`, `courses/{id}/discussion_topics[/{id}]` | 공지 목록 첫 쪽(20개) + 최근 본문 최대 5개 |
| `courses/{id}/files[?search_term]`, `files/{id}`, `courses/{id}/files/{id}` | 첨부가 있는 활동(강의자료·과제) 최대 12개의 첨부 목록 |
| `calendar_events`, `upcoming_events`, `folders`, `modules`, `tabs` | 빈 목록 |
| 그 밖 | `http-404` "서강대학교 eClass에서 지원하지 않는 경로예요"(다른 호스트로 넘기지 않음) |

**ID**: 숫자 12자리 이하는 그대로, 아니면(`KJKEY` 등) `1e13 + SHA-256 앞 40비트` → 2^53 안(code-mode JS 정수).

**활동**(`activity_list`): `a.activity` id `class_menu_<종류>_<번호>`(번호가 숫자가 아니면 `onclick="viewActivityPage('종류','번호',…)"`의 둘째 인자), 제목 `div.activity_title`(class `unread` = 안 읽음), 주차 class `week_N`,
첨부 수 `div.activity_attach_container div.file` 글자. **제출 = class에 `not_submit`이 없고 `div.submit_check`가 있음**(추정). Canvas `submission`: `workflow_state` submitted/unsubmitted, `submitted_at` null, 첨부 키 없음(제출 점검 알림이 오탐하지 않게), `submission_types ["online_upload"]`.

**과제 보기**(`report_view_form`): `table.bbsview`의 `th`/`td` 줄. 라벨에 마감·종료·기한 → 그 칸 마지막 날짜가 마감, "기간"에 날짜 둘 이상 → 시작~마감, "시작" → 시작, 배점·만점 → 점수,
"지각"·late 줄은 건너뜀. 제목 `div.view_title`, 설명 첫 `div.editor_content`(제출 내용 칸 앞). 첨부 칸 인자(`ud ky pf_st_flag CONTENT_SEQ TURNITIN_SEQ`)는 숨은 input, 없으면 스크립트의 `키 : "값"`에서 **첫 번째** 값(`[A-Za-z0-9_.@-]`만, `CONTENT_SEQ` 필수).
날짜: `YYYY.MM.DD`·`-`·`/`·"YYYY년 M월 D일" 다음 24자 안의 `H:MM`(오전/오후/AM/PM), 시각 없으면 그날 23:59:59 KST.

**공지**: 목록 `button.board_list_wrap[data-num]`, 제목 `div.board_title`, 미리보기 `div.board_text`, 날짜 `div.reg_info`, 안 읽음 `div.is_read.unread`; "없음"은 `empty_content`/`list_error_msg`/등록된 글이 없. 본문 `notice_view_pop`: `div.view_title`, `bbsview`의 작성자·작성일, `div.editor_content`.
**본문을 열면 eClass 조회수·읽음이 바뀔 수 있다**(확인 안 됨; `notice_confirm.acl`은 부르지 않는다). 그래서 한 번에 5개까지만 연다. 안 연 공지는 `message` = 미리보기, `body_opened: false`.

**첨부**(`efile_list`): `a[href*=/ilos/co/efile_download.acl]`을 경로별로 묶어 `a.file_down` 글자를 이름으로, 부모의 `span.file_size`("2.1MB")를 `size_text`로(`size`는 null → 받기의 크기 비교 생략), ID = `FILE_SEQ`.
받기: 그 파일의 과목에 들어간 뒤 GET. `text/html`이 오면 앞 64KB를 보고 세션 끝·`alert(`·`history.back`이면 파일로 저장하지 않는다.

## 요청 수와 기억 (백그라운드)

- `IlosBackend` 인스턴스마다 요청 **40번** 상한(`EtlClient(token)` 하나 = 도구 호출 하나·확인 작업의 한 조회). 넘으면 `EtlException("budget")` → 그 과목만 실패 경로(기존 기록 유지).
- 과목 묶음(들어가기 + 활동 + 공지 목록)은 프로세스 메모리에 5분, 첨부 목록 30분.
- 과제 마감은 prefs `ilos_cache`(`rt:{RT_SEQ}` → `{"due","at"}`, 600개 넘으면 오래된 100개 지움)에 남겨, 24시간 안에 읽었거나 마감이 아직 안 지났으면 보기 화면을 다시 열지 않는다. eTL 연결 해제·학교 바꾸기가 지운다.
- 서강대는 `canvasApi = false`라 15분 가벼운 확인(`ActivityCheck`)을 쓰지 않고 Moodle 학교처럼 **한 시간에 한 번 전체 확인**. 평소 한 번 ≈ 메인 1 + 과목당 3(새 과제가 있으면 +1씩). 새 강의자료 알림(4시간마다 과목별 파일 목록)은 끔.

## TLS

cyber·eclass 두 호스트 모두 서버 인증서(`*.sogang.ac.kr`)만 보내고 중간 인증서를 빼먹는다(`openssl verify` 21, curl 60).
중간 인증서 **Sectigo Public Server Authentication CA OV R36**(발급자 Sectigo Public Server Authentication Root R46, 2021-03-22 ~ 2036-03-21,
SHA-256 `65:42:D1:76:BE:D5:0F:19:3C:0C:E2:97:AE:44:EC:D8:A0:A8:6B:EC:2E:DE:68:27:69:34:40:59:B4:E7:85:30`, 인증서 AIA `http://crt.sectigo.com/SectigoPublicServerAuthenticationCAOVR36.crt`)를
`network_security_config`의 두 호스트 `domain-config`에만 시스템 기준과 함께 신뢰 기준으로 넣었다. 나머지는 시스템 기준·평문 금지 그대로.
WebView(Chrome)는 AIA로 중간 인증서를 받아 와 이 설정 없이도 열리는 것으로 알려져 있다(기기 확인 전). 서버 인증서가 다른 중간 CA로 바뀌면 앱 요청이 실패하므로 그때 파일을 바꾼다.
iOS는 `IlosTrust`(아래 "iOS")가 같은 인증서를 두 호스트의 신뢰 평가에만 보충한다.

## iOS (2026-12-20, 0.4.2)

같은 규칙·같은 기대값을 Swift로 옮겼다. CI 빌드·실제 계정 확인 전.

| 파일 | 하는 일 |
|---|---|
| `ETLKit/IlosLogin.swift` | 로그인 규칙(`IlosLogin`: 시작 주소·착지·sogang.ac.kr 판정)과 `IlosTrust`(빠진 중간 인증서를 PEM 본문 문자열로 넣음) |
| `ETLKit/IlosParse.swift` | Kotlin `IlosParse`와 같음(HTML은 `MoodleBoard.Html`, 날짜는 `IlosParse.DateTime`) |
| `ETLKit/IlosBackend.swift` | 응답기(async). 세션 잠금은 `AsyncSemaphore(1)` + `@TaskLocal` 보유자라 같은 작업 안에서 다시 잡을 수 있다. 전송은 `IlosTransport`(시험에서 바꿈) |
| `Youngmin/UI/Onboarding/EtlLoginSheet.swift` | 고려대 시트를 학교별로(`IlosLogin.navigation`·`isLanding`, 쿠키는 `MAIN_URL`로 읽음) |
| 시험 `ETLKitTests/SogangIlosTests.swift`, `AssistantKitTests/AgentsMoodleTests.sogangDropsApiPathsAndNamesIlos` | Android 조각·경우 그대로(Swift Testing, 정적 상태 때문에 `.serialized`) |

- `EtlClient`: 서강대면 `ilos`(응답기)에만 가고 `cookieAuth`는 끈다(쿠키를 Canvas 헤더로 쓰지 않는다). `responder`(Moodle·ILOS)면 서울대 eTL 연결을 열지 않는다.
- `School.canvasApi`(서울대·고려대): 공지 경로 링크·위젯 과제 링크·지난 시험 공지 채우기·비서 지침의 `eTL API 경로` 절·새 강의자료 알림을 가른다.
- 쿠키 저장 키는 Keychain `sogang_session_blob`. 서버가 쿠키를 바꾸면 `IlosBackend.onCookieChange` 기본값이 **저장값이 있을 때만** 바꿔 쓴다(연결 해제 뒤 늦은 응답이 되살리지 않게).
- 과제 마감 기록은 UserDefaults `ilos_cache`(iOS 백업에 들어감), `EtlDisconnect.clearCaches`(연결 해제·학교 바꾸기)가 지운다.
- 도구 결과의 쿠키 가리기는 `EtlClient.secrets`(쿠키 전체 + 8자 이상 값, 고려대에도 적용).
- TLS: `URLSession` 대리자와 로그인 시트의 `WKNavigationDelegate` 모두 `IlosTrust.evaluate`. 시스템 평가가 통과하면 기본 처리, 실패하면 서버 묶음 + 넣은 중간 인증서로
  새 신뢰 객체를 만들어 기본 SSL 정책(호스트 이름)·시스템 루트로 평가하고 통과할 때만 서버 신뢰로 답한다. 신뢰 기준(anchor)은 바꾸지 않는다. 두 호스트 밖은 기본 처리.
  **WKWebView가 이 답을 받는지, ATS가 막지 않는지는 실기기 확인 전**(WebKit이 AIA로 스스로 받으면 이 경로는 돌지 않는다).
- iOS에는 한 시간 확인이 없어 백그라운드 갱신·앱을 열 때 확인이 같은 요청 상한을 쓴다.

## 확인 안 된 것 (실제 계정 필요)

위험한 추측 순:
1. 강의자료 보기 경로 `lecture_material_view_form.acl?ARTL_NUM=`(본 적 없음) — 틀리면 `etl_files`에 과제 첨부만 나온다.
2. 제출 판정(`not_submit` 없음 + `submit_check` 있음) — 보고서에서 `submit_check`가 완료 표시처럼 보였을 뿐.
3. 과제 마감 라벨(보고서에는 22~23자·36자 날짜 줄만 있고 라벨 글자는 없었다) — 마감을 못 읽으면 과제가 마감 없이 나온다.
4. 첨부 인자를 스크립트 첫 값에서 뽑기(과제 화면에 제출용 첨부 칸이 따로 있으면 다른 묶음을 잡을 수 있음).
5. 공지 목록 `display`/`SCH_VALUE`/`ODR` 값(빈 값·20은 추측)과 폼 없이 `activity_list`가 오는지.
6. `kj_term` 코드 뜻(1/2 외 계절학기 값), 학기 낱말이 `container_subtitle`에 있는지.
7. 로그인 착지가 늘 cyber 호스트인지(eclass로 오면 연결이 끝나지 않는다), saint 통합 로그인 경로.
8. 세션 수명, 한 시간 확인이 세션을 이어 가는지, `Set-Cookie`로 `JSESSIONID`가 바뀌는지.
9. 파일 받기 응답(바로 파일인지, 리다이렉트인지, 파일명 헤더), 공지 본문을 열면 읽음 처리되는지.
10. 할 일(`todo_list.acl`)은 빈 응답만 봐서 쓰지 않는다. 캘린더(`main_calendar_data1`)도 인자를 몰라 쓰지 않는다.

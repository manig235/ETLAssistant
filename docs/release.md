# 배포(GitHub Release)와 업데이트 알림

2026-11-22 사용자 결정: 업데이트가 잦아서 APK를 GitHub Release로 올리고, 영민이가 직접 새 버전을 확인해 알린다(Obtainium은 쓰지 않는다).

## 0.6.5 (2026-12-09)

0.6.4 다음의 GitHub APK이자 Play AAB(versionCode 45). Windows는 이번 배포에 넣지 않았다(Windows 백엔드 빌드 파일에 공용 파일 추가만 있음).

- 마감 1시간 전 미제출 다시 알림(3a173c2): 아직 안 낸 eTL 과제·내 마감(시험 제외)을 1시간 전에 고정 문구로 한 번 더. 방식은 일반 알림 / 알람 소리(방해 금지 무시) / 끔, 키 없음 = 일반. 첫 실행 안내 알림 단계·기존 사용자는 채팅 열 때 한 번·설정 → 알림. 같은 과제의 1시간 안 기본 마감 알림과 겹치지 않는다.
- 내일 아침 수업 알람 확인(0ab76b7, 41745e1): 다음 날 오전 수업 전에 시계 앱 알람이 없으면 전날 21시에 알림(기본 켬), "{시각} 알람 만들기" 버튼. 기기 확인 뒤 삼성 Find My Mobile·캘린더 제공자 알람은 기상 알람으로 치지 않고, 버튼을 누르면 알림을 닫고 지난 시각이면 버튼을 뺀다.
- 학교 공개 공지 새 글 알림(a6f0b89): 서울대 모드에서 설정 → 학교 공지로 고른 공개 게시판(서울대 일반공지, 공과대학, 원자핵·조선해양·항공우주공학과) 첫 쪽만 게시판마다 3시간에 한 번 읽어 새 글을 알린다(처음은 기준선, 키워드 선택, 제목 날짜로 "신청 기간/일정" 한 줄, 누르면 외부 브라우저). 기본 아무것도 안 고름. 외부 접속 예외 넷, 처리방침 2.5.
- 기기 간 연동(d64d527, d060d83): 사용자가 고른 파일 하나로 내 일정·시간표·설정을 기기끼리 맞춘다(서버·OAuth 없음, 키별 늦은 쪽 승, 묘비 30일). 설정 → 기기 간 연동, 첫 실행 안내 "이미 영민이를 써봤어요". 1시간 전 다시 알림 방식·아침 수업 알람 확인·학교 공지 게시판/키워드도 맞춘다. 가상 eTL에서는 막고 학교 바꾸기·가상 eTL 끝내기가 연동 설정도 지운다. 처리방침 2.5, `docs/sync.md`.
- 내 마감 기본 시각을 23:59 대신 지금의 다음 정시로(d81d373, 편집 창·비서가 날짜만 준 경우).
- 지우거나 완료한 내 마감, 제출된 eTL 과제의 마감 알림을 닫는다(41745e1).
- 이번 학기 시험 일정 정리하기(b586cce): 첫 실행 안내 완료 화면·홈 카드(학기별 완료/닫기, eTL 없음·체험용 비서면 숨김). 누르면 새 대화에 정해진 요청을 보내고, 비서가 공지(최대 120일)를 보고 `my_deadline_add_batch`(최대 30개)로 쓰기 권한과 관계없이 늘 목록 확인 창 하나를 거쳐 체크한 것만 넣는다(화면이 없으면 알림).
- 단위 테스트 1218개 중 1216개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 기기 간 연동(실제 드라이브 파일·두 기기), 학교 공지 실제 게시판 알림, 1시간 전 다시 알림(알람 소리 포함), 시험 일정 일괄 추가 확인 창·알림. Play AAB `~/shared/youngmin-play-v0.6.5.aab`(135,289,233바이트, 두 Codex 파일·업로드 키 서명 확인), GitHub APK `~/shared/youngmin-v0.6.5.apk`(130,586,269바이트, 45 / 0.6.5, `CN=Youngmin` 서명 확인).

## 0.6.4 (2026-12-08)

0.6.3 다음의 GitHub APK이자 Play AAB(versionCode 44). Windows는 이번 배포에 넣지 않았다.

- 새 과제·공지 알림 앞당기기(1aa0518): 주기 확인을 1시간 → 15분(flex 5분)으로. 서울대·고려대는 매번 `activity_stream` 첫 쪽(10개)의 id·updated_at 지문만 보고, 바뀌었거나 마지막 전체 조회가 1시간 넘었거나 실패했을 때만 eTL 전체 조회(`etl/ActivityCheck`). 연세대·KAIST·가상 eTL은 예전처럼 1시간에 한 번, "지금 확인"·저장 뒤·알람 뒤는 언제나 전체 조회. 같은 커밋의 Windows 폴링 변경은 이번에 배포하지 않았다.
- 자동 추가는 채팅 화면 없이도(31f30df): 답하는 동안 화면을 끄면 `detachHost` 뒤 마지막 일정 등록이 거절되던 문제(사용자 보고). 한도·실행 직전 모드 재확인·끔 거절은 그대로이고, 바뀐 데이터 NOTICE는 대화 파일에도 저장해 화면 없이 끝나도 남는다.
- 화면 밖 변경 확인은 알림으로(e851d8b): 확인이 필요한 쓰기(매번 확인·한도 초과 추가·수정·삭제·캘린더)는 채팅 화면이 없으면 `write_confirm`(HIGH) 알림에 [허용]/[거절]을 띄우고 5분 기다린다(Android 12+ 허용은 잠금 해제 필요, 잠금화면은 내용 숨김, 알림 권한이 없으면 창만 기다림). MCP `tool_timeout_sec` 120 → 330. 처리방침 2.4(머리말 버전·시행일은 f1f8b64에서 맞춤).
- 알림으로 연 앱 안 학교 화면에서 뒤로 → 영민이(0370b23)는 0.6.3 태그(0e81e54)에 이미 들어 있었다. iOS 전용 커밋(8919d50, 0e81e54, a0b2fb9)은 이 APK와 관계없다.
- 단위 테스트 1160개 중 1158개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 확인 알림의 [허용]/[거절] 누르기와 잠금 해제 요청, 실제 Codex 도구 시간 한도 안에서 5분 기다리기, 화면을 끈 채 자동 추가, 활동 스트림이 바뀐 경우의 가벼운 확인 → 전체 조회 경로(15분 주기가 삼성 절전에서 실제로 도는지 포함). Play AAB `~/shared/youngmin-play-v0.6.4.aab`(135,170,788바이트, 두 Codex 파일·업로드 키 서명 확인), GitHub APK `~/shared/youngmin-v0.6.4.apk`(130,540,781바이트, 44 / 0.6.4, `CN=Youngmin` 서명 확인).

## 0.6.3 (2026-12-07)

0.6.2 다음의 GitHub APK이자 Play AAB(versionCode 43).

- 고려대 주소를 `mylms.korea.ac.kr`로(5b71ce9): 처음 쓴 `canvas.korea.ac.kr`은 SSO 뒤 쿠키가 없어 로그인 화면으로 되돌아갔다. S908N·실제 계정으로 로그인, `users/self`, 과목·학기 판정, 공지 API까지 확인했다(그 계정 과목은 공지 0개). 처리방침 주소도 함께.
- 마감 알림 기본 시점을 24시간·3시간 전으로(05feb40): 저장값이 예전 기본값(3일·24시간·3시간·10분)과 같을 때만 업데이트 뒤 한 번 옮기고(`deadlineWindowsDefault2`), 직접 고른 값은 그대로.
- 일정 공지 알림 요약(05feb40): 시험·과제·동영상 강의·보강·휴강 공지 알림은 본문 대신 "일시:/장소:/범위:/준비물:/유의:" 줄. "공지 알림 AI 요약"(기본 꺼짐; 첫 실행 안내 알림 단계, 기존 사용자는 채팅을 열 때 한 번, 설정 → 알림)을 켜면 새 일정 공지가 있을 때만 채팅과 별개의 app-server로 한 턴 요약하고(90초, 최대 3개), 꺼짐·실패·로그인 없음·API 키·가상 eTL·체험용 비서면 기기 안 추출. 처리방침 2.2.
- 처리방침 2.2에 성적 파일 열기가 `Download/etl/`에 사본을 남긴다는 것과 eTL 연결 해제가 그 사본을 지우지 않는다는 것(d8cbf1c, #42).
- Android 15+ 포그라운드 서비스 시간 한도로 `RunService`가 멈춘 뒤 다시 띄우지 못하던 문제(dab52a1, #45): `ForegroundHold`가 붙잡은 수와 서비스 상태를 함께 세고, 채팅 화면이 붙을 때 붙잡은 쪽이 있으면 다시 띄운다.
- 그 밖에 debug 전용 홍보 스크린샷 미리보기(6c172e2, 0036a52, 078fe89)는 release에 들어가지 않는다.
- 단위 테스트 1150개 중 1148개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 실제 ChatGPT 계정으로 AI 요약(90초 안에 끝나는지, outputSchema 수락), 동의 창·설정 스위치 화면, 업데이트 뒤 마감 시점 이전, 포그라운드 서비스 한도 뒤 다시 띄우기, 고려대 공지가 있는 과목과 LearningX 게시판. Play AAB `~/shared/youngmin-play-v0.6.3.aab`(135,162,435바이트, 두 Codex 파일·업로드 키 서명 확인), GitHub APK `~/shared/youngmin-v0.6.3.apk`(130,537,885바이트, 43 / 0.6.3, `CN=Youngmin` 서명 확인).

## 0.6.0 (2026-12-05)

0.5.0 다음의 GitHub APK이자 Play AAB(versionCode 40). 사용자 결정으로 연세대 LearnUs·KAIST KLMS 학교 고르기를 정식 빌드에도 보인다.

- 학교 고르기(7724ecc): 새 폰의 첫 실행 안내에서 환영 다음에 서울대·연세대·KAIST를 고른다. 안내를 마쳤거나 토큰·가상 eTL이 있던 폰은 안내에 단계가 없고 서울대로 쓴다. 설정 → "학교 바꾸기"(정식 빌드도, 가상 eTL에서는 숨김)는 확인 창에서 지우는 것을 알린 뒤 학교 연결·캐시·대화·내 마감 등을 지우고 다시 시작해 학교 고르기부터 안내한다(기존 서울대 사용자도 옮길 수 있음). 가상 eTL은 서울대를 골라야 보여서 심사 안내 1번에 학교 고르기를 넣었다. Moodle 학교 화면 문구는 LearnUs/KLMS(서울대 문구 그대로). 처리방침 2.0.
- 연세대·KAIST 공지 게시판 읽기(3a6dbd5, 1110edd): 로그인 웹 세션 쿠키로 화면이 보이는 동안 20분마다·다시 들어올 때만.
- 연세대·KAIST 사용자에게 남은 "eTL" 문구(성적 통계, 과목별 알림, 시간표 빈 화면, 등록할 공지, 공지 초안 과제 안내, 받은 파일 정리 설명, 캘린더 연동·일정 설명, 제출 확인 창, 비서 도구 설명·오류, 신고 메일)를 학교 LMS 이름으로. `School.lms()`가 "서울대 eTL"과 조사(이/은/을/과/으로)도 맞춘다. 데스크톱 공용 파일(EtlClient·Queries·EtlLogic·ScoreStats 등)의 문구는 그대로이고 화면에서 바꾼다.
- ChatGPT 로그인이 끝나면 앱으로 돌아오기, 거절 시 바로 끝내기, 콜백 포트 재사용(dfcd3a4).
- 새로 깔면 지난 과제·보강·휴강 공지도 등록할 공지로, 홈이 받은 공지도 기록(a564b7a). 홈에서 보낸 글이 입력창에 다시 남던 문제(2441469).
- 단위 테스트 1105개 중 1103개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: release 빌드의 학교 고르기 화면, 실제 연세대·KAIST 로그인(release), 체험용 비서까지의 심사 경로. Play AAB `~/shared/youngmin-play-v0.6.0.aab`(135,099,224바이트, 두 Codex 파일·업로드 키 서명 확인), GitHub APK `~/shared/youngmin-v0.6.0.apk`(130,512,689바이트). 학교 바꾸기·남은 "eTL" 문구를 고쳐 다시 빌드했다(단위 테스트 1105개, 실패 0·제외 2).

## 0.5.0 (2026-12-03)

0.4.9(Play만) 다음의 GitHub APK이자 Play AAB. 버전 이름은 사용자 결정으로 0.4.10 대신 0.5.0(versionCode 39). 업데이트 확인은 숫자 단위 비교라 0.5.0 > 0.4.9 > 0.4.8.

- 지난 시험 공지 채우기(1b01f87): 앱 설치·eTL 연결 전에 올라온 시험 공지도 "등록할 공지"에 뜬다. eTL 조회에 성공한 확인에서 한 번 이번 학기 120일 공지를 받아 시험 공지만 더하고(알림·기준선·중복 방지는 그대로), 시험 공지는 시험이 끝날 때까지 보이며, 같은 날 같은 과목 시험이 내 일정에 있으면 등록한 것으로 본다. 연도 없는 날짜는 공지일에 가장 가까운 해로 읽는다. 상세 `docs/phase3-log.md`.
- 서울대 로그인 추가 인증 창 윗부분이 잘리던 문제(aa3b779): `nsso.snu.ac.kr` 페이지에만 스타일 한 줄(`SSO_POPUP_FIX`)을 넣어 창이 길면 그 안에서 스크롤된다.
- 0.4.9의 체험용 비서(가상 eTL, 심사용)를 처음 담은 GitHub APK. 공용 `ThreadPurge`의 링크 판정 변경(98d8e4b, Windows 정션 대응)도 들어 있다.
- 전체 단위 테스트 1021개 중 1019개 통과·기존 제외 2개, Android CI 통과(5fab3db, Lint 첫 실행은 Maven Central 403으로 실패해 다시 돌림). 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 지난 시험 공지 채우기(실제 eTL 공지), 추가 인증 창 스크롤. Play AAB `~/shared/youngmin-play-v0.5.0.aab`(134,946,273바이트, 매니페스트 39 / 0.5.0, `extractNativeLibs=true`, 두 Codex 파일·업로드 키 서명 확인), GitHub APK `~/shared/youngmin-v0.5.0.apk`(130,456,209바이트).

0.5.0은 versionCode 39.

## 0.4.9 (2026-12-02)

Play 비공개 테스트 심사용. 심사자에게 서울대·ChatGPT 계정이 모두 없어 비서를 볼 수 없던 문제.

- 체험용 비서(4831483): 가상 eTL의 ChatGPT 로그인 단계에서 "ChatGPT 없이 체험하기"를 누르면 Codex를 띄우지 않고(OpenAI로 아무것도 안 감) 정해 둔 네 질문(이번 주 마감, 회로이론 강의자료 받아 요약, 시험 공지 → 내 일정, 회로이론 모의고사 PDF)에 답한다. 질문마다 앱의 진짜 도구를 가상 자료에 부르고 결과로 답을 채운다(문장만 미리 씀, `codex/TrialAssistant.kt`). 말풍선 라벨·신고 모델 칸 "체험용 예시 답변". 설정에서 ChatGPT로 로그인하면 진짜 비서. 실제 eTL 사용자에게는 바뀌는 것이 없다.
- 가상 eTL의 로그인 단계에서는 "나중에 할게요" 자리에 "ChatGPT 없이 체험하기"(체험 중이면 "체험 계속하기")를 둔다. 로그인 없이 넘어가 비서를 못 쓰는 길을 막았다.
- 단위 테스트 통과(새 `TrialAssistantTest` 포함). S908N에서 debug 빌드(별도 패키지)로 네 질문·멈춤·신고 창·로그인 시작/취소·가상 eTL 끝내기를 확인. **Play release 빌드와 체험 중 로그인을 끝까지 마친 전환은 확인하지 못했다.** Play AAB `~/shared/youngmin-play-v0.4.9.aab`(134,943,497바이트), GitHub APK `~/shared/youngmin-v0.4.9.apk`(130,455,509바이트).

0.4.9는 versionCode 38.

## 0.4.8 (2026-12-02)

0.4.7 수정(Play AAB만 만들었던 것)을 처음 담은 GitHub APK이고, 같은 코드로 Play AAB도 다시 만들었다(0.4.7을 이미 올렸어도 새 versionCode로 올릴 수 있게).

- 홈 학식 카드와 끼니 알림(75c2f26): 칸의 첫 메뉴가 `<코너>` 머리글이면 그 첫 코너만 전부(12개까지) 보인다. 두레미담은 "셀프코너 7,700원 · 잡곡밥 · …", 302동은 "뷔페 6,500원"과 6가지, 301동 점심은 식사 2개. 전에는 "값 있는 메뉴 먼저 4개"라 주문식 메뉴·TAKE-OUT이 섞이고 반찬이 빠졌다. 버거운버거·공대간이식당·220동식당(고정 메뉴판)과 머리글로 시작하지 않는 칸은 예전대로, 학식 화면·`snu_menu`는 그대로 칸 전체. iOS도 같은 규칙(이 APK와 무관하게 iOS 코드도 바뀜).
- 0.4.7 수정 포함: 가상 eTL 끝내기 뒤 스스로 다시 시작(a857a6e), 가상 모드 "지금 확인"마다 가상 마감·공지 알림(ac3c60e), 첫 실행 안내 글자 버튼·스위치 접근성 이름(cb98c36).
- 전체 단위 테스트 1008개 중 1006개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 홈·알림의 학식 메뉴 선택은 12/2 페이지 칸으로 만든 단위 테스트로만 봤다. Play AAB `~/shared/youngmin-play-v0.4.8.aab`(134,927,135바이트, `docs/play-console.md` 0항).

0.4.8은 versionCode 37.

## 0.4.7 (2026-12-02, Play AAB만)

Play 비공개 테스트에 올리기 전 S908N·Play 빌드로 심사용 가상 eTL 경로를 따라가며 찾은 문제를 고쳤다. GitHub APK(direct)는 이 버전으로 만들거나 릴리스하지 않았다(GitHub 최신은 0.4.6).

- 가상 eTL 끝내기 뒤 앱이 닫히기만 하던 문제(a857a6e): 같은 프로세스에서 런처 화면을 띄우고 400ms 뒤 자신을 끝내 새 화면도 함께 사라졌다. 별도 프로세스 `:restart`의 `phase0/RestartActivity`가 앱 프로세스를 끝내고 런처 화면을 연다(`Phase0App`은 앱 프로세스가 아니면 초기화하지 않음). 확인 창 문구를 "첫 안내부터"로, 가상 모드 캘린더 안내 토스트를 두 줄 안으로 줄였다.
- 가상 eTL에서 설정의 "지금 확인"을 누를 때마다 가상 마감·공지 알림을 다시 보인다(ac3c60e, `NotificationPlanner.forgetForReplay`). 전에는 공지가 기준선만 잡혀 영영 오지 않았고 마감은 안내 단계에서 한 번 보낸 뒤 중복 방지에 막혔다. 실제 모드·주기 확인·알람은 그대로.
- 첫 실행 안내의 글자 버튼 14곳과 스위치 줄에 접근성 이름·역할(cb98c36). Montage `WantedTextButton`은 글자가 접근성 트리에 나오지 않는다. 다른 화면의 약 105곳과 설정 스위치는 그대로 남았다.
- 전체 단위 테스트 1005개 중 1003개 통과·기존 제외 2개. S908N에 Play release 빌드를 덮어 설치해 확인: 끝내기 뒤 약 0.35초 만에 환영 화면으로 다시 열림(두 번), "지금 확인"마다 마감 2건·공지 3건, 토스트, 안내 버튼 이름. 확인 못 한 것: 비서 질문·"일하는 중" 알림·답변 신고 메일(ChatGPT 로그인 없음), TalkBack 실제 읽기, Android 9 미만의 다시 시작, Play에서 받은 설치본. Play AAB `~/shared/youngmin-play-v0.4.7.aab`(134,927,671바이트).

0.4.7은 versionCode 36.

## 0.4.6 (2026-12-02)

- 성적 통계 "파일 올려 분석"(4178da5): 엑셀·CSV는 폰에서 바로 읽어 분포·내 위치를 저장하고, 사진·PDF는 새 대화에 파일을 첨부하고 요청만 채운다(보내기는 사용자가 누름). 과목 칩에 인식한 과목을 모두 보여 통계가 없는 과목에도 올릴 수 있다. 개인정보처리방침 1.9.
- 성적 통계 "내 점수 찾기" 창이 회색으로만 보이던 문제(cd5cb97): 창이 `DesignSystemTheme` 밖에서 그려져 바탕·글자가 투명했다. 보류 성적 파일 이름을 누르면 `Download/etl/`에 받아 외부 앱으로 열고, 줄마다 "내 점수 찾기" 버튼.
- "학번 뒷자리" 열(가림 문자 없이 5자리 이상)도 내 학번 끝자리와 맞춘다(4a0b561).
- 홈 상단에 라이트·다크 모드 전환 버튼을 다시 넣었다(2769a81, 홈을 만들 때 채팅 상단 바에만 남았던 것).
- iOS(02b254d…40de813, 이 APK와 무관): 시간표 수정, 비서 쓰기 권한 설정, AI 답변 신고, 성적 통계(파일 올려 분석 포함) Android 이식.
- 전체 단위 테스트 1004개 중 1002개 통과·기존 제외 2개, Android CI 통과(e154ccf 실행, 0.4.5 버전 커밋의 Lint 실패는 Maven 429였다). 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**: 회색 창의 원인은 S938N 화면·로그로 확인했고 수정본 설치까지 했지만 사용자 확인 전이다. 파일 올려 분석, 성적 파일 눌러 열기, 학번 뒷자리 맞추기, 홈의 해·달 버튼은 폰에서 따로 보지 않았다. Play AAB는 같은 날 태그 코드로 따로 만들었다(`~/shared/youngmin-play-v0.4.6.aab`, 134,925,069바이트, `docs/play-console.md` 0항).

0.4.6는 versionCode 35.

## 0.4.5 (2026-12-02)

- 마감 알림 제시간에(ba5a245). "정확한 알림 허용"이 없는 폰(Android 14+ 기본)은 부정확 알람을 목표 시각에 걸었는데, Android는 남은 시간의 75%(최대 1시간)까지 늦출 수 있고 화면이 꺼진 폰은 그 창 끝에 깨우므로 "1시간 전" 알림이 15분 전에 오거나 마감 시각에 울려 버려졌다(내 마감의 직접 정한 알림 포함). `NotifySchedule.nextAlarm`이 부정확 알람을 창이 목표에서 끝나게 앞당겨 걸고(1분 안이면 목표에 바로), 학식 알람도 같은 함수를 쓴다. 깨어 있는 폰에서 목표 전에 울리면 받는 쪽이 같은 목표로 다시 걸고, 목표 전 울림에는 eTL 확인 작업을 넣지 않는다. 이유는 CLAUDE.md에 기록(938e92c).
- iOS(02b254d, b388a6f, 이 APK와 무관): 취소된 수강편람 조회를 "연결 실패"로 하루 캐시하지 않고, 시간표 캐시 버전 3으로 수정 전에 저장된 실패 캐시를 바로 다시 받는다.
- 전체 단위 테스트 997개 중 995개 통과·기존 제외 2개, Android CI 통과. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**(연결된 폰 없음): 정확한 알림을 허용하지 않은 폰에서 화면이 꺼진 채 "1시간 전" 알림이 제시간에 오는지, 학식 알림 시각. Play AAB는 이번에 만들지 않았다.

0.4.5는 versionCode 34.

## 0.4.4 (2026-12-01)

- 배터리·데이터 소모 줄이기(7c91756). 채팅 액티비티가 홈을 보이는 동안에는 Codex를 켜지 않고 대화를 열 때 켠다(켜져 있으면 app-server가 4분 30초마다 모델 목록 약 0.8MB를 받는다, S908N 0.4.2 debug 실측 시간당 약 10MB). 켜지는 동안 누른 보내기는 준비되면 보낸다(`ChatLogic.queuedSend`).
- `restart()`·자동 정지 직후 재시작은 Codex가 필요한 화면이 붙어 있을 때만 다시 띄운다(`IdleStop.needsCodex`). 설정에서 토큰을 확인하는 중 홈으로 나가면 화면 없이 Codex가 켜진 채 남던 문제.
- Codex 설정에 `[features] plugins = false`: 시작할 때마다 `api.github.com`을 조회하고 codex-home에 plugin 사본을 쌓던 curated plugin 동기화를 끈다. 같은 버전 x86_64 app-server로 비교: 켜면 codex-home 87MB, 끄면 1MB, `thread/start`·`model/list`·`mcpServerStatus/list`(etl)는 같음. 이미 쌓인 사본은 지우지 않는다.
- 캘린더 콘텐츠 URI 트리거 작업은 "자동으로 넣기"가 켜져 있을 때만, 학식 미리 받기의 헛 재시도 제거, 성적 파일의 같은 실패(너무 큼·형식) 되풀이 받기 제거.
- iOS(df682d1, 이 APK와 무관): 백그라운드 갱신으로 화면 없이 뜬 실행에서 엔진을 켜지 않음, 유휴 폴링 초당 4번 → 10초 뒤 1번, 브리핑 전 60초 재요청 되풀이 제거, 앱을 열 때 eTL 이중 조회 제거, 엔진 plugin 동기화 끔.
- 전체 단위 테스트 994개 중 992개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. **기기 확인은 하지 못했다**(연결된 폰 없음): 홈만 보고 나갈 때 Codex가 안 뜨는지, 홈 "영민이에게 물어보기"로 바로 보내면 준비 뒤 한 번만 보내지는지, 대화 → 홈에서 답변 완료 막대·승인 배너, 프록시 로그에서 `api.github.com`이 사라졌는지. Play AAB는 이번에 만들지 않았다.

0.4.4는 versionCode 33.

## 0.4.3 (2026-12-01)

- 앱 크기 줄이기 1(48e4e71): 내장 Codex를 rust-v0.170.0 전체 CLI(`codex-aarch64-unknown-linux-musl`) 대신 같은 릴리스의 공식 단독 app-server(`codex-app-server-aarch64-unknown-linux-musl`, sha256 `5dae3171…eaf2`)로 바꿨다. 실행 인자는 `--listen stdio:// -c features.code_mode_host=true`(`CodexConfig.APP_SERVER_ARGS`, 단독 바이너리에는 `app-server` 하위 명령과 `--enable`이 없다). 공식 바이너리를 그대로 쓰고 기존의 같은 길이 helper 이름 패치(`libcodex-modehost.so`)만 한다. 크기를 줄이려고 Codex를 직접 빌드하지는 않기로 했다(사용자 결정). Windows는 그대로 전체 `codex.exe`.
- 앱 크기 줄이기 2(772a405): Montage의 Pretendard JP(한자·가나 포함) 대신 한국어 Pretendard 1.3.9(SIL OFL 1.1, 수정 없음)를 같은 이름의 앱 리소스(`res/font/{regular,medium,semi_bold,bold}.otf`)로 넣어 라이브러리 글꼴을 덮어쓴다. 한자는 시스템 글꼴로 보인다.
- 크기: direct release APK 165,317,929 → 130,432,021바이트. Play AAB는 0.4.1의 169,774,388 → 134,887,811바이트. 설치 크기(계산) 약 506 → 약 411MiB. S22 debug 빌드 실측으로 약 98MiB 줄었다.
- 전체 단위 테스트 987개 중 985개 통과·기존 제외 2개. Android CI #42(테스트·debug 빌드·R8 축소, Lint) 통과. 내장 Codex 버전은 그대로 rust-v0.170.0.
- 기기 확인은 S22에서 debug 빌드로 했다(새 대화의 eTL 도구 호출, 모델 목록, 채팅을 닫으면 Codex가 바로 멈춤, 글꼴 표시). release 서명 APK는 폰에 깔지 않았다(같은 applicationId의 debug 빌드가 깔려 있음).
- 같은 코드의 Play AAB는 `~/shared/youngmin-play-v0.4.3.aab`(docs/play-console.md 0항, bundletool split 확인 포함).

0.4.3은 versionCode 32.

## 0.4.2 (2026-12-01)

- 0.3.4~0.4.1에서 채팅 화면을 한 번 열었다 닫으면 Codex 정리가 끝없이 반복돼 앱 프로세스가 죽을 때까지 CPU 약 1.5코어를 쓰던 문제를 고쳤다(`codex/IdleStop`, docs/phase2-log.md "채팅을 닫은 뒤 끝없이 돌던 정리 반복"). S22에서 수정 전 60초에 CPU 90초 → 수정 뒤 0.1초.
- iOS는 같은 반복이 없고, 앱 안 Codex 엔진을 비어 있을 때 꺼내 보는 주기를 20ms → 최대 250ms로 늘렸다(이 APK와 무관, main에 함께 들어감).
- 전체 단위 테스트 986개 중 984개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0. Play AAB는 이번에 만들지 않았다(docs/play-console.md는 아직 0.4.1(30)).

0.4.2는 versionCode 31.

## 0.4.1 (2026-12-01)

- 0.4.0(cd3e202) 뒤 main에 들어온 Android 변경을 묶었다: 홈 화면, 학식 메뉴 알림(파서 보강 c7b98fc 포함), AI 답변 신고(앱 안 시트 → 메일 앱, `DevContact.EMAIL`), 성적 파일 자동 읽기·과목별 성적 보기, 나와 관계없는 과제 숨기기, 앱 꾸미기(제목·아이콘 4종), 공지 채우기 요청은 새 대화로·공지 시트 자동 표시 없음, 쓰기 권한 기본값(내 마감·보강/휴강 AUTO_ADD, 성적 통계 바로), 가상 eTL, 공유 받기 자기 제공자 주소 거르기 수정.
- targetSdk 36, dataSync 포그라운드 서비스 `onTimeout`에서 바로 멈춤. 개인정보처리방침 1.8.
- 전체 단위 테스트 980개 중 978개 통과·기존 제외 2개, Android CI(Lint 포함) 통과. 내장 Codex는 rust-v0.170.0. 홈·학식 알림·신고 메일·아이콘 전환의 기기 재확인은 별도다.
- 같은 코드의 Play AAB는 `~/shared/youngmin-play-v0.4.1.aab`(docs/play-console.md 0항).

0.4.1은 versionCode 30.

## 0.4.0 (2026-11-30)

- 성적 통계 화면 새로고침이 eTL 공지(120일)와 과목 게시판(LearningX)의 성적 글도 기기 안 파서로 읽어 저장한다. 공지 게시판이나 공지로 표시된 글만 읽고 비밀글·답글은 제외하며, 과목당 본문 40개·게시판당 10쪽까지다. 출처는 "게시판 공지", 지운 항목은 다시 넣지 않는다.
- 화면을 열 때의 자동 갱신은 과제 캐시 3시간·게시판 6시간 간격으로 줄였다(`ScoreStatsStore.scannedAt`).
- 막대 그림을 0~배점 축으로 바꾸고 실제 최저~최고, Q1~Q3 상자, 중앙값, 평균, 내 점수와 양끝 점수를 표시한다.
- 비서 지침: 사분위가 없으면 게시판 성적 공지도 확인한다. 개인정보처리방침 1.5에 게시판 성적 공지를 반영했다.
- `ScoreStatsStore`를 별도 파일로 분리하고 `EtlFiles` 경로 검사를 실제 경로 기준으로 바꿨다(Windows 백엔드 공용 소스, Android 동작 변화 없음).
- 전체 단위 테스트 875개 중 873개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0을 유지한다. 기기에서의 게시판 성적 글 읽기 재확인은 별도다.

0.4.0은 versionCode 29.

## 0.3.9 (2026-11-29)

- 시간표 강의실 표시를 고쳤다. "5-101-2" 같은 가지 호실이 "5-101동 2호"로 보이던 문제로, 이제 "5동 101-2호"로 보인다. 두 번째 조각이 숫자 한 자리일 때만 동 번호의 일부(43-1동 등)로 보고, "83-B1" → "83동 B1호", "16-1" → "16-1동"처럼 읽는다. 모양을 모르는 강의실 이름은 원문 그대로 보인다.
- 전체 단위 테스트 867개 중 865개 통과·기존 제외 2개. 내장 Codex는 rust-v0.170.0을 유지한다. 기기에서의 시간표 화면 재확인은 별도다.

0.3.9는 versionCode 28.

## 0.3.8 (2026-11-28)

- 업데이트 전 대화에 `/data/data/…` 등의 로컬 링크로만 남은 생성 이미지를 복원한다. 원본이 앱의 생성 이미지 폴더에 남아 있으면 대화를 열 때 이미지 첨부로 저장해 보여 주며, 이미지를 다시 생성하지 않는다.
- 원래 답변은 보존하고 기존 첨부와 중복으로 추가하지 않는다. 외부 URL, 앱 밖 경로, 심볼릭 링크 탈출, 원본이 없는 파일은 건너뛴다.
- S22(SM-S908N)에서 실제 새 이미지 생성·앱 재시작 후 표시를 확인했고, 테스트 대화를 구버전의 링크 전용 형식으로 바꿔 수정 전후를 비교했다. 수정 후 원본 이미지 복원과 재시작 뒤 중복 없음까지 확인했다.
- 전체 단위 테스트 865개 중 863개 통과·기존 제외 2개, Lint 오류 0개. 내장 Codex는 rust-v0.170.0을 유지한다.

0.3.8은 versionCode 27.

## 0.3.7 (2026-11-28)

- 성적 통계를 추가했다. eTL 과제·성적 공지의 평균·점수 분포를 기기에 저장하고, 성적 통계 화면·알림·비서 도구에서 본인 점수의 위치를 범위로 어림한다. 평균만 있으면 평균과의 차이만 안내하며 정확한 등수를 추측하지 않는다. 개인정보처리방침에 저장·삭제 동작을 반영했다.
- 비서의 이미지 생성 완료 결과를 해당 대화의 이미지 첨부로 연결한다. 저장된 이미지가 있어도 채팅에 나타나지 않던 문제를 고쳤으며, 구형 엔진의 인라인 PNG·GIF도 저장해서 미리보기·공유·대화 복원에 사용한다. 외부 경로와 심볼릭 링크를 통한 경로 탈출은 거부하고, 생성 파일도 14일 작업 파일 정리 대상에 포함한다.
- eTL 연결에 서울대 로그인으로 토큰을 만드는 화면을 추가했다. 토큰 API를 제공하지 않는 eTL에서는 웹 설정 경로로 안내한다.
- 시험 기본 알림을 칩으로 표시하고 삭제할 수 있게 했으며, 전날 20:00 → 시작 2시간 전 순서로 정렬한다.
- 여러 날에 걸친 종일 캘린더 일정의 저장·읽기를 보강했다. 대화 목록의 이름 바꾸기·지우기 버튼 위치를 맞추고 첫 화면에 보조 영문 이름 Young Mini를 표시한다.
- PDF는 파일 만들기가 켜져 있으면 확인 창 없이 생성한다. 파일 만들기 끔은 계속 적용한다.
- 내장 Codex는 rust-v0.170.0을 유지한다. 실제 기기에서의 이미지 생성→채팅 표시 재확인은 별도다.

0.3.7은 versionCode 26.

## 0.3.6 (2026-11-27)

- 파일 탭 숨김과 공지 출처 인식을 이유로 다운로드를 차단하던 앱의 조건을 제거했다. 서버가 단건 조회·다운로드를 허용하면 바로 읽고, 실패하면 과목 파일 → 공지·게시판 첨부/본문 링크로 이어 시도한다. `/files?preview=…` 링크와 파일 이름 없는 xlsx도 지원한다. 실제 해당 게시물의 서버 응답은 확보하지 못했으므로 기기 재확인은 별도다.
- AI 모델 ‘자동’에서 ChatGPT 계정의 모델 사용 거절이 발생하면 6.1 Sol을 우선 후보로 다른 모델을 최대 두 번 더 시도한다. 같은 실행 중 성공한 모델을 기억하고 거절된 모델은 피한다. 직접 선택한 모델은 자동으로 바꾸지 않는다.
- 모델 재시도는 원래 대화에서 이어 가며 사용자 메시지·첨부 카드를 중복 추가하지 않는다. 도구 또는 답변이 시작됐거나 사용자가 중지·삭제한 경우에는 재전송하지 않는다. 연결·로그인·사용량 한도 오류도 재시도 대상이 아니다.
- 같은 오류가 `error`와 `turn/completed`에서 두 번 표시되던 문제를 고쳤다. 재시도 전 모델의 늦은 응답은 무시한다.
- 내장 Codex는 계속 rust-v0.170.0이다. 실제 계정의 6.2 Sol 사용 가능 여부를 바꾸는 수정은 아니며, 모델 거절 시 대체 처리를 추가했다. 해당 기기의 실서버 재확인은 별도다.

0.3.6은 versionCode 25.

## 0.3.5 (2026-11-27)

- 파일 탭에서 숨겨진 첨부도 공지·과제·모듈 또는 게시판에서 실제 연결과 열람 가능 여부를 확인해 읽는다. 숨김 안내만 보고 조회를 중단하거나 재첨부를 요구하던 문제를 고쳤다. 열람 잠금은 그대로 적용한다.
- 엑셀(xlsx)의 시트·셀 값 읽기와 이름·학번 행 검색을 추가했다. 점수는 같은 행의 이름·학번과 열 제목을 대조한다. 서식 적용·수식 재계산·구형 xls 형식은 지원하지 않는다.
- 해당 과목 게시물의 실기기 재확인은 별도다.

0.3.5는 versionCode 24.

## 0.3.4 (2026-11-27)

- 대화마다 따로 답한다: 답하는 동안 다른 대화를 열거나 새 대화에서 보낼 수 있다. 서랍에 답하는 대화 표시, 보지 않는 대화가 끝나면 아래 막대·기기 알림(채널 `answer_done`). 상세는 `docs/phase2-log.md`.
- 시험 자료 만들기용 공개 기출 자료 찾기(`study_search`·`study_fetch`, MIT Learn API·MIT OCW만, 설정 → 대화 → "공개 기출 자료 찾기", 기본 켬). 상세는 `docs/study-material.md`. 개인정보처리방침 1.3.
- 설정 → 비서 쓰기 권한(내 마감·시험 / 보강·휴강 / 캘린더 / 파일 만들기마다 끔·매번 확인·추가 자동). PDF 만들기에도 같은 승인을 적용한다.
- 수강편람 응답 1MB 상한, eTL 다운로드 401의 권한 없음 판정, 내 마감 저장소 동시 저장 보강(이슈 #4–#8, `docs/phase3-log.md`).

0.3.4는 versionCode 23.

## 0.3.3 (2026-11-25)

- 설정 → 건의사항 · 오류 제보의 카카오톡 오픈채팅 링크를 새 1:1 채팅방(`https://open.kakao.com/o/sR3ebBYi`)으로 바꿨다. 개인정보처리방침 문의 링크도 같이 바꾸고 1.2로 올렸다.

0.3.3은 versionCode 22.

## 0.3.2 (2026-11-24)

- 새 제출·다시 제출에 문제가 없으면 `submit_ok`(LOW, 소리·팝업 없음) "제출 확인됐어요" 알림을 보낸다. 설정 "정상 제출도 알리기"(기본 켬). 문제가 있으면 전처럼 `submit_check`(HIGH).
- 내 마감·시험 알림을 누르면 채팅 위에 내 일정을 열고 그 항목 창을 연다(뒤로 가면 채팅).
- 디버그 빌드 전용 `TestNotifyReceiver`는 release 매니페스트에 들어가지 않는다(배포 전 병합 매니페스트로 확인).

0.3.2는 versionCode 21.

## 0.3.1 (2026-11-24)

- 답변 전체 복사 버튼을 추가하고, 비서가 읽은 참고 자료와 PDF 쪽 미리보기는 접어서 표시한다. 파일 카드의 열기·공유 동작을 정리했다.
- 알림·일정·위젯의 eTL 링크가 LearningX로 연결되도록 통일하고, 새 강의자료 알림에 "자료 받아줘" 동작을 넣었다.

- MCP 인증을 본문 처리보다 먼저 확인하고, 잘못된 청크·중복 헤더·과도한 연결을 거부한다. 프록시 인증정보가 후속 HTTP 요청으로 전달되지 않게 하며 사설망 목적지를 차단한다.
- eTL 인증 헤더는 원본 호스트에만 붙인다. 오류 응답을 정해진 문구로 제한하고, 도구 결과의 인증 필드·현재 토큰·알려진 서명 링크를 모델에게 보내기 전에 가린다.
- 비서의 일반 셸 실행·외부 웹 검색·범용 이미지 읽기를 끈다. 작업 폴더만 읽는 `etl_view_image`는 이미지 크기를 제한하고 원본 메타데이터를 제거한다.
- code-mode host는 네트워크 포트를 열지 않고 Codex가 private stdio 파이프로 직접 실행한다. 원본 다운로드는 보존하며, 검증한 고정 SHA의 ELF에서 같은 길이 helper 이름만 빌드 시 치환한다. 업그레이드로 SHA가 바뀌면 빌드는 중단된다. `assets/codex-runtime.json`에 변경 전후 SHA를 남긴다.
- ChatGPT OAuth 정보도 Keystore로 암호화하고, Codex는 ephemeral 인증만 사용한다. 레거시 평문 파일은 암호화 확인 후 삭제하며 실패 시 시작을 중단한다. 토큰 갱신·취소·로그아웃 경합을 방어한다.
- 내 마감·보강/휴강·캘린더 변경은 앱의 확인 창에서 승인한 호출만 실행한다. 화면 이탈·취소·시간 초과·턴 종료 후의 승인은 사용할 수 없다.
- 캘린더 정리에 실패하면 추적 정보를 유지하고 대상 변경을 중단한다. 되돌리기 기록의 식별자·역순 복원을 보강했다.
- 알람은 저장된 정보로 직접 알림을 처리하고 네트워크 갱신은 별도 작업으로 넘긴다. 정확한 알림은 사용자가 특별 접근을 허용할 때 쓰며, 미허용·절전 제한 상태에서 지연 상한을 약속하지 않는다.
- 앱 전용 작업 사본은 앱 시작·주기 작업에서 정리하고, 대화 삭제 시 다른 대화가 참조하지 않는 첨부 사본도 삭제한다. OS가 작업을 미루면 실제 삭제도 늦어질 수 있다.
- 개인정보처리방침을 실제 외부 전송·보관·삭제 동작에 맞추고, 빌드한 APK에 원문을 포함하여 첫 안내와 설정에서 오프라인으로 표시한다.
- AGP를 8.13.2로 올려 Kotlin 2.3을 지원하는 R8을 사용한다([공식 릴리스 설명](https://developer.android.com/build/releases/agp-8-13-0-release-notes)).
- 검증: 단위 테스트 669개 통과·1개 제외, 릴리스 Lint 오류 0개·경고 178개·힌트 7개. 릴리스 APK 빌드와 v2/v3 서명 검증을 통과했고, APK의 처리방침·네이티브 바이너리 SHA가 원문·빌드 기록과 일치한다.
- 데스크톱의 고정 Codex 바이너리로 모의 Responses 요청→code-mode JS 실행→결과 전달을 검증하고 helper가 소유한 TCP 소켓이 없음을 확인했다. `scripts/test-codex-private-transport.py`로 재현한다.
- 사용자 승인 후 연결된 실기기의 개발용 서명 앱을 데이터 유지 업데이트했다. 기존 auth.json 제거·암호문 생성·기존 로그인 세션 준비를 확인했다. `SecuritySmokeInstrumentation`은 실제 ARM helper의 `grpc+stdio://` 실행 인자·stdin/stdout 파이프·JS 실행, Keystore 암호화·레거시 이전·키 삭제, Android 이미지 회전·EXIF 제거·경로/심볼릭링크 거부를 합성 데이터로 검증했다. Android의 `/proc/net` 제한 때문에 소유 TCP 소켓 대조는 데스크톱에서만 수행했다. 계정·토큰·대화 원문은 검증 출력에 남기지 않았다.

0.3.1은 versionCode 20으로 GitHub에 직접 배포한다. 기기 검증에는 기존 데이터 보존을 위해 기존 설치본과 같은 개발용 서명을 사용했고, 배포용 서명 APK는 별도로 검증했다. 새 OAuth의 브라우저/기기코드 첫 로그인은 실제 계정으로 끝까지 수행하지 않았으며, 절전/재부팅 알림과 캘린더 권한 회수/복구의 장기 실기기 확인도 별도다. 개인정보처리방침 1.1을 APK와 공개 저장소에 포함한다.

## 0.2.8 (2026-11-23)

- 일정 위젯의 공간 활용·구분선·여백과 시간표 가독성을 개선하고 일정 2×1·시간표 4×6·다음 수업 2×1, 설정의 위젯 추가 메뉴를 제공한다.
- 수식 주변 문장 선택·원문 복사·넓은 수식 이동을 수정했다. eTL 알림은 원문을 바로 열며 누락된 링크를 ID로 복원한다. 브리핑은 앱을 연다.
- 시작 질문 여섯 개를 제공하고, 과목별 질문은 3~4학점과 실제 자료·최근 과제 유무를 확인해 고른다. 설정 업데이트 버튼과 여러 안내 문구를 정리했다.
- 검증: 단위 테스트 435개 통과·기존 제외 1개, Lint 오류 0건. 앞선 로컬 APK에서 위젯 추가·수식 선택 등을 실측했다. 최종 자료·과제 존재 조건은 단위 테스트와 빌드를 완료했으며, 추가 실기기 확인은 사용자 요청으로 생략했다.

## 앱 쪽 동작 (`update/`)

- `GET https://api.github.com/repos/manig235/ETLAssistant/releases/latest` 하나만 보낸다. 토큰·계정·기기 정보 없음,
  User-Agent `youngmin-android`, 연결 8초/읽기 10초, 리다이렉트 안 따라감, 응답 512KB 상한.
- 언제: 채팅 화면을 열 때(마지막 확인 후 6시간이 지났으면) + `UpdateCheckWorker` 하루 한 번(네트워크 제약 없이 예약: 앱 UID 네트워크가 막히면 CONNECTED 작업은 시작되지 않는다. 알림 확인 워커와 별개).
  재부팅·앱 업데이트 때 `SystemEventReceiver`가 다시 예약한다.
- 초안·사전 배포(prerelease)는 무시한다. 태그는 `v<숫자.숫자…>`만 읽고 지금 versionName과 숫자 단위로 비교한다.
- 알림 채널 `update_v2`("앱 업데이트", HIGH), 버전마다 한 번. 0.2.3부터 알림·채팅 팝업의 "받기"·설정의 새 버전 링크를 누르면
  확인한 태그의 APK 직접 다운로드 주소(`https://github.com/manig235/ETLAssistant/releases/download/<태그>/<파일>.apk`)를 연다.
  Release 페이지를 거치지 않고 브라우저가 APK를 다운로드하며, 설치는 사용자가 받은 파일을 열어 진행한다.
- APK 파일 이름을 확인 결과에 함께 저장한다. 앱은 `youngmin-v<버전>.apk`를 선택하며, 버전 없는 별칭이 먼저 나와도 고르지 않는다.
  이전 저장값의 파일 이름이 없거나 `youngmin.apk`이면 배포 규칙(`youngmin-v<버전>.apk`)으로 복원한다.
  APK가 없는 릴리스는 업데이트로 안내하지 않고, 다른 저장소·APK가 아닌 파일·경로 이동이 들어간 링크는 열지 않는다.
- 설정: "기타 → 업데이트 알림"(기본 켬, 끄면 워커 취소·앱 시작 확인 안 함), 앱 정보의 단일 업데이트 버튼(통합 변경은 0.2.8).
  "업데이트 확인" → "확인하는 중…" → 새 버전이 있으면 같은 버튼이 "새 버전 0.2.x 받기"로 바뀌고 해당 APK를 연다. 직접 확인은 업데이트 알림이 꺼져 있어도 동작한다.
- 0.2.5부터 수동 확인 결과에 설치된 버전과 최신 공개 버전을 표시하고,
  요청에 `Cache-Control: no-cache`를 보낸다. 응답을 해석하지 못했거나 APK가 없거나 404이면 확인 실패로 표시하며 "최신"으로 처리하지 않는다.
- 0.2.3의 변경은 APK 직접 다운로드에 관한 것으로 버전 감지와는 별개다. 같은 버전은 업데이트로 알리지 않으며,
  이미 배포한 APK를 고칠 때는 versionName·versionCode를 모두 올려 새 태그로 배포한다.

### 앱 안 업데이트·자동 업데이트 (direct 전용, issue #28)

- 알림·채팅 팝업의 "업데이트"·설정의 "새 버전 0.x.y 업데이트"는 브라우저 대신 앱 안에서 받아 설치한다(`update/UpdateInstaller`).
  알림을 누르면 설정 화면이 열리며 바로 받기 시작한다. 팝업은 받는 동안 진행률을 보이고 "뒤에서 받기"로 닫을 수 있다.
- 받기: 확인한 태그의 `youngmin-v<버전>.apk`와 **`youngmin-v<버전>.apk.sha256`(필수)**. 리다이렉트는 직접 따라가며
  이 저장소 asset 주소 → `release-assets.githubusercontent.com`/`objects.githubusercontent.com`(https)만 허용한다.
  `cacheDir/update/`에 받고(저장소 권한 없음), 크기(`releases/latest`의 asset size)와 SHA-256이 같아야 한다. 400MB 상한.
- 확인(`UpdateLogic.verifyApk`): 패키지 이름 = 설치된 앱, versionCode > 설치된 것, versionName = 확인한 태그,
  서명 인증서(SHA-256)가 설치된 앱의 서명을 모두 포함(키 순환 이력 허용). 하나라도 다르면 지우고 설치하지 않는다.
- 설치: `PackageInstaller` 세션, Android 12+는 `USER_ACTION_NOT_REQUIRED` 요청. 권한 `REQUEST_INSTALL_PACKAGES`·`UPDATE_PACKAGES_WITHOUT_USER_ACTION`은
  `app/src/direct/AndroidManifest.xml`에만 있다(Play 빌드에는 없음). 처음 한 번은 "출처를 알 수 없는 앱 설치" 허용이 필요하며 없으면 그 설정 화면을 연다.
  OS가 확인을 요구하면(`STATUS_PENDING_USER_ACTION`) 직접 누른 업데이트는 확인 창을 바로 띄우고, 자동 업데이트는 "설치 준비가 됐어요" 알림을 남긴다.
- 자기 자신을 업데이트하면 앱 프로세스가 끝나 다시 열어 주지 못하므로, `MY_PACKAGE_REPLACED` 뒤 "영민이를 x.y.z 버전으로 업데이트했어요 · 눌러서 열어요" 알림을 띄우고 받은 파일을 지운다.
- 자동 업데이트: "기타 → 자동 업데이트"(기본 끔, 업데이트 알림이 켜져 있어야 함). 새 버전을 찾으면 `UpdateInstallWorker`(고유 작업, KEEP, 30분 선형 백오프)를 넣는다.
  작업 안에서 설치 허용 없음 → 그만, Wi-Fi·유선이 아니거나 요금 네트워크(`TRANSPORT_WIFI`/`ETHERNET` + `isActiveNetworkMetered`)·배터리 20% 미만(충전 중 아님)·앱 화면이 보임·비서가 답하는 중 → 미룸(최대 10번).
  네트워크 제약은 걸지 않는다(위 `UpdateCheckWorker`와 같은 이유). 서명·버전이 맞지 않으면 다시 받지 않는다(약 130MB 되풀이 방지).
  받는 중(1MB마다)에도 작업 취소(설정에서 끔)·Wi-Fi 끊김을 보고 멈추며, APK를 설치 세션에 옮긴 뒤 commit 바로 앞에서 앱 사용·비서 답변을 다시 본다(막히면 세션을 버리고 미룸, 확인한 파일은 남김).
  확인이 필요한 자동 설치는 방해 금지 시간이면 알림도 미루고, 앱을 열면 팝업·설정의 "설치하기"로 같은 확인 창을 띄운다.
- 설치 세션은 ID·태그·commit 여부를 저장해 추적한다. 다른(버린) 세션의 늦은 결과는 무시하고, 같은 버전이 확인을 기다리는 동안 자동 업데이트는 새로 받지 않는다.
  쓰는 도중 앱이 죽어 남은(commit 안 된) 세션은 다음 시도가 버리고 새로 만든다. 설치 허용이 없으면 안내와 함께 "브라우저로 받기"를 보인다.
- 실패하면 이유를 보이고 "다시 시도"/"브라우저로 받기"(예전 방식)를 남긴다. 업데이트 알림을 눌러 연 설정 화면은 위에 같은 업데이트 창을 띄운다(진행률·권한 안내가 설정 맨 아래에 묻히지 않게).
- 끊긴 다운로드는 `cacheDir/update/<apk>.part`로 남겨 다음에 `Range`로 이어 받는다(느린 Wi-Fi에서 작업 시간 제한을 넘겨도 진행된다). 이어 받은 파일의 체크섬이 틀리면 지우고 처음부터 다시 받는다.
- 새로 받은 파일의 크기·체크섬·패키지·버전·서명이 맞지 않으면 그 태그를 기억해(`rejectedTag`) 자동 업데이트가 다시 받지 않는다. 직접 누르면 다시 시도하고, 새 태그가 나오면 풀린다.
- 수동 다운로드는 앱 프로세스 안에서만 돈다(영구 작업 아님). 받는 중 앱이 정리되면 `.part`가 남아 다시 누를 때 이어 받는다.
- 기기 확인(2026-12-02, SM-S906N / Android 16, debug 빌드): 실제 0.4.5 release를 받아 체크섬 통과 → debug 키라 "설치된 앱과 서명이 달라요"로 거부,
  같은 debug 키 APK로 0.4.3→0.4.5(앱 화면에서 직접)·0.4.5→0.4.6(앱이 뒤에 있을 때 자동) 모두 확인 창 없이 설치, 업데이트 뒤 알림 확인.
  `STATUS_PENDING_USER_ACTION`(확인 창) 경로는 이 기기에서 나오지 않아 확인하지 못했다.
  시험 방법은 debug 전용 `debug/UpdateInstallProbeReceiver`(adb 셸만, DUMP 권한) 주석.

## Play 빌드 (2026-11-30)

직접 배포(GitHub APK)와 나란히 Google Play용 빌드를 만든다. `app/build.gradle.kts`의 flavor 차원 `dist`: `direct`(지금까지의 앱 그대로) / `play`.
이 문서의 나머지(GitHub Release, 업데이트 알림, `youngmin-v<버전>.apk`)는 모두 `direct` 이야기다.

```
./gradlew testDirectDebugUnitTest bundlePlayRelease
# 결과: app/build/outputs/bundle/playRelease/app-play-release.aab (직접 배포와 같은 키로 서명 → Play에서는 업로드 키)
```

- applicationId: play `io.github.manig235.youngmini`, direct `kr.snu.etlassistant.phase0`(그대로). `namespace`·Kotlin 패키지·액티비티/별칭 클래스 이름은 두 빌드가 같다.
  두 앱은 서로 다른 앱으로 설치되고 데이터를 공유하지 않는다. adb 명령(`am start -n kr.snu.etlassistant.phase0/…`)은 direct 기준이고, play debug 빌드는 패키지 자리만 `io.github.manig235.youngmini`로 바꾼다.
- 코드 분기: `phase0/Dist.kt`(`Dist.PLAY`, `Dist.SELF_UPDATE` ← `BuildConfig`). 컴파일 상수라 release(R8)에서는 꺼진 쪽 코드가 빠진다.
- play에서 빠지는 것(Play는 스토어 밖 자체 업데이트를 금지):
  - `update/` 전체 동작: GitHub 확인 요청(`UpdateChecker.check`·`maybeCheckOnStart`), `UpdateCheckWorker` 예약(`UpdateScheduler.apply`: 채팅 화면·`SystemEventReceiver`·설정), 업데이트 알림과 채널 `update_v2`, 앱 안 `UpdatePrompt`, 설정의 "업데이트 알림" 줄과 앱 정보의 "업데이트 확인" 링크.
    play release dex에는 `api.github.com`·`github.com` 문자열이 없다(2026-11-30 확인).
  - `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 권한(`app/src/direct/AndroidManifest.xml`에만 있다). play의 "배터리 제한 풀기"는 시스템 허용 창 대신
    배터리 최적화 목록(`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, 안 되면 앱 정보)을 열고 "목록에서 영민이를 찾아 '최적화하지 않음'(삼성 '제한 없음')" 안내를 보인다. 예외 여부 확인(`isIgnoringBatteryOptimizations`)은 그대로.
- 그 밖(무료, 광고·결제 없음, 권한, 개인정보처리방침, 버전)은 같다. versionCode·versionName은 두 빌드가 함께 쓴다.
- debug 전용 구성요소(`app/src/debug`)는 두 flavor의 debug에만 들어가고 release에는 없다.
- 작업 이름: flavor가 붙는다. CI(`.github/workflows/android.yml`)는 `testDirectDebugUnitTest testPlayDebugUnitTest assembleDirectDebug assemblePlayDebug`, `lintDirectDebug lintPlayDebug`, `minify{Direct,Play}ReleaseWithR8`를 돌린다. 예전 `testDebugUnitTest`·`lintDebug`는 없어졌고, `assembleDebug`·`assembleRelease`·`bundleRelease`·`test`는 두 flavor를 모두 만드는 묶음 작업이다. release 산출물(APK·AAB) 작업은 어느 flavor든 서명 설정 파일이 없으면 멈춘다.
- Play Console에 넣을 글·답(스토어 등록정보, 데이터 보안, 앱 콘텐츠, 포그라운드 서비스 선언, AI 신고 기능 결정)과 비공개 테스트 절차는 `docs/play-console.md`.

## 심사용 가상 eTL (2026-11-30)

Play 심사 담당자는 서울대 계정이 없어 eTL 토큰을 만들 수 없다. 그래서 두 flavor의 release 빌드 모두에 **가상 eTL**이 들어 있다(debug 전용 아님, iOS의 가상 eTL과 같은 자료).
구현은 `etl/FakeEtl.kt`(가상 응답), `etl/DemoMode.kt`(켜기·끝내기), `etl/DemoWipe.kt`(끝낼 때 지우는 목록), 설명은 CLAUDE.md Phase 4.

- 가상인 것: 과목 3개(`[가상] 회로이론`·`자료구조`·`글쓰기`), 과제(오늘·내일·2~3일 뒤 마감, 누락 1, 제출 1, 채점+점수 분포 1), 공지(시험 공지, 휴강·보강 공지 포함), 샘플 파일 2개(PDF·텍스트), 주간 시간표. 날짜는 오늘 기준으로 만든다.
- 비서는 둘 중 하나다.
  - 진짜 비서(Codex): 심사자 본인의 ChatGPT 계정으로 로그인했을 때(앱에 계정을 넣어 두지 않는다). 가상 자료를 조회한 내용도 질문과 함께 OpenAI로 간다.
  - **체험용 비서(2026-12-02)**: ChatGPT 계정이 없으면 로그인 단계의 "ChatGPT 없이 체험하기". Codex를 띄우지 않고 OpenAI로 아무것도 보내지 않는다. 정해 둔 네 질문에만 답하는데, 질문마다 앱의 진짜 도구(eTL 조회·파일 받기·내 일정 추가·PDF 만들기)를 가상 자료에 차례로 부르고 그 결과로 답을 채운다. 미리 써 둔 것은 문장뿐이다(`codex/TrialAssistant.kt`). 설정에서 ChatGPT로 로그인하면 진짜 비서로 바뀐다.
- 가상 eTL에서 막아 둔 것: eTL·게시판(LearningX)·수강편람·서울대 로그인으로 나가는 모든 요청, 캘린더 연동(실제 캘린더에 쓰지 않음), eTL 링크 열기(안내만 표시).
  학식 메뉴(공개 페이지)·공개 기출 자료 찾기·알림·위젯은 그대로 동작한다.
- 처음 쓰는 폰에서만 들어갈 수 있다(eTL 토큰이나 실제 데이터가 있으면 버튼이 안 보인다). 0.6.0부터 정식 빌드에도 학교 고르기가 있어, 심사자는 서울대학교를 골라야 버튼이 보인다(연세대·KAIST 연결 화면에는 없다). 끝내면 가상으로 생긴 대화·파일·일정을 모두 지우고 eTL 연결 단계로 돌아간다.

Play Console → 앱 콘텐츠 → 앱 액세스 권한("일부 기능이 제한됨")에 아래 안내를 넣는다. 2026-12-02 S908N·Play 빌드 0.4.6·0.4.7로 비서가 필요 없는 부분을 확인하고 안내문을 실제 화면에 맞췄다(비서 질문·답변 신고는 ChatGPT 로그인이 없어 확인 전, `docs/play-console.md` "확인하지 못한 것"). 체험용 비서(3·5번의 "ChatGPT 없이")는 0.4.9부터 들어 있다. S908N에서 debug 빌드(별도 패키지)로 네 질문·멈춤·신고 창·가상 eTL 끝내기까지 확인했고, Play release 빌드로는 확인 전이다(CLAUDE.md 가상 eTL 문단).

**심사 안내(한국어)**

1. 앱을 새로 설치해 열고 **시작하기**를 누릅니다. "어느 학교에 다니세요?" 화면에서 **서울대학교**를 고르고 **다음**을 누릅니다(0.6.0부터. 가상 eTL은 서울대 화면에만 있습니다).
2. "eTL에 연결할게요" 화면 아래의 **가상 eTL로 테스트하기**를 누릅니다. 서울대 계정이나 eTL 토큰은 필요 없습니다. "가상 eTL로 연결됐어요"가 보이면 **다음**을 누릅니다.
3. 심사에는 ChatGPT 계정이 필요 없습니다. ChatGPT 로그인 화면에서 파란 버튼 아래의 **ChatGPT 없이 체험하기**를 누릅니다(바로 다음 단계로 넘어갑니다). 이때 비서는 기기 안에서만 돌고 OpenAI로 아무것도 보내지 않으며, 5번의 네 질문에만 미리 정한 예시 답변으로 답합니다.
   본인의 ChatGPT 계정이 있으면 대신 **ChatGPT로 로그인**(무료 계정 가능)을 눌러 진짜 비서를 쓸 수 있습니다(나중에 설정 → ChatGPT 계정에서도 가능).
4. 알림 단계는 **다음**(또는 **나중에 할게요**), 학식 단계는 **건너뛰기**(또는 식당을 고르고 **다음**)로 넘기고 **비서 시작하기**를 누릅니다. 홈 화면이 열리면 맨 아래 **영민이에게 물어보기** 칸에 질문을 입력합니다. 홈과 채팅 화면 위에 "가상 eTL 사용 중"이 계속 표시됩니다(체험 중이면 "가상 eTL 사용 중 · ChatGPT 없이 체험 중이라 답변은 미리 정한 예시예요").
5. **ChatGPT 없이 체험할 때** 해 볼 것(새 대화 화면의 예시 질문도 이 네 개입니다). 날짜·제목·개수·저장 위치는 앱이 실제로 가상 자료를 조회한 결과이고, 답변 말풍선 위에 "체험용 예시 답변"이 붙습니다. 다른 질문에는 이 네 질문 목록으로 답합니다.
   - "이번 주 마감 알려줘" → 가상 과목의 이번 주 과제와 제출 상태를 조회합니다(eTL 과제 조회).
   - "회로이론 강의자료 받아서 요약해줘" → 샘플 PDF를 폰의 Download/etl/에 받고(채팅에 파일 카드) 읽은 뒤 요약합니다.
   - "시험 공지 보고 내 일정에 넣어줘" → 가상 시험 공지를 읽어 시험(날짜·시간·장소·준비물)을 내 일정에 넣고 채팅에 기록 한 줄을 남깁니다(왼쪽 메뉴 → 내 일정에서 확인·삭제).
   - "회로이론 모의고사 PDF 만들어줘" → 수식이 든 모의고사 PDF를 기기 안에서 만들어 파일 카드로 붙입니다.
   - 답하는 중에는 보내기 버튼이 멈춤 버튼으로 바뀌고, 누르면 "답변을 멈췄어요"가 남습니다.
   - AI 답변 신고는 체험 답변에도 그대로 됩니다(아래, 신고 메일의 "AI 모델" 칸은 "체험용 예시 답변").

   **ChatGPT로 로그인했을 때** 해 볼 것:
   - "이번 주 마감 과제 알려줘" → 가상 과목의 과제와 제출 상태를 조회합니다.
   - "회로이론 강의자료 찾아서 요약해줘" → 샘플 PDF를 받아 읽고 요약합니다.
   - "회로이론 기초 회로 연습 성적 알려줘" → 점수와 점수 분포를 보여 줍니다.
   - "내일 오후 2시에 스터디 일정 추가해줘" → 폰 안의 "내 일정"에 추가하고 채팅에 기록을 남깁니다(왼쪽 메뉴 → 내 일정에서 확인·삭제).

   **어느 쪽이든**:
   - 왼쪽 메뉴의 **내 일정**, **시간표**, **성적 통계**, 설정 → 알림의 "지금 확인"(누를 때마다 가상 과제 마감·공지 알림).
   - AI 답변 신고: 비서 답변 아래 깃발 아이콘 → 앱 안 화면에서 사유·메모를 고르고 보낼 내용을 확인 → **메일로 보내기**(기기의 메일 앱에 개발자 주소로 채워짐). 신고한 답변에는 "신고했어요"가 남습니다.
6. 끝내기: 설정 → **가상 eTL 끝내기**. 가상으로 생긴 데이터를 모두 지우고 앱이 다시 시작돼 첫 안내부터 진행합니다.

실제 eTL 연결(서울대 로그인, 토큰 붙여넣기)·게시판·캘린더 연동은 서울대 계정이 있어야 해서 가상 eTL에서는 확인할 수 없습니다.

**Review instructions (English)**

This app is an assistant for Seoul National University's learning system (eTL). Real use needs an SNU account, so the app includes a built-in demo mode ("가상 eTL", virtual eTL) with fictional courses. No SNU account or token is needed.

1. Install and open the app, then tap **시작하기** (Start).
2. On the "eTL에 연결할게요" (Connect to eTL) screen, tap **가상 eTL로 테스트하기** (Test with virtual eTL) at the bottom, then **다음** (Next).
3. No ChatGPT account is needed for review: on the ChatGPT sign-in screen tap **ChatGPT 없이 체험하기** (Try without ChatGPT) below the blue button; the guide moves to the next step. The assistant then runs only on the device, sends nothing to OpenAI, and answers the four questions in step 5 with predetermined example answers.
   If you have your own ChatGPT account, you can instead tap **ChatGPT로 로그인** (Sign in with ChatGPT, a free account works); answers are then generated by the real model through that account (also later from Settings → ChatGPT 계정 (ChatGPT account)).
4. On the notification step tap **다음** (Next) or **나중에 할게요** (Later). On the cafeteria-menu step tap **건너뛰기** (Skip), or pick a cafeteria and tap **다음**. Then tap **비서 시작하기** (Start). The home screen opens; type questions in the **영민이에게 물어보기** (Ask Young Mini) box at the bottom. A banner "가상 eTL 사용 중" (Using virtual eTL) stays at the top of the home and chat screens.
5. **Without ChatGPT** (trial assistant), ask these four questions in Korean; they are also shown as example questions in a new chat. Each one runs the app's real tools on the fictional data, so dates, titles, counts and file locations come from those results; only the wording is prewritten. Trial answers carry the label "체험용 예시 답변" (Example answer for trial). Any other question gets the list of these four.
   - "이번 주 마감 알려줘" (What is due this week?) — lists this week's fictional assignments with their submission status.
   - "회로이론 강의자료 받아서 요약해줘" (Download and summarise the Circuit Theory lecture file) — saves a sample PDF to Download/etl/ on the phone (a file card appears in the chat), reads it and summarises it.
   - "시험 공지 보고 내 일정에 넣어줘" (Read the exam announcement and add it to my schedule) — reads a fictional exam announcement, adds the exam (date, time, room, supplies) to the on-device "내 일정" (My schedule) list and logs it in the chat.
   - "회로이론 모의고사 PDF 만들어줘" (Make a Circuit Theory mock exam PDF) — creates a mock exam PDF with formulas on the device and attaches it as a file card.
   - While an answer is running the send button becomes a stop button. The flag icon (reporting, below) also works on trial answers.

   **With ChatGPT**, things to try (type in Korean or English):
   - "이번 주 마감 과제 알려줘" (What is due this week?) — lists fictional assignments with their submission status.
   - "회로이론 강의자료 찾아서 요약해줘" (Find and summarise the Circuit Theory lecture file) — downloads and reads a sample PDF.
   - "회로이론 기초 회로 연습 성적 알려줘" (Show my grade for the basic circuits exercise) — shows a score with class statistics.
   - "내일 오후 2시에 스터디 일정 추가해줘" (Add a study session tomorrow at 2 pm) — adds an item to the on-device "내 일정" list and logs it in the chat.

   **Either way**:
   - Side menu: **내 일정** (My schedule), **시간표** (Timetable), **성적 통계** (Score statistics). Settings → 알림 → "지금 확인" posts notifications for the fictional assignments and announcements (every time you tap it).
   - Reporting AI content: tap the flag icon under any assistant answer. An in-app form lets you pick a reason (offensive or harmful, dangerous advice, personal information, incorrect, other), add a note and preview exactly what will be sent; **메일로 보내기** (Send by email) fills the device's mail app addressed to the developer. The answer is then marked "신고했어요" (Reported).
6. To leave: Settings → **가상 eTL 끝내기** (End virtual eTL). Everything created in demo mode is deleted and the app restarts from the first-run guide.

In demo mode the app sends nothing to the university's eTL, board, course-catalog or login servers, does not write to the device calendar, and does not open eTL links. Connecting a real eTL account (SNU sign-in or pasting a token), the course board, and calendar sync require an SNU account and cannot be exercised in demo mode.

## 릴리스 규칙

- 태그: `v<versionName>` (예: `v0.1.8`). 버전 올림 커밋을 main에 push한 뒤 그 커밋에 태그를 단다.
- 제목: `영민이 <버전>`.
- asset: `youngmin-v<버전>.apk`와 `youngmin-v<버전>.apk.sha256`(`sha256sum` 출력 형식). **앱 안 업데이트는 `.sha256`이 없으면 설치하지 않는다**(브라우저로 받기만 남는다). APK는 `~/shared/`, `.sha256`은 저장소의 `releases/`(git 무시, 로컬 기록용)에 만든 것과 같은 파일. 업로드 뒤에는 GitHub Release에 같은 파일이 있으므로 로컬 `.sha256`은 지워도 된다.
- **사용자 요청(2026-11-23): 앞으로 다운로드 파일명은 반드시 버전을 포함한다.** 릴리스 본문·채팅 안내·앱 내 업데이트의 다운로드 링크는
  `…/releases/download/v<버전>/youngmin-v<버전>.apk`를 쓴다. `scripts/github-release.sh`도 이 링크를 본문에 자동으로 넣는다.
- **버전 없는 `youngmin.apk`도 매 릴리스에 같이 올린다(2026-12-07 사용자 결정)**: 같은 APK(sha256 같음)를 이름만 바꿔 올리고,
  홍보글처럼 오래 남는 안내에는 늘 최신을 받는 `https://github.com/manig235/ETLAssistant/releases/latest/download/youngmin.apk`를 쓴다.
  `scripts/github-release.sh`가 자동으로 올린다. 앱의 업데이트 확인은 이 별칭을 고르지 않고 `youngmin-v<버전>.apk`를 쓴다.
- 초안(draft)이나 사전 배포(prerelease)로 올리면 앱이 알리지 않는다. 시험할 때만 그렇게 쓴다.
- 반드시 전용 키(`~/.android/youngmin-release.jks`)로 서명한 release APK만 올린다. 다른 키면 기존 설치본 위에 업데이트되지 않는다.

## 절차

배포할 커밋의 main Android CI(단위 테스트·debug 빌드·Lint·서명 없는 R8)가 모두 통과했는지 확인한다.
PR에서는 단위 테스트·debug 빌드와 Lint가 별도 작업으로 실행되고 보고서는 7일 보관된다.
CI에는 배포 서명 키를 넣지 않으며, release APK 서명·업로드는 아래 절차대로 로컬에서 한다.

```
./gradlew testDirectDebugUnitTest assembleDirectRelease
cp app/build/outputs/apk/direct/release/app-direct-release.apk ~/shared/youngmin-v0.1.8.apk
mkdir -p releases && (cd ~/shared && sha256sum youngmin-v0.1.8.apk) > releases/youngmin-v0.1.8.apk.sha256
cp ~/shared/youngmin-v0.1.8.apk ~/shared/youngmin.apk
git push origin main
gh release create v0.1.8 ~/shared/youngmin-v0.1.8.apk releases/youngmin-v0.1.8.apk.sha256 ~/shared/youngmin.apk \
  --target main --title "영민이 0.1.8" --notes-file notes.md
# gh가 없으면: GITHUB_TOKEN=… scripts/github-release.sh 0.1.8 notes.md (youngmin.apk까지 올림) 또는 GitHub 웹에서 같은 규칙으로
```

`GITHUB_TOKEN`은 이 저장소에 contents 쓰기 권한이 있는 fine-grained 토큰. 저장소·셸 기록에 남기지 않는다(예: `read -s GITHUB_TOKEN; export GITHUB_TOKEN`).

## 릴리스 본문 템플릿

```
## 바뀐 점
- …

## 설치
- [youngmin-v0.1.8.apk 다운로드](https://github.com/manig235/ETLAssistant/releases/download/v0.1.8/youngmin-v0.1.8.apk)

받아서 설치하세요. 브라우저나 파일 앱에서 "출처를 알 수 없는 앱 설치"를 한 번 허용해야 할 수 있어요.

- 0.1.6 이상을 쓰고 있다면 그대로 업데이트돼요.
- **0.1.5 이하를 쓰고 있다면** 서명 키가 바뀌어서 업데이트되지 않아요. 영민이를 지우고 다시 설치해 주세요.
  이때 폰 안의 eTL 토큰·ChatGPT 로그인·내 마감·대화가 지워져요.

서울대학교의 공식 앱이 아니에요. sha256은 `youngmin-v0.1.8.apk.sha256`에 있어요.
```

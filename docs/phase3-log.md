# Phase 3 기록: 알림

AI 없이 앱 코드(WorkManager)만으로 마감·공지를 알린다. 코드는 `notify/` 패키지.

- 구성: `NotifyModels`(설정/스냅샷), `NotifySettingsStore`, `SnapshotFetcher`(eTL 조회), `NotificationPlanner`(무엇을 알릴지, 순수 함수),
  `BriefBuilder`(브리핑 문구), `NotificationPoster`(채널 deadline/announcement/brief), `NotifyScheduler`/`NotifyRunner`와 워커.
- 설정: 마감 알림, 새 공지 알림, 정기 브리핑(최대 2개 시각), 확인 주기(처음엔 1/3/6/12시간 선택, 지금은 1시간 고정), 방해 금지(브리핑은 예외),
  잠금화면 내용 숨김. 모든 변경은 즉시 저장하고 `NotifyScheduler.apply`로 다시 예약한다.
- 중복 방지: `NotifyState`에 이미 알린 항목을 기록한다. 새 공지는 첫 확인에서 기준선만 잡고 이후 새 글만 알린다.
- 테스트: 단위 테스트 226개(순수 로직 위주)가 통과한다.
- **아직 못 한 것**: 앱을 오래 닫아 둔 상태에서 주기 작업이 실제로 도는지(삼성 절전), 알림 권한 거부 흐름의 기기 확인,
  (2026-11-21: `SnapshotFetcher`와 `EtlTools.digest`의 강의별 과제 조회를 `CourseAssignments.fetch`로 합쳤다.)

## eTL 알림을 원문으로 바로 연결 (2026-11-23, 0.2.8)

- 이전에는 알림 본문을 누르면 채팅을 열고 펼친 뒤의 "eTL에서 열기"만 원문으로 연결했다. 이제 유효한 eTL 링크가 있는 알림은 본문과 버튼에 같은 이동 동작을 사용한다. 접힌 알림에서도 본문을 눌러 이동할 수 있다.
- 성적·새 과제·마감 변경·마감 임박 알림은 URL이 없거나 부적절하면 과목·과제 ID로 과제 주소를 복원한다. 공지는 과목·공지 ID로 원문 주소를 복원한다. 외부 호스트·HTTP·제어문자가 섞인 주소를 그대로 열지 않는다.
- 한 강의의 묶음은 강의 화면, 여러 강의의 묶음은 eTL 홈, eTL 수업은 강의 화면, 토큰 오류는 eTL 설정으로 연결한다. 브리핑은 영민이 앱으로 연결하며, eTL과 관계없는 직접 등록 일정에는 eTL 링크를 만들지 않는다.
- 알림 기록에도 복원된 주소가 저장된다. 이미 발송한 과거 알림을 다시 울리거나 중복 방지 기록을 초기화하지 않으며, 업데이트 뒤 새로 만드는 알림부터 적용한다.
- 검증: 전체 단위 테스트 426개 중 425개 통과·기존 제외 1개. 누락/외부 과제 링크 복원, 정상 상세 링크 유지, 공지 링크 복원, 강의별/여러 강의 묶음, 내 일정 제외, 브리핑의 앱 이동 유지와 교수명 캐시 정리를 검사했다. 로컬 release 빌드 성공, Lint 오류 0건.

## 마감 알림 시점 선택과 제시간 알람 (2026-11-20)

- 기본 시점을 3일, 24시간, 3시간, 1시간 전으로 바꿨다. 설정에서 1·3·6·12시간, 1·2·3·7일 중 여러 개를 고른다(최소 1개).
  예전 버전은 시점을 고르는 화면이 없었으므로 저장값(72, 24)을 새 기본값으로 올린다(`deadlineWindowsVersion` 2).
- 주기 확인만으로는 "1시간 전" 알림이 확인 간격만큼 늦을 수 있다. 확인할 때마다 다음 알림 시점
  (`NotificationPlanner.nextDeadlineCheckAt`)에 `AlarmManager.setAndAllowWhileIdle` 알람을 하나 건다(`DeadlineAlarm`).
  울리면 eTL을 다시 조회하므로 그사이 제출한 과제는 알리지 않는다.
  정확한 알람 권한은 쓰지 않는다. 권한 없는 알람은 남은 시간의 75%(최대 1시간)까지 늦게 울린다(SM-S908N에서 `window=+1h` 확인).
  그래서 목표가 멀면 중간 알람(네트워크 없이 다시 걸기만 함)으로 다가가고 마지막 8분 안에서만 목표에 건다(`NotifySchedule.nextAlarm`).
  계산상 최대 지연은 약 6분이고 목표 하나에 몇 번(보통 3~6번) 깨어난다.
  재부팅하면 알람이 사라지지만 다음 주기 확인이 다시 건다.
- 첫 실행 안내의 브리핑 시각에 "직접 선택"을 넣었다(설정 화면은 원래 시각 선택기로 고를 수 있었다).
- 기기(SM-S908N, Android 14)에서 "지금 확인" 뒤 중간 알람이 목표 1시간 5분 전에 걸리는 것을 확인했다.
- **아직 못 한 것**: 알람이 실제로 울려 제시간에 알림이 오는지(절전 상태 포함).

## 마감 알림 시점 직접 추가(분 단위)와 "눌러서 바꿀 수 있음" 표시 (2026-11-20)

- 시점 저장 단위를 분으로 바꿨다(`deadlineWindowsMinutes`, 저장 버전 3). 버전 2(시간 단위)는 ×60, 버전 1은 기본값으로 올린다.
- 설정의 시점 칩 끝 "+ 직접 추가"에서 숫자와 단위(분/시간/일)로 넣는다. 범위 10분~14일, 최대 12개. 직접 넣은 값도 칩으로 보이고 눌러서 끈다(마지막 하나는 못 끈다).
  이름은 `30분`, `1시간 30분`, `24시간`, `2일`처럼 보인다.
- 중복 방지 키를 `deadline-m:{강의}:{과제}:{분}`으로 바꿨다. 예전 키(`deadline:…:{시간}`)로 기록된 알림도 알린 것으로 인정해 업데이트 직후 같은 알림이 다시 오지 않는다.
- 브리핑 시각과 방해 금지 시작·종료를 연필 아이콘이 붙은 테두리 버튼으로 바꾸고, "시각을 눌러 바꿀 수 있어요", "눌러서 켜고 끌 수 있어요" 안내를 달았다.
- SM-S908N에서 확인: 버전 2 설정(3일·24·3·1시간)이 그대로 올라옴, "직접 추가"로 30분을 넣자 칩과 요약 문구에 나타남(시험 뒤 원래대로 끔), 연필 아이콘 표시.

## 알림 설정 정리: 시점은 ×로 지우고 + 추가로 더하기, 확인 주기 1시간 고정 (2026-11-21)

- 마감 알림 시점 칩은 켜진 시점만 보이고, 모든 칩(기본값 포함)에 ×가 있다. 마지막 하나는 지우지 않고 "알림 시점이 하나는 있어야 해요…"를 보인다.
  "+ 추가"는 자주 쓰는 시점 빠른 버튼(이미 있는 값은 ✓로 비활성)과 숫자·단위 직접 입력. "기본값으로 되돌리기"는 기본값이 아닐 때만 보인다.
  저장은 원래 "켜진 분 목록" 하나라(버전 3) 마이그레이션은 필요 없었다.
- 확인 주기 선택을 없애고 1시간으로 고정했다(`NotifySettings.CHECK_INTERVAL_HOURS`). 예전 저장값은 저장할 때 지운다. 앱이 시작할 때(`Phase0App`) `NotifyScheduler.apply`가 불려 기존 사용자도 1시간 주기로 다시 예약된다(UPDATE 정책).
- 설정 알림 섹션의 설명 캡션(맨 위 안내, 브리핑 시각 안내, 시점 안내)을 뺐다. 연필 아이콘 버튼은 그대로.
- SM-S908N 확인: 기본 칩(3시간) 삭제 → 빠른 버튼으로 다시 추가 → 30분 직접 추가 → 삭제 → 기본값으로 되돌리기, WorkManager DB에서 notify-check 주기 60분(flex 15분).

## 제시간 알람 60초 접근, 공지·변경 채널 팝업, 재부팅 재예약, 기본 10분 전 (2026-11-22)

- 사용자 보고: "직접 등록한 알림이 안 뜬다", "카톡처럼 위에 팝업으로 뜨는지". SM-S908N에서 확인했다.
  - 사용자 폰에는 내 마감이 하나도 저장돼 있지 않았다(`my_deadlines.xml` 없음). 울릴 알림이 없었다.
  - 테스트 내 마감(23:50 알림)은 울렸지만 23:53:05에 떴다. 3분 39초 앞에 건 마지막 알람이 허용 창(2분 44초) 끝에서 울렸다.
    삼성은 권한 없는 알람을 거의 항상 창 끝에 울린다. 위 "최대 약 6분" 계산이 그대로 나온 것이다.
  - 마감(deadline) 채널은 HIGH라 홈 화면·앱 안에서 팝업으로 뜨는 것을 캡처로 확인했다. 브리핑(DEFAULT)은 알림창에만 들어간다.
  - 방해 금지 꺼짐, 대기 버킷 ACTIVE, 백그라운드 제한 없음, 알림 권한 허용, 헤드업 전역 설정 켜짐. 한 시간 주기 확인과 13:00 브리핑은 로그상 정상.
- 마지막 알람 거리를 8분에서 60초로 줄였다(`NotifySchedule.ALARM_FINAL_MILLIS`). 그 전에는 남은 시간의 절반 뒤에 중간 알람을 건다.
  창 끝에서 울려도 남은 시간이 1/8로 줄어 보통 3~4번 만에 1분 안에 들어오고, 최악 지연은 45초(단위 테스트로 확인).
  재측정: 23:57 알림이 23:57:29에 팝업으로 떴다(20초 여유 포함).
- 공지·새 과제/마감 변경/성적 채널을 HIGH로 올렸다. 채널 중요도는 만든 뒤 바꿀 수 없어 ID를 `announcement_v2`, `change_v2`로 바꾸고 옛 채널을 지운다.
  옛 채널을 사용자가 꺼 두었으면 새 채널도 끈 채로 만든다. 알림 기록의 옛 ID도 같은 이름으로 보인다. 기기에서 새 채널 importance 4, 옛 채널 `mDeleted=true` 확인.
- `SystemEventReceiver`: BOOT_COMPLETED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED에서 `NotifyScheduler.apply` + `DeadlineAlarm.rearm`.
  저장된 목표가 지났으면 바로 확인 작업을 돌려 늦게라도 보낸다(`NotifySchedule.rearmAction`). 기기에서 업데이트 설치 때 "예약 되살림: MY_PACKAGE_REPLACED" 로그와
  알람 유지 확인. 셸은 BOOT_COMPLETED를 보낼 수 없어(SecurityException) 실제 재부팅 확인은 남았다.
- 마감 알림 기본 시점을 3일·24시간·3시간·10분 전으로 바꿨다("1시간 전" → "10분 전"). 추가 대화상자 빠른 버튼에 10분·30분을 넣었다.
  저장된 설정이 있으면 기본값을 쓰지 않으므로 기존 사용자(이 폰: 24시간·3시간·1시간)는 설정에서 직접 바꿔야 한다.

## 앱을 닫아 두면 알림이 안 온다: 받아 둔 과제 폴백, 배터리 최적화 예외 (2026-11-22)

- 사용자 보고: "앱을 켠 상태에서만 알림이 오고, 앱을 끄면(백그라운드) 안 온다." 앱 안에서는 과제가 보이는데 브리핑에는 과제 없이
  "※ 일부 항목을 조회하지 못했어요"만 떴다. 이 문구는 `Snapshot.errors`가 있을 때만 붙는다(강의 목록은 받았는데 과제 조회가 실패했거나,
  당시 오류를 앱 로그에 남기지 않아 어떤 예외였는지는 알 수 없었다).
- SM-S908N(Android 14)에서 재현은 되지 않았다. 앱을 홈으로 보내 cached/frozen 상태(procState 16, Freecess FZ)로 둔 채 화면을 끄고
  JobScheduler로 브리핑·확인 작업을 강제로 돌려도 eTL 조회가 정상이었다. 밤사이 한 시간 주기 확인도 "조회 오류 0"으로 돌았다.
  logcat의 `MARs:ActiveTrafficFilter: filter : kr.snu.etlassistant.phase0`는 Gmail 등과 같이 찍히는 삼성 로그이고 실제 차단은 보지 못했다.
  즉 원인(삼성 절전·백그라운드 DNS 차단, 동시 요청 일부 끊김 등)은 이 기기에서 확정하지 못했다. 사용자가 본 폰에서 다음에 실패하면 아래 로그로 확인한다.
- 대책
  - **진단 로그**: 확인·브리핑 때 `Snapshot.errors`를 앱 로그(`[notify] 조회 오류 N건: …`, 강의명·경로·예외 클래스만)에 남긴다. 전체 실패도 `eTL 조회 실패: …`.
  - **실패한 과목 한 번 더**: 과제 조회가 연결 끊김·시간 초과(`EtlException.kind` network/timeout)로 실패한 과목만 차례로 한 번 더 받는다(`SnapshotFetcher.retryFailed`).
  - **받아 둔 과제 폴백**(`SnapshotFallback`): 실패한 과목은 마지막으로 성공한 과제 목록(`SnapshotCache`, 3일 이내)으로 메운다. 강의 목록부터 실패하면 전체를 저장본으로.
    저장 뒤 마감이 지난 미제출 온라인 과제는 누락으로 본다. 브리핑은 마지막 재시도(4번째)에서만 저장본으로 보내고 끝에
    "※ eTL에서 지금 받지 못한 과제는 N시간 전 받아 둔 정보예요"를 붙인다(그 전 시도는 연결이 돌아오길 기다린다). 주기 확인은 저장본으로 마감 알림을 보내고
    (알림 본문에 같은 줄) 결과를 RETRY로 남겨 다시 시도한다. 새 공지 기준선·새 과제/마감 변경 비교는 실제로 조회됐을 때만 한다.
  - **배터리 최적화 예외 요청**(`BatteryOpt`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, APK 직접 배포): 첫 실행 안내 알림 단계와 설정 알림 카드에
    "배터리 제한 풀기" 버튼, 예외가 아니면 채팅 화면 위 경고 배너(알림 꺼짐 다음 순위, 닫으면 7일 숨김). 삼성 "절전 앱·딥 슬립 앱" 안내 문구를 같이 보인다.
- 기기 확인(SM-S908N): `cmd connectivity set-chain3-enabled true` + `set-package-networking-enabled false`로 앱 네트워크를 막고(UnknownHostException, 사용자가 본 백그라운드 DNS 실패와 같은 예외)
  백그라운드에서 브리핑 작업을 돌렸다. 시도 1~3은 RETRY, 4번째에 "7분 전 받아 둔 정보" 줄이 붙은 브리핑이 과제 5건·누락 1건으로 나갔다. 막은 것을 풀고
  `deviceidle whitelist +pkg`(예외와 같은 상태)로 백그라운드 브리핑을 돌리면 정상 조회(뒤에 원래대로 되돌림).
- 확인하는 몇 초 동안만 띄우는 포그라운드 서비스(`setForeground`)는 넣지 않았다. 이 기기에서는 예외 없이도 백그라운드 조회가 됐고, 예외 상태에서도
  실패한다는 증거가 없었다(사용자 결정: 예외 상태에서도 실패가 확인될 때만 넣는다). 설정 화면·안내 화면의 새 버튼은 기기 화면으로는 확인하지 못했다.

### 실측: 증상이 나는 폰(SM-S938N, Android 17, release 0.1.7)에서 원인 확인 (2026-11-22)

- **절전 모드가 켜져 있었다**: `settings global low_power=1`, `low_power_sticky=1`(사용자가 직접 켬), `low_power_back_data_off=1`(삼성 "백그라운드 데이터 제한").
  netpolicy: `UID=10517 … blocked_state={blocked=BATTERY_SAVER|APP_BACKGROUND,allowed=NONE,effective=BATTERY_SAVER|APP_BACKGROUND}`.
  connectivity: `BLOCKED 10517(…) on netId 121: c1`(= BATTERY_SAVER 0x1 | APP_BACKGROUND 0x40 | OEM_DENY 0x80).
- **작업이 아예 시작되지 않는다**: WorkManager 작업(네트워크 제약 CONNECTED)이 `Unsatisfied constraints: CONNECTIVITY`로 남는다. 15분 주기 진단 빌드로
  정해진 시각(12:44)을 7분 넘게 지나도(충전 중이라 절전 차단은 빠지고 `blocked=APP_BACKGROUND`만 남은 상태) 실행되지 않았다.
  JobScheduler 기록에도 이 앱 작업은 `active-top`(앱이 화면에 있을 때)으로만 돌았다. 11:59 브리핑은 사용자가 앱을 연 순간 밀려 있던 작업이 돈 것.
- **강제로 돌리면 네트워크가 막혀 실패**: `cmd jobscheduler run -f`로 브리핑을 돌리면 작업 중에는 APP_BACKGROUND만 풀리고(`41 → 1`) BATTERY_SAVER는 남아
  즉시 RETRY. `deviceidle whitelist +pkg`(배터리 최적화 예외와 같은 상태)를 주면 `allowed=POWER_SAVE_ALLOWLIST…,effective=NONE`, `UNBLOCKED … 0`이 되고
  강제 실행한 브리핑이 1.4초 만에 새 정보(과제 5건, "받아 둔 정보" 줄 없음)로 나갔다.
- **삼성 Freecess·OEM 차단**: 앱이 백그라운드에서 얼려지면(`mFreezedPackages … Pkg kr.snu.etlassistant.phase0`) `MARs:ActiveTrafficFilter: filter : kr.snu.etlassistant.phase0`와 함께
  OEM_DENY(0x80)가 걸린다. 이 상태에서는 화이트리스트를 줘도 `BLOCKED … 80`이 남아 네트워크 제약 작업이 시작되지 않았다(위 성공은 설치 직후 얼려지기 전이었다).
  S908N(Android 14)에는 APP_BACKGROUND 차단이 없고 작업이 먼저 시작돼 Freecess가 풀어 줬기 때문에 재현되지 않은 것으로 본다.
- 업데이트 설치(install -r) 뒤 앱을 열지 않아도 MY_PACKAGE_REPLACED로 작업·알람이 다시 예약되고 주기 확인이 한 번 돌았다(설치 직후 임시 허용 창에서 조회 성공).
- 남은 일: 네트워크 제약(CONNECTED)을 빼서 작업이 시간만 되면 시작되게(시작되면 Freecess가 풀고 작업 중 APP_BACKGROUND가 풀린다) 하는 수정이 유력하나,
  자연 실행으로 검증하지 못했다. 배터리 예외만으로 OEM_DENY가 풀리는지도 확인하지 못했다.

### 실측 2: 절전 모드를 끈 S938N, 절전 모드를 켠 S908N — 네트워크 제약 제거, 브리핑 재시도, 절전 모드 안내 (2026-11-22)

시험 방법: 앱 화면을 열면 결과가 오염되므로, 진단 빌드가 `ACTION_MY_PACKAGE_REPLACED`(`adb install -r` 직후, 앱을 열지 않아도 옴)에서
몇 분 뒤 한 번짜리 작업(확인 작업 제약 없음/CONNECTED, 브리핑)과 `setAndAllowWhileIdle` 알람을 예약하게 했다(커밋하지 않음).
관찰은 `logcat -b all`, 5초 간격 `dumpsys netpolicy | grep 'UID=… state'`, `dumpsys connectivity`의 BLOCKED 이력, `dumpsys jobscheduler`의 START/STOP 이유, `am_freeze`/`am_unfreeze`.
로그 사본: `~/40_Archive/etl-diag-logs-2026-11-22/`(`s938/`, `s908b/`, 저장소 밖).

- **S938N, 절전 모드 끔(APP_BACKGROUND·앱 얼림만 남음)**: 설치 4분 뒤 예약한 확인 작업(제약 없음/CONNECTED 둘 다)이 13:07:08 제시간에 JobScheduler로 시작,
  `sync unfroze … kr.snu.etlassistant.phase0`로 얼림이 풀리고 실행 중 `UNBLOCKED 10517 … 0`(`allowed=NOT_IN_BACKGROUND, effective=NONE`), 새 조회 성공("조회 오류 0").
  작업이 끝나고 5~10초 뒤 `BLOCKED … 40`(APP_BACKGROUND)이 돌아오고 `Destroyed live tcp sockets for uids={10517}`.
  알람 경로: 13:09:08 예약(창 4분 30초) → 13:13:38 수신 → 13:13:43 확인 작업 SUCCESS.
- **"일부 항목을 조회하지 못했어요"의 메커니즘(S938N)**: 13:09:37 브리핑 작업이 시작 100ms 만에 `STOP … olaf`(삼성 OLAF). WorkManager가 앱 안에서 attempt 1로
  이어 돌렸는데 작업 밖이라 약 5초 뒤 APP_BACKGROUND가 돌아와 소켓이 끊기고 3건이 `UnknownHostException` → 일부만 받은 브리핑.
- **S908N(Android 14), 절전 모드 켬**(`low_power=1`, 실행 중에도 `blocked=BATTERY_SAVER, effective=BATTERY_SAVER`):
  - CONNECTED 확인 작업은 `Unsatisfied constraints: CONNECTIVITY`로 **시작되지 않았다**(다음 install -r의 임시 허용 창에서야 돌았다).
  - 제약 없는 확인 작업은 13:30:22 제시간에 시작됐지만 조회는 `SocketTimeoutException`/`UnknownHostException` → 받아 둔 과제로 메움, 백오프로 최대 3번 재시도 뒤 다음 주기.
  - 브리핑(제약 없음)은 시도 0~2 RETRY, 4번째(13:35:02)에 "브리핑 전송 (받아 둔 정보: 8분 전)".
  - 알람 경로도 같다(13:36:51 수신 → 조회 실패 → 받아 둔 과제). `setAndAllowWhileIdle`의 임시 허용은 절전 모드 차단을 풀지 않았다
    (설치 직후 MY_PACKAGE_REPLACED 때만 잠깐 `allowed=POWER_SAVE_ALLOWLIST`가 보였다).
  - **짧은 포그라운드 서비스 측정**: 배터리 최적화 예외가 없으면 백그라운드 작업에서 `startForegroundService()`가
    `ForegroundServiceStartNotAllowedException(mAllowStartForeground false)`로 막힌다. 예외(`deviceidle whitelist +pkg`)면 서비스 없이도 이미
    `allowed=POWER_SAVE_ALLOWLIST|POWER_SAVE_EXCEPT_IDLE_ALLOWLIST, effective=NONE`이고 새 조회가 성공했다(서비스 시작도 허용됨). 즉 **포그라운드 서비스는
    예외 없이는 띄울 수 없고, 예외가 있으면 필요 없다** → 넣지 않는다.
- **반영한 것**
  - 주기 확인·정기 브리핑의 네트워크 제약(CONNECTED)을 뺐다(`NotifyScheduler.backgroundConstraints = Constraints.NONE`). 막혀 있어도 제시간에 시작해 받아 둔 과제로
    마감 알림·브리핑을 보내고, 절전 모드가 아니면 작업 중 차단이 풀려 새로 조회된다. 재시도는 기존대로 지수 백오프 30초부터 최대 3번. 화면의 "지금 확인"·"지금 브리핑"은 CONNECTED 유지.
  - 브리핑: 일부만 연결 실패(`SnapshotFallback.hasConnectionErrors`, "eTL 연결 실패" 문구)이고 마지막 시도 전이면 보내지 않고 RETRY(다음 시도는 대개 네트워크가 열린 작업 안에서 돈다).
  - 절전 모드 안내(`BatteryOpt.POWER_SAVE_HINT`, `isPowerSaveMode`): 절전 모드이면서 배터리 최적화 예외가 아닐 때만 채팅 배너(`NotifyProblem.PowerSave`, 누르면 예외 요청, 7일 숨김),
    설정 알림 카드, 첫 실행 안내 알림 단계에 "절전 모드에서는 새 과제·공지 알림이 늦을 수 있어요. 이미 받아 둔 마감 알림은 그대로 와요."
- 확인하지 못한 것: 수정본으로 몇 시간·밤새 두는 장기 동작, S938N에서 앱이 얼어 있을 때 제약 없는 작업이 OEM_DENY(0x80)를 넘는지(절전 모드를 끈 시험에서는 OEM_DENY가 보이지 않았다),
  배너·설정 문구의 실제 화면.

## 브리핑이 다음 날로 밀리던 문제 (2026-11-22)

- 원인: `Phase0App.onCreate`가 프로세스가 뜰 때마다 `NotifyScheduler.apply`를 부르고, 브리핑 슬롯을 `ExistingWorkPolicy.REPLACE`·최소 1분 앞으로
  다시 계산했다. 브리핑 작업이 프로세스를 콜드 스타트시키면(삼성이 캐시 프로세스를 자주 죽임) 막 돌려던 오늘 브리핑이 취소되고 내일로 밀렸다.
- 고침: 슬롯마다 예약 시각을 저장(`notify_schedule` prefs)하고, 같은 시각(분) 설정의 예약이 아직 유효하면(4시간 넘게 지나지 않았고 이틀보다 먼 미래도 아님,
  `NotifySchedule.keepBriefTarget`) 다시 넣지 않는다. 브리핑이 끝나면(보냄·건너뜀·포기) `briefFinished`가 그 슬롯 예약을 지우고 다음 것을 잡는다.
  시각·시간대 변경 때만 강제로 다시 계산(`apply(forceBriefs = true)`), 재부팅·업데이트 때는 유지. 단위 테스트 `NotifyScheduleTest`.
- 주기 확인은 `ExistingPeriodicWorkPolicy.UPDATE`라 다시 불러도 주기가 밀리지 않는다(문제 없음). 업데이트 확인은 KEEP.

## 내 마감 반복 (2026-11-23)

- 사용자 요청: "과제 마감 등록할때 반복 주기나 요일 설정 가능하게 해줘". 반복은 없음/매일/매주(요일 여러 개)/격주(요일 여러 개)/매월, 끝 날짜(그날 포함)는 선택.
- 모델: `MyDeadline.repeat`(`MyRepeat`: freq, weekdays, until)에 규칙만 저장하고 회차는 저장하지 않는다. `due`는 첫 회차 기준(시작 날짜와 마감 시각).
  회차는 그때그때 펼친다(`MyDeadlines.occurrences`/`nextOccurrence`/`lastMissed`). 날짜·요일은 KST 기준.
  - 매주·격주에서 요일을 비우면 시작일의 요일. 시작일 전 회차는 없다(화요일 시작·월수 반복이면 첫 회차는 수요일).
  - 격주는 시작일이 든 주(월요일 시작)부터 두 주마다.
  - 매월은 시작일과 같은 날짜, 그 날짜가 없는 달은 **그달 말일로 맞춘다**(31일 시작이면 2/28(윤년 2/29), 4/30). 건너뛰지 않는다.
- 완료: 반복 마감은 회차마다(`doneDates`), "이번만 지우기"는 `skipDates`. 반복 마감의 `done`은 쓰지 않는다. 60일보다 오래된 날짜는 저장할 때 지운다.
- 어디에 어떻게 보이는가
  - 알림·브리핑·위젯(`MyDeadlines.active`): 최근 놓친 회차(7일 이내, 가장 최근 하나만)와 다음 미완료 회차만. 매일 반복이 며칠 치 마감 알림을 한꺼번에 만들지 않게 했다.
    `AssignmentItem.assignmentId`는 회차마다 다르다(`MyDeadlines.itemId` = id × 100000 + epochDay)라 마감 알림 기록(`deadline-m:-1:…`)이 회차별로 남아 매주 다시 울린다.
    반복 없는 마감은 예전처럼 id 그대로(이미 쌓인 알림 기록과 호환).
  - 직접 정한 알림 시각(`reminders`)은 마감과의 간격 그대로 회차마다 따라간다. 앞으로 31일 안의 회차를 본다. 키 `mine-remind:{id}:{분}`은 회차마다 시각이 달라 그대로 회차별.
  - 내 일정 화면: 앞으로 7일의 회차를 모두(완료 포함, 숨김 칩 따름), 그 안에 남은 회차가 없으면 다음 회차 하나를 "그 이후"에, 최근 놓친 회차를 "마감 지남"에.
    행을 누르면 반복 전체를 고친다("고치면 반복 전체에 적용돼요"). 완료 버튼은 그 회차만. 지우기는 "이번만/전체".
  - 비서 `my_deadlines`: 회차마다 한 줄에 `occurrence`·`repeat`. `my_deadline_add|update`에 `repeat`·`weekdays`·`until`, update의 `done`은 `occurrence` 회차에만
    (없으면 최근 놓친 회차, 없으면 다음 회차), `my_deadline_delete`에 `occurrence`를 주면 그 회차만 뺀다.
- 저장 형식: 반복 항목만 `repeat`·`doneDates`·`skipDates` 키가 붙는다. 예전 데이터(키 없음)와 모르는 freq는 반복 없음으로 읽는다.
- 검증: 단위 테스트 `MyDeadlinesRepeatTest`(요일 여러 개, 격주, 31일 매월, 끝 날짜, KST 자정 근처, 회차별 완료·알림 키·직접 알림, 이번만 지우기, JSON 호환, 내 일정·위젯·비서 결과).
  기기에서는 아직 확인하지 못했다(편집 화면 모양, 위젯 완료 버튼, 반복 알림이 실제로 매주 울리는지).

## 제출 직후 자동 점검 (2026-11-23)

- 파일을 받지 않고 제출 정보(메타데이터)만 본다. 과제 목록(`include[]=submission`)의 제출을 `SubmissionCheck.evaluate`(`etl/SubmissionCheck.kt`)로 판정해
  `AssignmentItem.submittedAt`·`check`(늦음, 문제 목록, 첨부 목록 확인 여부)에 넣는다. 판정은 `etl_verify_submission`과 같은
  `EtlLogic.evaluateSubmission`·`checkAttachment`: 누락 표시, 허용되지 않은 제출 방식, 0바이트 첨부, 허용되지 않은 확장자, 파일 업로드인데 첨부 없음.
- 알림(`AssignmentWatch.diff`의 `submits`): 제출 시각이 지난 확인과 다르면(새 제출·다시 제출) 문제가 있을 때만 `submit_check` 채널(HIGH, "제출 확인")로 알린다.
  키 `submit:{과목}:{과제}:{제출 시각}`. **늦음만 있으면 알리지 않는다**(본인이 안다) — 내 일정에 "제출함(늦음)"으로 보인다. 과목별 알림 끄기를 따른다.
  설정 "제출 직후 확인"(`submitAlerts`, 기본 켬). 새 과제·변경 알림을 꺼도 따로 돈다.
- 기준선: `WatchState.submitInitialized`(version 2). 예전 기록에는 제출 시각이 없어서 업데이트 뒤 첫 확인은 기준선만 잡는다.
- 첨부 목록: 파일 업로드 제출인데 목록 JSON에 `attachments` 키가 **아예 없으면** 그 새 제출만 `GET …/submissions/self`로 한 번 더 받는다(확인당 최대 5개).
  받지 못하면 제출 시각을 기록하지 않고 다음 확인에서 다시 본다. **서울대 eTL 목록 응답에 제출 첨부가 들어 있는지는 토큰 없이 확인하지 못했다**
  (Canvas 기본 동작으로는 들어 있다).
- 내 일정: 제출한 eTL 과제 행에 "제출 확인" 버튼(과제 + `submissions/self`, GET 두 번)이 있고 결과를 대화상자로 보여 준다(늦음도 문제로 보인다).
  점검에서 문제가 나온 제출은 "제출·완료 숨김"이어도 보인다("제출함 · 확인 필요"). 마감이 지난 제출 과제는 원래 목록에 없어서 버튼도 없다.
- 검증: 단위 테스트 `SubmitWatchTest`. 기기에서는 확인하지 못했다.

## 새 강의자료 알림 (2026-11-23)

- 주기 확인의 마지막 단계로 **4시간에 한 번**(`NewFiles.INTERVAL_MS`, 마지막 실행 시각 저장, 10분 여유) 현재 학기 강의를 **하나씩 차례로**
  `GET /api/v1/courses/{id}/files?sort=updated_at&order=desc&per_page=30`(첫 쪽만) 본다. 파일은 받지 않는다. 코드 `notify/NewFiles.kt`, 저장 `notify_files`.
- 숨김(`hidden_for_user`)·잠김(`locked_for_user`) 파일은 뺀다. 과목별로 본 파일 ID(최대 500개)를 남기고, 처음 보는 과목은 기준선만 잡는다.
- 파일 탭이 숨겨진 강의(401 권한 없음, 403, 404)는 7일 건너뛴다. 401인데 권한 문구가 없으면(토큰 거부로 판정되는 경우) 다른 과목이 성공했으면 같은 처리,
  모든 과목이 그랬으면 토큰 문제로 보고 아무것도 바꾸지 않는다. 연결 실패는 기준선을 바꾸지 않고, 연속 2번이면 남은 과목은 이번에 건너뛴다.
  성공한 과목이 하나도 없으면 마지막 실행 시각을 바꾸지 않아 다음 확인에서 다시 본다. 모듈(`type=File`)로 대신 보는 것은 넣지 않았다.
- eTL 조회가 실패했거나(`etlOk` 아님) 방해 금지 시간이면 돌지 않는다.
- 알림: 과목별 묶음 "새 강의자료 N개 · 과목명"(파일 이름), 채널 `new_files`는 **DEFAULT**(팝업 없음): 마감처럼 시간이 급하지 않고, 학기 초나 시험 전에는
  여러 과목이 한꺼번에 올려 팝업이 몰릴 수 있어서. 중요도는 채널을 만든 뒤 못 바꾸므로 올리려면 `_v2`로 새로 만들어야 한다.
  과목별 알림 끄기·숨기기를 따르되 기준선은 갱신한다. 설정 "새 강의자료 알림"(`newFileAlerts`, 기본 켬).
- 누르면 채팅이 열리고 "{과목} 새 강의자료 {파일명} 받아줘"(4개 이상이면 "{첫 파일} 외 N개")가 입력창에 채워진다(보내지 않음). "eTL에서 열기"는 과목 파일 화면.
  `Notice.prefill`/`prefillAction`(버튼 이름이 있으면 그 버튼이 채팅을 연다)을 `NotificationPoster`가 처리한다.
- 검증: 단위 테스트 `NewFilesTest`. 서울대 eTL의 `sort=updated_at`·`order=desc` 지원과 파일 탭 숨김 강의의 실제 응답 코드는 기기에서 확인하지 못했다.

## 캘린더 연동·시험·공지 등록 (2026-11-24)

- 캘린더 연동 화면 개편(영민이 → 캘린더 / 캘린더 → 영민이 / 고급). 되가져오기(`CalendarLogic.edits`: 쓴 뒤 다시 읽은 모양과 비교, 내 마감은 반영, eTL·반복 회차는 되돌림, 3번 넘게 되돌리면 받아들임),
  곧바로 맞추기(`CalendarWatch`: 콘텐츠 URI 트리거 작업 5초~60초 + 앱이 떠 있을 때 ContentObserver + 내 일정 열 때), 내 캘린더 읽기(`CalendarReader`, Instances, 종일 일정 UTC 날짜),
  비서 캘린더 도구(`CalendarAssistant`, 되돌리기 `CalendarUndo`). 브리핑 "■ 오늘 일정"(내 캘린더 일정 보기가 켜져 있을 때).
- 시험(`MyDeadline.kind=EXAM`): 기본 마감 알림·누락 대상이 아니고 직접 정한 알림(기본 전날 20:00·2시간 전)과 응원 문구(`ExamCheer`), 끝난 뒤 "수고했어요"(`examDoneAlerts`, 방해 금지면 기록만).
  브리핑 "■ 시험 (7일 이내)". 과목별 알림 끄기는 시험에 적용하지 않는다.
  - 2026-11-25 수정(사용자 보고 "시험 알림이 강제 설정되네요"): 새 시험은 알림 칩이 비어 보이는데 저장하면 기본 알림 두 개가 몰래 들어갔고, "알림 없음"을 고를 방법이 없었다.
    이제 편집 창이 기본 알림을 지울 수 있는 칩("전날 20:00 ✕", "08:00 · 2시간 전 ✕")으로 보이고 저장은 보이는 칩 그대로(빈 목록 = 알림 없음, 캡션 "알림 없이 저장해요").
    손대지 않은 동안은 날짜·시작·종류(마감 → 시험이면 기본값, 시험 → 마감이면 비움)를 따라 다시 계산하고, 칩을 지우거나 더하면 굳힌다. 순수 로직 `DeadlineForm.Reminders`·`shownReminders`·`reminderLabel`, 테스트 `ExamReminderFormTest`.
    끝난 뒤 "수고했어요"는 따로(설정 `examDoneAlerts`, 끝 시각이 있을 때만).
- 반복 끝 횟수(`MyRepeat.count`)와 반복 종류별 편집 창(`DeadlineForm`). 내 일정 "그 이후"에 7일 밖 다음 회차가 보이게 고침.
- 공지 종류(`Queries.announcementCategory`) → "내 일정에 등록"/"시간표에 반영" 하나(예전 "일정 정리 부탁" 버튼을 합침; 비서에게 맡기기는 등록 창의 링크). 날짜는 하나만 확실할 때만 미리 채움(`ScheduleDrafts`).
  시험 공지 알림에 준비물 줄(`Queries.suppliesLines`). 등록 안 한 공지 시트(`PendingNoticeStore`, 채팅을 열 때 새 공지가 있을 때만, 업데이트 팝업과 겹치지 않게).
- 검증: 단위 테스트(`CalendarReadTest`, `CalendarSyncEditsTest`, `CalendarToolLogicTest`, `ExamTest`, `RepeatEndAndFormTest`, `ScheduleDraftTest`, `NotificationPlannerTest`). 기기에서는 하나도 확인하지 못했다.

## 시험 공지 배지와 "일정 정리 부탁" (2026-11-23)

- `Queries.examMention`: 시험·중간고사·기말고사·퀴즈·quiz·exam·midterm·finals(단독 "final"은 final project 등이 많아 뺐다). 키워드만 보고 날짜는 뽑지 않는다.
  - 제목에 있으면 시험 공지. 단 제목이 성적·점수·채점·해설·이의신청·결과 공지이고 일정 말(일정·일시·장소·범위·시간·실시 등)이 없으면 제외("중간고사 성적 공개").
  - 본문에만 있으면 본문에 일정 말도 있을 때만("시험에 반영됩니다" 같은 과제 공지를 거른다).
- 배지: 제목의 시험 > 보강 > 휴강 > 본문의 시험. 묶음 알림 줄에도 "(시험 공지)".
- 시험 공지 알림에 "일정 정리 부탁" 버튼: 채팅을 열고 "{과목} ‘{공지 제목}’ 공지 보고 시험 일정(날짜·시간·장소) 내 일정에 넣어줘"를 입력창에 채운다
  (자동으로 보내지 않는다. 사용자가 보내면 비서가 공지를 읽고 `my_deadline_add`를 쓴다 — "사용자가 직접 요청했을 때만" 지침과 맞는다). 본문 누르기는 그대로 eTL 원문.
  묶음 알림은 시험 공지 두 개까지 이름을 적고 나머지는 "외 N개".
- 검증: 단위 테스트(`QueriesTest.examAnnouncementDetection`, `NotificationPlannerTest`의 시험 공지). 기기에서는 확인하지 못했다(알림 버튼 모양, 잠금화면에서 누를 때).

## eTL 링크를 LearningX로 열기 (2026-11-24)

- 알림 본문·"eTL에서 열기"·알림 기록·일정 위젯의 eTL 과제·채팅 링크·내 일정·제출 확인의 eTL 링크는 `LearningXOpenActivity.intent`를 공유한다.
  eTL 호스트의 HTTP/HTTPS 주소만 HTTPS로 정규화하고 `canvas-student://myetl.snu.ac.kr/…`로 바꿔
  LearningX Student 2.0(`com.instructure.candroid.xinics2.production`)에만 전달한다. 쿼리·fragment를 보존하며,
  누른 시점에 미설치·사용 중지 상태면 HTTPS 웹 원문을 연다. 다른 호스트 링크는 기존 주소로 연다.
- 예외(사용자 확인): 설정·첫 실행 안내의 토큰 발급 버튼은 브라우저를 연다. LearningX의 `/profile/settings`는 토큰 발급 메뉴가 없는 네이티브 프로필 설정이다.
- 게시글용 `/learningx/redirect/courses/{id}/external_tools/{id}`는 앱이 처리하지 못해 이전 화면에 머물렀다.
  지원하는 `/courses/{id}/external_tools/{id}`로 바꾸고 쿼리는 보존한다. 현재 LearningX는 게시글 ID를 적용하지 않고 게시판 목록을 열므로,
  해당 글을 목록에서 선택하라는 안내를 보여 준다. 게시판은 LearningX가 여는 Chrome 맞춤 탭으로 표시된다.
- 새 강의자료도 본문은 LearningX를 연다. 기존 다운로드 요청은 "자료 받아줘" 버튼으로 옮겼다(채팅 입력만 채우고 전송하지 않음).
  원문 주소가 없는 브리핑·개인 일정은 기존대로 영민이를 연다.
- Galaxy S22의 공개 인텐트 필터와 홈 딥링크, Galaxy S25 Ultra에서 실제 알림 터치를 확인했다.
  같은 서명의 임시 instrumentation APK로 릴리스의 실제 `NotificationPoster`를 호출하고 접근성 노드의 클릭 동작으로 알림을 눌렀다.
  과제 상세·접근 가능한 과목의 파일 목록·공지 본문·게시판 목록을 확인했다. 파일 탭을 숨긴 과목은 LearningX에서도 해당 화면을 열지 못한다.
- 검증: 단위 테스트 606개 통과·기존 제외 1개, debug·서명된 release APK 빌드 성공, Lint 오류 0건.
  노트북 ADB를 SSH 역방향 터널(15037)로 연결해 Galaxy S25 Ultra에 수정된 0.3.0을 `install -r`로 설치했다.
  기존 설치본과 서명 일치·설치 성공·최초 설치 일시 유지·채팅 화면 정상 실행을 확인했다.
- 최종 설치본에서도 실제 알림 터치 6종(과제·파일 목록·게시판·게시글의 게시판 목록·공지·대시보드)을 재확인했다.
  실제 삼성 홈의 일정 위젯 과제를 눌러 LearningX의 동일한 과제 상세가 열리는 것도 확인했다.
  임시 테스트 APK와 그 APK가 만든 테스트 알림 기록 31건을 정리했다(기존 기록 유지).


## 알람 경로 배포 점검 수정 (2026-11-24)

- 앞의 "중간 알람으로 다가가 마지막 60초 안에 예약하면 최대 45초 지연"은 당시 일부 기기의 관찰과 가정한 지연 모델에 따른 계산이었다. Android의 보장 범위가 아니며, 그 계산을 넣은 단위 테스트로 실제 절전 지연을 증명할 수 없다. 해당 알고리즘·테스트와 최대 지연 주장을 제거했다.
- 다음에 알려진 마감·수업·직접 지정 알림 시점마다 알람 하나만 예약한다. `SCHEDULE_EXACT_ALARM`을 선언하고 Android 12+에서 사용자가 특별 접근을 허용한 경우 `setExactAndAllowWhileIdle`을 쓴다. 설정 → 알림에 현재 상태와 "정확한 알림 허용" 버튼을 두며, 미허용·접근 해제 경쟁 상황에서는 `setAndAllowWhileIdle`로 동작한다. `USE_EXACT_ALARM`은 쓰지 않는다.
- `DeadlineAlarmReceiver`가 `goAsync`로 짧은 로컬 작업을 돌려 직접 알림을 게시한다. `TimedNotifications`가 3일 이내 저장된 eTL 과제, 내 마감·시험, 저장된 시간표와 보강·휴강만 읽으므로 네트워크를 기다리지 않는다. 작업은 8초 뒤 중단 요청/방송 완료 처리하고 CPU 잠금도 9초 상한을 둔다. eTL 새 조회는 별도 WorkManager 확인으로 넘긴다.
- WorkManager와 알람 수신기가 동시에 돌 때의 중복을 막으려고 계획·게시·중복 키 기록에 같은 프로세스 잠금을 쓴다. 상태 저장소 인스턴스 사이에도 잠금을 공유하며, 실제 게시에 성공한 키를 동기 저장한다. 알림 게시 실패·권한 없음은 보낸 것으로 기록하지 않는다. 다음 목표도 현재 저장본을 다시 읽어 계산하므로 오래 걸린 네트워크 작업이 최신 알람을 덮지 않는다.
- 과목별 끄기/숨기기, 방해 금지와 직접 지정 알림의 예외, 시험 종료 알림의 규칙을 유지한다. 받아 둔 eTL 정보에는 저장 시점 표시를 붙인다. 오래된 과제 캐시는 제외하지만 직접 등록한 알림은 캐시 유무와 무관하게 보낸다.
- 재부팅·업데이트·시각/시간대 변경·정확한 알람 접근 허용 때 다시 예약한다. 접근을 거두면 Android가 알람을 지우고 앱 프로세스를 종료하므로 다음 실행 때 부정확 알람으로 되살린다. 전체 알림 확인을 꺼도 아직 보낼 직접 알림이 있으면 예약을 유지한다. 권한 거절로 알람 목표가 없어진 경우에도 마감 전인 미발송 직접 알림/시험 종료 알림을 권한 허용·다음 실행 때 다시 시도한다.
- 검증 코드: `NotifyScheduleTest`는 단일 목표와 정확/부정확 선택·지난 목표 복원을 검사한다. `TimedNotificationsTest`는 네트워크 없는 캐시/직접 알림, 캐시 만료, 과목/수업 필터, 방해 금지, 중복 키, 동시 수신기/워커, 게시 거절 후 권한 허용·저장 목표 없는 재시도를 검사한다. 통합 단위 테스트·빌드 결과는 배포 점검에서 별도로 기록한다. 새 경로의 기기 절전·권한 변경·재부팅 장기 실측은 아직 하지 않았다.
- 한계: 정확한 알람도 절전 중 알람 호출 빈도와 제조사 제한을 받는다. 부정확 알람은 배터리 절약 상태에서 최대 지연을 보장하지 않는다. 캐시 이후의 제출·마감 변경은 새 조회 전까지 알 수 없고, 새 공지·브리핑·네트워크 확인은 WorkManager의 지연을 받을 수 있다. 서버/FCM 구조는 추가하지 않았다.
- 근거: [Android Doze와 앱 대기](https://developer.android.com/training/monitoring-device-state/doze-standby), [알람 예약](https://developer.android.com/develop/background-work/services/alarms). Doze에서는 WorkManager 기반 작업이 미뤄지고, allow-while-idle 알람에도 호출 빈도 제한이 적용된다.
- **2026-12-02 "마감 1시간 전 알람이 안 온다"**: 정확한 알림을 허용하지 않은 폰(Android 14+ 기본)에서 부정확 알람을 목표 시각에 걸어, 화면이 꺼진 폰이 창 끝(남은 시간의 75%, 최대 1시간 뒤)에 깨우면서 "1시간 전"이 15분 전에 오거나 마감 뒤라 버려졌다. `NotifySchedule.nextAlarm`이 창이 목표에서 끝나게 앞당겨 걸고(깨어 있는 폰에서 일찍 울리면 같은 목표로 다시 걸며 eTL 확인은 하지 않음), 학식 알람도 같다. 기기 미확인.


## 정상 제출 알림과 내 마감 알림 → 내 일정 (2026-11-24)

- 사용자 요청: 정상 제출도 알려 달라. 새 제출·다시 제출에 문제가 없으면(늦음만 있는 제출 포함) `submit_ok` 채널로 "제출 확인됐어요" / "{과목} {과제} · 파일 N개 · {제출 시각}"(늦으면 "· 늦은 제출")을 보낸다.
  채널 중요도는 LOW다(소리·진동·팝업 없이 알림창에만; DEFAULT는 소리가 난다). 문제 알림(`submit_check`, HIGH)은 그대로이고 같은 키 `submit:{과목}:{과제}:{제출 시각}`을 써서 한 제출에 하나만 온다.
  파일 수는 `SubmitCheck.files`(첨부 목록을 봤을 때만, 글·링크 제출은 없음, 받아 둔 과제 캐시에도 저장). 첨부 목록을 아직 못 본 업로드 제출은 정상이라고 하지 않고 다음 확인으로 미룬다.
- 설정 → 알림 "정상 제출도 알리기"(`submitOkAlerts`, 기본 켬)는 "제출 직후 확인"(`submitAlerts`)이 켜져 있을 때만 보이고 적용된다. 꺼 두어도 제출 시각은 기록해 나중에 켜도 지난 제출이 몰려오지 않는다.
  과목별 끄기·숨기기, 방해 금지(그동안 비교하지 않고 끝난 뒤 알림), 업데이트 뒤 기준선, 누르면 eTL 과제 열기, 알림 기록은 문제 알림과 같다.
- 사용자 요청: 내 마감·시험 알림을 누르면 채팅이 아니라 내 일정이 열려야 한다. 직접 정한 알림(`mine-remind:`), 기본 마감 알림(강의 ID −1), 시험 알림, 시험 끝 수고했어요, 제시간 알람이 직접 게시한 것 모두
  `Notice.agenda`/`mineItemId`를 달고, `NotificationPoster`가 `PendingIntent.getActivities`로 [채팅(NEW_TASK|CLEAR_TOP), 내 일정]을 연다(뒤로 가면 채팅, 떠 있는 채팅은 새로 만들지 않음).
  요청 코드는 알림 ID ^ 고정값(항목마다 다름), FLAG_IMMUTABLE. 내 일정은 위젯·캘린더 "앱에서 열기"와 같은 `EXTRA_DEADLINE_ID`로 그 항목의 창을 연다(반복 회차 ID는 `MyDeadlines.findByItemId`로 원래 항목).
  내 마감만 묶인 알림은 내 일정(항목 창 없음), eTL 과제와 섞인 묶음은 지금처럼 eTL. 브리핑은 그대로 채팅, eTL 항목은 eTL. 판정은 순수 함수 `NoticeRouting.tap`.
- 테스트: `SubmitOkAndAgendaTapTest`(정상→조용한 알림, 문제→기존 알림과 같은 키, 늦음만→늦은 제출 표시, 설정 꺼짐·과목 끄기→없음, 중복·다시 제출, 기준선·첨부 미확인 미루기, 파일 수 캐시, 알림 종류별 터치 경로, 반복 회차 ID 찾기).
  기기 확인(S22, 2026-11-24, 아래 확인용 알림으로): `submit_ok`는 중요도 LOW로 팝업 없이 알림창의 조용한 알림 쪽에 쌓이고, 누르면 `LearningXOpenActivity` → LearningX 앱(로그인 전이면 SNU 로그인 화면)으로 그 과제를 연다.
  내 마감 알림(`deadline`, HIGH)은 팝업으로 뜨고, 누르면 채팅 위에 내 일정 + 그 항목의 "내 마감 고치기" 창, 취소 → 뒤로 → 채팅. 아직 미확인: 상태 표시줄 아이콘 표시 여부.
- **확인용 알림(디버그 빌드 전용)**: `app/src/debug/`의 `TestNotifyReceiver`(exported, `android.permission.DUMP`로 adb 셸만 보낼 수 있음, release 매니페스트에는 없음)가 실제 코드 경로로 알림을 띄운다.
  ```
  adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.TestNotifyReceiver --es what submit_ok --es assignment 305954:392608
  adb shell am broadcast -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.TestNotifyReceiver --es what mine [--el mine_id N] [--ez force true] [--ez create_temp true]
  ```
  `submit_ok`는 받아 둔 과제 캐시의 제출된 과제(생략하면 가장 최근 정상 제출)를 "지난 확인 때 제출 전"으로 바꾼 기준선으로 `AssignmentWatch.diff`에 넣고, `mine`은 가까운 미완료 내 마감에 1분 전 알림 시각을 붙여 `MyDeadlines.reminderNotices`로 만든다.
  미완료 항목이 없으면 `force`로 저장된 항목을 알림 안에서만 "2시간 뒤·미완료"로 바꾸고(저장 안 함), `create_temp`는 "테스트 마감 (지워도 돼요)"를 만든다(`--es what cleanup`으로 지움).
  둘 다 `NotificationPoster.post`로 게시해 알림 기록에는 남지만, 기준선(`WatchStore`)과 중복 방지 키(`NotifyState`)는 쓰지 않는다. 결과는 `am broadcast` 출력의 data에 나온다. 네트워크·eTL 요청 없음.

## 2026-11-26: 이슈 #4–#8 반영

- #4: 수강편람 상세 응답은 Android·iOS 모두 1MB까지만 받는다. 초과하면 정해진 수강편람 오류로 끝낸다. Android의 상한 읽기는 eTL·게시판과 공유하고, iOS는 스트림을 읽으며 제한한다. 검색 페이지 쿠키는 본문을 모으지 않고 헤더만 받는다.
- #7: eTL 다운로드의 401도 JSON 조회와 같은 제한된 오류 본문·권한 판정·허용된 진단 문구를 쓴다. 파일 권한 부족을 토큰 만료로 안내하지 않는다.
- #6: `MyDeadlineStore`의 모든 객체가 잠금을 공유한다. `update`, `replace`, `compareAndSet`으로 최신 값 변환·ID 변경·승인 뒤 비교와 저장을 한 번에 처리한다. 화면·위젯·비서·캘린더 되가져오기에 적용했다. 캘린더가 읽은 뒤 바뀌거나 지워진 항목은 덮어쓰거나 복구하지 않는다. 예약·위젯 콜백은 저장소 잠금을 놓은 뒤 부른다. SharedPreferences `apply()`는 같은 프로세스에서 즉시 반영되며, 알람 수신기는 이 목록을 읽기만 하므로 유지한다.
- #8: 설정 → 비서 쓰기 권한에서 내 마감·시험 / 시간표 보강·휴강 / 캘린더 일정 / 파일 만들기의 모드를 고른다. 기본은 매번 확인. 끔은 도구 숨김과 실행 직전 거절을 함께 적용한다. 동의한 자동 추가는 턴 전체 최대 5개이며, 그 뒤 추가와 수정·삭제는 확인한다. 턴 종료·취소는 자동 권한을 무효화하며 동시 호출도 한도를 공유한다. 직접 요청 규칙·채팅 기록·기존 되돌리기는 유지한다. PDF도 같은 승인을 적용하고 오래 걸리는 렌더링은 승인 잠금 밖의 비공개 임시 파일에서 준비한다. 비서가 동시에 추가하는 항목은 밀리초가 같아도 서로 다른 ID를 쓰며, ID를 바꿀 때 다른 항목과 겹치면 저장을 거절한다.
- #5: Android PR에서 단위 테스트·debug 빌드와 Lint를 별도 작업으로 돌리고, main push에는 서명 없는 R8도 검사한다. 고정 Codex 바이너리·Gradle 캐시, 선택적 GitHub API 인증, 중복 실행 취소, 7일 보고서 보관을 추가했다. 배포 키나 자동 배포는 포함하지 않는다. 실제 CI 실행 시간과 캐시 효과는 첫 실행에서 측정해야 한다.
- 검증: 서명 설정 파일이 없는 상태에서 `testDebugUnitTest assembleDebug lintDebug :app:minifyReleaseWithR8` 성공. 단위 테스트 707개 통과·기존 제외 1개, Lint 오류 0개. Android 워크플로 actionlint, 다운로드 스크립트 bash 문법 검사도 통과했다.
- 회귀 테스트: 상한 이하·정확히 상한·초과·짧은 읽기, 실제 로컬 HTTP 다운로드의 401 분류와 민감값 비반사, 여러 저장소의 동시 추가·오래된 변경 거절·한 번의 ID 교체·콜백 잠금 해제, 쓰기 모드·동시 자동 한도·턴 종료·채팅 화면 부재를 검증한다. iOS에는 상한 경계 테스트를 추가했으며 Linux에서는 실행하지 못했다. 기기에서 설정 화면·실제 캘린더 쓰기와 eTL 응답을 확인하는 작업도 별도다.

## 2026-11-28: PDF 만들기가 "승인하지 않아 실행하지 않았어요"로 거절되던 문제

- 증상(사용자 폰, 0.3.5/0.3.6, GPT-6-Luna·max): 모의고사 PDF를 요청했더니 "PDF 생성 도구 실행이 자동 승인 검토에서 거절돼 파일은 만들어지지 않았어요. 도구가 다시 실행하려면 새 요청이 필요하다고 반환했어요."
- 원인: 0.3.4(14d4921, 이슈 #8)에서 `make_pdf`도 `AiWriteApproval.execute(…, WriteScope.FILES, WriteKind.ADD, …)`를 거치게 됐다. 기본 모드는 ASK라 확인 창이 필요하고, 확인 창은 채팅 화면이 붙어 있을 때만 뜬다.
  답이 오래 걸리는 동안 화면이 꺼지거나 다른 앱으로 가면 `onPause`의 `detachHost`로 곧바로, 화면에 있어도 90초 안에 누르지 않으면 `WriteApprovalGate.Denied`가 난다. 그 문구
  "변경을 승인하지 않아 실행하지 않았어요. 다시 실행하려면 사용자가 새로 요청해야 해요."(AiWriteApproval.kt)를 모델이 "자동 승인 검토에서 거절… 새 요청이 필요"로 옮겼다. "추가는 자동"이어도 채팅 화면이 필요해 같은 결과다.
- Codex 쪽 승인은 아니다: 고정 소스(rust-v0.170.0) `codex-mcp/src/mcp/mod.rs`의 `mcp_permission_prompt_is_auto_approved`는 도구 승인 모드가 `approve`면 바로 참이고, `strict_auto_review`는 권한 요청 응답으로만 켜지는데 앱은 그런 요청을 모두 거절한다.
- 수정: `WriteScope.FILES.reviewed=false`. `WritePolicy.direct(scope, kind, mode)`가 참(끔이 아닌 파일 추가)이면 확인 창·채팅 화면·자동 한도 없이 바로 실행한다(`WriteRunner`). 끔은 그대로 숨김·거절.
  설정의 파일 만들기는 "끔(읽기만)"/"켬(바로 만들기)" 두 칩(켬은 ASK로 저장, 예전 AUTO_ADD도 켬으로 보임). 다른 범위와 수정·삭제는 그대로.
- 테스트: `WritePolicyTest`에 화면·턴 없이 PDF가 바로 실행되고 자동 한도를 쓰지 않음, 끔이면 거절, 일정 범위는 화면 없거나 시간 초과면 거절, 설정 칩 판정.
- 기기 확인 남음: 채팅 화면을 끈 채 PDF 요청이 끝까지 만들어지는지, 설정 칩 표시.


## 2026-11-30: 학식 메뉴 알림

사용자 요청: 학식 메뉴를 식사 시간대(바꿀 수 있음)에 알려 주고, 기존 사용자는 팝업으로 자주 가는 위치(식당)를 고르고, 새로 설치한 사람은 첫 실행 안내에서 고르거나 건너뛴다. 외부 접속 예외 셋(서울대 생협)을 사용자가 승인했다.

**원본.** `GET https://snuco.snu.ac.kr/foodmenu/?date=YYYY-MM-DD`(로그인·쿠키 없음, robots.txt 전부 허용). 정적 HTML의 `<input type="date" name="date" value="…">`와 `table.menu-table`.
행마다 `td.title`(이름 + 전화번호, `*` 붙은 상시 매장 포함 13곳)과 `td.breakfast|lunch|dinner`. 칸 안은 `<br />` 줄: `이름 : 6,000원`(메뉴), `※ 운영시간 : 11:00~14:30`·`※ 혼잡시간`(공백 없는 `※운영시간`도 있음),
`(#)`=NO MEAT(주메뉴 기준), 뷔페 반찬(값 없음), `<…>` 코너 머리글·여러 줄 꺾쇠 안내, 단품/세트 `9,900원 / 12,400원`, `= 16,700원`. 상시 매장(220동·버거운버거 등)은 상시 메뉴 전체를 아침 칸에 둔다.
`?date=`로 내일 메뉴도 온다(2026-11-30 확인). 페이지가 요청과 다른 날짜를 보이면 오류로 본다(잘못된 메뉴를 알리지 않게).

**공용 코드(안드로이드 API 없음, Windows 백엔드가 그대로 컴파일).** `meal/MealMenu.kt`(모델·JSON·식당 목록 `MealRestaurants`: 안정 ID `student_center`·`b302` 등, 이름 정규화, 목록 밖 새 식당은 `n:{이름}`, 구역 묶음 학생회관 주변/자하연·인문대 쪽/공대 쪽/기숙사 쪽/그 밖 — 대략적 위치),
`MealParser.kt`(정규식, 엔티티 풂, 휴무 문구는 메모), `MealPlan.kt`(`MealSettings`·`MealDecision`, `MealPlan.nextAt/due/needsFetch`, `MealText.notice/summary`), `MealClient.kt`(네트워크), `MealToolLogic.kt`(`snu_menu` 인자·결과).
`desktop/build.gradle.kts`에 이 다섯 파일과 테스트(`MealParserTest`, `MealPlanTest`, `MealTestFixture`)를 넣었다.

**보안(외부 예외 셋).** 호스트·경로·쿼리 고정(날짜만), HTTPS, 리다이렉트 안 따라감(3xx 오류), 사설망 주소로 풀리면 거부, 쿠키·토큰·인증 헤더 없음, 일반 User-Agent `Mozilla/5.0 (compatible; MealMenuFetcher/1.0)`,
1MB·연결 8초·읽기 15초, 앱 전체 동시 1개. 보내는 개인 정보 없음(고른 식당도 안 보냄). 결과는 신뢰하지 않는 데이터(도구 설명·AGENTS.md "학식 메뉴").

**알림.** 기본: 아침 끔 07:30, 점심 켬 11:30, 저녁 켬 17:30, 주말 끔("주말에도 받기"). 활성 조건 = 켬(`MealDecision.ON`) + 식당 1곳 이상 + 켠 끼니. 채널 `meal`(DEFAULT, 팝업 없음), 끼니마다 하나(키·태그 `meal:{날짜}:{끼니}`, `NotifyState.fired`).
제목 "오늘 점심 · 학생회관식당 외 1곳", 접힌 본문은 첫 식당 메뉴 최대 4개(값 있는 메뉴 먼저, `(#)`는 "(고기 없음)"), 펼치면 식당마다 운영 시간 + 메뉴. 고른 식당 중 그 끼니 메뉴가 있는 곳만, 하나도 없으면 보내지 않는다(기록만).
**방해 금지는 적용하지 않는다**: 사용자가 끼니마다 직접 정한 시각이라 내 마감의 직접 정한 알림과 같게 봤다. 잠금화면 숨김은 다른 알림과 같다. 누르면 채팅 위에 학식 화면(그 날짜·끼니)이 열린다(`NoticeTap.MEAL`).
알람이 늦게 울려도 끼니 시각 90분 안이면 보내고 넘으면 건너뛴다.

**받기와 알람(백그라운드 네트워크 차단 대응).** 알림 시각에는 받지 않는다. `MealRefreshWorker`(6시간 주기, 네트워크 제약 없음 — `NotifyScheduler` 주석과 같은 이유)와 채팅 화면을 열 때(`refreshSoon`, CONNECTED 일회성), 알림 직후(제약 없음)에
오늘·내일을 필요할 때만 받는다(`needsFetch`: 오늘 3시간, 앞날 12시간, 빈 메뉴 1시간, 실패 직후 30분 쉼). 캐시는 prefs `meal_cache`(어제~3일 뒤). `MealAlarm`은 다음 끼니 한 개만 건다(정확한 알람 허용이면 정확히, 아니면 `setAndAllowWhileIdle`, `DeadlineAlarm`과 같은 규칙).
`MealAlarmReceiver`는 goAsync + 8초 제한 + 9초 CPU 잠금으로 캐시만 읽어 `NoticeDelivery`(마감 알람과 같은 잠금·중복 키)로 게시한다. 캐시가 없으면 조용히 건너뛴다. 앱 시작(`Phase0App`)·`SystemEventReceiver`(재부팅·업데이트·시각 변경·정확한 알람 접근)에서 `MealScheduler.apply`가 되살리고, 늦은 끼니가 유예 안이면 바로 보낸다.

**고르기.** 위치 권한 없이 식당 칩(구역별, 여러 개). 새 설치: 첫 실행 안내 알림 단계 뒤 `Step.MEAL`("다음"은 식당 1곳 이상일 때, "건너뛰기"는 `DECLINED` 저장 → 채팅에서 다시 안 물음). 기존 사용자: 채팅을 열 때 `MealPrompt`(식당 고르기/나중에/안 받을래요, 바깥 = 나중에, 나중에는 3일 뒤 다시).
한 실행에 하나: 업데이트 팝업 > 받은 파일 정리 > 학식 묻기 > 등록 안 한 공지 시트. "식당 고르기"는 설정 화면(`MealSettingsActivity`)을 열고 거기서 식당을 고르면 켜진다. 설정 → 학식 → "학식 알림"(요약 한 줄)·"오늘 메뉴 보기", 서랍 → "학식"(`MealActivity`: 오늘/내일, 끼니, 자주 가는 식당 먼저, 출처·받은 시각).

**비서 도구.** `snu_menu(date?, meal?, restaurant?)`(readOnlyHint): 캐시가 새로우면 그것, 아니면 받고 실패하면 오래된 캐시. 어제~7일 뒤. 식당 이름 일부("302", "학관")로 거름, 자주 가는 식당 `favorite` 먼저.

**테스트.** 파서(13곳·ID, 메뉴·값·(#)·시간, 빈 칸·메모, 뷔페·여러 줄 안내·코너 시간, 단품/세트 값, 휴무, 다른 날짜·표 없음 거부, JSON 왕복, 이름 정규화), 계획(기본값·활성, 설정 JSON, 주말 건너뛰기, 유예·중복, needsFetch, 알림 문구, 요약, 도구 인자·결과).

**기기 확인 전.** 실제 알람 시각 게시(정확/부정확), 삼성 절전·앱 얼림에서 6시간 받기 작업이 도는지, 알림 → 학식 화면 이동, 기존 사용자 팝업 순서, 첫 실행 안내 단계, 생협이 메뉴를 늦게 올리는 날(빈 메뉴 → 1시간 뒤 재시도)의 실제 동작.

**파서 보강(2026-12-01, 실제 11/27·12/1·12/2 페이지로 확인).** (1) 301동식당 점심이 "운영 30~13:30"으로 보였다: 페이지가 `※ 운영시간 11:30~13:30`처럼 콜론 없이 오는데 Android가 첫 `:` 뒤를 값으로 잘랐다. 이제 머리말(`운영|혼잡` + `시간`, 띄어쓰기 허용) 뒤 콜론이 있으면 그 뒤 전부, 없으면 숫자로 시작할 때만 값으로 본다(220동식당 `※ 운영 시간 9 : 30 ~ 19 : 00`도 이제 시간, "11 : 00~18 : 30"은 "11:00~18:30"). iOS는 원래 이 경우를 맞게 읽었다.
(2) "<버거운\'s 실속세트 메뉴>": 생협 페이지가 따옴표·역슬래시를 PHP `addslashes`처럼 보낸다(원본에 `\'`가 그대로 있음) → 엔티티를 푼 뒤 `\'` `\"` `\\`의 역슬래시를 뗀다(Android·iOS).
(3) 같은 날 버거운버거 점심 칸은 메뉴판이 두 번 붙어 있고 줄바꿈이 빠져 `※ 운영시간 : …40분<버거운\'s 실속세트 메뉴>`가 한 줄이었다 → 시간 줄 끝에 붙은 `<…>` 머리글을 떼고, 칸의 메뉴 목록이 앞뒤 반이 똑같으면 한 번만, 같은 메모는 한 번만 둔다(Android·iOS). iOS 시간 값은 공백을 모두 지우던 것을 Android처럼 `~`·숫자 사이 `:` 주변만 붙인다("학기중 평일, 주말 09~20시 / …").
(4) Android 값: `5.900원 / 8,400원`(마침표 자릿수)은 단품 5,900원, `8,3000 원`처럼 틀린 값은 3,000원으로 잘못 읽지 않고 줄 그대로 이름에 둔다. 줄 안의 NBSP도 공백으로 줄인다. 테스트는 `MealParserTest.realPageQuirksOf20261201`·iOS `MealParserTests.realPageQuirksOf20261201`(12/1 페이지에서 문제 칸만 줄인 고정 응답).

**홈·알림은 첫 코너만(2026-12-02, 사용자 요청).** 홈 학식 카드와 끼니 알림이 메뉴를 "값 있는 메뉴 먼저 4개"로 골라, 두레미담은 "<셀프코너> 7,700원 · 고등어 소금구이 …"(셀프코너 반찬 없이 주문식 메뉴), 302동 뷔페는 반찬 셋만, 301동 점심은 TAKE-OUT까지 보였다.
이제 칸의 첫 메뉴가 꺾쇠 머리글(`<셀프코너> 7,700원`, `<뷔페> 6,500원`, `<식사>`, `<천원의아침밥>`)이면 **그 첫 코너만** 보인다: 값 있는 머리글은 꺾쇠 없이 맨 앞("셀프코너 7,700원", 값 없는 머리글은 안 보임), 다음 머리글 전까지 전부, 12개까지. 뒤 코너(주문식 메뉴·TAKE-OUT·교직원식당)는 뺀다. 첫 코너가 비면(값 없는 머리글 바로 뒤 다음 머리글) 예전 규칙.
그 밖의 칸(학생회관·자하연·3식당·동원관·기숙사, `<A코너>메뉴 : 6,500원`처럼 머리글이 아닌 예술계)은 예전 규칙 그대로다. **고정 메뉴판 가게(버거운버거, 그리고 머리글로 시작하는 공대간이식당 `< 메 뉴 >`·220동식당 `<경성 돈카츠>`)는 머리글로 시작해도 예전 규칙**(Android는 ID `burger`·`eng_snack`·`b220`, iOS는 생협 제목의 `*` = `MealRow.fixedMenu`).
Android `MealText.shortItems(entry, restaurantId)`(홈 `HomeLogic.meal`, 알림 `MealText.notice`의 접힌·펼친 본문, Windows 알림도 같은 함수). iOS는 파서가 값 없는 머리글을 메뉴에서 빼므로 코너 경계를 `MealCell.firstCorner`(첫 코너 메뉴 수, 저장 형식 `firstCorner`, 옛 캐시는 없어 다시 받을 때까지 예전 규칙)로 남기고, `MealText.shortItems(row, cell)`(홈)과 알림 줄 `MealText.line`(12개 넘으면 "외 N개")이 같은 선택을 쓴다. 16자 넘는 꺾쇠 줄은 Android처럼 안내로 보고 경계로 치지 않는다.
학식 화면(`MealActivity`, iOS `MealMenuView`)과 `snu_menu`는 그대로 칸 전체를 보인다. 테스트 `MealPlanTest.firstCornerOnlyWhenCellStartsWithHeading`·`oldRuleWithoutLeadingHeadingOrFixedMenu`·`noticeUsesFirstCorner`, iOS `MealPlannerTests`의 같은 이름 두 테스트(12/2 페이지 칸).

## 2026-11-30: 성적 통계 — 확인 없이 쓰기, 성적 파일 자동 읽기, 과목별 보기

**비서 쓰기.** 사용자 피드백("성적 통계 고치기를 매번 승인 누르는 게 귀찮다")으로 `WriteScope.SCORES`는 끔/켬만 두고 켬이면 저장·고치기·지우기를 확인 창·채팅 화면·턴 한도 없이 바로 한다(`WriteScope.direct`, 채팅 NOTICE 한 줄은 남김). 같은 날 내 마감·시험과 보강·휴강의 기본값을 `AUTO_ADD`로 바꿨다(저장값이 없는 사용자만, 기본으로 켜진 경우 동의 창 없음). Windows는 `SchoolTools.write`에서 같은 규칙(턴마다 `ToolContexts.Context.autoAdds` 5개).

**성적 파일(엑셀·CSV).** "백그라운드로 할 수 있는 건 최대한 조용히". 성적 공지(Canvas `attachments`)·게시판 성적 글(`file_id`)의 xlsx·csv를 확인 작업(한 번에 3개)과 성적 통계 새로고침에서 `noBackupFilesDir/grade-files/`에 받아(5MB, `FileDownloadResolver` 경로 재사용, 토큰은 eTL origin에만) `GradeSheet`로 읽고 곧바로 지운다. 처리 기록 키는 과목·출처·파일 ID·`updated_at`(없으면 크기), 연결 실패는 기록하지 않아 다음 확인 때 다시.
- 해석: 처음 20행에서 제목 행(학번·이름 열 + 점수 낱말 하나, 또는 점수 낱말 둘), 요약 행(평균·최고 …) 제외, 점수 열은 숫자 칸 5개 이상·숫자 아닌 값(결시·결석·미응시·-·N/A 제외) 10% 이하·학번 같은 큰 수 아님·음수 없음. 순위·번호·학년·분반·학점·등급·출석 열은 뺀다. 열 이름으로 `examKey`(mid/final/quizN…), 합계·총점은 `total`, 그 밖은 `col:{제목}`. 열이 8개를 넘으면 이름이 분명한 열만, 그래도 넘으면 저장 안 함. 사분위는 QUARTILE.INC, 표준편차는 모집단. 만점은 열 제목의 `/N`·`(N점)`·`N점 만점`, 없으면 같은 과목 eTL 과제 배점(시험 이름이 하나만 맞을 때 과제 ID도 붙여 eTL 통계와 한 줄).
- CSV: UTF-8(BOM)을 먼저, 아니면 CP949/EUC-KR. 따옴표·쉼표·탭 구분. 구형 xls는 지원하지 않는다.
- 내 행: `users/self`·`users/self/profile`의 `sis_user_id`·`login_id`(숫자 4자리 이상)와 이름(7일 캐시, `StudentIdStore`). 가려진 학번(`2023-1****`)은 길이가 같고 보이는 숫자가 4개 이상이며 모두 같을 때, 이름(`홍*동`)은 길이가 같고 보이는 글자 2개 이상이 같을 때. 학번으로 여럿이면 이름으로 좁힌다. 후보가 정확히 하나일 때만 내 행(여러 시트 중 내가 있는 시트만 저장).
- 저장: 집계와 내 점수, 내 점수 기준 `ExactRank(score, above, ties)`. 다른 학생 점수·학번·이름은 메모리 밖으로 내보내지 않는다(후보 고르기용 식별 칸은 확인 창에서만, 저장 안 함).
- 보류: 못 찾음/여럿이면 분포만 저장하고 출처(과목·공지/게시글·파일 ID·파일 이름·시험 키)만 `GradeFileStore`에 30일. 채팅 상단 칩·서랍 점·카드 줄·과목 요약에서 확인 창. 학번(+이름) → 다시 받아 맞추기(찾았을 때만 고침, 직접 넣은 점수를 지우지 않음) → 여럿이면 식별 칸만 보이고 고르기 → "이 파일에 내 점수 없음"은 끝냄(다시 안 물음). 학번을 넣으면 다른 보류도 조용히 다시 맞춘다.
- 위치 표시: `ExactRank`가 내 점수와 같고 인원을 알면 "87명 중 11등 · 상위 13%"(동점이면 "공동"), 내 점수를 고치면 어림으로 돌아간다. 비서 도구 결과에 `position_exact`.

**과목별 보기.** 과목 칩(전체 + 통계가 있는 과목, 숨긴 과목 제외, `score_stats_ui` prefs에 마지막 선택), 과목 요약(`ScoreSummary.of`: 항목 수, 내 점수와 평균이 둘 다 있는 항목의 ±점, `position`이 낸 %·범위만 날짜순 — 평균만 있는 항목은 추이에서 뺌), 카드는 저장 시각순. Windows는 백엔드 `scoreCourses`로 같은 계산.

**등록할 공지 시트.** 자동으로 띄우지 않고 칩으로만 연다(`pendingSheet` 설정·본 공지 기록 제거, iOS 같음).

**지난 시험 공지 채우기(2026-12-03, 사용자 보고·결정).** 앱 설치·eTL 연결 전에 올라온 시험 공지는 매시간 확인(공지 2일)에도, 14일 보관에도 안 걸려 "등록할 공지"에 안 나왔다(시험 일정을 직접 입력해야 했음).
- 채우기: eTL 조회에 성공한 확인의 마지막 단계에서 `pending_notices`의 `backfilled`가 없으면(기존 사용자도 업데이트 뒤 한 번) 이번 학기 과목 전체의 120일 공지를 한 요청(쪽 넘김, `SnapshotFetcher.announcements`)으로 받아 **시험 공지만** 더한다(`PendingNoticeStore.backfill`, 본문은 시험 공지 2000자). 알림·공지 기준선·중복 방지 키·알림 기록은 건드리지 않는다. 실패하거나 과목을 모르면 표시를 남기지 않아 다음 확인 때 다시. 추가 요청은 평생 한 번(연결을 다시 하면 한 번 더).
- 보이는 기간(`PendingNoticesLogic.live`, 저장·보이기 모두): 시험은 초안에서 날짜를 찾았으면 공지가 오래돼도 시험이 끝날 때까지 — 끝 시각, 없으면 시작 시각, 시각 없이 날짜만이면 그날(KST)이 끝날 때. 시험 초안도 날짜 하나만 있으면 `day`를 채운다("10월 22일(수) 수업 시간"). 날짜를 못 찾은 시험은 공지 30일, 그 밖은 14일. 최대 100개(예전 50).
- 중복: 같은 공지로 넣은 것(`sourceAnnouncementId`)에 더해, 내 일정에 같은 날(KST) 같은 과목(시험의 과목 칸, 비면 제목을 `TimetableLogic.sameCourse`) 시험이 있으면 등록한 것으로 본다(`examTaken`).
- 지우기: eTL 연결 해제가 `items`·`backfilled`를 지운다(무시한 공지 ID는 남김, 다시 이으면 다시 채움). 가상 eTL 끝내기는 `pending_notices`를 통째로(iOS는 가상 저장소째).
- 시험: `ScheduleDraftTest.backfilledExamNoticesStayUntilExamEnds`·`pendingExamHiddenWhenSameCourseSameDayExamExists`, iOS `ScheduleDraftTests` 같은 이름. iOS는 CI 빌드 전, 실제 eTL 공지로는 기기 확인 전.

**테스트.** `GradeSheetTest`(제목 행·요약 행·결시, 사분위, 가려진 학번 일치/여럿/이름으로 좁히기/고르기, 못 찾음, 동점, 애매한 파일 거절, CSV UTF-8·CP949, xlsx 빈 칸 열 위치, 저장 왕복), `ScoreSummaryTest`, `WritePolicyTest`(성적 통계 바로, 기본값), desktop `ScoreWriteTest`. 모든 성적 데이터는 테스트에서 만든 가짜 값.

**기기 확인 전.** 서울대 eTL `users/self`가 `sis_user_id`·`login_id`를 주는지, 공지 목록 응답의 `attachments`, 실제 성적 파일 모양(병합 셀·여러 시트·가림 방식), 게시판 첨부 메타 경로, 칩·확인 창 레이아웃.

## 2026-11-30: 나와 관계없는 eTL 과제 숨기기

사용자 보고: 시험 점수를 알려 주려고 만든 과제, 재수강생 전용처럼 나한테 해당되지 않는 과제가 내 일정·알림에 계속 뜬다. 사용자 결정은 "임의 판단으로 없애지 말자, 위양성이 최악" — **자동 규칙 없이 사용자가 고른 과제만** 숨긴다.

**저장.** 공용 `etl/HiddenAssignments.kt`(Android·Windows 백엔드가 함께 컴파일, iOS `NotifyKit/HiddenAssignments.swift`). 키는 `과목 ID:과제 ID`, 이름·과목·마감·숨긴 시각은 목록 표시용 기록이다. Android prefs `hidden_assignments`(`HiddenAssignmentStore`), iOS는 `course_filter` 네임스페이스의 `hidden_assignments` 키, Windows는 `agenda.json`의 `hiddenAssignments`. 기기 안에만 있고 eTL에는 아무것도 보내지 않는다. 과제가 eTL에서 사라져도 기록은 남기고 목록에는 지금 받아 둔 과제만 보인다. eTL 연결 해제는 과목별 알림 설정처럼 지우지 않는다.

**적용.** `CourseFilterStore.load()`가 숨긴 과제를 `CourseFilter.hiddenItems`로 붙여, 과목 숨기기를 쓰던 곳이 그대로 함께 거른다.
- `visible`/`visibleAssignments`(`hides`): 내 일정(요약·7일·그 이후·누락), 브리핑, 일정 위젯.
- `alertable`/`mutedPart`(`silences`): 마감 알림·제시간 알람(`CourseMute.plan`). 숨긴 과제의 알림 시점 키는 `silentKeys`로 기록돼 숨김을 풀어도 지난 알림이 몰려오지 않는다.
- 캘린더 넣기·.ics(`CalendarLogic.desired`/`ics`의 `hides`): 이미 넣은 일정은 원본이 사라진 것처럼 지우고 매핑에서 빼므로(묘비 아님) 숨김을 풀면 다시 넣는다. 사용자가 캘린더에서 지운 일정의 묘비 규칙은 그대로.
- `AssignmentWatch.diff(hiddenItem)`: 새 과제·마감 변경은 알리지 않고 기록만 갱신. 성적·성적 통계·제출 직후 점검은 그대로 알린다(점수 확인용 과제를 숨겨도 성적은 봐야 한다). 성적 통계 화면도 그대로.
- 비서 도구: `etl_assignments`(기간·`status` 모두)·`etl_digest`의 `upcoming`/`missing`에서 빼고 `hidden_count`·`hidden_note`, `include_hidden=true`면 `hidden: true`로 함께. `count`·`submitted_count`를 남은 행으로 맞춘다. `etl_get` 원본은 바꾸지 않는다. AGENTS.md에 "마감 질문에 숨긴 과제를 다시 꺼내지 않는다" 한 줄.

**화면.**
- Android 내 일정: eTL 과제 줄에 ⋮ 메뉴(길게 누르기도, 접근성 사용자 동작 "나와 관계없는 과제로 숨기기") → 아래 "숨겼어요 · 되돌리기" 막대(6초). 맨 아래 "숨긴 과제 N개" → 목록 창(과목·제목·마감, "다시 보이기").
- 알림: 단일 과제 마감 임박·새 과제·마감 변경 알림에 "숨기기"(Android `HideAssignmentReceiver`, exported=false, 알림을 지우고 토스트; iOS `ym.hide` 버튼은 앱을 앞으로 띄우지 않고 처리, 받아 둔 과제로 이름을 채움). 묶음 알림·내 마감·위젯에는 없다.
- iOS 내 일정: ⋯ 메뉴·길게 누르기(컨텍스트 메뉴)·접근성 동작, 되돌리기 막대, "숨긴 과제 N개" 시트.
- Windows: 일정·알림 창의 eTL 과제 줄 "숨기기" → 되돌리기, "숨긴 과제 N개" 펼치기 → "다시 보이기". 홈의 7일 마감·브리핑·마감/새 과제/변경 알림에서도 빠진다. OS 알림에는 숨기기 버튼이 없다.

**테스트.** Android `notify/HiddenAssignmentsTest`(목록·마감 알림·silentKeys, 알림 버튼 대상, Watch, 캘린더·.ics), `etl/HiddenAssignmentsTest`(도구 결과, desktop도 실행), desktop `HiddenAssignmentsAgendaTest`·Playwright "hidden one by one", iOS `HiddenAssignmentsTests`.

**기기 확인 전.** 알림의 "숨기기" 버튼(Android 토스트·알림 지우기, iOS 뒤에서 처리), 내 일정 ⋮ 메뉴·되돌리기 막대 배치, 캘린더에서 숨긴 과제 일정이 지워지고 다시 들어오는지.

## 2026-12-02: 성적 파일 직접 올리기

사용자 요청: 기계공학개론처럼 eTL에 점수가 없고 교수가 따로(전체 학생 엑셀·CSV, 또는 통계가 적힌 사진·PDF·메일 캡처) 주는 과목도 성적 통계에 넣고 싶다. Android만.

**과목 칩.** 통계가 있는 과목에 더해 인식한 과목을 모두 칩으로 보인다(`ScoreSummary.courses(rows, known)`, 이름순, 같은 키는 한 번만, 통계에 저장된 이름이 먼저). 인식한 과목은 네트워크 없이 받아 둔 과제·수강편람 시간표의 이번 학기 eTL 과목(`CourseFilterLogic.fallbackCourses`, 비었으면 과목별 알림 화면이 받아 둔 목록)과 시간표에 직접 추가한 수업(음수 ID). 숨긴 과목은 그대로 뺀다. 통계 없는 과목을 고르면 "아직 통계가 없어요" 카드와 올리기 버튼.

**들어가는 곳.** 상단 "+"(설명 "파일 올려 분석"), 과목 요약 카드·빈 카드·전체 빈 화면의 "파일 올려 분석" 버튼과 안내 한 줄 "엑셀·CSV는 폰에서 바로, 사진·PDF는 AI로 분석해요". 과목 칩을 골랐으면 그 과목, "전체"면 먼저 과목을 묻는다.

**판정과 경로.** 시스템 파일 선택 창(`OpenDocument`) → MIME·확장자·앞 8바이트(`GradeUpload.detect`): zip `PK`는 xlsx 이름·MIME일 때만 엑셀(docx 등은 AI로), `%PDF`는 PDF, 사진은 MIME, CSV는 csv·tsv·txt 확장자나 텍스트 MIME(NUL 없음). 창에 종류와 경로를 보인다.
- 엑셀·CSV("엑셀 파일이에요 · 폰에서 분석해요"): 5MB까지 메모리로 읽어(xlsx는 `noBackupFilesDir/grade-files/`에 잠깐 쓰고 곧바로 지움, `XlsxText` 상한 그대로) 자동 성적 파일과 같은 `GradeSheet.analyze`와 학번·이름(`StudentIdStore`, 연결돼 있으면 7일에 한 번 eTL에서 새로)으로 읽는다. 저장은 분포·내 점수·`ExactRank`만, 출처 `ScoreSource.UPLOAD`("직접 올린 파일", 옛 앱은 "직접"으로 읽음), id `upload:{과목}:{파일 SHA-256 앞 16자}:{시트}{시험 키}` → 같은 파일을 다시 올리면 바뀌고 늘지 않는다(이번에 내 행을 못 찾았으면 전의 내 점수는 둔다, `GradeUpload.keepMine`). 직접 올린 것은 지운 적 있어도 다시 넣는다. 5명 미만·숫자 아닌 값 많음·열 8개 초과 같은 기존 "저장 안 함" 규칙 그대로.
- 내 행을 못 찾음/후보 여럿: 기존 내 점수 찾기 창(학번+이름, 후보 고르기, "이 파일에 내 점수 없음")을 메모리의 표로 띄운다(다시 받을 곳이 없다). 창을 닫으면 표는 버린다. 분포는 그 전에 이미 저장. 학번·이름 열이 없는 파일은 묻지 않고 "내 점수 넣기"로 안내.
- 표를 못 읽음(제목 행 없음 등)·5MB 초과·엑셀이 아님: 이유와 함께 AI 경로를 권한다.
- 사진·PDF·그 밖: "사진이에요 · AI로 분석해요" 등 + "파일 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요" + "AI로 분석하기". 누르면 기존 첨부 가져오기(`AttachmentImporter`, 5개·50MB)와 `ShareInbox` 메모리 키로 **새 대화**를 열어 첨부하고 입력창만 채운다("이 파일은 {과목} 성적이에요. … 성적 통계에 저장해 줘. (과목 ID N)"). 자동으로 보내지 않는다(사용자 결정). 비서는 `score_stats_save`의 `course_id`로 그 과목 칩에 저장하며, 직접 추가한 수업(음수 ID)도 받도록 했다. 학생별 점수 표라면 내 행을 추측하지 말고 묻도록 도구 설명에 적었다. 쓰기 권한(성적 통계 끔/켬)은 그대로.

**함께 고친 것.** 여러 시트 파일에서 내 행을 찾으면 결과 시트가 하나뿐이라 저장 id의 시트 표시가 빠져, 다시 맞춰 볼 때(자동 성적 파일 포함) 항목이 늘던 문제: `GradeSheet.Result.sheetCount`(점수 표로 읽힌 시트 수)로 판단한다.

**테스트.** `GradeUploadTest`(종류 판정, id, 다시 올리기 내 점수 지키기, 입력창 글, 출처 왕복, 여러 시트 찾기 전후 같은 id), `ScoreSummaryTest`(통계 없는 과목 칩·음수 ID·선택 기억). 모든 성적 데이터는 테스트에서 만든 가짜 값.

**기기 확인 전.** 파일 선택 창·삼성 내 파일이 주는 MIME, 창 레이아웃, AI 경로의 새 대화 첨부, 비서가 사진·PDF에서 읽어 그 과목에 저장하는지.

## 2026-12-07: 알림 줄이기·일정 공지 요약

사용자 후기 두 가지: (1) 알림이 너무 많다(마감 기본 3일·24시간·3시간·10분 전 = 과제당 4번). (2) 시험 같은 공지 알림이 본문을 거의 그대로 보여 줘서 폰에서 읽기 힘들다. Android만 했다(iOS는 따로 작업 중, Windows는 이 결과를 보고 나중에).

**마감 기본 시점.** `NotifySettings.DEFAULT_DEADLINE_WINDOWS` = [1440, 180](24시간·3시간 전). 예전 기본값은 `PREVIOUS_DEFAULT_WINDOWS`. 기존 사용자는 "직접 안 바꾼 사람만"(사용자 결정): `NotifySettingsStore.load()`가 처음 한 번 저장값을 정렬해 예전 기본값과 정확히 같으면 새 기본값으로 바꿔 저장하고 표시 `deadlineWindowsDefault2`를 남긴다(`NotifySettings.migrateWindows`, 순수). 한 번도 저장하지 않은 사람(버전 1)은 원래 기본값을 따르므로 그대로 새 기본값. 시간 단위 시절 값·직접 고른 값(예전 기본값 + 다른 시점, 일부만 남긴 것)은 그대로. `save()`도 표시를 남겨, 이후 사용자가 예전 기본값을 직접 다시 골라도 바꾸지 않는다. 설정의 "기본값으로 되돌리기"는 새 기본값. 시험 알림 기본값·다른 알림은 그대로.

**일정 공지 요약 — 무엇을.** 대상은 공지별(묶음 아님, 새 공지 3개 이하) 알림 중 `Queries.announcementCategory`가 시험·과제·동영상 강의·보강·휴강을 주는 공지(성적·해설 공지 제외 규칙은 그대로). 펼친 본문(`bigText`)을 "일시: …", "장소: …", "범위: …", "준비물: …", "유의: …" 줄(아는 칸만, `NoticeSummaries.lines`)로 바꾼다. 공지 본문 통째 복사는 하지 않고, 누르면 eTL 원문이 열리는 것은 그대로. AI 요약이면 끝에 "AI 요약 · 눌러서 원문 보기". 아무것도 못 뽑으면 예전처럼 본문 앞 300자(시험 공지의 준비물 줄 포함). 묶음 알림(4개 이상)은 제목 줄만이라 바꾸지 않았다. 요약에 쓰려고 일정 공지 본문은 2000자까지 받는다(`SnapshotFetcher`, 전에는 시험 공지만).

**기기 안 추출(`etl/NoticeSummary.kt` `NoticeSummaries.local`, 순수·`android.*` 없음).** 일시는 `ScheduleDrafts`에서 `etl/NoticeDates.kt`로 옮긴 날짜 찾기(`ScheduleDrafts.findAll/findDays/single`은 이제 그쪽을 부른다)를 그대로 써서 날짜+시각이 정확히 하나면 "11/28(토) 19:00~21:00"(요일은 공지 글이 아니라 실제 날짜로), 시각 없는 날짜가 하나면 "11/24(화)", 여럿이면 생략. 장소는 "장소/고사장/시험 장소/강의실/위치/location/room:" 머리말 뒤 값(같은 줄의 다음 머리말 "일시:/범위:/준비물:…"에서 끊음), 없으면 서울대식 강의실 표기("301동 118호", "43-1동 101호", "301-118호", "OO관 203호")가 서로 다른 것 하나뿐일 때만. 범위(시험만)는 "범위/시험 범위/출제 범위/coverage/scope:" 머리말. 준비물(시험만)은 `Queries.suppliesLines`(앞의 "준비물:" 머리말은 뗌). 칸마다 `clean`(URL·이메일·제어·서식 문자 제거, 60자).

**AI 요약 — 동의.** `NotifySettings.aiNoticeSummary`(prefs `aiNoticeSummary`, 키 없음 = 아직 안 물음 = 끔). 새 사용자는 첫 실행 안내 알림 단계의 스위치(기본 꺼짐, 가상 eTL이면 숨김), 기존 사용자는 채팅(홈)을 열 때 한 번 `notify/NoticeAiSummaryPrompt.kt`의 `AiSummaryPrompt`("켜기"/"안 쓸래요", 바깥을 눌러 닫아도 안 씀으로 기록; 한 실행에 창 하나: 업데이트 > 받은 파일 정리 > 학식 > 이것). 묻는 조건은 공지 알림 켬·ChatGPT 로그인(로그인 방식 ChatGPT, 저장된 로그인 있음)·가상 eTL 아님. 설정 → 알림에 같은 문구의 스위치("공지 알림 AI 요약": 공지 내용이 내 ChatGPT 계정으로 OpenAI에 전달되고 ChatGPT 사용량이 조금 든다). 처리방침 2.2(2항 OpenAI 줄).

**AI 요약 — 언제·어떻게(`notify/NoticeAiSummary.kt`).** `NotifyRunner.runCheck`가 알림 계획 직전에, eTL 조회에 성공했고 동의·ChatGPT 로그인이고 가상 eTL·체험용 비서가 아니며 `NotificationPlanner.announcementsToSummarize`(공지 알림 켬, 기준선 잡음, 방해 금지 아님, 과목별 알림 끈 과목 제외, 새 공지 3개 이하 중 일정 공지)가 비어 있지 않을 때만 부른다. 평소 확인은 지금처럼 Codex 없이. API 키 방식은 쓰지 않는다(사용량 과금).
- **채팅 인스턴스를 쓰지 않는다.** 채팅 Codex에는 eTL MCP·쓰기 도구가 붙어 있어 신뢰할 수 없는 공지 본문을 그 앞에 둘 수 없고, 채팅 세션 상태·`IdleStop`(배터리 버그 기록)을 건드리지 않기 위해서다. 채팅이 떠 있어도 따로 하나를 잠깐 띄운다.
- `CodexRunner.prepare(..., Options(summary = true))`: CODEX_HOME `files/codex-summary-home`, 작업 폴더 `files/summary-workspace`(빈 폴더), config는 `CodexConfig.summaryToml()`, AGENTS.md 없음, MCP 서버 없음. 채팅의 `codex-home/config.toml`을 덮어쓰지 않는다(채팅 app-server는 스레드를 시작할 때 설정을 다시 읽을 수 있어서). 프록시·CA·실행 인자(code-mode host 포함)는 채팅과 같다.
- 로그인: `CodexSession.chatGptCredentials()`로 채팅과 **같은** `ChatGptAuthManager`를 쓴다(refresh 토큰 갱신을 한 잠금으로 직렬화해 두 인스턴스가 같은 refresh 토큰을 쓰지 않게). app-server의 `account/chatgptAuthTokens/refresh` 요청도 같은 함수로 답한다. 접근 토큰만 stdio로.
- 순서: `initialize` → `initialized` → `account/login/start`(chatgptAuthTokens) → `model/list`(기본 모델과 그 모델이 아는 추론 강도, `NoticeSummaries.pickEffort`: low, 없으면 minimal, 둘 다 없으면 기본) → `thread/start`(`ephemeral: true`, `approvalPolicy: never`, `sandbox: read-only`, `baseInstructions` = 요약 지침, `environments: []`) → `turn/start`(공지들을 JSON 데이터로 한 턴, `outputSchema` 엄격 JSON) → 마지막 `agentMessage` → `turn/completed`. 끝나면 클라이언트를 닫고 프로세스를 끝낸다(2초 뒤 강제).
- 상한: 전체 90초(프로세스 시작부터), 한 확인에 공지 3개, 공지당 본문 1500자, 동시에 하나(이미 도는 중이면 이번엔 기기 안 추출).
- 실패(로그인 없음·만료, 한도, 네트워크 차단(절전·삼성 얼림), 시간 초과, 모양이 틀린 답)면 빈 결과 → 같은 확인에서 기기 안 추출로 알림이 나간다. 로그에는 개수·소요 시간·예외 클래스만.

**도구가 없음을 어떻게 보장했나.** (1) 설정: MCP 서버 없음, `[features]` apps·plugins·shell_tool·unified_exec·view_image·multi_agent·goals·image_generation·memories = false, `[tools.experimental_request_user_input]`·`[tools.update_plan]` enabled = false, `[skills] include_instructions = false`·`[skills.bundled] enabled = false`, web_search disabled, shell 환경 상속 없음. (2) 스레드: `environments: []`(실행 환경 없음), 기본 지침 교체. (3) 고정 버전 확인: 같은 rust-v0.170.0의 x86_64 단독 app-server(SHA 확인)를 가짜 Responses 서버에 붙여(`scripts/test-codex-private-transport.py`와 같은 방식, code_mode_only 모델 흉내) 실제 요청의 `tools`를 보면, 채팅과 같은 설정에서는 `exec`·`wait`·`request_user_input`이고 `exec` 안 도구는 목표·하위 에이전트·MCP 리소스였는데, 요약 설정에서는 `exec`·`wait`만 남고 `exec` 안 도구는 `list_mcp_resources`·`list_mcp_resource_templates`·`read_mcp_resource`(연결된 MCP 서버가 없어 빈 결과)뿐이었다. `exec`는 파일·네트워크·환경 접근이 없는 V8 JS다. ChatGPT 모델이 카탈로그에서 `tool_mode: code_mode_only`라 `exec` 자체는 설정으로 뺄 수 없다(`code_mode_host`를 꺼도 남는 것을 확인). 같은 시험에서 `baseInstructions`가 첫 developer 메시지를 바꾸고, `environments: []`가 작업 폴더·셸 정보를 빼고, `effort: low`·`outputSchema`가 요청에 들어가는 것도 확인했다. (4) 실행 중 감시: 턴 알림에 userMessage·agentMessage·reasoning 외 항목(도구 호출, 파일 변경, 웹 검색 등)이나 서버 요청(승인 등)이 오면 결과를 버린다. 단 code-mode `exec` 호출은 app-server 알림에 항목으로 나오지 않아(같은 시험에서 확인) 이 감시로는 보이지 않는다 — 위 (3)으로 그 안에 쓸 수 있는 것이 없음을 확인한 것에 기댄다. (5) 답 검증: `NoticeSummaries.parseAi`가 보낸 공지 ID만, 같은 ID는 처음 것만, 칸 60자·유의 3개, URL·이메일·제어/서식 문자 제거, "null" 문자열 버림, 모양이 틀리면 전부 버림. 결과는 알림 글로만 쓰이고 어떤 저장·쓰기에도 쓰이지 않는다. **정정(같은 날)**: (3)은 모델을 주지 않은 시험이다. 실제 ChatGPT 모델(카탈로그 `multi_agent_version: v2`, `apply_patch_tool_type: freeform`)을 주면 `spawn_agent` 등 협업 도구·`send_message_to_user_async`·exec 안 `apply_patch`·`clock__curr_time`이 더 붙고 설정으로 빠지지 않는다(Windows 작업 중 고정 버전으로 확인). `environments: []`라 `apply_patch`는 실패하고 ephemeral이라 `spawn_agent`도 실패하며 eTL·MCP·셸·네트워크 도구는 없다. `sleep_tool = false`로 `clock.sleep`은 뺐다.

**공용 파일(Windows 이식용).** `etl/NoticeDates.kt`, `etl/NoticeSummary.kt`(`NoticeSummary`, `NoticeSummaries`: `local`, `lines`, `INSTRUCTIONS`, `prompt`, `outputSchema`, `parseAi`, `pickEffort`, `clean`)는 `android.*` 없이 `etl/EtlLogic`·`etl/Queries`·org.json만 쓴다. 데스크톱 백엔드 포함 목록에 두 파일과 `NoticeSummaryTest`를 더해 JVM에서 컴파일·시험(14개 통과)을 따로 확인했다(`desktop/`은 고치지 않았다). 마감 기본값 이전은 `notify/NotifyModels.kt`의 `NotifySettings.migrateWindows`(Windows는 따로 같은 규칙).

**테스트.** `etl/NoticeSummaryTest`(일시·강의실·범위·준비물, 한 줄에 여러 머리말, 강의실이 둘이면 생략, 날짜 여럿이면 일시 생략, 날짜만, 일정 공지 아님/못 뽑음 = null, 시험 아닌 공지는 범위·준비물 없음, 알림 줄·AI 표시, AI 답 검증(보낸 ID만·중복·유의 3개), URL·이메일·서식 문자 제거와 자르기, 모양이 틀리면 전부 버림, 코드 펜스, 요청 글 JSON·상한·엄격 스키마, effort 고르기), `NotificationPlannerTest`(기본값 24시간·3시간, 이전은 손대지 않은 예전 기본값만, 일정 공지 요약 줄·AI 요약 우선과 표시·못 뽑으면 본문, 요약 대상 조건), 기본값에 기대던 시험(`MyDeadlinesRepeatTest`, `SubmitOkAndAgendaTapTest`)은 예전 시점을 명시, `SettingsLogicTest` 기본값.

**기기 확인 전.** 실제 ChatGPT 계정으로 백그라운드(WorkManager) 요약 턴이 90초 안에 끝나는지와 걸리는 시간, 절전·삼성 얼림에서 실패 후 기기 안 추출로 나가는지, outputSchema를 실제 모델이 받아들이는지, 기본 모델의 추론 강도 목록, 채팅 Codex가 떠 있을 때 두 app-server가 같이 도는 메모리, `codex-summary-home`에 쌓이는 것(모델 목록 캐시 등), 업데이트 뒤 마감 시점 이전, 첫 실행 안내·묻는 창·설정 스위치 화면.

## 2026-12-08: 15분 주기 확인 + 활동 스트림 가벼운 확인

새 과제·공지 알림이 최대 1시간 늦던 것을 줄였다. 주기 확인을 WorkManager 최소값 15분(flex 5분, `NotifySettings.CHECK_INTERVAL_MINUTES`)으로 바꾸고,
매번 eTL 전체 조회를 하지 않도록 앞에 가벼운 확인을 둔다(판정은 순수 `etl/ActivityCheck`, Windows 백엔드도 같이 컴파일, `ActivityCheckTest`).

- Canvas 학교(서울대·고려대): `GET /api/v1/users/self/activity_stream?per_page=10`(`get`, 한 쪽만). 지문 = 항목의 `id@updated_at`(읽음 표시는 무시).
  지문이 저장값과 다르거나, 마지막으로 성공한 전체 조회가 1시간 넘었거나(시계가 뒤로 가도), 가벼운 확인이 실패하면 기존 전체 확인을 그대로 돈다. 아니면 eTL 조회와 그 결과에 기대는 단계(새 과제·공지·성적·수업 알림 계획, 새 강의자료, 성적 파일, 지난 공지 채우기, AI 요약, 캘린더 내보내기, 제시간 알람 다시 걸기)를 건너뛴다.
- 지문과 시각(`NotifyState.lastFullCheckAt`·`activityPrint`)은 **빠짐없이 성공한 전체 조회 뒤에만** 저장한다(실패나 일부 과목을 받아 둔 정보로 메운 경우 다음 15분 확인이 다시 전체 조회). 지문은 전체 조회 전에 받은 것이라 그 사이 변화는 다음 확인에서 한 번 더 전체 조회로 잡힌다.
- Moodle 학교(연세대·KAIST)·가상 eTL: 가벼운 확인 없이 1시간에 한 번 전체(Moodle 공지 세션 유지 주기 그대로).
- 수동 확인(`KEY_MANUAL`: "지금 확인", 저장 뒤, `DeadlineAlarm.onFired`)은 언제나 전체 조회.
- 내 마감 직접 알림·시험 수고 알림·`DeadlineAlarm.scheduleEarlier`는 매번(전과 같이 네트워크 없이 먼저) 돈다. 건너뛴 확인은 설정에 "성공 · 새 소식 없음"(Moodle·가상의 대기는 기록하지 않음).
- 앱 로그 한 줄 `[notify] light check: manual|stale|changed|failed|unchanged|wait`.
- Windows: `AppController.startPolling`이 30분 전체 → 15분 가벼운 확인 + 같은 판정. 지문은 메모리에만(다시 켜면 첫 확인은 전체), 수동 갱신은 언제나 전체.

**실측(S908N, 서울대 eTL, 디버그 `ActivityProbeReceiver`)**: 항목 키는 `context_type, course_id, created_at, html_url, id, message, message_id, notification_category, read_state, title, type, updated_at, url`.
새 과제는 `type=Message`·`notification_category="Due Date"`로 온다(최근 30일 과제 19개 중 19개 확인), 공지는 `Announcement`, 성적은 `Submission`. 50개 ≈ 64KB(원문)라 10개 한 쪽은 약 13KB.

## 2026-12-08: 마감 1시간 전 미제출 다시 알림

확인해 놓고 까먹는 과제를 막으려고, 마감 1시간 전에 아직 안 냈으면 한 번 더 알린다(Android만). 계획은 순수 `notify/LastHourReminder.kt`(`LastHourReminderTest`), 묻는 창·칩은 `notify/LastHourPrompt.kt`.

- **대상**: 기본 마감 알림과 같은 스냅숏의 과제 중 미제출·누락 아님·온라인·마감까지 1시간 이하. eTL 과제(미게시는 `SnapshotFetcher`가 이미 뺌)와 내 마감(완료 아님, 시험은 `MyDeadlines.toItems`가 이미 뺌). 과목 끄기·숨긴 과목·숨긴 과제는 `CourseMute.plan`이 그대로 걸러 키만 조용히 기록한다.
- **끼우는 곳**: `NotificationPlanner.plan`의 마감 단계에서 기본 알림 뒤에 `LastHourReminder.notices`, `nextDeadlineCheckAt`에 `LastHourReminder.nextAt`(마감 − 1시간). 그래서 확인 작업(`NotifyRunner`, 새로 받은 스냅숏)과 알람 수신기(`TimedNotifications`, 받아 둔 `SnapshotCache`, 네트워크 없음) 모두 같은 규칙으로 보내고, 알람도 그 시점에 걸린다. 제출이 이미 확인된 캐시면 보내지 않는다.
- **중복 없음**: 같은 확인에서 그 과제의 기본 마감 알림이 나가면 보내지 않는다. 기본 마감 키 중 1시간 이하 시점(`deadline-m:…:{≤60}`, 예전 `deadline:…:1`)이 기록돼 있거나, 어떤 마감 키든 마감 1시간 전 이후에 기록됐으면(넓은 시점이 늦게 나감) 보내지 않는다. 사용자가 1시간 전 시점을 골라 뒀으면 그 알림 하나만 간다.
- **문구(고정)**: 제목 "마감 1시간 남았어요 · 아직 안 냈어요", 본문 "{과목} {과제} · 오늘|내일 HH:mm 마감"(KST, 내 마감은 과목 칸이 "내 마감"). 태그는 단일 마감 알림과 같은 `deadline:{과목}:{과제}`라 앞선 마감 알림을 바꾼다. 누르면 기본 마감 알림과 같은 곳(eTL 과제 / 내 일정 그 항목), eTL 과제는 "숨기기" 버튼.
- **중복 키**: `last-hour:{과목}:{과제}:{마감 epoch 분}`(마감이 미뤄지면 다시 알림). 가상 eTL "지금 확인"의 `forgetForReplay`도 지운다.
- **방식(사용자 결정)**: `NotifySettings.lastHour`(`LastHourMode`, 저장 키 `lastHourMode`, 키 없음 = 아직 안 물음 = 일반 알림).
  - 일반 알림으로(`normal`): 기존 마감 채널 `deadline`(HIGH), 방해 금지면 끝난 뒤(기본 마감 알림과 같음).
  - 알람 소리로(`alarm`): 새 채널 `deadline_urgent`(HIGH, 기본 알람 소리, `AudioAttributes.USAGE_ALARM`, 알림 분류 `CATEGORY_ALARM`), 앱 방해 금지 시간도 무시. 시스템 방해 금지는 사용자가 "알람 허용"을 켰을 때 알람으로 통과하는 것을 기대한다(기기 확인 전).
  - 안 받을래요(`off`).
  - 마감 임박 알림(`deadlineAlerts`)이 꺼져 있으면 셋 모두 보내지 않는다(제시간 알람 예약 조건도 그대로).
- **묻는 곳**: 새 설치는 첫 실행 안내 알림 단계(마감 임박 알림 아래 칩 셋, 기본 일반, "다음"에서 저장). 기존 사용자는 채팅(홈)을 열 때 한 번 `LastHourPrompt`(업데이트 > 파일 정리 > 학식 > AI 요약 다음 차례): 칩 셋 + "저장". 바깥을 눌러 닫으면 다음에 한 번 더 묻고(`lastHourAsks`), 두 번 닫으면 묻지 않고 일반 알림 그대로. 설정 → 알림의 마감 임박 알림 아래 "마감 1시간 전 미제출 다시 알리기" 칩(끔/일반 알림/알람 소리).
- 기기 확인 전: 알람 소리 채널의 실제 소리·시스템 방해 금지 통과, 화면 꺼진 폰에서 1시간 전 알람이 제때 오는지(부정확 알람 앞당기기 포함), 묻는 창·안내·설정 칩 화면.

## 2026-12-08: 내일 아침 수업 알람 확인 (Android만)

목표: 내일 아침 첫 수업이 있는데 폰에 알람이 맞춰져 있지 않으면 전날 저녁에 알린다. iOS·Windows는 하지 않았다.

- **대상**: 확인할 아침(`MorningAlarmCheck.targetDate`: 04시 전이면 오늘, 아니면 내일)의 첫 수업이 12:00 전에 시작하는 날만. 수업은 `TimetableStore.load()`(수강편람 캐시 + 직접 넣은 수업)를 `TimetableLogic.day`(보강 포함, 휴강 제외) → `CourseFilter.timetableDay`(시간표에서도 숨긴 과목 제외)로 고른다. 브리핑 "오늘 수업"과 같은 규칙이다(수업 알림의 `alertDay`는 알림 끈 과목도 빼지만, 알림을 껐어도 수업은 가므로 쓰지 않는다). 네트워크 없음, 가상 eTL도 시간표가 있으면 동작.
- **판정**(`notify/MorningAlarmCheck.judge`, 순수): 다음 시스템 알람(`AlarmManager.getNextAlarmClock()`, 권한 없음, 시계 앱이 `setAlarmClock`으로 건 것만 보임)이
  - [그날 04:00, 첫 수업 시작) → `HAS_ALARM`(이미 보낸 알림이 있으면 지운다),
  - 그날 04:00 전(오늘 밤) → `DEFER`, 그 알람 1분 뒤 다시 본다(그 알람이 울려야 다음 알람이 보인다),
  - 없거나 수업 시작 이후 → `MISSING`.
  - 21시 전이면 `WAIT`(21시에 다시), 그날 04시 이후·오전 수업 없음은 `NO_CLASS`.
- **알림**: 채널 `class`(HIGH) 재사용, 제목 "내일 아침 알람이 없어요"(자정 뒤에는 "오늘"), 본문 "내일 9:30 {과목} · 알람이 꺼져 있거나 수업 뒤에 맞춰져 있어요", 키 `morning-alarm:{날짜}`로 하루 한 번(기존 `NotifyState`·`NoticeDelivery`). 방해 금지 시간이면 수업 알림처럼 보내지 않고 기록도 하지 않는다(그 뒤 15분 확인이 창 안이면 다시 본다). 본문을 누르면 채팅.
- **[7:30 알람 만들기]**(버튼 이름에 실제 시각, 처음엔 "알람 맞추기"): `notify/SetAlarmActivity`(내보내지 않는 투명 액티비티)가 `AlarmClock.ACTION_SET_ALARM`(EXTRA_HOUR/MINUTES = 수업 시작 90분 전, EXTRA_MESSAGE "영민이: {과목}", EXTRA_SKIP_UI=false)을 시계 앱에 보낸다. 받을 앱이 없으면 토스트. 매니페스트 `com.android.alarm.permission.SET_ALARM`(일반 권한). **삼성 시계는 EXTRA_SKIP_UI=false여도 확인 화면 없이 바로 알람을 저장한다**(2026-12-08 S908N). 사용자 결정(A)으로 그대로 두고 버튼 이름을 "{시각} 알람 만들기"로 바꿨으며, 누르면 그 알림을 닫아(`NotificationManagerCompat.cancel`) 두 번 누르는 중복 생성을 막는다. 같은 날 다시 알리지 않는 것은 `morning-alarm:{날짜}` 기록이 맡는다. 아침에 알리는데 권할 시각이 이미 지났으면 버튼을 뺀다(지난 시각을 보내면 시계가 내일 알람을 만든다).
- **예약**: 새 알람 시스템 없이 `TimedNotifications.plan`의 다음 목표에 `DEFER` 재확인 시각과 `nextWindowAt`(앞으로 8일 중 오전 수업이 있는 날의 전날 21시)를 더해 `DeadlineAlarm`이 건다. `DeadlineAlarm.rearm`(앱 시작·재부팅)도 `nextMorningCheckAt`을 `scheduleEarlier`로 넣는다. `needsTimedCheck`에 `morningAlarmCheck`를 더해 다른 알림을 다 꺼도 알람 목표를 거두지 않는다. 21시 알람이 울리면 기존 규칙대로 eTL 전체 확인 작업도 한 번 돈다.
- **다시 판정**: `SystemEventReceiver`가 `AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED`(암시적 브로드캐스트 예외 목록)를 받아 21~04시이고 설정이 켜져 있을 때만 `goAsync` 스레드에서 `TimedNotifications.reschedule`. 그 밖 시각에는 아무것도 하지 않는다. 15분 주기 확인 끝의 `reschedule`도 같은 판정을 돈다. 이미 알린 뒤 알람을 맞추면 `TimedNotifications.Result.cancelTags`로 알림을 지운다(키는 남아 다시 지워도 그날은 또 오지 않음).
- **설정**: 설정 → 알림 "아침 수업 알람 확인"(`NotifySettings.morningAlarmCheck`, 저장 키 `morningAlarmCheck`, 기본 켬).
- **시험**: `MorningAlarmCheckTest`(알람 없음, 수업 전/04:00 알람, 수업 뒤·다음 날 알람, 오늘 밤 알람 미룸, 오전 수업 없음, 휴강·숨김 제외, 21시 전 대기·04시 뒤 끝, 자정 뒤 "오늘", 다음 확인 시각, `TimedNotifications.plan` 연결·방해 금지·끄기·알람 맞춘 뒤 지우기).
- **기기 확인 전**: 삼성 시계 앱이 `getNextAlarmClock`에 보이는지, `NEXT_ALARM_CLOCK_CHANGED`가 앱이 꺼져 있을 때도 매니페스트 수신기로 오는지, 삼성 시계가 `ACTION_SET_ALARM`을 받아 시각·이름을 채우는지, 21시 알람이 Doze에서 제때 오는지(정확한 알람 접근이 없으면 앞당긴 부정확 알람), 알람 맞춘 뒤 알림이 사라지는지.

**기기 확인에서 고친 것(2026-12-08 S908N)**
- **시계 앱이 아닌 알람에 속음(거짓 음성)**: `dumpsys alarm`의 다음 알람에 삼성 Find My Mobile(`com.samsung.android.fmm`, 약 2시간마다)과 캘린더 제공자(`com.android.providers.calendar`, 일정 알림)의 `setAlarmClock`이 섞여, 그 알람이 [04:00, 수업) 안이면 `HAS_ALARM`으로 보고 경고를 안 보냈다.
  이제 `AlarmClockInfo.showIntent?.creatorPackage`가 시계 앱일 때만 기상 알람이다(`MorningAlarmCheck.isClockApp`): `AlarmClock.ACTION_SHOW_ALARMS`를 받는 액티비티 패키지(없으면 `ACTION_SET_ALARM`, 매니페스트 `<queries>`에 두 인텐트) 또는 알려진 시계 앱(`com.sec.android.app.clockpackage`, `com.google.android.deskclock`). showIntent가 없으면 아니다.
  시계 앱이 아닌 알람이 [04:00, 수업) 안이면 `DEFER`(그 알람 1분 뒤), 수업 뒤면 `MISSING`. 재확인이 04시를 넘기면 `TimedNotifications.plan`이 silent 키 `morning-alarm-wait:{날짜}`를 남기고, 그 키가 있으면 정오 전까지 확인할 아침을 오늘로 두고 `judge(waiting = true)`가 수업 시작 전까지 계속 본다(FMM 때문에 새벽에 2시간마다 깨는 것은 허용). 수업 시작이 지나면 그만, 아침에 시계 알람을 찾으면 `morning-alarm:{날짜}`를 silent로 남겨 그날 끝(울린 뒤 다시 보면 "없음"으로 오인하지 않게). 미루지 않은 아침은 예전처럼 04시 뒤에 보지 않는다.
  판정마다 앱 로그 `[morning] {날짜} {판정} 다음 알람 HH:mm ({만든 패키지}, 시계 앱 true/false)`. 남은 틈: 04시 뒤 재확인 알람이 크게 늦어 시계 알람이 울린 뒤에 돌면 "없음"으로 볼 수 있다.
- **마감 알림이 남음**: 내 마감을 지우거나 완료해도 떠 있던 "마감 1시간 전" 알림이 남았다. `MyDeadlineStore`가 저장할 때 완료 안 한 회차 ID(`MyDeadlines.liveItemIds`) 중 빠진 것을 `onGone`으로 넘겨 `NotificationPoster.cancelDeadline`이 `deadline:-1:{회차}`·`mine-remind:{회차}` 알림을 지운다(마감 시각을 바꿔 새 ID가 된 옛 알림도). eTL 과제는 확인 작업이 제출된 과제(마감이 지난 지 하루 안이거나 8일 안)의 `deadline:{과목}:{과제}` 알림을 지운다. 여러 과제 묶음 알림(`deadline:wm…`)은 그대로.

## 2026-12-08: 학교 공개 공지

사용자 요청: 장학금·해외 프로그램·수강신청 같은 학교 공지를 놓치지 않게, 고른 공개 게시판의 새 글을 알리고 신청 기간을 내 일정에 넣기 쉽게 한다. 로그인이 필요한 mySNU는 하지 않는다(사용자 결정, 후속 과제). 비서 도구는 이번에 넣지 않았다.

**게시판 조사(2026-12-08, 익명 GET, 사이트당 1~2번)**
- 서울대 일반공지 `https://www.snu.ac.kr/snunow/notice/genernal`(주소 철자 그대로): 표 한 줄 = `<a href="/snunow/notice/genernal?md=v&bbsidx=N"><span class="txt">제목</span><span class="icon-file">첨부파일 있음</span></a>` + `col-date` "2026. 12. 2.". 첫 쪽 7개, UTF-8, 약 106KB.
- 공과대학 공지 `https://eng.snu.ac.kr/communication/notice/notice`: 같은 CMS, 제목은 a 안 글자(`&#039;` 같은 엔터티), `class="date"` "2026.12.08.", 고정 공지(`tr.em`) + 일반 글 10개, 작성자 칸에 사람 이름이 있다(알림·저장에 쓰지 않음). `departmental-announcements`(학과 공지 모음)는 비어 있었다.
- 공대 학과: 같은 CMS(`…?md=v&bbsidx=N`)는 원자핵공학과 `nucleng.snu.ac.kr/community/notice`, 조선해양공학과 `naoe.snu.ac.kr/news/notice`(학생 소식 `news/students`는 수상 소식이라 뺌), 항공우주공학과 `aerospace.snu.ac.kr/board/notice`(`bm=v`, 링크 끝 `&page=1`). 첫 쪽 30개(고정 공지 포함), 날짜 "2026-12-08". 제목 안에 날짜가 든 글("2026. 12. 2.(수)")이 있어 등록일은 링크를 뺀 나머지 칸에서 찾는다.
- 뺀 학과(다른 CMS): 기계 `me`(kboard), 산업 `ie`(kboard), 에너지자원 `ere`·건설환경 `cuee`(gnuboard), 재료 `mse`, 화학생물 `cbe`(`.do`), 컴퓨터 `cse`·건축(스크립트로 그리는 화면), 전기정보 `ee`(연결 시간 초과). 필요하면 `NoticeBoard.parse`에 파서를 더한다.

**구현**: `schoolnotice/` — `SchoolNotices.kt`(표·파서·계획, 순수), `SchoolNoticeClient.kt`(네트워크, 예외 넷), `SchoolNoticeCheck.kt`(저장·실행·알림), `SchoolNoticeSettingsActivity.kt`(설정 화면). 기존 파일은 꼭 필요한 줄만: `Channel.SCHOOL_NOTICE`, `Notice.browserUrl`·`NoticeTap.BROWSER`(외부 브라우저 `ACTION_VIEW`+BROWSABLE, https만), 채널 만들기·우선순위, 알림 기록 이름 "학교 공지", `NotifyRunner.runCheck` 한 줄, 설정 목록 한 칸, 매니페스트, Windows `build.gradle.kts` include.
- 계획: 게시판마다 3시간(10분 여유), 처음 읽기·다시 고르기·실패 뒤 첫 성공은 기준선, 실패·빈 목록(모양이 바뀌었을 수도)은 기록 그대로 30분 뒤, 본 ID 300개, 키워드(쉼표, 최대 20개, 대소문자 무시, 제목만)에 안 맞는 새 글도 본 것으로.
- 알림: 게시판별 묶음 "{게시판} 새 공지"/"… N개", 펼치면 제목과 날짜 줄("신청 기간: ~12/4(금)", "일정: 12/11(금)~12/28(월)"), 누르면 원문(하나)·목록(여럿), 글 하나에 날짜가 있으면 "내 일정에 넣기"(채팅 입력창 채우기). 방해 금지 중에는 확인하지 않아 끝난 뒤 알린다.
- 시험: `SchoolNoticesTest`(실제 목록을 줄인 `SchoolNoticeFixture`: 본부·공대·항공·조선, 작성자 이름은 지움; 파서·호스트 거부·계획·키워드·상한·날짜 줄, Windows 백엔드도 실행), `SchoolNoticeCheckTest`(알림 모양·누르기).

확인 작업 로그 `[school-notice] 게시판 N개, 알림 M건[, 기준선 K개][, 실패 F]`: 처음 읽어 기준선만 잡은 게시판 수를 따로 적어 "알림 0건"과 구분한다(2026-12-08).

**기기 확인 전**: 설정 화면(다크 모드·큰 글꼴), 실제 확인 작업에서 첫 기준선 → 새 글 알림, 알림 누르기(외부 브라우저 원문), "내 일정에 넣기", 백그라운드 네트워크 차단 때 실패 → 30분 뒤 다시, 사이트 첫 쪽 모양이 바뀌면 빈 목록(알림 없음) — 앱 로그 `[school-notice]`로 본다.


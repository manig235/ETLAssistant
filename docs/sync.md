# 기기 간 연동 (2026-12-08, Android 먼저, 기기 확인 전)

폰과 태블릿처럼 여러 기기에서 영민이를 쓸 때 내 일정·시간표 같은 정보를 **사용자가 고른 파일 하나**(`youngmin-sync.json`)에 두고 기기끼리 맞춘다.
OAuth·Google API·서버 없음. 파일은 시스템 파일 선택기로 고르며 보통 구글 드라이브에 둔다(아무 문서 제공자나 된다).

## 화면

- 설정 → "기기 간 연동"(`sync/DeviceSyncActivity`): "새 연동 파일 만들기"(`ACTION_CREATE_DOCUMENT`, 이름 채움) 또는 "다른 기기에서 만든 파일 고르기"(`ACTION_OPEN_DOCUMENT`).
  고르면 `takePersistableUriPermission`(읽기+쓰기)을 받고, 문서 제공자가 `FLAG_SUPPORTS_WRITE`를 주지 않으면 거절, 첫 맞추기가 실패하면 연결하지 않고 한국어 오류를 보인다.
  연결된 뒤에는 파일 이름, 마지막으로 맞춘 시각 또는 오류, "지금 맞추기", "연동 끊기"(파일과 기기 정보는 그대로), 맞추는/맞추지 않는 정보 목록, 지연·평문 저장 안내.
- 첫 실행 안내 환영 단계(학교 고르기 앞): 보조 버튼 "이미 영민이를 써봤어요 (정보 연동하기)" → 파일 고르기 → 가져오기 → 알림·학식 단계 선택값을 가져온 값으로 바꾸고 안내를 이어 간다.
  파일에 학교가 있으면 학교 고르기의 **기본 선택**으로만 쓴다(그 단계에서 바꿀 수 있다). 학교·ChatGPT 로그인은 기기마다 다시 한다(화면 한 줄·토스트).
- 화면 문구에 형식 이름("JSON")이나 "SAF"는 쓰지 않는다.

## 맞추는 때

앱 프로세스 시작(`Phase0App` → `DeviceSync.init`), 채팅 화면 `onStart`(`syncSoon`), 주기 확인 작업(`NotifyCheckWorker`가 `syncNow`, 알림을 꺼 둬도),
연동 대상 저장소가 바뀐 뒤 4초 모아서. 실시간 푸시는 없어 다른 기기에는 몇 분 늦게 보일 수 있다(설정에 안내).
한 번 맞추기 = 이 기기 변경에 시각 찍기 → 파일 읽기 → 병합 → 바뀌었으면 이 기기 저장소에 넣기 → 파일과 다르면 쓰기. 모두 `device-sync` 스레드 하나에서 차례로 돈다.

저장소 코드는 거의 건드리지 않는다: 연동 대상 SharedPreferences에 변경 알림(`OnSharedPreferenceChangeListener`)을 붙여 바뀐 순간 지난번 값과 비교해
바뀐 항목에 그 시각을 찍는다(`SyncEngine.stamp`). 받은 값은 각 저장소의 원래 저장 경로로 넣는다(위젯·캘린더·알람이 따라온다):
`MyDeadlineStore.save`, `TimetableStore.saveCustomList`, `TimetableChangeStore.save`, `HiddenAssignmentStore.save`, `CourseFilterStore.saveFilter`(새), 설정은 저장소 키에 직접 쓴 뒤
`NotifyScheduler.apply`·`MealScheduler.apply`·화면 모드 적용·`AppLook.saveTitle`, 일정이 바뀌면 `TimedNotifications.reschedule`.
맞추는 도중 사용자가 고친 것이 보이면 넣지 않고 다음으로 미룬다(확인과 저장 사이의 아주 짧은 틈은 남아 있다).

## 연동 항목

| 키 | 내용 | 원본 |
|---|---|---|
| `mine:{id}` | 내 마감·시험 한 개(반복·알림 시각 포함, 완료·건너뛴 회차 뺌) | prefs `my_deadlines` `items` |
| `mine:{id}:done:{YYYY-MM-DD}` / `mine:{id}:skip:{날짜}` | 반복 마감의 완료·건너뛴 회차 하나(값 `true`) | 같은 항목의 `doneDates`·`skipDates` |
| `class:{과목 ID}` | 시간표에 직접 넣은 수업(음수 ID) | prefs `timetable` `custom` |
| `change:{id}` | 보강·휴강 | prefs `timetable_changes` `items` |
| `hidden:{과목}:{과제}` | 숨긴 과제 | prefs `hidden_assignments` `state` |
| `course:{과목 ID}` | 과목별 알림(끄기·숨기기·시간표에서 숨기기). 받아 둔 과목 목록은 캐시라 뺌 | prefs `course_filter` `state`의 `courses` |
| `set:{저장소}:{키}` | 앱 설정 한 키(아래) | 해당 prefs |

반복 회차를 회차마다 키로 둔 이유: 폰에서 12/7 회차, 태블릿에서 12/14 회차를 끝내면 항목 단위 최신 쓰기로는 하나가 사라진다. 회차 키라 둘 다 남고, 완료를 되돌리면 그 회차만 묘비가 된다.

**앱 설정(`SyncCodec.SETTINGS`, 종류 b=참/거짓 i=정수 s=글)**
- `notify_settings`: deadlineAlerts b, announcementAlerts b, deadlineWindowsMinutes s, deadlineWindowsHours s, deadlineWindowsVersion i, deadlineWindowsDefault2 b,
  briefEnabled b, briefMinutesOfDay s, quietEnabled b, quietStartMinutes i, quietEndMinutes i, hideContentOnLockScreen b, changeAlerts b, classAlerts b,
  classLeadMinutes i, submitAlerts b, submitOkAlerts2 b, newFileAlerts b, examDoneAlerts b, aiNoticeSummary b(없음 = 아직 안 물음),
  lastHourMode s(마감 1시간 전 다시 알림: normal/alarm/off, 없음 = 아직 안 물음), morningAlarmCheck b(아침 수업 알람 확인)
- `school_notice`: boards s(고른 학교 공지 게시판 ID, 쉼표), keywords s(키워드). 새로 받은 게시판은 그 기기의 첫 확인이 기준선만 잡는다
- `meal_settings`: settings s(학식 알림 전체 JSON 한 덩어리)
- `appearance`: mode s(화면 모드) · `app_settings`: casualTone b(반말) · `app_look`: title s(채팅 화면 제목) · `study_settings`: publicExams b(공개 기출 자료 찾기)

종류가 다른 값은 넣지 않는다(저장소가 읽다 죽지 않게). 넣지 못한 값은 다음 변경 확인 때 이 기기 값으로 다시 덮인다.

**맞추지 않는 것**: 학교 토큰·로그인 쿠키, ChatGPT 로그인·API 키, 대화, 받은 파일·만든 PDF, 성적 통계·학번·성적 파일 보류, 알림 기록·중복 방지 기록·기준선, eTL 캐시,
기기별 설정(정확한 알람 접근·배터리 최적화·알림 권한, 캘린더 연동 대상·읽을 캘린더·되돌리기 기록, 앱 아이콘 별칭, 받은 파일 정리 기간, 비서 쓰기 권한(기기마다 동의),
AI 모델·추론 강도(계정마다 목록이 다름), 화면 안내 표시 기록(`ui`·`onboarding`, 1시간 전 묻는 창 닫은 횟수 `lastHourAsks`), 업데이트 확인),
학교 공지의 본 글·마지막 확인 기록(`school_notice`의 `state`).

## 파일 형식 (version 1)

```json
{
  "format": "youngmin-sync",
  "version": 1,
  "writtenAt": 1765170000000,
  "school": "snu",
  "entries": {
    "mine:1765000000000": {"at": 1765170000000, "value": {"id": 1765000000000, "title": "장학금 서류", "due": 1765209540000, "memo": "", "done": false, "reminders": []}},
    "mine:1765000000000:done:2026-12-07": {"at": 1765170000000, "value": true},
    "change:1764900000000": {"at": 1765100000000, "deleted": true},
    "set:notify_settings:quietEnabled": {"at": 0, "value": true}
  }
}
```

- `value`는 각 저장소가 앱 안에 쓰는 모양 그대로다(다른 플랫폼은 같은 필드 이름을 쓴다). 비교는 키를 정렬한 JSON 글(`SyncJson.canonical`)로 한다(키 순서 차이로 "바뀜"이 되어 끝없이 다시 쓰지 않게).
- `at`은 바뀐 시각(epoch ms). 지운 항목은 `deleted: true` 묘비로 30일 남긴다.
- `school`은 마지막으로 쓴 기기의 학교 ID(새 기기 학교 고르기의 기본값으로만).
- 파일 뒤의 공백은 무시한다(일부 문서 제공자가 "wt"를 몰라 "w"로 쓸 때 예전 길이만큼 공백을 붙인다).

## 병합 (`SyncEngine`, android.* 없음)

- 키별로 `at`이 늦은 쪽이 이긴다. 같으면 파일 쪽. 묘비도 같은 규칙(지운 뒤 다른 기기에서 고친 것은 살아난다).
- 30일 지난 묘비는 버린다. 30일 넘게 연동하지 않은 기기가 지운 항목을 다시 살릴 수 있다(알려진 한계).
- **처음 연결한 기기의 기존 값은 시각 0**: 새 기기의 기본 설정이 쓰던 기기 설정을 덮지 않는다. 새 기기에만 있던 일정은 키가 달라 합쳐진다. 연결할 때마다 지난번 값을 비우므로 다시 연결해도 같다.
- 시각은 기기 시계를 그대로 쓴다(시계가 크게 틀린 기기의 변경이 이기거나 질 수 있다).
- 내 마감은 마감 시각을 고치면 새 ID로 저장하므로(알림 기록 때문) 연동에서는 옛 ID 묘비 + 새 ID 추가로 보인다.
- 모르는 버전(`version` > 1)이면 "앱을 업데이트해 주세요", 깨진 파일·다른 파일·5MB 초과면 "연동 파일이 아니거나 망가졌어요"로 멈추고 **덮어쓰지 않는다**.

## 막는 때·지우는 것

- 가상 eTL(데모)에서는 연결·맞추기를 하지 않는다(`DeviceSync.DEMO_BLOCKED`).
- prefs `device_sync`(파일 주소·이름·지난번 값·마지막 결과·파일의 학교)는 `DemoWipe.CLEAR_PREFS`에 있어 "학교 바꾸기"와 가상 eTL 끝내기가 내 일정 등과 **함께** 지운다
  (지난번 값만 남으면 지운 것을 다른 기기에 삭제로 퍼뜨린다). 이때 받아 둔 파일 권한은 풀지 않는다(남아도 쓰지 않음).
- 개인정보처리방침 2항 "기기 간 연동"(2.5): 고른 파일에 위 정보가 암호화 없이 저장되고 그 파일의 클라우드가 보관한다.

## 기기 확인할 것

- 구글 드라이브 문서 제공자: `ACTION_CREATE_DOCUMENT`로 만들기, `takePersistableUriPermission`(읽기+쓰기) 성공 여부, `FLAG_SUPPORTS_WRITE`, `openOutputStream(uri, "wt")` 지원(안 되면 "w" + 공백), 재부팅 뒤 권한 유지.
- 드라이브가 다른 기기의 변경을 언제 보여 주는지(드라이브 앱 캐시로 몇 분 늦을 수 있음), 오프라인일 때 읽기·쓰기 오류 문구.
- 폰 ↔ 태블릿: 내 마감 추가·수정(새 ID)·삭제, 반복 회차 완료가 양쪽에 남는지, 보강·휴강, 숨긴 과제, 과목별 알림, 알림 설정·방해 금지·학식 식당·화면 모드·제목이 넘어오고 알람·위젯·캘린더가 따라오는지.
- 첫 실행 안내의 "이미 영민이를 써봤어요" → 학교 기본 선택, 알림·학식 단계에 가져온 값이 보이는지, 이후 학교 로그인·ChatGPT 로그인.
- 학교 바꾸기·가상 eTL 끝내기 뒤 연동이 꺼지고 다른 기기의 정보가 지워지지 않는지.
- 백그라운드(앱 닫힘)에서 주기 확인 작업의 맞추기가 드라이브 제공자를 부를 수 있는지(절전·앱 얼림).
- iOS·Windows는 아직 없다. 같은 형식(`version` 1, 위 키·값 모양)을 쓴다.

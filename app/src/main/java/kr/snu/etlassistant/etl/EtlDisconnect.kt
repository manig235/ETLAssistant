package kr.snu.etlassistant.etl

import android.content.Context
import java.io.File

/**
 * 설정의 "eTL 연결 해제". 토큰과, 앱이 eTL에서 **스스로** 받아 둔 캐시를 지운다.
 *
 * 지우는 것:
 * - eTL 토큰(Keystore로 암호화한 값), 게시판(LearningX) 세션 토큰(메모리)
 * - 과제 목록 캐시(`etl_snapshot`: 내 일정·위젯·알림 대체용), 새 과제·성적 비교 기준(`notify_watch`),
 *   새 강의자료 비교용 과목별 파일 목록(`notify_files`)
 * - 수강편람에서 받은 정규 시간표(`timetable`의 `weekly`), 비서용 강의계획서 첨부(`workspace/etl-files/syllabus/`)
 * - 성적 통계(`score_stats`): eTL 점수 분포와, 비서가 공지에서 읽거나 직접 저장한 분포·내 점수 모두(성적 정보라 함께 지운다)
 * - Moodle 학교(연세대·KAIST)의 웹 세션 쿠키(암호화 값)와 공지 본문 캐시(`moodle_notices`), 고려대 로그인 세션 쿠키(지금 학교 토큰이라 [run]이 지운다)
 * - 성적 파일 처리 기록·내 점수 보류 목록(`grade_files`), 내 행 찾기용 학번·이름(`student_id`), 받다 남은 성적 파일(`no_backup/grade-files/`)
 * - "등록할 공지" 목록과 지난 공지 채움 표시(`pending_notices`의 `items`·`backfilled`, 다시 이으면 다시 채운다. 무시한 공지 ID는 남긴다)
 *
 * 남기는 것(사용자가 직접 만들었거나 요청한 것, 따로 지울 수 있다):
 * - 대화와 그 안에서 받은 파일·쪽 이미지(대화 삭제), 알림 기록(알림 기록 화면의 지우기),
 *   내 마감, 직접 넣은 수업·보강/휴강, 폰 Download/etl/에 저장한 파일
 * - 알림 중복 방지 기록(`notify_state`): 알림 ID만 있고, 지우면 내 마감 알림이 다시 울릴 수 있다
 * - 캘린더로 내보낸 eTL 과제 일정과 그 매핑(`calendar_export`): 과제 목록 캐시가 비면 다음 동기화가 eTL 일정을 지우지 않고
 *   그대로 둔다(내 마감 일정만 계속 맞춤). 지우려면 설정 → 캘린더에서 내보내기를 끈다.
 */
object EtlDisconnect {

    /** eTL 데이터 캐시만 지운다(토큰 제외). 순서상 토큰을 먼저 지운 뒤 부른다. */
    fun clearCaches(context: Context) {
        val app = context.applicationContext
        BoardSession.clear()
        MoodleNotices.clear(app) // Moodle 학교 웹 세션 쿠키와 공지 본문 캐시
        IlosBackend.reset() // 서강대 eClass 세션의 메모리 기억
        app.getSharedPreferences(SchoolMode.ILOS_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("etl_snapshot", Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("notify_watch", Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("notify_files", Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("timetable", Context.MODE_PRIVATE).edit().remove("weekly").apply()
        ScoreStatsStore(app).clear()
        app.getSharedPreferences("grade_files", Context.MODE_PRIVATE).edit().clear().apply()
        app.getSharedPreferences("student_id", Context.MODE_PRIVATE).edit().clear().apply()
        File(app.noBackupFilesDir, "grade-files").deleteRecursively()
        kr.snu.etlassistant.notify.PendingNoticeStore(app).clearEtl()
        val root = File(app.filesDir, "workspace/${EtlFiles.DIR}")
        File(root, EtlFiles.SYLLABUS_DIR).deleteRecursively()
        // 이전 빌드는 계획서 첨부를 etl-files/ 바로 아래 `syllabus-…`로 두었다.
        root.listFiles()?.filter { it.isFile && it.name.startsWith("syllabus-") }?.forEach { it.delete() }
    }

    fun run(context: Context) {
        EtlService.tokens(context).clear()
        clearCaches(context)
    }
}

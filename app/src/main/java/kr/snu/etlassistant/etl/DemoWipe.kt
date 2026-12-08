package kr.snu.etlassistant.etl

import java.io.File

/**
 * 가상 eTL을 끝낼 때 무엇을 지우는지(순수: 이름 목록과 파일 지우기만, Context 없음 → 단위 테스트).
 *
 * 가상 eTL은 **이 폰에 실제 데이터가 하나도 없을 때만** 들어갈 수 있으므로([hasUserData]),
 * 끝낼 때 아래 저장소에 있는 것은 모두 가상 모드에서 생긴 것이다. 그래서 통째로 지운다.
 * 남기는 것: 실제 eTL 토큰 저장소(`etl_secure`, 가상 모드에서는 읽지도 쓰지도 않는다), ChatGPT 로그인,
 * 알림·화면·말투·학식·쓰기 권한 같은 **설정**.
 */
object DemoWipe {

    /** 통째로 비우는 SharedPreferences(가상 과목·과제·공지·성적·시간표와, 가상 모드에서 사용자가 만든 것). */
    val CLEAR_PREFS: List<String> = listOf(
        // "eTL 연결 해제"가 지우는 것(EtlDisconnect.clearCaches)과 같은 저장소
        "etl_snapshot", "notify_watch", "notify_files", "score_stats", "grade_files", "student_id",
        // Moodle 학교 공지: 공지 본문 캐시와 웹 세션 쿠키(암호화 값, 학교 바꾸기 때 지운다)
        MoodleNotices.CACHE_PREFS, MoodleNotices.SESSION_PREFS,
        // 가상 모드에서 사용자가 만들거나 고른 것
        "my_deadlines", "timetable", "timetable_changes", "hidden_assignments", "course_filter", "score_stats_ui",
        // 가상 과목·과제를 가리키는 기록
        "notify_state", "notify_history", "pending_notices", "deadline_alarm", "generated_files", "semester_setup",
        // 가상 모드에서는 캘린더 연동을 막지만, 남은 것이 있으면 같이 지운다
        "calendar_export", "calendar_read", "calendar_undo",
        // 기기 간 연동 설정(파일 주소·지난번 값). 위 저장소와 함께 지워야 지운 것을 다른 기기에 "삭제"로 퍼뜨리지 않는다.
        "device_sync",
    )

    /**
     * 학교를 바꿀 때 통째로 비우는 저장소(2026-12-05): 가상 eTL과 같되 AI가 만든 파일 기록(`generated_files`, 폰의 만든 PDF는 남김)은 남기고,
     * 서울대 학식 설정·캐시·알람은 지운다.
     */
    val SWITCH_CLEAR_PREFS: List<String> = CLEAR_PREFS - "generated_files" + listOf("meal_settings", "meal_cache", "meal_alarm")

    /** 설정 저장소에서 이 키만 지운다(나머지 설정은 남긴다). */
    val REMOVE_KEYS: Map<String, List<String>> = mapOf(
        "app_settings" to listOf("currentChatId", "threadId", "pendingThreadDeletes"),
        "onboarding" to listOf("completed"), // 끝내면 첫 실행 안내를 처음(환영 화면)부터 다시
    )

    /** 절대 건드리지 않는 저장소(시험용 대조). */
    val KEEP_PREFS: List<String> = listOf("etl_secure", "etl_login", "notify_settings", "assistant_write_policy", "appearance", "app_look", "meal_settings")

    /** 여기에 무엇이든 있으면 실제로 쓰던 폰이다 → 가상 eTL에 들어가지 못하게 한다(끝낼 때 지워질 수 있으므로). */
    val USER_DATA_PREFS: List<String> = listOf(
        "etl_snapshot", "my_deadlines", "timetable", "timetable_changes", "hidden_assignments", "course_filter",
        "score_stats", "notify_history", "generated_files", "calendar_export", "calendar_read", "calendar_undo",
    )

    /**
     * 실제 데이터가 있는가. [prefsEmpty]는 그 이름의 저장소가 비었는지, [filesDir]은 앱 내부 파일 폴더.
     * 대화가 하나라도 있거나(`chats/`, 예전 `chat.json`) 받아 둔 파일이 있으면 있는 것으로 본다.
     */
    fun hasUserData(filesDir: File, prefsEmpty: (String) -> Boolean): Boolean {
        if (USER_DATA_PREFS.any { !prefsEmpty(it) }) return true
        if (File(filesDir, "chat.json").exists()) return true
        if (File(filesDir, "chats").listFiles()?.any { it.isFile && it.length() > 2 } == true) return true // "[]"뿐인 색인은 빈 것
        return File(filesDir, "workspace").walkTopDown().any { it.isFile }
    }

    /**
     * 앱 내부 파일을 지운다: 대화(`chats/`, `chat.json`), 작업 폴더(받은 가상 파일·첨부·만든 파일의 사본),
     * Codex 대화 기록(`codex-home`의 로그인 파일을 뺀 전부: rollout과 내부 DB), 받다 남은 성적 파일, 내보내기 캐시.
     * `codex-home`의 설정 파일은 실행마다 앱이 다시 쓴다. 지운 파일 수를 돌려준다.
     */
    fun wipeFiles(filesDir: File, noBackupDir: File, cacheDir: File): Int {
        var n = 0
        fun rm(f: File) {
            if (!f.exists()) return
            n += f.walkBottomUp().count { it.isFile }
            f.deleteRecursively()
        }
        rm(File(filesDir, "chats"))
        rm(File(filesDir, "chat.json"))
        rm(File(filesDir, "workspace"))
        rm(File(noBackupDir, "grade-files"))
        rm(File(cacheDir, "ics"))
        rm(File(cacheDir, "camera"))
        // ChatGPT 로그인을 옮기는 중인 파일(auth.json, .auth-*)은 남긴다. 로그인은 가상·실제가 같이 쓴다.
        File(filesDir, "codex-home").listFiles()?.filter { !isAuthFile(it.name) }?.forEach(::rm)
        return n
    }

    fun isAuthFile(name: String): Boolean = name == "auth.json" || name.startsWith(".auth-")
}

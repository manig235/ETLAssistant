package kr.snu.etlassistant.etl

/**
 * Moodle 학교(연세대 LearnUs 등)의 비서 지침(AGENTS.md). 서울대 지침에서 그 학교가 못 쓰는 도구([School.hiddenTools])를
 * 말하는 항목과 서울대 전용 절(게시판·시간표·강의계획서·학식·eTL API 경로)을 빼고, 학교 안내를 앞에 붙인다.
 * 고려대(Canvas)도 같은 방식으로 서울대 전용 절(게시판·시간표·강의계획서·학식)을 빼고 학교 안내를 붙인다(eTL API 경로는 Canvas라 그대로 둔다).
 * 서울대 지침을 그대로 따라가므로 공통 규칙(말투·보안·쓰기 규칙)은 한 곳에서만 고친다. 학교 이름·주소는 [School] 값에서만 온다.
 */
object AgentsMoodle {

    private val DROP_SECTIONS = listOf("게시판", "시간표", "강의계획서", "학식 메뉴", "eTL API 경로")
    private val ITEM = Regex("^\\s*(- |\\d+\\. )")

    fun derive(base: String, school: School): String {
        if (school.isSnu) return base
        val site = school.moodle
        val drop = if (school.canvasApi) DROP_SECTIONS - "eTL API 경로" else DROP_SECTIONS
        val hidden = school.hiddenTools.map { Regex("(?<![A-Za-z0-9_])${Regex.escape(it)}(?![A-Za-z0-9_])") }
        val lines = base.lines()
        val out = mutableListOf<String>()
        var dropSection = false
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#")) {
                dropSection = line.startsWith("## ") && drop.any { line.removePrefix("## ").startsWith(it) }
                if (!dropSection) out += line
                i++
                continue
            }
            if (dropSection) { i++; continue }
            if (!ITEM.containsMatchIn(line)) { out += line; i++; continue }
            // 목록 항목 하나(더 들여 쓴 이어지는 줄 포함). 숨긴 도구를 말하면 통째로 뺀다.
            val indent = line.indexOfFirst { it != ' ' }
            var j = i + 1
            while (j < lines.size && lines[j].isNotBlank() && !ITEM.containsMatchIn(lines[j]) && lines[j].indexOfFirst { it != ' ' } > indent) j++
            val block = lines.subList(i, j)
            if (block.none { l -> hidden.any { it.containsMatchIn(l) } }) out += block
            i = j
        }
        val lms = school.lmsName
        val intro = if (school == School.SOGANG) listOf(
            "- 지금은 ${lms}(ILOS, ${school.origin})에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 ${lms} 기준으로 읽는다(도구 이름은 그대로 `etl_*`). 앱이 eClass 화면을 읽어 Canvas 모양으로 바꿔 주므로 일부 칸(제출 시각·제출 파일·점수·파일 크기)은 비어 있다.",
            "- 앱은 ${lms} 로그인 세션으로 읽는다. 로그인이 만료됐다는 오류면 앱 설정에서 ${lms}에 다시 로그인하라고 안내한다.",
            "- 과제는 주차별 학습 활동의 과제(report)만 나온다. 마감은 과제 화면의 기간에서 읽은 값이라 틀릴 수 있으니 중요한 마감은 eClass에서도 확인하라고 덧붙인다. 온라인 강의·출석·퀴즈는 볼 수 없다.",
            "- 공지는 `etl_announcements`로 과목 공지 첫 쪽(최근 20개)을 본다. 본문은 최근 몇 개만 함께 오고(`body_opened`), 나머지는 앞부분만 있다.",
            "- 강의자료는 `etl_files`(첨부가 있는 최근 활동의 파일)로 찾고 `etl_download`로 받는다. 받을 때 `course_id`를 함께 넘긴다. 목록에 없으면 eClass에서 직접 받으라고 안내한다.",
            "- ${lms}에서는 게시판, 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 ${lms}(${school.origin})에서 직접 확인하라고 안내한다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
        ) else if (site == null) listOf(
            "- 지금은 ${school.label}(Canvas, ${school.origin})에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 ${lms} 기준으로 읽는다(도구 이름은 그대로 `etl_*`). Canvas API 경로는 서울대 eTL과 같다.",
            "- 앱은 ${lms} 로그인 세션으로 읽는다. 로그인이 만료됐다는 오류면 앱 설정에서 ${lms}에 다시 로그인하라고 안내한다.",
            "- ${lms}에서는 LearningX 게시판, 수강편람 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 ${lms}(${school.origin})에서 직접 확인하라고 안내한다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
        ) else listOf(
            "- 지금은 ${site.label}(Moodle)에 연결돼 있다. 이 지침과 도구 설명의 \"eTL\"은 모두 ${lms} 기준으로 읽는다(도구 이름은 그대로 `etl_*`).",
            "- 공지는 `etl_announcements`로 과목의 공지 게시판 첫 쪽(제목·날짜·작성자)을 본다. 본문은 `body_opened=true`인 글만 함께 오고, 그 밖의 글은 필요할 때만 `announcement_id`로 한 글씩 연다(열면 그 글 조회수가 1 오른다). 목록 전체의 본문을 한꺼번에 열지 않는다.",
            "- 공지를 읽으려면 앱의 로그인 세션이 필요하다(약 3시간 뒤 끝난다). 세션이 끝났다는 오류면 앱에서 ${lms}에 다시 로그인하라고 안내한다(홈의 새 공지 → \"다시 로그인\", 또는 설정).",
            "- ${lms}에서는 공지 밖의 게시판, 동영상 시청 기한, 강의계획서, 학식을 볼 수 없다. 물으면 볼 수 없다고 말하고 ${lms}(${site.base})에서 직접 확인하라고 안내한다.",
            "- 과목 ID와 이번 학기 여부는 `etl_courses`, 성적은 `etl_grades`를 쓴다. `etl_grades`의 과목마다 `gradebook`에 성적부 항목(시험·출석 등 과제 밖 점수 포함)이 있다.",
            "- 강의자료는 `etl_files`로 찾고 `etl_download`로 받는다. 받을 때 `course_id`를 함께 넘긴다.",
            "- 시간표(`etl_timetable`)에는 사용자가 앱 시간표에 직접 넣은 수업만 나온다(수강편람 연동 없음).",
            "- 과제 제출 파일은 이름·크기만 보이고 받을 수 없다.",
        )
        val title = out.indexOfFirst { it.startsWith("# ") }
        out.addAll(title + 2, intro + "")
        return out.joinToString("\n")
            .replace("서울대 eTL(Canvas)", school.label).replace("서울대 eTL은", "${lms}는").replace("(서울대 강의)", "(이 학교 강의)").replace("서울대 eTL", lms).replace("# eTL 비서", "# $lms 비서")
    }
}

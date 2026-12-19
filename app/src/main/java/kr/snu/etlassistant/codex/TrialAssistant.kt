package kr.snu.etlassistant.codex

import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.notify.AnnouncementItem
import kr.snu.etlassistant.notify.ScheduleDrafts
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * 체험용 비서(2026-12-02, Play 심사용). 가상 eTL에서 "ChatGPT 없이 체험하기"를 고르면 Codex를 띄우지 않고 이것이 답한다
 * ([CodexSession]이 진짜 턴과 같은 이벤트 경로로 화면에 흘려보낸다). OpenAI로는 아무것도 보내지 않는다.
 *
 * 질문을 정해 둔 네 시나리오에 맞추고([match]), 시나리오마다 정해 둔 순서로 **앱의 진짜 도구**를 부른 뒤([answer]) 그 결과로 답을 채운다.
 * 미리 써 둔 것은 문장뿐이고 날짜·제목·개수·저장 위치는 도구 결과에서 온다(가상 자료는 오늘 기준으로 날짜가 바뀐다).
 * 쓰기 도구는 실제 쓰기 권한 정책을 그대로 거친다(막히면 그 오류를 답에 적는다).
 * 안드로이드 API 없이 시험한다(TrialAssistantTest). iOS로 옮길 때도 이 파일의 순서·문장을 그대로 쓴다.
 */
object TrialAssistant {

    /** 체험 답변의 말풍선 라벨이자 [kr.snu.etlassistant.chat.Message.model] 값(답변 신고 메일의 "AI 모델" 칸에 그대로 나온다). */
    const val MODEL = "체험용 예시 답변"

    enum class Scenario(val question: String) {
        DEADLINES("이번 주 마감 알려줘"),
        MATERIAL("회로이론 강의자료 받아서 요약해줘"),
        EXAM_NOTICE("시험 공지 보고 내 일정에 넣어줘"),
        MOCK_EXAM("회로이론 모의고사 PDF 만들어줘"),
    }

    /** 새 대화·첫 실행 완료 화면의 예시 질문(체험 중에는 이것만). */
    val QUESTIONS: List<String> = Scenario.entries.map { it.question }

    /** 도구 하나를 부르고 결과 JSON을 돌려준다. 도구가 오류를 내면 [ToolError]. */
    fun interface Tools {
        fun call(name: String, args: JSONObject): JSONObject
    }

    class ToolError(message: String) : Exception(message)

    /** 체험 턴의 도구 호출이 이 대화의 것임을 알리는 스레드 자리([kr.snu.etlassistant.mcp.ToolOrigin], UUID가 아니라 Codex 스레드 삭제 대상이 아니다). */
    fun threadFor(chatId: String): String = "trial-$chatId"

    /** 질문을 시나리오에 맞춘다. 맞는 게 없으면(첨부만 보낸 경우 포함) null. */
    fun match(text: String): Scenario? {
        val t = text.lowercase().replace(Regex("\\s+"), "")
        fun any(vararg w: String) = w.any { it in t }
        return when {
            t.isEmpty() -> null
            any("모의고사") || (any("pdf") && any("시험", "문제")) -> Scenario.MOCK_EXAM
            any("공지") && any("시험", "일정", "등록", "넣어") -> Scenario.EXAM_NOTICE
            any("자료", "파일", "pdf") && any("요약", "받아", "정리", "다운", "알려") -> Scenario.MATERIAL
            any("마감", "과제", "할일") -> Scenario.DEADLINES
            else -> null
        }
    }

    /** 답변 전체(마크다운). [scenario]가 null이면 답할 수 있는 질문 목록. */
    fun answer(scenario: Scenario?, tools: Tools, now: Instant): String = when (scenario) {
        null -> unsupported()
        Scenario.DEADLINES -> deadlines(tools)
        Scenario.MATERIAL -> material(tools)
        Scenario.EXAM_NOTICE -> examNotice(tools, now)
        Scenario.MOCK_EXAM -> mockExam(tools)
    }

    fun unsupported(): String = "체험 모드에서는 아래 질문만 답할 수 있어요.\n\n" +
        QUESTIONS.joinToString("\n") { "- $it" } +
        "\n\nChatGPT로 로그인하면(설정 → ChatGPT 계정) 무엇이든 물어볼 수 있어요."

    /** 글자가 흐르듯 보이도록 나눈 조각. 이모지 같은 서로게이트 쌍은 반으로 자르지 않는다. */
    fun chunks(text: String, size: Int = 6): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            var end = minOf(text.length, i + size)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end++
            out += text.substring(i, end)
            i = end
        }
        return out
    }

    // ---- a. 이번 주 마감 ---------------------------------------------------------

    private fun deadlines(tools: Tools): String {
        val r = try { tools.call("etl_assignments", JSONObject().put("range", "this_week")) } catch (e: ToolError) {
            return "이번 주 과제를 조회하지 못했어요: ${e.message}"
        }
        val rows = r.optJSONArray("assignments").objects()
        val week = "${day(r.optString("start"))}~${day(r.optString("end"))}"
        if (rows.isEmpty()) return "이번 주($week)에 마감인 과제가 없어요."
        val open = rows.filter { !it.optBoolean("submitted") && !it.optBoolean("missing") }
        return buildString {
            append("이번 주($week) 마감인 과제는 ${rows.size}개예요. ")
            append(if (open.isEmpty()) "아직 안 낸 과제는 없어요." else "아직 안 낸 과제는 ${open.size}개예요.")
            append("\n\n")
            for (a in rows) {
                val state = when {
                    a.optBoolean("submitted") -> "제출함" + (a.opt("score").takeIf { it is Number }?.let { " · ${it}점" } ?: "")
                    a.optBoolean("missing") -> "마감 지남 · 안 냈어요"
                    else -> "아직 안 냄 · ${a.optString("remaining")}"
                }
                append("- **${a.optString("course")}** ${a.optString("name")}: ${when_(a.optString("due"))} · $state\n")
            }
            open.firstOrNull()?.let { append("\n가장 급한 건 ${it.optString("course")} ‘${it.optString("name")}’이에요(${it.optString("remaining")}).") }
        }.trimEnd()
    }

    // ---- b. 회로이론 강의자료 받아서 요약 --------------------------------------------------

    private fun material(tools: Tools): String = try {
        val course = tools.call("etl_courses", JSONObject()).optJSONArray("courses").objects()
            .firstOrNull { it.optString("name").contains("회로이론") } ?: throw ToolError("회로이론 과목을 찾지 못했어요")
        val cid = course.optLong("course_id")
        val file = tools.call("etl_files", JSONObject().put("course_id", cid)).optJSONArray("files").objects()
            .firstOrNull { !it.has("skip") && (it.optString("name").endsWith(".pdf", true) || it.optString("content_type").contains("pdf")) }
            ?: throw ToolError("강의자료 PDF를 찾지 못했어요")
        val got = tools.call("etl_download", JSONObject().put("file_id_or_url", file.optLong("id").toString()).put("course_id", cid)
            .apply { file.optJSONObject("download_args")?.let { a -> a.keys().forEach { put(it, a.opt(it)) } } })
        val read = tools.call("etl_read_file", JSONObject().put("path", got.optString("workspace_path")))
        val pages = read.optInt("pages", 0).takeIf { it > 0 }?.let { "${it}쪽" }
        val where = got.str("saved_to")?.let { "폰의 ${it}에 저장했고" } ?: "작업 폴더에 받았고"
        "${course.optString("name")}의 강의자료 ‘${got.optString("name", file.optString("name"))}’" +
            (pages?.let { "($it)" } ?: "") + "를 받았어요. $where 파일 카드를 눌러 열 수 있어요.\n\n" + MATERIAL_SUMMARY
    } catch (e: ToolError) {
        "회로이론 강의자료를 받지 못했어요: ${e.message}"
    }

    /** 가상 강의자료 `fake-rc-lecture.pdf`(FakeEtl 5101)의 내용에 맞춰 미리 쓴 요약. */
    private const val MATERIAL_SUMMARY = "**요약: RC 회로**\n\n" +
        "- **시간 상수** \$\\tau = RC\$: 커패시터가 충전·방전되는 빠르기를 정해요. 저항이나 커패시턴스가 크면 느려져요.\n" +
        "- **충전 전압**: 처음 비어 있던 커패시터의 전압은 \$V(t) = V_0\\left(1 - e^{-t/\\tau}\\right)\$로 올라가요.\n" +
        "- 그래서 \$t = \\tau\$이면 최종 전압의 약 63%, \$5\\tau\$가 지나면 거의 다(99% 이상) 차요.\n\n" +
        "시험 대비 문제가 필요하면 \"회로이론 모의고사 PDF 만들어줘\"라고 해 보세요."

    // ---- c. 시험 공지 → 내 일정 -----------------------------------------------------------

    private val ID_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(EtlLogic.KST)

    private fun examNotice(tools: Tools, now: Instant): String {
        val anns = try { tools.call("etl_announcements", JSONObject().put("days", 14)).optJSONArray("announcements").objects() } catch (e: ToolError) {
            return "공지를 조회하지 못했어요: ${e.message}"
        }
        val ann = anns.firstOrNull { Queries.announcementCategory(it.str("title"), it.str("text")) == Queries.AnnCategory.EXAM }
            ?: return "최근 2주 공지 중에 시험 공지가 없어요."
        val url = ann.str("url")
        val annId = url?.let { Regex("/discussion_topics/(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        val courseId = url?.let { Regex("/courses/(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        val text = ann.optString("text")
        // 날짜·제목·과목은 앱의 "내 일정에 등록" 초안과 같은 규칙으로 공지에서 뽑는다(날짜가 정확히 하나일 때만).
        val draft = ScheduleDrafts.fromAnnouncement(AnnouncementItem(annId, courseId, ann.optString("course"), ann.optString("title"), now, url, text))
        val start = draft?.start ?: return "‘${ann.optString("title")}’ 공지에서 시험 날짜를 하나로 정하지 못해 내 일정에 넣지 않았어요."
        val title = draft.title.removeSuffix(" 안내").removeSuffix(" 공지").ifBlank { "시험" }
        val heading = "${ann.optString("course")} ‘${ann.optString("title")}’ 공지"
        return try {
            // 같은 시험을 두 번 넣지 않는다.
            val existing = tools.call("my_deadlines", JSONObject().put("range", "all")).optJSONArray("items").objects()
                .firstOrNull { it.optString("kind") == "exam" && it.optString("title") == title && it.optString("start_kst") == EtlLogic.fmtKst(start) }
            if (existing != null) return "${heading}의 시험은 이미 내 일정에 있어요.\n\n" + examLines(existing)
            val args = JSONObject().put("kind", "exam").put("title", title).put("start", ID_FORMAT.format(start))
                .put("course", draft.course).put("memo", draft.memo)
            draft.end?.let { args.put("end", ID_FORMAT.format(it)) }
            Regex("\\d+동\\s*\\d+호").find(text)?.let { args.put("location", it.value) }
            SUPPLIES.filter { it in text }.joinToString(", ").takeIf { it.isNotEmpty() }?.let { args.put("supplies", it) }
            if (annId > 0) args.put("source_announcement_id", annId)
            val added = tools.call("my_deadline_add", args)
            "${heading}를 보고 내 일정에 시험을 넣었어요.\n\n" + examLines(added) + "\n\n왼쪽 메뉴 → 내 일정에서 고치거나 지울 수 있어요."
        } catch (e: ToolError) {
            "${heading}를 보고 시험을 내 일정에 넣으려 했지만 하지 못했어요: ${e.message}"
        }
    }

    /** 시험 공지 본문에서 찾는 준비물(있는 것만). */
    private val SUPPLIES = listOf("계산기", "신분증", "학생증", "필기구")

    private fun examLines(d: JSONObject): String = buildList {
        add("- **시험**: " + listOfNotNull(d.str("course"), d.str("title")).joinToString(" "))
        val start = d.str("start_kst") ?: d.str("due_kst")
        add("- **시각**: ${when_(start.orEmpty())}" + (d.str("end_kst")?.let { "~${it.substringAfter(' ')}" } ?: ""))
        d.str("location")?.let { add("- **장소**: $it") }
        d.str("supplies")?.let { add("- **준비물**: $it") }
        d.optJSONArray("reminders_kst")?.let { a -> (0 until a.length()).map { when_(a.optString(it)) } }
            ?.takeIf { it.isNotEmpty() }?.let { add("- **알림**: ${it.joinToString(", ")}") }
    }.joinToString("\n")

    // ---- d. 회로이론 모의고사 PDF ------------------------------------------------------------

    private fun mockExam(tools: Tools): String = try {
        val pdf = tools.call("make_pdf", JSONObject().put("title", MOCK_TITLE).put("content_markdown", MOCK_MARKDOWN))
        val pages = pdf.optInt("pages", 0).takeIf { it > 0 }?.let { "(${it}쪽)" } ?: ""
        val where = pdf.str("saved_to")?.let { "폰의 ${it}에 저장했고" } ?: "채팅에 붙였고"
        "회로이론 모의고사를 PDF로 만들었어요$pages. $where 파일 카드를 눌러 열 수 있어요.\n\n" +
            "- 문제 4개: 시간 상수, 충전 전압, 99%까지 걸리는 시간, 저항을 바꿨을 때\n" +
            "- 풀이는 문제 뒤에 모았어요.\n\n" +
            "체험용 예시라 가상 강의자료(RC 회로)를 바탕으로 미리 준비해 둔 문제예요."
    } catch (e: ToolError) {
        "모의고사 PDF를 만들지 못했어요: ${e.message}"
    }

    const val MOCK_TITLE = "회로이론 모의고사 (체험용 예시)"

    /** 미리 쓴 회로이론 모의고사(가상 강의자료의 RC 회로 범위). make_pdf가 기기 안에서 수식까지 그린다. */
    val MOCK_MARKDOWN: String = """
        > 체험용 예시 문제예요. 가상 강의자료(RC 회로)를 바탕으로 미리 준비해 두었어요.

        ## 문제

        1. 저항이 2 kΩ, 커패시터가 50 μF인 RC 회로의 시간 상수 ${'$'}\tau${'$'}를 구하세요.
        2. 처음에 비어 있던 커패시터를 ${'$'}V_0 = 10\,\text{V}${'$'}로 충전해요. ${'$'}t = \tau${'$'}일 때 커패시터 전압은 약 몇 V인가요?
        3. 커패시터 전압이 ${'$'}V_0${'$'}의 99%를 넘으려면 시간 상수의 약 몇 배가 지나야 하나요?
        4. 저항 ${'$'}R${'$'}만 두 배로 늘리면 충전 곡선은 어떻게 달라지나요? 한 문장으로 설명하세요.

        ## 풀이

        1. ${'$'}\tau = RC = (2 \times 10^{3})(50 \times 10^{-6}) = 0.1\,\text{s}${'$'}
        2. ${'$'}V(\tau) = V_0\left(1 - e^{-1}\right) \approx 10 \times 0.632 = 6.32\,\text{V}${'$'}
        3. ${'$'}1 - e^{-t/\tau} \ge 0.99${'$'}에서 ${'$'}t \ge \tau \ln 100 \approx 4.6\,\tau${'$'}예요. 보통 ${'$'}5\tau${'$'}로 기억해요.
        4. ${'$'}\tau${'$'}가 두 배가 되어 같은 전압까지 차는 데 두 배 오래 걸려요. 곡선 모양은 같고 시간 축만 늘어나요.

        ## 공식 정리

        ${'$'}${'$'}V(t) = V_0\left(1 - e^{-t/RC}\right)${'$'}${'$'}
    """.trimIndent()

    // ---- 작은 도우미 -------------------------------------------------------------------

    /** [EtlLogic.fmtKst]의 "12-03(목) 23:59" → "12/3(목) 23:59". 모양이 다르면 그대로. */
    private fun when_(fmt: String): String {
        val m = Regex("^(\\d{2})-(\\d{2})(\\(.\\))(.*)$").find(fmt) ?: return fmt
        return "${m.groupValues[1].toInt()}/${m.groupValues[2].toInt()}${m.groupValues[3]}${m.groupValues[4]}"
    }

    /** "12-01(월) 00:00" → "12/1(월)". */
    private fun day(fmt: String): String = when_(fmt).substringBefore(' ')

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}

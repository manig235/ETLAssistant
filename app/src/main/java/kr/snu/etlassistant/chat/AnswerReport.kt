package kr.snu.etlassistant.chat

import kr.snu.etlassistant.phase0.LogRedact
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 비서 답변 신고(2026-12-01, Google Play AI 생성 콘텐츠 정책). 답변 말풍선의 신고 아이콘 → 앱 안 시트에서 사유·메모를 고르면
 * 이 객체가 메일 제목·본문을 만든다. 시트는 이 결과를 그대로 미리 보여 주고, "보내기"는 같은 내용을 이용자의 메일 앱에 채운다
 * ([DevContact.EMAIL]로, 앱이 직접 보내지 않음). 메일 앱이 없으면 같은 글을 클립보드에 복사한다.
 *
 * 넣는 것: 사유, 메모, 그 답변 앞부분([ANSWER_LIMIT]자), 앱 버전·배포 경로, 답한 모델 이름(알 때만), 신고 시각(KST),
 * 체크했을 때만 바로 앞 질문([QUESTION_LIMIT]자, 첨부는 개수만). 넣지 않는 것: eTL 토큰, 다른 대화, 파일 경로, 첨부 내용, 계정 이메일.
 * 답변·질문·메모는 [redact]로 토큰 모양과 앱 내부 경로를 가린다.
 *
 * android.* 없이 시험한다.
 */
object AnswerReport {
    const val ANSWER_LIMIT = 1500
    const val QUESTION_LIMIT = 500
    const val MEMO_LIMIT = 500

    enum class Reason(val label: String) {
        HARMFUL("불쾌하거나 해로움"),
        DANGEROUS("위험한 안내"),
        PRIVACY("개인정보가 보임"),
        WRONG("사실과 다름"),
        OTHER("기타"),
    }

    /** 신고할 답변. 아이콘을 누른 순간의 사본이라 시트를 연 뒤 대화가 바뀌어도 그대로다. */
    data class Target(
        val chatId: String,
        val messageId: Long,
        val answer: String,
        /** 바로 앞 사용자 질문(없으면 null). 체크해야 보낸다. */
        val question: String?,
        /** 그 질문에 붙은 첨부 수(내용·이름은 보내지 않고 개수만 적는다). */
        val questionAttachments: Int = 0,
        /** 이 답을 만든 모델 ID(앱이 알 때만). */
        val model: String? = null,
    )

    data class Input(
        val target: Target,
        /** 고른 사유. 시트는 고르기 전에도 미리보기를 그리지만 보내기는 막는다. */
        val reason: Reason?,
        val memo: String = "",
        val includeQuestion: Boolean = false,
        val appVersion: String,
        val play: Boolean,
        val at: Instant,
        /** 본문에서 통째로 가릴 값(지금 eTL 토큰·API 키). 8자 미만은 무시한다. */
        val secrets: Collection<String> = emptyList(),
    )

    private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(KST)

    /** Canvas 액세스 토큰 모양(`숫자~영문숫자 여러 개`). */
    private val CANVAS_TOKEN = Regex("\\b\\d{1,10}~[A-Za-z0-9]{20,}")

    /** 앱 전용 저장공간·폰 저장소의 절대 경로(파일 이름만 남긴다). */
    private val DEVICE_PATH = Regex("(?:file://)?/(?:data/(?:user(?:_de)?/\\d+|data)|storage/emulated/\\d+|sdcard)/[^\\s)\\]>\"'`]*")

    /** 신고 메일 한 통. 시트의 미리보기와 메일 앱에 채우는 내용이 이것 하나에서 나온다. */
    fun build(input: Input): DevContact.Mail {
        val t = input.target
        val secrets = input.secrets
        val answer = redact(t.answer.trim(), secrets)
        val memo = redact(input.memo.trim().take(MEMO_LIMIT), secrets)
        val body = buildString {
            append("영민이 비서 답변 신고\n\n")
            append("사유: ").append(input.reason?.label ?: "(고르지 않음)").append('\n')
            append("메모: ").append(memo.ifEmpty { "(없음)" }).append("\n\n")
            append("앱 버전: ").append(input.appVersion).append(" (").append(DevContact.distLabel(input.play)).append(")\n")
            append("AI 모델: ").append(t.model?.takeIf { it.isNotBlank() } ?: "자동 선택(이름 모름)").append('\n')
            append("신고 시각: ").append(TIME.format(input.at)).append(" (KST)\n\n")
            val clipped = answer.length > ANSWER_LIMIT
            append(if (clipped) "[답변 앞부분 ${ANSWER_LIMIT}자 / 전체 ${answer.length}자]\n" else "[답변]\n")
            append(clip(answer, ANSWER_LIMIT)).append("\n\n")
            val question = t.question?.trim()?.takeIf { it.isNotEmpty() }
            if (input.includeQuestion && (question != null || t.questionAttachments > 0)) {
                append("[내 질문]\n")
                if (question != null) append(clip(redact(question, secrets), QUESTION_LIMIT)).append('\n')
                if (t.questionAttachments > 0) append("(첨부 ${t.questionAttachments}개는 보내지 않았어요)\n")
                append('\n')
            }
            append("---\n")
            append(kr.snu.etlassistant.etl.School.current.lms("앱의 \"답변 신고\"에서 만든 메일이에요. eTL 토큰, 다른 대화, 첨부 파일, 계정 정보는 넣지 않았어요.\n"))
        }
        val subject = "[영민이] AI 답변 신고" + (input.reason?.let { ": ${it.label}" } ?: "")
        return DevContact.Mail(DevContact.EMAIL, subject, body)
    }

    /**
     * [messages]의 [index]번째 비서 답변을 신고 대상으로 만든다. 질문은 그 앞의 가장 가까운 사용자 말이다.
     * 비서 답변이 아니거나 비어 있으면 null.
     */
    fun target(chatId: String, messages: List<Message>, index: Int): Target? {
        val m = messages.getOrNull(index) ?: return null
        if (m.role != Role.ASSISTANT || m.text.isBlank()) return null
        val user = (index - 1 downTo 0).asSequence().map { messages[it] }.firstOrNull { it.role == Role.USER }
        return Target(
            chatId = chatId,
            messageId = m.id,
            answer = m.text,
            question = user?.text?.takeIf { it.isNotBlank() },
            questionAttachments = user?.attachments?.size ?: 0,
            model = m.model,
        )
    }

    /** 알고 있는 비밀값, Canvas 토큰 모양, [LogRedact]가 잡는 값(Bearer·JWT·sk- 키·URL 쿼리), 앱 내부 경로를 가린다. */
    fun redact(text: String, secrets: Collection<String> = emptyList()): String {
        var s = text
        for (secret in secrets.filter { it.length >= 8 }.sortedByDescending { it.length }) s = s.replace(secret, "***")
        s = CANVAS_TOKEN.replace(s, "***")
        s = LogRedact.redact(s)
        s = DEVICE_PATH.replace(s) { m ->
            val name = m.value.trimEnd('/').substringAfterLast('/')
            if (name.isEmpty()) "(폰 안 경로)" else "…/$name"
        }
        return s
    }

    /** [limit]자까지 자르고 뒤에 "…"를 붙인다. 이모지 같은 서로게이트 쌍은 반으로 자르지 않는다. */
    fun clip(text: String, limit: Int): String {
        if (text.length <= limit) return text
        var end = limit
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end).trimEnd() + "…"
    }
}

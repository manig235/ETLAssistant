package kr.snu.etlassistant.debug

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kr.snu.etlassistant.chat.Attachment
import kr.snu.etlassistant.chat.AttachmentActions
import kr.snu.etlassistant.chat.ChatTopBar
import kr.snu.etlassistant.chat.InputBar
import kr.snu.etlassistant.chat.Message
import kr.snu.etlassistant.chat.MessageRow
import kr.snu.etlassistant.chat.ModelChip
import kr.snu.etlassistant.chat.Role
import kr.snu.etlassistant.chat.SendMode
import kr.snu.etlassistant.files.GeneratedFilesLogic

/**
 * 디버그 빌드 전용: 채팅 화면을 지어낸 대화로만 그린다(홍보 스크린샷용). 실제 채팅 화면의 부품(상단 바, 모델 칩, 말풍선, 파일 카드,
 * "참고 자료" 접힘, 입력창)을 ChatScreen과 같은 배치로 쓰고, Codex·네트워크·대화 저장소(CodexSession)는 쓰지 않는다. 버튼은 아무것도 하지 않는다.
 *
 *   adb shell am start -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.ChatPreviewActivity \
 *     [--es variant materials|exam|deadlines] [--es theme light|dark] [--ei scroll <아래에서 센 줄 위치>]
 *
 * 파일 카드는 작업 폴더 파일이 있어야 "열 수 있는" 모양으로 그려지므로, 경로는 늘 있는 이 앱의 APK를 가리킨다(읽기만, 열지 않음).
 */
class ChatPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        when (intent.getStringExtra("theme")) {
            "light" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_YES
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scroll = intent.getIntExtra("scroll", 0)
        val messages = when (intent.getStringExtra("variant")) {
            "exam" -> exam()
            "deadlines" -> deadlines()
            else -> materials()
        }
        val none = AttachmentActions(onOpen = {}, onShare = {})
        setContent {
            DesignSystemTheme {
                val c = DesignSystemTheme.colors
                // ChatScreen(chat/ChatScreen.kt)과 같은 배치. 배너·막대·활동 줄은 끝난 대화라 없다.
                Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding()) {
                    ChatTopBar(onMenu = {}, onNewChat = {}, onSettings = {})
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModelChip(label = "자동", onClick = {})
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val maxBubble = maxWidth * 0.86f
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = rememberLazyListState(scroll),
                            reverseLayout = true,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(messages.asReversed(), key = { it.id }) { m ->
                                MessageRow(
                                    role = m.role, text = m.text, maxBubbleWidth = maxBubble, onCopy = {}, onLink = {},
                                    attachments = m.attachments, attachmentActions = none,
                                    onReport = if (m.role == Role.ASSISTANT) ({}) else null,
                                )
                            }
                        }
                    }
                    InputBar(TextFieldValue(""), {}, SendMode.DISABLED, onSend = {}, onAttach = {}, attachEnabled = true)
                }
            }
        }
    }

    private var nextId = 1L
    private fun msg(role: Role, text: String = "", files: List<Attachment> = emptyList()) =
        Message(nextId++, role, text, status = "done", attachments = files)

    private val apk by lazy { applicationInfo.sourceDir }

    /** 폰 Download/etl에 받은 파일(또는 [generated]면 비서가 만든 파일 폴더). */
    private fun pdf(name: String, size: Long, generated: Boolean = false, reference: Boolean = false) = Attachment(
        name, "application/pdf", size, path = apk,
        shownPath = if (reference) null else if (generated) "Download/etl/${GeneratedFilesLogic.SUBDIR}/$name" else "Download/etl/$name",
        referenceOnly = reference,
    )

    private fun materials() = listOf(
        msg(Role.USER, "회로이론 이번 주 강의자료 받아서 핵심만 정리해줘"),
        msg(Role.FILES, files = listOf(pdf("12주차_2차회로_과도응답.pdf", 2_516_582))),
        msg(Role.ASSISTANT, """
            회로이론 12주차 강의자료(38쪽)를 폰의 Download/etl에 저장했어요. 핵심만 정리하면 이래요.

            - **특성방정식**: 직렬 RLC는 ${'$'}s^2 + 2\alpha s + \omega_0^2 = 0${'$'}, ${'$'}\alpha = R/2L${'$'}, ${'$'}\omega_0 = 1/\sqrt{LC}${'$'}예요.
            - **감쇠 세 가지**: ${'$'}\alpha > \omega_0${'$'}면 과감쇠, ${'$'}\alpha = \omega_0${'$'}면 임계감쇠, ${'$'}\alpha < \omega_0${'$'}면 부족감쇠(진동하며 줄어듦)예요.
            - **초기조건**: ${'$'}v_C(0^+)${'$'}와 ${'$'}dv_C/dt(0^+)${'$'}로 상수 두 개를 정해요.
            - **최종값**: 인덕터는 단락, 커패시터는 개방으로 보고 구해요.

            예제 3이 과제 4와 같은 유형이에요.
        """.trimIndent()),
    )

    private fun exam() = listOf(
        msg(Role.USER, "회로이론 기말고사 대비 모의고사 PDF 만들어줘"),
        msg(Role.FILES, files = listOf(
            pdf("11주차_1차회로_RC_RL.pdf", 1_887_436, reference = true),
            pdf("12주차_2차회로_과도응답.pdf", 2_516_582, reference = true),
            pdf("회로이론_기말_모의고사.pdf", 421_888, generated = true),
        )),
        msg(Role.NOTICE, "📄 PDF를 만들었어요: 회로이론_기말_모의고사.pdf"),
        msg(Role.ASSISTANT, """
            회로이론 기말고사 대비 모의고사를 PDF로 만들었어요(7쪽). 폰의 Download/etl/${GeneratedFilesLogic.SUBDIR}에 저장했어요.

            - **범위**: 강의계획서 기준 9~14주차예요. 1차 회로(RC·RL) 과도응답, 2차 회로, 페이저와 정현파 정상상태까지 넣었어요.
            - **구성**: 문제 10개 · 풀이 포함(계산 7개, 개념 3개)
            - **출처**: 이 과목 기출은 아니에요. 3·7·9번은 MIT OCW 6.002 공개 자료(CC BY-NC-SA)의 문제를 숫자와 조건을 바꿔 변형했고, 나머지는 강의자료 예제를 바탕으로 새로 만들었어요. 문제별 출처는 PDF 끝에 적어 뒀어요.
        """.trimIndent()),
    )

    private fun deadlines() = listOf(
        msg(Role.USER, "이번 주 마감 뭐 있어?"),
        msg(Role.ASSISTANT, """
            이번 주(12/7~12/13) 마감인 과제는 4개예요. 아직 안 낸 과제는 3개예요.

            - **자료구조** HW5 해시 테이블: 12/8(화) 23:59 · 아직 안 냄
            - **회로이론** 과제 4: 12/10(목) 23:59 · 아직 안 냄
            - **글쓰기** 기말 보고서 초안: 12/11(금) 18:00 · 아직 안 냄
            - **회로이론** 퀴즈 3: 12/7(월) 12:00 · 제출함 · 9.5점

            가장 급한 건 자료구조 ‘HW5 해시 테이블’이에요(내일 밤 마감).
        """.trimIndent()),
    )
}

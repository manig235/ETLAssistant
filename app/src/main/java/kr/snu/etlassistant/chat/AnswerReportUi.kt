package kr.snu.etlassistant.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.actions.chip.WantedChip
import com.wanted.android.wanted.design.input.input.control.CheckBoxState
import com.wanted.android.wanted.design.input.input.control.CheckBoxStyle
import com.wanted.android.wanted.design.input.input.control.WantedCheckBox
import com.wanted.android.wanted.design.input.textinput.textarea.WantedTextArea
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import com.wanted.android.wanted.design.util.ButtonSize
import com.wanted.android.wanted.design.util.ButtonType
import com.wanted.android.wanted.design.util.ButtonVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kr.snu.etlassistant.phase0.BuildConfig
import kr.snu.etlassistant.phase0.Dist
import java.time.Instant

/**
 * 답변 신고 시트(2026-12-01). 사유 칩·메모·"내 질문도 함께 보내기"(기본 끔)를 고르면 아래 미리보기가 바로 바뀌고,
 * "메일로 보내기"는 미리보기와 같은 내용을 이용자의 메일 앱에 채운다([openMail]). 메일 앱이 없으면 같은 글을 클립보드에 복사하고
 * [onSent]의 `opened=false`로 알린다(부르는 쪽이 [ReportFallbackDialog]를 띄운다). 어느 쪽이든 말풍선에 "신고했어요"를 남긴다.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AnswerReportSheet(target: AnswerReport.Target, onDismiss: () -> Unit, onSent: (opened: Boolean) -> Unit) {
    val context = LocalContext.current
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    var reason by rememberSaveable { mutableStateOf<AnswerReport.Reason?>(null) }
    var memo by rememberSaveable { mutableStateOf("") }
    var includeQuestion by rememberSaveable { mutableStateOf(false) }
    // 미리보기와 보내는 내용의 시각이 같도록 시트를 연 순간으로 고정한다.
    val openedAt by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    // 본문에서 가릴 지금 토큰·API 키(Keystore 복호화라 화면 스레드 밖에서 읽는다). 읽기 전에는 보내기를 막는다.
    val secrets by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { reportSecrets(context) } }
    val mail = remember(target, reason, memo, includeQuestion, secrets, openedAt) {
        AnswerReport.build(AnswerReport.Input(
            target = target, reason = reason, memo = memo, includeQuestion = includeQuestion,
            appVersion = BuildConfig.VERSION_NAME, play = Dist.PLAY, at = Instant.ofEpochMilli(openedAt),
            secrets = secrets.orEmpty(),
        ))
    }
    val hasQuestion = !target.question.isNullOrBlank() || target.questionAttachments > 0
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.backgroundNeutralPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Text("답변 신고", style = t.headline2Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            Text(
                "불쾌하거나 문제가 있는 답변을 개발자에게 알려 주세요. 아래 내용을 메일 앱에 채워 드리고, 메일 앱에서 보내기를 누르면 전달돼요. 답변은 그대로 남아요.",
                style = t.caption1Regular, color = c.foregroundNeutralSecondary,
            )
            Spacer(Modifier.height(16.dp))
            Text("무엇이 문제인가요?", style = t.body2Medium, color = c.foregroundNeutralPrimary)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in AnswerReport.Reason.entries) {
                    // 하나만 고르는 칩이라 접근성에 선택 상태를 알린다(라디오 버튼처럼).
                    WantedChip(text = r.label, isActive = reason == r, onClick = { reason = r },
                        modifier = Modifier.semantics {
                            role = Role.RadioButton
                            selected = reason == r
                            stateDescription = if (reason == r) "선택됨" else "선택 안 됨"
                        })
                }
            }
            Spacer(Modifier.height(12.dp))
            WantedTextArea(
                text = memo,
                placeholder = "자세한 내용 (선택)",
                maxWordCount = AnswerReport.MEMO_LIMIT,
                background = c.backgroundNeutralPrimary,
                onValueChange = { memo = it.take(AnswerReport.MEMO_LIMIT) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasQuestion) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = includeQuestion, role = Role.Checkbox) { includeQuestion = it }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WantedCheckBox(
                        onCheckedChange = { includeQuestion = it },
                        style = CheckBoxStyle.CheckBox,
                        checkState = if (includeQuestion) CheckBoxState.Checked else CheckBoxState.Unchecked,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("내 질문도 함께 보내기", style = t.body2Regular, color = c.foregroundNeutralPrimary)
                        Text("질문에 이름·학번 같은 개인정보가 있으면 체크하지 마세요. 첨부 파일은 보내지 않아요.",
                            style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("보낼 내용", style = t.body2Medium, color = c.foregroundNeutralPrimary)
            Spacer(Modifier.height(4.dp))
            Text("받는 사람: ${mail.to}", style = t.caption1Regular, color = c.foregroundNeutralSecondary)
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surfaceNeutralSecondary)
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                SelectionContainer {
                    Text("제목: ${mail.subject}\n\n${mail.body}", style = t.caption1Regular, color = c.foregroundNeutralPrimary)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                kr.snu.etlassistant.etl.School.current.lms("eTL 토큰, 다른 대화, 첨부 파일, 계정 정보는 넣지 않아요. 메일 앱에서 보내기 전에 고치거나 지울 수 있어요."),
                style = t.caption1Regular, color = c.foregroundNeutralTertiary,
            )
            Spacer(Modifier.height(12.dp))
            if (reason == null) {
                Text("문제 종류를 고르면 보낼 수 있어요.", style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                WantedTextButton(text = "취소", onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                WantedButton(
                    text = "메일로 보내기", type = ButtonType.PRIMARY, size = ButtonSize.MEDIUM, variant = ButtonVariant.SOLID,
                    enabled = reason != null && secrets != null,
                    onClick = {
                        val opened = openMail(context, mail)
                        if (!opened) copyText(context, mail.asText())
                        onSent(opened)
                    },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 메일 앱이 없어 신고 글을 복사했을 때: 주소를 보여 주고 오픈채팅으로도 보낼 수 있게 한다. */
@Composable
fun ReportFallbackDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("메일 앱을 찾지 못했어요", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                Text("신고 내용을 복사했어요. 다른 메일 서비스에서 아래 주소로 붙여 넣어 보내 주세요. 오픈채팅에 붙여 넣어도 돼요.",
                    style = t.body2Regular, color = c.foregroundNeutralSecondary)
                Spacer(Modifier.height(10.dp))
                SelectionContainer { Text(DevContact.EMAIL, style = t.body1Medium, color = c.foregroundNeutralPrimary) }
            }
        },
        confirmButton = {
            WantedTextButton(text = "오픈채팅 열기", onClick = {
                onDismiss()
                openOpenChat(context)
            })
        },
        dismissButton = { WantedTextButton(text = "닫기", onClick = onDismiss) },
    )
}

/**
 * [mail]을 이용자의 메일 앱에 채운다(`ACTION_SENDTO` + `mailto:`, 보내기는 이용자가 누른다). 메일 앱이 없으면 false.
 * 받는 사람은 `mailto:` 주소에만 넣고(EXTRA_EMAIL까지 넣으면 두 번 들어가는 앱이 있음), 제목·본문은 주소의 쿼리와
 * EXTRA_SUBJECT/EXTRA_TEXT 둘 다에 같은 값을 넣는다(앱마다 읽는 쪽이 달라서).
 */
fun openMail(context: Context, mail: DevContact.Mail): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(mail.mailtoUri()))
        .putExtra(Intent.EXTRA_SUBJECT, mail.subject)
        .putExtra(Intent.EXTRA_TEXT, mail.body)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** 건의사항·오류 제보 오픈채팅을 연다. 열 앱이 없으면 주소를 토스트로 보여 준다. */
fun openOpenChat(context: Context) {
    val opened = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DevContact.OPEN_CHAT_URL))
            .apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }.isSuccess
    if (!opened) Toast.makeText(context, "링크를 열 앱이 없어요: ${DevContact.OPEN_CHAT_URL}", Toast.LENGTH_LONG).show()
}

private fun copyText(context: Context, text: String) {
    runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("영민이 신고", text))
    }
}

/** 신고 본문에서 통째로 가릴 값: 지금 eTL 토큰과 API 키(있을 때만). */
private fun reportSecrets(context: Context): List<String> = listOfNotNull(
    runCatching { kr.snu.etlassistant.etl.TokenStore(context).load() }.getOrNull(),
    runCatching { kr.snu.etlassistant.etl.ApiKeyStore(context).load() }.getOrNull(),
)

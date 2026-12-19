package kr.snu.etlassistant.notify

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.theme.DesignSystemTheme

/**
 * 기존 사용자에게 공지 알림 AI 요약을 한 번 묻는가(2026-12-07): 아직 고르지 않았고(키 없음), 공지 알림이 켜져 있고,
 * ChatGPT로 로그인해 있고, 가상 eTL이 아닐 때. 새 사용자는 첫 실행 안내의 알림 단계에서 골랐다.
 */
fun aiSummaryPromptPending(context: Context): Boolean = runCatching {
    val s = NotifySettingsStore(context).load()
    s.aiNoticeSummary == null && s.announcementAlerts && NoticeAiSummary.available(context, s.copy(aiNoticeSummary = true))
}.getOrDefault(false)

/** 채팅(홈)을 열 때 한 번 묻는 창: 켜기 / 안 쓸래요. 바깥을 눌러 닫아도 "안 쓸래요"(한 번만 묻는다, 설정 → 알림에서 언제든 켬). */
@Composable
fun AiSummaryPrompt() {
    val context = LocalContext.current.applicationContext
    var handled by rememberSaveable { mutableStateOf(false) }
    val show = remember { aiSummaryPromptPending(context) }
    if (!show || handled) return
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    fun choose(on: Boolean) {
        val store = NotifySettingsStore(context)
        store.save(store.load().copy(aiNoticeSummary = on))
        handled = true
    }
    AlertDialog(
        onDismissRequest = { choose(false) },
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("공지 알림을 AI로 요약할까요?", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                Text(NoticeAiSummary.DESC, style = t.body2Regular, color = c.foregroundNeutralSecondary)
                Spacer(Modifier.height(8.dp))
                Text("설정 → 알림에서 언제든 바꿀 수 있어요.", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
            }
        },
        confirmButton = { WantedTextButton(text = "켜기", onClick = { choose(true) }) },
        dismissButton = { WantedTextButton(text = "안 쓸래요", onClick = { choose(false) }) },
    )
}

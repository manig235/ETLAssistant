package kr.snu.etlassistant.notify

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.wanted.android.wanted.design.actions.chip.WantedChip
import com.wanted.android.wanted.design.theme.DesignSystemTheme

/** 방식 칩 셋 + 고른 방식 설명. [settings]면 설정 칩 이름(끔/일반 알림/알람 소리), 아니면 묻는 창 이름. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LastHourChoices(selected: LastHourMode, settings: Boolean = false, onSelect: (LastHourMode) -> Unit) {
    val modes = if (settings) listOf(LastHourMode.OFF, LastHourMode.NORMAL, LastHourMode.ALARM) else LastHourMode.values().toList()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in modes) WantedChip(text = if (settings) m.label else m.choice, isActive = selected == m, onClick = { onSelect(m) })
    }
    Spacer(Modifier.height(6.dp))
    Text(selected.desc, style = DesignSystemTheme.typography.caption1Regular, color = DesignSystemTheme.colors.foregroundNeutralSecondary)
}

/** 기존 사용자에게 한 번 묻는가: 아직 고르지 않았고(키 없음), 마감 알림이 켜져 있고, 바깥을 눌러 닫은 게 2번 미만. */
fun lastHourPromptPending(context: Context): Boolean = runCatching {
    val store = NotifySettingsStore(context)
    val s = store.load()
    s.lastHour == null && s.deadlineAlerts && store.lastHourAsks() < 2
}.getOrDefault(false)

/** 채팅(홈)을 열 때 한 번 묻는 창(2026-12-08). 바깥을 눌러 닫으면 다음에 한 번 더 묻고, 두 번 닫으면 일반 알림 그대로. */
@Composable
fun LastHourPrompt() {
    val context = LocalContext.current.applicationContext
    var handled by rememberSaveable { mutableStateOf(false) }
    val show = remember { lastHourPromptPending(context) }
    if (!show || handled) return
    var selected by rememberSaveable { mutableStateOf(LastHourMode.NORMAL) }
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val store = NotifySettingsStore(context)
    AlertDialog(
        onDismissRequest = { store.markLastHourAsked(); handled = true },
        containerColor = c.backgroundNeutralPrimary,
        title = { Text(LastHourReminder.QUESTION, style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                LastHourChoices(selected) { selected = it }
                Spacer(Modifier.height(8.dp))
                Text("설정 → 알림에서 언제든 바꿀 수 있어요.", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
            }
        },
        confirmButton = {
            WantedTextButton(text = "저장", onClick = {
                store.save(store.load().copy(lastHour = selected))
                handled = true
            })
        },
    )
}

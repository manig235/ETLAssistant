package kr.snu.etlassistant.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import com.wanted.android.wanted.design.util.ButtonSize
import com.wanted.android.wanted.design.util.ButtonType
import com.wanted.android.wanted.design.util.ButtonVariant

/** "이번 학기 시험 일정 정리하기" 카드(홈·첫 실행 안내 완료). [onDismiss]가 있으면 닫기(그 학기에는 다시 안 보임). */
@Composable
fun SemesterSetupCard(snu: Boolean, onStart: () -> Unit, onDismiss: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceBrandSubtle).padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.EventNote, contentDescription = null, tint = c.foregroundBrandPrimary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(SemesterSetup.TITLE, style = t.body1Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.weight(1f))
            if (onDismiss != null) IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "닫기", tint = c.foregroundNeutralSecondary, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.padding(end = 12.dp)) {
            Text(if (snu) "비서가 과목 공지와 강의계획서를 한 번 쭉 읽고 시험·발표·중요 마감을 찾아 목록으로 보여 줘요. 고른 것만 내 일정에 넣어요."
                else "비서가 과목 공지를 한 번 쭉 읽고 시험·발표·중요 마감을 찾아 목록으로 보여 줘요. 고른 것만 내 일정에 넣어요.",
                style = t.body2Regular, color = c.foregroundNeutralSecondary)
            Spacer(Modifier.height(10.dp))
            WantedButton(text = "정리 시작", modifier = Modifier.fillMaxWidth(), type = ButtonType.PRIMARY, size = ButtonSize.MEDIUM,
                variant = ButtonVariant.SOLID, onClick = onStart)
            Spacer(Modifier.height(6.dp))
            Text(if (snu) SemesterSetup.PRIVACY else SemesterSetup.PRIVACY_NOTICES_ONLY, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        }
    }
}

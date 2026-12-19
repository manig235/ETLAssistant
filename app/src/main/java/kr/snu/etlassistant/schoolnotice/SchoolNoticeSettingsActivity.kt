package kr.snu.etlassistant.schoolnotice

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.input.input.control.CheckBoxState
import com.wanted.android.wanted.design.input.input.control.CheckBoxStyle
import com.wanted.android.wanted.design.input.input.control.WantedCheckBox
import com.wanted.android.wanted.design.input.textinput.textfield.WantedTextField
import com.wanted.android.wanted.design.theme.DesignSystemTheme

/**
 * 설정 → 학교 공지(2026-12-08). 볼 게시판 고르기(기본 없음 = 요청 없음)와 키워드. 바꾸면 바로 저장한다.
 * 새로 고른 게시판은 다음 확인 때 지금 글을 기준으로 잡고, 그 뒤 새 글부터 알린다.
 */
class SchoolNoticeSettingsActivity : AppCompatActivity() {
    private val store by lazy { SchoolNoticeStore(this) }
    private var chosen by mutableStateOf<Set<String>>(emptySet())
    private var keywords by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        chosen = store.boards().map { it.id }.toSet()
        keywords = store.keywords()
        setContent { Screen() }
    }

    private fun toggle(b: NoticeBoard) {
        chosen = if (b.id in chosen) chosen - b.id else chosen + b.id
        store.saveBoards(SchoolNoticeBoards.ALL.filter { it.id in chosen })
    }

    @Composable
    private fun Screen() {
        DesignSystemTheme {
            val c = DesignSystemTheme.colors
            val t = DesignSystemTheme.typography
            Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로", tint = c.foregroundNeutralPrimary) }
                    Text("학교 공지", style = t.title2Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.padding(start = 4.dp))
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    Text("고른 게시판에 새 글이 올라오면 알려 드려요. 게시판마다 3시간에 한 번 목록 첫 쪽만 확인해요. " +
                        "처음 고른 게시판은 지금 있는 글은 건너뛰고 그 뒤 새 글부터 알려 드려요.",
                        style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                    for (group in SchoolNoticeBoards.ALL.map { it.group }.distinct()) {
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary).padding(16.dp)) {
                            Text(group, style = t.body1Medium, color = c.foregroundNeutralPrimary)
                            if (group == SchoolNoticeBoards.DEPT) {
                                Text("지금은 같은 방식으로 읽을 수 있는 공대 학과만 있어요.", style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                            }
                            for (b in SchoolNoticeBoards.ALL.filter { it.group == group }) {
                                BoardLine(b.name, b.host, b.id in chosen) { toggle(b) }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    WantedTextField(
                        text = keywords,
                        placeholder = "예: 장학, 교환학생, 수강신청",
                        title = "키워드(선택)",
                        background = c.backgroundNeutralPrimary,
                        onValueChange = { keywords = it.take(300); store.saveKeywords(keywords) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("쉼표로 나눠 적으면 제목에 그 말이 든 글만 알려 드려요. 비워 두면 새 글을 모두 알려 드려요.",
                        style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                    Spacer(Modifier.height(16.dp))
                    Text("게시판 주소로 목록만 받아요. 로그인 정보·개인 정보는 보내지 않아요. 알림을 누르면 원문이 브라우저로 열려요.",
                        style = t.caption1Regular, color = c.foregroundNeutralTertiary)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun BoardLine(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = t.body1Medium, color = c.foregroundNeutralPrimary)
            Text(desc, style = t.caption1Regular, color = c.foregroundNeutralSecondary)
        }
        Spacer(Modifier.width(12.dp))
        WantedCheckBox(
            onCheckedChange = onChange,
            style = CheckBoxStyle.Switch,
            checkState = if (checked) CheckBoxState.Checked else CheckBoxState.Unchecked,
        )
    }
}

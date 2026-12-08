package kr.snu.etlassistant.sync

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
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
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import com.wanted.android.wanted.design.util.ButtonSize
import com.wanted.android.wanted.design.util.ButtonType
import com.wanted.android.wanted.design.util.ButtonVariant
import kr.snu.etlassistant.etl.DemoMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 설정 → 기기 간 연동(2026-12-08). 연동 파일을 새로 만들거나 다른 기기에서 만든 파일을 고르고, 지금 맞추기·연동 끊기.
 * 화면 문구에는 "파일"·"구글 드라이브"만 쓰고 형식 이름은 쓰지 않는다.
 */
class DeviceSyncActivity : AppCompatActivity() {
    private var status by mutableStateOf(DeviceSync.Status(false, null, 0L, null))
    private var busy by mutableStateOf(false)

    private val create = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(::link) }
    private val open = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::link) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Screen() }
    }

    override fun onStart() {
        super.onStart()
        status = DeviceSync.status(this)
    }

    private fun background(work: () -> String?, done: (String?) -> Unit) {
        busy = true
        Thread({
            val r = runCatching(work).getOrElse { "연동하지 못했어요." }
            runOnUiThread { busy = false; status = DeviceSync.status(this); done(r) }
        }, "device-sync-ui").start()
    }

    private fun link(uri: Uri) = background({ DeviceSync.link(this, uri) }) { err ->
        Toast.makeText(this, err ?: "연동했어요", Toast.LENGTH_LONG).show()
    }

    @Composable
    private fun Screen() {
        DesignSystemTheme {
            val c = DesignSystemTheme.colors
            val t = DesignSystemTheme.typography
            val s = status
            Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로", tint = c.foregroundNeutralPrimary) }
                    Text("기기 간 연동", style = t.title2Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.padding(start = 4.dp))
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    Caption("폰과 태블릿처럼 여러 기기에서 영민이를 쓸 때, 내 일정·시간표 같은 정보를 파일 하나에 두고 서로 맞춰요. 구글 드라이브에 두면 어느 기기에서든 열 수 있어요.")
                    Spacer(Modifier.height(16.dp))
                    when {
                        DemoMode.active -> Card { Text(DeviceSync.DEMO_BLOCKED, style = t.body1Medium, color = c.foregroundNeutralPrimary) }
                        !s.linked -> Card {
                            Button("새 연동 파일 만들기", primary = true) { create.launch(SyncEngine.FILE_NAME) }
                            Caption("처음 연동하는 기기에서 눌러요. 저장 위치로 구글 드라이브를 고르면 다른 기기에서도 열 수 있어요.")
                            Spacer(Modifier.height(12.dp))
                            Button("다른 기기에서 만든 파일 고르기") { open.launch(arrayOf("*/*")) }
                            Caption("다른 기기에서 만든 ${SyncEngine.FILE_NAME}을 골라요. 이 기기의 설정은 파일 쪽으로 맞춰지고, 이 기기에만 있던 일정은 합쳐져요.")
                        }
                        else -> Card {
                            Text(s.name ?: SyncEngine.FILE_NAME, style = t.body1Medium, color = c.foregroundNeutralPrimary)
                            Spacer(Modifier.height(4.dp))
                            if (s.error != null) Text(s.error, style = t.caption1Regular, color = c.foregroundCautionaryPrimary)
                            else Caption(if (s.lastOk > 0) "마지막으로 맞춘 시각: ${TIME.format(Instant.ofEpochMilli(s.lastOk))}" else "아직 맞추지 않았어요")
                            Spacer(Modifier.height(12.dp))
                            Button("지금 맞추기", primary = true) {
                                background({ DeviceSync.syncNow(this@DeviceSyncActivity) }) { err -> Toast.makeText(this@DeviceSyncActivity, err ?: "맞췄어요", Toast.LENGTH_SHORT).show() }
                            }
                            Spacer(Modifier.height(8.dp))
                            Button("연동 끊기") { background({ DeviceSync.unlink(this@DeviceSyncActivity); null }) {} }
                            Caption("연동을 끊어도 파일과 이 기기의 정보는 그대로 남아요.")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card {
                        Text("맞추는 정보", style = t.body1Medium, color = c.foregroundNeutralPrimary)
                        Caption(SYNCED)
                        Spacer(Modifier.height(8.dp))
                        Text("맞추지 않는 정보", style = t.body1Medium, color = c.foregroundNeutralPrimary)
                        Caption(NOT_SYNCED)
                    }
                    Spacer(Modifier.height(12.dp))
                    Caption("바로 반영되지는 않아요. 앱이나 채팅 화면을 열 때, 15분마다 도는 확인 때, 고친 뒤 몇 초 안에 맞춰서 다른 기기에는 몇 분 늦게 보일 수 있어요. 두 기기에서 같은 항목을 고치면 나중에 고친 쪽이 남아요.")
                    Spacer(Modifier.height(8.dp))
                    Caption("파일에는 위 정보가 암호화 없이 저장되고, 고른 위치(구글 드라이브 등)가 보관해요. 파일을 다른 사람과 공유하지 마세요.")
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }

    @Composable
    private fun Button(text: String, primary: Boolean = false, onClick: () -> Unit) = WantedButton(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        type = if (primary) ButtonType.PRIMARY else ButtonType.ASSISTIVE,
        size = ButtonSize.LARGE,
        variant = if (primary) ButtonVariant.SOLID else ButtonVariant.OUTLINED,
        enabled = !busy,
        isLoading = busy && primary,
        onClick = onClick,
    )

    @Composable
    private fun Caption(text: String) = Text(text, style = DesignSystemTheme.typography.caption1Regular,
        color = DesignSystemTheme.colors.foregroundNeutralSecondary, modifier = Modifier.padding(top = 4.dp))

    @Composable
    private fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DesignSystemTheme.colors.surfaceNeutralSecondary).padding(16.dp),
        content = content,
    )

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(ZoneId.of("Asia/Seoul"))
        const val SYNCED = "내 마감·시험(반복, 완료·건너뛴 회차, 알림 시각 포함), 시간표에 직접 넣은 수업, 보강·휴강, 숨긴 과제, 과목별 알림(끄기·숨기기·시간표에서 숨기기), " +
            "알림 설정(마감 알림 시점·1시간 전 다시 알림 방식·브리핑·방해 금지·수업·아침 수업 알람 확인·제출·새 자료·시험 알림·공지 요약), 학교 공지 게시판·키워드, 학식 알림 식당·시각, 화면 모드, 반말, 채팅 화면 제목, 공개 기출 자료 찾기"
        const val NOT_SYNCED = "학교 로그인 정보, ChatGPT 로그인, 대화, 받은 파일, 성적 통계·학번, 알림 기록, 기기 권한(알림·정확한 알림·배터리), 캘린더 연동, 받은 파일 정리 기간, 앱 아이콘, 비서 쓰기 권한, AI 모델 선택. " +
            "로그인은 기기마다 다시 해야 해요."
    }
}

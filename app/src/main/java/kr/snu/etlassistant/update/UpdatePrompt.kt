package kr.snu.etlassistant.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.navigations.progressindicator.WantedLinearProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme

/**
 * 채팅 화면을 열었을 때 새 버전이 있으면 띄우는 팝업(2026-11-22 사용자 요청: "업데이트 팝업이 앞에 뜨면 좋겠어").
 *
 * 마지막 확인 결과([UpdateStore.latest])로 바로 띄우고, 뒤에서 확인이 끝나면([UpdateChecker.checkedTick]) 다시 본다.
 * "나중에"·바깥 누름은 그 버전을 하루 미룬다([UpdateLogic.shouldPrompt]). 업데이트 알림을 꺼 두면 띄우지 않는다.
 * "업데이트"는 앱 안에서 받아 설치한다([UpdateInstaller]): 받는 동안 진행률을 보이고, 다 받으면 OS 설치 창으로 넘어간다.
 * 실패하면 이유와 함께 다시 시도하거나 예전처럼 브라우저로 받을 수 있다.
 */
/** 이번에 업데이트 팝업이 뜰 차례인가(다른 자동 창이 겹치지 않게 미룬다). */
fun updatePromptPending(context: android.content.Context): Boolean = runCatching {
    if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return false
    val store = UpdateStore(context)
    val latest = store.latest
    store.enabled && latest?.downloadUrl != null && UpdateLogic.shouldPrompt(
        latest, UpdateChecker.currentVersion(context), store.promptSnoozedTag, store.promptSnoozedAtMs, System.currentTimeMillis(),
    )
}.getOrDefault(false)

/** 예전 방식(브라우저로 APK 직접 링크 열기). 앱 안 설치가 실패했을 때 남겨 둔 길. */
fun openUpdateInBrowser(context: Context, downloadUrl: String) {
    if (!UpdateLogic.isAllowedDownloadUrl(downloadUrl)) return
    val opened = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) Toast.makeText(context, "링크를 열 앱이 없어요: $downloadUrl", Toast.LENGTH_LONG).show()
}

/** 진행 상태를 한 줄로(받는 중·확인 중·실패 이유). 이 태그와 상관없는 상태면 null. */
fun installStatusText(st: InstallState, tag: String?): String? = when {
    st is InstallState.Downloading && st.tag == tag -> UpdateLogic.progressText(st.done, st.total)
    st is InstallState.Verifying && st.tag == tag -> "받은 파일을 확인하는 중…"
    st is InstallState.Installing && st.tag == tag -> "설치 창이 뜨면 '업데이트'를 눌러 주세요"
    st is InstallState.AwaitingConfirm && st.tag == tag -> "설치 확인이 필요해요. '설치하기'를 누르면 설치 창이 떠요"
    st is InstallState.Failed && (st.tag == null || st.tag == tag) -> st.message
    else -> null
}

/**
 * [forceOpen]: 업데이트 알림을 눌러 연 설정 화면에서 쓴다. 미룸·알림 설정과 상관없이 새 버전이 있으면 띄우고(진행률·권한 안내·
 * 다시 시도·브라우저로 받기를 바로 보이게), 닫으면 [onClose]만 부른다.
 */
@Composable
fun UpdatePrompt(forceOpen: Boolean = false, onClose: () -> Unit = {}) {
    if (!kr.snu.etlassistant.phase0.Dist.SELF_UPDATE) return
    val context = LocalContext.current
    val tick = UpdateChecker.checkedTick.value
    var snoozeTick by remember { mutableStateOf(0) }
    val store = remember { UpdateStore(context) }
    val st = UpdateInstaller.state.value
    val info = remember(tick, snoozeTick) {
        val latest = store.latest
        val show = if (forceOpen) UpdateLogic.isNewer(latest?.tag, UpdateChecker.currentVersion(context))
        else store.enabled && UpdateLogic.shouldPrompt(
            latest, UpdateChecker.currentVersion(context), store.promptSnoozedTag, store.promptSnoozedAtMs, System.currentTimeMillis(),
        )
        if (show) latest else null
    } ?: return
    val downloadUrl = info.downloadUrl ?: return

    fun snooze() {
        if (forceOpen) {
            onClose()
            return
        }
        store.snoozePrompt(info.tag)
        snoozeTick++
    }

    // 설치를 OS에 넘긴 동안은 OS 창이 앞에 뜨므로 잠시 숨긴다(미루지는 않는다: 설치가 실패하거나 취소되면 이유와 다시 시도가 다시 보인다).
    if (st is InstallState.Installing && st.tag == info.tag) return

    val busy = when (st) {
        is InstallState.Downloading -> st.tag == info.tag
        is InstallState.Verifying -> st.tag == info.tag
        else -> false
    }
    val failed = st is InstallState.Failed && (st.tag == null || st.tag == info.tag)
    val awaiting = st is InstallState.AwaitingConfirm && st.tag == info.tag
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val body = UpdateLogic.promptBody(info, UpdateLogic.promptSummary(info.notes))
    val status = installStatusText(st, info.tag)
    AlertDialog(
        // 받는 중에 바깥을 누르면 창만 닫고 뒤에서 계속 받는다.
        onDismissRequest = { snooze() },
        containerColor = c.backgroundNeutralPrimary,
        title = { Text(UpdateLogic.notificationTitle(info), style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                if (body.isNotBlank() && !busy) Text(body, style = t.body2Regular, color = c.foregroundNeutralSecondary)
                if (status != null) {
                    if (body.isNotBlank() && !busy) Spacer(Modifier.height(12.dp))
                    Text(status, style = t.body2Medium, color = if (failed) c.foregroundNegativePrimary else c.foregroundNeutralPrimary)
                    val d = st as? InstallState.Downloading
                    if (d != null && d.total != null && d.total > 0) {
                        Spacer(Modifier.height(8.dp))
                        WantedLinearProgressIndicator(
                            currentProgress = (d.done.toFloat() / d.total).coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                busy -> WantedTextButton(text = "뒤에서 받기", onClick = { snooze() })
                else -> WantedTextButton(text = when {
                    awaiting -> "설치하기"
                    failed -> "다시 시도"
                    else -> "업데이트"
                }, onClick = {
                    UpdateInstaller.startInteractive(context, info)
                })
            }
        },
        dismissButton = {
            when {
                busy -> {}
                failed -> WantedTextButton(text = "브라우저로 받기", onClick = {
                    snooze()
                    openUpdateInBrowser(context, downloadUrl)
                })
                else -> WantedTextButton(text = "나중에", onClick = { snooze() })
            }
        },
    )
}

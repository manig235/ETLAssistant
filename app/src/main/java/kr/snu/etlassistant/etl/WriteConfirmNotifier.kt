package kr.snu.etlassistant.etl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.widget.Toast
import kr.snu.etlassistant.codex.CodexSession

/**
 * 채팅 화면이 없을 때 비서의 변경 확인을 알림으로 묻는다(2026-12-08, 사용자 결정). 화면이 다시 붙으면 알림을 거두고 확인 창이 뜬다.
 * 버튼은 이 앱만 받는 수신기로 가고, 그 요청에만 맞는 일회용 비밀값([WriteApprovalGate.Notice.secret])을 싣는다.
 * 방해 금지는 적용하지 않는다: 지금 답하는 대화가 기다리는 요청이라 늦게 보이면 의미가 없다(5분 뒤 거절).
 */
object WriteConfirmNotifier {
    const val CHANNEL = "write_confirm"
    private const val ID = 7301 // 알림마다 태그(요청 ID)가 다르다
    @Volatile private var app: Context? = null
    private val shown = mutableSetOf<String>()

    fun install(context: Context) {
        if (app != null) return
        synchronized(this) {
            if (app != null) return
            app = context.applicationContext
            AiWriteApproval.listeners.add { sync() }
        }
    }

    @Synchronized private fun sync() {
        val c = app ?: return
        val nm = c.getSystemService(NotificationManager::class.java)
        val notices = AiWriteApproval.notices()
        val live = notices.map { it.request.id }.toSet()
        shown.removeAll { id -> (id !in live).also { gone -> if (gone) runCatching { nm.cancel(id, ID) } } }
        // 알림 권한이 없으면 게시하지 않고 확인 창만 기다린다(5분 뒤 거절). 다음 변화 때 다시 본다.
        if (!nm.areNotificationsEnabled()) return
        for (n in notices) if (n.request.id !in shown && runCatching { post(c, nm, n) }.isSuccess) shown += n.request.id
    }

    fun cancel(context: Context, requestId: String) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(requestId, ID) }
    }

    private fun post(c: Context, nm: NotificationManager, n: WriteApprovalGate.Notice) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "비서 변경 확인", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "채팅 화면 밖에서 비서가 일정·캘린더를 바꾸려 할 때 허용할지 물어요"
        })
        val r = n.request
        val open = Intent().setClassName(c, kr.snu.etlassistant.chat.ChatScreenActivity.CLASS_NAME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        CodexSession.chatForThread(r.origin)?.let { open.putExtra(CodexSession.EXTRA_OPEN_CHAT, it) }
        val icon = Icon.createWithResource(c, kr.snu.etlassistant.phase0.R.drawable.ic_stat_etl)
        fun action(approve: Boolean) = Notification.Action.Builder(icon, if (approve) "허용" else "거절",
            PendingIntent.getBroadcast(c, 0, WriteConfirmReceiver.intent(c, r.id, n.secret, approve),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        ).apply { if (approve && Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }.build()
        val public = Notification.Builder(c, CHANNEL)
            .setSmallIcon(kr.snu.etlassistant.phase0.R.drawable.ic_stat_etl)
            .setContentTitle("비서가 변경 확인을 기다려요")
            .build()
        val body = r.details + "\n\n이 변경을 적용할까요? 거절하거나 5분 안에 답하지 않으면 변경하지 않아요."
        val note = Notification.Builder(c, CHANNEL)
            .setSmallIcon(kr.snu.etlassistant.phase0.R.drawable.ic_stat_etl)
            .setContentTitle(r.operation)
            .setContentText(r.details.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(PendingIntent.getActivity(c, r.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .addAction(action(false))
            .addAction(action(true))
            .build()
        nm.notify(r.id, ID, note)
    }
}

/** 변경 확인 알림의 [허용]/[거절]. 내보내지 않는 수신기이고, 게이트가 그 요청의 비밀값을 한 번만 받는다. */
class WriteConfirmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val approve = intent.getBooleanExtra(EXTRA_APPROVE, false)
        val ok = AiWriteApproval.decideFromNotification(id, intent.getStringExtra(EXTRA_SECRET).orEmpty(), approve)
        WriteConfirmNotifier.cancel(context, id)
        val msg = if (!ok) "이미 끝난 확인 요청이에요" else if (approve) "변경을 허용했어요" else "변경을 거절했어요"
        runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val EXTRA_ID = "request_id"
        private const val EXTRA_SECRET = "secret"
        private const val EXTRA_APPROVE = "approve"

        // 데이터 주소로 요청·버튼마다 다른 PendingIntent가 되게 한다(같으면 FLAG_UPDATE_CURRENT가 다른 요청의 비밀값을 덮어쓴다).
        fun intent(context: Context, requestId: String, secret: String, approve: Boolean): Intent =
            Intent(context, WriteConfirmReceiver::class.java)
                .setAction("kr.snu.etlassistant.WRITE_CONFIRM")
                .setData(Uri.fromParts("youngmin-write", requestId, if (approve) "allow" else "deny"))
                .putExtra(EXTRA_ID, requestId)
                .putExtra(EXTRA_SECRET, secret)
                .putExtra(EXTRA_APPROVE, approve)
    }
}

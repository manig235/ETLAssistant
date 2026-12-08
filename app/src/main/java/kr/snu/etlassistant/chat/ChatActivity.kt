package kr.snu.etlassistant.chat

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import kr.snu.etlassistant.notify.LearningXOpenActivity
import kr.snu.etlassistant.codex.CodexSession
import kr.snu.etlassistant.codex.SessionEvent
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.onboarding.OnboardingActivity
import kr.snu.etlassistant.onboarding.OnboardingLogic
import kr.snu.etlassistant.onboarding.OnboardingPrefs
import kr.snu.etlassistant.phase0.R
import java.io.File
import java.util.concurrent.Executors
import kr.snu.etlassistant.update.UpdateChecker
import kr.snu.etlassistant.update.UpdateScheduler
import android.app.NotificationManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import kr.snu.etlassistant.notify.BatteryOpt
import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.NotifySettingsStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 채팅 화면(Montage). Codex 세션은 이 화면이 열려 있을 때만 돌린다([CodexSession]이 화면이 모두 사라지면 일정 시간 뒤 멈춘다).
 * 그리기는 [ChatRoot]가 하고, 이 클래스는 세션 이벤트와 대화 변경을 [ChatViewModel]의 상태로 옮겨 준다.
 */
/**
 * 코드에서는 계속 [ChatActivity]로 부른다. 매니페스트의 `kr.snu.etlassistant.chat.ChatActivity`는 이제 이 화면을 가리키는
 * 기본 아이콘 런처 별칭(activity-alias)이라, 기존 홈 화면 아이콘·고정 바로가기가 그대로 열린다. 아이콘을 바꾸면 그 별칭이 꺼지므로
 * 앱 안의 이동은 실제 클래스([ChatScreenActivity])로 간다(`ChatActivity::class.java`가 실제 클래스를 준다). 문자열로 부를 때는
 * [ChatScreenActivity.CLASS_NAME]을 쓴다.
 */
typealias ChatActivity = ChatScreenActivity

/** 폰에 깔린 기본 앱(PDF 뷰어, 갤러리, 오피스 등)으로 연다. 채팅 파일 카드와 성적 통계 화면이 같이 쓴다. */
internal fun Activity.openWithApp(uri: Uri, mime: String?, noApp: String = "이 파일을 열 수 있는 앱이 없어요") {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, noApp, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, "파일을 열 수 없어요", Toast.LENGTH_SHORT).show()
    }
}

class ChatScreenActivity : AppCompatActivity(), CodexSession.Listener, ChatModel.Listener {

    private val vm: ChatViewModel by viewModels()
    private val main = Handler(Looper.getMainLooper())
    private var flushPosted = false
    private var ready = false

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { updateBanner() }
    /** Moodle 학교의 공지용 다시 로그인(웹 세션이 끝났을 때). 연결되면 홈을 새로 받는다. */
    private val noticeLogin = registerForActivityResult(kr.snu.etlassistant.onboarding.EtlLoginActivity.Contract()) { outcome ->
        if (outcome is kr.snu.etlassistant.onboarding.EtlLoginActivity.Outcome.Connected) { vm.noticeLogin = false; refreshHome() }
    }

    // ---- 첨부 고르기(권한 없이 쓰는 시스템 선택기) ----
    private val pickPhotos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachmentLogic.MAX_PENDING)) { uris ->
        importAll(uris)
    }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        importAll(uris)
    }
    /** 카메라가 찍은 사진을 받을 임시 파일. 가져온 뒤 지운다. */
    private var cameraFile: File? = null
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        cameraFile = null
        if (ok && f != null && f.length() > 0) importAll(listOf(providerUri(f)), cleanup = f) else f?.delete()
    }
    private val importer = Executors.newSingleThreadExecutor()

    // ---- 파일 카드 "드라이브에 저장"(시스템 문서 선택기, files/SaveCopy) ----
    /** 선택기에서 돌아올 때 저장할 첨부. 프로세스가 다시 만들어져도 잃지 않게 상태에 남긴다. */
    private var pendingSave: Attachment? = null
    private val createDocument = registerForActivityResult(kr.snu.etlassistant.files.CreateDocumentContract()) { uri ->
        val a = pendingSave
        pendingSave = null
        if (uri != null && a != null) saveCopy(a, uri)
    }
    private val saver = Executors.newSingleThreadExecutor()

    /** 스트리밍 중에는 변경이 아주 잦으므로 묶어서(약 70ms) 한 번에 다시 그린다. */
    private val flush = Runnable {
        flushPosted = false
        vm.bump()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Phase0)
        super.onCreate(savedInstanceState)
        pendingSave = savedInstanceState?.getString(STATE_PENDING_SAVE)?.let { runCatching { Attachment.fromJson(org.json.JSONObject(it)) }.getOrNull() }
        // 처음 쓰는 사람(안내를 끝내지 않았고 eTL 토큰도 없음)은 첫 실행 안내로 보낸다.
        if (!OnboardingLogic.shouldSkip(OnboardingPrefs(this).completed, EtlService.tokens(this).hasToken())) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        ready = true
        // 수식 글꼴을 처음 읽는 비용을 화면 밖에서 미리 치른다(첫 수식 답에서 화면이 멈칫하지 않게)
        Thread({ runCatching { MathRender.warmUp() } }, "math-warmup").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        // 받은 파일 자동 정리(하루 한 번, 기간을 고른 경우만)
        Thread({ kr.snu.etlassistant.files.DownloadCleanup.runIfDue(applicationContext) }, "download-cleanup").apply { isDaemon = true }.start()
        enableEdgeToEdge()
        val actions = ChatActions(
            onSend = { onSendClicked() },
            onSuggestion = { text -> send(text, clearInput = false) },
            onNewChat = { showChat(); newChat() },
            onSettings = { openSettings() },
            onMyDeadlines = { openMyDeadlines() },
            onTimetable = { startActivity(Intent(this, TimetableActivity::class.java)) },
            onHistory = { startActivity(Intent(this, NotifyHistoryActivity::class.java)) },
            onScoreStats = { startActivity(Intent(this, ScoreStatsActivity::class.java)) },
            onGradePending = { startActivity(Intent(this, ScoreStatsActivity::class.java).putExtra(ScoreStatsActivity.EXTRA_RESOLVE, "first")) },
            onMeal = { startActivity(Intent(this, kr.snu.etlassistant.meal.MealActivity::class.java)) },
            onBanner = { action ->
                when (action) {
                    BannerAction.SETTINGS -> openSettings()
                    BannerAction.RETRY -> CodexSession.restart()
                    BannerAction.NOTIFICATIONS -> fixNotifications()
                    BannerAction.OPEN_CHAT, BannerAction.NONE -> {}
                }
            },
            onDismissBanner = {
                uiPrefs().edit().putLong(KEY_NOTIFY_BANNER_DISMISSED, System.currentTimeMillis()).apply()
                updateBanner()
            },
            onCopy = { text -> copy(text) },
            onLink = { url -> openLink(url) },
            onRefreshModels = { CodexSession.refreshModels() },
            onModelChoice = { choice ->
                vm.choice = choice
                CodexSession.setModelChoice(choice)
            },
            onAttach = { source -> attach(source) },
            onDrawerOpened = { refreshChats() },
            onOpenChat = { id -> showChat(); switchChat(id) },
            onRenameChat = { id, title ->
                CodexSession.renameConversation(id, title)
                refreshChats()
            },
            onDeleteChat = { id -> deleteChat(id) },
            attachments = AttachmentActions(onOpen = { openAttachment(it) }, onShare = { shareAttachment(it) },
                onRedownload = { vm.setInput(AttachmentLogic.redownloadPrompt(it.name, kr.snu.etlassistant.files.GeneratedFilesLogic.isGeneratedPath(it.shownPath))) },
                onSaveCopy = { saveAttachmentCopy(it) }, saveCopyLabel = kr.snu.etlassistant.files.SaveCopy.label(this)),
            onHome = { showHome() },
            home = homeActions(),
            onReported = { target ->
                // 시트를 연 대화가 아직 지금 대화일 때만 표시한다(다른 대화의 메시지 번호와 섞이지 않게).
                if (CodexSession.chatId == target.chatId) CodexSession.model.markReported(target.messageId)
            },
        )
        // 홈(2026-11-30): 새로 열면 홈, 대화를 가리키는 진입(답변 완료 알림·입력창 채우기·공유)이면 채팅. 회전 뒤에는 보던 곳 그대로.
        if (savedInstanceState == null) routeHome(intent, fresh = true)
        else setHome(savedInstanceState.getBoolean(STATE_HOME, vm.home))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // 홈이 보이는 동안 30초마다 시각을 올리고 저장소를 다시 읽는다(뒤의 확인 작업이 바꾼 값, "내 일정"과 같은 주기).
                // Moodle 학교는 이 화면이 보이는 동안(대화를 보고 있어도) 20분마다 공지만 새로 받는다. onStop에서 함께 멈춘다.
                while (true) {
                    delay(30_000)
                    if (vm.home) loadHome()
                    maybeRefreshNotices(HomeLogic.NOTICE_POLL_MS)
                }
            }
        }
        setContent { ChatRoot(vm, actions) }
        applyOpenChat(intent)
        applyPrefill(intent)
        applySemesterSetup(intent)
        shareKey = intent?.getStringExtra(EXTRA_SHARE_KEY)?.also { intent.removeExtra(EXTRA_SHARE_KEY) }
        // 새 버전 확인: 하루 한 번 워커 예약 + 마지막 확인 후 6시간이 지났으면 지금 뒤에서 한 번.
        UpdateScheduler.apply(this)
        UpdateChecker.maybeCheckOnStart(this)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("askedNotif", false).not()
        ) {
            getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean("askedNotif", true).apply()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (ready) routeHome(intent, fresh = false)
        if (ready) applyOpenChat(intent)
        if (ready) applyPrefill(intent)
        if (ready) applySemesterSetup(intent)
        intent.getStringExtra(EXTRA_SHARE_KEY)?.let { key ->
            intent.removeExtra(EXTRA_SHARE_KEY)
            shareKey = key
            if (ready && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) applyShare()
        }
    }

    /** 공유로 받은 내용(이미 작업 폴더로 복사된 첨부와 글)을 새 대화의 입력창에 채운다. 보내지는 않는다. */
    private var shareKey: String? = null

    private fun applyShare() {
        val s = ShareInbox.take(shareKey.also { shareKey = null }) ?: return
        newChat()
        s.failures.distinct().forEach { toast(it) }
        val room = (AttachmentLogic.MAX_PENDING - vm.pending.size - vm.importing).coerceAtLeast(0)
        vm.pending += s.attachments.take(room)
        if (s.dropped > 0 || s.attachments.size > room) toast("한 번에 ${AttachmentLogic.MAX_PENDING}개까지 첨부할 수 있어요")
        s.text?.let { vm.setInput(it) }
        vm.scrollToBottom()
    }

    // ---- 대화 옮기기(답하는 중에도 된다) ------------------------------------------------

    /** 다른 대화로 옮긴다. 지금 대화의 입력창 글과 첨부는 그 대화에 남겨 두고, 옮겨 간 대화의 것을 꺼낸다. */
    private fun switchChat(id: String) {
        val from = CodexSession.chatId
        if (id != from) {
            vm.stashDraft(from)
            if (CodexSession.openConversation(id)) vm.restoreDraft(CodexSession.chatId) else vm.restoreDraft(from)
        }
        if (vm.finishBar?.chatId == CodexSession.chatId) vm.finishBar = null
        refreshChats()
        vm.scrollToBottom()
        showWriteApproval()
    }

    private fun newChat() {
        val from = CodexSession.chatId
        vm.stashDraft(from)
        CodexSession.newConversation()
        vm.restoreDraft(CodexSession.chatId)
        refreshChats()
        showWriteApproval()
    }

    private fun deleteChat(id: String) {
        val wasCurrent = id == CodexSession.chatId
        CodexSession.deleteConversation(id)
        if (wasCurrent) vm.restoreDraft(CodexSession.chatId) // 지운 대화의 입력창 글은 버리고 새 대화의 것으로
        vm.dropDraft(id)
        if (vm.finishBar?.chatId == id) vm.finishBar = null
        refreshChats()
        showWriteApproval()
    }

    /** 답변 완료 알림을 눌러 들어왔다: 그 대화를 연다. */
    private fun applyOpenChat(i: Intent?) {
        val id = i?.getStringExtra(CodexSession.EXTRA_OPEN_CHAT) ?: return
        i.removeExtra(CodexSession.EXTRA_OPEN_CHAT)
        if (ChatStore.isSafeId(id)) switchChat(id)
    }

    /**
     * 입력창에 글을 채워 둔다(자동으로 보내지는 않는다): 첫 실행 안내의 추천 질문, 알림의 "자료 받아줘"·"통계 저장" 등.
     * [EXTRA_NEW_CHAT]이면(일정 등록을 비서에게 맡기기, [DraftIntents.askAssistant]) 새 대화를 열고 거기에 채운다.
     * 보던 대화의 입력창 글·첨부는 그 대화에 남고, 답하는 중이면 그 답변도 그대로 이어진다.
     */
    private fun applyPrefill(i: Intent?) {
        val text = i?.getStringExtra(EXTRA_PREFILL) ?: return
        i.removeExtra(EXTRA_PREFILL)
        val fresh = i.getBooleanExtra(EXTRA_NEW_CHAT, false)
        i.removeExtra(EXTRA_NEW_CHAT)
        if (fresh) {
            showChat()
            newChat()
            vm.scrollToBottom()
        }
        vm.setInput(text)
    }

    override fun onStart() {
        super.onStart()
        if (!ready) return
        CodexSession.model.listener = this
        vm.syncFromSession()
        vm.bump()
        vm.scrollToBottom()
        // 홈만 보는 동안에는 비서를 켜지 않는다(켜 두면 모델 목록을 주기적으로 받는다, 2026-12-01). 대화를 열 때 [showChat]이 켠다.
        // 화면은 그대로 붙인다(다른 대화의 답변·쓰기 확인·완료 막대, 자동 정지 판정).
        CodexSession.attach(this, chatScreen = true)
        if (!vm.home) CodexSession.ensureStarted()
        updateBanner()
        if (shareKey != null) applyShare()
        loadPendingNotices()
        CodexSession.homeShown = vm.home
        if (vm.home) {
            refreshChats()
            // 다시 들어왔을 때 Moodle 학교 공지: 홈은 받아 둔 값을 읽은 뒤 판정한다(전체 새로 받기가 돌면 그쪽이 받는다).
            loadHome(refreshIfStale = true, noticeGapMs = HomeLogic.NOTICE_RESUME_MS)
        } else {
            maybeRefreshNotices(HomeLogic.NOTICE_RESUME_MS)
        }
        // 학식 메뉴를 앱이 앞에 있을 때 미리 받아 둔다(켜져 있고 오래됐을 때만 실제로 받는다).
        runCatching { kr.snu.etlassistant.meal.MealScheduler.refreshSoon(this) }
        kr.snu.etlassistant.sync.DeviceSync.syncSoon(this) // 기기 간 연동(파일을 골라 두었을 때만)
    }

    /**
     * 등록 안 한 공지(받아 둔 것만, 네트워크 없음). 시트는 자동으로 열지 않고 상단 칩 "등록할 공지 N개"를 누를 때만 연다(2026-11-30 사용자 결정).
     */
    private fun loadPendingNotices() {
        Thread {
            val list = runCatching { kr.snu.etlassistant.notify.PendingNoticeStore(this).targets(this) }.getOrDefault(emptyList())
            val grades = runCatching {
                val filter = kr.snu.etlassistant.notify.CourseFilterStore(this).load()
                kr.snu.etlassistant.notify.GradeFileStore(this).pending().count { !filter.hidden(it.source.courseId) }
            }.getOrDefault(0)
            runOnUiThread {
                vm.pendingNotices = list
                vm.gradePending = grades
                if (list.isEmpty()) vm.pendingSheet = false
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        // 알림 설정이나 권한 창에서 돌아오면 바로 다시 판정한다(켜면 배너가 사라진다).
        if (ready) {
            updateBanner()
            approvalHost = kr.snu.etlassistant.etl.AiWriteApproval.attachHost()
            kr.snu.etlassistant.etl.AiWriteApproval.listeners.add(approvalChanged)
            showWriteApproval()
        }
    }

    private var approvalHost: String? = null
    private var approvalDialog: androidx.appcompat.app.AlertDialog? = null
    private var approvalRequestId: String? = null
    private val approvalChanged: () -> Unit = { main.post { showWriteApproval() } }

    /**
     * 모델의 '승인했다'는 글은 쓰지 않고, 현재 화면에서 누른 버튼만 한 번의 변경을 승인한다.
     * 확인 창은 그 요청을 낸 대화를 보고 있을 때만 띄운다. 다른 대화의 요청만 있으면 위쪽 배너로 알리고(누르면 그 대화로),
     * 대화를 옮겨도 요청은 취소되지 않는다(취소는 그 답변이 끝날 때, 5분). 화면을 떠나면 창만 닫히고 요청은 알림으로 넘어간다(2026-12-08).
     */
    private fun showWriteApproval() {
        val host = approvalHost
        if (host == null) {
            vm.approvalElsewhere = null
            vm.approvalChats = emptySet()
            return
        }
        if (isFinishing || isDestroyed) return
        val pending = kr.snu.etlassistant.etl.AiWriteApproval.pending()
        // 홈에서는 보고 있는 대화가 없다: 대화를 아는 요청은 홈 배너·"진행 중인 대화"로 알리고, 누르면 그 대화에서 확인 창이 뜬다.
        val ui = TurnLogic.approvalUi(pending.map { it.id to CodexSession.chatForThread(it.origin) }, if (vm.home) "" else CodexSession.chatId)
        vm.approvalElsewhere = (ui as? TurnLogic.ApprovalUi.Elsewhere)?.chatId
        vm.approvalChats = pending.mapNotNull { CodexSession.chatForThread(it.origin) }.toSet()
        val request = (ui as? TurnLogic.ApprovalUi.Dialog)?.let { d -> pending.firstOrNull { it.id == d.requestId } }
        if (request?.id == approvalRequestId) return
        approvalDialog?.dismiss() // dismiss는 취소로 치지 않는다(다른 대화로 옮기면 창만 닫히고 요청은 남는다)
        approvalDialog = null
        approvalRequestId = request?.id
        if (request == null) return
        val dialog = if (request.items.isNotEmpty()) batchApprovalDialog(host, request) else androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(request.operation)
            .setMessage(request.details + "\n\n이 변경을 적용할까요? 취소하면 변경하지 않아요.")
            .setNegativeButton("취소") { _, _ -> kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, false) }
            .setPositiveButton("변경 승인") { _, _ ->
                kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, true)
            }
            .setOnCancelListener { kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, false) }
            .create()
        approvalDialog = dialog
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).filterTouchesWhenObscured = true
        if (request.items.isNotEmpty()) dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled = request.items.any { it.checked }
    }

    /**
     * 일괄 추가(학기 일정 정리)의 목록 확인: 줄마다 체크(이미 있음은 처음에 해제), 읽지 못한 줄은 고를 수 없다. 고른 줄만 넣는다.
     */
    private fun batchApprovalDialog(host: String, request: kr.snu.etlassistant.etl.WriteApprovalGate.Request): androidx.appcompat.app.AlertDialog {
        val items = request.items
        val checked = BooleanArray(items.size) { items[it].checked }
        fun label() = "${checked.count { it }}개 넣기"
        return androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(request.operation)
            .setMultiChoiceItems(items.map { it.text }.toTypedArray(), checked) { d, which, _ ->
                val dlg = d as androidx.appcompat.app.AlertDialog
                if (!items[which].selectable) { checked[which] = false; dlg.listView.setItemChecked(which, false) }
                dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.apply { text = label(); isEnabled = checked.any { it } }
            }
            .setNegativeButton("취소") { _, _ -> kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, false) }
            .setPositiveButton(label()) { _, _ ->
                kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, true, checked.indices.filter { checked[it] }.toSet())
            }
            .setOnCancelListener { kr.snu.etlassistant.etl.AiWriteApproval.decide(host, request.id, false) }
            .create()
    }

    override fun onPause() {
        kr.snu.etlassistant.etl.AiWriteApproval.listeners.remove(approvalChanged)
        approvalHost?.let { kr.snu.etlassistant.etl.AiWriteApproval.detachHost(it) }
        approvalHost = null
        approvalDialog?.dismiss()
        approvalDialog = null
        approvalRequestId = null
        vm.approvalElsewhere = null
        vm.approvalChats = emptySet()
        super.onPause()
    }

    override fun onStop() {
        if (ready) {
            main.removeCallbacks(flush)
            flushPosted = false
            CodexSession.detach(this, isChangingConfigurations)
            CodexSession.model.listener = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        // 홈 읽기 스레드를 닫는다(회전마다 새 화면이 생기므로). 줄 서 있던 읽기는 마저 끝난다.
        homeLoader.shutdown()
        super.onDestroy()
    }

    // ---- 홈(2026-11-30) -------------------------------------------------------
    // 홈은 이 화면(액티비티) 안의 한 자리다. 그래서 홈으로 가도 세션·쓰기 확인의 화면 연결(attach/attachHost)이 그대로이고,
    // 답하는 대화·입력창 초안·보낼 첨부·확인 요청이 취소되지 않는다. 매니페스트의 런처 별칭과 exported 채팅 화면도 그대로다.

    /** 들어온 인텐트에 맞춰 홈/채팅을 고른다([HomeLogic.destination]). 엑스트라를 꺼내 쓰기 전에 부른다. */
    private fun routeHome(i: Intent?, fresh: Boolean) {
        val launcher = i?.action == Intent.ACTION_MAIN && i.hasCategory(Intent.CATEGORY_LAUNCHER)
        when (HomeLogic.destination(fresh, launcher, openChat = i?.hasExtra(CodexSession.EXTRA_OPEN_CHAT) == true,
            prefill = i?.hasExtra(EXTRA_PREFILL) == true || i?.hasExtra(EXTRA_SEMESTER_SETUP) == true, share = i?.hasExtra(EXTRA_SHARE_KEY) == true)) {
            HomeLogic.Destination.HOME -> if (fresh) setHome(true) else showHome()
            HomeLogic.Destination.CHAT -> if (fresh) setHome(false) else showChat()
            HomeLogic.Destination.KEEP -> {}
        }
    }

    private fun setHome(home: Boolean) {
        vm.home = home
        CodexSession.homeShown = home
    }

    private fun showHome() {
        setHome(true)
        refreshChats()
        showWriteApproval()
        loadHome(refreshIfStale = true)
    }

    private fun showChat() {
        if (!vm.home) return
        setHome(false)
        CodexSession.ensureStarted() // 홈에서는 켜지 않았다(onStart). 이미 켜져 있으면 아무것도 하지 않는다.
        showWriteApproval()
        vm.scrollToBottom()
    }

    private val homeLoader = Executors.newSingleThreadExecutor()

    /** 폰 안 저장소만 읽는다(화면 밖 스레드). [refreshIfStale]이면 받아 둔 eTL 정보가 3시간보다 오래됐을 때 뒤에서 새로 받는다. */
    private fun loadHome(refreshIfStale: Boolean = false, noticeGapMs: Long? = null) {
        val app = applicationContext
        // 새로 받기가 화면이 닫힌 뒤에 끝나면 스레드가 이미 닫혀 있다(그때는 읽을 화면이 없다).
        if (homeLoader.isShutdown) return
        runCatching { homeLoader.execute {
            val data = runCatching { HomeData.load(app) }.getOrNull() ?: return@execute
            val needsLogin = kr.snu.etlassistant.etl.MoodleNotices.needsLogin(app)
            main.post {
                vm.noticeLogin = needsLogin
                vm.homeData = data
                vm.homeNow = data.now
                if (refreshIfStale && vm.home && HomeLogic.needsRefresh(data.hasToken, data.snapshot?.takenAt, System.currentTimeMillis())) refreshHome()
                else if (noticeGapMs != null) maybeRefreshNotices(noticeGapMs)
            }
        } }
    }

    private fun refreshHome() {
        if (vm.homeLoading) return
        vm.homeLoading = true
        vm.homeError = null
        val app = applicationContext
        Thread({
            val msg = runCatching { HomeData.refresh(app) }.getOrElse { kr.snu.etlassistant.etl.School.current.lms("eTL 정보를 새로 받지 못했어요")+"(${it.javaClass.simpleName})" }
            main.post {
                vm.homeLoading = false
                vm.homeError = msg
                loadHome()
                loadPendingNotices() // 새로 받은 일정 공지(Moodle 학교는 여기서만 받는다)를 "등록할 공지" 칩에 바로 보인다
            }
        }, "home-refresh").start()
    }

    /**
     * Moodle 학교: 마지막으로 공지를 받은 지 [gapMs]가 지났으면 공지만 뒤에서 새로 받는다(판정은 [HomeLogic.noticesDue]).
     * 웹 세션이 끝났으면(다시 로그인 표시) 멈추고, 다시 로그인하면 [noticeLogin]이 표시를 내려 다시 돈다. 백그라운드에서는 하지 않는다.
     */
    private fun maybeRefreshNotices(gapMs: Long) {
        if (vm.homeLoading || vm.noticesLoading) return
        val data = vm.homeData
        val nowMs = System.currentTimeMillis()
        val taken = data?.snapshot?.takenAt
        // 홈에서 아직 받아 둔 값을 읽기 전이면 [loadHome]이 읽은 뒤 판정한다(오래됐으면 그쪽의 전체 새로 받기가 공지도 받는다).
        val fullComing = vm.home && data == null
        val last = listOfNotNull(vm.noticesAt, taken).maxOrNull()
        if (!HomeLogic.noticesDue(kr.snu.etlassistant.etl.MoodleNotices.site() != null, vm.noticeLogin, fullComing, last, nowMs, gapMs)) return
        vm.noticesLoading = true
        val app = applicationContext
        Thread({
            val msg = runCatching { HomeData.refreshNotices(app) }.getOrElse { "${kr.snu.etlassistant.etl.MoodleNotices.UNREADABLE}(${it.javaClass.simpleName})" }
            main.post {
                vm.noticesLoading = false
                vm.noticesAt = System.currentTimeMillis()
                if (msg != null) vm.homeError = msg
                loadHome()
                loadPendingNotices()
            }
        }, "home-notices").start()
    }

    /**
     * "영민이에게 물어보기"에서 보내기를 눌렀다: 새 대화에 그 글을 넣고 보낸다. 홈에서는 비서를 켜지 않았으므로 보통 켜지는 중이고,
     * 그러면 준비된 뒤 보낸다([send]). 못 보내면(시작 실패·로그인 전) 글은 입력창에 남는다.
     */
    private fun askFromHome(text: String) {
        if (text.isBlank()) return
        showChat()
        newChat()
        vm.homeInput = androidx.compose.ui.text.input.TextFieldValue("")
        vm.setInput(text)
        send(text, clearInput = true)
    }

    private fun homeActions() = HomeActions(
        onSettings = { openSettings() },
        onRefresh = { refreshHome() },
        onAsk = { text -> askFromHome(text) },
        onNewChat = { showChat(); newChat() },
        onContinueChat = { showChat() },
        onOpenChat = { id -> showChat(); switchChat(id) },
        onMyDeadlines = { openMyDeadlines() },
        onOpenRow = { r ->
            val mine = r.mine
            when {
                // 내 마감·시험은 내 일정에서 그 항목의 창을 연다(위젯·알림과 같은 길).
                mine != null -> startActivity(Intent(this, MyDeadlinesActivity::class.java)
                    .putExtra(kr.snu.etlassistant.widget.HomeWidgets.EXTRA_DEADLINE_ID, kr.snu.etlassistant.notify.MyDeadlines.itemId(mine)))
                r.url != null -> openLink(r.url)
            }
        },
        onTimetable = { startActivity(Intent(this, TimetableActivity::class.java)) },
        onMeal = { card ->
            startActivity(Intent(this, kr.snu.etlassistant.meal.MealActivity::class.java).apply {
                if (card != null) {
                    putExtra(kr.snu.etlassistant.meal.MealActivity.EXTRA_DATE, card.date.toString())
                    putExtra(kr.snu.etlassistant.meal.MealActivity.EXTRA_MEAL, card.meal.key)
                }
            })
        },
        onScoreStats = { startActivity(Intent(this, ScoreStatsActivity::class.java)) },
        onHistory = { startActivity(Intent(this, NotifyHistoryActivity::class.java)) },
        onNotice = { n -> n.url?.let { openLink(it) } },
        onNoticeLogin = { runCatching { noticeLogin.launch(Unit) } },
        onPendingNotices = { vm.pendingSheet = true },
        onGradePending = { startActivity(Intent(this, ScoreStatsActivity::class.java).putExtra(ScoreStatsActivity.EXTRA_RESOLVE, "first")) },
        onDismissFinish = { vm.finishBar = null },
        onSemesterSetup = { startSemesterSetup() },
        onSemesterSetupDismiss = {
            val store = SemesterSetupStore(this)
            store.mark(store.currentKey(this), SemesterSetup.State.DISMISSED)
            vm.homeData = vm.homeData?.copy(semesterSetup = false)
        },
    )

    /** 첫 실행 안내 완료 화면의 "이번 학기 시험 일정 정리하기"로 들어왔다. */
    private fun applySemesterSetup(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_SEMESTER_SETUP, false) != true) return
        i.removeExtra(EXTRA_SEMESTER_SETUP)
        startSemesterSetup()
    }

    /**
     * "이번 학기 시험 일정 정리하기"(2026-12-08, 사용자 결정): 새 대화를 열고 정해진 요청을 바로 보낸다(켜지는 중이면 준비되면).
     * 그 학기에는 다시 권하지 않는다. 로그인이 없는 게 확실하면 보내지 않고 설정(로그인)으로 보낸다.
     */
    private fun startSemesterSetup() {
        if (CodexSession.account?.loggedIn == false) {
            toast("먼저 ChatGPT에 로그인해 주세요")
            openSettings()
            return
        }
        val store = SemesterSetupStore(this)
        store.mark(store.currentKey(this), SemesterSetup.State.DONE)
        vm.homeData = vm.homeData?.copy(semesterSetup = false)
        val school = kr.snu.etlassistant.etl.School.current
        val text = SemesterSetup.request(school.isSnu, school.lmsName)
        showChat()
        newChat()
        vm.setInput(text)
        send(text, clearInput = true)
    }

    // ---- 보내기 --------------------------------------------------------------

    private fun onSendClicked() {
        if (CodexSession.busy) {
            CodexSession.interrupt()
            return
        }
        val text = vm.input.text.trim()
        if (vm.importing > 0) return
        if (text.isEmpty() && vm.pending.isEmpty()) return
        send(text, clearInput = true, attachments = vm.pending.toList())
    }

    /** 비서가 켜지는 동안 누른 보내기. 준비되면 보낸다([sendQueued]). */
    private class Queued(val chatId: String, val text: String, val clearInput: Boolean, val attachments: List<Attachment>)
    private var queued: Queued? = null

    /**
     * 문제가 있으면 이유를 토스트로 알리고 입력과 첨부는 그대로 둔다. 비서가 켜지는 중이면(홈 → 물어보기, 대화를 열자마자 예시 질문 등)
     * 버리지 않고 준비되면 보낸다.
     */
    private fun send(text: String, clearInput: Boolean, attachments: List<Attachment> = emptyList()) {
        if (CodexSession.state == kr.snu.etlassistant.codex.SessionState.STARTING) {
            queued = Queued(CodexSession.chatId, text, clearInput, attachments)
            toast("비서가 준비되면 보낼게요")
            return
        }
        queued = null
        val problem = CodexSession.send(text, attachments)
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_SHORT).show()
            return
        }
        if (clearInput) vm.setInput("")
        if (attachments.isNotEmpty()) vm.pending.removeAll(attachments)
    }

    /** 상태가 바뀔 때 기다리던 보내기를 처리한다([ChatLogic.queuedSend]). 기다리는 사이 입력창 글을 고쳤으면 그 글은 지우지 않는다. */
    private fun sendQueued() {
        val q = queued ?: return
        when (ChatLogic.queuedSend(CodexSession.state, q.chatId == CodexSession.chatId, vm.home)) {
            QueuedSend.WAIT -> {}
            QueuedSend.SEND -> send(q.text, q.clearInput && vm.input.text.trim() == q.text, q.attachments)
            QueuedSend.DROP -> queued = null
        }
    }

    // ---- 첨부 ----------------------------------------------------------------

    private fun attach(source: AttachSource) {
        if (vm.pending.size + vm.importing >= AttachmentLogic.MAX_PENDING) {
            toast("한 번에 ${AttachmentLogic.MAX_PENDING}개까지 첨부할 수 있어요")
            return
        }
        try {
            when (source) {
                AttachSource.PHOTO -> pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                AttachSource.FILE -> pickFiles.launch(arrayOf("*/*"))
                AttachSource.CAMERA -> {
                    val dir = File(cacheDir, "camera").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() } // 지난번에 남은 임시 사진
                    val f = File(dir, "shot-${System.currentTimeMillis()}.jpg")
                    cameraFile = f
                    takePicture.launch(providerUri(f))
                }
            }
        } catch (_: ActivityNotFoundException) {
            toast(if (source == AttachSource.CAMERA) "카메라 앱을 찾지 못했어요" else "파일을 고를 수 있는 앱이 없어요")
        }
    }

    /** 고른 항목을 작업 폴더로 복사해 보내기 대기 목록에 넣는다. 남은 자리보다 많이 고르면 앞에서부터. */
    private fun importAll(uris: List<Uri>, cleanup: File? = null) {
        val room = AttachmentLogic.MAX_PENDING - vm.pending.size - vm.importing
        val take = uris.take(room.coerceAtLeast(0))
        if (uris.size > take.size) toast("한 번에 ${AttachmentLogic.MAX_PENDING}개까지 첨부할 수 있어요")
        if (take.isEmpty()) {
            cleanup?.delete()
            return
        }
        vm.importing += take.size
        importer.execute {
            for (uri in take) {
                val result = runCatching { AttachmentImporter.import(this, uri) }
                main.post {
                    vm.importing -= 1
                    result.onSuccess { vm.pending += it }
                    result.onFailure { e ->
                        toast((e as? AttachmentImporter.ImportException)?.message ?: "첨부하지 못했어요")
                    }
                }
            }
            cleanup?.delete()
        }
    }

    private fun providerUri(f: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", f)

    /**
     * 다른 앱에 넘길 주소. 폰 Download/etl/ 사본이 남아 있으면 그것(뷰어에 원래 파일 이름이 보인다),
     * 사용자가 지웠거나 없으면 앱 작업 폴더의 파일(`{파일ID}-이름`)을 쓴다.
     */
    private fun shareableUri(a: Attachment): Uri? {
        a.uri?.let { Uri.parse(it) }?.takeIf { u ->
            runCatching { contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false }.getOrDefault(false)
        }?.let { return it }
        a.path?.let { File(it) }?.takeIf { it.isFile }?.let { f ->
            return runCatching { providerUri(f) }.getOrNull()
        }
        return null
    }

    private fun openAttachment(a: Attachment) {
        val uri = shareableUri(a) ?: return toast("파일이 정리되어 더는 없어요")
        openWithApp(uri, a.mime, "이 파일을 열 수 있는 앱이 없어요. 길게 눌러 다른 앱으로 보낼 수 있어요")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingSave?.let { outState.putString(STATE_PENDING_SAVE, it.toJson().toString()) }
        outState.putBoolean(STATE_HOME, vm.home)
    }

    /** 시스템 문서 선택기를 연다(Drive가 있으면 그 안의 위치도 고를 수 있다). 지난번 저장한 위치에서 시작한다. */
    private fun saveAttachmentCopy(a: Attachment) {
        pendingSave = a
        try {
            createDocument.launch(kr.snu.etlassistant.files.CreateDocumentContract.Input(
                kr.snu.etlassistant.files.SaveCopyLogic.fileName(a.name),
                kr.snu.etlassistant.files.SaveCopyLogic.mimeFor(a.name, a.mime),
                kr.snu.etlassistant.files.SaveCopy.initialUri(this),
            ))
        } catch (_: ActivityNotFoundException) {
            pendingSave = null
            toast("파일을 저장할 수 있는 앱이 없어요")
        }
    }

    /** 고른 곳에 원본 바이트를 그대로 쓴다(뒤에서). 원본이 정리돼 없으면 만들어진 빈 문서를 지우고 다시 받기를 안내한다. */
    private fun saveCopy(a: Attachment, dest: Uri) {
        if (a.size >= kr.snu.etlassistant.files.SaveCopyLogic.BIG_BYTES) toast("저장하는 중이에요…")
        val app = applicationContext
        saver.execute {
            val result = runCatching { kr.snu.etlassistant.files.SaveCopy.copy(app, a.path, a.uri, dest) }
            val msg = result.fold(
                onSuccess = {
                    kr.snu.etlassistant.files.SaveCopy.rememberLocation(app, dest)
                    "저장했어요"
                },
                onFailure = { e ->
                    runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, dest) }
                    if (e is java.io.FileNotFoundException) "원본 파일이 정리돼 저장하지 못했어요. 비서에게 다시 받아 달라고 해 주세요"
                    else "저장하지 못했어요(${e.javaClass.simpleName})"
                },
            )
            main.post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun shareAttachment(a: Attachment) {
        val uri = shareableUri(a) ?: return toast("파일이 정리되어 더는 없어요")
        val send = Intent(Intent.ACTION_SEND)
            .setType(a.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(a.name, uri)
        try {
            startActivity(Intent.createChooser(send, a.name))
        } catch (_: ActivityNotFoundException) {
            toast("공유할 수 있는 앱이 없어요")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun openMyDeadlines() = startActivity(Intent(this, MyDeadlinesActivity::class.java))

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", text))
        Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
    }

    /** 답변 속 링크(http/https만 남겨 둔 것). eTL은 LearningX에서 연다. */
    private fun openLink(url: String) {
        try {
            startActivity(LearningXOpenActivity.intent(this, url))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "링크를 열 수 있는 앱이 없어요", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- 세션 이벤트 -----------------------------------------------------------

    override fun onEvent(e: SessionEvent) {
        when (e) {
            is SessionEvent.State -> sendQueued()
            is SessionEvent.Busy -> vm.busy = e.busy
            is SessionEvent.Running -> {
                vm.running = e.chats
                if (vm.home) refreshChats() // 홈의 "진행 중인 대화" 제목
            }
            is SessionEvent.TurnFinished -> if (e.chatId != CodexSession.chatId || vm.home) vm.finishBar = FinishBarSpec(e.chatId, e.text, System.nanoTime())
            is SessionEvent.ChatSwitched -> {
                refreshChats()
                showWriteApproval()
            }
            is SessionEvent.Activity -> vm.activity = e.label
            is SessionEvent.Models -> {
                vm.models = e.models
                vm.modelsLoading = e.loading
                vm.choice = CodexSession.modelChoice
            }
            is SessionEvent.LoginDone -> if (e.success) Toast.makeText(this, "로그인했어요", Toast.LENGTH_SHORT).show()
            else -> {}
        }
        updateBanner()
    }

    /** 지금 상태에 맞는 안내를 위쪽 배너로 보여 준다. 누르면 해당 화면으로 가거나 다시 시도한다. */
    private fun updateBanner() {
        vm.demoMode = kr.snu.etlassistant.etl.DemoMode.active
        vm.trial = kr.snu.etlassistant.etl.DemoMode.trial
        vm.banner = ChatLogic.banner(
            hasToken = EtlService.tokens(this).hasToken(),
            state = CodexSession.state,
            detail = CodexSession.stateDetail,
            loggedIn = vm.trial || CodexSession.account?.loggedIn == true,
            notifyProblem = notifyProblem(),
            notifyDismissedAt = uiPrefs().getLong(KEY_NOTIFY_BANNER_DISMISSED, 0L),
            nowMs = System.currentTimeMillis(),
        )
    }

    private fun uiPrefs() = getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** 대화 목록과 지금 대화를 화면 상태로 옮긴다. */
    private fun refreshChats() {
        vm.chatList = CodexSession.chats.list()
        vm.currentChatId = CodexSession.chatId
    }

    /** 켜 둔 마감·공지·브리핑 알림이 실제로 올 수 있는지(권한, 앱 전체 알림, 그 알림의 채널). */
    private fun notifyProblem(): NotifyProblem? {
        val s = NotifySettingsStore(this).load()
        val used = buildList {
            if (s.deadlineAlerts) add(Channel.DEADLINE.id)
            if (s.announcementAlerts) add(Channel.ANNOUNCEMENT.id)
            if (s.briefEnabled) add(Channel.BRIEF.id)
        }
        val nm = NotificationManagerCompat.from(this)
        val permitted = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val blocked = used.filter { id -> nm.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE }.toSet()
        return ChatLogic.notifyProblem(permitted && nm.areNotificationsEnabled(), used, blocked, batteryOptimized = !BatteryOpt.isIgnoring(this), powerSave = BatteryOpt.isPowerSaveMode(this))
    }

    /** 배너를 눌렀을 때: 권한을 물을 수 있으면 묻고, 아니면 앱 알림 설정(채널만 꺼졌으면 그 채널 설정)으로 보낸다. */
    private fun fixNotifications() {
        val problem = notifyProblem() ?: return updateBanner()
        if (problem == NotifyProblem.BatteryOptimized || problem == NotifyProblem.PowerSave) {
            BatteryOpt.request(this)
            Toast.makeText(this, BatteryOpt.REQUEST_HINT, Toast.LENGTH_LONG).show()
            return
        }
        val needPermission = Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needPermission && (!uiPrefs().getBoolean("askedNotif", false) ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        ) {
            uiPrefs().edit().putBoolean("askedNotif", true).apply()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val intent = if (problem is NotifyProblem.ChannelOff && !needPermission) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, problem.channelId)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ---- 대화 변경 -------------------------------------------------------------

    override fun onAdded(index: Int) {
        vm.bump()
        vm.scrollToBottom()
    }

    override fun onChanged(index: Int) {
        if (!flushPosted) {
            flushPosted = true
            main.postDelayed(flush, 70)
        }
    }

    override fun onReset() {
        vm.bump()
        vm.scrollToBottom()
    }

    companion object {
        /** 실제 채팅 화면 클래스 이름. 문자열로 화면을 열 곳(알림 등)은 런처 별칭 `…chat.ChatActivity` 대신 이것을 쓴다. */
        const val CLASS_NAME = "kr.snu.etlassistant.chat.ChatScreenActivity"
        const val EXTRA_PREFILL = "prefill"
        /** [EXTRA_PREFILL]을 새 대화에 채운다(일정 등록을 비서에게 맡기기, 2026-11-30). */
        const val EXTRA_NEW_CHAT = "newChat"
        /** 첫 실행 안내에서 "이번 학기 시험 일정 정리하기"를 눌렀다([SemesterSetup]). */
        const val EXTRA_SEMESTER_SETUP = "semesterSetup"
        /** "공유 → 영민이"로 받은 내용의 [ShareInbox] 키(내용 자체는 메모리에만 있다). */
        const val EXTRA_SHARE_KEY = "shareKey"
        private const val STATE_PENDING_SAVE = "pendingSave"
        private const val STATE_HOME = "home"
        private const val KEY_NOTIFY_BANNER_DISMISSED = "notifyBannerDismissedAt"
    }
}

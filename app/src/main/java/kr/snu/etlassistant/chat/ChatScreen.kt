package kr.snu.etlassistant.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kotlinx.coroutines.launch
import kr.snu.etlassistant.codex.CodexSession
import kr.snu.etlassistant.codex.ModelCatalog
import kr.snu.etlassistant.codex.ModelChoice
import kr.snu.etlassistant.codex.ModelInfo
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState

/**
 * 채팅 화면이 그리는 상태. 회전해도 입력·시트 상태가 남도록 ViewModel에 둔다.
 * [ChatModel]은 관찰 가능한 상태가 아니라서 [version]을 올려 목록을 다시 그리게 한다(메시지 본문은 제자리에서 바뀐다).
 */
class ChatViewModel : ViewModel() {
    var input by mutableStateOf(TextFieldValue(""))
    var version by mutableIntStateOf(0)
        private set
    /** 올라갈 때마다 목록을 맨 아래로 내린다(새 메시지, 대화 초기화, 화면 복귀). */
    var scrollTick by mutableIntStateOf(0)
        private set
    var banner by mutableStateOf<BannerSpec?>(null)
    /** 가상 eTL 사용 중인가(화면 위에 늘 표시한다). */
    var demoMode by mutableStateOf(false)
    /** ChatGPT 없이 체험 중인가(가상 eTL 안에서만, [kr.snu.etlassistant.etl.DemoMode.trial]). 모델 고르기를 숨긴다. */
    var trial by mutableStateOf(false)
    var activity by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var models by mutableStateOf<List<ModelInfo>>(emptyList())
    var modelsLoading by mutableStateOf(false)
    var choice by mutableStateOf(ModelChoice())
    var sheetOpen by mutableStateOf(false)
    /** 보내기 전에 고른 첨부(이미 작업 폴더로 복사된 것). */
    val pending = mutableStateListOf<Attachment>()
    /** 첨부를 가져오는 중인 개수. */
    var importing by mutableIntStateOf(0)
    /** 대화 목록(서랍을 열 때 새로 읽는다)과 지금 대화. */
    var chatList by mutableStateOf<List<ChatMeta>>(emptyList())
    var currentChatId by mutableStateOf("")
    /** 내 일정에 아직 넣지 않은 시험·과제 공지(채팅 상단 칩과 하단 시트). */
    var pendingNotices by mutableStateOf<List<kr.snu.etlassistant.notify.PendingNotice>>(emptyList())
    var pendingSheet by mutableStateOf(false)
    /** 내 점수 확인할 성적 파일 수(채팅 상단 칩·서랍 표시, 2026-11-30). */
    var gradePending by mutableStateOf(0)
    /** 답하는 대화(서랍의 돌아가는 표시). 지금 대화의 답변 여부는 [busy]. */
    var running by mutableStateOf<Set<String>>(emptySet())
    /** 다른 대화의 답변이 끝남(아래 막대 "보기"). */
    var finishBar by mutableStateOf<FinishBarSpec?>(null)
    /** 다른 대화가 쓰기 확인을 기다림(위쪽 배너, 누르면 그 대화로). */
    var approvalElsewhere by mutableStateOf<String?>(null)
    /** 확인을 기다리는 모든 대화(홈의 "진행 중인 대화"). */
    var approvalChats by mutableStateOf<Set<String>>(emptySet())
    /** 신고 시트를 연 답변(2026-12-01, chat/AnswerReport). */
    var reportTarget by mutableStateOf<AnswerReport.Target?>(null)
    /** 메일 앱이 없어 신고 글을 복사했다는 안내 창. */
    var reportFallback by mutableStateOf(false)

    // ---- 홈(2026-11-30): 앱을 열면 먼저 보이는 화면. 같은 화면(액티비티) 안의 한 자리라 답변·초안·첨부·확인 요청이 그대로 남는다. ----
    /** 지금 홈을 보이는가(아니면 채팅). */
    var home by mutableStateOf(true)
    /** 홈의 "영민이에게 물어보기" 입력(보내기를 눌러야 새 대화로 간다). */
    var homeInput by mutableStateOf(TextFieldValue(""))
    /** 폰 안 저장소에서 읽은 홈 재료([HomeData.load]). 읽기 전이면 null. */
    var homeData by mutableStateOf<HomeLogic.Input?>(null)
    /** 홈을 계산하는 시각(보이는 동안 30초마다 올린다). */
    var homeNow by mutableStateOf(java.time.Instant.now())
    var homeLoading by mutableStateOf(false)
    var homeError by mutableStateOf<String?>(null)
    /** Moodle 학교에서 공지를 보려면 다시 로그인해야 한다(웹 세션이 없거나 끝남). */
    var noticeLogin by mutableStateOf(false)
    /** Moodle 학교의 공지만 새로 받는 중([ChatScreenActivity.maybeRefreshNotices])·마지막으로 받은 시각(메모리만, 없으면 받아 둔 정보의 시각). */
    var noticesLoading = false
    var noticesAt: Long? = null

    /** 대화마다 입력창 글과 보낼 첨부를 따로 둔다(다른 대화로 옮겼다 돌아오면 그대로). */
    private val drafts = HashMap<String, Pair<TextFieldValue, List<Attachment>>>()

    fun stashDraft(chatId: String) {
        if (input.text.isEmpty() && pending.isEmpty()) drafts.remove(chatId)
        else drafts[chatId] = input to pending.toList()
    }

    fun dropDraft(chatId: String) { drafts.remove(chatId) }

    fun restoreDraft(chatId: String) {
        val d = drafts.remove(chatId)
        input = d?.first ?: TextFieldValue("")
        pending.clear()
        d?.second?.let { pending.addAll(it) }
    }

    fun bump() { version++ }

    fun scrollToBottom() { scrollTick++ }

    fun setInput(text: String) { input = TextFieldValue(text, TextRange(text.length)) }

    /** 세션 싱글턴의 현재 값을 한꺼번에 가져온다(화면이 다시 보일 때). */
    fun syncFromSession() {
        busy = CodexSession.busy
        running = CodexSession.runningChats
        activity = CodexSession.activity
        models = CodexSession.models
        modelsLoading = CodexSession.modelsLoading
        choice = CodexSession.modelChoice
    }
}

/** 다른 대화의 답변이 끝났다는 아래 막대. [seq]로 같은 글이 다시 와도 새로 보인다. */
data class FinishBarSpec(val chatId: String, val text: String, val seq: Long) {
    companion object {
        const val SHOW_MS = 8_000L
    }
}

/** 화면이 바깥(액티비티, 세션, 시스템)에 부탁하는 일들. */
class ChatActions(
    val onSend: () -> Unit,
    val onSuggestion: (String) -> Unit,
    val onNewChat: () -> Unit,
    val onSettings: () -> Unit,
    val onBanner: (BannerAction) -> Unit,
    val onDismissBanner: () -> Unit,
    val onCopy: (String) -> Unit,
    val onLink: (String) -> Unit,
    val onRefreshModels: () -> Unit,
    val onModelChoice: (ModelChoice) -> Unit,
    val onAttach: (AttachSource) -> Unit,
    val attachments: AttachmentActions,
    /** 서랍이 열릴 때(목록 새로 읽기). */
    val onDrawerOpened: () -> Unit,
    val onOpenChat: (String) -> Unit,
    val onRenameChat: (String, String) -> Unit,
    val onDeleteChat: (String) -> Unit,
    /** 서랍의 "내 마감". */
    val onMyDeadlines: () -> Unit,
    val onTimetable: () -> Unit,
    val onHistory: () -> Unit,
    /** 서랍의 "성적 통계"(2026-11-28). */
    val onScoreStats: () -> Unit = {},
    /** 서랍의 "학식"(2026-11-30). */
    val onMeal: () -> Unit = {},
    /** 상단 칩 "내 점수 확인할 성적 파일 N개"(2026-11-30): 성적 통계 화면의 확인 창. */
    val onGradePending: () -> Unit = {},
    /** 서랍의 "홈"·채팅에서 뒤로(2026-11-30). */
    val onHome: () -> Unit = {},
    /** 홈 화면의 일들. */
    val home: HomeActions = HomeActions(),
    /** 답변 신고를 보냈다(메일 앱을 열었거나 복사함): 말풍선에 "신고했어요"를 남긴다. */
    val onReported: (AnswerReport.Target) -> Unit = {},
)

@Composable
fun ChatRoot(vm: ChatViewModel, a: ChatActions) {
    DesignSystemTheme {
        // 채팅에서 뒤로 가면 홈, 홈에서 뒤로 가면 앱을 나간다(기본 동작). 서랍이 열려 있으면 서랍이 먼저 닫힌다.
        androidx.activity.compose.BackHandler(enabled = !vm.home) { a.onHome() }
        AppDrawer(vm, a) { openDrawer ->
            if (vm.home) HomeRoot(vm, a, openDrawer) else ChatScreen(vm, a, openDrawer)
        }
        // 새 버전이 있으면 앞에 팝업(하루 한 번까지, update/UpdatePrompt).
        kr.snu.etlassistant.update.UpdatePrompt()
        // 앱을 열 때 뜨는 창은 한 실행에 하나: 업데이트 팝업 > 받은 파일 정리 선택 > 학식 알림 묻기 > 공지 AI 요약 묻기 > 마감 1시간 전 다시 알림 묻기(나머지는 다음 기회로).
        // 홈과 채팅이 같은 화면 안이라 처음 보이는 쪽(보통 홈, 2026-11-30) 위에 한 번만 뜬다.
        val context = androidx.compose.ui.platform.LocalContext.current
        val updating = androidx.compose.runtime.remember { kr.snu.etlassistant.update.updatePromptPending(context) }
        val cleaning = androidx.compose.runtime.remember { kr.snu.etlassistant.files.cleanupPromptPending(context) }
        // 받은 파일 자동 정리 기간을 아직 고르지 않았으면 한 번 묻는다(files/CleanupUi).
        if (!updating) kr.snu.etlassistant.files.CleanupPrompt()
        // 기존 사용자에게 학식 알림을 한 번 묻는다(meal/MealUi). 새로 설치한 사람은 첫 실행 안내에서 골랐다.
        if (!updating && !cleaning && kr.snu.etlassistant.etl.School.current.meal) kr.snu.etlassistant.meal.MealPrompt()
        // 기존 사용자에게 공지 알림 AI 요약을 한 번 묻는다(notify/NoticeAiSummaryPrompt, 2026-12-07). 학식 묻기 다음 차례.
        val mealAsking = androidx.compose.runtime.remember { kr.snu.etlassistant.etl.School.current.meal && kr.snu.etlassistant.meal.mealPromptPending(context) }
        if (!updating && !cleaning && !mealAsking) kr.snu.etlassistant.notify.AiSummaryPrompt()
        // 마감 1시간 전 미제출 다시 알림 방식을 한 번 묻는다(notify/LastHourPrompt, 2026-12-08). AI 요약 묻기 다음 차례.
        val aiAsking = androidx.compose.runtime.remember { kr.snu.etlassistant.notify.aiSummaryPromptPending(context) }
        if (!updating && !cleaning && !mealAsking && !aiAsking) kr.snu.etlassistant.notify.LastHourPrompt()
        // 등록 안 한 공지 시트는 상단 칩을 눌렀을 때만 연다(자동으로 띄우지 않음, 2026-11-30).
        if (vm.pendingSheet) PendingNoticesSheet(vm)
    }
}

/**
 * 서랍(대화 목록·홈·내 일정…)을 홈과 채팅이 함께 쓴다. [content]는 서랍을 여는 함수를 받는다.
 * 홈을 보는 동안에는 지금 대화를 선택된 것으로 칠하지 않는다.
 */
@Composable
private fun AppDrawer(vm: ChatViewModel, a: ChatActions, content: @Composable (openDrawer: () -> Unit) -> Unit) {
    val c = DesignSystemTheme.colors
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    // 손가락으로 끌어서 열어도 목록을 새로 읽는다.
    LaunchedEffect(drawerState.targetValue) { if (drawerState.targetValue == DrawerValue.Open) a.onDrawerOpened() }
    fun closeDrawer() { drawerScope.launch { drawerState.close() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = c.backgroundNeutralPrimary,
                modifier = Modifier.systemBarsPadding(),
            ) {
                ChatDrawer(
                    chats = vm.chatList,
                    currentId = if (vm.home) "" else vm.currentChatId,
                    onNew = { a.onNewChat(); closeDrawer() },
                    onOpen = { id -> a.onOpenChat(id); closeDrawer() },
                    onRename = a.onRenameChat,
                    onDelete = a.onDeleteChat,
                    running = vm.running,
                    onMyDeadlines = { a.onMyDeadlines(); closeDrawer() },
                    onTimetable = { a.onTimetable(); closeDrawer() },
                    onHistory = { a.onHistory(); closeDrawer() },
                    onScoreStats = { a.onScoreStats(); closeDrawer() },
                    onMeal = { a.onMeal(); closeDrawer() },
                    scorePending = vm.gradePending,
                    onHome = { a.onHome(); closeDrawer() },
                    homeSelected = vm.home,
                )
            }
        },
    ) {
        content { drawerScope.launch { drawerState.open() } }
    }
}

/** 홈: 받아 둔 값([ChatViewModel.homeData])과 시각으로 구역을 계산해 [HomeScreen]에 넘긴다(네트워크 없음). */
@Composable
private fun HomeRoot(vm: ChatViewModel, a: ChatActions, openDrawer: () -> Unit) {
    val c = DesignSystemTheme.colors
    val data = vm.homeData
    val now = vm.homeNow
    val home = remember(data, now) { data?.let { HomeLogic.build(it.copy(now = now)) } }
    if (home == null) {
        // 저장소를 읽는 동안(아주 짧다) 빈 바탕만 둔다(토큰 없음 안내가 잠깐 비치지 않게).
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary))
        return
    }
    val chats = vm.chatList
    val ui = HomeUi(
        title = AppLook.chatTitle(androidx.compose.ui.platform.LocalContext.current),
        home = home,
        now = now,
        loading = vm.homeLoading,
        error = vm.homeError,
        noticeLogin = vm.noticeLogin,
        conversations = HomeLogic.conversations(vm.running, vm.approvalChats, chats),
        lastChatTitle = chats.firstOrNull { it.id == vm.currentChatId }?.title,
        activity = vm.activity,
        currentChatId = vm.currentChatId,
        approvalChat = vm.approvalElsewhere,
        pendingNotices = vm.pendingNotices.size,
        gradePending = vm.gradePending,
        finishBar = vm.finishBar,
    )
    // 보낸 뒤 홈이 닫히면서 키보드가 조합 중이던 글을 늦게 확정해 지운 입력창을 되살린다: 홈이 아닐 때 온 값은 버린다.
    HomeScreen(ui, vm.homeInput, onInput = { if (vm.home) vm.homeInput = it }, a = a.home, onMenu = openDrawer)
    vm.finishBar?.let { bar ->
        LaunchedEffect(bar) {
            kotlinx.coroutines.delay(FinishBarSpec.SHOW_MS)
            if (vm.finishBar == bar) vm.finishBar = null
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScreen(vm: ChatViewModel, a: ChatActions, openDrawer: () -> Unit) {
    val c = DesignSystemTheme.colors

    // 목록 갱신: version을 읽어 두면 올라갈 때마다 다시 그린다.
    val messages = remember(vm.version) { CodexSession.model.messages.toList() }
    val listState = rememberLazyListState()
    // 목록은 reverseLayout이라 맨 아래가 index 0이다. 맨 아래를 보고 있으면 글이 늘어도 아래쪽에 붙어 있고,
    // 위로 올려 보는 중이면 위치가 그대로다. 새 메시지가 생기면(scrollTick) 맨 아래로 내려간다.
    LaunchedEffect(vm.scrollTick) { listState.scrollToItem(0) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.backgroundNeutralPrimary)
            .systemBarsPadding()
            .imePadding()
    ) {
        ChatTopBar(onMenu = openDrawer, onNewChat = a.onNewChat, onSettings = a.onSettings)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!vm.trial) ModelChip(
                label = ModelCatalog.choiceLabel(vm.choice, vm.models),
                onClick = { vm.sheetOpen = true },
            )
            if (vm.pendingNotices.isNotEmpty()) {
                com.wanted.android.wanted.design.actions.chip.WantedChip(text = "등록할 공지 ${vm.pendingNotices.size}개", onClick = { vm.pendingSheet = true },
                    modifier = Modifier.semantics { contentDescription = "등록 안 한 공지 ${vm.pendingNotices.size}개 보기" })
            }
            if (vm.gradePending > 0) {
                com.wanted.android.wanted.design.actions.chip.WantedChip(text = "내 점수 확인할 성적 파일 ${vm.gradePending}개", onClick = a.onGradePending,
                    modifier = Modifier.semantics { contentDescription = "내 점수 확인할 성적 파일 ${vm.gradePending}개 보기" })
            }
        }
        if (vm.demoMode) {
            // 가상 eTL 표시는 닫을 수 없고 늘 보인다. 누르면 설정(가상 eTL 끝내기)으로 간다.
            StatusBanner(
                BannerSpec(if (vm.trial) kr.snu.etlassistant.etl.DemoMode.TRIAL_NOTE else kr.snu.etlassistant.etl.DemoMode.CHAT_NOTE, BannerAction.SETTINGS),
                onClick = { a.onBanner(BannerAction.SETTINGS) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        vm.banner?.let { spec ->
            StatusBanner(
                spec,
                onClick = { a.onBanner(spec.action) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                onDismiss = a.onDismissBanner,
            )
        }
        vm.approvalElsewhere?.let { other ->
            StatusBanner(
                BannerSpec(TurnLogic.APPROVAL_ELSEWHERE, BannerAction.OPEN_CHAT),
                onClick = { a.onOpenChat(other) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        Column(Modifier.weight(1f)) {
            if (messages.isEmpty()) {
                EmptyState(onSuggestion = a.onSuggestion)
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val maxBubble = maxWidth * 0.86f
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(messages.asReversed(), key = { it.id }) { m ->
                            MessageRow(
                                role = m.role,
                                text = m.text,
                                maxBubbleWidth = maxBubble,
                                onCopy = a.onCopy,
                                onLink = a.onLink,
                                attachments = m.attachments,
                                attachmentActions = a.attachments,
                                showCopy = m.status != "streaming",
                                onReport = if (m.role == Role.ASSISTANT) {
                                    { vm.reportTarget = AnswerReport.target(CodexSession.chatId, messages, messages.indexOf(m)) }
                                } else null,
                                reported = m.reported,
                                label = if (m.role == Role.ASSISTANT && m.model == kr.snu.etlassistant.codex.TrialAssistant.MODEL) kr.snu.etlassistant.codex.TrialAssistant.MODEL else null,
                            )
                        }
                    }
                }
            }
        }

        vm.finishBar?.let { bar ->
            FinishBar(
                bar.text,
                onOpen = { vm.finishBar = null; a.onOpenChat(bar.chatId) },
                onDismiss = { vm.finishBar = null },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LaunchedEffect(bar) {
                kotlinx.coroutines.delay(FinishBarSpec.SHOW_MS)
                if (vm.finishBar == bar) vm.finishBar = null
            }
        }
        vm.activity?.let { ActivityLine(it) }
        PendingAttachments(
            items = vm.pending,
            importing = vm.importing > 0,
            onRemove = { vm.pending.remove(it) },
            actions = a.attachments,
        )
        InputBar(
            value = vm.input,
            onValueChange = { vm.input = it },
            mode = ChatLogic.sendMode(vm.busy, vm.input.text, vm.pending.isNotEmpty(), vm.importing > 0),
            onSend = a.onSend,
            onAttach = a.onAttach,
            attachEnabled = vm.pending.size + vm.importing < AttachmentLogic.MAX_PENDING,
        )
    }

    vm.reportTarget?.let { target ->
        val context = androidx.compose.ui.platform.LocalContext.current
        AnswerReportSheet(
            target = target,
            onDismiss = { vm.reportTarget = null },
            onSent = { opened ->
                vm.reportTarget = null
                a.onReported(target)
                if (opened) android.widget.Toast.makeText(context, "메일 앱에서 보내기를 누르면 신고가 전달돼요", android.widget.Toast.LENGTH_LONG).show()
                else vm.reportFallback = true
            },
        )
    }
    if (vm.reportFallback) ReportFallbackDialog(onDismiss = { vm.reportFallback = false })

    if (vm.sheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        // 목록이 비어 있고 불러오는 중도 아니면 다시 불러온다.
        LaunchedEffect(Unit) {
            if (vm.models.isEmpty() && !vm.modelsLoading) a.onRefreshModels()
        }
        ModalBottomSheet(
            onDismissRequest = { vm.sheetOpen = false },
            sheetState = sheetState,
            containerColor = c.backgroundNeutralPrimary,
        ) {
            ModelSheetContent(
                models = vm.models,
                choice = vm.choice,
                loading = vm.modelsLoading,
                onChoice = a.onModelChoice,
                onClose = { scope.launch { sheetState.hide() }.invokeOnCompletion { vm.sheetOpen = false } },
            )
        }
    }
}

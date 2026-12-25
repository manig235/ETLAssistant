package kr.snu.etlassistant.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.chip.WantedChip
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.loading.loading.WantedCircularProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kr.snu.etlassistant.etl.Queries
import kr.snu.etlassistant.notify.Agenda
import kr.snu.etlassistant.notify.NoticeText
import java.time.Instant

/**
 * 홈이 그리는 값(2026-11-30). 화면 밖에서 모은 값만으로 그리므로 디버그 미리보기도 같은 화면을 그린다.
 * [conversations]·[approvalChat]은 세션 상태(답하는 대화, 확인을 기다리는 대화)에서 온다.
 */
data class HomeUi(
    /** 위쪽 제목(설정 → 앱 꾸미기, 비면 "영민이"). */
    val title: String,
    val home: HomeLogic.Home,
    val now: Instant,
    val loading: Boolean = false,
    val error: String? = null,
    /** Moodle 학교: 공지를 보려면 다시 로그인해야 한다("새 공지" 구역에 다시 로그인 버튼). */
    val noticeLogin: Boolean = false,
    val conversations: List<HomeLogic.Conversation> = emptyList(),
    /** 이어서 할 대화의 제목(지금 대화가 저장된 대화일 때만). */
    val lastChatTitle: String? = null,
    /** 지금 대화의 진행 한 줄("조회하는 중…"). */
    val activity: String? = null,
    val currentChatId: String = "",
    /** 확인을 기다리는 대화(누르면 그 대화로 가서 확인 창이 뜬다). */
    val approvalChat: String? = null,
    val pendingNotices: Int = 0,
    val gradePending: Int = 0,
    val finishBar: FinishBarSpec? = null,
)

/** 홈이 바깥(액티비티)에 부탁하는 일. */
class HomeActions(
    val onMenu: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    /** "영민이에게 물어보기"에서 보내기를 눌렀다: 새 대화를 열고 그 글을 보낸다. */
    val onAsk: (String) -> Unit = {},
    val onNewChat: () -> Unit = {},
    /** 이어서 대화하기(지금 대화). */
    val onContinueChat: () -> Unit = {},
    val onOpenChat: (String) -> Unit = {},
    val onMyDeadlines: () -> Unit = {},
    val onOpenRow: (Agenda.Row) -> Unit = {},
    val onTimetable: () -> Unit = {},
    val onMeal: (HomeLogic.MealCard?) -> Unit = {},
    val onScoreStats: () -> Unit = {},
    val onHistory: () -> Unit = {},
    val onNotice: (HomeLogic.Notice) -> Unit = {},
    val onNoticeLogin: () -> Unit = {},
    val onPendingNotices: () -> Unit = {},
    val onGradePending: () -> Unit = {},
    val onDismissFinish: () -> Unit = {},
    val onSemesterSetup: () -> Unit = {},
    val onSemesterSetupDismiss: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    ui: HomeUi,
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    a: HomeActions,
    onMenu: () -> Unit = a.onMenu,
    listState: LazyListState = rememberLazyListState(),
) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val home = ui.home
    Column(
        Modifier
            .fillMaxSize()
            .background(c.backgroundNeutralPrimary)
            .systemBarsPadding()
            .imePadding(),
    ) {
        HomeTopBar(ui.title, onMenu, a.onHistory, a.onSettings)
        val expanded = rememberSaveable { mutableStateOf(false) }
        PullToRefreshBox(
            isRefreshing = ui.loading,
            onRefresh = { if (home.takenAt != null || home.showNotices) a.onRefresh() },
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                Modifier.widthIn(max = 720.dp).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            ) {
                if (home.demo) item(key = "demo") {
                    // 가상 eTL 표시는 닫을 수 없고 늘 보인다(채팅 화면과 같음). 누르면 설정(가상 eTL 끝내기).
                    StatusBanner(BannerSpec(kr.snu.etlassistant.etl.DemoMode.chatNote, BannerAction.SETTINGS), onClick = a.onSettings)
                }
                ui.approvalChat?.let { chat ->
                    item(key = "approval") {
                        StatusBanner(BannerSpec(HomeLogic.APPROVAL_WAITING, BannerAction.OPEN_CHAT), onClick = { a.onOpenChat(chat) })
                    }
                }
                ui.error?.let { error ->
                    item(key = "error") { Text(error, style = t.caption1Regular, color = c.foregroundNegativePrimary) }
                }
                if (home.connectHint) item(key = "connect") { ConnectCard(a.onSettings) }

                for (section in HomeLogic.sections(home)) when (section) {
                    // 24시간 안 마감은 있을 때만 따로 보인다(없으면 아래 "앞으로 7일 마감" 하나로 충분하다).
                    HomeLogic.Section.URGENT -> {
                        item(key = "urgent-h") { SectionHeader("24시간 안 마감", home.urgent.size, null, "내 일정 열기", a.onMyDeadlines) }
                        groupedRows(home.urgent.take(HomeLogic.MAX_ROWS), key = { "u-" + it.id }) { r ->
                            AgendaRow(r, ui.now, onClick = { a.onOpenRow(r) }, onToggleDone = {}, onDelete = {}, compact = true)
                        }
                        if (home.urgent.size > HomeLogic.MAX_ROWS) item(key = "urgent-more") { MoreLine(home.urgent.size - HomeLogic.MAX_ROWS, a.onMyDeadlines) }
                    }
                    HomeLogic.Section.WEEK -> {
                        item(key = "week-h") {
                            SectionHeader("7일 내 마감", home.week.size, null, "내 일정 열기", a.onMyDeadlines)
                        }
                        if (home.week.isEmpty()) item(key = "week-empty") {
                            EmptyLine(if (home.urgent.isEmpty()) "7일 내 마감이 없어요" else "추가 마감이 없어요")
                        }
                        groupedRows(home.week.take(HomeLogic.MAX_ROWS), key = { "w-" + it.id }) { r ->
                            AgendaRow(r, ui.now, onClick = { a.onOpenRow(r) }, onToggleDone = {}, onDelete = {}, compact = true)
                        }
                        if (home.week.size > HomeLogic.MAX_ROWS) item(key = "week-more") { MoreLine(home.week.size - HomeLogic.MAX_ROWS, a.onMyDeadlines) }
                    }
                    HomeLogic.Section.OVERDUE -> item(key = "overdue") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClickLabel = "내 일정 열기", onClick = a.onMyDeadlines)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("마감 지난 일정 ${home.overdue}개", style = t.body2Medium, color = c.foregroundNegativePrimary, modifier = Modifier.weight(1f))
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.foregroundNeutralTertiary, modifier = Modifier.size(20.dp))
                        }
                    }
                    HomeLogic.Section.EXAMS -> {
                        item(key = "exams-h") { SectionHeader("다가오는 시험", home.exams.size, "7일 안", "내 일정 열기", a.onMyDeadlines) }
                        groupedRows(home.exams.take(HomeLogic.MAX_ROWS), key = { "e-" + it.id }) { r ->
                            AgendaRow(r, ui.now, onClick = { a.onOpenRow(r) }, onToggleDone = {}, onDelete = {}, compact = true)
                        }
                    }
                    HomeLogic.Section.SEMESTER_SETUP -> item(key = "semester") {
                        SemesterSetupCard(kr.snu.etlassistant.etl.School.current.isSnu, a.onSemesterSetup, a.onSemesterSetupDismiss, Modifier.padding(top = 12.dp))
                    }
                    HomeLogic.Section.CONVERSATIONS -> {
                        item(key = "chats") { ConversationsCard(ui, a, onChatList = onMenu, modifier = Modifier.padding(top = 12.dp)) }
                        if (ui.pendingNotices > 0 || ui.gradePending > 0) item(key = "chips") {
                            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (ui.pendingNotices > 0) WantedChip(text = "등록할 공지 ${ui.pendingNotices}개", onClick = a.onPendingNotices,
                                    modifier = Modifier.semantics { contentDescription = "등록 안 한 공지 ${ui.pendingNotices}개 보기" })
                                if (ui.gradePending > 0) WantedChip(text = "성적 파일 ${ui.gradePending}개", onClick = a.onGradePending,
                                    modifier = Modifier.semantics { contentDescription = "성적 파일 ${ui.gradePending}개 보기" })
                            }
                        }
                    }
                    HomeLogic.Section.CLASSES -> home.classes?.let { classes ->
                        item(key = "classes-h") {
                            SectionHeader("오늘 수업", classes.count { it.state != HomeLogic.ClassState.CANCELLED }, null, "시간표 열기", a.onTimetable)
                        }
                        if (classes.isEmpty()) item(key = "classes-empty") { EmptyLine("오늘은 수업이 없어요") }
                        groupedRows(classes, key = { "class-${it.start}-${it.end}-${it.course}-${it.state}" }) { ClassRowCard(it) }
                    }
                    HomeLogic.Section.NOTICES -> {
                        item(key = "notices-h") { SectionHeader("새 공지", home.notices.size, "최근 7일") }
                        if (ui.noticeLogin) item(key = "notices-login") { NoticeLoginLine(a.onNoticeLogin) }
                        if (home.notices.isEmpty() && !ui.noticeLogin) item(key = "notices-empty") { EmptyLine("새 공지가 없어요") }
                        val visible = if (expanded.value) home.notices else home.notices.take(HomeLogic.MAX_NOTICES)
                        groupedRows(visible, key = { "n-${it.id}" }) { n -> NoticeRowCard(n) { a.onNotice(n) } }
                        if (home.notices.size > HomeLogic.MAX_NOTICES) item(key = "notices-more") {
                            WantedTextButton(
                                text = if (expanded.value) "접기" else "공지 ${home.notices.size - HomeLogic.MAX_NOTICES}개 더 보기",
                                onClick = { expanded.value = !expanded.value },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    HomeLogic.Section.MEAL -> home.meal?.takeIf { kr.snu.etlassistant.etl.School.current.meal }?.let { meal ->
                        item(key = "meal-h") { SectionHeader("${meal.dayLabel} ${meal.meal.label}", null, null, "학식 열기") { a.onMeal(meal) } }
                        groupedRows(meal.places, key = { "m-" + it.id }) { MealPlaceCard(it) }
                        if (meal.more > 0) item(key = "meal-more") { MoreLine(meal.more, { a.onMeal(meal) }, "학식에서 보기") }
                    }
                    HomeLogic.Section.SHORTCUTS -> item(key = "shortcuts") { Shortcuts(a) }
                }
                HomeLogic.lastUpdated(home, ui.now, ui.loading)?.let { updated ->
                    item(key = "updated") {
                        Text(updated, style = t.caption1Regular, color = c.foregroundNeutralSecondary,
                            modifier = Modifier.padding(start = 8.dp, top = 16.dp))
                    }
                }
            }
        }
        ui.finishBar?.let { bar ->
            FinishBar(bar.text, onOpen = { a.onOpenChat(bar.chatId) }, onDismiss = a.onDismissFinish,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            InputBar(
                value = input,
                onValueChange = onInput,
                mode = if (input.text.isBlank()) SendMode.DISABLED else SendMode.SEND,
                onSend = { if (input.text.isNotBlank()) a.onAsk(input.text.trim()) },
                onAttach = {},
                attachEnabled = false,
                showAttach = false,
                placeholder = "영민이에게 물어보기",
                modifier = Modifier.widthIn(max = 720.dp),
            )
        }
    }
}

@Composable
private fun HomeTopBar(title: String, onMenu: () -> Unit, onHistory: () -> Unit, onSettings: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMenu) { Icon(Icons.Outlined.Menu, contentDescription = "메뉴와 대화 목록", tint = c.foregroundNeutralPrimary) }
        Text(title, style = t.title2Bold, color = c.foregroundNeutralPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() })
        IconButton(onClick = onHistory) {
            Icon(Icons.Outlined.Notifications, contentDescription = "알림 기록", tint = c.foregroundNeutralPrimary)
        }
        ThemeToggleButton()
        IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "설정", tint = c.foregroundNeutralPrimary) }
    }
}

internal fun <T> LazyListScope.groupedRows(rows: List<T>, key: (T) -> String, content: @Composable (T) -> Unit) {
    itemsIndexed(rows, key = { _, row -> key(row) }) { index, row ->
        val top = if (index == 0) 16.dp else 0.dp
        val bottom = if (index == rows.lastIndex) 16.dp else 0.dp
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
                .background(DesignSystemTheme.colors.surfaceNeutralSecondary),
        ) {
            if (index > 0) HomeDivider()
            content(row)
        }
    }
}

@Composable
private fun HomeDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = DesignSystemTheme.colors.lineNeutralPrimary)
}

@Composable
private fun ConnectCard(onConnect: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary)
            .clickable(role = Role.Button, onClickLabel = kr.snu.etlassistant.etl.School.current.lms("설정에서 eTL 연결하기"), onClick = onConnect)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(HomeLogic.connectHint(kr.snu.etlassistant.etl.School.current), style = t.body2Medium, color = c.foregroundNeutralPrimary)
            Text("지금은 내 마감과 직접 넣은 수업만 보여요", style = t.caption1Regular, color = c.foregroundNeutralSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Text("연결하기", style = t.body2Medium, color = c.foregroundBrandPrimary)
    }
}

/** 대화로 들어가는 곳: 답하는 중·확인을 기다리는 대화, 대화 목록(서랍). */
@Composable
private fun ConversationsCard(ui: HomeUi, a: HomeActions, onChatList: () -> Unit, modifier: Modifier = Modifier) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary).padding(vertical = 4.dp),
    ) {
        for (conv in ui.conversations) {
            val status = if (conv.waiting) "확인을 기다려요" else "답하는 중" + (ui.activity?.takeIf { conv.chatId == ui.currentChatId }?.let { " · $it" } ?: "")
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClickLabel = "대화 열기") { a.onOpenChat(conv.chatId) }
                    .semantics(mergeDescendants = true) { stateDescription = status }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (conv.waiting) Icon(Icons.Outlined.HourglassTop, contentDescription = null, tint = c.foregroundCautionaryPrimary, modifier = Modifier.size(20.dp))
                else Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    WantedCircularProgressIndicator(Modifier.size(18.dp).clearAndSetSemantics { })
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(conv.title, style = t.body1Medium, color = c.foregroundNeutralPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(status, style = t.caption1Regular, color = if (conv.waiting) c.foregroundCautionaryPrimary else c.foregroundNeutralSecondary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.foregroundNeutralTertiary, modifier = Modifier.size(20.dp))
            }
            HomeDivider()
        }
        // 새 대화는 아래 "영민이에게 물어보기"가 열므로 여기 두지 않는다(2026-12-01 사용자 결정). 지난 대화는 서랍 목록으로.
        val last = ui.lastChatTitle?.takeIf { it.isNotBlank() }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClickLabel = "대화 목록 열기", onClick = onChatList)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = c.foregroundBrandPrimary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("대화 목록", style = t.body1Medium, color = c.foregroundNeutralPrimary)
                if (last != null) Text("최근 ‘$last’", style = t.caption1Regular, color = c.foregroundNeutralSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.foregroundNeutralTertiary, modifier = Modifier.size(20.dp))
        }
    }
}

/** 구역 제목. 누르면 그 구역의 전체 화면(48dp 이상, 제목으로 읽힌다). */
@Composable
private fun SectionHeader(title: String, count: Int?, subtitle: String?, actionLabel: String? = null, onClick: (() -> Unit)? = null) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { heading() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // 0개는 아래 빈 안내가 말해 주므로 제목에 붙이지 않는다.
            Text(if (count != null && count > 0) "$title · ${count}개" else title, style = t.headline2Bold, color = c.foregroundNeutralPrimary)
            subtitle?.let { Text(it, style = t.caption1Regular, color = c.foregroundNeutralSecondary) }
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.foregroundNeutralSecondary, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, style = DesignSystemTheme.typography.body2Regular, color = DesignSystemTheme.colors.foregroundNeutralSecondary,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
}

/** Moodle 학교의 공지 세션이 끝났을 때: 안내 한 줄과 다시 로그인 버튼. */
@Composable
private fun NoticeLoginLine(onLogin: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("공지를 보려면 다시 로그인해 주세요", style = DesignSystemTheme.typography.body2Regular,
            color = DesignSystemTheme.colors.foregroundNeutralSecondary, modifier = Modifier.weight(1f))
        WantedTextButton(text = "다시 로그인", onClick = onLogin)
    }
}

@Composable
private fun MoreLine(count: Int, onClick: () -> Unit, label: String = "내 일정에서 보기") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        WantedTextButton(text = "외 ${count}개 · $label", onClick = onClick,
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "외 ${count}개, $label"; role = Role.Button })
    }
}

/** 오늘 수업 한 줄. 지금·다음 수업은 브랜드 바탕, 휴강은 흐리게 줄을 긋고 "휴강" 표시. */
@Composable
private fun ClassRowCard(item: HomeLogic.ClassItem) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val cancelled = item.state == HomeLogic.ClassState.CANCELLED
    val dim = cancelled || item.state == HomeLogic.ClassState.DONE
    val badge = HomeLogic.classBadge(item.state)
    val detail = listOfNotNull(item.room, if (item.kind == "보강") "보강" else null, item.note).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth()
            .then(if (item.highlighted) Modifier.background(c.surfaceBrandSubtle) else Modifier)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull("${item.start}부터 ${item.end}까지", item.course, detail.ifEmpty { null }, badge).joinToString(", ")
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.widthIn(min = 56.dp)) {
            Text(item.start, style = t.body1Bold, color = if (dim) c.foregroundNeutralTertiary else c.foregroundNeutralPrimary)
            Text(item.end, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.course, style = t.body1Medium, color = if (dim) c.foregroundNeutralTertiary else c.foregroundNeutralPrimary,
                textDecoration = if (cancelled) TextDecoration.LineThrough else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = t.caption1Regular, color = c.foregroundNeutralSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        badge?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = t.caption1Bold,
                color = when { cancelled -> c.foregroundNegativePrimary; else -> c.foregroundBrandPrimary },
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.backgroundNeutralPrimary).padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

/** 새 공지 한 줄: 종류 표시(시험·과제·동영상 강의·보강·휴강) + 과목 · 날짜 + 제목. 누르면 eTL에서 연다. */
@Composable
private fun NoticeRowCard(n: HomeLogic.Notice, onClick: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val exam = n.category == Queries.AnnCategory.EXAM
    Row(
        Modifier.fillMaxWidth()
            .then(if (n.url != null) Modifier.clickable(role = Role.Button, onClickLabel = kr.snu.etlassistant.etl.School.current.lms("eTL에서 열기"), onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                n.category?.let { cat ->
                    Text(cat.label, style = t.caption1Bold,
                        color = if (exam) c.foregroundCautionaryPrimary else c.foregroundBrandPrimary,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (exam) c.surfaceCautionaryPrimary else c.backgroundNeutralPrimary)
                            .padding(horizontal = 6.dp, vertical = 1.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(n.course + " · " + NoticeText.dateLabel(n.postedAt).substringBefore(' '), style = t.caption1Regular,
                    color = c.foregroundNeutralSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            Text(n.title, style = t.body1Medium, color = c.foregroundNeutralPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (n.url != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.foregroundNeutralTertiary,
            modifier = Modifier.padding(start = 8.dp).size(20.dp))
    }
}

@Composable
private fun MealPlaceCard(p: HomeLogic.MealPlace) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(p.name, style = t.body1Bold, color = c.foregroundNeutralPrimary)
        p.hours?.let { Text("운영 $it", style = t.caption1Regular, color = c.foregroundNeutralSecondary) }
        if (p.items.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(p.items.joinToString(" · "), style = t.body2Regular, color = c.foregroundNeutralPrimary)
        }
    }
}

/** 상단 바로가기: 내 일정 · 시간표 · 학식 · 성적 통계. */
@Composable
private fun Shortcuts(a: HomeActions) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShortcutTile(Icons.AutoMirrored.Outlined.EventNote, "내 일정", a.onMyDeadlines, Modifier.weight(1f))
        ShortcutTile(Icons.Outlined.CalendarViewWeek, "시간표", a.onTimetable, Modifier.weight(1f))
        if (kr.snu.etlassistant.etl.School.current.meal) ShortcutTile(Icons.Outlined.Restaurant, "학식", { a.onMeal(null) }, Modifier.weight(1f))
        ShortcutTile(Icons.Outlined.BarChart, "성적 통계", a.onScoreStats, Modifier.weight(1f))
    }
}

@Composable
private fun ShortcutTile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(
        modifier.heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c.foregroundBrandPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = t.caption1Medium, color = c.foregroundNeutralPrimary, textAlign = TextAlign.Center, maxLines = 2)
    }
}

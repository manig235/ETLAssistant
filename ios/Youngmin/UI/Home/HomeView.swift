import ChatKit
import ETLKit
import NotifyKit
import SwiftUI

/// 홈(Kotlin `HomeScreen`, 2026-12-01): 앱을 열면 대화 앞에 보이는 화면. 채팅 화면(`ChatView`) 안의 한 자리라
/// 홈으로 가도 대화·입력창 초안·보낼 첨부·답변·쓰기 확인 요청이 그대로 남는다.
/// 위→아래: 상단바 → (확인 기다림 배너) → 날짜 머리("마지막 업데이트") → eTL 연결 안내 → `HomeLogic.sections` 순서의 구역 →
/// (답변 끝 막대) → "영민이에게 물어보기"(보내면 새 대화를 열고 보낸다).
struct HomeView: View {
    @Bindable var controller: ChatController
    @Bindable var model: HomeModel
    var focused: FocusState<Bool>.Binding
    /// regular 폭(iPad)에서는 옆 대화 목록 숨기기/보이기 버튼이 된다.
    var menuSymbol = "line.3.horizontal"
    var menuLabel = "대화 목록"
    let onMenu: () -> Void
    /// "대화 목록 보기": 아이폰은 서랍, 넓은 화면은 옆 목록을 보인다.
    let onChatList: () -> Void
    let onSettings: () -> Void
    /// 홈 위로 화면을 연다(내 일정·시간표·학식·알림 기록).
    let navigate: (AppRoute) -> Void
    /// "등록할 공지 N개" 칩.
    let onPendingNotices: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    /// Moodle 학교의 공지용 다시 로그인 시트.
    @State private var noticeLoginSheet = false

    var body: some View {
        VStack(spacing: 0) {
            topBar
            if let waiting = controller.approvalElsewhere {
                // 확인을 기다리는 대화: 누르면 그 대화로 가서 확인 창이 뜬다.
                ChatBanner(spec: BannerSpec(HomeLogic.APPROVAL_WAITING, .openChat), onTap: { openChat(waiting) }, onDismiss: {})
                    .ymReadableWidth(YMLayout.chatWidth)
            }
            if let home = model.home {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 8) {
                        heading(home)
                        if home.connectHint { connectCard }
                        // 구역 순서는 HomeLogic.sections: 마감 → 대화 → 오늘 수업 → 공지 → 학식 → 바로가기.
                        ForEach(HomeLogic.sections(home), id: \.self) { section in
                            sectionView(section, home)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 4)
                    .padding(.bottom, 16)
                    .ymReadableWidth(YMLayout.formWidth)
                }
                .scrollDismissesKeyboard(.interactively)
                .accessibilityIdentifier("home-screen")
            } else {
                // 저장소를 읽는 동안(아주 짧다) 빈 바탕만 둔다(토큰 없음 안내가 잠깐 비치지 않게).
                Spacer(minLength: 0)
            }
            if let bar = controller.finishBar {
                ChatFinishBar(text: bar.text, onOpen: {
                    controller.finishBar = nil
                    openChat(bar.chatId)
                }, onDismiss: { controller.finishBar = nil })
                .ymReadableWidth(YMLayout.chatWidth)
                .task(id: bar.id) {
                    try? await Task.sleep(nanoseconds: 8_000_000_000)
                    if controller.finishBar?.id == bar.id { controller.finishBar = nil }
                }
            }
            askBar
                .ymReadableWidth(YMLayout.chatWidth)
        }
        .background(YMColor.background.ignoresSafeArea())
        .onAppear {
            controller.refreshConversations()
            model.reload()
            // 화면 없이 뒤에서 뜬 실행(백그라운드 갱신)에서는 받지 않는다: Moodle 공지는 웹 세션을 쓰고 화면이 보일 때만 읽는다.
            if scenePhase != .background { model.refreshIfStale() }
        }
        .task {
            // 홈이 보이는 동안 30초마다 시각을 올리고 저장소를 다시 읽는다(뒤의 확인 작업이 바꾼 값, "내 일정"과 같은 주기).
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                if Task.isCancelled { break }
                model.reload()
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                model.reload()
                model.refreshIfStale()
            }
        }
        // 답하는 대화가 바뀌면 "진행 중인 대화"의 제목을 다시 읽는다.
        .onChange(of: controller.runningChats) { _, _ in controller.refreshConversations() }
        .onReceive(NotificationCenter.default.publisher(for: .pendingNoticesChanged)) { _ in model.reload() }
        .sheet(isPresented: $noticeLoginSheet) {
            MoodleLoginSheet { outcome in
                if case .connected = outcome { model.noticeLoginFinished() }
            }
        }
    }

    private func openChat(_ id: String) {
        controller.showChat()
        controller.openConversation(id)
    }

    // MARK: 상단바

    private var topBar: some View {
        HStack(spacing: 0) {
            iconButton(menuSymbol, menuLabel, action: onMenu)
                .accessibilityIdentifier("chat-menu")
            // 제목은 설정 → 앱 꾸미기에서 바꿀 수 있다(채팅 화면과 같음).
            Text(AppLookStore.shared.chatTitle)
                .font(YMFont.title2Bold)
                .foregroundStyle(YMColor.label)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
            if model.loading {
                ProgressView()
                    .tint(YMColor.brandPrimary)
                    .frame(width: 48, height: 48)
                    .accessibilityLabel(School.current.lms("eTL에서 새로 받는 중"))
            } else if model.home.map({ $0.takenAt != nil || $0.showNotices }) == true {
                iconButton("arrow.clockwise", School.current.lms("eTL 정보 새로 받기"), tint: YMColor.labelSecondary) { model.refresh() }
            }
            iconButton("gearshape", "설정", action: onSettings)
        }
        .padding(.leading, 4)
        .padding(.trailing, 8)
        .frame(height: 56)
    }

    private func iconButton(_ symbol: String, _ label: String, tint: Color = YMColor.label, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 20))
                .foregroundStyle(tint)
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(YMPressStyle())
        .accessibilityLabel(label)
    }

    // MARK: 날짜 머리·연결 안내

    /// "오늘의 학습" · 날짜 · "마지막 업데이트: 14:05"(홈에 쓴 eTL 정보를 받은 시각).
    private func heading(_ home: HomeLogic.Home) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("오늘의 학습")
                .font(YMFont.caption1Medium)
                .foregroundStyle(YMColor.labelSecondary)
            Text(home.dateLabel)
                .font(YMFont.title1Bold)
                .foregroundStyle(YMColor.label)
                .accessibilityAddTraits(.isHeader)
            if let line = HomeLogic.lastUpdated(home, model.now, loading: model.loading) {
                Text(line)
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.labelSecondary)
            }
            if let e = model.error {
                Text(e)
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.negativeForeground)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
    }

    private var connectCard: some View {
        Button(action: onSettings) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(School.current.lms(HomeLogic.CONNECT_HINT))
                        .font(YMFont.body2Medium)
                        .foregroundStyle(YMColor.label)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("지금은 내 마감과 직접 넣은 수업만 보여요")
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Text("연결하기")
                    .font(YMFont.body2Medium)
                    .foregroundStyle(YMColor.brandPrimary)
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(YMPressStyle())
        .accessibilityHint(School.current.lms("설정에서 eTL 연결하기"))
    }

    // MARK: 구역

    @ViewBuilder
    private func sectionView(_ section: HomeLogic.Section, _ home: HomeLogic.Home) -> some View {
        switch section {
        case .URGENT:
            // 24시간 안 마감은 있을 때만 따로 보인다(없으면 아래 "앞으로 7일 마감" 하나로 충분하다).
            SectionHeader(title: "24시간 안 마감", count: home.urgent.count, subtitle: nil, hint: "내 일정 열기") { navigate(.mySchedule) }
            rows(home.urgent)
            if home.urgent.count > HomeLogic.MAX_ROWS { MoreLine(count: home.urgent.count - HomeLogic.MAX_ROWS) { navigate(.mySchedule) } }
        case .WEEK:
            let range = "\(Agenda.dateLabel(home.today))~\(Agenda.dateLabel(home.today.plusDays(6)))"
            SectionHeader(title: "앞으로 7일 마감", count: home.week.count, subtitle: home.urgent.isEmpty ? range : "\(range) · 24시간 안 제외",
                          hint: "내 일정 열기") { navigate(.mySchedule) }
            if home.week.isEmpty {
                EmptyLine(text: home.urgent.isEmpty ? "앞으로 7일 안에 남은 마감이 없어요" : "그 밖에 7일 안에 남은 마감이 없어요")
            }
            rows(home.week)
            if home.week.count > HomeLogic.MAX_ROWS { MoreLine(count: home.week.count - HomeLogic.MAX_ROWS) { navigate(.mySchedule) } }
        case .OVERDUE:
            Button { navigate(.mySchedule) } label: {
                HStack(spacing: 0) {
                    Text("마감 지난 미완료 항목 \(home.overdue)개")
                        .font(YMFont.body2Medium)
                        .foregroundStyle(YMColor.negativeForeground)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(YMColor.labelTertiary)
                }
                .padding(.horizontal, 8)
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(YMRowPressStyle())
            .accessibilityHint("내 일정 열기")
        case .EXAMS:
            SectionHeader(title: "다가오는 시험", count: home.exams.count, subtitle: "7일 안", hint: "내 일정 열기") { navigate(.mySchedule) }
            rows(home.exams)
        case .CONVERSATIONS:
            // 마감 구역과 떨어져 보이게 위에 조금 더 띄운다(다른 구역은 제목 줄이 띄운다).
            conversationsCard
                .padding(.top, 12)
            if controller.pendingNoticeCount > 0 || controller.gradePendingCount > 0 {
                YMFlowLayout(spacing: 8, lineSpacing: 8) {
                    if controller.pendingNoticeCount > 0 {
                        YMChip("등록할 공지 \(controller.pendingNoticeCount)개", action: onPendingNotices)
                            .accessibilityLabel("등록 안 한 공지 \(controller.pendingNoticeCount)개 보기")
                    }
                    if controller.gradePendingCount > 0 {
                        YMChip("내 점수 확인할 성적 파일 \(controller.gradePendingCount)개") { navigate(.scoreStatsResolve("first")) }
                            .accessibilityLabel("내 점수 확인할 성적 파일 \(controller.gradePendingCount)개 보기")
                    }
                }
            }
        case .CLASSES:
            if let classes = home.classes {
                SectionHeader(title: "오늘 수업", count: classes.filter { $0.state != .CANCELLED }.count, subtitle: nil, hint: "시간표 열기") {
                    navigate(.timetable)
                }
                if classes.isEmpty { EmptyLine(text: "오늘은 수업이 없어요") }
                ForEach(Array(classes.enumerated()), id: \.offset) { _, item in ClassRowCard(item: item) }
            }
        case .NOTICES:
            SectionHeader(title: "새 공지", count: home.notices.count, subtitle: "최근 7일", hint: "알림 기록 열기") { navigate(.notifyHistory) }
            if model.noticeLogin {
                // Moodle 학교의 공지 세션이 끝났을 때: 안내 한 줄과 다시 로그인 버튼.
                HStack(spacing: 8) {
                    Text("공지를 보려면 다시 로그인해 주세요")
                        .font(YMFont.body2Regular)
                        .foregroundStyle(YMColor.labelSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    YMTextButton("다시 로그인") { noticeLoginSheet = true }
                        .accessibilityIdentifier("home-notice-login")
                }
                .padding(.leading, 8)
            }
            if home.notices.isEmpty && !model.noticeLogin { EmptyLine(text: "최근 7일 동안 받아 둔 새 공지가 없어요") }
            ForEach(Array(home.notices.prefix(HomeLogic.MAX_NOTICES)), id: \.id) { n in
                NoticeRowCard(notice: n) { SchedLinks.openEtl(n.url) }
            }
            if home.notices.count > HomeLogic.MAX_NOTICES {
                MoreLine(count: home.notices.count - HomeLogic.MAX_NOTICES, label: "알림 기록에서 보기") { navigate(.notifyHistory) }
            }
        case .MEAL:
            if let meal = home.meal, School.current.meal {
                // 학식 제목 아래에는 부제를 두지 않는다(끼니 이름이 곧 제목).
                SectionHeader(title: "\(meal.dayLabel) \(meal.meal.label)", count: nil, subtitle: nil, hint: "학식 열기") { openMeal(meal) }
                ForEach(meal.places, id: \.id) { MealPlaceCard(place: $0) }
                if meal.more > 0 { MoreLine(count: meal.more, label: "학식에서 보기") { openMeal(meal) } }
            }
        case .SHORTCUTS:
            shortcuts
        }
    }

    @ViewBuilder
    private func rows(_ list: [Agenda.Row]) -> some View {
        ForEach(Array(list.prefix(HomeLogic.MAX_ROWS)), id: \.id) { r in
            HomeAgendaRow(r: r, now: model.now) { openRow(r) }
        }
    }

    /// 내 마감·시험은 내 일정에서 그 항목의 창을 연다(위젯·알림과 같은 길). eTL 과제는 LearningX/eTL에서 연다.
    private func openRow(_ r: Agenda.Row) {
        if let mine = r.mine {
            navigate(.myScheduleItem(MyDeadlines.itemId(mine)))
        } else if let url = r.url {
            SchedLinks.openEtl(url)
        }
    }

    private func openMeal(_ meal: HomeLogic.MealCard?) {
        if let meal { navigate(.mealMenuAt(meal.date.iso, meal.meal.rawValue)) } else { navigate(.mealMenu) }
    }

    // MARK: 대화

    /// 대화로 들어가는 곳: 답하는 중·확인을 기다리는 대화, 대화 목록 보기(서랍). 새 대화는 아래 "영민이에게 물어보기"가 연다.
    private var conversationsCard: some View {
        let titles = Dictionary(controller.conversations.map { ($0.id, $0.title) }, uniquingKeysWith: { first, _ in first })
        let list = HomeLogic.conversations(running: controller.runningOrder, waiting: controller.approvalChats, titles: titles)
        let last = controller.conversations.first { $0.id == controller.chatId }?.title.trimmingCharacters(in: .whitespacesAndNewlines)
        return VStack(spacing: 0) {
            ForEach(list, id: \.chatId) { conv in
                let status = conv.waiting ? "확인을 기다려요" : "답하는 중" + (controller.activities[conv.chatId].map { " · \($0)" } ?? "")
                Button { openChat(conv.chatId) } label: {
                    HStack(spacing: 12) {
                        Group {
                            if conv.waiting {
                                Image(systemName: "hourglass")
                                    .font(.system(size: 17))
                                    .foregroundStyle(YMColor.cautionaryForeground)
                            } else {
                                ProgressView().controlSize(.small)
                            }
                        }
                        .frame(width: 20, height: 20)
                        .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(conv.title)
                                .font(YMFont.body1Medium)
                                .foregroundStyle(YMColor.label)
                                .lineLimit(1)
                            Text(status)
                                .font(YMFont.caption1Regular)
                                .foregroundStyle(conv.waiting ? YMColor.cautionaryForeground : YMColor.labelSecondary)
                                .lineLimit(2)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        chevron
                    }
                    .multilineTextAlignment(.leading)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .frame(minHeight: 56)
                    .contentShape(Rectangle())
                }
                .buttonStyle(YMRowPressStyle(cornerRadius: 16))
                .accessibilityElement(children: .combine)
                .accessibilityValue(status)
                .accessibilityHint("대화 열기")
            }
            Button(action: onChatList) {
                HStack(spacing: 12) {
                    Image(systemName: "bubble.left")
                        .font(.system(size: 17))
                        .foregroundStyle(YMColor.brandPrimary)
                        .frame(width: 20, height: 20)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("대화 목록 보기")
                            .font(YMFont.body1Medium)
                            .foregroundStyle(YMColor.label)
                        if let last, !last.isEmpty {
                            Text("최근 ‘\(last)’")
                                .font(YMFont.caption1Regular)
                                .foregroundStyle(YMColor.labelSecondary)
                                .lineLimit(1)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    chevron
                }
                .multilineTextAlignment(.leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .frame(minHeight: 56)
                .contentShape(Rectangle())
            }
            .buttonStyle(YMRowPressStyle(cornerRadius: 16))
            .accessibilityElement(children: .combine)
            .accessibilityHint("대화 목록 열기")
        }
        .padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
    }

    private var chevron: some View {
        Image(systemName: "chevron.right")
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(YMColor.labelTertiary)
            .accessibilityHidden(true)
    }

    // MARK: 바로가기

    /// 아래 바로가기: 내 일정 · 시간표 · 학식 · 성적 통계(Android와 같음) · 알림 기록(iOS는 알림 기록 바로가기를 남긴다).
    private var shortcuts: some View {
        HStack(spacing: 8) {
            ShortcutTile(icon: "note.text", label: "내 일정") { navigate(.mySchedule) }
            ShortcutTile(icon: "calendar", label: "시간표") { navigate(.timetable) }
            if School.current.meal { ShortcutTile(icon: "fork.knife", label: "학식") { openMeal(nil) } }
            ShortcutTile(icon: "chart.bar", label: "성적 통계") { navigate(.scoreStats) }
            ShortcutTile(icon: "bell", label: "알림 기록") { navigate(.notifyHistory) }
        }
        .padding(.top, 16)
    }

    // MARK: 물어보기

    /// "영민이에게 물어보기": 첨부 없이 글만. 보내면 새 대화를 열고 그 글을 보낸다.
    private var askBar: some View {
        let canSend = !model.ask.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return HStack(alignment: .bottom, spacing: 0) {
            // 보낸 뒤 홈이 닫히면서 키보드가 조합 중이던 한글을 늦게 확정해 지운 입력창을 되살린다: 홈이 아닐 때 온 값은 버린다.
            TextField("", text: Binding(get: { model.ask }, set: { if controller.homeShown { model.ask = $0 } }), prompt: Text("영민이에게 물어보기").foregroundStyle(YMColor.labelQuaternary), axis: .vertical)
                .font(YMFont.body1Regular)
                .foregroundStyle(YMColor.label)
                .tint(YMColor.brandPrimary)
                .lineLimit(1...5)
                .textInputAutocapitalization(.sentences)
                .focused(focused)
                .accessibilityLabel("영민이에게 물어보기")
                .accessibilityIdentifier("home-ask-input")
                .padding(.leading, 18)
                .padding(.trailing, 8)
                .padding(.vertical, 14)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                let text = model.ask
                model.ask = ""
                focused.wrappedValue = false
                controller.askFromHome(text)
            } label: {
                ZStack {
                    Circle().fill(canSend ? YMColor.brandPrimary : YMColor.disableSurface)
                    Image(systemName: "paperplane")
                        .font(.system(size: 17, weight: .medium))
                        .foregroundStyle(canSend ? Color.white : YMColor.disableForeground)
                }
                .frame(width: 40, height: 40)
            }
            .buttonStyle(YMPressStyle())
            .disabled(!canSend)
            .keyboardShortcut(canSend ? KeyboardShortcut(.return, modifiers: .command) : nil)
            .accessibilityLabel("보내기")
            .padding(6)
        }
        .frame(minHeight: 52)
        .background(RoundedRectangle(cornerRadius: 26).fill(YMColor.surfaceSecondary))
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }
}

// MARK: - 부품

/// 구역 제목. 누르면 그 구역의 전체 화면(48 이상, 제목으로 읽힌다). 0개는 아래 빈 안내가 말하므로 제목에 붙이지 않는다.
private struct SectionHeader: View {
    let title: String
    let count: Int?
    let subtitle: String?
    let hint: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(count.map { $0 > 0 ? "\(title) · \($0)개" : title } ?? title)
                        .font(YMFont.headline2Bold)
                        .foregroundStyle(YMColor.label)
                    if let subtitle {
                        Text(subtitle)
                            .font(YMFont.caption1Regular)
                            .foregroundStyle(YMColor.labelSecondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(YMColor.labelSecondary)
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(YMRowPressStyle())
        .padding(.top, 12)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .accessibilityHint(hint)
    }
}

private struct EmptyLine: View {
    let text: String
    var body: some View {
        Text(text)
            .font(YMFont.body2Regular)
            .foregroundStyle(YMColor.labelSecondary)
            .padding(.horizontal, 8)
            .padding(.vertical, 8)
    }
}

/// "외 N개 · 내 일정에서 보기".
private struct MoreLine: View {
    let count: Int
    var label = "내 일정에서 보기"
    let action: () -> Void
    var body: some View {
        HStack {
            Spacer(minLength: 0)
            YMTextButton("외 \(count)개 · \(label)", action: action)
                .accessibilityLabel("외 \(count)개, \(label)")
        }
    }
}

/// 홈의 마감·시험 한 줄(Kotlin `AgendaRow(compact = true)`): 내 일정과 같은 모양에서 오른쪽 버튼과 완료 체크를 빼고 누르기만 한다.
private struct HomeAgendaRow: View {
    let r: Agenda.Row
    let now: Date
    let onClick: () -> Void

    private var clickable: Bool { r.mine != nil || r.url != nil }

    var body: some View {
        Button(action: onClick) {
            HStack(spacing: 0) {
                icon
                    .frame(width: 48, height: 48)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        if r.kind == .EXAM {
                            Text("시험")
                                .font(YMFont.caption1Bold)
                                .foregroundStyle(YMColor.cautionaryForeground)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(RoundedRectangle(cornerRadius: 6).fill(YMColor.cautionarySurface))
                        }
                        Text(r.title)
                            .font(YMFont.body1Medium)
                            .foregroundStyle(YMColor.label)
                            .lineLimit(2)
                    }
                    Text([Agenda.whenLabel(r, now), r.subtitle].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(r.overdue ? YMColor.negativeForeground : YMColor.labelSecondary)
                        .lineLimit(3)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
                if clickable {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(YMColor.labelTertiary)
                        .padding(.trailing, 12)
                        .accessibilityHidden(true)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 4)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(YMPressStyle())
        .disabled(!clickable)
        .accessibilityElement(children: .combine)
        .accessibilityHint(r.mine != nil ? "내 일정에서 열기" : School.current.lms("eTL에서 열기"))
    }

    @ViewBuilder
    private var icon: some View {
        switch r.kind {
        case .MINE:
            Image(systemName: "calendar")
                .font(.system(size: 21))
                .foregroundStyle(YMColor.labelSecondary)
                .accessibilityLabel("내 마감")
        case .ASSIGNMENT:
            Image(systemName: "doc.text")
                .font(.system(size: 21))
                .foregroundStyle(YMColor.brandPrimary)
                .accessibilityHidden(true)
        case .EXAM:
            Image(systemName: "square.and.pencil")
                .font(.system(size: 21))
                .foregroundStyle(YMColor.cautionaryForeground)
                .accessibilityHidden(true)
        case .CALENDAR:
            Image(systemName: "calendar")
                .font(.system(size: 21))
                .foregroundStyle(YMColor.labelSecondary)
                .accessibilityHidden(true)
        }
    }
}

/// 오늘 수업 한 줄. 지금·다음 수업은 브랜드 바탕, 휴강은 흐리게 줄을 긋고 "휴강" 표시.
private struct ClassRowCard: View {
    let item: HomeLogic.ClassItem

    var body: some View {
        let cancelled = item.state == .CANCELLED
        let dim = cancelled || item.state == .DONE
        let badge = HomeLogic.classBadge(item.state)
        let detailParts: [String?] = [item.room, item.kind == "보강" ? "보강" : nil, item.note]
        let detail = detailParts.compactMap { $0 }.joined(separator: " · ")
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 0) {
                Text(item.start)
                    .font(YMFont.body1Bold)
                    .foregroundStyle(dim ? YMColor.labelTertiary : YMColor.label)
                Text(item.end)
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.labelTertiary)
            }
            .frame(minWidth: 56, alignment: .leading)
            VStack(alignment: .leading, spacing: 2) {
                Text(item.course)
                    .font(YMFont.body1Medium)
                    .foregroundStyle(dim ? YMColor.labelTertiary : YMColor.label)
                    .strikethrough(cancelled)
                    .lineLimit(2)
                if !detail.isEmpty {
                    Text(detail)
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelSecondary)
                        .lineLimit(2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let badge {
                Text(badge)
                    .font(YMFont.caption1Bold)
                    .foregroundStyle(cancelled ? YMColor.negativeForeground : YMColor.brandPrimary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(RoundedRectangle(cornerRadius: 6).fill(YMColor.background))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16).fill(item.highlighted ? YMColor.brandSubtle : YMColor.surfaceSecondary))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken(detail: detail, badge: badge))
    }

    private func spoken(detail: String, badge: String?) -> String {
        let parts: [String?] = ["\(item.start)부터 \(item.end)까지", item.course, detail.isEmpty ? nil : detail, badge]
        return parts.compactMap { $0 }.joined(separator: ", ")
    }
}

/// 새 공지 한 줄: 종류 표시(시험·과제·동영상 강의·보강·휴강) + 과목 · 날짜 + 제목. 누르면 eTL에서 연다(eTL 주소가 있을 때만).
private struct NoticeRowCard: View {
    let notice: HomeLogic.Notice
    let onClick: () -> Void

    var body: some View {
        let exam = notice.category == .EXAM
        let day = NoticeText.dateLabel(notice.postedAt).split(separator: " ").first.map(String.init) ?? ""
        Button(action: onClick) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        if let cat = notice.category {
                            Text(cat.label)
                                .font(YMFont.caption1Bold)
                                .foregroundStyle(exam ? YMColor.cautionaryForeground : YMColor.brandPrimary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(RoundedRectangle(cornerRadius: 6).fill(exam ? YMColor.cautionarySurface : YMColor.background))
                        }
                        Text(notice.course + " · " + day)
                            .font(YMFont.caption1Regular)
                            .foregroundStyle(YMColor.labelSecondary)
                            .lineLimit(1)
                    }
                    Text(notice.title)
                        .font(YMFont.body1Medium)
                        .foregroundStyle(YMColor.label)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if notice.url != nil {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(YMColor.labelTertiary)
                        .accessibilityHidden(true)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(YMPressStyle())
        .disabled(notice.url == nil)
        .accessibilityElement(children: .combine)
        .accessibilityHint(notice.url != nil ? School.current.lms("eTL에서 열기") : "")
    }
}

private struct MealPlaceCard: View {
    let place: HomeLogic.MealPlace

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(place.name)
                .font(YMFont.body1Bold)
                .foregroundStyle(YMColor.label)
            if let hours = place.hours {
                Text("운영 \(hours)")
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.labelSecondary)
            }
            if !place.items.isEmpty {
                Text(place.items.joined(separator: " · "))
                    .font(YMFont.body2Regular)
                    .foregroundStyle(YMColor.label)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
        .accessibilityElement(children: .combine)
    }
}

private struct ShortcutTile: View {
    let icon: String
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 20))
                    .foregroundStyle(YMColor.brandPrimary)
                Text(label)
                    .font(YMFont.caption1Medium)
                    .foregroundStyle(YMColor.label)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 72)
            .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(YMPressStyle())
        .accessibilityLabel(label)
    }
}

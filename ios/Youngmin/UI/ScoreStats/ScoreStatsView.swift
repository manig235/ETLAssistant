import ETLKit
import NotifyKit
import QuickLook
import SwiftUI
import UniformTypeIdentifiers

/// 성적 통계(Kotlin `ScoreStatsActivity`, 서랍·홈 → 성적 통계). 과목별로 저장된 점수 분포와 내 점수 위치 어림을 보이고 지울 수 있게 한다.
/// eTL 분포는 확인·이 화면의 새로 고침(과제 목록 GET) 때, 공지·게시판 성적 글의 분포와 성적 파일은 기기 안에서 읽어 모은다.
/// 숨긴 과목(과목별 알림 → 숨기기)은 빼고 보인다. 이 폰에만 저장된다.
///
/// - Parameter resolveKey: 열자마자 내 점수 찾기 창을 띄울 보류 항목(채팅·홈의 칩은 "first" = 첫 항목).
struct ScoreStatsView: View {
    var resolveKey: String?

    @State private var model = ScoreStatsModel()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(AppState.self) private var app

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SchedTopBar(title: "성적 통계", onBack: { dismiss() }) {
                SchedIconButton(systemName: "plus", label: "파일 올려 분석", tint: YMColor.brandPrimary, size: 24) { model.startUpload() }
                if model.loading {
                    ProgressView().controlSize(.small).frame(width: 48, height: 48)
                } else {
                    SchedIconButton(systemName: "arrow.clockwise", label: "새로 받기") { model.refresh() }
                }
            }
            Text("시험·과제 점수 분포로 내 점수가 어디쯤인지 어림해요. 학생별 점수가 든 성적 파일에서 내 행을 찾으면 정확한 등수를 보여 줘요. 이 폰에만 저장돼요.")
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 24)
                .frame(maxWidth: .infinity, alignment: .leading)
                .ymReadableWidth()
            Spacer().frame(height: 12)
            ScoreCourseChips(courses: model.courses, selected: model.course) { model.course = $0 }
            if model.needsId { StudentIdLine { model.saveId($0) } }
            if model.rows.isEmpty && model.pending.isEmpty && model.course == ScoreSummary.ALL {
                emptyAll
            } else {
                content
            }
        }
        .background(YMColor.background.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .onAppear { model.onAppear(resolveKey: resolveKey) }
        .onChange(of: scenePhase) { _, phase in if phase == .active { model.reload() } }
        .sheet(item: $model.editing) { r in
            MyScoreSheet(row: r, onCancel: { model.editing = nil }, onSave: { my, pts in
                model.setScore(r, my, pts)
                model.editing = nil
            })
        }
        .sheet(item: $model.resolving) { p in
            GradeResolveSheet(model: model, subtitle: "\(ScoreStatsText.shortCourse(p.source.courseName)) · \(p.file.name)",
                              hint: ScoreStatsText.pendingHint,
                              onFind: { model.findPending(p, id: $0, name: $1) }, onChoose: { model.choosePending(p, $0) },
                              onNone: { model.dismissPending(p) }, onClose: { model.resolving = nil })
        }
        .sheet(item: $model.upload) { u in
            if let hint = u.resolveHint, let t = u.tables {
                // 직접 올린 파일: 다시 받을 곳이 없어 메모리의 표로 맞춰 본다. 닫으면 표는 버린다(분포는 이미 저장됨).
                GradeResolveSheet(model: model, subtitle: "\(ScoreStatsText.shortCourse(u.course.name)) · \(u.name)", hint: hint,
                                  onFind: { model.findUpload(t, id: $0, name: $1) }, onChoose: { model.chooseUpload(t, $0) },
                                  onNone: { model.upload = nil }, onClose: { model.upload = nil })
            } else {
                ScoreUploadSheet(upload: u, onAI: { model.sendToAI(app) }, onClose: { model.upload = nil })
            }
        }
        .alert("이 통계를 지울까요?", isPresented: deleteBinding, presenting: model.deleting) { r in
            Button("취소", role: .cancel) { model.deleting = nil }
            Button("지우기", role: .destructive) {
                model.delete(r)
                model.deleting = nil
            }
        } message: { r in
            Text("\(r.entry.title) 통계를 이 폰에서 지워요." + (r.sources.contains(.ETL) ? School.current.lms(" eTL에서 온 통계는 다시 받아 오지 않아요.") : ""))
        }
        .confirmationDialog("어느 과목 성적인가요?", isPresented: $model.choosingCourse, titleVisibility: .visible) {
            ForEach(model.courses, id: \.key) { c in
                Button(ScoreStatsText.shortCourse(c.name)) { model.pick(c) }
            }
            Button("취소", role: .cancel) {}
        } message: {
            if model.courses.isEmpty { Text(School.current.lms("아는 과목이 없어요. eTL에 연결하거나 시간표에 수업을 추가하면 고를 수 있어요.")) }
        }
        .fileImporter(isPresented: $model.importing,
                      allowedContentTypes: Self.uploadTypes,
                      allowsMultipleSelection: false) { result in
            model.picked(result)
        }
        .quickLookPreview($model.previewURL)
    }

    /// 올릴 수 있는 형식(Android `PICKER_TYPES`): 엑셀·CSV(폰에서 읽음), 사진·PDF(AI로), 마지막 "모든 형식"으로 그 밖의 파일도.
    private static let uploadTypes: [UTType] = [UTType("org.openxmlformats.spreadsheetml.sheet")].compactMap { $0 } +
        [.spreadsheet, .commaSeparatedText, .tabSeparatedText, .plainText, .image, .pdf, .data]

    private var deleteBinding: Binding<Bool> {
        Binding(get: { model.deleting != nil }, set: { if !$0 { model.deleting = nil } })
    }

    // MARK: 빈 화면

    private var emptyAll: some View {
        VStack(spacing: 8) {
            Text("아직 저장된 성적 통계가 없어요")
                .font(YMFont.body1Medium)
                .foregroundStyle(YMColor.labelSecondary)
            Text(School.current.lms("eTL 점수 분포와 이번 학기 공지·게시판의 성적 통계를 모아요. 그림으로 올라온 통계는 비서에게 \"공지 보고 성적 통계 저장해줘\"라고 해 보세요."))
                .font(YMFont.body2Regular)
                .foregroundStyle(YMColor.labelTertiary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Spacer().frame(height: 8)
            UploadLine(center: true) { model.startUpload() }
        }
        .padding(.horizontal, 32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: 목록

    private var content: some View {
        VStack(alignment: .leading, spacing: 0) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 8) {
                    if model.course == ScoreSummary.ALL {
                        allRows
                    } else {
                        courseRows(model.course)
                    }
                    if model.hiddenCount > 0 {
                        Text("숨긴 과목의 통계 \(model.hiddenCount)개는 빼고 보여요")
                            .font(YMFont.caption1Regular)
                            .foregroundStyle(YMColor.labelTertiary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                    }
                    Spacer().frame(height: 24)
                }
                .padding(.horizontal, 16)
                .ymReadableWidth()
            }
        }
    }

    @ViewBuilder
    private var allRows: some View {
        let groups = groupedRows(model.rows)
        ForEach(groups, id: \.0) { name, list in
            Text(ScoreStatsText.shortCourse(name))
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.labelSecondary)
                .padding(.leading, 8)
                .padding(.top, 8)
                .accessibilityAddTraits(.isHeader)
            ForEach(list, id: \.ids) { r in card(r) }
        }
        let orphan = model.orphanPending
        if !orphan.isEmpty { PendingListView(model: model, pending: orphan, inCard: false) }
    }

    @ViewBuilder
    private func courseRows(_ key: String) -> some View {
        let list = model.rowsOf(key)
        let pending = model.coursePending(key)
        if list.isEmpty && pending.isEmpty {
            emptyCourse
        } else {
            ScoreSummaryCard(summary: ScoreSummary.of(list, pending: pending.count), pending: pending, model: model)
        }
        ForEach(list, id: \.ids) { r in card(r) }
    }

    /// 고른 과목에 아직 통계가 없을 때(eTL에 점수가 없는 과목 등, Kotlin `EmptyCourseCard`).
    private var emptyCourse: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("아직 통계가 없어요")
                .font(YMFont.body1Bold)
                .foregroundStyle(YMColor.label)
                .accessibilityAddTraits(.isHeader)
            Text("교수님이 따로 준 성적 파일이나 사진을 올리면 분포와 내 점수 위치를 정리해 드려요.")
                .font(YMFont.body2Regular)
                .foregroundStyle(YMColor.labelSecondary)
                .fixedSize(horizontal: false, vertical: true)
            UploadLine { model.startUpload() }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
    }

    private func card(_ r: ScoreRow) -> some View {
        ScoreCard(row: r, pending: model.pendingOf(r),
                  onDelete: { model.deleting = r }, onEdit: { model.editing = r },
                  onResolve: { model.openResolve($0) })
    }

    /// 과목 이름별 묶음(과목 이름순, 같은 과목은 최근 것부터: `ScoreStats.rows` 순서 그대로).
    private func groupedRows(_ rows: [ScoreRow]) -> [(String, [ScoreRow])] {
        var order: [String] = []
        var map: [String: [ScoreRow]] = [:]
        for r in rows {
            let name = r.entry.courseName.trimmingCharacters(in: .whitespaces).isEmpty ? "과목 정보 없음" : r.entry.courseName
            if map[name] == nil { order.append(name) }
            map[name, default: []].append(r)
        }
        return order.map { ($0, map[$0] ?? []) }
    }
}

extension ScoreRow: @retroactive Identifiable {
    public var id: String { ids.joined(separator: ",") }
}

extension GradeFilePending: @retroactive Identifiable {
    public var id: String { key }
}

// MARK: - 부품

/// "파일 올려 분석" 버튼과 한 줄 안내.
private struct UploadLine: View {
    var center = false
    let action: () -> Void

    var body: some View {
        VStack(alignment: center ? .center : .leading, spacing: 2) {
            SchedOutlineButton("파일 올려 분석", accessibility: "성적 파일 올려 분석", action: action)
                .padding(.top, 6)
            Text(GradeUpload.HINT)
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelTertiary)
                .multilineTextAlignment(center ? .center : .leading)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// 과목 칩: "전체" + 통계가 있거나 인식한 과목(숨긴 과목 제외). 하나만 고르는 칩이라 접근성에 선택 상태를 알린다.
private struct ScoreCourseChips: View {
    let courses: [ScoreSummary.Course]
    let selected: String
    let onSelect: (String) -> Void

    var body: some View {
        if !courses.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    chip(ScoreSummary.Course(ScoreSummary.ALL, "전체"))
                    ForEach(courses, id: \.key) { chip($0) }
                }
                .padding(.horizontal, 16)
            }
            .padding(.bottom, 8)
        }
    }

    private func chip(_ c: ScoreSummary.Course) -> some View {
        let on = c.key == selected
        return YMChip(c.key == ScoreSummary.ALL ? c.name : ScoreStatsText.shortCourse(c.name), isActive: on) {
            if !on { onSelect(c.key) }
        }
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityValue(on ? "선택됨" : "선택 안 됨")
    }
}

/// eTL이 학번을 주지 않아 성적 파일에서 내 행을 못 찾을 때만 보이는 한 줄.
private struct StudentIdLine: View {
    let onSave: (String) -> Void
    @State private var id = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("학번을 넣으면 성적 파일에서 내 점수를 찾아요")
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
            Text(School.current.lms("이 폰에만 저장되고 eTL 연결을 해제하면 지워져요."))
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelTertiary)
            HStack(spacing: 8) {
                SchedTextField(placeholder: "학번(예: 2023-12345)", text: $id, limit: 14)
                    .onChange(of: id) { _, v in
                        let f = String(v.filter { $0.isNumber || $0 == "-" }.prefix(14))
                        if f != v { id = f }
                    }
                YMTextButton("저장") { if id.filter(\.isNumber).count >= 4 { onSave(id) } }
            }
            .padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
        .ymReadableWidth()
    }
}

/// 통계 한 줄(Kotlin `ScoreCard`): 제목·출처·날짜, 위치, 내 점수, 분포 글, 막대, 내 점수 넣기, 못 찾은 성적 파일, 어림 방법.
private struct ScoreCard: View {
    let row: ScoreRow
    let pending: GradeFilePending?
    let onDelete: () -> Void
    let onEdit: () -> Void
    let onResolve: (GradeFilePending) -> Void

    var body: some View {
        let e = row.entry
        let pos = ScoreStats.position(e.stats, e.myScore)
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .center, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(e.title)
                        .font(YMFont.body1Medium)
                        .foregroundStyle(YMColor.label)
                    Text("\(row.sourceLabel) · \(SchedFormat.myDeadlineLabel(Date(timeIntervalSince1970: Double(e.fetchedAt) / 1000)))")
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelTertiary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                SchedIconButton(systemName: "trash", label: "\(e.title) 통계 지우기", action: onDelete)
            }
            VStack(alignment: .leading, spacing: 0) {
                if let pos {
                    Text(pos.label)
                        .font(YMFont.body1Bold)
                        .foregroundStyle(YMColor.brandPrimary)
                        .padding(.top, 4)
                }
                if let my = e.myScore {
                    Text("내 점수 \(ScoreStats.num(my))" + (e.pointsPossible.map { " / \(ScoreStats.num($0))" } ?? ""))
                        .font(YMFont.body2Medium)
                        .foregroundStyle(YMColor.label)
                }
                Text(ScoreStats.statsText(e.stats))
                    .font(YMFont.body2Regular)
                    .foregroundStyle(YMColor.labelSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 4)
                if let b = ScoreStats.bar(e.stats, e.myScore, e.pointsPossible) {
                    ScoreBarView(bar: b)
                        .padding(.top, 10)
                        .accessibilityElement()
                        .accessibilityLabel([pos?.label, e.myScore.map { "내 점수 \(ScoreStats.num($0))" }, ScoreStats.statsText(e.stats)]
                            .compactMap { $0 }.joined(separator: ", "))
                    HStack {
                        Text("\(ScoreStats.num(b.low))점")
                        Spacer()
                        Text("\(ScoreStats.num(b.high))점")
                    }
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.labelTertiary)
                    .padding(.horizontal, 8)
                    .accessibilityHidden(true)
                    Text(Self.legend(b))
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelTertiary)
                        .padding(.top, 2)
                        .accessibilityHidden(true)
                }
                // 공지·직접·성적 파일 항목은 내 점수를 넣거나 고칠 수 있다(eTL에서 온 점수는 eTL 값 그대로).
                if e.source != .ETL {
                    let label = e.myScore == nil ? "내 점수 넣기" : "내 점수 고치기"
                    YMTextButton(label, action: onEdit)
                        .accessibilityLabel("\(e.title) \(label)")
                }
                if let pending, e.myScore == nil {
                    Text("내 점수를 못 찾았어요")
                        .font(YMFont.body2Medium)
                        .foregroundStyle(YMColor.label)
                        .padding(.top, 6)
                    YMTextButton("학번으로 찾기") { onResolve(pending) }
                        .accessibilityLabel("\(e.title) 성적 파일에서 내 점수 찾기")
                }
                if let note = Self.note(e, pos) {
                    Text(note)
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelTertiary)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 6)
                }
            }
            .padding(.trailing, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.leading, 16)
        .padding(.vertical, 12)
        .padding(.trailing, 4)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
    }

    static func note(_ e: ScoreStatEntry, _ pos: ScorePosition?) -> String? {
        switch pos?.kind {
        case .EXACT: return "성적 파일의 학생별 점수로 센 등수예요(파일은 읽고 바로 지웠어요)."
        case .QUARTILES: return "사분위 사이는 고르게 퍼졌다고 보고 어림했어요."
        case .NORMAL: return "평균과 표준편차만 있어 정규분포로 가정해 어림했어요."
        case .MEAN: return !e.stats.hasQuartiles && e.stats.stddev == nil ? "현재 통계에 사분위·표준편차가 없어 몇 % 인지는 어림하지 않아요." : nil
        case nil: return e.myScore == nil ? "내 점수가 없어 위치는 어림하지 않았어요." : nil
        }
    }

    static func legend(_ b: ScoreStats.Bar) -> String {
        [b.my != nil ? "● 내 점수" : nil, b.mean != nil ? "| 평균" : nil, b.median != nil ? "│ 중앙값" : nil,
         b.q1 != nil && b.q3 != nil ? "▭ Q1~Q3" : nil, b.hasMin && b.hasMax ? "짙은 선 최저~최고" : nil]
            .compactMap { $0 }.joined(separator: "  ")
    }
}

/// 배점 기준 축 위에 실제 최저~최고 구간, 사분위 상자, 중앙값·평균 눈금, 내 점수 점(Kotlin `ScoreBar`).
private struct ScoreBarView: View {
    let bar: ScoreStats.Bar

    var body: some View {
        Canvas { ctx, size in
            let y = size.height / 2
            let pad: CGFloat = 8
            let w = size.width - pad * 2
            func x(_ f: Double) -> CGFloat { pad + w * CGFloat(f) }
            func line(_ a: CGPoint, _ b: CGPoint, _ color: Color, _ width: CGFloat, round: Bool = false) {
                var p = Path()
                p.move(to: a)
                p.addLine(to: b)
                ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: width, lineCap: round ? .round : .butt))
            }
            let track = YMColor.labelTertiary.opacity(0.35)
            let box = YMColor.labelTertiary.opacity(0.6)
            line(CGPoint(x: pad, y: y), CGPoint(x: pad + w, y: y), track, 4, round: true)
            if let mn = bar.min, let mx = bar.max {
                line(CGPoint(x: x(mn), y: y), CGPoint(x: x(mx), y: y), box, 4, round: true)
                for f in [mn, mx] { line(CGPoint(x: x(f), y: y - 5), CGPoint(x: x(f), y: y + 5), box, 1) }
            }
            if let q1 = bar.q1, let q3 = bar.q3 {
                let h: CGFloat = 12
                let rect = CGRect(x: x(q1), y: y - h / 2, width: max(x(q3) - x(q1), 2), height: h)
                ctx.fill(Path(roundedRect: rect, cornerRadius: 3), with: .color(box))
            }
            if let m = bar.median { line(CGPoint(x: x(m), y: y - 6), CGPoint(x: x(m), y: y + 6), YMColor.labelSecondary, 1) }
            if let m = bar.mean { line(CGPoint(x: x(m), y: y - 9), CGPoint(x: x(m), y: y + 9), YMColor.labelSecondary, 2, round: true) }
            if let my = bar.my {
                ctx.fill(Path(ellipseIn: CGRect(x: x(my) - 6, y: y - 6, width: 12, height: 12)), with: .color(YMColor.brandPrimary))
            }
        }
        .frame(height: 22)
    }
}

/// 과목을 골랐을 때 맨 위 요약(Kotlin `SummaryCard`): 항목 수, 평균 대비, 위치 추이, 내 점수 확인할 성적 파일, 파일 올려 분석.
private struct ScoreSummaryCard: View {
    let summary: ScoreSummary.Summary
    let pending: [GradeFilePending]
    let model: ScoreStatsModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("요약 · 항목 \(summary.count)개")
                .font(YMFont.body1Bold)
                .foregroundStyle(YMColor.label)
                .accessibilityAddTraits(.isHeader)
            if !summary.diffs.isEmpty {
                caption("평균 대비")
                body2(summary.diffs.map { "\($0.title) \($0.label)" }.joined(separator: " · "))
            }
            if !summary.trend.isEmpty {
                caption("위치 추이")
                body2(summary.trend.map { "\($0.title) \($0.label)" }.joined(separator: " → "))
                if summary.trend.contains(where: { !$0.exact }) {
                    Text("‘약’이 붙은 값은 분포로 어림한 범위예요.")
                        .font(YMFont.caption1Regular)
                        .foregroundStyle(YMColor.labelTertiary)
                }
            }
            if !pending.isEmpty {
                PendingListView(model: model, pending: pending, inCard: true)
                    .padding(.top, 8)
            }
            UploadLine { model.startUpload() }
                .padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 16).fill(YMColor.surfaceSecondary))
    }

    private func caption(_ s: String) -> some View {
        Text(s)
            .font(YMFont.caption1Regular)
            .foregroundStyle(YMColor.labelTertiary)
            .padding(.top, 8)
    }

    private func body2(_ s: String) -> some View {
        Text(s)
            .font(YMFont.body2Regular)
            .foregroundStyle(YMColor.label)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// 파일 이름을 누르면 폰에 받아 열고, 오른쪽 "내 점수 찾기"는 학번으로 찾는 창을 연다(Kotlin `PendingList`).
private struct PendingListView: View {
    let model: ScoreStatsModel
    let pending: [GradeFilePending]
    let inCard: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("내 점수 확인할 성적 파일 \(pending.count)개")
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelTertiary)
            ForEach(pending, id: \.key) { p in
                let busy = model.opening.contains(p.key)
                HStack(spacing: 8) {
                    Button { model.openFile(p) } label: {
                        Text((inCard ? "" : ScoreStatsText.shortCourse(p.source.courseName) + " · ") + p.file.name)
                            .font(YMFont.body2Medium)
                            .foregroundStyle(YMColor.brandPrimary)
                            .multilineTextAlignment(.leading)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.vertical, 6)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(YMPressStyle())
                    .disabled(busy)
                    .accessibilityLabel("\(p.file.name) 파일 열기")
                    .accessibilityValue(busy ? "받는 중" : "")
                    if busy { ProgressView().controlSize(.small) }
                    YMTextButton("내 점수 찾기") { model.openResolve(p) }
                        .accessibilityLabel("\(p.file.name)에서 내 점수 찾기")
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(inCard ? 0 : 16)
        .background(RoundedRectangle(cornerRadius: 16).fill(inCard ? Color.clear : YMColor.surfaceSecondary))
    }
}

import ETLKit
import NotifyKit
import SwiftUI

/// 내 점수·만점 넣기(Kotlin `MyScoreDialog`). 숫자만, 분포와 같은 기준이어야 한다.
struct MyScoreSheet: View {
    let row: ScoreRow
    let onCancel: () -> Void
    let onSave: (Double?, Double?) -> Void

    @State private var my: String
    @State private var pts: String

    init(row: ScoreRow, onCancel: @escaping () -> Void, onSave: @escaping (Double?, Double?) -> Void) {
        self.row = row
        self.onCancel = onCancel
        self.onSave = onSave
        _my = State(initialValue: row.entry.myScore.map(ScoreStats.num) ?? "")
        _pts = State(initialValue: row.entry.pointsPossible.map(ScoreStats.num) ?? "")
    }

    private static func value(_ s: String) -> Double? {
        let t = s.trimmingCharacters(in: .whitespaces)
        return t.isEmpty ? nil : Double(t)
    }

    private var error: String? {
        let bad = (!my.trimmingCharacters(in: .whitespaces).isEmpty && Self.value(my) == nil) ||
            (!pts.trimmingCharacters(in: .whitespaces).isEmpty && Self.value(pts) == nil)
        return bad ? "숫자만 넣어 주세요" : ScoreStats.validate(row.entry.stats, Self.value(my), Self.value(pts))
    }

    var body: some View {
        SchedFormSheet(title: "\(row.entry.title) 내 점수") {
            SchedCaption("통계와 같은 기준(배점)으로 넣어 주세요. 이 폰에만 저장돼요.")
            Spacer().frame(height: 12)
            SchedTextField(placeholder: "내 점수", text: $my, limit: 7)
                .onChange(of: my) { _, v in let f = Self.clean(v); if f != v { my = f } }
            Spacer().frame(height: 8)
            SchedTextField(placeholder: "만점(모르면 비워 두기)", text: $pts, limit: 7)
                .onChange(of: pts) { _, v in let f = Self.clean(v); if f != v { pts = f } }
            if let error {
                Spacer().frame(height: 8)
                SchedCaption(error, color: YMColor.negativeForeground)
            }
        } buttons: {
            YMTextButton("취소", action: onCancel)
            YMTextButton("저장") { if error == nil { onSave(Self.value(my), Self.value(pts)) } }
        }
    }

    private static func clean(_ v: String) -> String { String(v.filter { $0.isNumber || $0 == "." }.prefix(7)) }
}

/// 성적 파일에서 내 점수 찾기(Kotlin `GradeResolveDialog`): 학번(+이름) → 다시 맞춰 보기. 후보가 여럿이면 식별 칸(가려진 학번·이름)만 보여 고르게 한다.
struct GradeResolveSheet: View {
    let model: ScoreStatsModel
    let target: ScoreResolveTarget

    @State private var id: String = SchedStores.studentIds.manualId ?? ""
    @State private var name = ""

    var body: some View {
        SchedFormSheet(title: "내 점수 찾기") {
            Text(target.title)
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
                .fixedSize(horizontal: false, vertical: true)
            Spacer().frame(height: 4)
            switch model.resolveState {
            case .choose(let candidates):
                SchedCaption("비슷한 행이 여러 개예요. 내 행을 골라 주세요. 다른 학생의 점수는 보이지 않아요.")
                ForEach(candidates, id: \.self) { c in
                    Button { model.choose(target, c) } label: {
                        Text(c.display)
                            .font(YMFont.body1Medium)
                            .foregroundStyle(YMColor.brandPrimary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.vertical, 8)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(YMPressStyle())
                }
            default:
                SchedCaption("학번을 넣으면 파일을 다시 받아 내 행을 찾아요. 학번은 이 폰에만 저장돼 다음 파일부터 자동으로 써요.")
                Spacer().frame(height: 8)
                SchedTextField(placeholder: "학번", text: $id, limit: 14)
                    .onChange(of: id) { _, v in
                        let f = String(v.filter { $0.isNumber || $0 == "-" }.prefix(14))
                        if f != v { id = f }
                    }
                Spacer().frame(height: 8)
                SchedTextField(placeholder: "이름(선택)", text: $name, limit: 20)
                if case .message(let text) = model.resolveState {
                    Spacer().frame(height: 8)
                    SchedCaption(text, color: YMColor.negativeForeground)
                }
                if model.resolveState == .working {
                    Spacer().frame(height: 8)
                    ProgressView().controlSize(.small)
                }
            }
            Spacer().frame(height: 8)
            YMTextButton("이 파일에 내 점수 없음") { model.dismissFile(target) }
        } buttons: {
            YMTextButton("닫기") { model.resolve = nil }
            if !isChoosing {
                YMTextButton("찾기") {
                    if model.resolveState != .working && (id.filter(\.isNumber).count >= 4 || !name.trimmingCharacters(in: .whitespaces).isEmpty) {
                        model.find(target, id: id.isEmpty ? nil : id, name: name.trimmingCharacters(in: .whitespaces).isEmpty ? nil : name)
                    }
                }
            }
        }
    }

    private var isChoosing: Bool {
        if case .choose = model.resolveState { return true }
        return false
    }
}

/// "파일 올려 분석"으로 고른 파일(Android와 같은 결정): 알아본 종류를 보여 주고, 엑셀·CSV·텍스트는 폰에서, 사진·PDF·그 밖은 AI로.
/// AI로 넘기면 새 대화에 파일을 첨부하고 입력창만 채운다(보내지 않음). 파일은 분석에만 쓰고 남기지 않는다.
struct ScoreUploadSheet: View {
    let upload: ScoreUpload
    let onAnalyze: () -> Void
    let onAI: () -> Void
    let onCancel: () -> Void

    var body: some View {
        SchedFormSheet(title: "성적 파일 분석") {
            Text("\(ScoreStatsText.shortCourse(upload.courseName)) · \(upload.name)")
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
                .fixedSize(horizontal: false, vertical: true)
            Spacer().frame(height: 8)
            Text(GradeUpload.kindLabel(upload.kind))
                .font(YMFont.body1Bold)
                .foregroundStyle(YMColor.brandPrimary)
            Spacer().frame(height: 8)
            switch upload.phase {
            case .unreadable(let why):
                SchedCaption(why, color: YMColor.negativeForeground)
                Spacer().frame(height: 8)
                SchedCaption("AI로 읽어 볼 수 있어요. " + GradeUpload.AI_NOTICE + ".")
            case .ready:
                if GradeUpload.onDevice(upload.kind) {
                    SchedCaption("학생별 점수에서 분포와 내 점수(학번·이름으로 찾음)를 이 폰에서 계산해요. 파일 내용은 밖으로 보내지 않고, 분석이 끝나면 버려요.")
                } else {
                    SchedCaption(GradeUpload.AI_NOTICE + ". 새 대화에 파일을 붙이고 요청을 채워 둘게요(보내기는 직접 눌러요).")
                }
            }
            Spacer().frame(height: 8)
            SchedCaption(ScoreStatsText.uploadHint, color: YMColor.labelTertiary)
        } buttons: {
            YMTextButton("취소", action: onCancel)
            if upload.phase == .ready && GradeUpload.onDevice(upload.kind) {
                YMTextButton("폰에서 분석하기", action: onAnalyze)
            } else {
                YMTextButton("AI로 분석하기", action: onAI)
            }
        }
    }
}

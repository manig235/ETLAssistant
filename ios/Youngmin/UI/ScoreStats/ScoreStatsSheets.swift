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

/// 성적 파일에서 내 점수 찾기(Kotlin `GradeResolveDialog`): 학번(+이름) → 맞춰 보기(eTL 파일은 다시 받고, 직접 올린 파일은 메모리의 표로).
/// 후보가 여럿이면 식별 칸(가려진 학번·이름)만 보여 고르게 한다. [subtitle]은 과목 · 파일 이름, [hint]는 입력 칸 위 안내.
struct GradeResolveSheet: View {
    let model: ScoreStatsModel
    let subtitle: String
    let hint: String
    let onFind: (String?, String?) -> Void
    let onChoose: (GradeSheet.Candidate) -> Void
    let onNone: () -> Void
    let onClose: () -> Void

    @State private var id: String = SchedStores.studentIds.manualId ?? ""
    @State private var name = ""

    var body: some View {
        SchedFormSheet(title: "내 점수 찾기") {
            Text(subtitle)
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
                .fixedSize(horizontal: false, vertical: true)
            Spacer().frame(height: 4)
            switch model.resolveState {
            case .choose(let candidates):
                SchedCaption("비슷한 행이 여러 개예요. 내 행을 골라 주세요. 다른 학생의 점수는 보이지 않아요.")
                ForEach(candidates, id: \.self) { c in
                    Button { onChoose(c) } label: {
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
                SchedCaption(hint)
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
            YMTextButton("이 파일에 내 점수 없음", action: onNone)
        } buttons: {
            YMTextButton("닫기", action: onClose)
            if !isChoosing {
                YMTextButton("찾기") {
                    let n = name.trimmingCharacters(in: .whitespaces)
                    if model.resolveState != .working && (id.filter(\.isNumber).count >= 4 || !n.isEmpty) {
                        onFind(id.isEmpty ? nil : id, n.isEmpty ? nil : n)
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

/// "파일 올려 분석" 창(Kotlin `UploadDialog`): 고른 파일의 종류와 처리 경로. 엑셀·CSV는 폰에서 읽은 결과를, 사진·PDF·못 읽은 파일은
/// OpenAI 전달 안내와 "AI로 분석하기"(새 대화에 첨부만, 보내지 않음)를 보인다.
struct ScoreUploadSheet: View {
    let upload: ScoreUpload
    let onAI: () -> Void
    let onClose: () -> Void

    var body: some View {
        SchedFormSheet(title: "파일 올려 분석") {
            Text("\(ScoreStatsText.shortCourse(upload.course.name)) · \(upload.name)")
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
                .fixedSize(horizontal: false, vertical: true)
            Spacer().frame(height: 8)
            Text(upload.kind.label)
                .font(YMFont.body1Bold)
                .foregroundStyle(YMColor.brandPrimary)
            if upload.reading {
                Spacer().frame(height: 8)
                ProgressView().controlSize(.small).accessibilityLabel("확인하는 중")
            }
            if let message = upload.message {
                Spacer().frame(height: 4)
                SchedCaption(message)
            }
            if upload.ai {
                Spacer().frame(height: 8)
                SchedCaption(GradeUpload.AI_NOTICE, color: YMColor.labelTertiary)
            }
        } buttons: {
            if upload.reading {
                YMTextButton("취소", action: onClose)
            } else if upload.ai {
                YMTextButton("닫기", action: onClose)
                YMTextButton("AI로 분석하기", action: onAI)
            } else {
                YMTextButton("확인", action: onClose)
            }
        }
    }
}

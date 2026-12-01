import AssistantKit
import SwiftUI

/// 설정 → "비서 쓰기 권한"(Kotlin `SettingsScreen.kt` `WritePermissionsSection`). 범위마다 끔 / 매번 확인 / 추가는 자동,
/// 파일 만들기·성적 통계는 끔/켬. 직접 고른 값만 저장하고, "추가는 자동"을 직접 켤 때는 동의 창을 거친다(기본값으로 켜진 것은 묻지 않는다).
struct WritePermissionsSection: View {
    private let store = WritePolicySettings()
    @State private var modes: [WriteScope: WriteMode] = [:]
    @State private var consenting: WriteScope?

    var body: some View {
        SettingsSection(title: "비서 쓰기 권한") {
            YMCard {
                SettingsCaption("비서가 요청받은 변경을 처리하는 방식을 정해요. 일정·시간표·캘린더의 수정·삭제는 항상 확인해요. 캘린더는 캘린더 연동 설정도 켜져 있어야 해요. 파일 만들기와 성적 통계는 켜 두면 확인 없이 바로 처리하고 채팅에 기록을 남겨요.")
                ForEach(WriteScope.allCases, id: \.self) { scope in
                    Text(scope.label).font(YMFont.body1Medium).foregroundStyle(YMColor.label).padding(.top, 16)
                    YMFlowLayout(spacing: 6, lineSpacing: 6) {
                        ForEach(WritePolicy.choices(scope), id: \.self) { choice in
                            let active = WritePolicy.shown(scope, current(scope)) == choice
                            YMChip(WritePolicy.label(scope, choice), isActive: active) { pick(scope, choice) }
                                .accessibilityAddTraits(active ? .isSelected : [])
                        }
                    }
                    .padding(.top, 8)
                }
                // iOS는 도구 목록을 대화를 시작할 때 엔진에 넘기므로(Android는 채팅 화면 연결 때) 다시 켠 도구는 새 대화부터 보인다.
                SettingsCaption("끔은 바로 적용돼요. 꺼 둔 도구를 다시 켜면 새 대화에서 쓸 수 있어요.").padding(.top, 12)
            }
        }
        .onAppear { modes = Dictionary(uniqueKeysWithValues: WriteScope.allCases.map { ($0, store.mode($0)) }) }
        .alert(consenting.map { "\($0.label): 추가를 자동으로 할까요?" } ?? "",
               isPresented: Binding(get: { consenting != nil }, set: { if !$0 { consenting = nil } }),
               presenting: consenting) { scope in
            Button("취소", role: .cancel) { consenting = nil }
            Button("동의하고 켜기") {
                save(scope, .autoAdd, consented: true)
                consenting = nil
            }
        } message: { _ in
            Text("직접 요청한 추가는 답변 한 번에 최대 \(WritePolicy.MAX_AUTO_PER_TURN)개까지 확인 없이 처리해요. 그 이후 추가와 수정·삭제는 매번 확인해요. 처리한 내용은 채팅에 남아요. 캘린더 연동이나 계정 동기화가 켜져 있으면 일정이 해당 캘린더 계정에도 반영될 수 있어요.")
        }
    }

    private func current(_ scope: WriteScope) -> WriteMode { modes[scope] ?? store.mode(scope) }

    private func pick(_ scope: WriteScope, _ picked: WriteMode) {
        if picked == .autoAdd {
            if current(scope) != .autoAdd { consenting = scope }
        } else {
            save(scope, picked)
        }
    }

    private func save(_ scope: WriteScope, _ picked: WriteMode, consented: Bool = false) {
        if store.save(scope, picked, consented: consented) { modes[scope] = picked }
    }
}

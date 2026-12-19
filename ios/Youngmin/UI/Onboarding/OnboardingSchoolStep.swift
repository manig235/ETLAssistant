import ETLKit
import SwiftUI

/// 1-1. 학교 고르기(Kotlin `SchoolStep`, 학교를 안 고른 채 안내를 시작할 때, 또는 토큰 저장 전에 뒤로 가기로): 정사각형 타일(한 줄에 셋)(학교 색 이니셜 + 학교 이름), 기본 선택 없음.
struct OnboardingSchoolStep: View {
    let model: OnboardingModel

    var body: some View {
        OnboardingStepFrame(title: "어느 학교에 다니세요?", subtitle: "학교 계정으로 과제·마감을 가져와요") {
            SchoolTileGrid(picked: model.pickedSchool) { model.chooseSchool($0) }
            Text("영민이는 비공식 앱이에요.")
                .font(YMFont.caption1Regular)
                .foregroundStyle(YMColor.labelTertiary)
                .padding(.top, 16)
        } buttons: {
            YMPrimaryButton("다음") { model.goNext() }
                .disabled(!OnboardingLogic.canContinue(.school, tokenSaved: false, schoolChosen: model.pickedSchool != nil))
                .accessibilityIdentifier("school-next")
        }
    }
}

extension School {
    /// 학교 고르기에 보일 학교(2026-12-06부터 고려대도 릴리스·TestFlight에, 사용자 결정).
    static var pickable: [School] { allCases }
}

/// 학교 타일들을 한 줄에 셋씩(학교가 다섯이라 한 줄이면 너무 작다, Android와 같음).
struct SchoolTileGrid: View {
    let picked: School?
    let onPick: (School) -> Void

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 3), spacing: 12) {
            ForEach(School.pickable, id: \.self) { s in
                SchoolTile(school: s, selected: picked == s) { onPick(s) }
            }
        }
    }
}

/// 학교 타일. 공식 로고·교표 모양은 쓰지 않고 이니셜만. 색은 학교 상징색 계열(공식 지정색 아님): 서울대 남색, 연세대 로열 블루, KAIST 밝은 파랑, 고려대 진홍, 서강대 빨강.
/// 흰 글자 대비 4.5:1 이상. 다크에서는 어두운 타일과 구분되게 남색·로열 블루를 한 단계 밝게.
struct SchoolTile: View {
    let school: School
    let selected: Bool
    let onTap: () -> Void

    private var emblemColor: Color {
        switch school {
        case .snu: return YMColor.dynamic(light: 0x22306B, dark: 0x3B4C8F)
        case .yonsei: return YMColor.dynamic(light: 0x1D4EC0, dark: 0x2B5FD6)
        case .kaist: return Color(hex: 0x1479C9) // 더 밝히면 흰 글자 대비가 4.5:1 아래로 내려간다
        case .korea: return YMColor.dynamic(light: 0x8B0029, dark: 0xA8123E)
        case .sogang: return YMColor.dynamic(light: 0xC8102E, dark: 0xD62A45)
        }
    }

    var body: some View {
        Button(action: onTap) {
            GeometryReader { geo in
                let emblem = geo.size.width * 0.45
                VStack(spacing: 8) {
                    Text(school.emblem)
                        .font(.system(size: 22, weight: .bold))
                        .minimumScaleFactor(0.3)
                        .lineLimit(1)
                        .foregroundStyle(.white)
                        .padding(emblem * 0.1)
                        .frame(width: emblem, height: emblem)
                        .background(RoundedRectangle(cornerRadius: emblem * 0.28).fill(emblemColor))
                        .accessibilityHidden(true)
                    Text(school.schoolName)
                        .font(selected ? YMFont.label2Bold : YMFont.label1Medium)
                        .foregroundStyle(YMColor.label)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay(alignment: .topTrailing) {
                    if selected {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(YMColor.brandPrimary)
                    }
                }
                .padding(8)
            }
            .aspectRatio(1, contentMode: .fit)
            .background(RoundedRectangle(cornerRadius: 16).fill(selected ? YMColor.brandSubtle : YMColor.surfaceSecondary))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(selected ? YMColor.brandPrimary : YMColor.line, lineWidth: selected ? 2 : 1))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(YMPressStyle())
        .accessibilityLabel(school.schoolName)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
        .accessibilityIdentifier("school-\(school.id)")
    }
}

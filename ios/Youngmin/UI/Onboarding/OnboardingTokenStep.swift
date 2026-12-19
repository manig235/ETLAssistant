import ETLKit
import SwiftUI
import UIKit

/// 2. eTL 토큰 연결(Kotlin `TokenStep`). 기본은 "서울대 로그인으로 연결"(앱 안 로그인 시트가 토큰을 만들어 저장),
/// 보조는 "직접 발급해서 붙여넣기"(기존 흐름). 가상 eTL에서는 서울대 로그인을 보이지 않는다.
struct OnboardingTokenStep: View {
    @Bindable var model: OnboardingModel
    @Environment(AppState.self) private var app
    @Environment(\.openURL) private var openURL
    @State private var showSnuLogin = false
    @State private var showMoodleLogin = false

    var body: some View {
        if let site = model.school.moodle {
            loginBody(ssoName: site.ssoName)
        } else if model.school.cookieSession {
            loginBody(ssoName: model.school.cookieSsoName)
        } else {
            snuBody
        }
    }

    /// 로그인으로만 붙는 학교(연세대 LearnUs·KAIST KLMS, 고려대): 그 학교 로그인으로만 연결한다(붙여넣기·가상 eTL 없음).
    /// 고려대는 Canvas라 서울대 로그인 시트를 그 학교 규칙으로 쓰고, 토큰 대신 로그인 세션을 저장한다.
    private func loginBody(ssoName: String) -> some View {
        let lms = model.school.lmsName
        let moodle = model.school.moodle != nil
        return OnboardingStepFrame(
            title: "\(lms)에 연결할게요",
            subtitle: (moodle ? "" : "\(ssoName) 웹 로그인으로 연결할게요. ") + "연결하면 앱이 \(lms)에서 정보를 읽기만 해요. 제출이나 수정은 하지 않아요."
        ) {
            if case .saved(let name) = model.tokenState {
                YMStatusCard(text: name.map { "\($0)님으로 연결됐어요" } ?? "이미 연결돼 있어요", positive: true)
            } else {
                YMCard {
                    VStack(alignment: .leading, spacing: 10) {
                        StepNumberRow(number: 1, text: "\(ssoName) 로그인 화면에서 평소처럼 로그인해요")
                        StepNumberRow(number: 2, text: moodle ? "영민이가 \(lms) 연결 키를 받아 이 폰에 암호화해 저장해요" : "영민이가 \(lms) 로그인 세션을 이 폰에 암호화해 저장해요")
                        StepNumberRow(number: 3, text: "로그인 기록은 바로 지워요")
                    }
                }
                Text(moodle ? "과제·마감·강의자료·성적과 공지 게시판의 공지를 볼 수 있어요. 다른 게시판과 강의계획서는 아직 볼 수 없어요."
                     : "과제·마감·강의자료·성적과 공지를 볼 수 있어요. 게시판과 강의계획서는 아직 볼 수 없어요. 로그인 세션이 끝나면 다시 로그인해 달라고 알려 드려요.")
                    .font(YMFont.body2Regular)
                    .foregroundStyle(YMColor.labelSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 12)
                if let message = model.tokenErrorMessage {
                    YMStatusCard(text: message, positive: false).padding(.top, 12)
                }
            }
        } buttons: {
            if model.tokenSaved {
                YMPrimaryButton("다음") {
                    app.refreshTokenState()
                    model.goNext()
                }
            } else {
                YMPrimaryButton("\(ssoName) 로그인으로 연결") { showMoodleLogin = true }
                    .disabled(model.tokenState == .checking)
                    .accessibilityIdentifier("lms-login")
            }
        }
        .sheet(isPresented: $showMoodleLogin) {
            if moodle {
                MoodleLoginSheet { outcome in
                    if case .connected(let name) = outcome { model.onLoginConnected(name: name) }
                }
            } else {
                EtlLoginSheet { outcome in
                    if case .connected(let name) = outcome { model.onLoginConnected(name: name) }
                }
            }
        }
    }

    private var snuBody: some View {
        OnboardingStepFrame(
            title: "eTL에 연결할게요",
            subtitle: "연결하면 앱이 eTL을 읽기 전용으로 조회해요. 제출이나 수정은 하지 않아요."
        ) {
            if case .saved(let name) = model.tokenState {
                YMStatusCard(text: name.map { "\($0)님으로 연결됐어요" } ?? "이미 연결돼 있어요", positive: true)
                Text("토큰은 이 폰에 암호화돼 저장됐어요. 이제 마감, 공지, 파일을 조회할 수 있어요.")
                    .font(YMFont.body2Regular)
                    .foregroundStyle(YMColor.labelSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 12)
            } else if !model.showPaste {
                YMCard {
                    VStack(alignment: .leading, spacing: 10) {
                        StepNumberRow(number: 1, text: "서울대 로그인 화면에서 평소처럼 로그인해요")
                        StepNumberRow(number: 2, text: "영민이가 eTL 토큰을 만들어 이 폰에 저장해요")
                        StepNumberRow(number: 3, text: "로그인 기록은 바로 지워요")
                    }
                }
                Text("eTL 설정의 토큰 목록에 '영민이 (기기 이름)'이 생겨요. 필요 없어지면 거기서 지울 수 있어요.")
                    .font(YMFont.body2Regular)
                    .foregroundStyle(YMColor.labelSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 12)
                if let message = model.tokenErrorMessage {
                    YMStatusCard(text: message, positive: false).padding(.top, 12)
                }
            } else {
                YMCard {
                    VStack(alignment: .leading, spacing: 10) {
                        StepNumberRow(number: 1, text: "아래 버튼으로 eTL 설정 페이지를 열어요")
                        StepNumberRow(number: 2, text: "'새 액세스 토큰'을 만들어요 (용도는 아무거나)")
                        StepNumberRow(number: 3, text: "만들어진 토큰을 복사해서 아래에 붙여넣어요")
                    }
                }
                YMOutlineButton("eTL 설정 페이지 열기") {
                    if let url = URL(string: "https://myetl.snu.ac.kr/profile/settings") { openURL(url) }
                }
                .padding(.top, 12)
                YMTextField(
                    title: "eTL 토큰",
                    placeholder: "토큰을 붙여넣어 주세요",
                    text: $model.tokenInput,
                    secure: true,
                    description: model.tokenErrorMessage ?? "이 폰의 Keychain에 암호화해서 저장해요. 설정에서 언제든 삭제할 수 있어요.",
                    isError: model.tokenErrorMessage != nil,
                    trailingTitle: "붙여넣기",
                    trailingAction: paste
                )
                .padding(.top, 24)
                .onSubmit { if canCheck { model.checkAndSaveToken() } }
            }
        } buttons: {
            if model.tokenSaved {
                YMPrimaryButton("다음") {
                    app.refreshTokenState()
                    model.goNext()
                }
                // 가상 eTL: 토큰을 바꾸거나 서울대 로그인으로 가는 길을 두지 않는다(실제 eTL 전환은 설정에서).
                if model.canUseSnuLogin {
                    YMTextButton("다른 토큰으로 바꾸기", fullWidth: true) { model.replaceToken() }
                }
            } else if model.showPaste {
                YMPrimaryButton("확인하고 저장", isLoading: model.tokenState == .checking) { model.checkAndSaveToken() }
                    .disabled(!canCheck)
                if model.canUseSnuLogin {
                    YMTextButton("서울대 로그인으로 연결하기", fullWidth: true) { model.showPaste = false }
                }
            } else {
                YMPrimaryButton("서울대 로그인으로 연결") { showSnuLogin = true }
                    .disabled(model.tokenState == .checking)
                    .accessibilityIdentifier("etl-snu-login")
                Text(EtlLoginController.NOTE)
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.labelSecondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity)
                YMTextButton("직접 발급해서 붙여넣기", fullWidth: true) { model.showPaste = true }
            }
            if !model.tokenSaved && model.hasStoredToken {
                YMTextButton("기존 토큰 그대로 쓰기", fullWidth: true) { model.keepExistingToken() }
            }
        }
        .sheet(isPresented: $showSnuLogin) {
            EtlLoginSheet { outcome in
                switch outcome {
                case .connected(let name): model.onLoginConnected(name: name)
                case .paste: model.showPaste = true
                case .canceled: break
                }
            }
        }
    }

    private var canCheck: Bool {
        OnboardingLogic.isPlausibleEtlToken(model.tokenInput) && model.tokenState != .checking
    }

    /// 클립보드 첫 항목을 trim해서, 비어 있지 않으면 넣는다(iOS는 붙여넣기 허용 창이 뜰 수 있다).
    private func paste() {
        let s = (UIPasteboard.general.string ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !s.isEmpty { model.tokenInput = s }
    }
}

/// 번호 원 24×24 + 12 + 글(Kotlin `Step`).
struct StepNumberRow: View {
    let number: Int
    let text: String

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Text("\(number)")
                .font(YMFont.caption1Bold)
                .foregroundStyle(.white)
                .frame(width: 24, height: 24)
                .background(Circle().fill(YMColor.brandPrimary))
            Text(text)
                .font(YMFont.body2Medium)
                .foregroundStyle(YMColor.label)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

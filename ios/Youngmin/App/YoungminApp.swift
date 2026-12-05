import AssistantKit
import ETLKit
import SwiftUI
import UIKit
import UserNotifications

/// 화면 생성 여부와 관계없이 백그라운드 시작에서도 등록한다.
final class YoungminAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        AppWiring.wipeKeychainAfterReinstall()
        BackgroundRefresh.register {
            guard StudyDataProfile.hasSelection else { return true }
            return await NotificationSync.check()
        }
        return true
    }
}

/// 영민이 iOS 앱 진입점. 안드로이드의 런처 액티비티(ChatActivity)처럼 채팅 화면이 시작 화면이다.
/// 비서 도구·쓰기 승인은 `AppState(toolbox:approvals:)`로 끼운다(AssistantKit 연결 지점).
@main
struct YoungminApp: App {
    @UIApplicationDelegateAdaptor(YoungminAppDelegate.self) private var appDelegate
    @State private var app: AppState?

    init() {
        // 다시 깐 폰(UserDefaults의 설치 표시 없음)에 남은 Keychain 항목(학교 토큰·웹 세션 포함)을 어느 저장소보다 먼저 지운다.
        // App.init이 앱 대리자의 didFinishLaunching보다 먼저 돌 수 있어 여기서도 부른다(한 번만 지운다).
        AppWiring.wipeKeychainAfterReinstall()
        // 학교 바꾸기(설정)가 그 자리에서 끝나지 못했으면(도중에 앱이 꺼짐) 다른 저장소가 뜨기 전에 마저 지운다.
        let profileChanged = StudyDataProfile.prepareLaunch()
        let schoolChanged = SchoolSwitch.prepareLaunch()
        if profileChanged || schoolChanged {
            UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
            UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        }
        _app = State(initialValue: StudyDataProfile.hasSelection ? AppWiring.makeAppState() : nil)
        LocalNotifications.shared.activate()
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if let app {
                    AppSessionView(app: app)
                } else {
                    StudyDataChoiceView { demo in
                        if demo {
                            UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
                            UNUserNotificationCenter.current().removeAllDeliveredNotifications()
                        }
                        StudyDataProfile.selectInitial(demo: demo)
                        app = AppWiring.makeAppState()
                    }
                }
            }
            .tint(YMColor.brandPrimary)
        }
    }
}

private struct AppSessionView: View {
    let app: AppState
    @State private var appearance = AppAppearanceStore.shared

    var body: some View {
        VStack(spacing: 0) {
            if StudyDataProfile.isDemo {
                Text(app.auth.trial ? TrialAssistant.NOTE : "가상 eTL · 채팅은 실제 ChatGPT 계정을 사용해요")
                    .font(YMFont.caption1Regular)
                    .foregroundStyle(YMColor.label)
                    .frame(maxWidth: .infinity).padding(.vertical, 6)
                    .background(YMColor.bannerBackground)
                    .accessibilityIdentifier("fake-etl-banner")
            }
            Group {
                #if DEBUG && YOUNGMIN_NATIVE_CODEX
                if ProcessInfo.processInfo.arguments.contains("--native-codex-smoke") {
                    NativeCodexSmokeView(client: app.auth.codex)
                } else { RootView() }
                #else
                RootView()
                #endif
            }
        }
        .environment(app)
        .preferredColorScheme(appearance.mode.colorScheme)
        .task { AppWiring.start(app: app) }
        .onOpenURL { url in HomeWidgetBridge.handle(url, app: app) }
    }
}

/// 새로 깐 폰의 첫 화면(2026-12-06): 학교를 먼저 고르고, 서울대를 골랐을 때만 가상 eTL과 실제 eTL 중에서 고른다(Android 0.6.0과 같게).
/// 연세대·KAIST는 바로 실제 데이터로 첫 실행 안내를 시작한다.
private struct StudyDataChoiceView: View {
    let onChoose: (Bool) -> Void
    @State private var appearance = AppAppearanceStore.shared
    @State private var school: School?
    @State private var snuNext = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Image("RobotLogo").resizable().scaledToFit().frame(width: 96, height: 96)
                if snuNext { dataChoice } else { schoolChoice }
            }.padding(24).frame(maxWidth: 560)
        }.frame(maxWidth: .infinity).background(YMColor.background.ignoresSafeArea())
        .preferredColorScheme(appearance.mode.colorScheme)
    }

    @ViewBuilder private var schoolChoice: some View {
        Text("어느 학교에 다니세요?").font(YMFont.title2Bold)
        Text("학교 계정으로 과제·마감을 가져와요").font(YMFont.body1Regular)
        HStack(spacing: 12) {
            ForEach(School.allCases, id: \.self) { s in
                SchoolTile(school: s, selected: school == s) { school = s }
            }
        }
        Text("영민이는 비공식 앱이에요.").font(YMFont.caption1Regular).foregroundStyle(YMColor.labelTertiary)
        YMPrimaryButton("다음") {
            guard let s = school else { return }
            if s == .snu { snuNext = true; return }
            SchoolMode.choose(s)
            onChoose(false)
        }
        .disabled(school == nil)
        .accessibilityIdentifier("school-next")
    }

    @ViewBuilder private var dataChoice: some View {
        Text("어떤 데이터로 시작할까요?").font(YMFont.title2Bold)
        Text("가상 eTL로 학교 계정 없이 과제 조회·파일 읽기·내 일정 등록을 테스트할 수 있어요. 실제 데이터와 별도로 저장해요.")
            .font(YMFont.body1Regular)
        YMPrimaryButton("가상 eTL로 테스트하기") { onChoose(true) }
            .accessibilityIdentifier("choose-fake-etl")
        YMOutlineButton("실제 eTL 사용하기") {
            SchoolMode.choose(.snu)
            onChoose(false)
        }
            .accessibilityIdentifier("choose-real-etl")
        YMTextButton("학교 다시 고르기", fullWidth: true) { snuNext = false }
        Text("채팅은 본인의 ChatGPT 로그인 또는 OpenAI API 키가 필요해요. 가상 자료를 조회해도 질문과 조회한 내용은 OpenAI로 전달돼요. 캘린더 연동은 실제 eTL 모드에서 사용할 수 있어요.")
            .font(YMFont.caption1Regular).foregroundStyle(YMColor.labelSecondary)
        Text("ChatGPT 계정이 없으면 가상 eTL에서 설정 → ChatGPT 계정의 'ChatGPT 없이 체험하기'로 정해 둔 질문만 기기 안에서 써 볼 수 있어요.")
            .font(YMFont.caption1Regular).foregroundStyle(YMColor.labelSecondary)
        Text("설정에서 모드를 바꾸거나 가상 데이터를 초기화할 수 있어요.")
            .font(YMFont.caption1Regular).foregroundStyle(YMColor.labelSecondary)
    }
}

import UIKit
import XCTest

/// Exercise the real app with its existing DEBUG sample data, without accounts.
final class YoungminUITests: XCTestCase {
    @MainActor
    func testNativeCodexStartup() throws {
        let app = XCUIApplication()
        app.launchArguments += ["--native-codex-smoke", "-studyData.mode", "real"]
        app.launch()
        let status = app.staticTexts["native-codex-status"]
        XCTAssertTrue(status.waitForExistence(timeout: 20))
        let terminal = NSPredicate(format: "label BEGINSWITH 'ready:' OR label BEGINSWITH 'failed:'")
        let result = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: terminal, object: status)], timeout: 90)
        capture("native-codex-startup")
        XCTAssertEqual(result, .completed, "Native startup timed out: \(status.label)")
        XCTAssertTrue(status.label.hasPrefix("ready:"), status.label)
    }

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    @MainActor
    func testSampleDataNavigation() throws {
        // iPad 실행에서 앞 시험이 돌려 둔 방향이 남지 않게 한다(아이폰은 세로만 지원).
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "real"]
        app.launch()

        XCTAssertTrue(app.buttons["시작하기"].waitForExistence(timeout: 20))
        capture("01-welcome")
        if UIDevice.current.userInterfaceIdiom == .pad {
            rotate(.landscapeLeft)
            XCTAssertTrue(app.buttons["시작하기"].waitForExistence(timeout: 5))
            capture("01-welcome-landscape")
            rotate(.portrait)
        }
        let demo = app.buttons["샘플 데이터로 둘러보기"]
        for _ in 0..<8 {
            if demo.exists && demo.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(demo.exists && demo.isHittable, "Sample data entry must be reachable")
        demo.tap()

        XCTAssertTrue(app.buttons["chat-menu"].waitForExistence(timeout: 15))
        // 앱을 열면 대화 앞에 홈이 보인다(2026-12-01). 서랍(넓은 화면은 옆 목록)에서 대화를 고르면 대화로 간다.
        let homeAsk = app.descendants(matching: .any).matching(identifier: "home-ask-input").firstMatch
        XCTAssertTrue(homeAsk.waitForExistence(timeout: 10), "Home must be the first screen")
        capture("02-home")
        openConversationFromHome(app, sampleChatTitle)
        capture("02-chat")
        checkChatKeyboardDismissal(app)
        let darkMode = app.buttons["다크 모드로 전환"]
        if darkMode.exists { darkMode.tap() }
        XCTAssertTrue(app.buttons["라이트 모드로 전환"].waitForExistence(timeout: 5))
        capture("03-chat-dark")
        app.buttons["라이트 모드로 전환"].tap()
        XCTAssertTrue(app.buttons["다크 모드로 전환"].waitForExistence(timeout: 5))

        app.buttons["설정"].tap()
        XCTAssertTrue(app.staticTexts["ChatGPT 계정"].waitForExistence(timeout: 10))
        capture("04-settings")
        // 기타 → 홈 화면에 위젯 추가하기(iOS는 안내 화면).
        let widgetGuide = app.staticTexts["홈 화면에 위젯 추가하기"]
        for _ in 0..<15 {
            if widgetGuide.exists && widgetGuide.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(widgetGuide.exists && widgetGuide.isHittable, "Widget guide row must be reachable")
        widgetGuide.tap()
        XCTAssertTrue(app.staticTexts["위젯 종류"].waitForExistence(timeout: 10))
        capture("04b-widget-guide")
        app.buttons["뒤로"].tap()
        XCTAssertTrue(app.staticTexts["처음 안내 다시 보기"].waitForExistence(timeout: 10))
        app.buttons["뒤로"].tap()

        for (title, screenshot) in [("내 일정", "05-schedule"), ("시간표", "06-timetable"), ("성적 통계", "06b-score-stats"), ("알림 기록", "07-notifications")] {
            XCTAssertTrue(app.buttons["chat-menu"].waitForExistence(timeout: 10))
            openDrawerEntry(app, title)
            XCTAssertTrue(app.staticTexts[title].waitForExistence(timeout: 10))
            XCTAssertTrue(app.buttons["뒤로"].waitForExistence(timeout: 5))
            capture(screenshot)
            app.buttons["뒤로"].tap()
        }
        XCTAssertTrue(app.buttons["chat-menu"].waitForExistence(timeout: 10))
        // 대화 상단의 ‹로 홈에 돌아간다(대화는 그대로).
        app.buttons["chat-home"].tap()
        XCTAssertTrue(homeAsk.waitForExistence(timeout: 10), "The back button must return to home")
        capture("08-home-again")
    }

    /// 샘플 데이터의 지금 대화 제목(DemoSeed).
    private let sampleChatTitle = "이번 주 마감 과제 알려줘"

    /// iPad 전용: 세로·가로, 옆 대화 목록, 다크 모드, 시트를 찍는다. 13인치 기기에서 찍은 것은 App Store 스크린샷 크기다.
    /// 이름 순서로 `testSampleDataNavigation` 뒤에 돌아 샘플 데이터가 이미 켜져 있다(혼자 돌리면 환영 화면에서 켠다).
    @MainActor
    func testWideLayoutOnIPad() throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad, "iPad simulator only")
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "real"]
        app.launch()

        let menu = app.buttons["chat-menu"]
        let start = app.buttons["시작하기"]
        for _ in 0..<40 where !(menu.exists || start.exists) {
            Thread.sleep(forTimeInterval: 0.5)
        }
        if !menu.exists && start.exists {
            let demo = app.buttons["샘플 데이터로 둘러보기"]
            for _ in 0..<8 {
                if demo.exists && demo.isHittable { break }
                app.swipeUp()
            }
            XCTAssertTrue(demo.exists && demo.isHittable, "Sample data entry must be reachable")
            demo.tap()
        }

        // regular 폭: 대화 목록이 옆에 붙어 있고, 메뉴 버튼은 숨기기/보이기다.
        XCTAssertTrue(menu.waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["내 일정"].firstMatch.waitForExistence(timeout: 5), "Sidebar must be visible on a full-screen iPad")
        XCTAssertEqual(menu.label, "대화 목록 숨기기")
        // 앱을 열면 홈(2026-12-01). 옆 목록에서 대화를 고르면 대화로 간다.
        let homeAsk = app.descendants(matching: .any).matching(identifier: "home-ask-input").firstMatch
        if homeAsk.waitForExistence(timeout: 5) {
            capture("ipad-01-home-portrait")
            openConversationFromHome(app, sampleChatTitle)
        }
        capture("ipad-02-chat-portrait")
        rotate(.landscapeLeft)
        XCTAssertTrue(menu.waitForExistence(timeout: 5))
        capture("ipad-03-chat-landscape")
        let darkMode = app.buttons["다크 모드로 전환"]
        if darkMode.exists { darkMode.tap() }
        XCTAssertTrue(app.buttons["라이트 모드로 전환"].waitForExistence(timeout: 5))
        capture("ipad-04-chat-dark-landscape")
        rotate(.portrait)
        capture("ipad-04b-chat-dark-portrait")
        app.buttons["라이트 모드로 전환"].tap()
        XCTAssertTrue(app.buttons["다크 모드로 전환"].waitForExistence(timeout: 5))
        rotate(.landscapeLeft)

        // 옆 목록 숨기기 → 본문만, 다시 보이기.
        menu.tap()
        XCTAssertTrue(waitForLabel(menu, "대화 목록 보기"))
        XCTAssertFalse(app.buttons["내 일정"].exists)
        capture("ipad-05-chat-sidebar-hidden-landscape")
        menu.tap()
        XCTAssertTrue(waitForLabel(menu, "대화 목록 숨기기"))
        XCTAssertTrue(app.buttons["내 일정"].firstMatch.waitForExistence(timeout: 5))

        // 입력창: 하드웨어/소프트웨어 키보드 어느 쪽이든 입력 칸이 화면 안에 보여야 한다.
        let input = app.descendants(matching: .any).matching(identifier: "chat-input").firstMatch
        if input.waitForExistence(timeout: 5) {
            input.tap()
            input.typeText("이번 주 마감 알려줘")
            XCTAssertTrue(input.isHittable, "Input must stay visible above the keyboard")
            capture("ipad-06-chat-typing-landscape")
            if app.keyboards.firstMatch.exists, app.keyboards.buttons["Hide keyboard"].exists {
                app.keyboards.buttons["Hide keyboard"].tap()
            }
        }

        app.buttons["설정"].tap()
        XCTAssertTrue(app.staticTexts["ChatGPT 계정"].waitForExistence(timeout: 10))
        capture("ipad-07-settings-landscape")
        rotate(.portrait)
        capture("ipad-07b-settings-portrait")
        rotate(.landscapeLeft)

        // 옆 목록에서 고르면 열린 화면이 바뀐다(설정 → 내 일정).
        app.buttons["내 일정"].firstMatch.tap()
        XCTAssertTrue(app.buttons["내 마감·시험 추가"].waitForExistence(timeout: 10))
        capture("ipad-08-schedule-landscape")
        let add = app.buttons["내 마감·시험 추가"]
        if add.exists {
            add.tap()
            let cancel = app.buttons["취소"].firstMatch
            XCTAssertTrue(cancel.waitForExistence(timeout: 5))
            capture("ipad-09-schedule-edit-sheet-landscape")
            cancel.tap()
            // 시트가 막 뜬 뒤 첫 탭이 먹지 않은 적이 있어(iPad mini CI) 한 번 더 누른다.
            if !cancel.waitForNonExistence(timeout: 3), cancel.exists, cancel.isHittable { cancel.tap() }
            XCTAssertTrue(cancel.waitForNonExistence(timeout: 5), "Edit sheet must close")
        }
        app.buttons["시간표"].firstMatch.tap()
        XCTAssertTrue(app.buttons["수업 직접 추가"].waitForExistence(timeout: 10))
        capture("ipad-10-timetable-landscape")
        rotate(.portrait)
        capture("ipad-10b-timetable-portrait")
        app.buttons["알림 기록"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["알림 기록"].waitForExistence(timeout: 10))
        capture("ipad-11-notifications-portrait")
        app.buttons["뒤로"].tap()
        XCTAssertTrue(menu.waitForExistence(timeout: 10))
    }

    /// 첫 실행 안내의 eTL 단계(2026-12-01): 기본은 "서울대 로그인으로 연결", 보조는 직접 붙여넣기.
    /// 로그인 시트는 실제 서울대 주소로 접속하므로 여기서는 열지 않는다(로직은 `YoungminKit` 시험).
    @MainActor
    func testEtlTokenStepOffersSnuLogin() throws {
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "real"]
        app.launch()
        let start = app.buttons["시작하기"]
        guard start.waitForExistence(timeout: 20) else {
            throw XCTSkip("Onboarding was already finished on this simulator")
        }
        start.tap()
        // 학교를 아직 안 골랐으면(모든 판, 2026-12-06) 학교 고르기가 먼저 나온다.
        if app.buttons["school-snu"].waitForExistence(timeout: 5) {
            app.buttons["school-snu"].tap()
            app.buttons["school-next"].tap()
        }
        let snu = app.buttons["etl-snu-login"]
        XCTAssertTrue(snu.waitForExistence(timeout: 10), "SNU login must be the primary action")
        XCTAssertEqual(snu.label, "서울대 로그인으로 연결")
        XCTAssertTrue(app.staticTexts["서울대 로그인 화면에서 평소처럼 로그인해요"].exists)
        capture("01b-etl-token-snu-login")
        let pasteToggle = app.buttons["직접 발급해서 붙여넣기"]
        XCTAssertTrue(pasteToggle.exists)
        pasteToggle.tap()
        XCTAssertTrue(app.buttons["확인하고 저장"].waitForExistence(timeout: 5), "Paste flow must stay available")
        XCTAssertTrue(app.buttons["eTL 설정 페이지 열기"].exists)
        capture("01c-etl-token-paste")
        app.buttons["서울대 로그인으로 연결하기"].tap()
        XCTAssertTrue(snu.waitForExistence(timeout: 5))
    }

    /// 학교를 안 고른 채 시작한 안내의 학교 고르기(모든 판). 서울대를 고르면 서울대 로그인 단계로 간다.
    @MainActor
    func testSchoolChoiceTiles() throws {
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "real"]
        app.launch()
        let start = app.buttons["시작하기"]
        guard start.waitForExistence(timeout: 20) else { throw XCTSkip("Onboarding was already finished on this simulator") }
        start.tap()
        let snu = app.buttons["school-snu"]
        let back = app.buttons["이전"]
        // 앞 시험에서 이미 골랐으면 환영 다음 학교 단계를 건너뛴다. 토큰 저장 전에는 뒤로 가기로 닿는다(2026-12-06).
        if !snu.waitForExistence(timeout: 5), back.waitForExistence(timeout: 5) { back.tap() }
        guard snu.waitForExistence(timeout: 10) else { throw XCTSkip("School was already locked on this simulator") }
        XCTAssertTrue(app.buttons["school-yonsei"].exists && app.buttons["school-kaist"].exists)
        XCTAssertTrue(app.staticTexts["영민이는 비공식 앱이에요."].exists)
        if !snu.isSelected && !app.buttons["school-yonsei"].isSelected && !app.buttons["school-kaist"].isSelected {
            XCTAssertFalse(app.buttons["school-next"].isEnabled, "No school is picked by default")
            capture("01a-school-choice")
        }
        snu.tap()
        app.buttons["school-next"].tap()
        XCTAssertTrue(app.buttons["etl-snu-login"].waitForExistence(timeout: 10))
        // 로그인 전에는 뒤로 가서 다른 학교로 바꿀 수 있다.
        back.tap()
        XCTAssertTrue(snu.waitForExistence(timeout: 5))
        XCTAssertTrue(snu.isSelected, "The picked school stays selected")
        app.buttons["school-yonsei"].tap()
        app.buttons["school-next"].tap()
        XCTAssertTrue(app.buttons["lms-login"].waitForExistence(timeout: 10), "Yonsei goes to the LearnUs login step")
        XCTAssertFalse(app.buttons["etl-snu-login"].exists)
        // 다음 시험을 위해 서울대로 되돌린다.
        back.tap()
        XCTAssertTrue(snu.waitForExistence(timeout: 5))
        snu.tap()
        app.buttons["school-next"].tap()
        XCTAssertTrue(app.buttons["etl-snu-login"].waitForExistence(timeout: 10))
    }

    @MainActor
    func testFakeEtlWithoutSchoolCredentials() throws {
        // iPad 실행에서 앞 시험이 돌려 둔 방향이 남지 않게 한다(아이폰은 세로만 지원).
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "fake"]
        app.launch()
        XCTAssertTrue(app.staticTexts["fake-etl-banner"].waitForExistence(timeout: 20))
        // No school-token onboarding or DEBUG sample-answer mode is used.
        XCTAssertTrue(app.buttons["chat-menu"].waitForExistence(timeout: 20))
        openDrawerEntry(app, "내 일정")
        XCTAssertTrue(app.staticTexts["RC 회로 과제"].firstMatch.waitForExistence(timeout: 20))
        XCTAssertGreaterThanOrEqual(app.buttons["뒤로"].frame.minY,
                                    app.staticTexts["fake-etl-banner"].frame.maxY - 1,
                                    "The fake-data banner must not cover the navigation controls")
        capture("fake-etl-schedule")
        app.buttons["뒤로"].tap()
        app.buttons["설정"].tap()
        let profile = app.staticTexts["가상 eTL 테스트 중"]
        for _ in 0..<5 { if profile.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(profile.exists)
        capture("fake-etl-settings")
    }

    /// 설정 → 학교 바꾸기 → "지우고 바꾸기"가 앱을 다시 열지 않고 그 자리에서 안내(학교 고르기)로 간다(2026-12-06).
    /// 학교 고르기 타일이 보이면 학교 선택·안내 완료·대화(샘플)·토큰이 메모리와 저장소에서 모두 비워진 것이다(`SchoolMode.canChoose`).
    /// 데이터를 지우므로 이름 순서로 맨 뒤에 돈다.
    @MainActor
    func testZSchoolSwitchInPlace() throws {
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ko)", "-AppleLocale", "ko_KR", "-studyData.mode", "real"]
        app.launch()
        let menu = app.buttons["chat-menu"]
        let start = app.buttons["시작하기"]
        for _ in 0..<40 where !(menu.exists || start.exists) { Thread.sleep(forTimeInterval: 0.5) }
        if !menu.exists && start.exists {
            let demo = app.buttons["샘플 데이터로 둘러보기"]
            for _ in 0..<8 {
                if demo.exists && demo.isHittable { break }
                app.swipeUp()
            }
            XCTAssertTrue(demo.exists && demo.isHittable, "Sample data entry must be reachable")
            demo.tap()
        }
        XCTAssertTrue(menu.waitForExistence(timeout: 15))
        app.buttons["설정"].firstMatch.tap()
        let switchButton = app.buttons["settings-switch-school"]
        XCTAssertTrue(app.staticTexts["ChatGPT 계정"].waitForExistence(timeout: 10))
        for _ in 0..<15 {
            if switchButton.exists && switchButton.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(switchButton.exists && switchButton.isHittable, "School switch must be reachable")
        switchButton.tap()
        let confirm = app.alerts.buttons["지우고 바꾸기"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        XCTAssertTrue(app.alerts.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "지우고 나면 학교 고르기부터")).firstMatch.exists)
        confirm.tap()
        XCTAssertTrue(start.waitForExistence(timeout: 20), "Switching must return to onboarding without relaunching")
        capture("09-school-switched")
        start.tap()
        XCTAssertTrue(app.buttons["school-snu"].waitForExistence(timeout: 10), "Onboarding must ask for the school again")
        XCTAssertTrue(app.buttons["school-yonsei"].exists && app.buttons["school-kaist"].exists)
        XCTAssertFalse(app.buttons["school-next"].isEnabled, "No school is picked after switching")
    }

    /// 홈에서 대화 하나를 연다: iPad regular 폭은 옆 목록에서 바로, 아이폰은 메뉴로 서랍을 열고 고른다.
    @MainActor
    private func openConversationFromHome(_ app: XCUIApplication, _ title: String) {
        let row = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", title)).firstMatch
        if !(row.exists && row.isHittable) { app.buttons["chat-menu"].tap() }
        XCTAssertTrue(row.waitForExistence(timeout: 5), "Conversation must be listed")
        row.tap()
        let input = app.descendants(matching: .any).matching(identifier: "chat-input").firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 10), "Opening a conversation must show the chat")
    }

    /// 서랍 항목을 연다. iPad regular 폭에서는 옆 목록에 이미 보이고, 아이폰은 메뉴로 서랍을 먼저 연다.
    /// 입력 중 키보드: 메시지 영역을 누르거나, 시트·서랍을 열면 내려가고, 시트를 닫아도 다시 올라오지 않는다.
    /// 하드웨어 키보드가 붙은 시뮬레이터처럼 화면 키보드가 뜨지 않으면 건너뛴다.
    @MainActor
    private func checkChatKeyboardDismissal(_ app: XCUIApplication) {
        let input = app.descendants(matching: .any).matching(identifier: "chat-input").firstMatch
        let keyboard = app.keyboards.firstMatch
        guard input.waitForExistence(timeout: 5) else { return }
        input.tap()
        guard keyboard.waitForExistence(timeout: 3) else { return }

        // 1) 메시지 영역(빈 대화의 안내 문구)을 누르면 내려간다.
        let empty = app.staticTexts["무엇을 도와드릴까요?"]
        if empty.exists && empty.isHittable {
            empty.tap()
            XCTAssertTrue(keyboard.waitForNonExistence(timeout: 3), "Tapping the message area must hide the keyboard")
            input.tap()
            XCTAssertTrue(keyboard.waitForExistence(timeout: 3))
        }

        // 2) 모델 시트를 열면 내려가고, 닫은 뒤에도 다시 올라오지 않는다.
        let chip = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "AI 모델")).firstMatch
        if chip.exists && chip.isHittable {
            chip.tap()
            XCTAssertTrue(keyboard.waitForNonExistence(timeout: 3), "Opening a sheet must hide the keyboard")
            let done = app.buttons["완료"].firstMatch
            XCTAssertTrue(done.waitForExistence(timeout: 5))
            done.tap()
            XCTAssertTrue(done.waitForNonExistence(timeout: 5))
            Thread.sleep(forTimeInterval: 1)
            XCTAssertFalse(keyboard.exists, "Keyboard must not come back after the sheet closes")
        }

        // 3) 아이폰: 서랍을 열면 내려간다. 서랍 오른쪽 어두운 영역을 눌러 닫는다
        //    (서랍이 화면 폭의 85%라 오른쪽 끝은 늘 덮개다. 상단바의 "새 대화"는 서랍에 가려 누를 수 없다).
        if UIDevice.current.userInterfaceIdiom == .phone {
            input.tap()
            XCTAssertTrue(keyboard.waitForExistence(timeout: 3))
            app.buttons["chat-menu"].tap()
            XCTAssertTrue(keyboard.waitForNonExistence(timeout: 3), "Opening the drawer must hide the keyboard")
            let scrim = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "대화 목록 닫기")).firstMatch
            XCTAssertTrue(scrim.waitForExistence(timeout: 3), "Drawer scrim must appear")
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            XCTAssertTrue(scrim.waitForNonExistence(timeout: 5), "Tapping the scrim must close the drawer")
            XCTAssertTrue(app.buttons["chat-menu"].waitForExistence(timeout: 5))
            Thread.sleep(forTimeInterval: 0.5)
            XCTAssertFalse(keyboard.exists, "Keyboard must not come back after the drawer closes")
        }
    }

    @MainActor
    private func openDrawerEntry(_ app: XCUIApplication, _ title: String) {
        let entry = app.buttons[title].firstMatch
        if !(entry.exists && entry.isHittable) { app.buttons["chat-menu"].tap() }
        XCTAssertTrue(entry.waitForExistence(timeout: 5))
        entry.tap()
    }

    @MainActor
    private func rotate(_ orientation: UIDeviceOrientation) {
        XCUIDevice.shared.orientation = orientation
        // 회전 애니메이션과 다시 그리기를 기다린다.
        Thread.sleep(forTimeInterval: 1.5)
    }

    @MainActor
    private func waitForLabel(_ element: XCUIElement, _ label: String) -> Bool {
        let predicate = NSPredicate(format: "label == %@", label)
        return XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: predicate, object: element)], timeout: 5) == .completed
    }

    @MainActor
    private func capture(_ name: String) {
        // 화면 전환·회전 애니메이션이 끝난 뒤 찍는다.
        Thread.sleep(forTimeInterval: 0.8)
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}

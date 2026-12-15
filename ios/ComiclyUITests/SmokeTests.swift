import XCTest

/// Launches the app on an in-memory core and walks the top-level tabs.
final class SmokeTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testLaunchAndSwitchTabs() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing"]
        app.launch()

        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 15))

        tapTab("Browse", in: app)
        XCTAssertTrue(app.staticTexts["No sources yet"].waitForExistence(timeout: 5))

        tapTab("History", in: app)
        XCTAssertTrue(app.staticTexts["Nothing read yet"].waitForExistence(timeout: 5))

        tapTab("Settings", in: app)
        XCTAssertTrue(app.staticTexts["Appearance"].waitForExistence(timeout: 5))

        tapTab("Library", in: app)
        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testEmptyLibraryBrowseButtonSwitchesTab() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing"]
        app.launch()

        let browse = app.buttons["Browse sources"]
        XCTAssertTrue(browse.waitForExistence(timeout: 15))
        browse.tap()
        XCTAssertTrue(app.staticTexts["No sources yet"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testRetappingSettingsPopsToRoot() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing"]
        app.launch()
        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 15))

        tapTab("Settings", in: app)
        let appearance = app.buttons["Appearance"].firstMatch
        XCTAssertTrue(appearance.waitForExistence(timeout: 5))
        appearance.tap()
        XCTAssertTrue(app.staticTexts["True black"].waitForExistence(timeout: 5))

        tapTab("Settings", in: app)
        XCTAssertTrue(app.staticTexts["No preferred tracker"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["True black"].exists)
    }

    @MainActor
    func testOnboardingFlow() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing", "-ui-onboarding"]
        app.launch()

        XCTAssertTrue(app.staticTexts["Welcome to Comicly"].waitForExistence(timeout: 15))
        app.buttons["onboarding.getStarted"].tap()
        XCTAssertTrue(app.staticTexts["Add where to read from"].waitForExistence(timeout: 5))
        app.buttons["onboarding.continue"].tap()
        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 5))
    }

    /// Tab items are buttons in `tabBars` on iOS 17–18; iOS 26's floating tab bar exposes them
    /// differently, so fall back to any element with that label that isn't a title.
    @MainActor
    private func tapTab(_ label: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[label]
        if tab.waitForExistence(timeout: 2) {
            tab.tap()
            return
        }
        let predicate = NSPredicate(
            format: "label == %@ AND elementType != %d AND elementType != %d",
            label,
            XCUIElement.ElementType.staticText.rawValue,
            XCUIElement.ElementType.navigationBar.rawValue
        )
        let any = app.descendants(matching: .any).matching(predicate).firstMatch
        guard any.waitForExistence(timeout: 3) else {
            XCTFail("No tab item labelled \(label). Accessibility tree:\n\(app.debugDescription)")
            return
        }
        any.tap()
    }
}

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
        XCTAssertTrue(app.navigationBars["Browse"].waitForExistence(timeout: 5))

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
        XCTAssertTrue(app.navigationBars["Browse"].waitForExistence(timeout: 5))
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

    /// M1 done-when, on the demo source: browse, open a title, add it to a folder, see it in
    /// Library and History.
    @MainActor
    func testAddTitleFromDemoSource() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing"]
        app.launch()
        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 15))

        tapTab("Browse", in: app)
        let demo = app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Demo'")).firstMatch
        XCTAssertTrue(demo.waitForExistence(timeout: 10))
        demo.tap()

        let tile = app.buttons.matching(identifier: "manga.tile").firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 10))
        tile.tap()

        let add = app.buttons["title.add"]
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        let reading = app.buttons["Reading"].firstMatch
        if reading.waitForExistence(timeout: 5) { reading.tap() }
        app.buttons["folderPicker.done"].tap()
        XCTAssertTrue(app.buttons["title.inLibrary"].waitForExistence(timeout: 10))

        tapTab("Library", in: app)
        XCTAssertTrue(app.buttons.matching(identifier: "library.tile").firstMatch.waitForExistence(timeout: 10))

        tapTab("History", in: app)
        XCTAssertTrue(app.buttons.matching(identifier: "history.entry").firstMatch.waitForExistence(timeout: 10)
            || app.cells.firstMatch.waitForExistence(timeout: 2))
    }

    /// True black shows only while the app is dark, and appears live when the theme changes.
    @MainActor
    func testTrueBlackOnlyInDark() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing", "-ui-theme", "light"]
        app.launch()
        XCTAssertTrue(app.staticTexts["Your library is empty"].waitForExistence(timeout: 15))

        tapTab("Settings", in: app)
        let appearance = app.buttons["Appearance"].firstMatch
        XCTAssertTrue(appearance.waitForExistence(timeout: 5))
        appearance.tap()
        XCTAssertTrue(app.buttons["Dark"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.switches["settings.trueBlack"].exists)

        app.buttons["Dark"].tap()
        XCTAssertTrue(app.switches["settings.trueBlack"].waitForExistence(timeout: 5))

        app.buttons["Light"].tap()
        let gone = NSPredicate(format: "exists == false")
        expectation(for: gone, evaluatedWith: app.switches["settings.trueBlack"])
        waitForExpectations(timeout: 5)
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

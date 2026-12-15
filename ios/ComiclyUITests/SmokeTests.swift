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

    /// Tab bar buttons live in `tabBars` on iOS 17–18; fall back to any button with the label.
    @MainActor
    private func tapTab(_ label: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[label]
        if tab.waitForExistence(timeout: 3) {
            tab.tap()
        } else {
            app.buttons[label].firstMatch.tap()
        }
    }
}

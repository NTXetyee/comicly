import XCTest

/// Captures the M0 screens in dark, light and true black for comparison with the design mockups.
/// Writes PNGs to `$SCREENSHOT_DIR` (CI sets `TEST_RUNNER_SCREENSHOT_DIR`) and attaches them to
/// the result bundle. Navigation misses are logged, not failed: this test documents, the smoke
/// test asserts.
final class ScreenshotTests: XCTestCase {
    @MainActor
    func testCaptureM0Screens() throws {
        for theme in ["dark", "light", "black"] {
            let app = XCUIApplication()
            app.launchArguments = ["-ui-testing", "-ui-theme", theme, "-ui-sample-folders"]
            app.launch()
            guard app.staticTexts["Your library is empty"].waitForExistence(timeout: 15) else {
                shoot(app, "L12-\(theme)-unexpected")
                continue
            }
            shoot(app, "L12-\(theme)")

            tap(tab: "Settings", in: app)
            _ = app.staticTexts["Appearance"].waitForExistence(timeout: 5)
            shoot(app, "T1-\(theme)")

            if open(row: "Appearance", in: app) { shoot(app, "T2-\(theme)"); back(app) }
            if open(row: "Library", in: app) {
                shoot(app, "T3-\(theme)")
                if open(row: "Edit folders", in: app) { shoot(app, "L6-\(theme)"); back(app) }
                back(app)
            }
            if scrollTo(row: "About", in: app), open(row: "About", in: app) { shoot(app, "T12-\(theme)") }

            if theme == "dark" {
                tap(tab: "Browse", in: app)
                shoot(app, "B-empty-dark")
                tap(tab: "Search", in: app)
                shoot(app, "S-empty-dark")
            }
            app.terminate()
        }
    }

    @MainActor
    func testCaptureOnboarding() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-ui-testing", "-ui-onboarding", "-ui-theme", "dark"]
        app.launch()
        guard app.staticTexts["Welcome to Comicly"].waitForExistence(timeout: 15) else { return }
        shoot(app, "O1-dark")
        app.buttons["onboarding.getStarted"].tap()
        if app.staticTexts["Add where to read from"].waitForExistence(timeout: 5) {
            shoot(app, "O4-dark")
        }
    }

    @MainActor
    private func shoot(_ app: XCUIApplication, _ name: String) {
        let idiom = UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone"
        let shot = app.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = "\(name)-\(idiom)"
        attachment.lifetime = .keepAlways
        add(attachment)
        if let dir = ProcessInfo.processInfo.environment["SCREENSHOT_DIR"] {
            try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            try? shot.pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name)-\(idiom).png"))
        }
    }

    /// Rows are buttons on iPhone (NavigationLink) and cells/buttons on iPad.
    @MainActor
    private func open(row label: String, in app: XCUIApplication) -> Bool {
        // The last match is the settings list; earlier ones can be iPad sidebar tabs ("Library").
        let matches = app.buttons.matching(identifier: label)
        _ = matches.firstMatch.waitForExistence(timeout: 3)
        let button = matches.element(boundBy: max(matches.count - 1, 0))
        if button.exists, button.isHittable {
            button.tap()
            _ = app.navigationBars[label].waitForExistence(timeout: 3)
            sleep(1)
            return true
        }
        let text = app.staticTexts[label].firstMatch
        if text.exists, text.isHittable {
            text.tap()
            sleep(1)
            return true
        }
        print("Screenshot: row \(label) not found")
        return false
    }

    @MainActor
    private func scrollTo(row label: String, in app: XCUIApplication) -> Bool {
        let row = app.staticTexts[label].firstMatch
        for _ in 0..<4 where !(row.exists && row.isHittable) {
            app.swipeUp()
        }
        return row.exists
    }

    @MainActor
    private func back(_ app: XCUIApplication) {
        // On iPad the settings detail has no back button; nothing to do.
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        let back = app.navigationBars.buttons.element(boundBy: 0)
        if back.exists { back.tap() }
        sleep(1)
    }

    @MainActor
    private func tap(tab label: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[label]
        if tab.waitForExistence(timeout: 2) {
            tab.tap()
        } else {
            let predicate = NSPredicate(
                format: "label == %@ AND elementType != %d AND elementType != %d",
                label,
                XCUIElement.ElementType.staticText.rawValue,
                XCUIElement.ElementType.navigationBar.rawValue
            )
            let any = app.descendants(matching: .any).matching(predicate).firstMatch
            if any.waitForExistence(timeout: 3) { any.tap() }
        }
        sleep(1)
    }
}

import XCTest

/// Starts the app on its in-memory core and finds things in it.
@MainActor
struct Driver {
    let app = XCUIApplication()
    private static var count = 0

    init(_ arguments: String..., orientation: UIDeviceOrientation = .portrait) {
        XCUIDevice.shared.orientation = orientation
        app.launchArguments = ["-ui-testing"] + arguments
        app.launch()
    }

    /// The whole screen, for a person to look at: `$SHOTS/01-name.png`.
    func shot(_ name: String) {
        guard let folder = ProcessInfo.processInfo.environment["SHOTS"] else { return }
        Self.count += 1
        let picture = XCUIScreen.main.screenshot().pngRepresentation
        let test = ProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"].map { $0.contains("mini") ? "mini" : $0.contains("iPad") ? "large" : "iphone" } ?? ""
        try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
        try? picture.write(to: URL(fileURLWithPath: folder).appendingPathComponent(String(format: "%@-%02d-%@.png", test, Self.count, name)))
    }

    /// Anything with this identifier or label, once it is there.
    @discardableResult
    func see(_ name: String, _ seconds: TimeInterval = 10, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "identifier == %@ OR label == %@", name, name)).firstMatch
        if !found.waitForExistence(timeout: seconds) {
            shot("missing-\(name)")
            XCTFail("Not on screen: \(name)\n\(app.debugDescription.prefix(6000))", file: file, line: line)
        }
        return found
    }

    /// Waits until nothing with this identifier or label is left.
    func gone(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = app.descendants(matching: .any).matching(NSPredicate(format: "identifier == %@ OR label == %@", name, name)).firstMatch
        if !element.waitForNonExistence(timeout: 10) { shot("still-\(name)"); XCTFail("Still on screen: \(name)", file: file, line: line) }
    }

    func has(_ name: String, _ seconds: TimeInterval = 0.5) -> Bool {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier == %@ OR label == %@", name, name)).firstMatch.waitForExistence(timeout: seconds)
    }

    func tap(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = see(name, file: file, line: line)
        if element.isHittable { element.tap() } else { element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
    }

    /// A row of a long list: scrolls down to it first.
    func row(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = app.descendants(matching: .any).matching(identifier: name).firstMatch
        // `exists` and not a short wait: on a busy Mac one look takes longer than that, and it scrolls past the row.
        for _ in 0..<5 where !(element.exists && element.isHittable) { app.swipeUp(velocity: .slow) }
        tap(name, file: file, line: line)
    }

    /// Flips a switch and checks that it did: a tap on its words does nothing.
    func flip(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = app.switches[name].firstMatch
        XCTAssertTrue(element.waitForExistence(timeout: 10), "No switch \(name)", file: file, line: line)
        let before = element.value as? String
        let inner = element.switches.firstMatch
        if inner.exists { inner.tap() } else { element.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap() }
        rest(0.5)
        XCTAssertNotEqual(element.value as? String, before, "\(name) didn't change", file: file, line: line)
    }

    func button(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = app.buttons[name].firstMatch
        if !element.waitForExistence(timeout: 10) { shot("missing-\(name)"); XCTFail("No button \(name)", file: file, line: line) }
        element.tap()
    }

    /// The n-th element with this identifier.
    func item(_ identifier: String, _ index: Int = 0, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let element = app.descendants(matching: .any).matching(identifier: identifier).element(boundBy: index)
        if !element.waitForExistence(timeout: 10) { shot("missing-\(identifier)"); XCTFail("Not on screen: \(identifier) \(index)", file: file, line: line) }
        return element
    }

    /// How many are on screen. The library's other folders are beside it, with their titles.
    func visible(_ identifier: String) -> Int {
        let all = app.descendants(matching: .any).matching(identifier: identifier).allElementsBoundByIndex
        return all.count { app.frame.intersects($0.frame) }
    }

    /// The sidebar of an upright iPad, where the tabs are that don't fit in the bar.
    func openSidebar() {
        let toggle = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'sidebar' OR identifier CONTAINS[c] 'sidebar'")).firstMatch
        if toggle.waitForExistence(timeout: 5) { toggle.tap() }
    }

    /// A tab, in the bar at the top (iPad) or the bottom (iPhone), or in the sidebar.
    func tab(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let inBar = app.tabBars.buttons[name].firstMatch
        if inBar.waitForExistence(timeout: 3) { return inBar.tap() }
        if app.frame.width > 700, app.frame.width < app.frame.height { openSidebar() }
        // With titles in it, the library is a list of its own in the sidebar.
        let library = app.descendants(matching: .any).matching(identifier: "sidebar.all").firstMatch
        if ["Library", "Kitaplık", "Kütüphane"].contains(name), library.waitForExistence(timeout: 3) { return library.tap() }
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND elementType != %d AND elementType != %d", name, XCUIElement.ElementType.staticText.rawValue, XCUIElement.ElementType.navigationBar.rawValue)).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: 5), "No tab \(name)", file: file, line: line)
        found.tap()
    }

    /// Taps a place on the screen: 0…1 across and down.
    func tap(x: CGFloat, y: CGFloat) { app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y)).tap() }

    func drag(from: CGVector, to: CGVector) {
        app.coordinate(withNormalizedOffset: from).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: to), withVelocity: .fast, thenHoldForDuration: 0)
    }

    /// Apple's own check of what is on screen: names for VoiceOver, sizes to tap, contrast, text that is cut off. Each finding is
    /// a line "AUDIT" in the log. Without its text size checks: they name every text, the system's own too, and take most of the
    /// time. `testLargeText` has pictures of that.
    func audit(_ page: String) {
        do {
            try app.performAccessibilityAudit(for: [.contrast, .hitRegion, .sufficientElementDescription, .trait]) { issue in
                let element = issue.element
                let name = element.map { "\($0.elementType.rawValue) \($0.identifier) “\($0.label.prefix(50))” \($0.frame.integral)" } ?? "?"
                print("AUDIT \(page): \(issue.compactDescription) | \(name)")
                return true
            }
        } catch { print("AUDIT \(page): couldn't run, \(error)") }
    }

    func back() { app.navigationBars.buttons.element(boundBy: 0).tap() }

    /// Waits for pictures to be drawn.
    func rest(_ seconds: Double = 0.8) { Thread.sleep(forTimeInterval: seconds) }

    /// Waits until the reader's chip says this, with the bars hidden.
    func chip(_ text: String, file: StaticString = #filePath, line: UInt = #line) {
        let chip = app.staticTexts["reader.chip"].firstMatch
        let right = NSPredicate(format: "label == %@", text)
        let done = XCTNSPredicateExpectation(predicate: right, object: chip)
        if XCTWaiter().wait(for: [done], timeout: 12) != .completed {
            shot("wrong-chip")
            XCTFail("The reader is at \(chip.exists ? chip.label : "no chip"), not \(text)", file: file, line: line)
        }
    }
}

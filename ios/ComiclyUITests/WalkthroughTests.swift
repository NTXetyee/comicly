import XCTest

/// Uses the app like a reader would, on the demo source, and photographs every step.
@MainActor
final class WalkthroughTests: XCTestCase {
    override func setUp() async throws { continueAfterFailure = false }

    /// Opens a title of the demo source. The sixth is manga, with 40 chapters of 6 pages and a page of text; the first is a
    /// long strip.
    private func openTitle(_ driver: Driver, _ index: Int = 5) {
        driver.tab("Browse")
        let demo = driver.app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Demo'")).firstMatch
        XCTAssertTrue(demo.waitForExistence(timeout: 15))
        demo.tap()
        driver.item("manga.tile", index).tap()
        driver.see("title.read")
    }

    func testBrowseToLibrary() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.shot("library-empty")
        driver.tab("Browse")
        driver.rest()
        driver.shot("browse")
        openTitle(driver)
        driver.rest()
        driver.shot("title")
        driver.tap("title.add")
        driver.tap("folderPicker.reading")
        driver.shot("folder-picker")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.shot("title-in-library")

        // A second title, and both in the library.
        driver.back()
        driver.item("manga.tile", 1).tap()
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tab("Library")
        XCTAssertEqual(driver.visible("library.tile"), 2)
        driver.rest()
        driver.shot("library")
        driver.tap("library.display")
        driver.rest()
        driver.shot("library-display")
        driver.tap(x: 0.1, y: 0.9)

        // Selecting: a long press on a cover, then the bar.
        driver.item("library.tile").press(forDuration: 2)
        driver.see("Select")
        driver.rest()
        driver.shot("library-menu")
        driver.tap("library.select")
        driver.see("Download unread")
        driver.item("library.tile", 1).tap()
        driver.see("2 selected")
        driver.shot("library-selection")
        driver.tap("Mark read")
        driver.see("All · 2 titles · 2 titles marked read")
        driver.shot("library-marked")
    }

    /// The reader in manga direction, which is how the owner reads.
    func testReadMangaUpright() {
        let driver = Driver()
        openTitle(driver)
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest(1.5)
        driver.shot("reader-first-page")

        // The left side goes forward: the next page comes in from the left.
        driver.tap(x: 0.1, y: 0.5)
        driver.chip("Ch. 1 · 28%")
        driver.shot("reader-tapped")
        // Swiping to the right turns too, and back the other way.
        driver.drag(from: CGVector(dx: 0.25, dy: 0.5), to: CGVector(dx: 0.8, dy: 0.5))
        driver.chip("Ch. 1 · 42%")
        driver.drag(from: CGVector(dx: 0.75, dy: 0.5), to: CGVector(dx: 0.2, dy: 0.5))
        driver.chip("Ch. 1 · 28%")
        driver.tap(x: 0.9, y: 0.5)
        driver.chip("Ch. 1 · 14%")

        // Quick taps all count.
        for _ in 0..<3 { driver.tap(x: 0.1, y: 0.5) }
        driver.chip("Ch. 1 · 57%")
        driver.rest()
        driver.shot("reader-wide-page")

        // Zoom in the middle, move the page, and out again.
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        driver.rest()
        driver.shot("reader-zoomed")
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        driver.rest()

        // The middle brings the bars.
        driver.tap(x: 0.5, y: 0.6)
        driver.see("reader.slider")
        driver.tap("reader.chapters")
        driver.rest(1.5)
        driver.shot("reader-chapters")
        // The list opens where you are, not at the newest chapter.
        XCTAssertTrue(driver.app.buttons.matching(NSPredicate(format: "label CONTAINS 'Reading now'")).firstMatch.isHittable)
        driver.tap(x: 0.1, y: 0.9)
        driver.rest(0.5)
        driver.tap("reader.settings")
        driver.rest()
        driver.shot("reader-settings")
        driver.tap(x: 0.1, y: 0.9)
        driver.rest(0.5)

        // The page's menu.
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).press(forDuration: 2)
        driver.see("Save image")
        driver.rest()
        driver.shot("reader-page-menu")
        // Closing it on the side that goes forward doesn't turn the page.
        driver.tap(x: 0.04, y: 0.97)
        driver.rest()
        if driver.has("reader.slider") { driver.tap(x: 0.5, y: 0.6) }
        driver.chip("Ch. 1 · 57%")

        // On to the end of the chapter: page 5 to 7, the end page, the next chapter.
        for percent in [71, 85, 100] {
            driver.tap(x: 0.1, y: 0.5)
            driver.chip("Ch. 1 · \(percent)%")
        }
        XCTAssertTrue(driver.app.textViews.firstMatch.exists, "Page 7 is text")
        driver.shot("reader-text-page")
        driver.tap(x: 0.1, y: 0.5)
        driver.see("reader.continue")
        driver.rest()
        driver.shot("reader-end")
        driver.drag(from: CGVector(dx: 0.25, dy: 0.3), to: CGVector(dx: 0.8, dy: 0.3))
        driver.chip("Ch. 2 · 14%")
        // Back past the first page: the last chapter's end.
        driver.drag(from: CGVector(dx: 0.75, dy: 0.3), to: CGVector(dx: 0.2, dy: 0.3))
        driver.chip("Ch. 1 · 100%")

        driver.tap(x: 0.5, y: 0.6)
        driver.tap("reader.close")
        driver.see("title.read")
        driver.rest()
        driver.shot("title-after-reading")

        driver.tab("History")
        driver.rest()
        driver.shot("history")
    }

    func testReadTurned() {
        let driver = Driver()
        openTitle(driver)
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.tap(x: 0.1, y: 0.5)
        driver.chip("Ch. 1 · 28%")
        // Turning the iPad keeps the page and shows it with its neighbour.
        XCUIDevice.shared.orientation = .landscapeLeft
        driver.rest(2)
        driver.chip("Ch. 1 · 42%")
        driver.shot("reader-two-pages")
        driver.tap(x: 0.1, y: 0.5)
        driver.rest()
        driver.shot("reader-wide-alone")
        driver.tap(x: 0.5, y: 0.6)
        driver.rest()
        driver.shot("reader-two-pages-bars")
        XCUIDevice.shared.orientation = .portrait
        driver.rest(2)
        driver.shot("reader-turned-back")
        driver.tap("reader.close")
        driver.see("title.read")
    }

    func testLongStrip() {
        let driver = Driver("-ui-pages", "tall")
        openTitle(driver, 0)
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest(1.5)
        driver.shot("strip-bars")
        driver.tap(x: 0.5, y: 0.5)
        driver.rest()
        driver.shot("strip-start")
        for _ in 0..<3 { driver.drag(from: CGVector(dx: 0.5, dy: 0.8), to: CGVector(dx: 0.5, dy: 0.2)) }
        driver.rest(1.5)
        driver.shot("strip-scrolled")
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        driver.rest()
        driver.shot("strip-zoomed")
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        driver.rest()
        let goOn = driver.app.buttons["reader.continue"].firstMatch
        for _ in 0..<20 where !goOn.isHittable { driver.drag(from: CGVector(dx: 0.5, dy: 0.85), to: CGVector(dx: 0.5, dy: 0.1)) }
        driver.rest(1)
        XCTAssertTrue(goOn.isHittable, "The strip ends with the next chapter")
        driver.shot("strip-end")
        // The next chapter opens as you were reading: without the bars.
        driver.tap("reader.continue")
        driver.chip("Ch. 2 · 14%")
        driver.shot("strip-next-chapter")
    }

    func testAPageThatFails() {
        let driver = Driver("-ui-fail-page", "2")
        openTitle(driver)
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.tap(x: 0.1, y: 0.5)
        driver.see("reader.retryPage")
        driver.rest()
        driver.shot("reader-failed-page")
    }

    func testSelectChaptersAndDownload() {
        let driver = Driver()
        openTitle(driver)
        driver.item("title.chapter").press(forDuration: 2)
        driver.see("Select")
        driver.rest()
        driver.shot("chapter-menu")
        driver.tap("title.select")
        driver.item("title.chapter", 1).tap()
        driver.see("2 selected")
        driver.shot("chapter-selection")
        driver.tap("Download")
        driver.see("title.read")
        driver.rest(2)
        driver.shot("title-downloading")
        driver.tab("Downloads")
        driver.rest()
        driver.shot("downloads")
        driver.tab("Updates")
        driver.rest()
        driver.shot("updates")
    }

    func testSearch() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.tab("Search")
        driver.rest()
        driver.shot("search")
        let field = driver.app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("crimson\n")
        driver.see("search.result")
        driver.rest()
        driver.shot("search-results")
    }

    func testChangeSource() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.tab("Browse")
        driver.tap("browse.get.comicly.demo-ja")
        driver.rest(1.5)
        openTitle(driver)
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tap("title.more")
        driver.rest()
        driver.shot("title-more")
        driver.tap("Change source")
        driver.item("candidate").tap()
        driver.rest(1.5)
        driver.shot("change-source")
        driver.tap("changeSource.switch")
        driver.see("ja The Lunar Blade", 15)
        driver.see("title.inLibrary")
        driver.rest()
        driver.shot("changed-source")
        driver.tap("title.tracking")
        driver.rest(1.5)
        driver.shot("tracking-signed-out")
    }

    func testMoveTitles() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.tab("Browse")
        driver.tap("browse.get.comicly.demo-ja")
        driver.rest(1.5)
        openTitle(driver)
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.back()
        driver.item("manga.tile", 1).tap()
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tab("Library")
        driver.item("library.tile").press(forDuration: 2)
        driver.tap("library.select")
        driver.item("library.tile", 1).tap()
        driver.see("2 selected")
        driver.tap("Change source")
        driver.see("Move 2 titles")
        driver.rest()
        driver.shot("move-pick")
        // The tab bar behind the sheet has a button "Search" too.
        driver.app.navigationBars["Move 2 titles"].buttons["Search"].tap()
        driver.rest(3)
        // A match for each, picked by hand: then both can move, whatever was suggested.
        for index in 0..<2 {
            driver.item("move.title", index).tap()
            driver.see("candidate")
            driver.rest()
            if index == 0 { driver.shot("move-correct") }
            driver.item("candidate").tap()
            driver.rest()
        }
        // Beside the sheet: it stays, with what was picked.
        driver.tap(x: 0.5, y: 0.87)
        driver.rest()
        driver.see("Move 2")
        driver.shot("move-review")
        driver.button("Move 2")
        driver.see("2 titles moved.", 20)
        driver.rest()
        driver.shot("move-done")
        // Closed without Done: the selection ends all the same.
        driver.tap(x: 0.5, y: 0.87)
        driver.rest()
        XCTAssertEqual(driver.app.descendants(matching: .any).matching(identifier: "library.tile").count, 2)
        XCTAssertFalse(driver.has("2 selected"))
        driver.shot("moved-library")
    }

    /// With a stand-in for the tracker (`UITracker`): what waits is sent, a change is undone, a title is linked to a source.
    func testSyncCenter() {
        let driver = Driver("-ui-tracker")
        driver.see("Your library is empty", 30)
        driver.tab("Settings")
        driver.tap("settings.tracking")
        driver.see("Signed in as reader")
        driver.rest()
        driver.shot("tracking-connected")
        driver.app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Sync center'")).firstMatch.tap()
        driver.see("Waiting to send")
        driver.rest()
        driver.shot("sync-center")
        driver.tap("Undo: The Glass Orchard → Plan to Read")
        driver.gone("Undo: The Glass Orchard → Plan to Read")
        driver.tap("Sync now")
        driver.gone("Waiting to send")
        driver.see("AniList · in sync")
        driver.rest()
        driver.shot("sync-center-sent")

        driver.tap("2 titles have no source yet")
        driver.see("2 titles to link")
        driver.rest()
        driver.shot("link-titles")
        driver.tap("Link The Silent Blade to a source")
        driver.item("link.candidate").tap()
        driver.rest()
        driver.shot("link-sheet")
        driver.app.navigationBars["Link to a source"].buttons["Link"].tap()
        driver.see("1 title to link")
        driver.see("Options for The Silent Blade")
        driver.tap("Keep The Ember Crown and stop tracking it")
        driver.gone("Keep The Ember Crown and stop tracking it")
        driver.rest()
        driver.shot("linked")
        driver.tab("Library")
        driver.see("library.tile")
    }

    /// A title on the preferred tracker and on one edited by hand: found, changed, stopped.
    func testTrackingSheet() {
        let driver = Driver("-ui-tracker")
        driver.see("Your library is empty", 30)
        openTitle(driver)
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tap("title.tracking")
        driver.item("tracking.result").tap()
        driver.rest()
        driver.shot("tracking-find")
        let bar = driver.app.navigationBars["Tracking"]
        bar.buttons["Track"].tap()
        driver.gone("tracking.result")

        driver.tap("title.tracking")
        driver.see("Stop tracking")
        driver.rest()
        XCTAssertFalse(bar.buttons["Save"].isEnabled, "Nothing changed yet")
        driver.app.steppers.firstMatch.buttons.element(boundBy: 1).tap()
        XCTAssertTrue(bar.buttons["Save"].isEnabled)
        driver.shot("tracking-edit")
        bar.buttons["Save"].tap()
        driver.gone("Stop tracking")
        driver.tap("title.tracking")
        driver.see("Stop tracking")
        XCTAssertEqual(driver.app.textFields["Chapters read"].value as? String, "1")

        // A tracker edited by hand, signed in from here.
        driver.app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Kitsu'")).firstMatch.tap()
        driver.see("signin.user")
        driver.rest(1.5)
        driver.shot("tracking-sign-in")
        // The keyboard is up for the name; Return goes on to the password, and then signs in.
        driver.app.typeText("reader@example.com\n")
        driver.rest()
        driver.app.typeText("secret\n")
        driver.gone("signin.user")
        driver.rest()
        driver.app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Kitsu'")).firstMatch.tap()
        driver.item("tracking.result").tap()
        driver.app.navigationBars["Kitsu"].buttons["Track"].tap()
        driver.see("Stop tracking")
        driver.rest()
        driver.shot("tracking-two")
        driver.tap("Stop tracking")
        driver.see("Also remove it from my list")
        driver.rest()
        driver.shot("tracking-stop")
        driver.app.alerts.buttons["Stop tracking"].tap()
        driver.gone("Stop tracking")
        driver.see("title.tracking")
    }

    func testOnboarding() {
        let driver = Driver("-ui-onboarding")
        driver.see("Welcome to Comicly", 30)
        driver.shot("welcome")
        driver.tap("onboarding.getStarted")
        driver.see("Pick your preferred tracker")
        driver.shot("onboarding-tracker")
        driver.tap("onboarding.skip")
        driver.see("Add where to read from")
        driver.shot("onboarding-sources")
        driver.tap("onboarding.continue")
        driver.see("Sharper pages, if you want them")
        driver.rest(12)
        driver.shot("onboarding-upscaling")
        driver.tap("onboarding.finish")
        driver.see("Your library is empty")
    }

    /// The tabs that don't fit in the bar of an upright iPad.
    func testSidebar() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        XCTAssertFalse(driver.app.buttons["Next Page"].exists, "The bar has more tabs than it shows")
        driver.openSidebar()
        driver.rest(2.5)
        driver.shot("sidebar")
        driver.app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.8)).tap()
        for name in ["History", "Downloads", "Settings"] {
            driver.tab(name)
            driver.rest(1.5)
            driver.shot("sidebar-\(name)")
        }
    }

    func testRetappingSettingsGoesBack() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.tab("Settings")
        driver.tap("settings.appearance")
        driver.see("settings.theme")
        driver.tab("Settings")
        driver.see("settings.reader")
        XCTAssertFalse(driver.has("settings.theme"))
    }

    // MARK: The App Store version

    /// Only for that version (.github/workflows/ios-store.yml): nothing in it speaks of installing sources.
    func testStoreVersion() {
        let driver = Driver("-ui-onboarding")
        driver.see("Your files and your server", 30)
        driver.rest()
        driver.shot("store-welcome")
        driver.tap("onboarding.getStarted")
        driver.tap("onboarding.skip")
        driver.see("Sharper pages, if you want them")
        XCTAssertFalse(driver.has("Add where to read from"))
        driver.rest(12)
        driver.tap("onboarding.finish")
        driver.see("Your library is empty")
        driver.rest()
        driver.shot("store-library")
        driver.tab("Browse")
        driver.see("No server yet")
        driver.rest()
        driver.shot("store-browse")
        driver.tap("browse.addServer")
        driver.see("server.address")
        driver.app.typeText("127.0.0.1:25699\n")
        driver.app.typeText("reader\n")
        driver.app.typeText("secret\n")
        driver.gone("server.address")
        driver.see("server.menu")
        driver.rest()
        driver.shot("store-server")
        XCTAssertFalse(driver.has("Installed") || driver.has("Available from your source lists"))
        driver.tab("Settings")
        driver.see("settings.backups")
        XCTAssertFalse(driver.has("settings.sourceLists") || driver.has("settings.advanced"))
        driver.rest()
        driver.shot("store-settings")
        driver.row("settings.about")
        driver.see("Privacy policy")
        XCTAssertFalse(driver.has("Aidoku") || driver.has("Check for updates"))
        driver.rest()
        driver.shot("store-about")
    }

    // MARK: Servers

    /// Against scripts/fake-komga.py on the Mac: pictures come over plain http here, as from a Komga at home.
    func testKomgaServer() {
        let driver = Driver()
        driver.tab("Browse")
        driver.tap("browse.add")
        driver.tap("browse.addServer")
        driver.see("server.address")
        driver.rest()
        driver.shot("server-add")
        driver.app.typeText("127.0.0.1:25699\n")
        driver.app.typeText("reader\n")
        driver.app.typeText("wrong\n")
        driver.see("server.failure", 15)
        driver.rest()
        driver.shot("server-refused")
        let password = driver.item("server.password")
        password.tap()
        password.typeText(XCUIKeyboardKey.delete.rawValue + "secret\n")
        driver.gone("server.address")
        let library = driver.app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Paper Shelf'")).firstMatch
        XCTAssertTrue(library.waitForExistence(timeout: 10), "Its library isn't in Browse")
        driver.rest()
        driver.shot("server-browse")
        library.tap()
        driver.item("manga.tile").tap()
        driver.see("title.read")
        driver.rest(1.5)
        driver.shot("server-title")
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest(1.5)
        driver.shot("server-reader")
        driver.tap("reader.close")
        driver.back()
        driver.back()
        driver.tap("server.menu")
        driver.tap("Remove server")
        driver.rest()
        driver.shot("server-remove")
        driver.app.alerts.buttons["Remove server"].tap()
        driver.gone("server.menu")
    }

    // MARK: Files

    func testOwnFile() {
        let driver = Driver("-ui-open", "comic")
        // Added and shown by itself.
        driver.see("title.read", 30)
        driver.see("Harbor Lights")
        driver.rest(1.5)
        driver.shot("own-file-title")
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest(1.5)
        driver.shot("own-file-reader")
        driver.tap("reader.settings")
        driver.rest()
        driver.shot("own-file-reader-settings")
        // Cut and whole.
        driver.flip("reader.crop")
        driver.rest(1)
        driver.shot("own-file-whole-page")
        driver.tap(x: 0.1, y: 0.95)
        driver.rest(0.5)
        driver.tap("reader.close")
        driver.tab("Library")
        driver.rest()
        driver.shot("own-file-library")
        // Its files go with it, and so does its page.
        driver.item("library.tile").tap()
        driver.tap("title.more")
        driver.tap("Remove from library")
        driver.button("Remove")
        driver.see("Your library is empty")
    }

    func testBackup() {
        let driver = Driver("-ui-open", "backup")
        driver.see("import.start", 30)
        driver.rest()
        driver.shot("import-preview")
        driver.tap("import.start")
        driver.see("import.close", 30)
        driver.rest()
        driver.shot("import-done")
        driver.tap("import.close")
        driver.see("import.pick")
        driver.tab("Library")
        driver.item("library.tile", 3)
        driver.rest()
        driver.shot("import-library")
        // Across the covers to the next folder, which is empty, and back.
        driver.drag(from: CGVector(dx: 0.8, dy: 0.7), to: CGVector(dx: 0.15, dy: 0.7))
        driver.see("Nothing in this folder")
        driver.rest()
        driver.shot("folder-swiped")
        driver.drag(from: CGVector(dx: 0.2, dy: 0.7), to: CGVector(dx: 0.85, dy: 0.7))
        driver.item("library.tile", 3)
        // The same folder from the sidebar: a page of the library, not one more tab in the bar.
        driver.openSidebar()
        driver.see("sidebar.folder")
        driver.rest()
        driver.shot("sidebar-folders")
        driver.item("sidebar.folder").tap()
        driver.see("Nothing in this folder")
        driver.gone("sidebar.folder")
        XCTAssertFalse(driver.app.tabBars.buttons["Reading"].exists, "The folder came into the bar")
        driver.shot("folder-from-sidebar")
        // Closed without choosing anything, the bar has Library again as well.
        driver.openSidebar()
        driver.see("sidebar.folder")
        driver.tap(x: 0.9, y: 0.8)
        driver.gone("sidebar.folder")
        driver.rest()
        driver.shot("sidebar-closed")
        // Settings opens over the page, and Back leads to the folder again.
        driver.tap("toolbar.settings")
        driver.tap("settings.about")
        driver.see("Privacy policy")
        driver.rest()
        driver.shot("settings-over-library")
        driver.app.navigationBars.buttons.element(boundBy: 0).tap()
        driver.see("settings.about")
        driver.app.navigationBars.buttons.element(boundBy: 0).tap()
        driver.see("Nothing in this folder")
    }

    // MARK: Other sizes

    func testWideWindow() {
        let driver = Driver(orientation: .landscapeLeft)
        openTitle(driver)
        driver.rest()
        driver.shot("title-wide")
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tab("Library")
        driver.rest()
        driver.shot("library-wide")
        driver.tab("Settings")
        driver.rest()
        driver.shot("settings-wide")
        driver.tap("settings.reader")
        driver.rest()
        driver.shot("settings-reader-wide")
        openTitle(driver)
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.tap(x: 0.1, y: 0.5)
        driver.rest(1.5)
        driver.shot("reader-wide")
    }

    func testPhone() {
        let driver = Driver()
        openTitle(driver)
        driver.rest()
        driver.shot("title")
        driver.tap("title.add")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest(1)
        driver.shot("reader")
        driver.tap(x: 0.1, y: 0.5)
        driver.chip("Ch. 1 · 28%")
        driver.shot("reader-hidden-bars")
        driver.tap(x: 0.5, y: 0.6)
        driver.tap("reader.settings")
        driver.rest()
        driver.shot("reader-settings")
        driver.drag(from: CGVector(dx: 0.5, dy: 0.55), to: CGVector(dx: 0.5, dy: 0.98))
        driver.rest()
        driver.tap("reader.close")
        driver.tab("Library")
        driver.rest()
        driver.shot("library")
        driver.tab("Settings")
        driver.rest()
        driver.shot("settings")
        driver.tap("settings.tracking")
        driver.rest()
        driver.shot("tracking")
    }
}

/// Every settings page, and the looks: light, true black, very large text.
@MainActor
final class LooksTests: XCTestCase {
    override func setUp() async throws { continueAfterFailure = true }

    func testSettingsPages() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.tab("Settings")
        driver.rest()
        driver.shot("settings")
        for page in ["appearance", "library", "reader", "upscaling", "downloads", "tracking", "deviceSync", "sourceLists", "backups", "advanced", "about"] {
            driver.row("settings.\(page)")
            driver.rest(page == "upscaling" ? 12 : 0.7)
            driver.shot("settings-\(page)")
            driver.back()
            driver.rest(0.4)
        }
    }

    private func tour(_ driver: Driver, _ look: String) {
        driver.tab("Browse")
        let demo = driver.app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Demo'")).firstMatch
        XCTAssertTrue(demo.waitForExistence(timeout: 15))
        demo.tap()
        driver.item("manga.tile", 5).tap()
        driver.see("title.read")
        driver.rest()
        driver.shot("\(look)-title")
        driver.tap("title.add")
        driver.rest(0.6)
        driver.shot("\(look)-folders")
        driver.tap("folderPicker.done")
        driver.see("title.inLibrary")
        driver.tap("title.read")
        driver.see("reader.close", 15)
        driver.rest(1.5)
        driver.shot("\(look)-reader")
        driver.tap("reader.settings")
        driver.rest()
        driver.shot("\(look)-reader-settings")
        driver.tap(x: 0.1, y: 0.95)
        driver.rest(0.5)
        driver.tap("reader.close")
        driver.tab("Library")
        driver.rest()
        driver.shot("\(look)-library")
        driver.tab("Settings")
        driver.rest()
        driver.shot("\(look)-settings")
    }

    func testLight() { tour(Driver("-ui-theme", "light"), "light") }
    func testAccent() {
        let driver = Driver("-ui-accent", "8B6CF0")
        tour(driver, "violet")
        // The system's own alert has the colour too.
        driver.tab("Library")
        driver.item("library.tile").tap()
        driver.tap("title.more")
        driver.tap("Remove from library")
        driver.rest()
        driver.shot("violet-question")
    }

    /// What Apple's accessibility check says about each page; it only reports.
    func testAccessibility() {
        let driver = Driver()
        driver.see("Your library is empty", 30)
        driver.audit("library, empty")
        driver.tab("Browse")
        driver.rest()
        driver.audit("browse")
        driver.app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Demo'")).firstMatch.tap()
        driver.see("manga.tile")
        driver.audit("source")
        driver.item("manga.tile", 5).tap()
        driver.see("title.read")
        driver.rest()
        driver.audit("title")
        driver.tap("title.add")
        driver.rest()
        driver.audit("folders")
        driver.tap("folderPicker.done")
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.rest()
        driver.audit("reader")
        driver.tap("reader.settings")
        driver.rest()
        driver.audit("reader settings")
        driver.tap(x: 0.1, y: 0.95)
        driver.rest(0.5)
        driver.tap("reader.close")
        for tab in ["Library", "History", "Settings"] {
            driver.tab(tab)
            driver.rest()
            driver.audit(tab.lowercased())
        }
        for page in ["appearance", "library", "reader", "upscaling", "tracking", "deviceSync", "sourceLists", "backups", "about"] {
            driver.row("settings.\(page)")
            driver.rest()
            driver.audit("settings, \(page)")
            driver.back()
            driver.rest(0.4)
        }
    }

    /// Turkish, on an iPhone: all tabs are in its bar.
    func testTurkish() {
        let driver = Driver("-AppleLanguages", "(tr)", "-AppleLocale", "tr_TR")
        driver.see("Kitaplığın boş", 30)
        XCTAssertTrue(driver.app.navigationBars["Kitaplık"].exists, "The library's title isn't Turkish")
        driver.rest()
        driver.shot("tr-library-empty")
        driver.tab("Keşfet")
        driver.rest()
        driver.shot("tr-browse")
        driver.app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Demo'")).firstMatch.tap()
        driver.item("manga.tile", 5).tap()
        driver.see("title.read")
        driver.rest()
        driver.shot("tr-title")
        driver.tap("title.add")
        driver.rest(0.6)
        driver.see("Okunuyor")
        driver.shot("tr-folders")
        driver.tap("folderPicker.done")
        driver.tap("title.read")
        driver.see("reader.slider", 15)
        driver.tap("reader.settings")
        driver.rest()
        driver.shot("tr-reader-settings")
        driver.drag(from: CGVector(dx: 0.5, dy: 0.55), to: CGVector(dx: 0.5, dy: 0.98))
        driver.rest()
        driver.tap("reader.close")
        for (tab, name) in [("Kitaplık", "library"), ("Geçmiş", "history"), ("Ayarlar", "settings")] {
            driver.tab(tab)
            driver.rest()
            driver.shot("tr-\(name)")
        }
        for page in ["appearance", "library", "reader", "upscaling", "downloads", "tracking", "deviceSync", "sourceLists", "backups", "advanced", "about"] {
            driver.row("settings.\(page)")
            driver.rest(0.7)
            driver.shot("tr-settings-\(page)")
            driver.back()
            driver.rest(0.4)
        }
    }

    func testTrueBlack() { tour(Driver("-ui-theme", "black"), "black") }
    func testLargeText() { tour(Driver("-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"), "large-text") }
}

import Foundation
import Testing
@testable import Comicly

/// View-model tests against a real in-memory core (no mocks: the core is fast and local).
@MainActor
struct AppModelTests {
    func makeModel() throws -> AppModel {
        AppModel(client: try CoreClient.inMemory())
    }

    @Test func loadsSixTrackerFoldersInOrder() async throws {
        let model = try makeModel()
        await model.load()
        #expect(model.phase == .ready)
        #expect(model.trackerFolders.compactMap(\.statusKey) == ["reading", "planning", "completed", "on_hold", "dropped", "rereading"])
        #expect(model.customFolders.isEmpty)
    }

    @Test func defaultAppearanceIsSystemTheme() async throws {
        let model = try makeModel()
        await model.load()
        #expect(model.preferences == .default)
    }

    @Test func ofManyQuickChangesTheLastOneIsKept() async throws {
        let client = try CoreClient.inMemory()
        let model = AppModel(client: client)
        await model.load()
        for columns in [2, 5, 3, 2, 4, 5, 3, 4] { model.edit { $0.gridColumnsPortrait = columns } }
        await model.updatePreferences { $0.trueBlack = true }
        #expect(try await client.preferences().gridColumnsPortrait == 4 && model.preferences.gridColumnsPortrait == 4)
    }

    @Test func appearanceChangesPersistThroughCore() async throws {
        let client = try CoreClient.inMemory()
        let model = AppModel(client: client)
        await model.load()
        await model.updatePreferences { $0.theme = .light; $0.trueBlack = true; $0.gridColumnsPortrait = 4 }
        #expect(model.preferences.theme == .light)
        let stored = try await client.preferences()
        #expect(stored == Preferences(theme: .light, trueBlack: true, gridColumnsPortrait: 4))
    }

    @Test func editKeepsOtherSettings() async throws {
        let client = try CoreClient.inMemory()
        let model = AppModel(client: client)
        await model.load()
        await model.updatePreferences { $0.incognito = true; $0.coverTitle = .below; $0.tapOnCover = .resumeReading }
        await model.updatePreferences { $0.badgeUnread = false }
        let stored = try await client.preferences()
        #expect(stored.incognito && stored.coverTitle == .below && stored.tapOnCover == .resumeReading)
        #expect(stored.badgeUnread == false && stored.badgeDownloaded)
    }

    @Test func defaultFolderResetsWhenDeleted() async throws {
        let client = try CoreClient.inMemory()
        let folder = try await client.createFolder(name: "Inbox")
        var prefs = try await client.preferences()
        prefs.defaultFolderID = folder.id
        try await client.setPreferences(prefs)
        try await client.deleteFolder(id: folder.id)
        #expect(try await client.preferences().defaultFolderID == nil)
    }

    @Test func reordersCustomFolders() async throws {
        let model = try makeModel()
        await model.load()
        for name in ["A", "B", "C"] { try await model.client!.createFolder(name: name) }
        await model.handle(.foldersChanged)
        await model.moveCustomFolders(fromOffsets: IndexSet(integer: 2), toOffset: 0)
        #expect(model.customFolders.map(\.name) == ["C", "A", "B"])
        #expect(model.settingsError == nil)
        #expect(model.libraryCount == 0)
    }

    @Test func followsCoreEvents() async throws {
        let client = try CoreClient.inMemory()
        let model = AppModel(client: client)
        let runner = Task { await model.run() }
        defer { runner.cancel() }
        await model.load()

        // Change the core behind the model's back; the FoldersChanged event must refresh it.
        try await client.createFolder(name: "Favorites")
        try await waitUntil { model.customFolders.map(\.name) == ["Favorites"] }

        // SettingsChanged re-themes live.
        try await client.setPreferences(Preferences(theme: .dark, trueBlack: true, gridColumnsPortrait: 3))
        try await waitUntil { model.preferences.trueBlack }
    }
}

@MainActor
struct FolderEditorModelTests {
    func makeEditor() async throws -> (AppModel, FolderEditorModel) {
        let app = AppModel(client: try CoreClient.inMemory())
        await app.load()
        return (app, FolderEditorModel(app: app))
    }

    @Test func createRenameDelete() async throws {
        let (app, editor) = try await makeEditor()
        #expect(await editor.create(name: "Weekend"))
        let folder = try #require(app.customFolders.first)
        #expect(folder.name == "Weekend")

        #expect(await editor.rename(folder, to: "Weekend binge"))
        #expect(app.customFolders.map(\.name) == ["Weekend binge"])

        #expect(await editor.delete(folder))
        #expect(app.customFolders.isEmpty)
        #expect(editor.errorMessage == nil)
    }

    @Test func blankNameShowsCoreError() async throws {
        let (_, editor) = try await makeEditor()
        #expect(await editor.create(name: "   ") == false)
        #expect(editor.errorMessage == CoreFailure(kind: .invalidName).errorDescription)
    }

    @Test func duplicateNameShowsCoreError() async throws {
        let (_, editor) = try await makeEditor()
        await editor.create(name: "Favorites")
        #expect(await editor.create(name: "favorites") == false)
        #expect(editor.errorMessage == CoreFailure(kind: .duplicateName).errorDescription)
    }

    @Test func trackerFoldersAreLocked() async throws {
        let (app, editor) = try await makeEditor()
        let reading = try #require(app.trackerFolders.first)
        #expect(await editor.delete(reading) == false)
        #expect(editor.errorMessage == CoreFailure(kind: .folderLocked).errorDescription)
        #expect(app.trackerFolders.count == 6)
    }

    @Test func summaryText() {
        #expect(FolderEditorModel.summary(trackerCount: 6, customCount: 2) == "6 tracker folders · 2 custom")
    }
}

struct SettingsTests {
    @Test func searchFiltersPages() {
        #expect(SettingsPage.matching("") == SettingsPage.allCases)
        #expect(SettingsPage.groups.flatMap(\.pages) == SettingsPage.allCases)
        #expect(SettingsPage.matching("app") == [.appearance])
        #expect(SettingsPage.matching("LIB") == [.library])
        #expect(SettingsPage.matching("zzz").isEmpty)
    }

    @Test func coreClampsGridColumns() async throws {
        let client = try CoreClient.inMemory()
        var prefs = try await client.preferences()
        prefs.gridColumnsPortrait = 9
        prefs.gridColumnsLandscape = 40
        try await client.setPreferences(prefs)
        let stored = try await client.preferences()
        #expect(stored.gridColumnsPortrait == 5)
        #expect(stored.gridColumnsLandscape == 10)
    }
}

@MainActor
func waitUntil(timeout: Duration = .seconds(3), _ condition: () -> Bool) async throws {
    let deadline = ContinuousClock.now + timeout
    while !condition() {
        if ContinuousClock.now > deadline {
            Issue.record("Timed out waiting for condition")
            return
        }
        try await Task.sleep(for: .milliseconds(20))
    }
}

@MainActor
struct OnboardingModelTests {
    @Test func walksStepsInOrder() async {
        let store = InMemoryOnboardingStore()
        let model = OnboardingModel(store: store)
        await model.load()
        #expect(model.isPresented)
        #expect(model.current == .welcome)
        #expect(!model.canGoBack)

        await model.advance()
        #expect(model.current == .sources)
        model.back()
        #expect(model.current == .welcome)
        await model.advance()
        await model.advance()
        #expect(!model.isPresented)
        #expect(model.current == nil)

        // Completed steps don't come back.
        let again = OnboardingModel(store: store)
        await again.load()
        #expect(!again.isPresented)
    }

    @Test func coreRemembersCompletedSteps() async throws {
        let client = try CoreClient.inMemory()
        let model = OnboardingModel(store: CoreOnboardingStore(client: client))
        await model.load()
        await model.advance()
        #expect(try await client.pendingOnboardingSteps() == [.tracker, .sources, .upscaling])
        for _ in 0..<3 { await model.advance() }
        #expect(try await client.pendingOnboardingSteps().isEmpty)
    }

    @Test func onlyNewStepsAreShown() async {
        let model = OnboardingModel(store: InMemoryOnboardingStore(pending: [.sources]))
        await model.load()
        #expect(model.steps == [.sources])
        #expect(model.current == .sources)
    }

    @Test func uiTestsSkipOnboardingUnlessAsked() async {
        let client = try? CoreClient.inMemory()
        let skipped = OnboardingModel.live(client: client, arguments: ["-ui-testing"])
        await skipped.load()
        #expect(!skipped.isPresented)
        let shown = OnboardingModel.live(client: client, arguments: ["-ui-testing", "-ui-onboarding"])
        await shown.load()
        #expect(shown.isPresented)
        #expect(shown.steps == [.welcome, .tracker, .sources, .upscaling])
    }
}

@MainActor
struct NavigatorTests {
    @Test func retapCountsReselection() {
        let navigator = Navigator()
        navigator.select(.settings)
        #expect(navigator.tab == .settings)
        #expect(navigator.reselectionCount(.settings) == 0)
        navigator.select(.settings)
        navigator.select(.settings)
        #expect(navigator.reselectionCount(.settings) == 2)
        navigator.select(.library)
        #expect(navigator.reselectionCount(.library) == 0)
    }

    @Test func settingsIsOneStackOrAListWithAPage() {
        let navigator = Navigator()
        navigator.open(settings: .tracking, then: [.syncCenter])
        #expect(navigator.tab == .settings && navigator.settingsPage == .tracking)
        #expect(navigator.settingsStack == [.settings(.tracking), .syncCenter])
        navigator.settingsStack = [.settings(.tracking)]
        #expect(navigator.settingsPage == .tracking && navigator.paths[.settings] == [])
        navigator.settingsStack = []
        #expect(navigator.settingsPage == nil)
    }
}

// MARK: - M1 Phase B (in-memory core with the demo source)

@MainActor
struct BrowseModelTests {
    @Test func listsDemoSourcesAndInstallsUpdates() async throws {
        let model = BrowseModel(client: try CoreClient.inMemory())
        await model.load()
        #expect(model.installed.map(\.id) == ["comicly.demo"])
        #expect(model.updates.map(\.id) == ["comicly.demo"])
        #expect(model.notInstalled.map(\.id).contains("comicly.demo-ja"))

        let japanese = try #require(model.notInstalled.first { $0.id == "comicly.demo-ja" })
        await model.install(japanese)
        #expect(model.installed.contains { $0.id == "comicly.demo-ja" })

        let demo = try #require(model.installed.first { $0.id == "comicly.demo" })
        await model.update(demo)
        #expect(model.updates.isEmpty)
        #expect(model.errorMessage == nil)
    }

    @Test func preferredSourceComesFirst() async throws {
        let model = BrowseModel(client: try CoreClient.inMemory())
        await model.load()
        await model.install(try #require(model.notInstalled.first { $0.id == "comicly.demo-ja" }))
        await model.togglePreferred(try #require(model.installed.first { $0.id == "comicly.demo-ja" }))
        #expect(model.installed.first?.id == "comicly.demo-ja")
        #expect(model.installed.first?.preferred == true)
    }

    @Test func searchFieldFiltersSources() async throws {
        let model = BrowseModel(client: try CoreClient.inMemory())
        await model.load()
        #expect(BrowseModel.filter(model.available, query: "日本").count == 1)
        #expect(BrowseModel.filter(model.available, query: "").count == model.available.count)
    }
}

@MainActor
struct SourceModelTests {
    func demo() async throws -> (CoreClient, SourceInfo) {
        let client = try CoreClient.inMemory()
        let source = try #require(try await client.installedSources().first { $0.id == "comicly.demo" })
        return (client, source)
    }

    @Test func pagesThroughTheFirstListing() async throws {
        let (client, source) = try await demo()
        let model = SourceModel(source: source, client: client)
        await model.start()
        #expect(model.listings.map(\.name) == ["Popular", "Latest"])
        #expect(model.items.count == 20)
        #expect(model.hasNext)
        await model.loadMore()
        #expect(model.items.count == 40)
        #expect(Set(model.items.map(\.id)).count == 40)
    }

    @Test func searchesAndReturnsToListing() async throws {
        let (client, source) = try await demo()
        let model = SourceModel(source: source, client: client)
        await model.start()
        await model.search("Crimson")
        #expect(model.isSearching)
        #expect(!model.items.isEmpty)
        #expect(model.items.allSatisfy { $0.title.localizedCaseInsensitiveContains("crimson") })
        await model.search("")
        #expect(!model.isSearching)
        #expect(model.items.count == 20)
    }

    @Test func offersFilters() async throws {
        let (client, source) = try await demo()
        let model = SourceModel(source: source, client: client)
        await model.start()
        #expect(!model.filters.isEmpty)
    }
}

struct HistoryDayTests {
    @Test func groupsByDay() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try #require(TimeZone(identifier: "UTC"))
        let day: Int64 = 86_400
        let base: Int64 = 1_765_000_000 - 1_765_000_000 % day + 3_600
        func entry(_ id: Int64, _ at: Int64) -> HistoryEntry {
            HistoryEntry(id: id, titleId: id, title: "T\(id)", sourceId: "s", key: "k\(id)", coverUrl: nil, chapterKey: nil, chapterLabel: nil, lastReadAt: at)
        }
        let groups = HistoryDay.group([entry(1, base + 7_200), entry(2, base), entry(3, base - day)], calendar: calendar)
        #expect(groups.map { $0.entries.map(\.id) } == [[1, 2], [3]])
    }
}

struct SourcePackageTests {
    @Test func summaryMessage() {
        var summary = SourcePackage.Summary(installed: Array(repeating: "x", count: 12))
        #expect(summary.message == "Installed 12 sources")
        summary.failed = [.init(name: "broken", message: "Bad package.")]
        #expect(summary.message == "Installed 12 sources, 1 failed: broken: Bad package.")
        #expect(SourcePackage.Summary(installed: ["a"]).message == "Installed 1 source")
    }

    @Test func installAllReportsEachFailure() async throws {
        let client = try CoreClient.inMemory()
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let bad = dir.appendingPathComponent("broken.aix")
        try Data("not a package".utf8).write(to: bad)
        let summary = await SourcePackage.installAll([bad, dir.appendingPathComponent("missing.aix")], client: client)
        #expect(summary.installed.isEmpty)
        #expect(summary.failed.map(\.name) == ["broken", "missing"])
    }
}

struct CoreMessagesTests {
    let messages = CoreMessages(table: [
        "Page {0} is missing": "Sayfa {0} eksik",
        "{0} couldn't be installed: {1}": "{0} kurulamadı: {1}",
        "This backup is damaged or incomplete.": "Bu yedek bozuk ya da eksik.",
        "{0} of {1}": "{1} içinden {0}",
    ])

    @Test func messagesAreTranslatedWithTheirValues() {
        #expect(messages.translate("Page 12 is missing") == "Sayfa 12 eksik")
        #expect(messages.translate("Page 12 is missing.") == "Sayfa 12 eksik")
        #expect(messages.translate("This backup is damaged or incomplete") == "Bu yedek bozuk ya da eksik.")
        #expect(messages.translate("A: B couldn't be installed: Page 3 is missing") == "A: B kurulamadı: Sayfa 3 eksik", "a value can be a message too")
        #expect(messages.translate("3 of 5") == "5 içinden 3")
        #expect(messages.translate("Something a source said") == "Something a source said")
        #expect(CoreMessages(table: [:]).translate("Page 1 is missing") == "Page 1 is missing")
        #expect(CoreMessages.chapter("Vol. 1 Ch. 12.5") == "Vol. 1 Ch. 12.5" && CoreMessages.chapter("Extra") == "Extra")
    }
}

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
        await model.handle(.folders)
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

@MainActor
struct LibraryModelTests {
    @Test func emptyLibraryShowsEmptyState() async throws {
        let model = LibraryModel(client: try CoreClient.inMemory())
        await model.load()
        #expect(model.state == .empty)
    }

    @Test func deletedFolderFallsBackToAll() async throws {
        let client = try CoreClient.inMemory()
        let folder = try await client.createFolder(name: "Gone soon")
        let model = LibraryModel(client: client, folderID: folder.id)
        try await client.deleteFolder(id: folder.id)
        await model.validateSelection(against: try await client.folders())
        #expect(model.selectedFolderID == nil)
        #expect(model.state == .empty)
    }

    @Test func statusLine() {
        let folder = FolderItem(id: 1, name: "Reading", isTrackerFolder: true, statusKey: "reading", titleCount: 0)
        #expect(LibraryModel.statusLine(folder: folder, count: 3) == "Reading · 3 titles")
        #expect(LibraryModel.statusLine(folder: nil, count: 1) == "All · 1 title")
    }
}

struct SettingsTests {
    @Test func searchFiltersPages() {
        #expect(SettingsPage.matching("").count == 10)
        #expect(!SettingsPage.matching("").contains(.donate))
        #expect(SettingsPage.matching("app") == [.appearance])
        #expect(SettingsPage.matching("LIB") == [.library])
        #expect(SettingsPage.matching("zzz").isEmpty)
    }

    @Test func unbuiltPagesOpenComingSoon() {
        for page in SettingsPage.allCases {
            let built: Set<SettingsPage> = [.appearance, .library, .about, .incognito, .sourceLists, .advanced]
            #expect((page.upcoming == nil) == built.contains(page))
        }
    }

    @Test func paletteFollowsSchemeAndTrueBlack() {
        #expect(Palette.resolve(scheme: .light, trueBlack: true).variant == .light)
        #expect(Palette.resolve(scheme: .dark, trueBlack: false).variant == .dark)
        #expect(Palette.resolve(scheme: .dark, trueBlack: true).variant == .trueBlack)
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
        #expect(try await client.pendingOnboardingSteps() == [.sources])
        await model.advance()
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
        #expect(shown.steps == [.welcome, .sources])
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

@MainActor
struct SearchModelTests {
    @Test func streamsResultsPerSource() async throws {
        let client = try CoreClient.inMemory()
        let model = SearchModel(client: client)
        await model.search("Crimson")
        #expect(!model.isSearching)
        let demo = try #require(model.results.first { $0.sourceId == "comicly.demo" })
        #expect(demo.error == nil)
        #expect(!demo.items.isEmpty)
        model.clear()
        #expect(model.results.isEmpty && model.query.isEmpty)
    }
}

@MainActor
struct TitleModelTests {
    func firstTitle(_ client: CoreClient) async throws -> TitleRef {
        let page = try await client.browse(sourceID: "comicly.demo", listingID: nil, query: nil, filters: [], page: 1)
        return try #require(page.items.first).ref
    }

    @Test func loadsAddsAndRecordsHistory() async throws {
        let client = try CoreClient.inMemory()
        let app = AppModel(client: client)
        await app.load()
        let ref = try await firstTitle(client)
        let model = TitleModel(ref: ref, client: client)
        await model.load()
        #expect(model.details?.title == ref.title)
        #expect(!model.chapters.isEmpty)
        #expect(!model.isInLibrary)

        let reading = try #require(app.trackerFolders.first)
        await model.add(folderIDs: [reading.id])
        #expect(model.isInLibrary)
        #expect(try await client.libraryCount() == 1)
        #expect(try await client.library(folderID: reading.id).map(\.key) == [ref.key])

        let history = try await client.history()
        #expect(history.first?.key == ref.key)

        await model.remove()
        #expect(!model.isInLibrary)
        #expect(try await client.libraryCount() == 0)
    }

    @Test func incognitoRecordsNoHistory() async throws {
        let client = try CoreClient.inMemory()
        var prefs = try await client.preferences()
        prefs.incognito = true
        try await client.setPreferences(prefs)
        let model = TitleModel(ref: try await firstTitle(client), client: client)
        await model.load()
        #expect(try await client.history().isEmpty)
    }

    @Test func oneTrackerFolderAtMost() {
        let folders = [
            FolderItem(id: 1, name: "Reading", isTrackerFolder: true, statusKey: "reading", titleCount: 0),
            FolderItem(id: 2, name: "Plan to Read", isTrackerFolder: true, statusKey: "planning", titleCount: 0),
            FolderItem(id: 7, name: "Favorites", isTrackerFolder: false, statusKey: nil, titleCount: 0),
        ]
        var selection = TitleModel.toggling(1, in: [], folders: folders)
        selection = TitleModel.toggling(7, in: selection, folders: folders)
        selection = TitleModel.toggling(2, in: selection, folders: folders)
        #expect(selection.sorted() == [2, 7])
        #expect(TitleModel.toggling(7, in: selection, folders: folders) == [2])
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

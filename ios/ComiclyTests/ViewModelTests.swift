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
            let built: Set<SettingsPage> = [.appearance, .library, .about, .incognito]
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

    @Test func onlyNewStepsAreShown() async {
        let model = OnboardingModel(store: InMemoryOnboardingStore(pending: [.sources]))
        await model.load()
        #expect(model.steps == [.sources])
        #expect(model.current == .sources)
    }

    @Test func uiTestsSkipOnboardingUnlessAsked() async {
        let skipped = OnboardingModel.live(arguments: ["-ui-testing"])
        await skipped.load()
        #expect(!skipped.isPresented)
        let shown = OnboardingModel.live(arguments: ["-ui-testing", "-ui-onboarding"])
        await shown.load()
        #expect(shown.isPresented)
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

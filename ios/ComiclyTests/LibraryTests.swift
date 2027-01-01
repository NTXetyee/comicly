import Foundation
import Testing
@testable import Comicly

/// Settings of their own for each test.
func emptyDefaults() -> UserDefaults { UserDefaults(suiteName: "comicly-test-\(UUID().uuidString)")! }

@MainActor
struct LibraryModelTests {
    let client: CoreClient
    let titles: [DemoTitle]
    let ids: [Int64]

    init() async throws {
        client = try CoreClient.inMemory()
        var titles: [DemoTitle] = [], ids: [Int64] = []
        for index in 0..<3 {
            let title = try await DemoTitle.open(client, index: index)
            titles.append(title)
            ids.append(try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: []))
        }
        (self.titles, self.ids) = (titles, ids)
    }

    func library(_ folder: Int64? = nil) async -> LibraryModel {
        let model = LibraryModel(client: client, folderID: folder, defaults: emptyDefaults())
        await model.load()
        return model
    }

    @Test func emptyLibrary() async throws {
        let model = LibraryModel(client: try CoreClient.inMemory(), defaults: emptyDefaults())
        await model.load()
        #expect(model.items.isEmpty && model.folderIsEmpty && !model.nothingMatches && !model.isLoading)
    }

    @Test func deletedFolderFallsBackToAll() async throws {
        let folder = try await client.createFolder(name: "Gone soon")
        let model = await library(folder.id)
        #expect(model.items.isEmpty)
        try await client.deleteFolder(id: folder.id)
        await model.validateSelection(against: try await client.folders())
        #expect(model.selectedFolderID == nil && model.items.count == 3)
    }

    @Test func statusLine() {
        let folder = FolderItem(id: 1, name: "Reading", isTrackerFolder: true, statusKey: "reading", titleCount: 0)
        #expect(LibraryModel.statusLine(folder: folder, count: 3) == "Reading · 3 titles")
        #expect(LibraryModel.statusLine(folder: nil, count: 1) == "All · 1 title")
        #expect(LibraryModel.statusLine(folder: nil, count: 2, note: "2 titles marked read") == "All · 2 titles · 2 titles marked read")
    }

    @Test func sortsAndFilters() async throws {
        let model = await library()
        let byName = model.items.map(\.name).sorted()
        model.setOptions { $0.sort = .title }
        await model.load()
        #expect(model.items.map(\.name) == byName)
        model.setOptions { $0.reversed = true }
        await model.load()
        #expect(model.items.map(\.name) == byName.reversed())
        model.setOptions { ($0.sort, $0.reversed) = (.unreadCount, false) }
        await model.load()
        #expect(model.items.map(\.unreadCount) == model.items.map(\.unreadCount).sorted(by: >))
        model.setOptions { $0.onlyDownloaded = true }
        await model.load()
        #expect(model.items.isEmpty && model.nothingMatches && model.options.filterCount == 1)
        model.clearFilters()
        await model.load()
        #expect(model.items.count == 3)
    }

    @Test func offersOnlyActionsThatApply() async throws {
        let model = await library()
        model.startSelecting(ids[0])
        await waitUntil("checked") { model.actions.markRead }
        #expect(model.actions.download && model.actions.downloadUpscaled && !model.actions.markUnread)
        await model.mark(read: true)
        #expect(model.note == "\(titles[0].chapters.count) chapters marked read")
        #expect(!model.isSelecting && model.selected.isEmpty)
        await model.load()
        #expect(model.items.first { $0.id == ids[0] }?.unreadCount == 0)
        model.startSelecting(ids[0])
        await waitUntil("checked") { model.actions.markUnread }
        #expect(!model.actions.markRead && !model.actions.download)
        model.toggle(ids[0])
        #expect(model.isSelecting && model.actions == SelectionActions())
        model.selectAll()
        #expect(model.selected.count == 3)
    }

    @Test func downloadUnreadQueuesChaptersOnce() async throws {
        try await client.run { try $0.pauseDownloads() }
        let model = await library()
        model.startSelecting(ids[0])
        await model.downloadUnread()
        #expect(model.note == "\(titles[0].chapters.count) chapters added to Downloads")
        let queue = try await client.run { try $0.downloads() }
        #expect(queue.map(\.chapter.key) == titles[0].chapters.reversed().map(\.key), "in reading order")
        model.startSelecting(ids[0])
        await model.downloadUnread()
        #expect(model.note == "Nothing to download")
    }

    @Test func removesTheSelectedTitles() async throws {
        let model = await library()
        model.startSelecting(ids[0])
        model.toggle(ids[1])
        await model.remove()
        #expect(model.note == "2 titles removed")
        await model.load()
        #expect(model.items.map(\.id) == [ids[2]])
    }

    @Test func foldersTickForAllAndKeepMixedOnes() async throws {
        let folders = try await client.folders()
        let reading = try #require(folders.first { $0.statusKey == "reading" }), planning = try #require(folders.first { $0.statusKey == "planning" })
        let mine = try await client.createFolder(name: "Mine")
        try await client.setTitleFolders(titleID: ids[0], folderIDs: [reading.id, mine.id])
        let model = await library()
        model.startSelecting(ids[0])
        model.toggle(ids[1])
        var choices = await model.folderChoices()
        #expect(choices.first { $0.id == mine.id }?.chosen == .some && choices.first { $0.id == planning.id }?.chosen == FolderChoice.Membership.none)
        choices = FolderChoice.toggling(planning.id, in: choices)
        #expect(choices.first { $0.id == reading.id }?.chosen == FolderChoice.Membership.none, "one tracker folder at most")
        await model.apply(choices)
        #expect(Set(try await client.titleFolders(titleID: ids[0])) == [planning.id, mine.id])
        #expect(try await client.titleFolders(titleID: ids[1]) == [planning.id])
        // Mixed → all → none → mixed again.
        var one = [FolderChoice(folder: mine, initial: .some, chosen: .some)]
        var seen: [FolderChoice.Membership] = []
        for _ in 0..<3 {
            one = FolderChoice.toggling(mine.id, in: one)
            seen.append(one[0].chosen)
        }
        #expect(seen == [.all, .none, .some])
    }

    @Test func resumeShowsOnlyWhereTheLastReadTitleIs() async throws {
        let folder = try await client.createFolder(name: "Other")
        try await client.setTitleFolders(titleID: ids[1], folderIDs: [folder.id])
        #expect(await library().resume == nil, "nothing was read yet")
        let title = titles[0]
        try await client.run { try $0.recordProgress(sourceId: demoSource, mangaKey: title.key, chapter: title.chapters.last!, page: 1, pageCount: 8) }
        #expect(await library().resume?.titleId == ids[0])
        #expect(await library(folder.id).resume == nil)
    }
}

@MainActor
struct LibraryRefresherTests {
    func result(checked: UInt32 = 0, skipped: UInt32 = 0, failed: UInt32 = 0, new: UInt32 = 0, titles: [String] = []) -> LibraryRefreshResult {
        LibraryRefreshResult(checked: checked, skipped: skipped, failed: failed, newChapters: new, updatedTitles: titles)
    }

    @Test func saysWhatHappened() {
        let now = Date()
        let time = now.formatted(date: .omitted, time: .shortened)
        #expect(LibraryRefresher.text(result(), at: now) == nil)
        #expect(LibraryRefresher.text(result(skipped: 3), at: now) == "Nothing checked at \(time): Settings › Library skips every title.")
        #expect(LibraryRefresher.text(result(checked: 1), at: now) == "Checked 1 title at \(time): no new chapters.")
        #expect(LibraryRefresher.text(result(checked: 12, failed: 1, new: 3), at: now) == "Checked 12 titles at \(time): 3 new chapters. 1 title couldn’t be checked.")
        #expect(LibraryRefresher.notificationText(result(new: 1, titles: ["A"])) == "1 new chapter of A.")
        #expect(LibraryRefresher.notificationText(result(new: 2, titles: ["A", "B"])) == "2 new chapters of A and B.")
        #expect(LibraryRefresher.notificationText(result(new: 5, titles: ["A", "B", "C"])) == "5 new chapters of A and 2 more.")
    }

    @Test func automaticRefreshWaitsForWiFi() async throws {
        let client = try CoreClient.inMemory()
        var preferences = try await client.preferences()
        preferences.refreshWifiOnly = true
        try await client.setPreferences(preferences)
        let title = try await DemoTitle.open(client)
        try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        let refresher = LibraryRefresher(client: client)
        var pulls: [Bool] = []
        refresher.pullTracker = { pulls.append($0) }
        refresher.networkAllowed = { false }
        await refresher.refresh(automatic: true)
        #expect(refresher.status == "Not checked for new chapters: this isn’t Wi-Fi.")
        await refresher.refresh()
        #expect(refresher.status?.hasPrefix("Checked 1 title at ") == true || refresher.status?.hasPrefix("Nothing checked") == true)
        #expect(pulls == [false, true] && !refresher.isRunning)
    }
}

@MainActor
struct SearchModelTests {
    @Test func libraryFirstThenEverySource() async throws {
        let client = try CoreClient.inMemory()
        let title = try await DemoTitle.open(client, index: 1)
        let model = SearchModel(client: client)
        await model.search("  crimson ")
        #expect(!model.isSearching && model.query == "crimson" && model.library.isEmpty)
        let demo = try #require(model.sections.first { $0.id == demoSource })
        #expect(demo.error == nil && !demo.items.isEmpty && demo.items.allSatisfy { $0.inLibrary == nil })
        // Added meanwhile: the results say so without searching again.
        let id = try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        await waitUntil("marked") { model.library.map(\.id) == [id] }
        #expect(model.sections.first { $0.id == demoSource }?.items.contains { $0.inLibrary == id } == true)
        model.clear()
        #expect(model.sections.isEmpty && model.library.isEmpty && model.query.isEmpty)
    }

    @Test func sourceErrorsInPlainWords() {
        #expect(SearchModel.words("https://site.test/check").contains("browser check"))
        #expect(SearchModel.words("network error: timed out") == "Couldn’t reach this source.")
        #expect(SearchModel.words("source error: wasm trap") == "The source ran into a problem.")
    }
}

@MainActor
struct UpdatesModelTests {
    @Test func groupsByDayNewestFirst() {
        func update(_ key: String, _ at: Int64) -> ChapterUpdate {
            ChapterUpdate(titleId: 1, title: "T", sourceId: "s", mangaKey: "m", coverUrl: nil, chapter: Chapter(key: key, title: nil, number: nil, volume: nil, dateUploaded: nil, scanlators: [], lang: nil, url: nil, thumbnail: nil, locked: false), foundAt: at, read: false, downloaded: false)
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let days = UpdateDay.group([update("c", 200_000), update("b", 190_000), update("a", 1000)], calendar: calendar)
        #expect(days.map { $0.items.map(\.chapter.key) } == [["c", "b"], ["a"]])
    }

    @Test func emptyFeed() async throws {
        let model = UpdatesModel(client: try CoreClient.inMemory())
        await model.load()
        #expect(!model.isLoading && model.items.isEmpty && !model.hasMore)
    }
}

@MainActor
struct LanguageTests {
    @Test func aTitlesOwnLanguageGoesBeforeItsSources() {
        let labels = LanguageLabels(TitleLanguages(
            sources: ["one": "en", "many": "multi"],
            titles: [TitleLanguage(sourceId: "many", key: "a", lang: "tr")]
        ))
        #expect(labels.code(sourceID: "one", key: "a") == "en")
        #expect(labels.code(sourceID: "many", key: "a") == "tr" && labels.code(sourceID: "many", key: "b") == "multi")
        #expect(labels.code(sourceID: "unknown", key: "a") == nil && labels.name(sourceID: "unknown", key: "a") == nil)
        #expect(LanguageLabels.short("tr") == "TR" && LanguageLabels.short("multi") == "Multi")
    }

    @Test func theAppKnowsThemOnceItIsOpen() async throws {
        let client = try CoreClient.inMemory()
        let title = try await DemoTitle.open(client)
        let app = AppModel(client: client)
        await app.load()
        #expect(app.languages.code(sourceID: demoSource, key: title.key) != nil)
    }
}

struct FolderSwipeTests {
    @Test func aSwipeFollowsTheRowOfPills() {
        let folders = [3, 7].map { FolderItem(id: $0, name: "F", isTrackerFolder: false, statusKey: nil, titleCount: 0) }
        func next(_ id: Int64?, _ step: Int, all: Bool = true) -> Int64?? { LibraryModel.neighbor(of: id, step: step, folders: folders, showsAll: all) }
        #expect(next(nil, 1) == .some(3) && next(3, 1) == .some(7) && next(3, -1) == .some(nil))
        #expect(next(7, 1) == .none && next(nil, -1) == .none, "the row ends")
        #expect(next(3, -1, all: false) == .none, "without All the row starts at the first folder")
    }
}

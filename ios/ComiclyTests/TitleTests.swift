import Foundation
import Testing
@testable import Comicly

@MainActor
struct TitleModelTests {
    let client: CoreClient
    let demo: DemoTitle

    init() async throws {
        client = try CoreClient.inMemory()
        demo = try await DemoTitle.open(client)
    }

    func page(_ title: DemoTitle? = nil) async -> TitleModel {
        let model = TitleModel(ref: TitleRef(sourceID: demoSource, key: (title ?? demo).key, title: "", coverURL: nil), client: client)
        await model.load()
        return model
    }

    func chapter(_ key: String = "k", number: Float? = 1, volume: Float? = nil, title: String? = nil, locked: Bool = false) -> Chapter {
        Chapter(key: key, title: title, number: number, volume: volume, dateUploaded: nil, scanlators: [], lang: nil, url: nil, thumbnail: nil, locked: locked)
    }

    @Test func chapterNamesUseWhatTheSourceGives() {
        #expect(chapter(number: 98.5, volume: 3, title: "The Third Gate").displayName == "Vol. 3 Chapter 98.5 · The Third Gate")
        #expect(chapter(number: 1000).displayName == "Chapter 1000")
        #expect(chapter(number: nil, title: "Extra").displayName == "Extra")
        #expect(chapter(number: nil, title: " ").displayName == "Untitled chapter")
        #expect(chapter(number: 12).shortName == "Ch. 12" && chapter(number: nil, title: "Extra").shortName == "Extra")
        #expect(ResumePoint(chapter: chapter(number: 2), page: 0, started: true).label == "Continue · Chapter 2")
        #expect(ResumePoint(chapter: chapter(), page: 0, started: false).label == "Start reading")
    }

    @Test func actionsShowOnlyWhenTheyChangeSomething() {
        let read = ChapterProgress(chapterKey: "k", read: true, page: 0, pageCount: 8, updatedAt: 0)
        let plain = ChapterActions([ChapterRow(chapter: chapter())])
        #expect(plain.download && plain.markRead && !plain.markUnread && !plain.deleteDownload && !plain.downloadUpscaled)
        let done = ChapterActions([ChapterRow(chapter: chapter(), progress: read, downloaded: true)], canUpscale: true)
        #expect(!done.download && done.deleteDownload && !done.markRead && done.markUnread && done.downloadUpscaled)
        let locked = ChapterActions([ChapterRow(chapter: chapter(locked: true))], canUpscale: true)
        #expect(!locked.download && !locked.downloadUpscaled)
    }

    @Test func loadsAddsAndRecordsHistory() async throws {
        let model = await page()
        #expect(model.details != nil && !model.title.isEmpty && model.sourceName == "Demo")
        #expect(model.chapters == demo.chapters && !model.isInLibrary)
        #expect(model.resumeTarget?.chapter == demo.chapters.last && model.rows.last?.isResume == true)
        let reading = try #require(try await client.folders().first { $0.statusKey == "reading" })
        await model.add(folderIDs: [reading.id])
        #expect(model.isInLibrary && model.folderIDs == [reading.id])
        #expect(try await client.library(folderID: reading.id).map(\.key) == [demo.key])
        #expect(try await client.history().first?.key == demo.key)
        await model.remove()
        #expect(!model.isInLibrary)
        #expect(try await client.libraryCount() == 0)
        #expect(!model.rows.isEmpty, "the chapters stay on the page")
    }

    @Test func incognitoRecordsNoHistory() async throws {
        var preferences = try await client.preferences()
        preferences.incognito = true
        try await client.setPreferences(preferences)
        _ = await page()
        #expect(try await client.history().isEmpty)
    }

    @Test func marksUpdateTheRowsAndTheButton() async {
        let model = await page()
        let last = model.rows.count - 1
        await model.mark([model.rows[last]], read: true)
        #expect(model.rows[last].isRead && model.resumeTarget?.chapter == demo.chapters[last - 1] && model.resumeTarget?.started == true)
        await model.mark([model.rows[last]], read: false)
        #expect(!model.rows[last].isRead)
        #expect(model.hasUnread(from: model.rows[last - 2].id))
        await model.markPreviousRead(from: model.rows[last - 2].id)
        #expect(model.rows.filter(\.isRead).count == 3 && !model.hasUnread(from: model.rows[last - 2].id))
    }

    @Test func aChapterInProgressShowsItsPage() async throws {
        let model = await page()
        let (key, chapter) = (demo.key, demo.chapters.last!)
        try await client.run { try $0.recordProgress(sourceId: demoSource, mangaKey: key, chapter: chapter, page: 3, pageCount: 12) }
        await waitUntil("the row follows") { model.rows.last?.pageInProgress == 4 }
    }

    @Test func aRunningSeriesIsNotFinishedWhenItsNewestChapterIsRead() async throws {
        let model = await page(try await DemoTitle.open(client, index: 1))
        #expect(model.details?.status == .ongoing)
        await model.add(folderIDs: [])
        await model.mark(model.rows, read: true)
        #expect(!model.offersCompleted)
    }

    @Test func everythingReadOffersCompletedOnce() async throws {
        let model = await page()
        #expect(model.details?.status == .completed)
        await model.mark(model.rows, read: true)
        #expect(!model.offersCompleted, "not in the library")
        await model.add(folderIDs: [])
        #expect(model.offersCompleted)
        await model.markCompleted()
        #expect(!model.offersCompleted && model.inCompletedFolder)
    }

    @Test func queuedDownloadsShowOnTheirRowsAndLeaveAgain() async throws {
        try await client.run { try $0.pauseDownloads() }
        let model = await page()
        let row = model.rows.last!
        await model.download([row])
        #expect(model.rows.last?.queueState == .paused && model.rows.last?.canDownload == false)
        #expect(model.allToDownload == model.rows.count - 1)
        let id = try #require(try await client.run { try $0.downloads() }.first?.id)
        try await client.run { try $0.cancelDownload(id: id) }
        await waitUntil("gone") { model.rows.last?.queueState == nil }
        await model.downloadUpscaled([model.rows.last!])
        #expect(model.rows.last?.queueUpscale == 2)
    }

    @Test func aTitleRemovedElsewhereLeavesTheLibraryHereToo() async throws {
        let model = await page()
        await model.add(folderIDs: [])
        try await client.removeFromLibrary(titleID: try #require(model.libraryID))
        await waitUntil("gone here") { !model.isInLibrary }
    }

    @Test func withoutTheSourceTheStoredChaptersShow() async throws {
        try await client.addToLibrary(sourceID: demoSource, key: demo.key, folderIDs: [])
        try await client.uninstallSource(id: demoSource)
        let model = await page()
        #expect(model.sourceMissing && model.isOffline && model.isInLibrary && model.loadError != nil)
        #expect(!model.title.isEmpty && model.rows.count == demo.chapters.count)
        #expect(model.resumeTarget == nil && model.allToDownload == 0 && model.exportable.isEmpty, "nothing dead is offered")
    }

    @Test func aFailedExportSaysSoAndACancelledOneLeavesNothing() async throws {
        let model = await page()
        // Without its source a chapter that isn't downloaded can't be fetched.
        let row = model.rows.last!
        try await client.uninstallSource(id: demoSource)
        await model.export([row])
        if case .failed = model.export {} else { Issue.record("expected a failure, got \(String(describing: model.export))") }
        model.finishExport()
        #expect(model.export == nil)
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

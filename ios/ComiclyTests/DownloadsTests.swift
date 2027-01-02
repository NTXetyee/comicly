import Foundation
import Testing
@testable import Comicly

struct DownloadRulesTests {
    func item(_ id: Int64, _ state: DownloadState, done: UInt32 = 0, of total: UInt32? = nil, error: String? = nil, upscale: UInt32 = 0) -> DownloadItem {
        DownloadItem(id: id, sourceId: "s", mangaKey: "m", title: "Ashen Crown", chapter: Chapter(key: "\(id)", title: nil, number: Float(id), volume: nil, dateUploaded: nil, scanlators: [], lang: nil, url: nil, thumbnail: nil, locked: false), state: state, pagesDone: done, pageCount: total, error: error, upscale: upscale)
    }

    @Test func rowTexts() {
        #expect(item(12, .queued).name == "Ashen Crown · Ch. 12")
        #expect(item(1, .downloading, done: 3, of: 20).detail(waitingForNetwork: false) == "3 of 20 pages")
        #expect(item(1, .downloading).detail(waitingForNetwork: false) == "Starting")
        #expect(item(1, .upscaling, done: 3, of: 20, upscale: 2).detail(waitingForNetwork: false) == "Upscaling 3 of 20 pages · 2×")
        #expect(item(1, .queued, upscale: 2).detail(waitingForNetwork: false) == "Waiting · then upscaled 2×")
        #expect(item(1, .paused).detail(waitingForNetwork: true) == "Waiting for a connection")
        #expect(item(1, .failed, error: "network error: x").detail(waitingForNetwork: false) == "Failed · couldn’t get it from the server")
        #expect(item(1, .failed, error: "https://a.test/check").detail(waitingForNetwork: false) == "The site asks for a quick browser check")
    }

    @Test func sectionsKeepTheOrder() {
        let sections = DownloadSection.of([item(1, .downloading), item(2, .queued), item(3, .paused), item(4, .failed)])
        #expect(sections.map(\.kind) == [.downloading, .waiting, .failed] && sections[1].items.map(\.id) == [2, 3])
    }

    @Test func progressChangesOnlyItsRow() {
        let items = [item(1, .queued), item(2, .paused)]
        let next = DownloadQueue.with(progress: 4, of: 9, for: 1, in: items)
        #expect(next[0].state == .downloading && next[0].pagesDone == 4 && next[0].pageCount == 9 && next[1] == items[1])
        #expect(DownloadQueue.with(progress: 4, of: 9, for: 2, in: items) == items, "a late report doesn't wake a paused row")
    }

    @Test func theBarOffersOnlyWhatApplies() {
        func action(_ states: DownloadState..., held: Set<HoldReason> = [], userPaused: Bool = false) -> DownloadQueue.Action? {
            DownloadQueue.action(states.enumerated().map { item(Int64($0.offset), $0.element) }, held: held, userPaused: userPaused)
        }
        #expect(action() == nil && action(.failed) == nil && action(.failed, userPaused: true) == nil)
        #expect(action(.queued) == .pause && action(.downloading, .queued) == .pause && action(.upscaling) == .pause)
        #expect(action(.paused) == .resume && action(.paused, held: [.network]) == .pause)
    }

    @Test func theBarOffersResumeWhileAChapterWindsDown() {
        #expect(DownloadQueue.action([item(1, .downloading), item(2, .paused)], held: [], userPaused: true) == .resume)
        #expect(DownloadQueue.action([item(1, .downloading)], held: [], userPaused: true) == .resume)
        #expect(DownloadQueue.action([item(1, .downloading)], held: [], userPaused: false) == .pause)
        #expect(DownloadQueue.action([item(1, .downloading), item(2, .queued)], held: [], userPaused: true) == .pause, "waiting rows mean it runs")
    }

    @Test func movingKeepsTheRunningOneFirst() throws {
        let items = [item(1, .downloading), item(2, .queued), item(3, .queued), item(4, .failed)]
        let up = try #require(DownloadQueue.move(3, before: 1, in: items))
        #expect(up.items.map(\.id) == [1, 3, 2, 4] && up.index == 1)
        let down = try #require(DownloadQueue.move(2, before: nil, in: items))
        #expect(down.items.map(\.id) == [1, 3, 2, 4] && down.index == 2)
        #expect(DownloadQueue.move(1, before: nil, in: items) == nil && DownloadQueue.move(2, before: 3, in: items) == nil)
    }

    @Test func oneNoticePerBatch() {
        var tally = FinishTally()
        #expect(tally.queue([item(9, .failed), item(1, .queued)]) == nil)
        tally.downloaded(sourceID: "s", mangaKey: "m", chapterKey: "1")
        tally.downloaded(sourceID: "s", mangaKey: "m", chapterKey: "1")
        #expect(tally.queue([item(9, .failed), item(2, .failed)]) == .init(downloaded: 1, failed: 1), "the old failure isn't news")
        #expect(tally.queue([item(9, .failed), item(2, .failed)]) == nil)
        #expect(FinishTally.Finished(downloaded: 2, failed: 1).text == "2 chapters downloaded, 1 download failed")
    }

    @Test func activeWork() {
        #expect(DownloadQueue.hasActiveWork([item(1, .upscaling)]) && DownloadQueue.hasActiveWork([item(1, .queued)]))
        #expect(!DownloadQueue.hasActiveWork([item(1, .paused), item(2, .failed), item(3, .waitingToUpscale)]))
    }

    @Test func sizes() {
        #expect(byteText(0) == "0 bytes" && byteText(12_300) == "12 KB" && byteText(618_000_000) == "618 MB" && byteText(1_420_000_000) == "1.4 GB")
    }
}

@MainActor
struct DownloadPauseTests {
    let client: CoreClient
    let defaults = emptyDefaults()
    let pause: DownloadPause

    /// A core with one title's chapters queued. Without a network each of them takes a while to fail.
    init() async throws {
        client = try CoreClient.inMemory()
        pause = DownloadPause(client: client, defaults: defaults)
        let title = try await DemoTitle.open(client)
        let (key, chapters) = (title.key, title.chapters)
        try await client.run { try $0.enqueueDownloads(sourceId: demoSource, mangaKey: key, chapters: chapters) }
    }

    func isPaused() async throws -> Bool { try await client.run { try $0.downloads() }.contains { $0.state == .paused } }

    @Test func aLostConnectionPausesAndItsReturnResumes() async throws {
        try await pause.block(.network)
        #expect(try await isPaused() && pause.held == [.network])
        try await pause.unblock(.network)
        #expect(try await !isPaused() && pause.held.isEmpty)
    }

    @Test func theUsersPauseIsNeverLifted() async throws {
        try await pause.userPause()
        try await pause.block(.network)
        try await pause.unblock(.network)
        #expect(try await isPaused() && pause.held.isEmpty)
        try await pause.userResume()
        #expect(try await !isPaused())
    }

    @Test func aPauseSomebodyElseMadeIsLeftAlone() async throws {
        try await client.run { try $0.pauseDownloads() }
        try await pause.block(.system)
        try await pause.unblock(.system)
        #expect(try await isPaused())
    }

    @Test func resumeWithoutAConnectionStartsByItselfLater() async throws {
        try await pause.block(.network)
        try await pause.userPause()
        try await pause.userResume()
        #expect(try await isPaused() && pause.held == [.network])
        try await pause.unblock(.network)
        #expect(try await !isPaused())
    }

    @Test func bothReasonsMustEndAlsoAfterARestart() async throws {
        try await pause.block(.network)
        try await pause.block(.system)
        try await pause.unblock(.network)
        #expect(try await isPaused())
        let again = DownloadPause(client: client, defaults: defaults)
        #expect(again.held == [.system])
        try await again.unblock(.system)
        #expect(try await !isPaused())
    }

    @Test func theListPausesResumesMovesAndCancels() async throws {
        let model = DownloadsModel(client: client, pause: pause)
        await model.load()
        #expect(model.action == .pause)
        await model.togglePause()
        // At once, also when the chapter that was running has to wait for a slow server before it stops.
        #expect(model.action == .resume)
        // To the second place: the first may still be the chapter winding down, which stays there.
        let (first, second, last) = (model.items[0].id, model.items[1].id, model.items.last!.id)
        await model.move(last, before: second)
        await model.load()
        #expect(model.items.prefix(3).map(\.id) == [first, last, second])
        await model.cancel(last)
        await model.load()
        #expect(!model.items.contains { $0.id == last })
        await model.togglePause()
        #expect(model.action == .pause)
        await model.cancelAll()
        await model.load()
        #expect(model.items.isEmpty && model.action == nil && model.errorMessage == nil)
    }
}

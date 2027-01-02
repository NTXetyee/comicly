import Foundation
import Testing
@testable import Comicly

struct SpreadLayoutTests {
    @Test func firstPageAndWidePagesStandAlone() {
        func pages(_ spreads: [Spread]) -> [[Int]] { spreads.map(\.pages) }
        #expect(pages(SpreadLayout.spreads(count: 6, double: true, alone: [])) == [[0], [1, 2], [3, 4], [5]])
        #expect(pages(SpreadLayout.spreads(count: 6, double: true, alone: [2])) == [[0], [1], [2], [3, 4], [5]])
        #expect(pages(SpreadLayout.spreads(count: 3, double: false, alone: [])) == [[0], [1], [2]])
        #expect(SpreadLayout.spreads(count: 0, double: true, alone: []).isEmpty)
    }

    @Test func twoPagesNeedAnIPadInLandscape() {
        let mini = CGSize(width: 1133, height: 744)
        #expect(SpreadLayout.roomForTwo(mini))
        #expect(!SpreadLayout.roomForTwo(CGSize(width: 744, height: 1133)))
        #expect(!SpreadLayout.roomForTwo(CGSize(width: 874, height: 402)), "an iPhone on its side")
        #expect(!SpreadLayout.roomForTwo(CGSize(width: 561, height: 744)), "half of a mini")
        #expect(SpreadLayout.isDouble(.auto, roomForTwo: true) && !SpreadLayout.isDouble(.auto, roomForTwo: false))
        #expect(SpreadLayout.isDouble(.double, roomForTwo: false) && !SpreadLayout.isDouble(.single, roomForTwo: true))
    }

    @Test func scalingFitsTheScreen() {
        let page = CGSize(width: 800, height: 1200), mini = CGSize(width: 744, height: 1133)
        func height(_ pages: [CGSize], _ scaling: PageScaling) -> CGFloat { SpreadLayout.height(of: pages, in: mini, scaling: scaling, displayScale: 2) }
        #expect(abs(height([page], .fitScreen) - 1116) < 0.01, "a 2:3 page is limited by the mini's width")
        #expect(abs(height([page], .fitWidth) - 1116) < 0.01)
        #expect(height([page], .fitHeight) == 1133)
        #expect(height([page], .original) == 600)
        #expect(height([page, page], .fitScreen) == 558)
    }

    @Test func rightToLeftPutsTheFirstPageOnTheRight() {
        let pages = [CGSize(width: 100, height: 200), CGSize(width: 200, height: 200)]
        let rtl = SpreadLayout.frames(of: pages, height: 100, rightToLeft: true)
        #expect(rtl == [CGRect(x: 100, y: 0, width: 50, height: 100), CGRect(x: 0, y: 0, width: 100, height: 100)])
        let ltr = SpreadLayout.frames(of: pages, height: 100, rightToLeft: false)
        #expect(ltr == [CGRect(x: 0, y: 0, width: 50, height: 100), CGRect(x: 50, y: 0, width: 100, height: 100)])
    }

    @Test func pagesWithoutMarginsKeepOneScale() {
        // The first page lost a quarter of its height at the top, the second nothing.
        let parts = [CGRect(x: 0, y: 0.25, width: 1, height: 0.75), PagePart.whole], page = CGSize(width: 600, height: 800)
        let sizes = parts.map { PagePart.size($0, of: page) }, bands = SpreadLayout.bands(parts)
        #expect(sizes == [CGSize(width: 600, height: 600), page])
        let frames = SpreadLayout.frames(of: sizes, bands: bands, height: 400, rightToLeft: false)
        #expect(frames == [CGRect(x: 0, y: 100, width: 300, height: 300), CGRect(x: 300, y: 0, width: 300, height: 400)])
        #expect(SpreadLayout.height(of: sizes, bands: bands, in: CGSize(width: 600, height: 900), scaling: .fitWidth, displayScale: 2) == 400)
        // One page alone fills the height, whatever was cut from it.
        #expect(SpreadLayout.bands([parts[0]]) == [.full])
        // The whole image lies so that its part fills the view.
        #expect(PagePart.frame(parts[0], in: CGSize(width: 300, height: 300)) == CGRect(x: 0, y: -100, width: 300, height: 400))
    }

    @Test func stripFindsPagesAndKeepsItsPlace() {
        let guess = StripLayout(heights: [nil, nil, nil], estimate: 1000, gap: 10, top: 60)
        #expect(guess.items.map(\.top) == [60, 1070, 2080] && guess.end == 3080)
        #expect(guess.page(at: 0) == 0 && guess.page(at: 1069) == 0 && guess.page(at: 1070) == 1 && guess.page(at: 9999) == 2)
        // A page above turns out taller: what is on screen moves down with it.
        let taller = StripLayout(heights: [1500, nil, nil], estimate: 1000, gap: 10, top: 60)
        #expect(guess.shift(to: taller, viewTop: 1200) == 500)
        // The page at the top edge itself: its bottom, and so all below it, stays where it was.
        #expect(guess.shift(to: taller, viewTop: 900) == 500)
        // From the page's very top, it opens downwards.
        #expect(guess.shift(to: taller, viewTop: 60) == 0)
        // Pages further down change nothing.
        #expect(guess.shift(to: StripLayout(heights: [nil, nil, 5], estimate: 1000, gap: 10, top: 60), viewTop: 1200) == 0)
    }
}

struct PageFilesTests {
    func page(_ n: Int) -> Page { Page(index: UInt32(n), url: "https://pages.test/\(n + 1)", text: nil, headers: [:], thumbnail: nil, description: nil) }

    @Test func loadsAPageOnceAndAgainAfterEvicting() async throws {
        let fake = FakePages()
        let files = testFiles(fake)
        #expect(files.existing(page(0)) == nil)
        let file = try await files.get(page(0))
        #expect(try await files.get(page(0)) == file)
        #expect(files.existing(page(0)) == file)
        #expect(fake.fetched.count == 1)
        files.evict(page(0))
        _ = try await files.get(page(0))
        #expect(fake.fetched.count == 2)
    }

    @Test func requestsForTheSamePageShareOneDownload() async throws {
        let fake = FakePages(delay: .milliseconds(50))
        let files = testFiles(fake)
        async let one = files.get(page(0))
        async let two = files.get(page(0))
        #expect(try await one == two)
        #expect(fake.fetched.count == 1)
    }

    @Test func thePageOnScreenGoesFirstAndStalePreloadsAreDropped() async throws {
        let fake = FakePages(delay: .milliseconds(80))
        let files = testFiles(fake)
        files.prefetch((0..<8).map(page))
        files.prefetch([page(20)])
        _ = try await files.get(page(30))
        await waitUntil("page 21 loaded") { files.existing(page(20)) != nil }
        let numbers = fake.fetched.compactMap { Int($0.split(separator: "/").last!) }
        #expect(numbers.count == 6, "four were running, the page on screen and the wanted preload follow")
        #expect(Set(numbers).isSuperset(of: [1, 2, 3, 4, 21, 31]))
        #expect(numbers.firstIndex(of: 31)! < numbers.firstIndex(of: 21)!)
    }

    @Test func anAnswerThatIsNoImageFails() async throws {
        struct Html: PageFetcher {
            func fetch(url: String, headers: [String: String], into file: URL) async throws { try Data("<html>not today, sorry".utf8).write(to: file) }
        }
        let files = testFiles(Html())
        await #expect(throws: PageError.self) { try await files.get(page(0)) }
        #expect(files.existing(page(0)) == nil)
        await #expect(throws: PageError.self) { try await files.get(page(0)) }
    }

    @Test func downloadedPagesAreReadFromTheirOwnFile() async throws {
        let file = temporaryFolder().appendingPathComponent("0001 ü.png")
        try FakePages.image(CGSize(width: 1, height: 1)).write(to: file)
        let fake = FakePages()
        let page = Page(index: 0, url: file.absoluteString, text: nil, headers: [:], thumbnail: nil, description: nil)
        #expect(try await testFiles(fake).get(page).path == file.path)
        #expect(fake.fetched.isEmpty)
    }

    @Test func keepsToItsBudget() async throws {
        let one = FakePages.image(CGSize(width: 800, height: 1200)).count
        let files = testFiles(budget: one * 4)
        for n in 0..<5 {
            _ = try await files.get(page(n))
            try await Task.sleep(for: .milliseconds(15))
        }
        #expect(files.existing(page(4)) != nil && files.existing(page(3)) != nil)
        #expect(files.existing(page(0)) == nil && files.existing(page(1)) == nil)
    }

    @Test func tellsAChallengeFromARefusal() {
        let check = Data("<title>Just a moment...</title>".utf8)
        #expect(HTTPPageFetcher.isChallenge(status: 403, server: "cloudflare", mitigated: "", body: check))
        #expect(HTTPPageFetcher.isChallenge(status: 403, server: "", mitigated: "challenge", body: Data()))
        #expect(!HTTPPageFetcher.isChallenge(status: 403, server: "cloudflare", mitigated: "", body: Data("Forbidden".utf8)))
        #expect(!HTTPPageFetcher.isChallenge(status: 200, server: "cloudflare", mitigated: "", body: check))
    }

    @Test func aSessionTakesTheHeadersPlace() {
        let headers = ["Referer": "https://a.test", "cookie": "old=1", "User-Agent": "Source"]
        let session = WebSessionData(cookies: ["cf=2; Path=/", "broken", "b=3"], userAgent: "Browser")
        #expect(HTTPPageFetcher.headers(headers, with: session) == ["Referer": "https://a.test", "Cookie": "cf=2; b=3", "User-Agent": "Browser"])
        #expect(HTTPPageFetcher.headers(headers, with: nil) == headers)
    }
}

struct ChallengeGateTests {
    actor Counter { var urls: [String] = []; func add(_ url: String) { urls.append(url) } }

    @Test func severalCallsShowOneCheck() async {
        let counter = Counter()
        let gate = ChallengeGate { _, _ in }
        await gate.setPrompt { url in
            await counter.add(url)
            try? await Task.sleep(for: .milliseconds(50))
            return WebSessionData(cookies: ["a=1"], userAgent: nil)
        }
        async let one = gate.pass("https://www.site.test/a")
        async let two = gate.pass("https://site.test/b")
        async let other = gate.pass("https://else.test/")
        let answers = await [one, two, other]
        #expect(answers.allSatisfy { $0?.cookies == ["a=1"] })
        #expect(await counter.urls.count == 2)
        #expect(await gate.known("https://site.test/x") != nil)
    }

    @Test func tellsTheCheckFromTheSiteAndFromAnAddressForData() {
        #expect(CheckPage.judge(status: 403, title: "Bir dakika…", mitigated: false) == .check)
        #expect(CheckPage.judge(status: 200, title: "Just a moment...", mitigated: false) == .check)
        #expect(CheckPage.judge(status: 200, title: "Site", mitigated: true) == .check)
        #expect(CheckPage.judge(status: 405, title: "Method Not Allowed", mitigated: false) == .notAPage)
        #expect(CheckPage.judge(status: 200, title: "Site", mitigated: false) == .passed)
        #expect(CheckPage.frontPage(URL(string: "https://a.test/api/list?page=2")!)?.absoluteString == "https://a.test/")
        #expect(CheckPage.frontPage(URL(string: "https://a.test/")!) == nil && CheckPage.frontPage(URL(string: "https://a.test")!) == nil)
    }

    @Test func withoutAWindowNothingIsAsked() async {
        #expect(await ChallengeGate { _, _ in }.pass("https://site.test") == nil)
    }
}

@MainActor
struct ReaderModelTests {
    let client: CoreClient
    let demo: DemoTitle

    init() async throws {
        client = try CoreClient.inMemory()
        demo = try await DemoTitle.open(client)
    }

    /// A reader that finished opening.
    func reader(_ chapter: Chapter? = nil, page: Int? = nil, pages: FakePages = FakePages(), part: CGRect? = nil, upscaler: FakeUpscaler? = nil, now: @escaping () -> Date = Date.init) async -> ReaderModel {
        let request = ReaderRequest(sourceID: demoSource, mangaKey: demo.key, chapterKey: chapter?.key, page: page)
        let model = ReaderModel(client: client, request: request, files: testFiles(pages), sizeOf: FakePages.sizeOf, partOf: { _ in part }, upscaler: upscaler, now: now)
        await opened(model)
        return model
    }

    func opened(_ model: ReaderModel) async { await waitUntil("the chapter opened") { !model.isLoading } }

    @Test func movesBetweenChaptersInReadingOrder() async {
        // The source lists newest first: the last one is the first to read.
        let model = await reader(demo.chapters.last)
        #expect(model.errorMessage == nil && !model.pages.isEmpty && model.page == 0)
        #expect(model.next != nil && model.previous == nil)
        model.nextChapter()
        await waitUntil("the next chapter") { !model.isLoading && model.chapter == demo.chapters[demo.chapters.count - 2] }
        model.previousChapterEnd()
        await waitUntil("back") { !model.isLoading && model.chapter == demo.chapters.last }
        #expect(model.page == model.pages.count - 1, "turning back past the first page lands on the last page before it")
    }

    @Test func tryingAgainKeepsThePageThatWasAskedFor() async throws {
        let model = await reader(demo.chapters[demo.chapters.count - 2])
        try await client.uninstallSource(id: demoSource)
        model.previousChapterEnd()
        await waitUntil("the error") { model.errorMessage != nil }
        try await client.installSource(id: demoSource)
        model.retry()
        await waitUntil("the chapter") { !model.isLoading && model.errorMessage == nil }
        #expect(model.chapter == demo.chapters.last && model.page == model.pages.count - 1)
    }

    @Test func writesProgressAtMostOnceASecondAndTheLastPageAtOnce() async {
        final class Clock { var now = Date(timeIntervalSince1970: 1000) }
        let clock = Clock()
        let chapter = demo.chapters.last!
        let model = await reader(chapter, now: { clock.now })
        model.report(1)
        model.report(2)
        await model.finishRecording()
        #expect(await demo.progress(chapter)?.page == 0, "opening wrote page 0; a quick scroll is held back")
        model.flush()
        await model.finishRecording()
        #expect(await demo.progress(chapter)?.page == 2)
        clock.now += 2
        model.report(1)
        await model.finishRecording()
        #expect(await demo.progress(chapter)?.page == 1)
        model.report(model.pages.count - 1)
        await model.finishRecording()
        #expect(await demo.progress(chapter)?.read == true)
    }

    @Test func resumesOnTheSavedPageAndAtTheStartOfAFinishedChapter() async {
        let chapter = demo.chapters.last!
        let first = await reader(chapter, now: { Date() })
        first.report(2)
        first.flush()
        await first.finishRecording()
        #expect(await reader(chapter).page == 2)
        let resumed = await reader()
        #expect(resumed.chapter == chapter && resumed.page == 2)
        resumed.report(resumed.pages.count - 1)
        await resumed.finishRecording()
        #expect(await reader(chapter).page == 0)
    }

    @Test func twoPagesWhenThereIsRoomAndWidePagesAlone() async {
        let model = await reader(demo.chapters.last, pages: FakePages { $0 == 2 ? CGSize(width: 1600, height: 1200) : CGSize(width: 800, height: 1200) })
        #expect(model.spreads.allSatisfy { $0.second == nil })
        model.setRoomForTwo(true)
        #expect(model.spreads.contains { $0.second != nil } && model.spreads[0].pages == [0])
        model.store.want(2)
        await waitUntil("page 3's size") { model.wide == [2] }
        #expect(model.spreads.contains(Spread(first: 2)))
    }

    @Test func croppingFollowsItsSwitchAndLeavesTheLongStripWhole() async throws {
        let part = CGRect(x: 0.1, y: 0.1, width: 0.8, height: 0.8)
        let model = await reader(demo.chapters.last, part: part)
        #expect(model.settings.cropBorders, "on unless it was switched off")
        model.setTitleMode(.rightToLeft)
        model.store.want(0)
        await waitUntil("cut") { model.store.parts[0] == part }
        let size = model.store.size(0)
        model.changeSettings { $0.cropBorders = false }
        #expect(model.store.parts.isEmpty && model.store.size(0) == size)
        // A page that is on screen is cut in place.
        model.changeSettings { $0.cropBorders = true }
        await waitUntil("cut again") { model.store.parts[0] == part }
        model.setTitleMode(.webtoon)
        await waitUntil("whole in the long strip") { model.mode == .webtoon && model.store.parts.isEmpty }
        model.setTitleMode(.vertical)
        await waitUntil("cut in vertical") { model.store.parts[0] == part }
    }

    @Test func modeAndSettingsKeepThePage() async throws {
        let model = await reader(demo.chapters.last)
        model.report(2)
        model.setTitleMode(.webtoon)
        await waitUntil("long strip") { model.titleMode == .webtoon && model.mode == .webtoon }
        #expect(model.page == 2)
        model.changeSettings { $0.readerBackground = .white }
        #expect(model.settings.readerBackground == .white)
        await waitUntil("saved") { (try? await client.preferences())?.readerBackground == .white }
        #expect(model.page == 2 && model.chapter == demo.chapters.last)
    }

    @Test func leavingInTheMiddleJustCloses() async {
        let model = await reader(demo.chapters.last)
        model.close()
        #expect(model.isClosed && model.askCompleted == nil)
    }

    @Test func leavingAtTheEndAsksOnceForALibraryTitle() async throws {
        // A title whose source doesn't call it ongoing.
        var ended: DemoTitle?
        for index in 0..<8 {
            let title = try await DemoTitle.open(client, index: index)
            let key = title.key
            if try await client.run({ try $0.mangaDetails(sourceId: demoSource, key: key) }).status == .completed { ended = title; break }
        }
        let title = try #require(ended, "the demo source has a completed title")
        func atTheEnd() async -> ReaderModel {
            let request = ReaderRequest(sourceID: demoSource, mangaKey: title.key, chapterKey: title.chapters.first!.key, page: ReaderModel.lastPage)
            let model = ReaderModel(client: client, request: request, files: testFiles(), sizeOf: FakePages.sizeOf)
            await opened(model)
            // The source is asked whether the title goes on.
            try? await Task.sleep(for: .milliseconds(100))
            return model
        }
        let outside = await atTheEnd()
        outside.close()
        await waitUntil("closed, it isn't in the library") { outside.isClosed }

        let id = try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        let model = await atTheEnd()
        model.close()
        await waitUntil("asked") { model.askCompleted == id }
        #expect(!model.isClosed)
        model.answerCompleted(true)
        #expect(model.isClosed)
        await model.finishRecording()
        let completed = try #require(try await client.folders().first { $0.statusKey == "completed" })
        #expect(try await client.titleFolders(titleID: id).contains(completed.id))

        let again = await atTheEnd()
        again.close()
        await waitUntil("closed, it is completed") { again.isClosed }
    }

    @Test func theChapterListCarriesReadState() async throws {
        let chapter = demo.chapters.last!
        let model = await reader(chapter)
        model.report(model.pages.count - 1)
        await model.finishRecording()
        let rows = await model.chapterRows()
        #expect(rows.map(\.chapter) == demo.chapters)
        #expect(rows.last?.progress?.read == true && rows.first?.progress == nil)
    }

    // MARK: Upscaling

    @Test func upscalesThePageOnScreenAndTheOnesAhead() async throws {
        let upscaler = FakeUpscaler()
        let model = await reader(demo.chapters.last, upscaler: upscaler)
        #expect(!model.upscale.active && upscaler.log.isEmpty, "off until it is turned on")
        model.store.want(0)
        model.setUpscale(TitleUpscale(on: true, model: .animeVideoV3, scale: 2))
        let ahead = min(4, model.pages.count)
        await waitUntil("the page and three more") { model.store.upscaled.count == ahead }
        #expect(upscaler.log.count == ahead)
        #expect(model.store.image(0) != model.store.original(0) && model.store.size(0) == CGSize(width: 800, height: 1200))

        // Off shows the originals; on again takes the kept pages.
        model.setUpscale(TitleUpscale(on: false, model: .animeVideoV3, scale: 2))
        #expect(model.store.upscaled.isEmpty)
        model.setUpscale(TitleUpscale(on: true, model: .animeVideoV3, scale: 2))
        await waitUntil("from the cache") { model.store.upscaled.count == ahead }
        #expect(upscaler.log.count == ahead)

        // Another scale is made anew.
        model.setUpscale(TitleUpscale(on: true, model: .animeVideoV3, scale: 3))
        await waitUntil("three times as large") { upscaler.log.count == ahead * 2 && model.store.upscaled.count == ahead }
    }

    @Test func nothingIsUpscaledWhereNothingCan() async {
        let upscaler = FakeUpscaler()
        upscaler.status = UpscaleStatus(probe: UpscaleProbe(video: [.gpu: ProbeResult(problem: .cantRun)]))
        let model = await reader(demo.chapters.last, upscaler: upscaler)
        model.setUpscale(TitleUpscale(on: true, model: .animeVideoV3, scale: 2))
        try? await Task.sleep(for: .milliseconds(100))
        #expect(!model.upscale.active && upscaler.log.isEmpty)
    }
}

/// Enlarges nothing, but says so quickly.
@MainActor
final class FakeUpscaler: PageUpscaling {
    var status = UpscaleStatus(probe: UpscaleProbe(video: [.gpu: ProbeResult(ms: 5), .neuralEngine: ProbeResult(ms: 3)], anime4k: ProbeResult(ms: 2)))
    private(set) var log: [(model: UpscaleModel, scale: Int)] = []

    func upscale(file: URL, model: UpscaleModel, scale: Int, skipTallerThan: Int) async -> UpscaleOutcome {
        log.append((model, scale))
        let size = FakePages.sizeOf(file) ?? .zero
        if skipTallerThan > 0, Int(size.height) > skipTallerThan { return .skipped }
        let result = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try? FakePages.image(CGSize(width: size.width * CGFloat(scale), height: size.height * CGFloat(scale))).write(to: result)
        return .done(result)
    }
}

struct UpscaleStatusTests {
    func status(_ video: [UpscaleDevice: Double], anime4k: Double? = nil) -> UpscaleStatus {
        UpscaleStatus(probe: UpscaleProbe(video: video.mapValues { ProbeResult(ms: $0) }, anime4k: anime4k.map { ProbeResult(ms: $0) }))
    }

    @Test func readingTakesTheFasterChipAndDownloadsTheNeuralEngine() {
        // Owner, 2026-12-25.
        let fastGPU = status([.gpu: 5, .neuralEngine: 9])
        #expect(fastGPU.device == .gpu && fastGPU.downloadDevice == .neuralEngine)
        let fastEngine = status([.gpu: 9, .neuralEngine: 5])
        #expect(fastEngine.device == .neuralEngine && fastEngine.downloadDevice == .neuralEngine)
        #expect(status([.gpu: 5]).downloadDevice == .gpu, "no Neural Engine here")
    }

    @Test func theProcessorComesLast() {
        #expect(status([.gpu: 10, .cpu: 1]).device == .gpu, "the graphics chip is fast enough")
        #expect(status([.gpu: 100, .cpu: 50]).device == .cpu, "both are over the limit, the processor is faster")
        #expect(status([.cpu: 50]).device == .cpu)
        #expect(status([.cpu: 50]).slow(.animeVideoV3)?.onProcessor == true)
        #expect(status([.gpu: 100]).slow(.animeVideoV3)?.onProcessor == false)
        #expect(status([.gpu: 5]).slow(.animeVideoV3) == nil)
    }

    @Test func theOtherModelRunsWhereOnlyThatCan() {
        let slowShader = status([.neuralEngine: 5], anime4k: 500)
        #expect(slowShader.anime4kTooSlow && slowShader.resolve(.anime4K) == .animeVideoV3)
        #expect(status([:], anime4k: 5).resolve(.animeVideoV3) == .anime4K)
        #expect(status([:]).resolve(.anime4K) == nil && !status([:]).available)
        var stopped = status([.gpu: 5])
        stopped.stopped = true
        #expect(!stopped.available && !stopped.canUpscaleDownloads)
    }
}

import CoreGraphics
import Foundation
import ImageIO
import Testing
@testable import Comicly

private final class Here {}

/// The upscalers against pictures made without any of the app's code (android/tools/upscale_references.py).
struct UpscaleOutputTests {
    /// Left, top, width, height in page pixels: the part of the page the 3× and 4× references show.
    static let seam = CGRect(x: 190, y: 190, width: 100, height: 90)

    func picture(_ name: String) throws -> PixelImage {
        let url = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "webp", subdirectory: "upscale"))
        return try PixelImage(source: try #require(CGImageSourceCreateWithURL(url as CFURL, nil)))
    }

    /// The largest and the mean difference of a color value.
    func difference(_ got: PixelImage, _ want: PixelImage, _ scale: Int) -> (largest: Int, mean: Double) {
        let whole = want.width == got.width
        let left = whole ? 0 : Int(Self.seam.minX) * scale, top = whole ? 0 : Int(Self.seam.minY) * scale
        var largest = 0, sum = 0
        for y in 0..<want.height {
            let a = got.row(top + y).assumingMemoryBound(to: UInt8.self) + left * 4, b = want.row(y).assumingMemoryBound(to: UInt8.self)
            for x in 0..<want.width { for c in 0..<3 {
                let d = abs(Int(a[x * 4 + c]) - Int(b[x * 4 + c]))
                largest = max(largest, d)
                sum += d
            } }
        }
        return (largest, Double(sum) / Double(want.width * want.height * 3))
    }

    func compare(_ engine: any PageEngine, _ model: String, _ scale: Int, limit: Int) throws {
        let page = try picture("page")
        let big = try engine.enlarge(page, scale: scale) {}
        #expect(big.width == page.width * scale && big.height == page.height * scale)
        let found = difference(big, try picture("\(model)_x\(scale)"), scale)
        print("MEASURED \(model) \(scale)×: largest difference \(found.largest), mean \(found.mean)")
        #expect(found.largest <= limit && found.mean < 0.6, "\(model) \(scale)×: \(found)")
    }

    @Test(arguments: [2, 3, 4]) func animeVideo(scale: Int) throws { try compare(AnimeVideoEngine(device: .cpu), "animevideov3", scale, limit: 3) }
    @Test(arguments: [2, 3, 4]) func anime4k(scale: Int) throws { try compare(try Anime4KEngine(), "anime4k", scale, limit: 4) }

    @Test func thePNGWriterKeepsEveryPixel() throws {
        for (width, height) in [(701, 503), (1, 1), (3, 40)] {
            let page = UpscaleTest.drawn(width: width, height: height)
            let png = try page.png()
            let source = try #require(CGImageSourceCreateWithData(png as CFData, nil))
            let back = try PixelImage(source: source)
            #expect(back.width == width && back.height == height)
            #expect(memcmp(back.bytes.baseAddress!, page.bytes.baseAddress!, width * height * 4) == 0)
        }
    }

    @Test func theDeviceTestFindsSomethingThatWorks() async {
        let store = ProbeStore(defaults: emptyDefaults(), version: "test")
        let probe = await UpscaleTest(store: store).run()
        print("MEASURED \(probe)")
        #expect(probe.video.values.contains { $0.ms != nil } && store.running == nil)
        store.write(probe)
        #expect(store.read() == probe)
        #expect(ProbeStore(defaults: store.defaults, version: "newer").read() == nil)
    }

    @Test @MainActor func aPageComesOutAsAFile() async throws {
        let upscaler = Upscaler(store: ProbeStore(defaults: emptyDefaults(), version: "test"))
        await upscaler.ensureProbed()
        let page = FileManager.default.temporaryDirectory.appendingPathComponent("page-\(UUID().uuidString).png")
        try UpscaleTest.drawn(width: 300, height: 400).png().write(to: page)
        guard case .done(let file) = await upscaler.upscale(file: page, model: .animeVideoV3, scale: 2, skipTallerThan: 4000) else {
            Issue.record("not upscaled")
            return
        }
        #expect(imageSize(of: file) == CGSize(width: 600, height: 800))
        guard case .skipped = await upscaler.upscale(file: page, model: .animeVideoV3, scale: 2, skipTallerThan: 300) else {
            Issue.record("should be skipped")
            return
        }
        // A download, on the core's thread.
        let baker = DownloadUpscaler(upscaler: upscaler) { false }
        let data = try Data(contentsOf: page)
        let outcome = await Task.detached { baker.upscale(image: data, model: .anime4K, scale: 2, skipTallerThan: 0) }.value
        guard case .done(let png) = outcome else {
            Issue.record("not upscaled: \(outcome)")
            return
        }
        #expect(ImageKind(head: png) == .png)
    }
}

struct KeychainTests {
    @Test func tokensAreKeptReplacedAndDeleted() {
        let store = KeychainTokenStore()
        // Unsigned test runs may have no Keychain: then nothing can be said about it.
        guard store.save("one", for: .mangaBaka) else { return }
        #expect(store.load(.mangaBaka) == "one")
        store.save("two", for: .mangaBaka)
        #expect(store.load(.mangaBaka) == "two" && store.load(.kitsu) == nil)
        store.delete(.mangaBaka)
        #expect(store.load(.mangaBaka) == nil)
    }

    @Test func aServicesSecretsGoTogetherAndNoOthers() {
        let (gone, kept) = (KeychainSecrets(service: "test.gone"), KeychainSecrets(service: "test.kept"))
        guard gone.save("1", for: "a"), gone.save("2", for: "b"), kept.save("3", for: "a") else { return }
        gone.deleteAll()
        #expect(gone.load("a") == nil && gone.load("b") == nil && kept.load("a") == "3")
        kept.deleteAll()
    }

    /// An update must not sign anyone out: only a place without a library is new.
    @Test func onlyAPlaceWithoutALibraryIsNew() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        #expect(CoreClient.isNew(dir))
        _ = try CoreClient.open(dataDirectory: dir)
        #expect(!CoreClient.isNew(dir))
    }
}

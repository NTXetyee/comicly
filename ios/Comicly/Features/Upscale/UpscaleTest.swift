import Foundation
import Metal

/// What the device can do, kept for this version of the app and the system.
struct ProbeStore {
    var defaults = UserDefaults.standard
    var version = "\(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "0") \(ProcessInfo.processInfo.operatingSystemVersionString)"

    private struct Kept: Codable {
        let version: String
        let probe: UpscaleProbe
    }

    func read() -> UpscaleProbe? {
        guard let kept = defaults.data(forKey: "upscale.probe").flatMap({ try? JSONDecoder().decode(Kept.self, from: $0) }), kept.version == version else { return nil }
        return kept.probe
    }

    func write(_ probe: UpscaleProbe) { defaults.set(try? JSONEncoder().encode(Kept(version: version, probe: probe)), forKey: "upscale.probe") }

    /// What is being tested right now. Still there at the next start: the app ended during it.
    var running: String? {
        get { defaults.string(forKey: "upscale.testing") }
        nonmutating set { defaults.set(newValue, forKey: "upscale.testing") }
    }
}

/// Times each way to upscale on one drawn tile, and looks whether the picture came out right.
struct UpscaleTest: Sendable {
    nonisolated(unsafe) let store: ProbeStore

    func run() async -> UpscaleProbe {
        let crashed = store.running
        store.running = nil
        var probe = UpscaleProbe()
        probe.overheadMs = await Self.overhead()
        for device in [UpscaleDevice.neuralEngine, .gpu] { probe.video[device] = await video(device, crashed) }
        let status = UpscaleStatus(probe: probe)
        // The processor is slow and warm work: only when the chips aren't fast enough.
        if !UpscaleChoice.within([UpscaleDevice.neuralEngine, .gpu].compactMap(status.pageMs(on:)).min()) { probe.video[.cpu] = await video(.cpu, crashed) }
        probe.anime4k = await test("anime4k", crashed, tiles: 1, side: UpscaleStatus.anime4kTile) { try Anime4KEngine() }
        return probe
    }

    private func video(_ device: UpscaleDevice, _ crashed: String?) async -> ProbeResult {
        let engine = AnimeVideoEngine(device: device)
        guard (try? await engine.runsOnDevice(scale: 2)) == true else { return ProbeResult(problem: device == .cpu ? .cantRun : .missing) }
        return await test("video.\(device.rawValue)", crashed, tiles: 4, side: UpscaleStatus.videoTile) { engine }
    }

    /// `tiles` tiles in a row, the best of three after a first run that loads everything.
    private func test(_ name: String, _ crashed: String?, tiles: Int, side: Int, _ open: @escaping @Sendable () throws -> any PageEngine) async -> ProbeResult {
        if crashed == name { return ProbeResult(problem: .crashed) }
        store.running = name
        defer { store.running = nil }
        return await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                let step = tiles == 1 ? side : side - 2 * UpscaleStatus.videoOverlap
                let page = Self.drawn(width: step * tiles, height: side)
                do {
                    let engine = try open()
                    let first = try engine.enlarge(page, scale: 2) {}
                    guard Self.looksRight(first, page) else { return continuation.resume(returning: ProbeResult(problem: .wrongPicture)) }
                    var best = Double.infinity
                    for _ in 0..<3 { best = min(best, try Self.time { _ = try engine.enlarge(page, scale: 2) {} }) }
                    continuation.resume(returning: ProbeResult(ms: best / Double(tiles)))
                } catch {
                    continuation.resume(returning: ProbeResult(problem: .cantRun))
                }
            }
        }
    }

    /// Packing the reference page into a PNG, by a part of it.
    private static func overhead() async -> Double {
        await Task.detached {
            let part = drawn(width: 1200, height: 850)
            return (try? time { _ = try part.png() }).map { $0 * 4 } ?? 0
        }.value
    }

    private static func time(_ body: () throws -> Void) rethrows -> Double {
        let start = ContinuousClock.now
        try body()
        let spent = (ContinuousClock.now - start).components
        return Double(spent.seconds) * 1000 + Double(spent.attoseconds) / 1e15
    }

    /// Lines, dots and a gradient: what a page looks like.
    static func drawn(width: Int, height: Int) -> PixelImage {
        let image = PixelImage(width: width, height: height)
        for y in 0..<height {
            let line = image.row(y).assumingMemoryBound(to: UInt8.self)
            for x in 0..<width {
                let ink = (x + y) % 61 < 3 || (x % 6 < 2 && y % 6 < 2 && y < height / 3)
                let gradient = y > height * 3 / 4
                line[x * 4] = ink ? 20 : gradient ? UInt8(255 - 255 * x / width) : 240
                line[x * 4 + 1] = ink ? 20 : gradient ? 120 : 240
                line[x * 4 + 2] = ink ? 20 : gradient ? UInt8(255 * x / width) : 240
                line[x * 4 + 3] = 255
            }
        }
        return image
    }

    /// Averaged back down, the enlarged picture must be close to the page.
    static func looksRight(_ big: PixelImage, _ page: PixelImage) -> Bool {
        guard big.width == page.width * 2, big.height == page.height * 2 else { return false }
        var difference = 0
        for y in 0..<page.height {
            let line = page.row(y).assumingMemoryBound(to: UInt8.self)
            let one = big.row(2 * y).assumingMemoryBound(to: UInt8.self), two = big.row(2 * y + 1).assumingMemoryBound(to: UInt8.self)
            for x in 0..<page.width {
                for c in 0..<3 {
                    let p = 8 * x + c
                    let mean = (Int(one[p]) + Int(one[p + 4]) + Int(two[p]) + Int(two[p + 4])) / 4
                    difference += abs(mean - Int(line[4 * x + c]))
                }
            }
        }
        return difference < page.width * page.height * 3 * 24
    }
}

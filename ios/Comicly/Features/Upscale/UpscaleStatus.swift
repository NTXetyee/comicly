import Foundation

/// What animevideov3 runs on.
enum UpscaleDevice: String, Codable, Sendable, CaseIterable {
    case gpu, neuralEngine, cpu
}

/// Why something can't upscale on this device.
enum ProbeProblem: String, Codable, Sendable {
    /// Missing here (the simulator has no Neural Engine).
    case missing
    case cantRun
    /// The app ended while it was being tested.
    case crashed
    case timedOut
    /// It ran, but the picture came out wrong.
    case wrongPicture
}

/// One thing that was tried: `ms` for one tile, or why it can't run.
struct ProbeResult: Codable, Equatable, Sendable {
    var ms: Double?
    var problem: ProbeProblem?

    init(ms: Double) { self.ms = ms }
    init(problem: ProbeProblem) { self.problem = problem }
}

/// What this device can do, measured once per app and system version. nil means it wasn't tried.
struct UpscaleProbe: Codable, Equatable, Sendable {
    /// animevideov3, one tile, by what it ran on. The processor is only tried when neither of the others is fast enough.
    var video: [UpscaleDevice: ProbeResult] = [:]
    /// Anime4K on the graphics chip, one tile.
    var anime4k: ProbeResult?
    /// What a page costs besides the model: decoding, cutting and joining tiles, the PNG.
    var overheadMs: Double = 0
    /// How many times the device was tested.
    var tries = 1

    /// A test was lost or took too long, which also happens when the system was busy or short of memory.
    var unlucky: Bool {
        (Array(video.values) + [anime4k].compactMap { $0 }).contains { $0.problem == .crashed || $0.problem == .timedOut }
    }
}

/// That upscaling is slow here: about `pageMs` for a page.
struct SlowUpscaling: Equatable, Sendable {
    let pageMs: Double
    /// Because neither the graphics chip nor the Neural Engine can do it.
    let onProcessor: Bool
}

/// Which device runs animevideov3, from estimates for a whole reference page (1200×1700 at 2×).
enum UpscaleChoice {
    /// The limit for the reference page (decision 31).
    static let pageBudgetMs = 600.0
    static let referencePage = CGSize(width: 1200, height: 1700)

    static func within(_ pageMs: Double?) -> Bool { pageMs.map { $0 <= pageBudgetMs } ?? false }

    /// While reading (owner, 2026-12-25): the graphics chip or the Neural Engine, whichever tested faster.
    /// The processor only when neither works, or when both are over the limit and it is faster still (decision 29).
    static func whileReading(_ pageMs: [UpscaleDevice: Double]) -> UpscaleDevice? {
        let chips = [UpscaleDevice.neuralEngine, .gpu].filter { pageMs[$0] != nil }
        let best = chips.min { pageMs[$0]! < pageMs[$1]! }
        guard let cpu = pageMs[.cpu] else { return best }
        guard let best else { return .cpu }
        return within(pageMs[best]) || pageMs[best]! <= cpu ? best : .cpu
    }

    /// Upscaled downloads (owner, 2026-12-25): the Neural Engine, since iPadOS takes the graphics chip away
    /// as soon as the screen locks. Without one: the graphics chip, else the processor.
    static func forDownloads(_ pageMs: [UpscaleDevice: Double]) -> UpscaleDevice? {
        [.neuralEngine, .gpu, .cpu].first { pageMs[$0] != nil }
    }

    /// Model runs for the reference page, for tiles whose cores are `step` px wide with `overlap` px around them.
    static func referenceTiles(step: Int, overlap: Int) -> Int {
        func tiles(_ side: CGFloat) -> Int { Int(side) <= step + 2 * overlap ? 1 : Int((side / CGFloat(step)).rounded(.up)) }
        return tiles(referencePage.width) * tiles(referencePage.height)
    }
}

/// What can upscale now, and how fast.
struct UpscaleStatus: Equatable, Sendable {
    /// Tiles of animevideov3: 256 px in, of which 224 count.
    static let videoTile = 256
    static let videoOverlap = 16
    static let anime4kTile = 512

    /// nil until this device was tested.
    var probe: UpscaleProbe?
    var probing = false
    /// Too many pages failed: upscaling is off until the app restarts.
    var stopped = false

    private var videoPageMs: [UpscaleDevice: Double] {
        guard let probe else { return [:] }
        let tiles = Double(UpscaleChoice.referenceTiles(step: Self.videoTile - 2 * Self.videoOverlap, overlap: Self.videoOverlap))
        return probe.video.compactMapValues { $0.ms.map { $0 * tiles + probe.overheadMs } }
    }

    /// Where animevideov3 runs while reading, or nil when it can't.
    var device: UpscaleDevice? { UpscaleChoice.whileReading(videoPageMs) }
    /// Where it runs for upscaled downloads.
    var downloadDevice: UpscaleDevice? { UpscaleChoice.forDownloads(videoPageMs) }

    func pageMs(on device: UpscaleDevice) -> Double? { videoPageMs[device] }

    /// About how long a page takes while reading with `model`, or nil when it can't run.
    func pageMs(_ model: UpscaleModel) -> Double? {
        switch model {
        case .anime4K:
            (probe?.anime4k?.ms).map { $0 * Double(UpscaleChoice.referenceTiles(step: Self.anime4kTile, overlap: 0)) + (probe?.overheadMs ?? 0) }
        case .animeVideoV3:
            device.flatMap(pageMs(on:))
        }
    }

    /// Anime4K works, but over the limit: it can't be picked.
    var anime4kTooSlow: Bool { pageMs(.anime4K).map { !UpscaleChoice.within($0) } ?? false }

    func isAvailable(_ model: UpscaleModel) -> Bool {
        guard !stopped else { return false }
        return switch model {
        case .anime4K: pageMs(.anime4K) != nil && !anime4kTooSlow
        case .animeVideoV3: device != nil
        }
    }

    /// Some model can run while reading: the reader shows its switch.
    var available: Bool { isAvailable(.animeVideoV3) || isAvailable(.anime4K) }

    /// Menus offer "Download upscaled". Downloads always use animevideov3.
    var canUpscaleDownloads: Bool { !stopped && downloadDevice != nil }

    /// The model that runs for a choice: the chosen one, else the other if only that can run here.
    func resolve(_ model: UpscaleModel) -> UpscaleModel? {
        if isAvailable(model) { return model }
        return [UpscaleModel.animeVideoV3, .anime4K].first(where: isAvailable)
    }

    /// The warning where upscaling is turned on (decisions 28 and 29); nil within the limit.
    func slow(_ model: UpscaleModel) -> SlowUpscaling? {
        guard resolve(model) == .animeVideoV3, let ms = pageMs(.animeVideoV3), !UpscaleChoice.within(ms) else { return nil }
        return SlowUpscaling(pageMs: ms, onProcessor: device == .cpu && videoPageMs[.gpu] == nil && videoPageMs[.neuralEngine] == nil)
    }
}

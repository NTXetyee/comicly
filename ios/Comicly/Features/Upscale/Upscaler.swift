import Foundation
import ImageIO
import Observation
import UIKit

/// Upscales page images on this device (design chapter 5). The core decides what to upscale next and keeps the
/// results; this turns a page into an enlarged PNG, and finds out what the device can do.
@MainActor
@Observable
final class Upscaler: PageUpscaling {
    private(set) var status = UpscaleStatus() { didSet { snapshot.set(status) } }

    /// The status for the core's thread.
    @ObservationIgnored let snapshot = StatusBox()
    @ObservationIgnored private let store: ProbeStore
    @ObservationIgnored private let known: UpscaleProbe?
    @ObservationIgnored private var probing: Task<Void, Never>?
    @ObservationIgnored private let worker = UpscaleWorker(name: "reading")
    @ObservationIgnored private var failures = 0

    /// The largest side of an upscaled page: what one texture and WebP hold.
    nonisolated static let maxSide = 16383
    private static let maxFailures = 10

    /// `known`: what the test would find, for screens that are only looked at.
    init(store: ProbeStore = ProbeStore(), known: UpscaleProbe? = nil) {
        self.store = store
        self.known = known
    }

    /// Tests this device, unless that was done for this version of the app and the system.
    func ensureProbed() async {
        if status.probe != nil { return }
        if probing == nil { probing = Task { await probe() } }
        await probing?.value
        probing = nil
    }

    private func probe() async {
        if let known {
            status.probe = known
            return
        }
        let kept = store.read()
        if let kept, !kept.unlucky || kept.tries >= 3 {
            status.probe = kept
            return
        }
        status.probing = true
        var probe = await UpscaleTest(store: store).run()
        probe.tries = (kept?.tries ?? 0) + 1
        store.write(probe)
        status.probe = probe
        status.probing = false
    }

    func upscale(file: URL, model: UpscaleModel, scale: Int, skipTallerThan: Int) async -> UpscaleOutcome {
        guard let resolved = status.resolve(model) else { return .unavailable }
        guard let size = imageSize(of: file) else { return .failed }
        if Self.skips(size, scale: scale, skipTallerThan: skipTallerThan) { return .skipped }
        let kind: UpscaleWorker.Kind = resolved == .anime4K ? .anime4k : .video(status.device ?? .cpu)
        do {
            let png = try await worker.png(kind, scale: scale) { CGImageSourceCreateWithURL(file as CFURL, nil) }
            let result = FileManager.default.temporaryDirectory.appendingPathComponent("upscaled-\(UUID().uuidString).png")
            try png.write(to: result)
            return .done(result)
        } catch is CancellationError {
            return .failed
        } catch {
            if (error as? UpscaleError)?.isTemporary == true { return .unavailable }
            // The page's original stays on screen. After many failures something is wrong with more than a page.
            failures += 1
            if failures >= Self.maxFailures { status.stopped = true }
            return .failed
        }
    }

    nonisolated static func skips(_ size: CGSize, scale: Int, skipTallerThan: Int) -> Bool {
        (skipTallerThan > 0 && Int(size.height) > skipTallerThan) || Int(max(size.width, size.height)) * scale > maxSide
    }
}

/// `UpscaleStatus` for other threads.
final class StatusBox: @unchecked Sendable {
    private let lock = NSLock()
    private var status = UpscaleStatus()
    func get() -> UpscaleStatus { lock.withLock { status } }
    func set(_ value: UpscaleStatus) { lock.withLock { status = value } }
}

/// Runs an engine on a queue of its own and lets go of it when nothing was upscaled for a while: a model holds a lot
/// of memory.
final class UpscaleWorker: @unchecked Sendable {
    enum Kind: Equatable, Sendable {
        case anime4k
        case video(UpscaleDevice)
    }

    private let queue: DispatchQueue
    // Only touched on `queue`.
    private var engine: (kind: Kind, engine: any PageEngine)?
    private var used = 0

    init(name: String) { queue = DispatchQueue(label: "app.comicly.upscale.\(name)", qos: .userInitiated) }

    /// Cancelling the task stops before the next tile.
    func png(_ kind: Kind, scale: Int, source: @escaping @Sendable () -> CGImageSource?) async throws -> Data {
        let cancel = CancelFlag()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                queue.async { continuation.resume(with: Result { try self.run(kind, scale, source, cancel) }) }
            }
        } onCancel: {
            cancel.set()
        }
    }

    /// The same on the caller's thread, which waits.
    func pngNow(_ kind: Kind, scale: Int, source: @escaping @Sendable () -> CGImageSource?) throws -> Data {
        try queue.sync { try run(kind, scale, source, CancelFlag()) }
    }

    private func run(_ kind: Kind, _ scale: Int, _ source: () -> CGImageSource?, _ cancel: CancelFlag) throws -> Data {
        func stop() throws { if cancel.isSet { throw CancellationError() } }
        // The Neural Engine and the processor don't draw.
        let drawsToo = kind == .anime4k || kind == .video(.gpu)
        func check() throws {
            try stop()
            if drawsToo { try ScreenMotion.shared.waitUntilStill(stop) }
        }
        try check()
        used += 1
        let mine = used
        defer {
            queue.asyncAfter(deadline: .now() + 30) { [weak self] in if self?.used == mine { self?.engine = nil } }
        }
        return try autoreleasepool {
            guard let image = source() else { throw UpscaleError(message: "Not an image") }
            let page = try PixelImage(source: image)
            do {
                let big = try engine(for: kind).enlarge(page, scale: scale, check: check)
                try check()
                return try big.png()
            } catch {
                // A lost graphics chip opens again for the next page.
                if !(error is CancellationError) { engine = nil }
                throw error
            }
        }
    }

    private func engine(for kind: Kind) throws -> any PageEngine {
        if let engine, engine.kind == kind { return engine.engine }
        engine = nil
        let opened: any PageEngine = switch kind {
        case .anime4k: try Anime4KEngine()
        case .video(let device): AnimeVideoEngine(device: device)
        }
        engine = (kind, opened)
        return opened
    }
}

/// "Download upscaled": the core's own thread calls this for each page of a downloaded chapter and waits for the result.
/// It runs on the Neural Engine, which keeps working when the iPad locks (owner, 2026-12-25), and always with
/// animevideov3: Anime4K needs the graphics chip.
final class DownloadUpscaler: PageUpscaler, @unchecked Sendable {
    private let upscaler: Upscaler
    private let snapshot: StatusBox
    private let worker = UpscaleWorker(name: "downloads")
    /// The app is in the background, where the graphics chip can't be used.
    private let inBackground: @Sendable () -> Bool

    @MainActor
    init(upscaler: Upscaler, inBackground: @escaping @Sendable () -> Bool) {
        self.upscaler = upscaler
        snapshot = upscaler.snapshot
        self.inBackground = inBackground
    }

    func upscale(image: Data, model: UpscaleModel, scale: UInt32, skipTallerThan: UInt32) -> BakeOutcome {
        if snapshot.get().probe == nil {
            let tested = DispatchSemaphore(value: 0)
            Task { @MainActor [upscaler] in
                await upscaler.ensureProbed()
                tested.signal()
            }
            tested.wait()
        }
        let status = snapshot.get()
        guard status.canUpscaleDownloads, let device = status.downloadDevice, !(device == .gpu && inBackground()) else { return .unavailable }
        guard let source = CGImageSourceCreateWithData(image as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int, let height = properties[kCGImagePropertyPixelHeight] as? Int
        else { return .failed(reason: "not an image") }
        if Upscaler.skips(CGSize(width: width, height: height), scale: Int(scale), skipTallerThan: Int(skipTallerThan)) { return .skipped }
        do {
            return .done(png: try worker.pngNow(.video(device), scale: Int(scale)) { CGImageSourceCreateWithData(image as CFData, nil) })
        } catch {
            return (error as? UpscaleError)?.isTemporary == true ? .unavailable : .failed(reason: error.localizedDescription)
        }
    }
}

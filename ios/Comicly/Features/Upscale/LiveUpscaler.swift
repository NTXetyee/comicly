import Foundation

/// What became of a page that was to be upscaled.
enum UpscaleOutcome: Sendable {
    /// The enlarged page, as a PNG file for the core's cache to take.
    case done(URL)
    /// Taller than "Skip images taller than", or too large once upscaled: the page stays as it is.
    case skipped
    /// Nothing here can run that model now.
    case unavailable
    case failed
}

/// Turns a page's image into an enlarged one on this device.
@MainActor
protocol PageUpscaling: AnyObject {
    var status: UpscaleStatus { get }
    /// Cancelling the task stops before the next tile.
    func upscale(file: URL, model: UpscaleModel, scale: Int, skipTallerThan: Int) async -> UpscaleOutcome
}

/// Upscaling while reading (design chapter 5): the page on screen first, then the pages ahead in the order
/// the core gives. Results go to the core's cache and come back through `onReady`. One page runs at a
/// time; a new schedule drops pages that aren't wanted any more.
@MainActor
final class LiveUpscaler {
    struct Request: Hashable {
        let page: Page
        let key: UpscaleKey
        let skipTallerThan: Int
        /// Whatever the cache holds is out of date.
        var again = false
    }

    private let client: CoreClient
    private let upscaler: any PageUpscaling
    private let files: PageFiles
    private let onReady: (UpscaleKey, URL) -> Void

    private var queue: [Request] = []
    /// Too tall, or failed: shown as they are.
    private var skipped: Set<Request> = []
    private var running: (request: Request, task: Task<Void, Never>)?

    init(client: CoreClient, upscaler: any PageUpscaling, files: PageFiles, onReady: @escaping (UpscaleKey, URL) -> Void) {
        self.client = client
        self.upscaler = upscaler
        self.files = files
        self.onReady = onReady
    }

    /// Replaces what is waiting. A running page that is still wanted goes on.
    func schedule(_ requests: [Request]) {
        let wanted = requests.filter { !skipped.contains($0) }
        queue = wanted.filter { $0 != running?.request }
        if let running, !wanted.contains(running.request) { running.task.cancel() }
        next()
    }

    private func next() {
        guard running == nil, !queue.isEmpty else { return }
        let request = queue.removeFirst()
        let task = Task {
            if let file = await upscaled(request), !Task.isCancelled { onReady(request.key, file) }
            running = nil
            next()
        }
        running = (request, task)
    }

    private func upscaled(_ request: Request) async -> URL? {
        let key = request.key
        if !request.again, let path = try? await client.run({ try $0.upscaleCached(key: key) }) { return URL(fileURLWithPath: path) }
        // When the page itself can't be loaded, the reader says so where it is shown.
        guard let image = try? await files.get(request.page), !Task.isCancelled else { return nil }
        switch await upscaler.upscale(file: image, model: key.model, scale: Int(key.scale), skipTallerThan: request.skipTallerThan) {
        case .done(let file):
            defer { try? FileManager.default.removeItem(at: file) }
            guard let path = try? await client.run({ try $0.upscaleStoreFile(key: key, file: file.path) }) else {
                skipped.insert(request)
                return nil
            }
            return URL(fileURLWithPath: path)
        case .unavailable:
            return nil
        case .skipped, .failed:
            if !Task.isCancelled { skipped.insert(request) }
            return nil
        }
    }
}

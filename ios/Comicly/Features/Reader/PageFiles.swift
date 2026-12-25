import Foundation

/// Why a page image couldn't be loaded.
struct PageError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// Loads a page's image into a file. Throws when the answer is no image.
protocol PageFetcher: Sendable {
    func fetch(url: String, headers: [String: String], into file: URL) async throws
}

/// Reader page images as files: a downloaded page's own file, or one in the cache folder that the
/// page is loaded into. Requests for the same page share one download. The page on screen (`get`)
/// goes before pages loaded ahead (`prefetch`).
final class PageFiles: @unchecked Sendable {
    private final class Load {
        let page: Page
        var urgent: Bool
        var task: Task<Void, Never>?
        var waiting: [CheckedContinuation<URL, any Error>] = []

        init(page: Page, urgent: Bool) {
            self.page = page
            self.urgent = urgent
        }
    }

    private static let parallel = 4
    private static let urgentExtra = 2

    let directory: URL
    private let fetcher: any PageFetcher
    private let budget: Int
    private let lock = NSLock()
    private var loads: [String: Load] = [:]
    private var order: [String] = []
    private var cacheSize = -1

    init(directory: URL, fetcher: any PageFetcher, budget: Int = 512 * 1024 * 1024) {
        self.directory = directory
        self.fetcher = fetcher
        self.budget = budget
    }

    /// The page's file, loading it first if needed.
    func get(_ page: Page) async throws -> URL {
        if let file = existing(page) { return file }
        guard page.url != nil else { throw PageError(message: "A text page has no image") }
        return try await withCheckedThrowingContinuation { continuation in
            lock.withLock {
                let load = enqueue(page, urgent: true)
                load.waiting.append(continuation)
                startMore()
            }
        }
    }

    /// The page's file if it needs no download.
    func existing(_ page: Page) -> URL? {
        guard let url = page.url else { return nil }
        if let file = Self.localFile(url) { return file }
        let file = cacheFile(url)
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
        return file
    }

    /// Loads `pages` ahead, in order. Pages asked for earlier that didn't start yet are dropped.
    func prefetch(_ pages: [Page]) {
        let wanted = Set(pages.compactMap(\.url))
        let missing = pages.filter { $0.url != nil && existing($0) == nil }
        lock.withLock {
            for url in order where !wanted.contains(url) {
                guard let load = loads[url], load.task == nil, !load.urgent else { continue }
                forget(url)
            }
            for page in missing { _ = enqueue(page, urgent: false) }
            startMore()
        }
    }

    /// Forgets the cached file, so the next `get` loads the page again.
    func evict(_ page: Page) {
        guard let url = page.url, Self.localFile(url) == nil else { return }
        try? FileManager.default.removeItem(at: cacheFile(url))
    }

    // All below, down to `run`: with the lock held.

    private func enqueue(_ page: Page, urgent: Bool) -> Load {
        let url = page.url ?? ""
        let load = loads[url] ?? Load(page: page, urgent: urgent)
        if loads[url] == nil {
            loads[url] = load
            order.append(url)
        }
        load.urgent = load.urgent || urgent
        return load
    }

    private func forget(_ url: String) {
        loads[url] = nil
        order.removeAll { $0 == url }
    }

    /// Pages on screen may use two slots more than loading ahead.
    private func startMore() {
        while true {
            let queue = order.compactMap { loads[$0] }
            let active = queue.count { $0.task != nil }
            let next = queue.first { $0.task == nil && $0.urgent && active < Self.parallel + Self.urgentExtra }
                ?? queue.first { $0.task == nil && active < Self.parallel }
            guard let next else { return }
            let page = next.page
            next.task = Task.detached(priority: next.urgent ? .userInitiated : .utility) { [weak self] in
                await self?.run(page)
            }
        }
    }

    private func run(_ page: Page) async {
        let url = page.url ?? ""
        let target = cacheFile(url)
        let part = target.appendingPathExtension("part")
        let outcome: Result<URL, any Error>
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            defer { try? FileManager.default.removeItem(at: part) }
            try await fetcher.fetch(url: url, headers: page.headers, into: part)
            guard ImageKind(file: part) != nil else { throw PageError(message: "Not an image") }
            try? FileManager.default.removeItem(at: target)
            try FileManager.default.moveItem(at: part, to: target)
            outcome = .success(target)
        } catch {
            outcome = .failure(error)
        }
        let waiting = lock.withLock {
            let waiting = loads[url]?.waiting ?? []
            forget(url)
            if case .success(let file) = outcome { trim(added: file) }
            startMore()
            return waiting
        }
        for continuation in waiting { continuation.resume(with: outcome) }
    }

    /// Drops the pages used longest ago once the cache is over its budget.
    private func trim(added: URL) {
        func size(_ file: URL) -> Int { (try? FileManager.default.attributesOfItem(atPath: file.path)[.size] as? Int) ?? 0 }
        func all() -> [URL] {
            ((try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []).filter { $0.pathExtension != "part" }
        }
        cacheSize = cacheSize < 0 ? all().reduce(0) { $0 + size($1) } : cacheSize + size(added)
        guard cacheSize > budget else { return }
        func used(_ file: URL) -> Date {
            (try? FileManager.default.attributesOfItem(atPath: file.path)[.modificationDate] as? Date) ?? .distantPast
        }
        let files = all().filter { $0.lastPathComponent != added.lastPathComponent }.map { ($0, used($0), size($0)) }.sorted { $0.1 < $1.1 }
        cacheSize = files.reduce(size(added)) { $0 + $1.2 }
        for (file, _, bytes) in files {
            // Below the budget by a margin, so this doesn't run for every page.
            if cacheSize <= budget * 3 / 4 { break }
            if (try? FileManager.default.removeItem(at: file)) != nil { cacheSize -= bytes }
        }
    }

    private func cacheFile(_ url: String) -> URL { directory.appendingPathComponent(Self.name(for: url)) }

    /// Two different 64-bit FNV-1a hashes of the address: a short file name without clashes.
    static func name(for url: String) -> String {
        func hash(_ seed: UInt64) -> String {
            let value = url.utf8.reduce(seed) { ($0 ^ UInt64($1)) &* 0x100_0000_01b3 }
            let hex = String(value, radix: 16)
            return String(repeating: "0", count: 16 - hex.count) + hex
        }
        return hash(0xcbf2_9ce4_8422_2325) + hash(0x8422_2325_cbf2_9ce4)
    }

    /// Downloaded chapters come as file:// URLs.
    static func localFile(_ url: String) -> URL? {
        guard url.hasPrefix("file:") else { return nil }
        return URL(string: url) ?? URL(fileURLWithPath: String(url.dropFirst("file://".count)))
    }
}

/// An image's type by its first bytes (hosts sometimes answer with a web page and call it a success).
enum ImageKind: String, Sendable {
    case jpeg, png, gif, webp, bmp, avif, heif

    init?(file: URL) {
        guard let handle = try? FileHandle(forReadingFrom: file) else { return nil }
        defer { try? handle.close() }
        guard let head = try? handle.read(upToCount: 12) else { return nil }
        self.init(head: head)
    }

    init?(head: Data) {
        let b = [UInt8](head.prefix(12))
        guard b.count == 12 else { return nil }
        func at(_ i: Int, _ text: String) -> Bool { Array(text.utf8) == Array(b[i..<min(i + text.utf8.count, 12)]) }
        if b[0] == 0xFF, b[1] == 0xD8 { self = .jpeg }
        else if b[0] == 0x89, at(1, "PNG") { self = .png }
        else if at(0, "GIF") { self = .gif }
        else if at(0, "RIFF"), at(8, "WEBP") { self = .webp }
        else if at(0, "BM") { self = .bmp }
        else if at(4, "ftypavi") { self = .avif }
        else if at(4, "ftyp") { self = .heif }
        else { return nil }
    }

    var fileExtension: String { self == .jpeg ? "jpg" : self == .heif ? "heic" : rawValue }
}

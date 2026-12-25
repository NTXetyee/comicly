import Foundation
import Testing
@testable import Comicly

let demoSource = "comicly.demo"

/// Waits until something asynchronous happened.
@MainActor
func waitUntil(_ what: Comment, timeout: TimeInterval = 10, _ condition: () async -> Bool, sourceLocation: SourceLocation = #_sourceLocation) async {
    let end = Date().addingTimeInterval(timeout)
    while Date() < end {
        if await condition() { return }
        try? await Task.sleep(for: .milliseconds(5))
    }
    Issue.record("Never happened: \(what)", sourceLocation: sourceLocation)
}

func temporaryFolder() -> URL {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent("comicly-test-\(UUID().uuidString)")
    try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    return folder
}

/// Pages that need no network: a file with an image's first bytes and the size in it. The size comes from
/// the page's number in its address (its last number, counted from 1).
final class FakePages: PageFetcher, @unchecked Sendable {
    private let lock = NSLock()
    private var log: [String] = []
    private let size: @Sendable (Int) -> CGSize?
    private let delay: Duration

    init(delay: Duration = .zero, size: @escaping @Sendable (Int) -> CGSize? = { _ in CGSize(width: 800, height: 1200) }) {
        self.size = size
        self.delay = delay
    }

    var fetched: [String] { lock.withLock { log } }

    func fetch(url: String, headers: [String: String], into file: URL) async throws {
        lock.withLock { log.append(url) }
        if delay > .zero { try await Task.sleep(for: delay) }
        let number = url.split { !$0.isNumber }.last.flatMap { Int($0) } ?? 1
        guard let size = size(number - 1) else { throw PageError(message: "Refused") }
        try Self.image(size).write(to: file)
    }

    static func image(_ size: CGSize) -> Data {
        Data([0x89]) + Data("PNG........|\(Int(size.width))|\(Int(size.height))".utf8)
    }

    @Sendable static func sizeOf(_ file: URL) -> CGSize? {
        guard let data = try? Data(contentsOf: file) else { return nil }
        let parts = String(decoding: data, as: UTF8.self).split(separator: "|")
        // The demo source's real images don't matter here.
        guard parts.count == 3, let width = Int(parts[1]), let height = Int(parts[2]) else { return CGSize(width: 800, height: 1200) }
        return CGSize(width: width, height: height)
    }
}

func testFiles(_ fetcher: any PageFetcher = FakePages(), budget: Int = 1 << 30) -> PageFiles {
    PageFiles(directory: temporaryFolder(), fetcher: fetcher, budget: budget)
}

/// The first title of the demo source, with its chapters (newest first, as the source lists them).
struct DemoTitle {
    let client: CoreClient
    let key: String
    let chapters: [Chapter]

    static func open(_ client: CoreClient, index: Int = 0) async throws -> DemoTitle {
        let source = try #require(try await client.installedSources().first)
        let page = try await client.browse(sourceID: source.id, listingID: try await client.listings(sourceID: source.id).first?.id, query: nil, filters: [], page: 1)
        let title = try await client.title(sourceID: source.id, key: page.items[index].key)
        return DemoTitle(client: client, key: title.details.key, chapters: title.chapters)
    }

    func progress(_ chapter: Chapter) async -> ChapterProgress? {
        let key = key
        return try? await client.run { try $0.chapterProgress(sourceId: demoSource, mangaKey: key) }.first { $0.chapterKey == chapter.key }
    }
}

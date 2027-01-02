import Foundation
import Observation

/// The source id of titles made of the reader's own files.
let ownFilesID = ownFilesSource()

/// "Your files": CBZ, ZIP, EPUB and PDF in the library. The core groups and reads them by their path, and the system
/// only lends an app what the user picks, so Comicly keeps a copy of its own. The copy goes when its title leaves the
/// library; the user's file is never touched.
@MainActor
@Observable
final class OwnFiles {
    var isAdding: Bool { adding > 0 }
    private var adding = 0
    /// Files that weren't added, and why; shown until it is closed.
    var problems: [FileProblem] = []
    var errorMessage: String?
    /// What came of the last files: the title they made, or nil for the whole library.
    @ObservationIgnored var onAdded: (_ onlyTitle: String?) -> Void = { _ in }

    /// What the files that arrived together made, until the last of them is in.
    @ObservationIgnored private var made: [String?] = []

    @ObservationIgnored private let copies: OwnFileCopies
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var sweeper = Reloader { [weak self] in await self?.sweep() }

    /// `directory` has to be inside the core's data folder: the core then finds the copies again after an update of
    /// the app gave that folder a new path.
    init(client: CoreClient, directory: URL) {
        copies = OwnFileCopies(client: client, directory: directory)
        follower = Follower(client) { [weak self] event in if event == .libraryChanged { self?.sweeper.request() } }
        sweeper.request()
    }

    /// Another app hands over several files one by one, so more can arrive while the first is being added.
    func add(_ files: [URL], folderIDs: [Int64] = []) async {
        guard !files.isEmpty else { return }
        adding += 1
        do {
            let result = try await copies.add(files, folderIDs: folderIDs)
            problems += result.problems
            if result.onlyTitle != nil || result.added > 0 || result.known > 0 { made.append(result.onlyTitle) }
        } catch {
            errorMessage = error.localizedDescription
        }
        adding -= 1
        guard adding == 0, let first = made.first else { return }
        let isOneTitle = made.allSatisfy { $0 == first }
        made = []
        onAdded(isOneTitle ? first : nil)
    }

    /// Deletes copies that no title in the library has.
    func sweep() async { await copies.sweep() }
}

/// The copies, one job at a time: a sweep never sees half of an add.
actor OwnFileCopies {
    private static let kinds: Set<String> = ["cbz", "zip", "epub", "pdf"]
    private let client: CoreClient
    private let directory: URL
    private let files = FileManager.default

    init(client: CoreClient, directory: URL) {
        self.client = client
        self.directory = directory
    }

    func add(_ picked: [URL], folderIDs: [Int64]) throws -> AddFilesResult {
        // What couldn't be read isn't kept.
        defer { sweep() }
        var kept: [String] = [], unopened: [FileProblem] = []
        for url in picked {
            do {
                kept.append(try keep(url).path)
            } catch let error as CocoaError where error.code == .fileWriteOutOfSpace {
                throw error
            } catch {
                unopened.append(FileProblem(name: url.lastPathComponent, reason: String(localized: "The file couldn’t be opened.")))
            }
        }
        var result = try client.now { try $0.addFiles(paths: kept, folderIds: folderIDs) }
        result.problems += unopened
        return result
    }

    /// Our copy of a file: the one that is there when it was added before.
    private func keep(_ url: URL) throws -> URL {
        let name = Self.safe(url.lastPathComponent)
        // The core turns down other kinds by their name, without a copy.
        guard Self.kinds.contains(url.pathExtension.lowercased()) else { return directory.appendingPathComponent(name) }
        let isScoped = url.startAccessingSecurityScopedResource()
        defer { if isScoped { url.stopAccessingSecurityScopedResource() } }
        return try coordinatedRead(url) { source in
            let size = self.size(source)
            var place = directory.appendingPathComponent(name), other = 2
            // Two files of one name (chapter 1 of two series) each get a place; the core reads the name.
            while files.fileExists(atPath: place.path), size == nil || self.size(place) != size {
                place = directory.appendingPathComponent(String(other), isDirectory: true).appendingPathComponent(name)
                other += 1
            }
            if files.fileExists(atPath: place.path) { return place }
            try files.createDirectory(at: place.deletingLastPathComponent(), withIntermediateDirectories: true)
            let part = place.appendingPathExtension("part")
            try? files.removeItem(at: part)
            defer { try? files.removeItem(at: part) }
            try files.copyItem(at: source, to: part)
            try files.moveItem(at: part, to: place)
            return place
        }
    }

    private func size(_ file: URL) -> Int? { (try? files.attributesOfItem(atPath: file.path)[.size] as? NSNumber)?.intValue }

    static func safe(_ name: String) -> String {
        let plain = String(name.map { $0 == "/" || $0 == "\\" || $0 == "\0" ? "_" : $0 }.drop { $0 == "." }.suffix(120))
        return plain.trimmingCharacters(in: .whitespaces).isEmpty ? "file" : plain
    }

    func sweep() {
        // By the part below our folder: how the system writes the path to it can differ.
        let marker = "/\(directory.lastPathComponent)/"
        guard let kept = try? client.now({ core in
            try core.library(folderId: nil).filter { $0.sourceId == ownFilesID }
                .flatMap { try core.storedChapters(sourceId: ownFilesID, mangaKey: $0.key) }
                .compactMap { chapter in chapter.key.range(of: marker, options: .backwards).map { String(chapter.key[$0.upperBound...]) } }
        }), let names = files.enumerator(atPath: directory.path)?.allObjects as? [String] else { return }
        let wanted = Set(kept)
        // The longest first: what is in a folder before the folder.
        for name in names.sorted(by: { $0.count > $1.count }) where !wanted.contains(name) {
            let item = directory.appendingPathComponent(name)
            var isFolder: ObjCBool = false
            guard files.fileExists(atPath: item.path, isDirectory: &isFolder) else { continue }
            if isFolder.boolValue, (try? files.contentsOfDirectory(atPath: item.path))?.isEmpty != true { continue }
            try? files.removeItem(at: item)
        }
    }
}

/// Addresses the core gives pages and covers of own files.
enum OwnPage {
    static func has(_ url: String) -> Bool { url.hasPrefix("comicly-file:") || isPDF(url) }
    static func isPDF(_ url: String) -> Bool { url.hasPrefix("comicly-pdf:") }

    /// The file and the page (from 0) of a PDF's address.
    static func pdf(_ url: String) -> (path: String, page: Int)? {
        guard isPDF(url), let parts = URLComponents(string: url), let page = parts.queryItems?.first(where: { $0.name == "page" })?.value.flatMap({ Int($0) }) else { return nil }
        return (parts.path, page)
    }
}

/// Pages of own files come from the files, everything else from where it came before.
struct OwnPageFetcher: PageFetcher {
    let next: any PageFetcher
    /// Draws a PDF's page as a picture.
    let drawPDF: @Sendable (_ path: String, _ page: Int) -> Data?

    func fetch(url: String, headers: [String: String], into file: URL) async throws {
        guard OwnPage.has(url) else { return try await next.fetch(url: url, headers: headers, into: file) }
        if let pdf = OwnPage.pdf(url) {
            guard let picture = drawPDF(pdf.path, pdf.page) else { throw PageError(message: "The PDF can’t be drawn") }
            try picture.write(to: file)
        } else {
            try ownPage(url: url).write(to: file)
        }
    }
}

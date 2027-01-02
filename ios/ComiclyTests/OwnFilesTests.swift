import Foundation
import Testing
@testable import Comicly

/// A ZIP without compression, enough for a comic.
func zip(_ entries: [(name: String, data: Data)]) -> Data {
    func crc(_ data: Data) -> UInt32 {
        ~data.reduce(~0) { crc, byte in (0..<8).reduce(crc ^ UInt32(byte)) { crc, _ in crc & 1 == 1 ? crc >> 1 ^ 0xEDB8_8320 : crc >> 1 } }
    }
    func bytes(_ values: [(UInt32, Int)]) -> Data { Data(values.flatMap { value, count in (0..<count).map { UInt8(truncatingIfNeeded: value >> (8 * $0)) } }) }
    var file = Data(), directory = Data()
    for (name, data) in entries {
        let (name, size, at) = (Data(name.utf8), UInt32(data.count), UInt32(file.count))
        let common = bytes([(0, 2), (0, 2), (0, 2), (0x21, 2), (crc(data), 4), (size, 4), (size, 4), (UInt32(name.count), 2), (0, 2)])
        file += bytes([(0x0403_4B50, 4), (20, 2)]) + common + name + data
        directory += bytes([(0x0201_4B50, 4), (20, 2), (20, 2)]) + common + bytes([(0, 2), (0, 2), (0, 2), (0, 4), (at, 4)]) + name
    }
    let count = UInt32(entries.count)
    return file + directory + bytes([(0x0605_4B50, 4), (0, 2), (0, 2), (count, 2), (count, 2), (UInt32(directory.count), 4), (UInt32(file.count), 4), (0, 2)])
}

func comic(_ name: String, in folder: URL, pages: Int = 3) throws -> URL {
    let file = folder.appendingPathComponent(name)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    try zip((1...pages).map { ("\($0).png", FakePages.image(CGSize(width: 100 + $0, height: 150))) }).write(to: file)
    return file
}

@MainActor
struct OwnFilesTests {
    let client: CoreClient
    let folder = temporaryFolder()
    let picked = temporaryFolder()

    init() throws { client = try CoreClient.inMemory() }

    func copies() -> [String] { ((FileManager.default.enumerator(atPath: folder.path)?.allObjects as? [String]) ?? []).sorted() }

    @Test func filesBecomeATitleAndGoWithIt() async throws {
        let files = OwnFiles(client: client, directory: folder)
        var shown: [String?] = []
        files.onAdded = { shown.append($0) }
        let one = try comic("Tide v01.cbz", in: picked), two = try comic("Tide v02.cbz", in: picked)
        await files.add([one, two])
        #expect(files.problems.isEmpty && files.errorMessage == nil && !files.isAdding)
        let title = try #require(try await client.library(folderID: nil).first)
        #expect(shown == [title.key] && title.isOwnFile && !title.hasSource && copies() == ["Tide v01.cbz", "Tide v02.cbz"])

        // Its page: nothing to download or to export, and it reads from the copy.
        let page = TitleModel(ref: title.ref, client: client)
        await page.load()
        #expect(page.rows.count == 2 && page.sourceName == "Your files" && !page.sourceMissing && page.loadError == nil)
        #expect(page.allToDownload == 0 && page.exportable.isEmpty && !page.canDownload(page.rows) && page.opens(page.rows[0]))
        try FileManager.default.removeItem(at: one)
        let chapter = page.rows[1].chapter
        let pages = try await client.run { try $0.pages(sourceId: ownFilesID, mangaKey: title.key, chapter: chapter) }
        #expect(pages.count == 3 && OwnPage.has(pages[0].url ?? ""))
        let loaded = try await testFiles(OwnPageFetcher(next: FakePages()) { _, _ in nil }).get(pages[1])
        #expect(FakePages.sizeOf(loaded) == CGSize(width: 102, height: 150))

        // The same file again is no new one.
        await files.add([two])
        #expect(copies().count == 2 && shown.count == 2)

        await page.remove()
        await files.sweep()
        #expect(copies().isEmpty && FileManager.default.fileExists(atPath: two.path), "the user's own file stays")
    }

    @Test func twoFilesOfOneNameEachKeepAPlace() async throws {
        let files = OwnFiles(client: client, directory: folder)
        await files.add([try comic("Chapter 1.cbz", in: picked.appendingPathComponent("a")), try comic("Chapter 1.cbz", in: picked.appendingPathComponent("b"), pages: 5)])
        #expect(copies() == ["2", "2/Chapter 1.cbz", "Chapter 1.cbz"])
    }

    @Test func filesThatArriveOneByOneAllGoIn() async throws {
        let files = OwnFiles(client: client, directory: folder)
        var shown: [String?] = []
        files.onAdded = { shown.append($0) }
        let tide = try comic("Tide v01.cbz", in: picked), lamp = try comic("Lamp v01.cbz", in: picked), broken = picked.appendingPathComponent("Broken.cbz")
        try Data("no zip".utf8).write(to: broken)
        async let first: Void = files.add([tide])
        async let second: Void = files.add([broken])
        async let third: Void = files.add([lamp])
        _ = await (first, second, third)
        #expect(try await client.libraryCount() == 2 && files.problems.map(\.name) == ["Broken.cbz"] && !files.isAdding)
        #expect(shown.count == 1 && shown[0] == nil, "the library, once: they made two titles")
    }

    @Test func whatCantBeReadSaysWhyAndIsntKept() async throws {
        let files = OwnFiles(client: client, directory: folder)
        let broken = picked.appendingPathComponent("Broken.cbz"), text = picked.appendingPathComponent("notes.txt")
        try Data("no zip".utf8).write(to: broken)
        try Data("text".utf8).write(to: text)
        await files.add([broken, text, picked.appendingPathComponent("gone.pdf")])
        #expect(Set(files.problems.map(\.name)) == ["Broken.cbz", "notes.txt", "gone.pdf"] && files.problems.allSatisfy { !$0.reason.isEmpty })
        #expect(copies().isEmpty)
        #expect(try await client.libraryCount() == 0)
    }

    @Test func addressesOfPDFPages() {
        #expect(OwnPage.pdf("comicly-pdf:///var/My%20comics/%C3%BC.pdf?page=4")?.path == "/var/My comics/ü.pdf")
        #expect(OwnPage.pdf("comicly-pdf:///a.pdf?page=4")?.page == 4 && OwnPage.pdf("comicly-file:///a.cbz?page=1") == nil)
        #expect(OwnFileCopies.safe("../a/b.cbz") == "_a_b.cbz" && OwnFileCopies.safe("...") == "file")
    }

    @Test func aTitleFromAnotherAppOpensItsPageInsteadOfTheReader() {
        let navigator = Navigator()
        navigator.read(ReaderRequest(sourceID: "mihon:1", mangaKey: "a", title: "A"))
        #expect(navigator.reader == nil && navigator.paths[.library]?.count == 1)
        navigator.read(ReaderRequest(sourceID: demoSource, mangaKey: "a"))
        #expect(navigator.reader != nil)
        navigator.showInLibrary(nil)
        #expect(navigator.reader == nil && navigator.paths[.library] == [])
    }
}

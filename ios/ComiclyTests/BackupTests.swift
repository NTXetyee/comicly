import Foundation
import Testing
@testable import Comicly

@MainActor
struct BackupTests {
    let client: CoreClient

    init() throws { client = try CoreClient.inMemory() }

    func defaults() -> SharedDefaults { SharedDefaults(value: UserDefaults(suiteName: "backup-tests-\(UUID().uuidString)")!) }

    /// A backup of a library with one title, as a file.
    func backup() async throws -> URL {
        let other = try CoreClient.inMemory()
        let title = try await DemoTitle.open(other)
        try await other.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        try await other.setPreferences(Preferences(theme: .dark, trueBlack: true, gridColumnsPortrait: 4))
        let model = BackupsModel(client: other, automatic: AutomaticBackups(client: other, own: temporaryFolder(), defaults: defaults()))
        await model.save()
        return try #require(model.written)
    }

    @Test func aBackupComesBackOnAnEmptyDevice() async throws {
        let file = try await backup()
        #expect(file.pathExtension == "comicly")
        let importer = BackupImport(client: client)
        await importer.open(file)
        guard case .preview(let summary) = importer.stage else { return #expect(Bool(false), "\(importer.stage) \(importer.errorMessage ?? "")") }
        #expect(summary.titles == 1 && summary.newTitles == 1 && importer.useSettings, "a new device takes the settings too")
        #expect(summary.lines(installedSources: 0).first == "1 title.")
        #expect(try await client.libraryCount() == 0, "looking changes nothing")
        await importer.start()
        guard case .done(let result) = importer.stage else { return #expect(Bool(false), "\(importer.errorMessage ?? "")") }
        #expect(result.lines.first == "1 new title in your library." && result.title == "Imported")
        #expect(try await client.libraryCount() == 1)
        importer.clear()
        #expect(importer.stage == .none)
        // The same file again: nothing is new, and the library keeps its settings.
        await importer.open(file)
        guard case .preview(let again) = importer.stage else { return #expect(Bool(false)) }
        #expect(again.newTitles == 0 && !importer.useSettings)
        #expect(again.lines(installedSources: 0).first == "1 title. All of them are in your library already: only their reading is added.")
    }

    @Test func aFileThatIsNoBackupSaysSo() async throws {
        let file = temporaryFolder().appendingPathComponent("notes.txt")
        try Data("hello".utf8).write(to: file)
        let importer = BackupImport(client: client)
        await importer.open(file)
        #expect(importer.stage == .none && importer.errorMessage?.isEmpty == false)
        await importer.open(file.appendingPathExtension("gone"))
        #expect(importer.errorMessage == "The file couldn’t be opened.")
    }

    @Test func automaticBackupsGoToTheirOwnFolderAndToAPickedOne() async throws {
        let title = try await DemoTitle.open(client)
        try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        let (own, picked) = (temporaryFolder(), temporaryFolder())
        func files(_ folder: URL) -> [String] { ((try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []).sorted() }
        let automatic = AutomaticBackups(client: client, own: own, defaults: defaults())
        await automatic.run()
        #expect(files(own).count == 1)
        await automatic.run()
        #expect(files(own).count == 1, "once a day")

        // A picked folder gets one at once, and today's that was there already stays.
        try FileManager.default.copyItem(at: own.appendingPathComponent(files(own)[0]), to: picked.appendingPathComponent(files(own)[0]))
        try await automatic.choose(picked)
        #expect(files(picked).count == 2 && automatic.folder.name == picked.lastPathComponent)
        #expect(await automatic.folderFailed == false)

        try FileManager.default.removeItem(at: picked)
        await automatic.run()
        #expect(await automatic.folderFailed)
        await automatic.useOwnFolder()
        #expect(await automatic.folderFailed == false && automatic.folder.name == nil)
    }

    @Test func thePageFollowsTheLibrary() async throws {
        let model = BackupsModel(client: client, automatic: AutomaticBackups(client: client, own: temporaryFolder(), defaults: defaults()))
        await model.load()
        #expect(model.settings?.automatic == true && model.unsourced.isEmpty && model.toSend.isEmpty && model.tracker == "AniList")
        await model.setAutomatic(false)
        #expect(model.settings?.automatic == false)
        await model.save()
        #expect(model.written != nil)
        model.finishSaving(nil)
        #expect(model.written == nil && model.savedTo == nil && model.saveError == nil, "cancelled")
    }

    @Test func textsCountRight() {
        #expect(sentText(sent: 1, left: 0, tracker: "AniList") == "1 title sent.")
        #expect(sentText(sent: 3, left: 2, tracker: "AniList").hasPrefix("3 titles sent. Comicly isn’t sure which titles on AniList"))
        #expect(isFromAnotherApp("mihon:12") && !isFromAnotherApp("en.source"))
    }
}

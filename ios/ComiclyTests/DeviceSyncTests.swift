import Foundation
import Testing
@testable import Comicly

/// Two devices, each with its own library, and a folder they share.
@MainActor
struct DeviceSyncTests {
    @MainActor
    final class Device {
        let client: CoreClient
        let sync: DeviceSync
        let rounds: SyncRounds
        let drive = StandInDrive()

        init(_ name: String) throws {
            client = try CoreClient.open(dataDirectory: temporaryFolder(), demoSources: true)
            let defaults = SharedDefaults(value: UserDefaults(suiteName: "devsync-\(UUID().uuidString)")!)
            rounds = SyncRounds(client: client, mirror: temporaryFolder().appendingPathComponent("device-sync"), defaults: defaults, defaultName: name)
            sync = DeviceSync(client: client, rounds: rounds, drive: drive, afterChange: .milliseconds(50))
        }

        func titles() async -> [String] { ((try? await client.library(folderID: nil)) ?? []).map(\.key).sorted() }
    }

    /// Google answers what the test says; the core's side of it has its own tests.
    @MainActor
    final class StandInDrive: GoogleDrive {
        var answer: Result<Bool, any Error> = .success(true)
        var forgotten = 0
        let isAvailable = true
        func signIn(deviceName: String) async throws -> Bool { try answer.get() }
        func forget() async { forgotten += 1 }
    }

    let shared = temporaryFolder()

    func sharedFiles() -> [String] { ((try? FileManager.default.contentsOfDirectory(atPath: shared.appendingPathComponent("Comicly Sync").path)) ?? []).filter { $0.hasSuffix(".comiclysync") } }

    @Test func titlesAndRemovalsReachTheOtherDevice() async throws {
        let (pad, phone) = (try Device("iPad"), try Device("iPhone"))
        for device in [pad, phone] { if try await device.client.installedSources().isEmpty { try await device.client.installSource(id: demoSource) } }
        let (one, two) = (try await DemoTitle.open(pad.client), try await DemoTitle.open(phone.client, index: 1))
        try await pad.client.addToLibrary(sourceID: demoSource, key: one.key, folderIDs: [])
        try await phone.client.addToLibrary(sourceID: demoSource, key: two.key, folderIDs: [])

        await pad.sync.turnOn(shared)
        #expect(pad.sync.isOn && pad.sync.errorMessage == nil && pad.sync.lastAt != nil && pad.sync.others.isEmpty && sharedFiles().count == 1)
        await phone.sync.turnOn(shared)
        #expect(phone.sync.result?.text == "1 title came in" && phone.sync.others.map(\.name) == ["iPad"])
        await pad.sync.sync()
        #expect(await pad.titles() == phone.titles())
        #expect(await pad.titles().count == 2 && sharedFiles().count == 2)

        // A change goes out by itself, a little later.
        let entry = try #require(try await phone.client.library(folderID: nil).first { $0.key == one.key })
        try await phone.client.removeFromLibrary(titleID: entry.id)
        await waitUntil("the phone synced") { phone.sync.isSyncing || phone.sync.result?.text == "" }
        await waitUntil("the round ended") { !phone.sync.isSyncing }
        await pad.sync.sync()
        #expect(pad.sync.result?.text == "1 title removed")
        #expect(await pad.titles() == [two.key])

        // A device that stops takes its file along and keeps its library.
        await phone.sync.rename("  Pocket ")
        #expect(phone.sync.deviceName == "Pocket")
        await pad.sync.sync()
        #expect(pad.sync.others.map(\.name) == ["Pocket"])
        await phone.sync.turnOff()
        #expect(!phone.sync.isOn && sharedFiles().count == 1)
        #expect(await phone.titles() == [two.key])
    }

    @Test func aFolderThatIsGoneSaysSoAndNothingIsLost() async throws {
        let pad = try Device("iPad")
        await pad.sync.turnOn(shared)
        try FileManager.default.removeItem(at: shared)
        await pad.sync.sync()
        #expect(pad.sync.folderIsGone && pad.sync.errorMessage?.isEmpty == false && pad.sync.isOn)
        try FileManager.default.createDirectory(at: shared, withIntermediateDirectories: true)
        await pad.sync.sync()
        #expect(!pad.sync.folderIsGone && pad.sync.errorMessage == nil && sharedFiles().count == 1, "back with the folder")
    }

    @Test func onlyAGoogleSignInThatWorkedEndsTheFolder() async throws {
        let pad = try Device("iPad")
        await pad.sync.turnOn(shared)
        // Closed the window.
        pad.drive.answer = .success(false)
        await pad.sync.signIn()
        #expect(pad.sync.folder != nil && pad.sync.account == nil && pad.sync.errorMessage == nil && sharedFiles().count == 1)
        pad.drive.answer = .failure(URLError(.timedOut))
        await pad.sync.signIn()
        #expect(pad.sync.folder != nil && pad.sync.errorMessage?.isEmpty == false && sharedFiles().count == 1)
        pad.drive.answer = .success(true)
        await pad.sync.signIn()
        #expect(pad.sync.isOn && pad.sync.folder == nil && pad.sync.account != nil && sharedFiles().isEmpty)
        #expect(pad.drive.forgotten == 0)
        await pad.sync.turnOff()
        #expect(!pad.sync.isOn && pad.drive.forgotten == 1)
    }

    @Test func nothingRunsWhileItIsOff() async throws {
        let pad = try Device("iPad")
        await pad.sync.load()
        await pad.sync.sync()
        #expect(!pad.sync.isOn && pad.sync.deviceName == "iPad" && pad.sync.result == nil && pad.sync.errorMessage == nil)
    }
}

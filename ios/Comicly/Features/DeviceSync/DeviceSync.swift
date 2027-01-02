import Foundation
import Observation

/// Settings › Sync between devices: what it shows, and when a round runs.
@MainActor
@Observable
final class DeviceSync {
    private(set) var isLoaded = false
    /// Name of the picked folder; nil without one.
    private(set) var folder: String?
    /// The Google account it goes through instead of a folder.
    private(set) var account: String?
    /// Google doesn't take the sign-in any more.
    private(set) var signInNeeded = false
    private(set) var deviceName = ""
    private(set) var isSyncing = false
    /// The last round that worked.
    private(set) var lastAt: Date?
    /// What the last round since the app started brought.
    private(set) var result: DeviceSyncResult?
    private(set) var errorMessage: String?
    /// The folder needs the user; every other problem passes by itself.
    private(set) var folderIsGone = false
    private(set) var others: [SyncedDevice] = []

    @ObservationIgnored private let rounds: SyncRounds
    @ObservationIgnored private let drive: any GoogleDrive
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private var waiting: Task<Void, Never>?
    @ObservationIgnored private var regular: Task<Void, Never>?
    @ObservationIgnored private let afterChange: Duration

    init(client: CoreClient, rounds: SyncRounds, drive: any GoogleDrive, afterChange: Duration = .seconds(20)) {
        self.rounds = rounds
        self.drive = drive
        self.afterChange = afterChange
        follower = Follower(client) { [weak self] event in
            switch event {
            case .libraryChanged, .historyChanged, .foldersChanged, .sourcesChanged: self?.changed()
            default: break
            }
        }
    }

    var isOn: Bool { folder != nil || account != nil }
    var offersGoogle: Bool { drive.isAvailable }

    func load() async {
        folder = rounds.folder.isPicked ? rounds.folder.name ?? "" : nil
        if !rounds.isThroughGoogle { (account, signInNeeded) = (nil, false) }
        if let state = try? await rounds.state() {
            deviceName = state.deviceName
            lastAt = state.lastAt.map { Date(timeIntervalSince1970: TimeInterval($0)) }
            others = state.others
            if rounds.isThroughGoogle { (account, signInNeeded) = (state.googleAccount ?? "Google", state.needsSignIn) }
        }
        isLoaded = true
    }

    func turnOn(_ url: URL) async {
        (result, errorMessage, folderIsGone) = (nil, nil, false)
        do {
            try await rounds.turnOn(url)
            await load()
            await sync()
        } catch {
            errorMessage = error.localizedDescription
            await load()
        }
    }

    /// Signs in to Google, also again. Closing the window changes nothing.
    func signIn() async {
        errorMessage = nil
        do {
            guard try await drive.signIn(deviceName: deviceName) else { return }
            await rounds.signedIn()
            (result, folderIsGone) = (nil, false)
            await load()
            await sync()
        } catch let error as CoreFailure {
            errorMessage = error.localizedDescription
        } catch {
            errorMessage = String(localized: "Google’s sign-in didn’t work. Try again later.")
        }
    }

    func turnOff() async {
        waiting?.cancel()
        (result, errorMessage, folderIsGone) = (nil, nil, false)
        let wasGoogle = rounds.isThroughGoogle
        do {
            try await rounds.turnOff()
            if wasGoogle { await drive.forget() }
        } catch { errorMessage = error.localizedDescription }
        await load()
    }

    func rename(_ name: String) async {
        do { try await rounds.rename(name) } catch { errorMessage = error.localizedDescription }
        await load()
        await sync()
    }

    /// One round. Does nothing while syncing is off, or while one runs.
    func sync() async {
        guard rounds.isOn, !isSyncing else { return }
        isSyncing = true
        do {
            result = try await rounds.run()
            (errorMessage, folderIsGone) = (nil, false)
        } catch let error as CoreFailure {
            (result, errorMessage, folderIsGone) = (nil, error.localizedDescription, false)
        } catch {
            result = nil
            folderIsGone = [CocoaError.fileNoSuchFile, .fileReadNoSuchFile, .fileReadNoPermission, .fileWriteNoPermission].contains { ($0 as CocoaError.Code) == (error as? CocoaError)?.code }
            errorMessage = folderIsGone ? String(localized: "Comicly can’t open the sync folder any more. Pick it again.") : String(localized: "The sync folder can’t be reached right now.")
        }
        isSyncing = false
        await load()
    }

    // MARK: When

    /// The app is in front: a round now, and every ten minutes while it stays there.
    func opened() {
        regular?.cancel()
        guard rounds.isOn else { return }
        regular = Task { [weak self] in
            while !Task.isCancelled {
                await self?.sync()
                try? await Task.sleep(for: .seconds(600))
            }
        }
    }

    /// The app is left: what was read goes out.
    func left() async {
        regular?.cancel()
        waiting?.cancel()
        await sync()
    }

    /// A little after the last change, so a few pages in a row make one round.
    private func changed() {
        guard rounds.isOn, !isSyncing else { return }
        waiting?.cancel()
        waiting = Task { [weak self, afterChange] in
            try? await Task.sleep(for: afterChange)
            if !Task.isCancelled { await self?.sync() }
        }
    }
}

extension DeviceSyncResult {
    /// "3 titles came in, 1 title removed": what the round changed here. Empty when nothing did.
    var text: String {
        func titles(_ n: UInt32) -> String { plural(n, String(localized: "1 title"), String(localized: "\(n.formatted()) titles")) }
        return [
            titlesAdded > 0 ? String(localized: "\(titles(titlesAdded)) came in") : nil,
            titlesMoved > 0 ? String(localized: "\(titles(titlesMoved)) changed to the other device’s source") : nil,
            titlesRemoved > 0 ? String(localized: "\(titles(titlesRemoved)) removed") : nil,
            titlesRead > 0 ? String(localized: "reading updated in \(titles(titlesRead))") : nil,
            sourcesAdded.isEmpty ? nil : plural(sourcesAdded.count, String(localized: "1 source added"), String(localized: "\(sourcesAdded.count.formatted()) sources added")),
        ].compactMap { $0 }.joined(separator: ", ")
    }
}

/// "today, 21:41"
func whenText(_ date: Date) -> String {
    let time = date.formatted(date: .omitted, time: .shortened), calendar = Calendar.current
    if calendar.isDateInToday(date) { return String(localized: "today, \(time)") }
    if calendar.isDateInYesterday(date) { return String(localized: "yesterday, \(time)") }
    return "\(date.formatted(date: .long, time: .omitted)), \(time)"
}

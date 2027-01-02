import Foundation

/// Carries the files of "Sync between devices" (the core does the rest, device_sync.rs). The core starts anew when the
/// path of its folder changes, and the path of a folder picked in the system's dialog can. So the core gets a folder of
/// its own (`mirror`), and a round fetches the other devices' files into it before, and hands over this device's after.
actor SyncRounds {
    nonisolated let folder: PickedFolder
    private let client: CoreClient
    private let mirror: URL
    private let defaults: SharedDefaults
    private let defaultName: String
    private let files = FileManager.default

    private static let folderName = "Comicly Sync"
    private static let sources = "sources"
    private static let ending = "comiclysync"

    /// `mirror` has to be inside the core's data folder: the core then finds it after an update moved that.
    init(client: CoreClient, mirror: URL, defaults: SharedDefaults, defaultName: String) {
        self.client = client
        self.mirror = mirror
        self.defaults = defaults
        self.defaultName = defaultName
        folder = PickedFolder(key: "devsync.folder", defaults: defaults)
    }

    nonisolated var isOn: Bool { folder.isPicked || isThroughGoogle }
    /// Through Google Drive without a folder: the core carries the files itself.
    nonisolated var isThroughGoogle: Bool { defaults.value.bool(forKey: "devsync.google") }
    private var inMirror: URL { mirror.appendingPathComponent(Self.folderName, isDirectory: true) }

    /// The file this device writes, and which state of it is in the shared folder.
    private var own: String? {
        get { defaults.value.string(forKey: "devsync.own") }
        set { defaults.value.set(newValue, forKey: "devsync.own") }
    }
    private var pushed: String? {
        get { defaults.value.string(forKey: "devsync.pushed") }
        set { defaults.value.set(newValue, forKey: "devsync.pushed") }
    }

    func state() throws -> DeviceSyncState {
        var state = try client.now { try $0.deviceSyncState() }
        if state.deviceName.trimmingCharacters(in: .whitespaces).isEmpty { state.deviceName = defaultName }
        return state
    }

    /// Starts with a folder, or moves to another one. The library stays; both sides meet as if for the first time.
    func turnOn(_ url: URL) throws {
        let name = try state().deviceName
        try leave(name)
        do {
            try folder.keep(url)
            try files.createDirectory(at: mirror, withIntermediateDirectories: true)
            try client.now { try $0.setDeviceSync(folder: mirror.path, deviceName: name) }
        } catch {
            folder.forget()
            throw error
        }
    }

    /// The library stays as it is. This device's file leaves the folder, so the others stop listing it.
    func turnOff() throws { try leave(try state().deviceName) }

    private func leave(_ name: String) throws {
        leaveFolder()
        // Through Google, the core takes this device's file out of the Drive.
        try client.now { try $0.setDeviceSync(folder: nil, deviceName: name) }
        defaults.value.removeObject(forKey: "devsync.google")
    }

    private func leaveFolder() {
        if let own {
            _ = try? folder.use { root in
                try coordinatedWrite(root.appendingPathComponent(Self.folderName, isDirectory: true).appendingPathComponent(own)) { try FileManager.default.removeItem(at: $0) }
            }
        }
        folder.forget()
        (own, pushed) = (nil, nil)
        try? files.removeItem(at: mirror)
    }

    /// The core has signed in and syncs through the Drive now. Only then: a sign-in that fails doesn't end syncing through
    /// a folder.
    func signedIn() {
        leaveFolder()
        defaults.value.set(true, forKey: "devsync.google")
    }

    func rename(_ name: String) throws {
        let name = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
        if !name.isEmpty { try client.now { try $0.renameSyncDevice(deviceName: name) } }
    }

    /// One round; nil while syncing is off.
    func run() throws -> DeviceSyncResult? {
        if isThroughGoogle { return try client.now { try $0.syncDevices() } }
        return try runInFolder()
    }

    private func runInFolder() throws -> DeviceSyncResult? {
        try folder.use { root in
            let shared = root.appendingPathComponent(Self.folderName, isDirectory: true)
            try fetch(shared)
            let result = try client.now { try $0.syncDevices() }
            try hand(shared)
            return result
        }
    }

    /// Names in a shared folder. iCloud lists a file that isn't on the device yet as ".name.icloud".
    private func names(_ folder: URL, _ ending: String) throws -> Set<String> {
        guard files.fileExists(atPath: folder.path) else { return [] }
        let all = try coordinatedRead(folder) { try FileManager.default.contentsOfDirectory(atPath: $0.path) }
        return Set(all.map { $0.hasPrefix(".") && $0.hasSuffix(".icloud") ? String($0.dropFirst().dropLast(7)) : $0 }.filter { !$0.hasPrefix(".") && $0.hasSuffix(".\(ending)") })
    }

    /// The other devices' files, as they are in the shared folder now.
    private func fetch(_ shared: URL) throws {
        try files.createDirectory(at: inMirror, withIntermediateDirectories: true)
        let there = try names(shared, Self.ending).filter { $0 != own }
        for name in there { try bring(shared.appendingPathComponent(name), to: inMirror.appendingPathComponent(name)) }
        // A device that stopped syncing took its file along.
        for name in try names(inMirror, Self.ending) where name != own && !there.contains(name) { try? files.removeItem(at: inMirror.appendingPathComponent(name)) }
        let (theirs, ours) = (shared.appendingPathComponent(Self.sources, isDirectory: true), inMirror.appendingPathComponent(Self.sources, isDirectory: true))
        let packages = try names(theirs, "aix")
        if !packages.isEmpty { try files.createDirectory(at: ours, withIntermediateDirectories: true) }
        for name in packages { try bring(theirs.appendingPathComponent(name), to: ours.appendingPathComponent(name)) }
    }

    private func stamp(_ file: URL) -> String? {
        guard let facts = try? files.attributesOfItem(atPath: file.path), let size = facts[.size] as? NSNumber, let date = facts[.modificationDate] as? Date else { return nil }
        return "\(Int64(date.timeIntervalSince1970 * 1000)) \(size)"
    }

    /// The core tells by time and size whether a file is new: a copy keeps both.
    private func bring(_ file: URL, to copy: URL) throws {
        if let known = stamp(copy), known == stamp(file) { return }
        let part = copy.appendingPathExtension("part")
        try? files.removeItem(at: part)
        defer { try? files.removeItem(at: part) }
        try coordinatedRead(file) { source in
            try FileManager.default.copyItem(at: source, to: part)
            if let date = try? FileManager.default.attributesOfItem(atPath: source.path)[.modificationDate] { try? FileManager.default.setAttributes([.modificationDate: date], ofItemAtPath: part.path) }
        }
        try? files.removeItem(at: copy)
        try files.moveItem(at: part, to: copy)
    }

    /// This device's file, when it says something new or is missing there; and sources that are in no list.
    private func hand(_ shared: URL) throws {
        let there = try names(shared, Self.ending)
        let mine = try names(inMirror, Self.ending).filter { $0 == own || !there.contains($0) }
        guard let name = own.flatMap({ mine.contains($0) ? $0 : nil }) ?? mine.max(by: { stamp(inMirror.appendingPathComponent($0)) ?? "" < stamp(inMirror.appendingPathComponent($1)) ?? "" }) else { return }
        // Before the file that speaks of them.
        let ours = inMirror.appendingPathComponent(Self.sources, isDirectory: true), theirs = shared.appendingPathComponent(Self.sources, isDirectory: true)
        let known = try names(theirs, "aix")
        for package in try names(ours, "aix") where !known.contains(package) { try put(ours.appendingPathComponent(package), to: theirs.appendingPathComponent(package)) }
        let file = inMirror.appendingPathComponent(name), now = stamp(file)
        if there.contains(name), pushed == now { return }
        own = name
        try put(file, to: shared.appendingPathComponent(name))
        pushed = now
    }

    private func put(_ file: URL, to target: URL) throws {
        try files.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        let data = try Data(contentsOf: file)
        try coordinatedWrite(target) { try data.write(to: $0) }
    }
}

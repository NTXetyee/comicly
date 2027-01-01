import Foundation

/// Reads a file somebody else may be writing, or that is still in the cloud: then this waits until it is here.
func coordinatedRead<T>(_ url: URL, _ body: (URL) throws -> T) throws -> T {
    #if canImport(ObjectiveC)
    var failure: NSError?
    var result: Result<T, any Error>?
    NSFileCoordinator().coordinate(readingItemAt: url, error: &failure) { url in result = Result { try body(url) } }
    if let failure { throw failure }
    guard let result else { throw CocoaError(.fileReadUnknown) }
    return try result.get()
    #else
    return try body(url)
    #endif
}

/// A folder the user picked in the system's dialog, kept over restarts.
struct PickedFolder: Sendable {
    /// What is remembered about it, and under which name.
    let key: String
    let defaults: SharedDefaults

    /// In words, for the user.
    var name: String? { defaults.value.string(forKey: "\(key).name") }
    var isPicked: Bool { defaults.value.data(forKey: key) != nil }

    /// `url` comes from the system's dialog.
    func keep(_ url: URL) throws {
        let isScoped = url.startAccessingSecurityScopedResource()
        defer { if isScoped { url.stopAccessingSecurityScopedResource() } }
        defaults.value.set(try Self.bookmark(url), forKey: key)
        defaults.value.set(url.lastPathComponent, forKey: "\(key).name")
    }

    func forget() {
        defaults.value.removeObject(forKey: key)
        defaults.value.removeObject(forKey: "\(key).name")
    }

    /// Runs `body` while the app may use the folder; the core can then reach it by path, too. nil when none is picked.
    func use<T>(_ body: (URL) throws -> T) throws -> T? {
        guard let data = defaults.value.data(forKey: key) else { return nil }
        let (url, isStale) = try Self.resolve(data)
        let isScoped = url.startAccessingSecurityScopedResource()
        defer { if isScoped { url.stopAccessingSecurityScopedResource() } }
        if isStale, let fresh = try? Self.bookmark(url) { defaults.value.set(fresh, forKey: key) }
        guard FileManager.default.fileExists(atPath: url.path) else { throw CocoaError(.fileNoSuchFile) }
        return try body(url)
    }

    #if canImport(ObjectiveC)
    private static func bookmark(_ url: URL) throws -> Data { try url.bookmarkData() }
    private static func resolve(_ data: Data) throws -> (URL, Bool) {
        var isStale = false
        return (try URL(resolvingBookmarkData: data, bookmarkDataIsStale: &isStale), isStale)
    }
    #else
    private static func bookmark(_ url: URL) throws -> Data { Data(url.path.utf8) }
    private static func resolve(_ data: Data) throws -> (URL, Bool) { (URL(fileURLWithPath: String(decoding: data, as: UTF8.self)), false) }
    #endif
}

/// `UserDefaults` may be used from any thread; it just doesn't say so.
struct SharedDefaults: @unchecked Sendable {
    let value: UserDefaults
}

/// Writes a file that somebody else may be reading, such as the app that keeps a folder in the cloud.
func coordinatedWrite(_ url: URL, _ body: (URL) throws -> Void) throws {
    #if canImport(ObjectiveC)
    var failure: NSError?
    var result: Result<Void, any Error>?
    NSFileCoordinator().coordinate(writingItemAt: url, error: &failure) { url in result = Result { try body(url) } }
    if let failure { throw failure }
    guard let result else { throw CocoaError(.fileWriteUnknown) }
    try result.get()
    #else
    try body(url)
    #endif
}

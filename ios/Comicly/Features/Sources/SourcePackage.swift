import Foundation
import UniformTypeIdentifiers

/// Sideloading source packages (.aix) picked in Files, one or several at once.
enum SourcePackage {
    /// .aix files; falls back to any data since the type isn't registered system-wide.
    static var contentTypes: [UTType] {
        [UTType(filenameExtension: "aix"), .zip, .data].compactMap { $0 }
    }

    /// Outcome of installing several files, summarised in one message.
    struct Summary: Equatable, Sendable {
        var installed: [String] = []
        /// (file name, error message)
        var failed: [Failure] = []

        struct Failure: Equatable, Sendable {
            let name: String
            let message: String
        }

        /// "Installed 12 sources, 1 failed: broken: That package can't be installed."
        var message: String {
            let count = installed.count
            var text = count == 1
                ? String(localized: "Installed 1 source")
                : String(localized: "Installed \(count) sources")
            if !failed.isEmpty {
                let details = failed.map { "\($0.name): \($0.message)" }.joined(separator: "; ")
                text += String(localized: ", \(failed.count) failed: \(details)")
            }
            return text
        }
    }

    /// Reads one picked file (security-scoped) and installs it through the core.
    static func install(from url: URL, client: CoreClient) async throws -> SourceInfo {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let data = try Data(contentsOf: url)
        return try await client.installSourcePackage(data)
    }

    /// Installs every picked file, continuing past failures.
    static func installAll(_ urls: [URL], client: CoreClient) async -> Summary {
        var summary = Summary()
        for url in urls {
            do {
                summary.installed.append(try await install(from: url, client: client).name)
            } catch {
                summary.failed.append(.init(name: url.deletingPathExtension().lastPathComponent, message: error.localizedDescription))
            }
        }
        return summary
    }
}

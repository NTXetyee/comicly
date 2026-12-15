import Foundation
import UniformTypeIdentifiers

/// Sideloading a source package (.aix) picked in Files.
enum SourcePackage {
    /// .aix files; falls back to any data since the type isn't registered system-wide.
    static var contentTypes: [UTType] {
        [UTType(filenameExtension: "aix"), .zip, .data].compactMap { $0 }
    }

    /// Reads the picked file (security-scoped) and installs it through the core.
    static func install(from url: URL, client: CoreClient) async throws -> SourceInfo {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let data = try Data(contentsOf: url)
        return try await client.installSourcePackage(data)
    }
}

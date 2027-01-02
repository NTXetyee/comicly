import UniformTypeIdentifiers

extension SourcePackage {
    /// .aix files; falls back to any data since the type isn't registered system-wide.
    static var contentTypes: [UTType] {
        [UTType(filenameExtension: "aix"), .zip, .data].compactMap { $0 }
    }
}

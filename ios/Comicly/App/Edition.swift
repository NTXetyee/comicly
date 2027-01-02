/// The App Store version has no source lists or packages, and its core nothing that could read or run one (docs/core-api.md,
/// `sources`). It reads the reader's own files and their comic servers, and says nothing about installing sources.
enum Edition {
    static let hasSources = sourcesIncluded()
}

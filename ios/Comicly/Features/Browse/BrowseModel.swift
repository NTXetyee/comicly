import Foundation
import Observation

/// Installed and available sources for Browse (B1) and onboarding (O4).
@MainActor
@Observable
final class BrowseModel {
    private(set) var installed: [SourceInfo] = []
    private(set) var available: [SourceInfo] = []
    private(set) var isLoaded = false
    /// Source ids with an install/update/uninstall in progress.
    private(set) var busy: Set<String> = []
    var errorMessage: String?

    private let client: CoreClient?

    init(client: CoreClient?) {
        self.client = client
    }

    /// Installed sources with a newer version in their list.
    var updates: [SourceInfo] { installed.filter(\.updateAvailable) }

    /// Available sources not installed yet.
    var notInstalled: [SourceInfo] { available.filter { !$0.installed } }

    var isEmpty: Bool { installed.isEmpty && available.isEmpty }

    func load() async {
        guard let client else { return }
        do {
            async let installed = client.installedSources()
            async let available = client.availableSources()
            self.installed = try await installed
            self.available = try await available
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoaded = true
    }

    /// Re-fetches every source list, then reloads.
    func refresh() async {
        guard let client else { return }
        _ = try? await client.refreshSourceLists()
        await load()
    }

    func install(_ source: SourceInfo) async {
        await perform(source.id) { try await $0.installSource(id: source.id) }
    }

    func update(_ source: SourceInfo) async {
        await perform(source.id) { try await $0.updateSource(id: source.id) }
    }

    func uninstall(_ source: SourceInfo) async {
        await perform(source.id) { try await $0.uninstallSource(id: source.id) }
    }

    /// Makes `source` the preferred source, or clears it when it already is.
    func togglePreferred(_ source: SourceInfo) async {
        await perform(source.id) { try await $0.setPreferredSource(id: source.preferred ? nil : source.id) }
    }

    /// Languages of the sources that can be installed, for the filter.
    var languages: [String] { Array(Set(available.flatMap(\.languages))).sorted { Self.languageName($0) < Self.languageName($1) } }
    /// Some source in the lists has 18+ content.
    var hasAdult: Bool { available.contains { $0.contentRating != .safe } }

    /// Available sources for the filters: a language (nil = all; sources in several languages always pass) and 18+.
    static func filter(_ sources: [SourceInfo], language: String?, adult: Bool) -> [SourceInfo] {
        sources.filter { source in
            (adult || source.contentRating != .primarilyNsfw)
                && (language == nil || source.languages.contains(language!) || source.languages.contains("multi") || source.lang == "multi")
        }
    }

    /// "English", "Turkish"; "Multiple languages".
    static func languageName(_ code: String) -> String {
        code == "multi" ? String(localized: "Multiple languages") : Locale.current.localizedString(forIdentifier: code)?.capitalized ?? code.uppercased()
    }

    /// Sources whose name or id matches the Browse search field.
    static func filter(_ sources: [SourceInfo], query: String) -> [SourceInfo] {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return sources }
        return sources.filter { $0.name.localizedStandardContains(q) || $0.id.localizedStandardContains(q) }
    }

    private func perform(_ id: String, _ operation: (CoreClient) async throws -> Void) async {
        guard let client else { return }
        busy.insert(id)
        defer { busy.remove(id) }
        do {
            try await operation(client)
            await load()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

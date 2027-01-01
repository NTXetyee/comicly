import Foundation

/// Which language each title is in. The core says it by source or by title; the answer is kept here, so a cover that
/// scrolls in only looks it up.
struct LanguageLabels: Equatable, Sendable {
    private var sources: [String: String] = [:]
    private var titles: [TitleKey: String] = [:]

    init() {}

    init(_ languages: TitleLanguages) {
        sources = languages.sources
        titles = Dictionary(languages.titles.map { (TitleKey(sourceID: $0.sourceId, key: $0.key), $0.lang) }) { $1 }
    }

    /// "tr", "multi" for a source with several languages, or nil when nothing is known.
    func code(sourceID: String, key: String) -> String? { titles[TitleKey(sourceID: sourceID, key: key)] ?? sources[sourceID] }

    /// "Turkish", for VoiceOver.
    func name(sourceID: String, key: String) -> String? { code(sourceID: sourceID, key: key).map(Self.name) }

    static func name(_ code: String) -> String {
        code == "multi" ? String(localized: "Multiple languages") : appLocale.localizedString(forIdentifier: code)?.capitalized(with: appLocale) ?? code.uppercased()
    }

    /// What the badge says: "TR".
    static func short(_ code: String) -> String { code == "multi" ? String(localized: "Multi") : code.uppercased() }
}

/// The language the app runs in, which need not be the device's.
private let appLocale = Locale(identifier: Bundle.main.preferredLocalizations.first ?? "en")

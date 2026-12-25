import Foundation

/// The pages of Settings (T1), in display order. Only what works is listed: backups and donating come
/// once they do.
enum SettingsPage: String, Hashable, CaseIterable, Identifiable, Sendable {
    case appearance, library, reader, upscaling, downloads
    case tracking, sourceLists
    case advanced, about

    var id: String { rawValue }

    var title: String {
        switch self {
        case .appearance: String(localized: "Appearance")
        case .library: String(localized: "Library")
        case .reader: String(localized: "Reader")
        case .upscaling: String(localized: "Upscaling")
        case .downloads: String(localized: "Downloads")
        case .tracking: String(localized: "Tracking")
        case .sourceLists: String(localized: "Source lists")
        case .advanced: String(localized: "Advanced")
        case .about: String(localized: "About")
        }
    }

    var systemImage: String {
        switch self {
        case .appearance: "paintpalette.fill"
        case .library: "books.vertical.fill"
        case .reader: "book.fill"
        case .upscaling: "sparkles"
        case .downloads: "arrow.down"
        case .tracking: "arrow.triangle.2.circlepath"
        case .sourceLists: "list.bullet.rectangle.fill"
        case .advanced: "wrench.and.screwdriver.fill"
        case .about: "info"
        }
    }

    struct RowGroup: Identifiable {
        let header: String
        let pages: [SettingsPage]
        var id: String { header }
    }

    static let groups: [RowGroup] = [
        RowGroup(header: String(localized: "General"), pages: [.appearance, .library, .reader, .upscaling, .downloads]),
        RowGroup(header: String(localized: "Sync & data"), pages: [.tracking, .sourceLists]),
        RowGroup(header: String(localized: "Other"), pages: [.advanced, .about]),
    ]

    /// Settings search: pages whose title matches the query, in display order.
    static func matching(_ query: String) -> [SettingsPage] {
        let query = query.trimmingCharacters(in: .whitespaces)
        return query.isEmpty ? allCases : allCases.filter { $0.title.localizedStandardContains(query) }
    }
}

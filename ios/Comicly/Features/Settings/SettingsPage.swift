import Foundation

/// The pages of Settings (T1), in display order. Only what works is listed: donating comes
/// once it does.
enum SettingsPage: String, Hashable, CaseIterable, Identifiable, Sendable {
    case appearance, library, reader, upscaling, downloads
    case tracking, deviceSync, sourceLists, backups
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
        case .deviceSync: String(localized: "Sync between devices")
        case .sourceLists: String(localized: "Source lists")
        case .backups: String(localized: "Backups & import")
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
        case .deviceSync: "laptopcomputer.and.iphone"
        case .sourceLists: "list.bullet.rectangle.fill"
        case .backups: "externaldrive.fill"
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
        RowGroup(header: String(localized: "Sync & data"), pages: [.tracking, .deviceSync] + (Edition.hasSources ? [.sourceLists] : []) + [.backups]),
        RowGroup(header: String(localized: "Other"), pages: (Edition.hasSources ? [.advanced] : []) + [.about]),
    ]

    /// Settings search: pages whose title matches the query, in display order.
    static func matching(_ query: String) -> [SettingsPage] {
        let query = query.trimmingCharacters(in: .whitespaces)
        let all = groups.flatMap(\.pages)
        return query.isEmpty ? all : all.filter { $0.title.localizedStandardContains(query) }
    }
}

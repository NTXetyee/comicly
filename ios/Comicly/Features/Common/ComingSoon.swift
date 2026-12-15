import SwiftUI

/// A feature that exists in the design but lands in a later milestone.
struct Upcoming: Identifiable, Hashable {
    let title: String
    let milestone: Int
    let detail: String

    var id: String { title }

    static let tracker = Upcoming(title: String(localized: "Trackers"), milestone: 3, detail: String(localized: "Connect AniList, MyAnimeList and others to bring your lists over and keep them in sync."))
    static let backups = Upcoming(title: String(localized: "Backups & Import"), milestone: 5, detail: String(localized: "Restore Comicly backups and import from Mihon / Tachiyomi, Aidoku and Paperback."))
    static let sources = Upcoming(title: String(localized: "Sources"), milestone: 1, detail: String(localized: "Add Aidoku-compatible source lists and install sources from them."))
    static let display = Upcoming(title: String(localized: "Display & filter"), milestone: 1, detail: String(localized: "Grid or list layout, sorting and filters for your library."))
    static let reader = Upcoming(title: String(localized: "Reader"), milestone: 2, detail: String(localized: "Reading modes, page layout, controls and progress rules."))
    static let downloads = Upcoming(title: String(localized: "Downloads"), milestone: 2, detail: String(localized: "Download chapters as CBZ, with network rules and storage options."))
    static let upscaling = Upcoming(title: String(localized: "Upscaling"), milestone: 4, detail: String(localized: "Upscale pages on this device’s Neural Engine or GPU while you read or when downloading."))
    static let advanced = Upcoming(title: String(localized: "Advanced"), milestone: 2, detail: String(localized: "Caches, logs, sync queue and resets."))
    static let incognito = Upcoming(title: String(localized: "Incognito mode"), milestone: 2, detail: String(localized: "Pause reading history and tracker sync."))
    static let donate = Upcoming(title: String(localized: "Donate"), milestone: 1, detail: String(localized: "Donation links arrive once the owner picks a platform."))
    static let updatesCheck = Upcoming(title: String(localized: "Check for updates"), milestone: 1, detail: String(localized: "Comicly will look for new builds on GitHub Releases."))
}

/// "Coming in M<n>" page for rows and actions that aren't built yet.
struct ComingSoonView: View {
    let upcoming: Upcoming
    @Environment(\.palette) var palette

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                Image(systemName: "hammer")
                    .font(.system(size: 40))
                    .foregroundStyle(palette.accentText)
                    .accessibilityHidden(true)
                Text("Coming in M\(upcoming.milestone)")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.onAccent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(palette.accent, in: Capsule())
                Text(upcoming.title)
                    .font(.title2.weight(.bold))
                    .foregroundStyle(palette.label)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                Text(upcoming.detail)
                    .font(.body)
                    .foregroundStyle(palette.secondaryLabel)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 480)
            }
            .padding(.horizontal, 24)
            .padding(.top, 60)
            .frame(maxWidth: .infinity)
        }
        .themedBackground()
        .navigationTitle(upcoming.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Sheet wrapper with a Done button.
struct ComingSoonSheet: View {
    let upcoming: Upcoming
    @Environment(\.dismiss) var dismiss

    var body: some View {
        NavigationStack {
            ComingSoonView(upcoming: upcoming)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") { dismiss() }
                    }
                }
        }
        .presentationDetents([.medium, .large])
    }
}

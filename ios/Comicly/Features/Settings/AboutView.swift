import SwiftUI

/// T12. Version, core version, license, links and credits.
struct AboutView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    static let repository = URL(string: "https://github.com/ntxetyee/comicly")!
    static let privacy = URL(string: "https://ntxetyee.github.io/comicly/privacy/")!
    static let releases = URL(string: "https://github.com/ntxetyee/comicly/releases")!

    var body: some View {
        List {
            Section {
                AboutHeader(coreVersion: app.coreVersion)
                    .themedRow()
            }

            Section {
                Link(destination: Self.repository) {
                    AboutRow(systemImage: "globe", title: "Source code on GitHub", external: true)
                }
                .themedRow()
                Link(destination: Self.privacy) {
                    AboutRow(systemImage: "hand.raised", title: "Privacy policy", external: true)
                }
                .themedRow()
                // Donate is hidden until a payment platform is chosen (owner decision #2).
                // The App Store updates its own version.
                if Edition.hasSources {
                    Link(destination: Self.releases) {
                        AboutRow(systemImage: "arrow.clockwise", title: "Check for updates", subtitle: "From GitHub Releases", external: true)
                    }
                    .themedRow()
                }
            }

            ListSection("Built on") {
                ForEach(Credit.builtOn) { credit in
                    Link(destination: credit.url) {
                        AboutRow(title: LocalizedStringKey(credit.name), subtitle: LocalizedStringKey(credit.note), external: true)
                    }
                    .themedRow()
                }
                NavigationLink(value: AppRoute.licenses) {
                    Text("Open source licenses").foregroundStyle(palette.label)
                }
                .themedRow()
            }
        }
        .themedList()
        .navigationTitle("About")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct AboutHeader: View {
    let coreVersion: String
    @Environment(\.palette) var palette
    @State var taps = 0
    @State var showsUnlocked = false

    /// Seven taps on the version unlock the developer section in Settings › Advanced.
    func unlockDeveloperTap() {
        taps += 1
        if taps >= 7, !DeveloperSettings.isUnlocked {
            DeveloperSettings.isUnlocked = true
            showsUnlocked = true
        }
    }
    @ScaledMetric(relativeTo: .largeTitle) var iconSize: CGFloat = 72

    var body: some View {
        VStack(spacing: 6) {
            Image("AppLogo")
                .resizable()
                .frame(width: iconSize, height: iconSize)
                .clipShape(RoundedRectangle(cornerRadius: iconSize * 0.23, style: .continuous))
                .accessibilityLabel("Comicly app icon")
            Text("Comicly")
                .font(.title2.weight(.bold))
                .foregroundStyle(palette.label)
                .padding(.top, 6)
            Text(AppInfo.versionLine)
                .font(.subheadline)
                .foregroundStyle(palette.secondaryLabel)
                .onTapGesture { unlockDeveloperTap() }
            Text("Core \(coreVersion)")
                .font(.footnote.monospacedDigit())
                .foregroundStyle(palette.secondaryLabel)
                .accessibilityIdentifier("about.coreVersion")
            Text("Free and open source · GPL-3.0")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(palette.accentText)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 16)
        .alert("Developer options unlocked", isPresented: $showsUnlocked) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("They’re in Settings › Advanced.")
        }
    }
}

struct AboutRow: View {
    var systemImage: String?
    let title: LocalizedStringKey
    var subtitle: LocalizedStringKey?
    var external = false
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            if let systemImage {
                Image(systemName: systemImage)
                    .font(.body.weight(.medium))
                    .foregroundStyle(palette.label)
                    .frame(width: 30, height: 30)
                    .background(palette.fill, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundStyle(palette.label)
                if let subtitle {
                    Text(subtitle).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
            }
            Spacer()
            Image(systemName: external ? "arrow.up.right" : "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(palette.tertiaryLabel)
                .accessibilityHidden(true)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(external ? .isLink : .isButton)
    }
}

enum AppInfo {
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.0.0"
    }

    static var build: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "0"
    }

    /// "Version 0.1.0 (12) · sideloaded"
    static var versionLine: String {
        String(localized: "Version \(version) (\(build)) · sideloaded")
    }
}

struct Credit: Identifiable {
    let name: String
    let note: String
    let license: String
    let url: URL
    let id: String

    static var builtOn: [Credit] { [
        Credit(name: "Aidoku", note: String(localized: "Source format and layout inspiration"), license: "GPL-3.0", url: URL(string: "https://github.com/Aidoku/Aidoku")!, id: "aidoku"),
        Credit(name: "Real-ESRGAN (animevideov3)", note: "BSD-3-Clause", license: "BSD-3-Clause", url: URL(string: "https://github.com/xinntao/Real-ESRGAN")!, id: "esrgan"),
        Credit(name: "Anime4K", note: "MIT", license: "MIT", url: URL(string: "https://github.com/bloc97/Anime4K")!, id: "anime4k"),
    ].filter { Edition.hasSources || $0.id != "aidoku" } }
}

struct LicensesView: View {
    @Environment(\.palette) var palette

    private let entries: [(name: String, license: String, note: LocalizedStringKey)] = [
        ("Comicly", "GPL-3.0-only", "This app. You may share and change it under the GNU General Public License v3."),
        ("UniFFI", "MPL-2.0", "Rust ↔ Swift bindings (Mozilla)."),
        ("rusqlite", "MIT", "SQLite bindings for Rust."),
        ("SQLite", String(localized: "Public domain"), "Embedded database."),
        ("thiserror", "MIT / Apache-2.0", "Error types in the core."),
        ("reqwest, rustls", "MIT / Apache-2.0", "Network and encryption in the core."),
        ("wasmi", "MIT / Apache-2.0", "Runs source files, without compiling them."),
        ("scraper", "ISC", "Reads web pages for sources."),
        ("aidoku-rs", "MIT / Apache-2.0", "The source format’s interface."),
        ("libwebp", "BSD-3-Clause", "Saves upscaled downloads."),
        ("Real-ESRGAN AnimeVideo v3", "BSD-3-Clause", "Upscaling model. Copyright (c) 2021, Xintao Wang."),
        ("Anime4K", "MIT", "Upscaling shaders. Copyright (c) 2019-2021 bloc97."),
    ].filter { Edition.hasSources || !["wasmi", "scraper", "aidoku-rs"].contains($0.name) }

    var body: some View {
        List {
            ForEach(entries, id: \.0) { name, license, note in
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(name).font(.headline).foregroundStyle(palette.label)
                        Spacer()
                        Text(license).font(.footnote.weight(.semibold)).foregroundStyle(palette.accentText)
                    }
                    Text(note).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
                .padding(.vertical, 4)
                .accessibilityElement(children: .combine)
                .themedRow()
            }
        }
        .themedList()
        .navigationTitle("Licenses")
        .navigationBarTitleDisplayMode(.inline)
    }
}

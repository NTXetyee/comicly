import SwiftUI
import Testing
import UIKit
@testable import Comicly

/// Screens that need a tracker account, drawn with a stand-in for the tracker, for a person to look at.
@MainActor
@Suite(.serialized)
struct GalleryTests {
    let client: CoreClient
    let service = FakeTrackerService()
    let services: AppServices
    let app: AppModel
    let titleID: Int64

    init() async throws {
        client = try CoreClient.inMemory()
        let first = try await DemoTitle.open(client)
        titleID = try await client.addToLibrary(sourceID: demoSource, key: first.key, folderIDs: [])
        try await client.addToLibrary(sourceID: demoSource, key: DemoTitle.open(client, index: 1).key, folderIDs: [])
        services = AppServices(client: client, isTesting: true, trackers: service)
        app = AppModel(client: client)
        await app.load()
        services.tracking.tokens.save("x", for: .aniList)
        let now = Int64(Date().timeIntervalSince1970)
        service.tracked = [tracked(1, title: titleID, progress: 12), tracked(2), tracked(3), tracked(4, removed: true)]
        service.waiting = [SyncQueueItem(id: 1, tracker: .aniList, mediaId: 9, title: "The Lunar Tide", kind: .progress, value: "14", attempts: 1, error: nil)]
        service.history = [
            SyncLogItem(id: 3, at: now - 200, tracker: .aniList, mediaId: 1, titleId: 1, title: "The Silent Blade", kind: .progressSent, value: "12", previous: "11", canUndo: true, undone: false),
            SyncLogItem(id: 2, at: now - 9000, tracker: .aniList, mediaId: 2, titleId: 1, title: "The Crimson Garden", kind: .statusPulled, value: "PAUSED", previous: "CURRENT", canUndo: true, undone: false),
            SyncLogItem(id: 1, at: now - 200_000, tracker: .aniList, mediaId: 3, titleId: 1, title: "The Last Comet", kind: .added, value: "planning", previous: nil, canUndo: false, undone: false),
        ]
        service.manual = [
            ManualTracker(tracker: .myAnimeList, connected: true, accountName: "reader", entry: service.entry(9), localProgress: 12, behind: 3, scoreMax: 10, hasProgress: true),
            ManualTracker(tracker: .kitsu, connected: true, accountName: "reader", entry: nil, localProgress: 12, behind: 0, scoreMax: 10, hasProgress: true),
            ManualTracker(tracker: .mangaBaka, connected: false, accountName: nil, entry: nil, localProgress: 12, behind: 0, scoreMax: 100, hasProgress: true),
        ]
        service.accounts = [.aniList, .myAnimeList, .kitsu]
    }

    /// Draws a screen at the size of an upright iPad mini, in a window, as the app would.
    func shoot(_ name: String, dark: Bool = true, size: CGSize = CGSize(width: 744, height: 1133), @ViewBuilder _ content: () -> some View) async throws {
        let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        app.edit { $0.theme = dark ? .dark : .light }
        let root = PaletteProvider { content() }.environment(app).environment(services).environment(Navigator())
        let controller = UIHostingController(rootView: root)
        controller.overrideUserInterfaceStyle = dark ? .dark : .light
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = controller
        window.isHidden = false
        window.layoutIfNeeded()
        try await Task.sleep(for: .seconds(1.2))
        let picture = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        window.isHidden = true
        guard let folder = ProcessInfo.processInfo.environment["SHOTS"] else { return }
        try FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
        try picture.pngData()?.write(to: URL(fileURLWithPath: folder).appendingPathComponent("gallery-\(name).png"))
    }

    @Test func trackerScreens() async throws {
        await services.tracking.syncNow()
        try await shoot("tracking-settings") { NavigationStack { TrackingSettingsView().appDestinations() } }
        try await shoot("tracking-sheet") { TrackingSheet(titleID: titleID) }
        try await shoot("sync-center") { NavigationStack { SyncCenterScreen().appDestinations() } }
        try await shoot("link-titles", dark: false) { NavigationStack { LinkTitlesScreen().appDestinations() } }
        try await shoot("sync-progress") { SyncProgressSheet() }
        try await shoot("title-tracked") { NavigationStack { TitleScreen(ref: TitleRef(sourceID: demoSource, key: "demo-0", title: "", coverURL: nil)) } }
    }

    @Test func findingATitleOnATracker() async throws {
        service.tracked = []
        service.found = [
            TrackerSearchResult(tracker: .aniList, mediaId: 7, title: "The Silent Blade", altTitles: [], coverUrl: nil, format: "MANGA", chapters: 141, year: 2019, publishingStatus: "", listStatus: .reading, listProgress: 12, listEntryId: nil),
            TrackerSearchResult(tracker: .aniList, mediaId: 8, title: "Silent Blade: One-shot", altTitles: [], coverUrl: nil, format: "ONE_SHOT", chapters: 1, year: 2017, publishingStatus: "", listStatus: nil, listProgress: 0, listEntryId: nil),
        ]
        try await shoot("tracking-find") { TrackingSheet(titleID: titleID) }
        try await shoot("signin-form", dark: false) { PasswordSignInSheet(tracker: .kitsu) }
    }

    @Test func movingSeveralTitles() async throws {
        try await client.installSource(id: "comicly.demo-ja")
        let ids = try await client.library(folderID: nil).map(\.id)
        try await shoot("move-titles") { MoveTitlesScreen(titleIDs: ids) {} }
    }
}

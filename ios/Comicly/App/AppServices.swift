import Foundation
import Network
import Observation
import UIKit

/// What runs beside the screens for as long as the app does: page images, trackers, downloads, refreshes, upscaling.
@MainActor
@Observable
final class AppServices {
    let client: CoreClient
    let pages: PageFiles
    let tracking: Tracking
    let downloads: DownloadKeeper
    let refresher: LibraryRefresher
    let upscaler: Upscaler
    let importer: BackupImport
    let backups: AutomaticBackups
    let ownFiles: OwnFiles
    let deviceSync: DeviceSync
    let drive: CoreGoogleDrive
    let servers: Servers
    let browser = BrowserCheck()
    let notifications = Notifications()

    @ObservationIgnored private let network = NetworkWatcher()
    @ObservationIgnored private let front = FrontState()
    @ObservationIgnored private var didOpen = false
    @ObservationIgnored private var observers: [any NSObjectProtocol] = []

    /// `trackers`: a stand-in for the tracker, for tests.
    init(client: CoreClient, isTesting: Bool, trackers: (any TrackerService)? = nil) {
        self.client = client
        let web = HTTPPageFetcher(gate: client.challenges)
        let fetcher = OwnPageFetcher(next: isTesting ? DrawnPages(web: web) : web) { PDFPages.jpeg($0, page: $1) }
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        pages = PageFiles(directory: caches.appendingPathComponent(isTesting ? "test-pages" : "pages", isDirectory: true), fetcher: fetcher)
        let tokens: any TokenStore = isTesting ? MemoryTokenStore() : KeychainTokenStore()
        if UITracker.isOn { tokens.save("ui-testing", for: .aniList) }
        tracking = Tracking(client: client, tokens: tokens, service: trackers)
        refresher = LibraryRefresher(client: client)
        upscaler = Upscaler(known: isTesting ? UITesting.probe : nil)
        importer = BackupImport(client: client)
        let data = isTesting ? FileManager.default.temporaryDirectory : CoreClient.defaultDirectory
        let defaults = SharedDefaults(value: isTesting ? UserDefaults(suiteName: "ui-testing")! : .standard)
        ownFiles = OwnFiles(client: client, directory: data.appendingPathComponent("own-files", isDirectory: true))
        // "iPad" or "iPhone": iOS only tells an app the kind of device.
        servers = Servers(client: client, secrets: isTesting ? MemorySecrets() : KeychainSecrets(service: KeychainSecrets.servers))
        let window = WebSignIn()
        drive = CoreGoogleDrive(client: client, store: isTesting ? MemorySecrets() : KeychainSecrets(service: KeychainSecrets.sync)) { try await window.run($0, scheme: $1) }
        deviceSync = DeviceSync(client: client, rounds: SyncRounds(client: client, mirror: data.appendingPathComponent("device-sync", isDirectory: true), defaults: defaults, defaultName: UIDevice.current.name), drive: drive)
        let documents = isTesting ? FileManager.default.temporaryDirectory : FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        backups = AutomaticBackups(client: client, own: documents.appendingPathComponent("Backups", isDirectory: true), defaults: defaults)
        downloads = DownloadKeeper(client: client, notifications: notifications, defaults: isTesting ? UserDefaults(suiteName: "ui-testing")! : .standard)
        // Before anything else: a PDF that another app opens with Comicly arrives while the app starts.
        try? client.now { $0.setPdfReader(reader: PDFPages()) }
        if !isTesting { startBackups() }
    }

    /// Connects everything. Once, when the app starts.
    func start() async {
        let (client, browser, front, network) = (client, browser, front, network)
        await client.challenges.setPrompt { url in await browser.ask(url) }
        tracking.restoreTokens()
        await drive.restore()
        refresher.pullTracker = { [tracking] force in await tracking.syncNow(force: force) }
        refresher.networkAllowed = { !network.isMetered }
        refresher.appInFront = { front.isActive }
        refresher.notify = { [notifications] text in notifications.post(.newChapters, title: String(localized: "New chapters"), text: text) }

        let upscaler = DownloadUpscaler(upscaler: upscaler) { !front.isActive }
        try? await client.run { $0.setPageUpscaler(upscaler: upscaler) }
        watchPower()
        network.start { [downloads] online in Task { await downloads.networkChanged(online) } }
        await downloads.start()
        await becameActive()
        // The first screen comes first.
        try? await Task.sleep(for: .seconds(2))
        await self.upscaler.ensureProbed()
    }

    /// The daily backup: a little after the app opened, out of the way of its start, and every hour while it stays open.
    private func startBackups() {
        Task { [backups] in
            try? await Task.sleep(for: .seconds(20))
            while !Task.isCancelled {
                await backups.run()
                try? await Task.sleep(for: .seconds(3600))
            }
        }
    }

    /// The app is in front (again).
    func becameActive() async {
        front.isActive = true
        await downloads.opened()
        let isFirst = !didOpen
        didOpen = true
        if isFirst, (try? await client.preferences())?.refreshOnAppOpen == true {
            await refresher.refresh(automatic: true)
        } else {
            // The core skips a pull within five minutes.
            tracking.startSync(force: false)
        }
        deviceSync.opened()
    }

    func wentToBackground() {
        front.isActive = false
        downloads.leaving()
        // The system gives a moment to finish: what was read goes out to the other devices.
        let ending = UIApplication.shared.beginBackgroundTask(expirationHandler: nil)
        Task {
            await deviceSync.left()
            UIApplication.shared.endBackgroundTask(ending)
        }
    }

    /// So "Only while charging" and "Pause in Low Power Mode" hold.
    private func watchPower() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let client = client
        let tell: @Sendable @MainActor () -> Void = {
            let onBattery = UIDevice.current.batteryState == .unplugged, saving = ProcessInfo.processInfo.isLowPowerModeEnabled
            Task { try? await client.run { $0.setPowerState(onBattery: onBattery, batterySaver: saving) } }
        }
        tell()
        for name in [UIDevice.batteryStateDidChangeNotification, .NSProcessInfoPowerStateDidChange] {
            observers.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in MainActor.assumeIsolated { tell() } })
        }
    }
}

/// Whether the app is in front, for any thread.
final class FrontState: @unchecked Sendable {
    private let lock = NSLock()
    private var active = true
    var isActive: Bool {
        get { lock.withLock { active } }
        set { lock.withLock { active = newValue } }
    }
}

/// The network's state, for any thread.
final class NetworkWatcher: @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let lock = NSLock()
    private var path: NWPath?

    /// Mobile data or a personal hotspot.
    var isMetered: Bool { lock.withLock { path?.isExpensive ?? false } }

    /// `changed` gets whether there is a connection: now, and whenever that changes.
    func start(_ changed: @escaping @Sendable (Bool) -> Void) {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            let was = lock.withLock { () -> Bool? in
                defer { self.path = path }
                return self.path.map { $0.status == .satisfied }
            }
            if was != (path.status == .satisfied) { changed(path.status == .satisfied) }
        }
        monitor.start(queue: DispatchQueue(label: "app.comicly.network"))
    }
}

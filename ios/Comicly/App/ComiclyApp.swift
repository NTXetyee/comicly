import SwiftUI

@main
struct ComiclyApp: App {
    @State var model: AppModel
    @State var onboarding: OnboardingModel
    @State var services: AppServices?
    @State var navigator = Navigator()

    init() {
        let model = AppModel.live()
        if UIDevice.current.userInterfaceIdiom == .pad, UITesting.isOn || !UserDefaults.standard.bool(forKey: "library.columnsSet") {
            model.firstColumns = (portrait: 4, landscape: 6)
            if !UITesting.isOn { UserDefaults.standard.set(true, forKey: "library.columnsSet") }
        }
        _model = State(initialValue: model)
        _onboarding = State(initialValue: OnboardingModel.live(client: model.client))
        _services = State(initialValue: model.client.map { AppServices(client: $0, isTesting: UITesting.isOn, trackers: UITracker.isOn ? UITracker(client: $0) : nil) })
    }

    var body: some Scene {
        WindowGroup {
            // Unit tests run inside the app and make their own screens.
            if ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil, !UITesting.isOn {
                Color.clear
            } else {
                ThemedRoot(services: services)
                    .environment(model)
                    .environment(onboarding)
                    .environment(navigator)
                    .task { await onboarding.load() }
                    .task { await model.run() }
                    .task { await services?.start() }
            }
        }
        .commands { AppCommands(navigator: navigator) }
    }
}

/// ⌘1…⌘5 and ⌘F (design 2.3).
struct AppCommands: Commands {
    let navigator: Navigator

    var body: some Commands {
        CommandMenu("Go") {
            ForEach(Array([(AppTab.library, "Library"), (.browse, "Browse"), (.history, "History"), (.search, "Search"), (.settings, "Settings")].enumerated()), id: \.offset) { index, item in
                Button(LocalizedStringKey(item.1)) { navigator.select(item.0) }
                    .keyboardShortcut(KeyEquivalent(Character("\(index + 1)")), modifiers: .command)
                    .disabled(navigator.reader != nil)
            }
            Button("Find") { navigator.select(.search) }
                .keyboardShortcut("k", modifiers: .command)
                .disabled(navigator.reader != nil)
        }
    }
}

/// Applies the user's theme (System / Light / Dark + true black) and provides the palette.
struct ThemedRoot: View {
    let services: AppServices?
    @Environment(AppModel.self) var model
    @Environment(OnboardingModel.self) var onboarding
    @Environment(Navigator.self) var navigator
    @Environment(\.scenePhase) var scenePhase

    var body: some View {
        @Bindable var navigator = navigator
        PaletteProvider {
            if case .failed(let message) = model.phase {
                StartupErrorView(message: message)
            } else if let services {
                RootView()
                    .fullScreenCover(isPresented: Binding(get: { onboarding.isPresented }, set: { _ in })) {
                        PaletteProvider { OnboardingView().modifier(BrowserCheckSheet(browser: services.browser, isActive: true)) }
                            .environment(services)
                    }
                    .fullScreenCover(item: $navigator.reader) { request in
                        PaletteProvider {
                            ReaderScreen(request: request) { toTitle in
                                navigator.reader = nil
                                let title = TitleRef(sourceID: request.sourceID, key: request.mangaKey, title: request.title ?? "", coverURL: nil)
                                // Opened from its page: that is what the reader leaves behind anyway.
                                if toTitle, !navigator.isShowing(title) { navigator.push(.title(title)) }
                            }
                                .modifier(BrowserCheckSheet(browser: services.browser, isActive: true))
                        }
                        .environment(services)
                    }
                    // A sheet shows on whatever is on top: the reader and onboarding have their own.
                    .modifier(BrowserCheckSheet(browser: services.browser, isActive: navigator.reader == nil && !onboarding.isPresented))
                    .environment(services)
                    .modifier(OwnFilesProblems(files: services.ownFiles))
                    .onOpenURL { url in open(url, services) }
                    .task {
                        services.ownFiles.onAdded = { [navigator] key in navigator.showInLibrary(key.map { TitleRef(sourceID: ownFilesID, key: $0, title: "", coverURL: nil) }) }
                        if UITesting.isOn, let file = await UITesting.fileToOpen(services.client) { open(file, services) }
                    }
                    .onChange(of: scenePhase) { _, phase in
                        switch phase {
                        case .active: Task { await services.becameActive() }
                        case .background: services.wentToBackground()
                        default: break
                        }
                    }
                    .onChange(of: services.notifications.opened) { _, kind in
                        guard let kind else { return }
                        services.notifications.opened = nil
                        navigator.reader = nil
                        navigator.openPage(kind.tab)
                    }
            }
        }
        .preferredColorScheme(model.preferences.theme.colorScheme)
    }

    /// A file that another app opens with Comicly: a comic, or a backup of Comicly's.
    func open(_ url: URL, _ services: AppServices) {
        guard url.isFileURL else { return }
        if url.pathExtension.lowercased() == "comicly" {
            navigator.reader = nil
            navigator.open(settings: .backups)
            Task { await services.importer.open(url) }
        } else {
            Task { await services.ownFiles.add([url]) }
        }
    }
}

/// B6 over whatever is on screen.
struct BrowserCheckSheet: ViewModifier {
    @Bindable var browser: BrowserCheck
    let isActive: Bool

    func body(content: Content) -> some View {
        content.sheet(item: Binding(get: { isActive ? browser.request : nil }, set: { _ in })) { request in
            BrowserCheckView(url: request.url) { browser.finish($0) }.onSheet()
        }
    }
}

/// Reads the effective color scheme (after `preferredColorScheme`) and injects the palette.
struct PaletteProvider<Content: View>: View {
    @ViewBuilder var content: Content
    @Environment(AppModel.self) var model
    @Environment(\.colorScheme) var colorScheme

    var body: some View {
        let palette = Palette.resolve(scheme: colorScheme, trueBlack: model.preferences.trueBlack, accent: model.preferences.accentColor)
        content
            .environment(\.palette, palette)
            .tint(palette.accentText)
            .background(palette.background.ignoresSafeArea())
            // Alerts are the system's own and take their colour from the window.
            .onChange(of: palette.accentText, initial: true) { _, color in
                for case let scene as UIWindowScene in UIApplication.shared.connectedScenes { scene.windows.forEach { $0.tintColor = UIColor(color) } }
            }
    }
}

extension ThemeMode {
    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

struct StartupErrorView: View {
    let message: String

    var body: some View {
        EmptyStateView(
            systemImage: "exclamationmark.triangle",
            title: "Comicly couldn’t open its library",
            message: "Close the app and open it again. If that doesn’t help, please report this:\n\(message)"
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .themedBackground()
    }
}

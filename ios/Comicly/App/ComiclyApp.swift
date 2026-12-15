import SwiftUI

@main
struct ComiclyApp: App {
    @State var model = AppModel.live()

    var body: some Scene {
        WindowGroup {
            ThemedRoot()
                .environment(model)
                .task { await model.run() }
        }
    }
}

/// Applies the user's theme (System / Light / Dark + true black) and provides the palette.
struct ThemedRoot: View {
    @Environment(AppModel.self) var model

    var body: some View {
        PaletteProvider {
            switch model.phase {
            case .loading, .ready:
                RootView()
            case .failed(let message):
                StartupErrorView(message: message)
            }
        }
        .preferredColorScheme(model.preferences.theme.colorScheme)
    }
}

/// Reads the effective color scheme (after `preferredColorScheme`) and injects the palette.
private struct PaletteProvider<Content: View>: View {
    @ViewBuilder var content: Content
    @Environment(AppModel.self) var model
    @Environment(\.colorScheme) var colorScheme

    var body: some View {
        let palette = Palette.resolve(scheme: colorScheme, trueBlack: model.preferences.trueBlack)
        content
            .environment(\.palette, palette)
            .tint(palette.accentText)
            .background(palette.background.ignoresSafeArea())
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
    @Environment(\.palette) var palette

    var body: some View {
        EmptyStateView(
            systemImage: "exclamationmark.triangle",
            title: "Comicly couldn’t open its library",
            message: LocalizedStringKey(message)
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .themedBackground()
    }
}

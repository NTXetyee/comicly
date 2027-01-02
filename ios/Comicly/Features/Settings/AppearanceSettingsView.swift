import SwiftUI

/// T2. Theme, true black, accent and library grid density. Changes re-theme the app live.
struct AppearanceSettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @Environment(\.openURL) var openURL

    /// The language the app runs in, by its own name: "Türkçe".
    static var language: String {
        let code = Bundle.main.preferredLocalizations.first ?? "en"
        return Locale(identifier: code).localizedString(forIdentifier: code)?.capitalized(with: Locale(identifier: code)) ?? code
    }

    var body: some View {
        List {
            ListSection("Theme") {
                Picker("Theme", selection: app.binding({ $0.theme }, { $0.theme = $1 })) {
                    ForEach(ThemeMode.allCases) { mode in
                        Text(mode.title).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("settings.theme")
                .themedRow()

                // True black only applies while the app is dark: Theme = Dark, or System with the
                // device in dark mode. It disappears in light and comes back live (owner feedback W2).
                if palette.isDark {
                    Toggle(isOn: app.binding({ $0.trueBlack }, { $0.trueBlack = $1 })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("True black")
                            Text("Pure black backgrounds for OLED screens")
                                .font(.footnote)
                                .foregroundStyle(palette.secondaryLabel)
                        }
                    }
                    .accentToggle()
                    .themedRow()
                    .accessibilityIdentifier("settings.trueBlack")
                }
            }

            ListSection("Accent color") {
                AccentPicker().themedRow()
            }

            Section {
                Stepper(value: app.binding({ $0.gridColumnsPortrait }, { $0.gridColumnsPortrait = $1 }), in: Preferences.portraitColumnRange) {
                    LabeledContent("Covers per row (portrait)") {
                        Text(app.preferences.gridColumnsPortrait, format: .number)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                }
                .themedRow()
                Stepper(value: app.binding({ $0.gridColumnsLandscape }, { $0.gridColumnsLandscape = $1 }), in: Preferences.landscapeColumnRange) {
                    LabeledContent("Covers per row (landscape)") {
                        Text(app.preferences.gridColumnsLandscape, format: .number)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                }
                .themedRow()
                Picker("Title", selection: app.binding({ $0.coverTitle }, { $0.coverTitle = $1 })) {
                    ForEach(CoverTitleMode.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.menu)
                .themedRow()
            } header: {
                Text("Library grid").listNote()
            }

            // The system keeps each app's language, and restarts the app with it.
            Section {
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                } label: {
                    HStack {
                        Text("Language").foregroundStyle(palette.label)
                        Spacer()
                        Text(Self.language).foregroundStyle(palette.secondaryLabel)
                        Image(systemName: "arrow.up.forward").font(.footnote.weight(.semibold)).foregroundStyle(palette.tertiaryLabel).accessibilityHidden(true)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens Comicly’s page in the Settings app")
                .accessibilityIdentifier("settings.language")
            } footer: {
                Text("English or Turkish. Change it in the Settings app, under Comicly › Language.").listNote()
            }
            .themedRow()
        }
        .themedList()
        .navigationTitle("Appearance")
        .navigationBarTitleDisplayMode(.inline)
        .alert("Couldn’t save the setting", isPresented: Binding(
            get: { app.settingsError != nil },
            set: { if !$0 { app.settingsError = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(app.settingsError ?? "")
        }
    }
}

/// Eight ready accent colors and the reader's own.
struct AccentPicker: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    /// Follows the system's color picker, which reports every step of a drag.
    @State var own = Color(hex: Accent.lime)

    var body: some View {
        let accent = app.preferences.accentColor
        VStack(alignment: .leading, spacing: 8) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 44, maximum: 64), spacing: 4)], alignment: .leading, spacing: 4) {
                ForEach(Accent.ready, id: \.color) { ready in
                    let isPicked = (accent ?? Accent.lime) == (ready.color ?? Accent.lime)
                    Button { app.edit { $0.accentColor = ready.color } } label: {
                        Circle()
                            .fill(Color(hex: ready.color ?? Accent.lime))
                            .frame(width: 30, height: 30)
                            .padding(4)
                            .overlay { Circle().strokeBorder(isPicked ? palette.label : .clear, lineWidth: 2) }
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(ready.name))
                    .accessibilityAddTraits(isPicked ? .isSelected : [])
                }
            }
            ColorPicker(selection: $own, supportsOpacity: false) {
                HStack {
                    Text("Your own color")
                    Spacer()
                    if Accent.isOwn(accent) { Image(systemName: "checkmark").foregroundStyle(palette.accentText).accessibilityHidden(true) }
                }
            }
            .accessibilityAddTraits(Accent.isOwn(accent) ? .isSelected : [])
        }
        .onAppear { own = Color(hex: accent ?? Accent.lime) }
        .onChange(of: accent) { _, now in if own.hex != now ?? Accent.lime { own = Color(hex: now ?? Accent.lime) } }
        .task(id: own) {
            // Once the finger rests: each change is written to the database.
            try? await Task.sleep(for: .milliseconds(200))
            let picked = own.hex
            guard !Task.isCancelled, picked != app.preferences.accentColor ?? Accent.lime else { return }
            app.edit { $0.accentColor = picked == Accent.lime ? nil : picked }
        }
    }
}

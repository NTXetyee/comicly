import SwiftUI

/// T2. Theme, true black, accent and library grid density. Changes re-theme the app live.
struct AppearanceSettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        List {
            Section("Theme") {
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

            Section("Accent color") {
                HStack(spacing: 12) {
                    Circle().fill(palette.accent).frame(width: 26, height: 26).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Lime")
                        Text("Pantone 14-0452 TCX · #9FC131")
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                    Spacer()
                    Image(systemName: "checkmark")
                        .foregroundStyle(palette.accentText)
                        .accessibilityHidden(true)
                }
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isSelected)
                .themedRow()

                HStack(spacing: 12) {
                    Circle()
                        .strokeBorder(palette.tertiaryLabel, style: StrokeStyle(lineWidth: 1.5, dash: [3, 3]))
                        .frame(width: 26, height: 26)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Custom accent")
                        Text("Coming in a later version").font(.footnote)
                    }
                    Spacer()
                    Text("Later")
                }
                .foregroundStyle(palette.tertiaryLabel)
                .accessibilityElement(children: .combine)
                .themedRow()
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
                Text("Library grid")
            } footer: {
                Text("Landscape columns also apply on iPad.")
            }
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

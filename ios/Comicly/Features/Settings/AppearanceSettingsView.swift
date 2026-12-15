import SwiftUI

/// T2. Theme, true black, accent and library grid density. Changes re-theme the app live.
struct AppearanceSettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        List {
            Section("Theme") {
                Picker("Theme", selection: themeBinding) {
                    ForEach(ThemeMode.allCases) { mode in
                        Text(mode.title).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("settings.theme")
                .themedRow()

                Toggle(isOn: trueBlackBinding) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("True black")
                        Text("Pure black backgrounds for OLED screens")
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                }
                .accentToggle()
                .themedRow()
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
                Stepper(value: columnsBinding, in: AppearanceSettings.gridColumnRange) {
                    LabeledContent("Covers per row (portrait)") {
                        Text(app.appearance.gridColumnsPortrait, format: .number)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                }
                .themedRow()
                LabeledContent("Covers per row (landscape)", value: String(localized: "Automatic"))
                    .foregroundStyle(palette.tertiaryLabel)
                    .themedRow()
                LabeledContent("Title", value: String(localized: "On cover"))
                    .foregroundStyle(palette.tertiaryLabel)
                    .themedRow()
            } header: {
                Text("Library grid")
            } footer: {
                Text("Landscape columns and title placement become adjustable with the library grid in M1.")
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

    // Reads come from the app model; writes go through the core and re-theme immediately.
    var themeBinding: Binding<ThemeMode> {
        Binding(
            get: { app.appearance.theme },
            set: { value in Task { await app.updateAppearance { $0.theme = value } } }
        )
    }

    var trueBlackBinding: Binding<Bool> {
        Binding(
            get: { app.appearance.trueBlack },
            set: { value in Task { await app.updateAppearance { $0.trueBlack = value } } }
        )
    }

    var columnsBinding: Binding<Int> {
        Binding(
            get: { app.appearance.gridColumnsPortrait },
            set: { value in Task { await app.updateAppearance { $0.gridColumnsPortrait = value } } }
        )
    }
}

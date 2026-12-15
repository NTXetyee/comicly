import SwiftUI

/// T11. Caches, logs and resets arrive in M2; the developer section is hidden until unlocked
/// from About (tap the version seven times).
struct AdvancedSettingsView: View {
    @Environment(\.palette) var palette
    @State var demoSources = DeveloperSettings.demoSources
    @State var isUnlocked = DeveloperSettings.isUnlocked

    var body: some View {
        List {
            Section {
                Text("Caches, logs, the sync queue and resets arrive in M2.")
                    .foregroundStyle(palette.secondaryLabel)
                    .themedRow()
            }
            if isUnlocked {
                Section {
                    Toggle(isOn: $demoSources) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Demo sources")
                            Text("Adds the built-in Comicly Demo list and source for testing without the network.")
                                .font(.footnote)
                                .foregroundStyle(palette.secondaryLabel)
                        }
                    }
                    .accentToggle()
                    .themedRow()
                    .onChange(of: demoSources) { _, value in DeveloperSettings.demoSources = value }
                    Button("Hide developer options", role: .destructive) {
                        DeveloperSettings.isUnlocked = false
                        isUnlocked = false
                    }
                    .themedRow()
                } header: {
                    Text("Developer")
                } footer: {
                    Text("Restart Comicly to apply.")
                }
            }
        }
        .themedList()
        .navigationTitle("Advanced")
        .navigationBarTitleDisplayMode(.inline)
    }
}

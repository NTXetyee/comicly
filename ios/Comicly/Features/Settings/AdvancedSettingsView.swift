import SwiftUI

/// T11. Browser checks that were passed; the developer section is hidden until unlocked from About (tap the version seven
/// times).
struct AdvancedSettingsView: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var demoSources = DeveloperSettings.demoSources
    @State var isUnlocked = DeveloperSettings.isUnlocked
    @State var hosts: [String] = []
    @State var errorMessage: String?

    var body: some View {
        List {
            Section {
                if hosts.isEmpty { Text("None").foregroundStyle(palette.secondaryLabel) }
                ForEach(hosts, id: \.self) { Text($0) }
                if !hosts.isEmpty { Button("Clear cookies", role: .destructive) { Task { await clear() } } }
            } header: {
                Text("Browser checks").listNote()
            } footer: {
                Text(hosts.isEmpty
                    ? "Some sites ask for a quick browser check before they load. They are listed here once you passed it."
                    : "Their cookies let Comicly load those sites. Clearing them means the next visit asks for a check again.")
                    .listNote()
            }
            .themedRow()
            if isUnlocked {
                Section {
                    Toggle(isOn: $demoSources) { RowLabel(title: "Demo sources", note: "Adds the “Comicly Demo” list and source for testing") }
                        .accentToggle()
                        .onChange(of: demoSources) { _, value in DeveloperSettings.demoSources = value }
                    Button("Hide developer options", role: .destructive) { (DeveloperSettings.isUnlocked, isUnlocked) = (false, false) }
                } header: {
                    Text("Developer").listNote()
                } footer: {
                    Text("Restart Comicly to apply.").listNote()
                }
                .themedRow()
            }
        }
        .themedList()
        .navigationTitle("Advanced")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .errorAlert($errorMessage)
    }

    func load() async { hosts = ((try? await services.client.run { try $0.webSessions() }) ?? []).map(\.host) }

    func clear() async {
        do { try await services.client.run { try $0.clearWebSessions(url: nil) } } catch { errorMessage = error.localizedDescription }
        await load()
    }
}

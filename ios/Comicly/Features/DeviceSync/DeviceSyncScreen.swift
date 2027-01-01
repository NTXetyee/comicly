import SwiftUI

/// Settings › Sync between devices: pick a folder, done.
struct DeviceSyncView: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var picks = false
    @State var isNaming = false
    @State var name = ""

    var body: some View {
        let sync = services.deviceSync
        List {
            if sync.isLoaded {
                Section {
                    // On asks for the folder; without one the switch stays off.
                    Toggle(isOn: Binding(get: { sync.isOn }, set: { on in if on { picks = true } else { Task { await sync.turnOff() } } })) {
                        RowText(title: "Keep your devices in sync", note: String(localized: "Through a folder that iCloud Drive or another cloud app keeps the same on them. No account with Comicly, no server."))
                    }
                    .accentToggle()
                    .accessibilityIdentifier("devsync.switch")
                    if !sync.isOn, let error = sync.errorMessage { Problem(error) }
                } footer: {
                    Text("Your library, folders, sources and reading, and what you remove. Not sign-ins, settings, downloads or your own files. A cloud app whose folders are grey in the next step doesn’t let Comicly use them.")
                }
                .themedRow()
                if sync.isOn { rows(sync) }
            }
        }
        .themedList()
        .navigationTitle("Sync between devices")
        .navigationBarTitleDisplayMode(.inline)
        .task { await sync.load() }
        .fileImporter(isPresented: $picks, allowedContentTypes: [.folder]) { result in
            if case .success(let url) = result { Task { await sync.turnOn(url) } }
        }
        .alert("Name of this device", isPresented: $isNaming) {
            TextField("Name of this device", text: $name)
            Button("Save") { Task { await sync.rename(name) } }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            Button("Cancel", role: .cancel) {}
        }
    }

    @ViewBuilder
    func rows(_ sync: DeviceSync) -> some View {
        Section {
            HStack {
                RowText(title: "Status", note: status(sync))
                Spacer()
                Button("Sync now") { Task { await sync.sync() } }
                    .buttonStyle(.borderless)
                    .foregroundStyle(palette.accentText)
                    .disabled(sync.isSyncing)
                    .accessibilityIdentifier("devsync.now")
            }
            if !sync.isSyncing {
                // A folder that is gone needs the user; everything else passes.
                if let error = sync.errorMessage { Problem(sync.folderIsGone ? error : String(localized: "\(error) Comicly tries again by itself.")) }
                if let problems = sync.result?.problems, !problems.isEmpty { Problem(problems.map(coreText).joined(separator: "\n")) }
            }
            Button { picks = true } label: { RowText(title: "Folder", note: sync.folder ?? "") }.buttonStyle(.plain)
            Button {
                name = sync.deviceName
                isNaming = true
            } label: { RowText(title: "This device", note: sync.deviceName) }
                .buttonStyle(.plain)
        }
        .themedRow()
        Section {
            ForEach(Array(sync.others.enumerated()), id: \.offset) { _, device in
                RowText(
                    title: device.name.isEmpty ? "Unnamed device" : LocalizedStringKey(stringLiteral: device.name),
                    note: String(localized: "Last heard from \(whenText(Date(timeIntervalSince1970: TimeInterval(device.at))))")
                )
            }
        } header: {
            Text("Other devices")
        } footer: {
            if sync.others.isEmpty { Text("No other device yet. Turn this on in Comicly there and pick the same folder.") }
        }
        .themedRow()
    }

    func status(_ sync: DeviceSync) -> String {
        if sync.isSyncing { return String(localized: "Syncing…") }
        guard let last = sync.lastAt else { return String(localized: "Not synced yet") }
        let brought = sync.result?.text ?? ""
        return String(localized: "Last synced \(whenText(last))") + (brought.isEmpty ? "" : " · \(brought)")
    }
}

import SwiftUI

/// Settings › Sync between devices: sign in to Google or pick a folder, done.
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
                if sync.isOn { rows(sync) } else { ways(sync) }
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

    /// The ways to do it. Once on, the page shows the one in use.
    func ways(_ sync: DeviceSync) -> some View {
        Section {
            if sync.offersGoogle {
                googleButton(sync, note: String(localized: "Sign in and it’s done, also on your other devices. Comicly sees only its own files there, nothing else in your Drive."))
            }
            Button { picks = true } label: {
                RowText(title: "Choose a folder", note: String(localized: "One that iCloud Drive or another cloud app keeps the same on your devices. An app whose folders are grey there doesn’t let Comicly use them."))
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("devsync.pick")
            if let error = sync.errorMessage { Problem(error) }
        } footer: {
            Text("Your library, folders, sources and reading, and what you remove. Not sign-ins, settings, downloads or your own files.").listNote()
        }
        .themedRow()
    }

    func googleButton(_ sync: DeviceSync, note: String) -> some View {
        Button { Task { await sync.signIn() } } label: { RowText(title: "Sign in with Google", note: note) }
            .buttonStyle(.plain)
            .accessibilityIdentifier("devsync.google")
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
            if !sync.isSyncing, sync.signInNeeded {
                googleButton(sync, note: String(localized: "Google needs you to sign in again. Nothing is lost: syncing goes on where it stopped."))
            } else if !sync.isSyncing {
                // A folder that is gone needs the user; everything else passes.
                if let error = sync.errorMessage { Problem(sync.folderIsGone ? error : String(localized: "\(error) Comicly tries again by itself.")) }
                if let problems = sync.result?.problems, !problems.isEmpty { Problem(problems.map(coreText).joined(separator: "\n")) }
            }
            if let account = sync.account {
                RowText(title: "Google Drive", note: account)
            } else {
                Button { picks = true } label: { RowText(title: "Folder", note: sync.folder ?? "") }.buttonStyle(.plain)
            }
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
                    title: device.name.isEmpty ? "Unnamed device" : "\(device.name)",
                    note: String(localized: "Last heard from \(whenText(Date(timeIntervalSince1970: TimeInterval(device.at))))")
                )
            }
        } header: {
            Text("Other devices").listNote()
        } footer: {
            if sync.others.isEmpty {
                Text(sync.account != nil ? "No other device yet. Sign in to the same Google account in Comicly there." : "No other device yet. Turn this on in Comicly there and pick the same folder.").listNote()
            }
        }
        .themedRow()
        Section {
            Button { Task { await sync.turnOff() } } label: {
                RowText(title: sync.account != nil ? "Sign out" : "Stop syncing", note: String(localized: "Your library stays on this device and on the others"))
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("devsync.stop")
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

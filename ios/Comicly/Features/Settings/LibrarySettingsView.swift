import SwiftUI

/// T3. Every row with a core setting is live; refresh-on-open, notifications and "not started"
/// arrive with library refresh in M1.
struct LibrarySettingsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        List {
            Section("Folders") {
                NavigationLink {
                    FoldersEditor()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Edit folders").foregroundStyle(palette.label)
                        Text(FolderEditorModel.summary(trackerCount: app.trackerFolders.count, customCount: app.customFolders.count))
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                }
                .accessibilityIdentifier("settings.editFolders")
                .themedRow()
                Picker("Default folder for new titles", selection: app.binding({ $0.defaultFolderID }, { $0.defaultFolderID = $1 })) {
                    Text("Ask every time").tag(Int64?.none)
                    ForEach(app.folders) { folder in
                        Text(folder.name).tag(Int64?.some(folder.id))
                    }
                }
                .pickerStyle(.menu)
                .themedRow()
                toggle("Show “All” folder", { $0.showAllFolder }, { $0.showAllFolder = $1 })
            }

            Section("Badges") {
                toggle("Unread chapters", { $0.badgeUnread }, { $0.badgeUnread = $1 })
                toggle("Downloaded chapters", { $0.badgeDownloaded }, { $0.badgeDownloaded = $1 })
                toggle("Tracker status", { $0.badgeTrackerStatus }, { $0.badgeTrackerStatus = $1 })
                toggle("Upscaled downloads", { $0.badgeUpscaled }, { $0.badgeUpscaled = $1 })
            }

            Section("Opening titles") {
                Picker("Tap on cover", selection: app.binding({ $0.tapOnCover }, { $0.tapOnCover = $1 })) {
                    ForEach(CoverTap.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.menu)
                .themedRow()
                toggle("Resume button", subtitle: "Floating button continues your last read title", { $0.resumeButton }, { $0.resumeButton = $1 })
            }

            Section {
                pendingToggle("Refresh when the app opens", isOn: true)
                pendingToggle("New chapter notifications", isOn: true)
                toggle("Only on Wi-Fi", { $0.refreshWifiOnly }, { $0.refreshWifiOnly = $1 })
                toggle("Skip completed titles", { $0.refreshOngoingOnly }, { $0.refreshOngoingOnly = $1 })
                pendingToggle("Skip titles not started", isOn: false)
            } header: {
                Text("Library refresh")
            } footer: {
                Text("Refreshing the library also pulls changes from your preferred tracker. Refresh on open, notifications and skipping unstarted titles arrive with library refresh in M1.")
            }
        }
        .themedList()
        .navigationTitle("Library")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// A toggle bound to one core setting.
    func toggle(
        _ title: LocalizedStringKey,
        subtitle: LocalizedStringKey? = nil,
        _ get: @escaping @Sendable (Preferences) -> Bool,
        _ set: @escaping @Sendable (inout Preferences, Bool) -> Void
    ) -> some View {
        Toggle(isOn: app.binding(get, set)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let subtitle {
                    Text(subtitle).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .accentToggle()
        .themedRow()
    }

    /// Present but not adjustable yet (no core setting until library refresh exists).
    func pendingToggle(_ title: LocalizedStringKey, subtitle: LocalizedStringKey? = nil, isOn: Bool) -> some View {
        Toggle(isOn: .constant(isOn)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let subtitle {
                    Text(subtitle).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .accentToggle()
        .disabled(true)
        .themedRow()
    }

    func pendingValue(_ title: LocalizedStringKey, value: String) -> some View {
        LabeledContent(title, value: value)
            .foregroundStyle(palette.tertiaryLabel)
            .themedRow()
    }
}

/// L6. Tracker folders are locked; custom folders can be created, renamed and deleted.
struct FoldersEditor: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var editor: FolderEditorModel?

    @State var isCreating = false
    @State var renaming: FolderItem?
    @State var deleting: FolderItem?
    @State var nameField = ""

    var body: some View {
        List {
            Section {
                ForEach(app.trackerFolders) { folder in
                    HStack(spacing: 12) {
                        Image(systemName: folder.systemImage)
                            .foregroundStyle(palette.accentText)
                            .frame(width: 28)
                            .accessibilityHidden(true)
                        Text(folder.name).foregroundStyle(palette.label)
                        Spacer()
                        Text(folder.titleCount, format: .number).foregroundStyle(palette.secondaryLabel)
                        Image(systemName: "lock")
                            .font(.footnote)
                            .foregroundStyle(palette.tertiaryLabel)
                            .accessibilityHidden(true)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityValue(Text("\(folder.titleCount) titles, locked"))
                    .themedRow()
                }
            } header: {
                Text("Tracker folders")
            } footer: {
                Text("These follow your preferred tracker’s statuses. Moving a title between them changes its status on the tracker.")
            }

            Section {
                ForEach(app.customFolders) { folder in
                    Button {
                        startRename(folder)
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "folder")
                                .foregroundStyle(palette.secondaryLabel)
                                .frame(width: 28)
                                .accessibilityHidden(true)
                            Text(folder.name).foregroundStyle(palette.label)
                            Spacer()
                            Text(folder.titleCount, format: .number).foregroundStyle(palette.secondaryLabel)
                        }
                    }
                    .accessibilityHint("Rename")
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button("Delete", role: .destructive) { deleting = folder }
                        Button("Rename") { startRename(folder) }
                    }
                    .contextMenu {
                        Button("Rename", systemImage: "pencil") { startRename(folder) }
                        Button("Delete", systemImage: "trash", role: .destructive) { deleting = folder }
                    }
                    .themedRow()
                }
                .onMove { source, destination in
                    Task { await app.moveCustomFolders(fromOffsets: source, toOffset: destination) }
                }

                Button {
                    nameField = ""
                    isCreating = true
                } label: {
                    Label("New folder", systemImage: "folder.badge.plus")
                        .foregroundStyle(palette.accentText)
                }
                .accessibilityIdentifier("folders.new")
                .themedRow()
            } header: {
                Text("Your folders")
            } footer: {
                Text("A title can be in one tracker folder and any number of your folders.")
            }
        }
        .themedList()
        .navigationTitle("Folders")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !app.customFolders.isEmpty {
                ToolbarItem(placement: .primaryAction) { EditButton() }
            }
        }
        .task { if editor == nil { editor = FolderEditorModel(app: app) } }
        .alert("New folder", isPresented: $isCreating) {
            TextField("Name", text: $nameField)
                .accessibilityIdentifier("folders.nameField")
            Button("Create") {
                let name = nameField
                Task { await editor?.create(name: name) }
            }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Rename folder", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField("Name", text: $nameField)
            Button("Save") {
                if let folder = renaming {
                    let name = nameField
                    Task { await editor?.rename(folder, to: name) }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            deleting.map { String(localized: "Delete “\($0.name)”?") } ?? "",
            isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
            titleVisibility: .visible
        ) {
            Button("Delete folder", role: .destructive) {
                if let folder = deleting {
                    Task { await editor?.delete(folder) }
                }
            }
        } message: {
            Text("Titles in this folder stay in your library.")
        }
        .alert("Couldn’t save folder", isPresented: Binding(
            get: { editor?.errorMessage != nil },
            set: { if !$0 { editor?.errorMessage = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(editor?.errorMessage ?? "")
        }
    }

    func startRename(_ folder: FolderItem) {
        nameField = folder.name
        renaming = folder
    }
}

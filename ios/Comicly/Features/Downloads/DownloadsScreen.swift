import SwiftUI

/// L11 as a tab (iPad) or a page of Library (iPhone).
struct DownloadsScreen: View {
    var body: some View { TabStack(tab: .downloads) { DownloadsPage(tab: .downloads) } }
}

/// The download queue: what runs, what waits (drag to reorder) and what failed.
struct DownloadsPage: View {
    var tab: AppTab?
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: DownloadsModel?
    @State var confirmsCancel = false

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if let model, model.items.isEmpty, !model.isLoading {
                    ScrollView {
                        ScrollTopAnchor()
                        EmptyStateView(
                            systemImage: "arrow.down.circle",
                            title: model.usedBytes > 0 ? "Nothing is downloading" : "No downloads",
                            message: model.usedBytes > 0 ? "Downloaded chapters are in each title’s chapter list. They use \(byteText(model.usedBytes))." : "Chapters you download, original or upscaled, are queued here."
                        )
                        .padding(.top, 60)
                    }
                    .themedBackground()
                } else if let model {
                    list(model)
                } else {
                    Color.clear.themedBackground()
                }
            }
            .onReselect(tab ?? .library) { if let tab, !navigator.popToRoot(tab) { proxy.scrollToTop() } }
        }
        .navigationTitle("Downloads")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let model, let action = model.action {
                ToolbarItem(placement: .primaryAction) {
                    Button(action == .resume ? "Resume all" : "Pause all", systemImage: action == .resume ? "play.fill" : "pause.fill") { Task { await model.togglePause() } }
                        .accessibilityIdentifier("downloads.toggle")
                }
            }
            if let model, !model.items.isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    // On the button, which is where the question then points.
                    Button("Cancel all", systemImage: "xmark") { confirmsCancel = true }
                        .confirmationDialog("Cancel \(counted(model.items.count, .download))?", isPresented: $confirmsCancel, titleVisibility: .visible) {
                            Button("Cancel all", role: .destructive) { Task { await model.cancelAll() } }
                            Button("Keep", role: .cancel) {}
                        } message: {
                            Text("The queue is emptied. Chapters already downloaded stay.")
                        }
                }
            }
        }
        .task {
            if model == nil { model = DownloadsModel(client: services.client, pause: services.downloads.pause) }
            await model?.load()
        }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
    }

    func list(_ model: DownloadsModel) -> some View {
        List {
            ForEach(model.sections) { section in
                Section {
                    ForEach(section.items) { item in
                        DownloadRowView(item: item, model: model)
                            .id(item.id == model.items.first?.id ? AnyHashable(ScrollTopAnchor.id) : AnyHashable(item.id))
                            .moveDisabled(!item.canMove)
                    }
                    .onMove { source, destination in
                        guard let from = source.first else { return }
                        let target = section.items.indices.contains(destination) ? section.items[destination].id : nil
                        let id = section.items[from].id
                        Task { await model.move(id, before: target) }
                    }
                } header: {
                    Text(section.kind.title).listNote()
                } footer: {
                    if section.id == model.sections.last?.id, model.usedBytes > 0 { Text("Downloads use \(byteText(model.usedBytes)).").listNote() }
                }
            }
            .themedRow()
        }
        .themedList()
    }
}

struct DownloadRowView: View {
    let item: DownloadItem
    let model: DownloadsModel
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            CoverImage(sourceID: item.sourceId, url: model.cover(item), cornerRadius: 6).frame(width: 40)
            VStack(alignment: .leading, spacing: 4) {
                Text(item.name).foregroundStyle(palette.label).lineLimit(1)
                LanguageLine(sourceID: item.sourceId, key: item.mangaKey) {
                    Text(item.detail(waitingForNetwork: model.waitingForNetwork)).font(.footnote).foregroundStyle(item.state == .failed ? palette.danger : palette.secondaryLabel).lineLimit(2)
                }
                if item.isRunning, let fraction = item.fraction { ProgressView(value: min(fraction, 1)).tint(palette.accent) }
            }
            .accessibilityElement(children: .combine)
            Spacer(minLength: 8)
            if item.isChallenge {
                Button("Browser check") { Task { await model.passCheckAndRetry(item) } }.buttonStyle(.borderless).font(.subheadline.weight(.semibold)).foregroundStyle(palette.accentText)
            } else if item.state == .failed {
                icon("arrow.clockwise", "Retry download: \(item.name)", palette.accentText) { await model.retry(item.id) }
            }
            icon("xmark", "Cancel download: \(item.name)", palette.secondaryLabel) { await model.cancel(item.id) }
        }
        .accessibilityActions {
            if item.canMove, let index = model.items.firstIndex(where: { $0.id == item.id }) {
                if index > 0 { Button("Move up") { Task { await model.move(item.id, before: model.items[index - 1].id) } } }
                if index + 1 < model.items.count {
                    Button("Move down") { Task { await model.move(item.id, before: model.items.indices.contains(index + 2) ? model.items[index + 2].id : nil) } }
                }
            }
        }
    }

    func icon(_ image: String, _ label: LocalizedStringKey, _ color: Color, _ action: @escaping () async -> Void) -> some View {
        Button { Task { await action() } } label: { Image(systemName: image).font(.body.weight(.semibold)).frame(width: 40, height: 44).contentShape(Rectangle()) }
            .buttonStyle(.borderless)
            .foregroundStyle(color)
            .accessibilityLabel(label)
    }
}

/// T6 Settings › Downloads.
struct DownloadSettingsView: View {
    @Environment(AppServices.self) var services
    @Environment(AppModel.self) var app
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var used: UInt64?

    var body: some View {
        List {
            Section {
                HStack {
                    Text("Used by downloads")
                    Spacer()
                    Text(used.map { $0 == 0 ? String(localized: "Nothing downloaded") : byteText($0) } ?? "").foregroundStyle(palette.secondaryLabel)
                }
                if let free { HStack { Text("Free on this device"); Spacer(); Text(byteText(free)).foregroundStyle(palette.secondaryLabel) } }
            } header: {
                Text("Storage").listNote()
            } footer: {
                Text("Downloaded chapters stay in the app and read offline. Delete them from a title’s chapter list. Removing Comicly from the device removes them too.").listNote()
            }
            .themedRow()
            Section {
                Button("Open Downloads") { navigator.openPage(.downloads) }.foregroundStyle(palette.accentText)
            } footer: {
                if #available(iOS 26, *) {
                    Text("Downloads go on while you use other apps. The system shows how far they are.").listNote()
                } else {
                    Text("Downloads go on for a moment after you leave the app. The rest continues when you come back.").listNote()
                }
            }
            .themedRow()
        }
        .themedList()
        .navigationTitle("Downloads")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: app.downloadsRevision) { used = try? await services.client.run { try $0.downloadSize(sourceId: nil, mangaKey: nil) } }
    }

    var free: UInt64? {
        let values = try? URL(fileURLWithPath: NSHomeDirectory()).resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        return values?.volumeAvailableCapacityForImportantUsage.map { UInt64(max($0, 0)) }
    }
}

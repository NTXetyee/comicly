import SwiftUI

/// L10 as a tab (iPad) or a page of Library (iPhone).
struct UpdatesScreen: View {
    var body: some View { TabStack(tab: .updates) { UpdatesPage(tab: .updates) } }
}

/// New chapters of library titles, by the day they were found.
struct UpdatesPage: View {
    var tab: AppTab?
    @Environment(AppModel.self) var app
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: UpdatesModel?

    var body: some View {
        ScrollViewReader { proxy in
            List {
                Color.clear.frame(height: 0).listRowBackground(Color.clear).listRowSeparator(.hidden).listRowInsets(EdgeInsets()).id(ScrollTopAnchor.id)
                if let status = services.refresher.status {
                    Text(status).font(.footnote).foregroundStyle(palette.secondaryLabel).listRowBackground(Color.clear).listRowSeparator(.hidden)
                }
                if let model {
                    if model.items.isEmpty, !model.isLoading {
                        EmptyStateView(systemImage: "bell", title: "No updates", message: "New chapters of titles in your library show up here. Pull down to check your sources.")
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                    }
                    ForEach(UpdateDay.group(model.items)) { day in
                        Section(dayTitle(day.day)) {
                            ForEach(day.items) { item in row(item, model) }
                        }
                    }
                    if model.hasMore { ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear).onAppear { model.loadMore() } }
                }
            }
            .environment(\.defaultMinListRowHeight, 1)
            .themedList()
            .refreshable { await services.refresher.refresh() }
            .onReselect(tab ?? .library) { if let tab, !navigator.popToRoot(tab) { proxy.scrollToTop() } }
        }
        .navigationTitle(model?.isSelecting == true ? "\(model?.selected.count ?? 0) selected" : "Updates")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let model, model.isSelecting {
                ToolbarItem(placement: .topBarLeading) { Button("Select all") { model.selectAll() } }
                ToolbarItem(placement: .confirmationAction) { Button("Done") { model.endSelection() } }
            } else {
                if services.refresher.isRunning { ToolbarItem(placement: .topBarTrailing) { ProgressView().accessibilityLabel("Checking for new chapters") } }
                SettingsToolbarItem(navigator: navigator)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { if let model, model.isSelecting { bar(model) } }
        .task {
            if model == nil { model = UpdatesModel(client: app.client) }
            await model?.load()
        }
        .errorAlert(Binding(get: { model?.message }, set: { model?.message = $0 }))
    }

    func dayTitle(_ day: Date) -> String { HistoryDay(day: day, entries: []).title }

    func row(_ item: ChapterUpdate, _ model: UpdatesModel) -> some View {
        let isSelected = model.selected.contains(item.id)
        return Button {
            if model.isSelecting { model.toggle(item.id) } else { navigator.read(ReaderRequest(item.ref, chapterKey: item.chapter.key)) }
        } label: {
            HStack(spacing: 12) {
                if model.isSelecting {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle").font(.title3).foregroundStyle(isSelected ? palette.accentText : palette.tertiaryLabel).accessibilityHidden(true)
                }
                CoverImage(sourceID: item.sourceId, url: item.coverUrl, cornerRadius: 6).frame(width: 44)
                VStack(alignment: .leading, spacing: 3) {
                    Text(item.title).foregroundStyle(item.read ? palette.tertiaryLabel : palette.label).lineLimit(1)
                    LanguageLine(sourceID: item.sourceId, key: item.mangaKey) {
                        Text(item.chapter.displayName).font(.footnote).foregroundStyle(item.read ? palette.tertiaryLabel : palette.secondaryLabel).lineLimit(2)
                    }
                }
                Spacer(minLength: 8)
                if !model.isSelecting { state(item, model) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(isSelected ? palette.accentWash : palette.surface)
        .listRowSeparatorTint(palette.separator)
        .contextMenu {
            if !model.isSelecting {
                Button("Select", systemImage: "checkmark.circle") { model.select(item.id) }
                Button("Open title", systemImage: "info.circle") { navigator.push(.title(item.ref)) }
                Button(item.read ? "Mark unread" : "Mark read", systemImage: item.read ? "arrow.uturn.backward" : "checkmark") { Task { await model.mark([item], read: !item.read) } }
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    func state(_ item: ChapterUpdate, _ model: UpdatesModel) -> some View {
        if item.downloaded {
            Image(systemName: "arrow.down.circle.fill").foregroundStyle(palette.secondaryLabel).accessibilityLabel("Downloaded")
        } else if model.queued.contains(item.id) {
            Image(systemName: "clock").foregroundStyle(palette.secondaryLabel).accessibilityLabel("In Downloads")
        } else if model.canDownload(item) {
            Button { Task { await model.download([item]) } } label: { Image(systemName: "arrow.down.circle").font(.title3).frame(width: 44, height: 44).contentShape(Rectangle()) }
                .buttonStyle(.borderless)
                .foregroundStyle(palette.accentText)
                .accessibilityLabel("Download \(item.title) \(item.chapter.shortName)")
        }
    }

    func bar(_ model: UpdatesModel) -> some View {
        let items = model.selectedItems
        return SelectionBar {
            if items.isEmpty {
                Text("Tap chapters to select them.").font(.subheadline).foregroundStyle(palette.secondaryLabel).padding(.vertical, 14)
            } else {
                if items.contains(where: { !$0.read }) { BarAction("Mark read", "checkmark") { Task { await model.mark(items, read: true) } } }
                if items.contains(where: \.read) { BarAction("Mark unread", "arrow.uturn.backward") { Task { await model.mark(items, read: false) } } }
                if items.contains(where: model.canDownload) { BarAction("Download", "arrow.down.circle") { Task { await model.download(items) } } }
            }
        }
    }
}

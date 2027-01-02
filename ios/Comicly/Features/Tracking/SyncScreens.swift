import SwiftUI

/// L8 Sync center: what waits, what needs attention, recent changes with undo.
struct SyncCenterScreen: View {
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: SyncCenterModel?

    var body: some View {
        let sync = services.tracking.sync
        List {
            if let model, !model.isLoading {
                if model.account == nil {
                    EmptyStateView(systemImage: "arrow.triangle.2.circlepath", title: "\(model.tracker.displayName) isn’t connected", message: "Connect it to bring your lists in and keep them up to date.") {
                        Button("Connect a tracker") { navigator.open(settings: .tracking) }.buttonStyle(PrimaryButtonStyle())
                    }
                    .listRowBackground(Color.clear)
                } else {
                    Section { status(model, sync) }.themedRow()
                    if model.unlinked > 0 || model.removed > 0 {
                        ListSection("Needs your attention") {
                            if model.unlinked > 0 { link(plural(model.unlinked, String(localized: "1 title has no source yet"), String(localized: "\(model.unlinked.formatted()) titles have no source yet"))) }
                            if model.removed > 0 { link(plural(model.removed, String(localized: "1 title was removed on \(model.tracker.displayName)"), String(localized: "\(model.removed.formatted()) titles were removed on \(model.tracker.displayName)"))) }
                        }
                        .themedRow()
                    }
                    if !model.queue.isEmpty {
                        Section {
                            ForEach(model.queue) { item in
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.headline).foregroundStyle(palette.label)
                                    Text(item.error.map(coreText) ?? String(localized: "Waiting")).font(.footnote).foregroundStyle(item.error == nil ? palette.secondaryLabel : palette.danger)
                                }
                                .accessibilityElement(children: .combine)
                            }
                        } header: {
                            Text("Waiting to send").listNote()
                        } footer: {
                            Text("Sync now tries these again.").listNote()
                        }
                        .themedRow()
                    }
                    ListSection("Recent activity") {
                        if model.log.isEmpty { Text("Nothing synced yet. Changes you make here and on your tracker show up here, and you can undo them.").foregroundStyle(palette.secondaryLabel) }
                        ForEach(model.log) { item in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.headline).foregroundStyle(item.undone ? palette.tertiaryLabel : palette.label)
                                    Text(item.detail()).font(.footnote).foregroundStyle(palette.secondaryLabel)
                                }
                                .accessibilityElement(children: .combine)
                                Spacer(minLength: 8)
                                if model.undoing == item.id { ProgressView() }
                                else if item.canUndo, !item.undone {
                                    Button("Undo") { Task { await model.undo(item.id) } }.buttonStyle(.borderless).font(.subheadline.weight(.semibold)).foregroundStyle(palette.accentText).accessibilityLabel("Undo: \(item.headline)")
                                }
                            }
                        }
                    }
                    .themedRow()
                }
            }
        }
        .themedList()
        .navigationTitle("Sync center")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await services.tracking.syncNow() }
        .task {
            if model == nil { model = SyncCenterModel(tracking: services.tracking) }
            await model?.load()
        }
        .onChange(of: sync.isRunning) { Task { await model?.load() } }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
    }

    func link(_ text: String) -> some View { NavigationLink(value: AppRoute.linkTitles) { Text(text).foregroundStyle(palette.label) } }

    func status(_ model: SyncCenterModel, _ sync: SyncState) -> some View {
        let name = model.tracker.displayName
        let isBad = model.tokenLost || sync.signInNeeded
        let times = [
            sync.finishedAt.map { String(localized: "pulled \(agoText($0))") },
            model.pushedAt.map { String(localized: "pushed \(agoText($0))") },
        ].compactMap { $0 }.joined(separator: " · ")
        return HStack {
            VStack(alignment: .leading, spacing: 2) {
                // After a sync that failed it isn't known whether both sides are the same.
                Text(isBad ? String(localized: "\(name) · sign in again") : !model.queue.isEmpty ? String(localized: "\(name) · changes waiting") : sync.error != nil ? name : String(localized: "\(name) · in sync"))
                    .font(.headline)
                    .foregroundStyle(isBad ? palette.danger : palette.label)
                if let error = sync.error { Text(error).font(.footnote).foregroundStyle(palette.danger) }
                else if !times.isEmpty { Text(times).font(.footnote).foregroundStyle(palette.secondaryLabel) }
            }
            Spacer()
            if isBad { SourceActionButton(title: "Sign in again", busy: false) { navigator.open(settings: .tracking) } }
            else { SourceActionButton(title: "Sync now", busy: sync.isRunning) { services.tracking.startSync(force: true) } }
        }
    }
}

/// Tracker titles without a source, entries removed on the tracker, and library titles without an entry.
struct LinkTitlesScreen: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var model: LinkTitlesModel?
    @State var tracking: TrackedEntry?

    struct TrackedEntry: Identifiable { let id: Int64 }

    var body: some View {
        let sync = services.tracking.sync
        List {
            if let model, !model.isLoading {
                let name = model.tracker.displayName
                Section {
                    if let matching = sync.matching, matching.isRunning {
                        HStack {
                            Text("Searching your sources: \(matching.done) of \(matching.total), \(matching.linked) linked")
                            Spacer()
                            ProgressView()
                        }
                    } else if !model.unlinked.isEmpty {
                        Button("Search again") { Task { await model.searchAgain() } }.foregroundStyle(palette.accentText)
                    }
                    if model.unlinked.isEmpty {
                        Text(model.linked.isEmpty ? "No titles from your \(name) list yet. Sync to bring them in." : "Every \(name) title has a source").foregroundStyle(palette.secondaryLabel)
                    }
                    ForEach(model.unlinked) { entry in
                        row(entry) { SourceActionButton(title: "Link", busy: false) { model.openLink(entry) }.accessibilityLabel("Link \(entry.title) to a source") }
                    }
                } header: {
                    Text(model.unlinked.isEmpty ? "To link" : "\(counted(model.unlinked.count, .title)) to link").listNote()
                } footer: {
                    Text("After each sync Comicly searches your sources for your \(name) titles and links the clear matches by itself. The ones left here had no clear match: link them yourself and they join your library in their tracker folder, with your \(name) progress. Installing another source searches again.").listNote()
                }
                .themedRow()
                if !model.removed.isEmpty {
                    Section {
                        ForEach(model.removed) { entry in
                            row(entry) {
                                Button("Keep") { Task { await model.keep(entry) } }.buttonStyle(.borderless).foregroundStyle(palette.accentText).accessibilityLabel("Keep \(entry.title) and stop tracking it")
                                Button("Remove", role: .destructive) { Task { await model.remove(entry) } }.buttonStyle(.borderless).foregroundStyle(palette.danger).accessibilityLabel("Remove \(entry.title) from the library")
                            }
                        }
                    } header: {
                        Text("Removed on \(name)").listNote()
                    } footer: {
                        Text("No longer on your \(name). Keep it here, or remove it from your library too.").listNote()
                    }
                    .themedRow()
                }
                if !model.untracked.isEmpty {
                    ListSection("In your library, not on \(name)") {
                        ForEach(model.untracked) { entry in
                            HStack(spacing: 12) {
                                CoverImage(sourceID: entry.sourceID, url: entry.coverURL, cornerRadius: 6).frame(width: 36)
                                Text(entry.name).foregroundStyle(palette.label).lineLimit(2)
                                Spacer()
                                SourceActionButton(title: "Track", busy: false) { tracking = TrackedEntry(id: entry.id) }.accessibilityLabel("Track \(entry.name)")
                            }
                        }
                    }
                    .themedRow()
                }
                if !model.linked.isEmpty {
                    ListSection("Linked") {
                        ForEach(model.linked) { entry in
                            row(entry) {
                                Menu {
                                    Button("Change source", systemImage: "arrow.left.arrow.right") { model.openLink(entry) }
                                    Button("Unlink", systemImage: "link") { Task { await model.unlink(entry) } }
                                } label: {
                                    Image(systemName: "ellipsis").frame(width: 44, height: 36).contentShape(Rectangle())
                                }
                                .foregroundStyle(palette.secondaryLabel)
                                .accessibilityLabel("Options for \(entry.title)")
                            }
                        }
                    }
                    .themedRow()
                }
            }
        }
        .themedList()
        .navigationTitle("Link titles")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            if model == nil { model = LinkTitlesModel(tracking: services.tracking) }
            await model?.load()
        }
        .sheet(isPresented: Binding(get: { model?.link != nil }, set: { if !$0 { model?.closeLink() } })) { if let model { LinkSheet(model: model).onSheet() } }
        .sheet(item: $tracking) { TrackingSheet(titleID: $0.id).onSheet() }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
    }

    func row(_ entry: TrackedTitle, @ViewBuilder _ action: () -> some View) -> some View {
        HStack(spacing: 12) {
            RemoteCover(url: entry.coverUrl).frame(width: 36)
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.title).foregroundStyle(palette.label).lineLimit(2)
                Text("\(entry.status.label) · Ch. \(entry.progress)").font(.footnote).foregroundStyle(palette.secondaryLabel)
            }
            Spacer(minLength: 8)
            action()
        }
    }
}

struct LinkSheet: View {
    @Bindable var model: LinkTitlesModel
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette

    var body: some View {
        let link = model.link
        NavigationStack {
            List {
                Section {
                    HStack {
                        Image(systemName: "magnifyingglass").foregroundStyle(palette.secondaryLabel).accessibilityHidden(true)
                        TextField("Search your sources", text: Binding(get: { model.link?.query ?? "" }, set: { model.link?.query = $0 })).submitLabel(.search).onSubmit { model.search() }.autocorrectionDisabled()
                        if link?.isSearching == true { ProgressView() }
                    }
                    if let error = link?.error { Text(error).foregroundStyle(palette.danger) }
                    if let unsearched = link?.unsearched { Text(unsearched).foregroundStyle(palette.secondaryLabel) }
                    if let link, link.results.isEmpty, !link.isSearching, link.failedSources.isEmpty { Text("Nothing found in your sources. Try another name, or install more sources.").foregroundStyle(palette.secondaryLabel) }
                    ForEach(link?.results ?? []) { found in
                        let isPicked = link?.selected == found.id
                        Button { model.link?.selected = found.id } label: {
                            HStack(spacing: 12) {
                                CoverImage(sourceID: found.sourceID, url: found.coverURL, cornerRadius: 6).frame(width: 40)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(found.title).foregroundStyle(palette.label).lineLimit(2).multilineTextAlignment(.leading)
                                    Text(found.sourceName).font(.footnote).foregroundStyle(palette.secondaryLabel)
                                }
                                Spacer()
                                if isPicked { Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.accentText) }
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isPicked ? .isSelected : [])
                        .accessibilityIdentifier("link.candidate")
                    }
                } footer: {
                    Text("Pick the title to read “\(link?.entry.title ?? "")” from. It’s added to your library with your \(model.tracker.displayName) progress.").listNote()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle("Link to a source")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { if link?.isLinking == true { ProgressView() } else { Button("Link") { Task { await model.confirmLink() } }.disabled(link?.pick == nil) } }
            }
        }
    }
}

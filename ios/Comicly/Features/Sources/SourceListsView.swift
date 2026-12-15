import SwiftUI

/// T9. Source lists: list, add by URL, remove, refresh. Comicly Official is pre-added by the core.
struct SourceListsView: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var lists: [SourceList] = []
    @State var urlField = ""
    @State var isAdding = false
    @State var errorMessage: String?
    @State var removing: SourceList?

    var body: some View {
        List {
            Section {
                ForEach(lists) { list in
                    SourceListRow(list: list)
                        .themedRow()
                        .swipeActions {
                            Button("Remove", role: .destructive) { removing = list }
                        }
                        .contextMenu {
                            Button("Copy address", systemImage: "doc.on.doc") { UIPasteboard.general.string = list.url }
                            Button("Remove", systemImage: "trash", role: .destructive) { removing = list }
                        }
                }
            } header: {
                Text("Your source lists")
            } footer: {
                Text("Comicly ships with no sources. You add lists and install sources from them. Any Aidoku-compatible list works.")
            }

            Section {
                HStack(spacing: 10) {
                    Image(systemName: "link")
                        .foregroundStyle(palette.secondaryLabel)
                        .accessibilityHidden(true)
                    TextField("Paste a source list URL", text: $urlField)
                        .keyboardType(.URL)
                        .textContentType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.done)
                        .onSubmit(add)
                        .accessibilityIdentifier("sourceLists.url")
                    if isAdding {
                        ProgressView()
                    } else {
                        Button("Add", action: add)
                            .buttonStyle(PrimaryButtonStyle())
                            .disabled(urlField.trimmingCharacters(in: .whitespaces).isEmpty)
                            .accessibilityIdentifier("sourceLists.add")
                    }
                }
                .themedRow()
            }
        }
        .themedList()
        .navigationTitle("Source Lists")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await refresh() }
        .task(id: app.sourcesRevision) { await load() }
        .confirmationDialog(
            removing.map { String(localized: "Remove “\($0.name)”?") } ?? "",
            isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
            titleVisibility: .visible
        ) {
            Button("Remove list", role: .destructive) {
                if let list = removing { Task { await remove(list) } }
            }
        } message: {
            Text("Sources you installed from it stay installed.")
        }
        .errorAlert($errorMessage)
    }

    func load() async {
        guard let client = app.client else { return }
        do { lists = try await client.sourceLists() } catch { errorMessage = error.localizedDescription }
    }

    func refresh() async {
        guard let client = app.client else { return }
        do { lists = try await client.refreshSourceLists() } catch { errorMessage = error.localizedDescription }
    }

    func add() {
        let url = urlField.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !url.isEmpty, let client = app.client else { return }
        isAdding = true
        Task {
            defer { isAdding = false }
            do {
                try await client.addSourceList(url: url)
                urlField = ""
                await load()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    func remove(_ list: SourceList) async {
        guard let client = app.client else { return }
        do {
            try await client.removeSourceList(url: list.url)
            await load()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

struct SourceListRow: View {
    let list: SourceList
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            IconTile(systemImage: "list.bullet.rectangle.fill", color: SettingsTint.lists)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(list.name).foregroundStyle(palette.label)
                    if list.official {
                        Text("Official")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(palette.onAccent)
                            .padding(.horizontal, 6).padding(.vertical, 1)
                            .background(palette.accent, in: Capsule())
                    }
                }
                Text(list.url)
                    .font(.footnote)
                    .foregroundStyle(palette.secondaryLabel)
                    .lineLimit(1)
                    .truncationMode(.middle)
                if let error = list.error {
                    Label(error, systemImage: "exclamationmark.triangle")
                        .font(.footnote)
                        .foregroundStyle(palette.danger)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 8)
            Text(list.sourceCount == 1 ? String(localized: "1 source") : String(localized: "\(Int(list.sourceCount)) sources"))
                .font(.footnote)
                .foregroundStyle(palette.secondaryLabel)
        }
        .accessibilityElement(children: .combine)
    }
}

extension View {
    /// Shows a one-button alert whenever `message` is set; clears it on dismiss.
    func errorAlert(_ message: Binding<String?>, title: LocalizedStringKey = "Something went wrong") -> some View {
        alert(title, isPresented: Binding(get: { message.wrappedValue != nil }, set: { if !$0 { message.wrappedValue = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(message.wrappedValue ?? "")
        }
    }
}

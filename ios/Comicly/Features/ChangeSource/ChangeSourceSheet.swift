import SwiftUI

/// M10: moves one library title to another source.
struct ChangeSourceSheet: View {
    let titleID: Int64
    let onMoved: (TitleRef) -> Void
    @Environment(AppServices.self) var services
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var model: ChangeSourceModel?

    var body: some View {
        NavigationStack {
            Group { if let model { form(model) } else { Color.clear.themedBackground() } }
                .navigationTitle("Change source")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(model?.isMoving == true) }
                    ToolbarItem(placement: .confirmationAction) {
                        if model?.isMoving == true { ProgressView() } else {
                            Button("Switch") { Task { await model?.switchSource() } }.disabled(model?.canSwitch != true).accessibilityIdentifier("changeSource.switch")
                        }
                    }
                }
        }
        .interactiveDismissDisabled(model?.isMoving == true)
        .onAppear {
            if model == nil { model = ChangeSourceModel(client: services.client, titleID: titleID) }
            model?.start()
        }
        .onDisappear { model?.stop() }
        .onChange(of: model?.moved) { _, moved in
            guard let moved else { return }
            dismiss()
            onMoved(moved)
        }
    }

    func form(_ model: ChangeSourceModel) -> some View {
        @Bindable var model = model
        return Form {
            ListSection("Reading from") {
                HStack {
                    Text(model.currentName).foregroundStyle(palette.label)
                    Spacer()
                    if let count = model.currentChapters { Text(counted(count, .chapter)).foregroundStyle(palette.secondaryLabel) }
                }
            }
            .themedRow()
            if model.noOtherSource {
                Section { Text(Edition.hasSources ? "Install another source first: this title can only move to a source you have." : "There is no other library to move this title to. Add a server in Browse first.").foregroundStyle(palette.secondaryLabel) }.themedRow()
            } else {
                Section {
                    HStack {
                        Image(systemName: "magnifyingglass").foregroundStyle(palette.secondaryLabel).accessibilityHidden(true)
                        TextField("Search for another name", text: $model.query).submitLabel(.search).onSubmit { model.submit() }.autocorrectionDisabled()
                        if model.isSearching { ProgressView() }
                    }
                    ForEach(model.candidates) { candidate in
                        CandidateRow(candidate: candidate, isPicked: model.selected == candidate.id) { model.selected = candidate.id }
                    }
                    if !model.isSearching, model.candidates.isEmpty, model.failedSources.isEmpty { Text("None of your other sources found it. Try another name.").foregroundStyle(palette.secondaryLabel) }
                    if let error = model.errorMessage { Text(error).foregroundStyle(palette.danger) }
                } header: {
                    Text(model.isSearching ? "Searching your other sources…" : "Move to").listNote()
                } footer: {
                    VStack(alignment: .leading, spacing: 4) {
                        if !model.isSearching, !model.candidates.isEmpty { Text(model.candidates[0].isConfident ? "Best matches first." : "No clear match: check the name before you switch.") }
                        if !model.failedSources.isEmpty { Text("Couldn’t search \(model.failedSources.formatted(.list(type: .and))).") }
                    }
                    .listNote()
                }
                .themedRow()
                MoveOptions(keepRead: $model.keepRead, keepFolders: $model.keepFolders, deleteDownloads: $model.deleteDownloads, hasDownloads: model.hasDownloads, isSeveral: false)
            }
        }
        .themedList()
    }
}

struct MoveOptions: View {
    @Binding var keepRead: Bool
    @Binding var keepFolders: Bool
    @Binding var deleteDownloads: Bool
    let hasDownloads: Bool
    let isSeveral: Bool

    var body: some View {
        Section {
            Toggle(isOn: $keepRead) { RowLabel(title: "Keep read chapters", note: "Matched by chapter number") }.accentToggle()
            Toggle("Keep my folders", isOn: $keepFolders).accentToggle()
            if hasDownloads { Toggle("Delete the old source’s downloads", isOn: $deleteDownloads).accentToggle() }
        } header: {
            Text("When switching").listNote()
        } footer: {
            Text(isSeveral ? "Tracking moves with each title. Nothing changes on your trackers." : "Tracking moves with the title. Nothing changes on your trackers.").listNote()
        }
        .themedRow()
    }
}

struct CandidateRow: View {
    let candidate: MoveCandidate
    let isPicked: Bool
    let onPick: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        Button(action: onPick) {
            HStack(spacing: 12) {
                CoverImage(sourceID: candidate.match.sourceId, url: candidate.match.coverUrl, cornerRadius: 6).frame(width: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(candidate.match.title).foregroundStyle(palette.label).lineLimit(2).multilineTextAlignment(.leading)
                    Text(detail).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
                Spacer()
                if isPicked { Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.accentText) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isPicked ? .isSelected : [])
        .accessibilityIdentifier("candidate")
    }

    var detail: String {
        [
            candidate.sourceName,
            candidate.countFailed ? nil : candidate.chapters.map { counted($0, .chapter) } ?? String(localized: "Counting chapters…"),
            String(localized: "\(Int((candidate.match.score * 100).rounded()))% match"),
            candidate.match.inLibrary != nil ? String(localized: "in library") : nil,
        ].compactMap { $0 }.joined(separator: " · ")
    }
}

/// M10 for several titles: pick where to look, review what was found for each, then move.
struct MoveTitlesScreen: View {
    let titleIDs: [Int64]
    let onDone: () -> Void
    @Environment(AppServices.self) var services
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var model: MoveTitlesModel?
    @State var correcting: MoveRow?

    var body: some View {
        NavigationStack {
            Group {
                if let model, !model.isLoading {
                    switch model.step {
                    case .pick: pick(model)
                    case .review: review(model)
                    case .moving: moving(model)
                    case .done: outcome(model)
                    }
                } else {
                    Color.clear
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .themedBackground()
            .navigationTitle("Move \(counted(titleIDs.count, .title))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { if let model { toolbar(model) } }
        }
        // The matches picked by hand would be gone with one tap beside the sheet.
        .interactiveDismissDisabled(model?.step == .review || model?.step == .moving)
        .task {
            guard model == nil else { return }
            model = MoveTitlesModel(client: services.client, titleIDs: titleIDs)
            await model?.load()
        }
        .onDisappear {
            model?.stop()
            // Also when it was swiped away instead of closed with Done.
            if model?.step == .done { onDone() }
        }
        .sheet(item: $correcting, onDismiss: { model?.endCorrection() }) { row in if let model { CorrectionSheet(model: model, rowID: row.id).onSheet() } }
    }

    @ToolbarContentBuilder
    func toolbar(_ model: MoveTitlesModel) -> some ToolbarContent {
        switch model.step {
        case .pick:
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) { Button("Search") { model.searchAll() }.disabled(model.targets.isEmpty || model.rows.isEmpty || model.noOtherSource) }
        case .review:
            ToolbarItem(placement: .cancellationAction) { Button("Back") { model.backToPick() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(model.toMove > 0 ? "Move \(model.toMove)" : "Move") { Task { await model.move() } }.disabled(model.isSearching || model.toMove == 0)
            }
        case .moving:
            ToolbarItem(placement: .cancellationAction) { Button(model.isStopping ? "Stopping…" : "Stop") { model.stop() }.disabled(model.isStopping) }
        case .done:
            ToolbarItem(placement: .confirmationAction) {
                Button("Done") { dismiss() }
            }
        }
    }

    func pick(_ model: MoveTitlesModel) -> some View {
        @Bindable var model = model
        return Form {
            if let error = model.errorMessage { Section { Text(error).foregroundStyle(palette.danger) }.themedRow() }
            if model.noOtherSource {
                Section { Text(Edition.hasSources ? "Install another source first: titles can only move to a source you have." : "There is no other library to move titles to. Add a server in Browse first.").foregroundStyle(palette.secondaryLabel) }.themedRow()
            } else if model.errorMessage == nil {
                targets(model)
                MoveOptions(keepRead: $model.keepRead, keepFolders: $model.keepFolders, deleteDownloads: $model.deleteDownloads, hasDownloads: model.hasDownloads, isSeveral: true)
            }
        }
        .themedList()
    }

    func targets(_ model: MoveTitlesModel) -> some View {
        Section {
            ForEach(model.sources) { source in
                let isOn = model.targets.contains(source.id)
                Button { model.targets.formSymmetricDifference([source.id]) } label: {
                    HStack {
                        SourceRow(source: source)
                        if isOn { Image(systemName: "checkmark").foregroundStyle(palette.accentText) }
                    }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isOn ? .isSelected : [])
            }
        } header: {
            Text("Move to").listNote()
        } footer: {
            Text("You’ll see what was found for each title before anything moves.").listNote()
        }
        .themedRow()
    }

    func review(_ model: MoveTitlesModel) -> some View {
        List {
            if model.isSearching {
                HStack { Text("Searching \(model.searched + 1) of \(model.rows.count)…").foregroundStyle(palette.secondaryLabel); Spacer(); ProgressView() }.themedRow()
            } else if model.toMove == 0 {
                Text("Nothing is picked to move. Tap a title to pick a match.").foregroundStyle(palette.secondaryLabel).themedRow()
            }
            ForEach(model.rows) { row in
                Button { if row.search == .done { correcting = row } } label: { MoveRowView(row: row, note: note(row)) }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("move.title")
                    .themedRow()
            }
        }
        .themedList()
    }

    func note(_ row: MoveRow) -> String {
        switch row.search {
        case .waiting: return String(localized: "Waiting")
        case .running: return String(localized: "Searching…")
        case .done: break
        }
        if let choice = row.choice { return "→ \(choice.sourceName) · \(choice.match.title)" }
        if row.skipped { return String(localized: "Stays where it is") }
        if row.alreadyThere { return String(localized: "Already on \(row.sourceName): stays") }
        if let unsearched = row.unsearched { return unsearched }
        return row.candidates.isEmpty ? String(localized: "Not found: stays") : String(localized: "No clear match: stays unless you pick one")
    }

    func moving(_ model: MoveTitlesModel) -> some View {
        VStack(spacing: 16) {
            Text("Moving \(min(model.done + 1, model.total)) of \(model.total)…").font(.headline).foregroundStyle(palette.label)
            ProgressView(value: Double(model.done), total: Double(max(model.total, 1))).tint(palette.accent).frame(maxWidth: 320)
        }
        .padding(32)
    }

    func outcome(_ model: MoveTitlesModel) -> some View {
        List {
            Section { Text("\(counted(model.movedCount, .title)) moved.").font(.headline).foregroundStyle(palette.label) }.themedRow()
            let stayed = model.rows.filter { $0.moved == nil }, moved = model.rows.filter { $0.moved != nil }
            if !stayed.isEmpty { ListSection("Not moved") { ForEach(stayed) { MoveRowView(row: $0, note: reason($0)) } }.themedRow() }
            if !moved.isEmpty { ListSection("Moved") { ForEach(moved) { MoveRowView(row: $0, note: String(localized: "Now on \($0.moved?.sourceName ?? "")")) } }.themedRow() }
        }
        .themedList()
    }

    func reason(_ row: MoveRow) -> String {
        if let error = row.error { return error }
        if row.choice != nil { return String(localized: "Stopped before its turn") }
        if row.skipped { return String(localized: "You left it where it is") }
        if row.alreadyThere { return String(localized: "Already on \(row.sourceName)") }
        if let unsearched = row.unsearched { return unsearched }
        return row.candidates.isEmpty ? String(localized: "Not found") : String(localized: "No clear match. Use Change source on it.")
    }
}

struct MoveRowView: View {
    let row: MoveRow
    let note: String
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            CoverImage(sourceID: row.title.sourceID, url: row.title.coverURL, cornerRadius: 6).frame(width: 40)
            VStack(alignment: .leading, spacing: 2) {
                Text(row.title.name).foregroundStyle(palette.label).lineLimit(2).multilineTextAlignment(.leading)
                Text(note).font(.footnote).foregroundStyle(row.error != nil ? palette.danger : row.choice != nil ? palette.accentText : palette.secondaryLabel).multilineTextAlignment(.leading)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// Another match for one title, or none.
struct CorrectionSheet: View {
    let model: MoveTitlesModel
    let rowID: Int64
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var query = ""

    var body: some View {
        let row = model.rows.first { $0.id == rowID }
        NavigationStack {
            List {
                Section {
                    HStack {
                        Image(systemName: "magnifyingglass").foregroundStyle(palette.secondaryLabel).accessibilityHidden(true)
                        TextField("Search for another name", text: $query).submitLabel(.search).onSubmit { model.correct(rowID, query: query) }.autocorrectionDisabled()
                        if model.isCorrecting { ProgressView() }
                    }
                    ForEach(row?.candidates ?? []) { candidate in
                        CandidateRow(candidate: candidate, isPicked: row?.choice?.id == candidate.id) {
                            model.choose(candidate, for: rowID)
                            dismiss()
                        }
                    }
                    if let row, row.candidates.isEmpty { Text(row.unsearched ?? String(localized: "None of your other sources found it. Try another name.")).foregroundStyle(palette.secondaryLabel) }
                    Button("Don’t move") {
                        model.choose(nil, for: rowID)
                        dismiss()
                    }
                    .foregroundStyle(palette.accentText)
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle(row?.title.name ?? "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

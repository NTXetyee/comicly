import SwiftUI

/// M6–M8: a library title on the trackers.
struct TrackingSheet: View {
    let titleID: Int64
    @Environment(AppServices.self) var services
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var model: TrackingSheetModel?
    @State var connecting: Tracker?
    @State var stopping = false
    @State var removeToo = false

    var body: some View {
        NavigationStack {
            Group {
                if let model, !model.isLoading {
                    Form {
                        preferred(model)
                        others(model)
                    }
                    .themedList()
                    .navigationDestination(isPresented: Binding(get: { model.manual != nil }, set: { if !$0, model.manual != nil { model.closeManual() } })) { ManualTrackerPage(model: model) }
                } else {
                    SlowSpinner(color: palette.secondaryLabel).frame(maxWidth: .infinity, maxHeight: .infinity).themedBackground()
                }
            }
            .navigationTitle("Tracking")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                if let model, model.signedIn, !model.isRemoved {
                    ToolbarItem(placement: .confirmationAction) {
                        if model.isBusy, model.manual == nil { ProgressView() } else {
                            Button(model.entry != nil ? "Save" : "Track") { Task { await model.confirm() } }.disabled(!model.canConfirm)
                        }
                    }
                }
            }
        }
        .task {
            if model == nil { model = TrackingSheetModel(tracking: services.tracking, titleID: titleID) }
            await model?.load()
        }
        .onChange(of: model?.isClosed) { _, closed in if closed == true { dismiss() } }
        .modifier(TrackerSignInFlow(tracker: $connecting) { _ in Task { await model?.load() } })
    }

    @ViewBuilder
    func preferred(_ model: TrackingSheetModel) -> some View {
        @Bindable var model = model
        let name = model.preferred.displayName
        if !model.signedIn {
            Section {
                Text("Connect \(name) to keep this title’s status and chapters in sync.").foregroundStyle(palette.secondaryLabel)
                Button("Connect \(name)") { connecting = model.preferred }.foregroundStyle(palette.accentText)
            } header: {
                Text(name).listNote()
            }
            .themedRow()
        } else if let entry = model.entry {
            Section {
                TrackedHeader(title: entry.title, coverURL: entry.coverUrl, note: note(model, entry), isBad: entry.removed)
                if !entry.removed { EntryFields(form: $model.form, tracker: entry.tracker, chapters: Int(entry.chapters), scoreMax: model.scoreMax) }
                if let error = model.errorMessage { Text(error).foregroundStyle(palette.danger) }
                Button("Stop tracking", role: .destructive) { (removeToo, stopping) = (false, true) }.foregroundStyle(palette.danger)
            } header: {
                Text("\(name) · syncs by itself").listNote()
            }
            .themedRow()
            .alert("Stop tracking on \(name)?", isPresented: $stopping) {
                if entry.removed {
                    Button("Stop tracking", role: .destructive) { Task { await model.stop(removeFromList: false) } }
                } else {
                    Button("Stop tracking", role: .destructive) { Task { await model.stop(removeFromList: false) } }
                    Button("Also remove it from my list", role: .destructive) { Task { await model.stop(removeFromList: true) } }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("The title stays in your library. You can undo removing it from your list in the Sync center.")
            }
        } else {
            TrackerSearchSection(search: $model.search, tracker: model.preferred, error: model.errorMessage) { model.find() }
        }
    }

    func note(_ model: TrackingSheetModel, _ entry: TrackedTitle) -> String {
        if entry.removed { return String(localized: "Removed on \(entry.tracker.displayName). It’s still in your library.") }
        return switch model.send {
        case .synced: String(localized: "Synced")
        case .sending: String(localized: "Sending…")
        case .waiting: String(localized: "Waiting to send")
        }
    }

    func others(_ model: TrackingSheetModel) -> some View {
        ListSection("Other trackers · edited by hand") {
            ForEach(model.others, id: \.tracker) { info in
                Button { if info.connected { model.openManual(info) } else { connecting = info.tracker } } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(info.tracker.displayName).foregroundStyle(palette.label)
                            Text(state(info)).font(.footnote).foregroundStyle(palette.secondaryLabel)
                            if info.connected, info.behind > 0 { Text("\(counted(Int(info.behind), .chapter)) behind your progress").font(.footnote).foregroundStyle(palette.accentText) }
                        }
                        Spacer()
                        Text(!info.connected ? "Connect" : info.entry == nil ? "Track" : "Edit").font(.subheadline.weight(.semibold)).foregroundStyle(palette.accentText)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .themedRow()
    }

    func state(_ info: ManualTracker) -> String {
        guard info.connected else { return String(localized: "Not connected") }
        guard let entry = info.entry else { return String(localized: "Not tracked") }
        return info.hasProgress ? String(localized: "\(entry.status.label) · Ch. \(entry.progress)") : entry.status.label
    }
}

/// M7 or M8 on a tracker edited by hand.
struct ManualTrackerPage: View {
    @Bindable var model: TrackingSheetModel
    @Environment(\.palette) var palette
    @State var stopping = false

    var body: some View {
        Form {
            if let page = model.manual {
                if let note = page.note { Section { Text(note).foregroundStyle(palette.secondaryLabel) }.themedRow() }
                if let entry = page.entry {
                    Section {
                        TrackedHeader(title: entry.title, coverURL: entry.coverUrl, note: nil, isBad: false)
                        EntryFields(form: form, tracker: page.tracker, chapters: Int(entry.chapters), scoreMax: Int(page.info.scoreMax), hasProgress: page.info.hasProgress)
                        if let error = model.errorMessage { Text(error).foregroundStyle(palette.danger) }
                        Button("Stop tracking", role: .destructive) { stopping = true }.foregroundStyle(palette.danger)
                    } footer: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(page.info.localProgress > 0 ? "Read in Comicly: Ch. \(page.info.localProgress)" : "Nothing read in Comicly yet")
                            Text("Changes are sent when you tap Save.")
                        }
                        .listNote()
                    }
                    .themedRow()
                } else {
                    TrackerSearchSection(search: search, tracker: page.tracker, error: model.errorMessage) { model.find() }
                }
            }
        }
        .themedList()
        .navigationTitle(model.manual?.tracker.displayName ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                if model.isBusy { ProgressView() } else {
                    Button(model.manual?.entry != nil ? "Save" : "Track") { Task { await model.confirm() } }.disabled(!model.canConfirm)
                }
            }
        }
        .alert("Stop tracking on \(model.manual?.tracker.displayName ?? "")?", isPresented: $stopping) {
            Button("Stop tracking", role: .destructive) { Task { await model.stop(removeFromList: false) } }
            Button("Also remove it from my list", role: .destructive) { Task { await model.stop(removeFromList: true) } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The title stays in your library.")
        }
    }

    // The page is gone while it slides out.
    var form: Binding<EntryForm> { Binding(get: { model.manual?.form ?? EntryForm() }, set: { model.manual?.form = $0 }) }
    var search: Binding<TrackerSearch> { Binding(get: { model.manual?.search ?? TrackerSearch() }, set: { model.manual?.search = $0 }) }
}

struct TrackedHeader: View {
    let title: String
    let coverURL: String?
    let note: String?
    let isBad: Bool
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            RemoteCover(url: coverURL).frame(width: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.headline).foregroundStyle(palette.label).lineLimit(3)
                if let note { Text(note).font(.footnote).foregroundStyle(isBad ? palette.danger : palette.secondaryLabel) }
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// A cover from a tracker's own server: no source, no headers.
struct RemoteCover: View {
    let url: String?
    @Environment(\.palette) var palette

    var body: some View {
        RoundedRectangle(cornerRadius: 6, style: .continuous)
            .fill(palette.surfaceRaised)
            .aspectRatio(2 / 3, contentMode: .fit)
            .overlay {
                if let url = url.flatMap(URL.init(string:)), !UITesting.isOn {
                    AsyncImage(url: url) { $0.resizable().scaledToFill() } placeholder: { Color.clear }
                } else {
                    Image(systemName: "book.closed").foregroundStyle(palette.tertiaryLabel)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Status, chapters read and score.
struct EntryFields: View {
    @Binding var form: EntryForm
    let tracker: Tracker
    let chapters: Int
    let scoreMax: Int
    var hasProgress = true
    @Environment(\.palette) var palette

    var body: some View {
        Picker("Status", selection: $form.status) { ForEach(tracker.statuses, id: \.self) { Text($0.label).tag($0) } }
        if hasProgress {
            stepper("Chapters read", chapters > 0 ? "of \(chapters)" : nil, text: $form.progress, keyboard: .numberPad) { by in
                form.progress = String(max(0, (form.progressValue ?? 0) + by))
            }
        }
        stepper("Score", "out of \(scoreMax)", text: $form.score, keyboard: .decimalPad) { by in
            form.score = scoreText(min(Double(scoreMax), max(0, (form.scoreValue ?? 0) + Double(by))))
        }
    }

    func stepper(_ title: LocalizedStringKey, _ note: LocalizedStringKey?, text: Binding<String>, keyboard: UIKeyboardType, step: @escaping (Int) -> Void) -> some View {
        HStack {
            RowLabel(title: title, note: note)
            Spacer()
            TextField("0", text: text)
                .keyboardType(keyboard)
                .multilineTextAlignment(.trailing)
                .monospacedDigit()
                .frame(width: 72)
                .accessibilityLabel(Text(title))
            Stepper(title) { step(1) } onDecrement: { step(-1) }.labelsHidden()
        }
    }
}

/// M8: finding the title on a tracker.
struct TrackerSearchSection: View {
    @Binding var search: TrackerSearch
    let tracker: Tracker
    let error: String?
    let find: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        Section {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(palette.secondaryLabel).accessibilityHidden(true)
                TextField("Search \(tracker.displayName)", text: $search.query).submitLabel(.search).onSubmit(find).autocorrectionDisabled()
                if search.isSearching { ProgressView() }
            }
            if let message = search.message ?? error { Text(message).foregroundStyle(palette.secondaryLabel) }
            ForEach(search.results) { found in
                Button { search.selected = found.id } label: {
                    HStack(spacing: 12) {
                        RemoteCover(url: found.coverURL).frame(width: 40)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(found.title).foregroundStyle(palette.label).lineLimit(2).multilineTextAlignment(.leading)
                            Text(found.detail).font(.footnote).foregroundStyle(palette.secondaryLabel)
                        }
                        Spacer()
                        if search.selected == found.id { Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.accentText) }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(search.selected == found.id ? .isSelected : [])
                .accessibilityIdentifier("tracking.result")
            }
            if search.pick != nil {
                Picker("Status when added", selection: $search.status) {
                    Text("Automatic").tag(TrackerStatus?.none)
                    ForEach(tracker.statuses, id: \.self) { Text($0.label).tag(TrackerStatus?.some($0)) }
                }
            }
        } header: {
            Text("Track on \(tracker.displayName)").listNote()
        } footer: {
            Text("A title already on your list is linked as it is. A new one is added with the chapters read in Comicly.").listNote()
        }
        .themedRow()
    }
}

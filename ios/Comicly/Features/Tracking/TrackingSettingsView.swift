import SwiftUI

/// T7 Settings › Tracking: the preferred tracker, which syncs both ways, and the ones edited by hand.
struct TrackingSettingsView: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var model: TrackingModel?
    @State var connecting: Tracker?
    /// Becomes the preferred one once it is signed in.
    @State var switchAfter: Tracker?
    @State var signingOut: Tracker?
    @State var switching: Tracker?
    @State var showsChoices = false
    @State var showsProgress = false

    var body: some View {
        List {
            if let model, !model.isLoading {
                preferred(model)
                if model.account != nil { list(model) }
                Section {
                    ForEach(model.others, id: \.self) { tracker in other(tracker, model) }
                } header: {
                    Text("Other trackers · edited by hand").listNote()
                } footer: {
                    Text("Edit these on a title’s tracking sheet. Sign-ins are kept in the Keychain of this device; passwords are never kept.").listNote()
                }
                .themedRow()
            }
        }
        .themedList()
        .navigationTitle("Tracking")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            if model == nil { model = TrackingModel(tracking: services.tracking) }
            await model?.load()
        }
        .onChange(of: services.tracking.sync.isRunning) { Task { await model?.load() } }
        .modifier(TrackerSignInFlow(tracker: $connecting) { tracker in
            Task {
                await model?.load()
                if switchAfter == tracker {
                    switchAfter = nil
                    switching = tracker
                } else if tracker == model?.preferred {
                    showsProgress = true
                }
            }
        })
        .sheet(isPresented: $showsChoices) { if let model { TrackerChoiceSheet(model: model, onPick: pick).onSheet() } }
        .sheet(isPresented: $showsProgress) { SyncProgressSheet().onSheet() }
        .alert("Sign out of \(signingOut?.displayName ?? "")?", isPresented: Binding(get: { signingOut != nil }, set: { if !$0 { signingOut = nil } })) {
            Button("Sign out", role: .destructive) { if let tracker = signingOut { Task { await model?.signOut(tracker) } } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Comicly forgets the sign-in on this device. Your list on \(signingOut?.displayName ?? "") stays as it is.")
        }
        .alert("Make \(switching?.displayName ?? "") your preferred tracker?", isPresented: Binding(get: { switching != nil }, set: { if !$0 { switching = nil } })) {
            Button("Switch to \(switching?.displayName ?? "")") {
                guard let tracker = switching else { return }
                Task {
                    await model?.switchTo(tracker)
                    if model?.didSwitch == true {
                        model?.didSwitch = false
                        showsProgress = true
                    }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            let new = switching?.displayName ?? ""
            if let model, model.account != nil {
                Text("Comicly will pull your \(new) lists into your library and send your reading there from now on. \(model.preferred.displayName) stays connected, but only updates when you edit it by hand. Nothing is deleted on either tracker.")
            } else {
                Text("Comicly will pull your \(new) lists into your library and send your reading there from now on. Nothing is deleted on either tracker.")
            }
        }
        .fileMover(isPresented: Binding(get: { model?.backup != nil }, set: { if !$0 { model?.backup = nil } }), file: model?.backup) { _ in model?.backup = nil }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }), title: "Tracking")
    }

    func pick(_ tracker: Tracker) {
        showsChoices = false
        guard let model else { return }
        if model.accounts[tracker] != nil, !model.tokenLost.contains(tracker) {
            switching = tracker
        } else {
            switchAfter = tracker
            connecting = tracker
        }
    }

    @ViewBuilder
    func preferred(_ model: TrackingModel) -> some View {
        let sync = services.tracking.sync
        Section {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(model.preferred.displayName).font(.headline).foregroundStyle(palette.label)
                    Text(model.account.map { model.signInNeeded ? String(localized: "\($0.name) · the sign-in stopped working") : String(localized: "Signed in as \($0.name)") } ?? String(localized: "Not connected"))
                        .font(.footnote)
                        .foregroundStyle(model.signInNeeded ? palette.danger : palette.secondaryLabel)
                }
                Spacer()
                if services.tracking.signIn.busy == model.preferred {
                    ProgressView()
                } else if model.account == nil {
                    small("Connect") { connecting = model.preferred }.accessibilityIdentifier("tracking.connect")
                } else if model.signInNeeded {
                    small("Sign in again") { connecting = model.preferred }
                }
            }
            if model.account != nil {
                Button { services.tracking.startSync(force: true) } label: {
                    HStack {
                        Text(sync.isRunning ? "Syncing…" : "Sync now").foregroundStyle(sync.isRunning ? palette.secondaryLabel : palette.accentText)
                        Spacer()
                        if sync.isRunning { ProgressView() }
                    }
                }
                .disabled(sync.isRunning)
            }
            Button("Change the preferred tracker") { showsChoices = true }.foregroundStyle(palette.accentText)
            if model.account != nil { Button("Sign out", role: .destructive) { signingOut = model.preferred }.foregroundStyle(palette.danger) }
        } header: {
            Text("Preferred tracker").listNote()
        } footer: {
            // Without anything to say there is no footer: an empty one is a blank stop for VoiceOver.
            if sync.error != nil || sync.summary(model.preferred) != nil || sync.matching?.isRunning == true {
                VStack(alignment: .leading, spacing: 4) {
                    if let error = sync.error { Text("Last sync didn’t finish: \(error)").foregroundStyle(palette.danger) }
                    else if let summary = sync.summary(model.preferred) { Text(summary) }
                    if let matching = sync.matching, matching.isRunning {
                        Text("Finding sources for your \(model.preferred.displayName) titles: \(matching.done) of \(matching.total) checked, \(matching.linked) linked")
                    }
                }
                .listNote()
            }
        }
        .themedRow()
    }

    func list(_ model: TrackingModel) -> some View {
        let name = model.preferred.displayName
        return Section {
            Button { showsProgress = true } label: { RowLabel(title: "Sync progress", note: "The list, its folders and matching each title to a source") }.buttonStyle(.plain)
            NavigationLink(value: AppRoute.linkTitles) { RowLabel(title: "Link titles", note: LocalizedStringKey(linkText(model))) }
            NavigationLink(value: AppRoute.syncCenter) {
                RowLabel(title: "Sync center", note: LocalizedStringKey(model.queued == 0
                    ? String(localized: "Nothing waiting to be sent")
                    : String(localized: "\(counted(model.queued, .change)) waiting to be sent") + (model.queueError.map { ": \($0)" } ?? "")))
            }
            Button { Task { await model.backUp() } } label: {
                HStack {
                    RowLabel(title: "Back up my list", note: "Saves your whole \(name) list as a file you choose")
                    Spacer()
                    if model.isBackingUp { ProgressView() }
                }
            }
            .buttonStyle(.plain)
        } footer: {
            Text("Your \(name) list comes in on every sync. Titles join your library once they’re linked to a source. For linked titles, chapters you read, moves between tracker folders and removing them go back to \(name). Comicly keeps a copy of your list before every sync.").listNote()
        }
        .themedRow()
    }

    func linkText(_ model: TrackingModel) -> String {
        let name = model.preferred.displayName
        if model.listed == 0, model.removed == 0 { return String(localized: "Nothing on your \(name) list yet") }
        return switch (model.unlinked, model.removed) {
        case (0, 0): String(localized: "Every \(name) title has a source")
        case (let some, 0): plural(some, String(localized: "1 title needs a source"), String(localized: "\(some.formatted()) titles need a source"))
        case (0, let some): plural(some, String(localized: "1 title was removed on \(name)"), String(localized: "\(some.formatted()) titles were removed on \(name)"))
        case (let some, let gone): String(localized: "\(some) without a source · \(gone) removed on \(name)")
        }
    }

    func other(_ tracker: Tracker, _ model: TrackingModel) -> some View {
        let account = model.accounts[tracker], isLost = model.tokenLost.contains(tracker)
        return HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(tracker.displayName).foregroundStyle(palette.label)
                Text(account.map { isLost ? String(localized: "\($0.name) · the sign-in stopped working") : String(localized: "Signed in as \($0.name)") } ?? String(localized: "Not connected"))
                    .font(.footnote)
                    .foregroundStyle(isLost ? palette.danger : palette.secondaryLabel)
            }
            Spacer()
            if services.tracking.signIn.busy == tracker {
                ProgressView()
            } else if account == nil || isLost {
                small(isLost ? "Sign in again" : "Connect") { connecting = tracker }.accessibilityLabel("Connect \(tracker.displayName)")
            } else {
                small("Sign out") { signingOut = tracker }.accessibilityLabel("Sign out of \(tracker.displayName)")
            }
        }
    }

    func small(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View { SourceActionButton(title: title, busy: false, action: action) }
}

/// T13: which tracker syncs by itself.
struct TrackerChoiceSheet: View {
    let model: TrackingModel
    let onPick: (Tracker) -> Void
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(model.choices, id: \.self) { tracker in
                        Button { onPick(tracker) } label: {
                            HStack {
                                RowLabel(title: LocalizedStringKey(tracker.displayName), note: note(tracker))
                                Spacer()
                                if tracker == model.preferred { Image(systemName: "checkmark").foregroundStyle(palette.accentText) }
                            }
                        }
                        .disabled(tracker == model.preferred)
                    }
                } footer: {
                    Text("The preferred tracker syncs both ways. The others are edited by hand on a title’s tracking sheet.").listNote()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle("Preferred tracker")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }

    func note(_ tracker: Tracker) -> LocalizedStringKey {
        if tracker == model.preferred { return "Preferred now" }
        return model.accounts[tracker] == nil || model.tokenLost.contains(tracker) ? "Not connected · you’ll sign in first" : "Connected"
    }
}

/// O5: bringing in the preferred tracker's list.
struct SyncProgressSheet: View {
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette

    var body: some View {
        NavigationStack {
            ScrollView { SyncProgressView().padding(20) }
                .themedBackground()
                .navigationTitle("Sync progress")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}

struct SyncProgressView: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var model: SyncProgressModel?

    var body: some View {
        let sync = services.tracking.sync, overview = model?.overview
        let name = (overview?.tracker ?? .aniList).displayName
        VStack(alignment: .leading, spacing: 18) {
            Text("Your lists become library folders. Each title is matched to your preferred source first, then your other sources.").font(.subheadline).foregroundStyle(palette.secondaryLabel)
            if let overview {
                step("Lists pulled", overview.pulled ? counted(Int(overview.total), .title) : String(localized: "Pulling…"), isDone: overview.pulled)
                step("Folders created", overview.folders > 0 ? "\(overview.folders)" : "", isDone: overview.pulled)
                step("Matching to sources", matching(overview, sync), isDone: overview.pulled && sync.matching?.isRunning != true && !sync.isRunning)
                HStack(spacing: 12) {
                    tile("Linked", overview.linked)
                    tile("Need a look", overview.needALook)
                    tile("Waiting", overview.waiting)
                }
            }
            if let error = sync.error, overview?.pulled != true { Text("Comicly couldn’t read your \(name) list. \(error)").foregroundStyle(palette.danger) }
            else if overview?.pulled != true { Text("Reading your \(name) list and saving a backup first…").font(.footnote).foregroundStyle(palette.secondaryLabel) }
            else { Text("Titles without a sure match wait in Settings › Tracking › Link titles.").font(.footnote).foregroundStyle(palette.secondaryLabel) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .task {
            if model == nil { model = SyncProgressModel(tracking: services.tracking) }
            await model?.load()
        }
        .onChange(of: sync.isRunning) { Task { await model?.load() } }
    }

    func matching(_ overview: TrackerOverview, _ sync: SyncState) -> String {
        if let matching = sync.matching, matching.isRunning { return "\(matching.done) / \(matching.total)" }
        return overview.pulled ? "\(overview.linked) / \(overview.total)" : ""
    }

    func step(_ title: LocalizedStringKey, _ value: String, isDone: Bool) -> some View {
        HStack(spacing: 12) {
            if isDone { Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.accentText).accessibilityLabel("Done") } else { ProgressView().frame(width: 20) }
            Text(title).foregroundStyle(palette.label)
            Spacer()
            Text(value).monospacedDigit().foregroundStyle(palette.secondaryLabel)
        }
    }

    func tile(_ title: LocalizedStringKey, _ value: UInt32) -> some View {
        VStack(spacing: 4) {
            Text(value, format: .number).font(.title2.weight(.bold).monospacedDigit()).foregroundStyle(palette.label)
            Text(title).font(.footnote).foregroundStyle(palette.secondaryLabel)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 14)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

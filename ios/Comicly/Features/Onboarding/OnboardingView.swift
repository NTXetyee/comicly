import SwiftUI

/// Full-screen onboarding: one page per pending step, with progress dots, Back and Skip/Later.
struct OnboardingView: View {
    @Environment(OnboardingModel.self) var model
    @Environment(\.palette) var palette

    var body: some View {
        NavigationStack {
            Group {
                switch model.current {
                case .welcome: WelcomeStep()
                case .tracker: TrackerStep()
                case .sources: SourcesStep()
                case .upscaling: UpscalingStep()
                case nil: Color.clear
                }
            }
            .themedBackground()
            .toolbar {
                if model.canGoBack {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {
                            model.back()
                        } label: {
                            Label("Back", systemImage: "chevron.left")
                        }
                    }
                }
                ToolbarItem(placement: .principal) {
                    StepDots(count: model.steps.count, index: model.index)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(model.current == .welcome ? "Skip" : "Later") {
                        Task { await model.advance() }
                    }
                    .foregroundStyle(palette.accentText)
                    .accessibilityIdentifier("onboarding.skip")
                }
            }
            .navigationBarTitleDisplayMode(.inline)
        }
        .interactiveDismissDisabled()
    }
}

/// Progress dots; the current step is a wider lime capsule.
struct StepDots: View {
    let count: Int
    let index: Int
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 6) {
            ForEach(0..<count, id: \.self) { i in
                Capsule()
                    .fill(i == index ? palette.accent : palette.tertiaryLabel)
                    .frame(width: i == index ? 22 : 7, height: 7)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Step \(index + 1) of \(count)")
    }
}

/// Shared page layout: hero, title, message and details scroll; actions stay pinned at the bottom.
struct OnboardingPage<Hero: View, Details: View, Actions: View>: View {
    let title: LocalizedStringKey
    let message: LocalizedStringKey
    @ViewBuilder var hero: Hero
    @ViewBuilder var details: Details
    @ViewBuilder var actions: Actions
    @Environment(\.palette) var palette

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    hero
                    Text(title)
                        .font(.largeTitle.weight(.bold))
                        .foregroundStyle(palette.label)
                        .accessibilityAddTraits(.isHeader)
                    Text(message)
                        .font(.body)
                        .foregroundStyle(palette.secondaryLabel)
                    details
                        .padding(.top, 8)
                }
                .padding(.horizontal, 24)
                .padding(.top, 8)
                .frame(maxWidth: 560, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            VStack(spacing: 10) { actions }
                .padding(.horizontal, 24)
                .padding(.vertical, 16)
                .frame(maxWidth: 560)
        }
    }
}

/// Full-width capsule variants used on onboarding pages.
struct WideButtonLabel: View {
    let title: LocalizedStringKey
    var primary = true
    @Environment(\.palette) var palette

    var body: some View {
        Text(title)
            .font(.headline)
            .foregroundStyle(primary ? palette.onAccent : palette.label)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(primary ? palette.accent : palette.fill, in: Capsule())
            .overlay {
                if !primary { Capsule().strokeBorder(palette.separator) }
            }
            .contentShape(Capsule())
    }
}

// MARK: O1 Welcome

struct WelcomeStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(AppServices.self) var services
    @State var imports = false
    @Environment(\.palette) var palette

    var body: some View {
        OnboardingPage(
            title: "Welcome to Comicly",
            message: "A fast reader for manga, manhwa, manhua and webtoons that keeps your tracker up to date — and doesn’t mind you using other apps too."
        ) {
            Image("AppLogo")
                .resizable()
                .frame(width: 88, height: 88)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .accessibilityHidden(true)
        } details: {
            VStack(alignment: .leading, spacing: 16) {
                Feature(systemImage: "dot.radiowaves.left.and.right", title: "Your tracker is the hub", text: "Pick one tracker. Lists come in, progress goes out.")
                Feature(systemImage: "sparkles", title: "Sharper pages on device", text: "Optional AI upscaling, done on this device.")
                if Edition.hasSources {
                    Feature(systemImage: "puzzlepiece.extension", title: "Bring your own sources", text: "Add any Aidoku-compatible source list or source file. Comicly includes none.")
                } else {
                    Feature(systemImage: "server.rack", title: "Your files and your server", text: "Open CBZ, EPUB and PDF files, or read from a Komga server.")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } actions: {
            Button {
                Task { await model.advance() }
            } label: {
                WideButtonLabel(title: "Get started")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("onboarding.getStarted")
            TextLinkButton("Import a backup") { imports = true }.accessibilityIdentifier("onboarding.import")
        }
        .sheet(isPresented: $imports) {
            NavigationStack {
                List { Section { ImportPanel(importer: services.importer) }.themedRow() }
                    .themedList()
                    .navigationTitle("Import a backup")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { imports = false }.disabled(services.importer.isWorking) } }
            }
            .interactiveDismissDisabled(services.importer.isWorking)
            .onSheet()
        }
    }
}

struct Feature: View {
    let systemImage: String
    let title: LocalizedStringKey
    let text: LocalizedStringKey
    @Environment(\.palette) var palette

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: systemImage)
                .font(.title3)
                .foregroundStyle(palette.accentText)
                .frame(width: 28)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.headline).foregroundStyle(palette.label)
                Text(text).font(.subheadline).foregroundStyle(palette.secondaryLabel)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

// MARK: O2 Tracker

/// O2: which tracker syncs by itself. Signing in brings its lists over (O5).
struct TrackerStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var tracking: TrackingModel?
    @State var picked = Tracker.aniList
    @State var connecting: Tracker?
    @State var isConnected = false
    @State var errorMessage: String?

    var body: some View {
        OnboardingPage(
            title: isConnected ? "Bringing in your \(picked.displayName)" : "Pick your preferred tracker",
            message: isConnected ? "" : "Changes you make there show up here. Chapters you read and titles you add go there. Other trackers can still be edited by hand."
        ) {
            EmptyView()
        } details: {
            if isConnected {
                SyncProgressView()
            } else {
                VStack(spacing: 10) {
                    ForEach(Tracker.offered, id: \.self) { tracker in
                        Button { picked = tracker } label: {
                            SourceOption(systemImage: "arrow.triangle.2.circlepath", title: LocalizedStringKey(tracker.displayName), detail: note(tracker), selected: picked == tracker)
                        }
                        .buttonStyle(.plain)
                    }
                    Text("The trackers you don’t pick are edited by hand from a title’s tracking sheet. Connect them in Settings › Tracking.")
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        } actions: {
            Button {
                if isConnected { Task { await model.advance() } } else { connecting = picked }
            } label: {
                WideButtonLabel(title: isConnected ? "Continue" : "Continue with \(picked.displayName)")
            }
            .buttonStyle(.plain)
            .disabled(services.tracking.signIn.busy != nil)
            .accessibilityIdentifier("onboarding.connect")
            if isConnected { Text("The rest continues in the background.").font(.footnote).foregroundStyle(palette.secondaryLabel) }
        }
        .task {
            tracking = TrackingModel(tracking: services.tracking)
            await tracking?.load()
        }
        .modifier(TrackerSignInFlow(tracker: $connecting) { tracker in
            Task {
                if tracking?.preferred != tracker { await tracking?.switchTo(tracker) }
                if let message = tracking?.errorMessage { errorMessage = message } else { isConnected = true }
            }
        })
        .errorAlert($errorMessage)
    }

    func note(_ tracker: Tracker) -> LocalizedStringKey {
        switch tracker {
        case .kitsu: "Signs in with your Kitsu email and password."
        case .mangaUpdates: "Signs in with your MangaUpdates username and password. Its lists have no covers."
        default: "Signs in on \(tracker.displayName)’s page."
        }
    }
}

// MARK: O6 Upscaling

/// O6: what this device can do, and whether pages are upscaled while reading.
struct UpscalingStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var isOn = false

    var body: some View {
        let status = services.upscaler.status
        OnboardingPage(
            title: "Sharper pages, if you want them",
            message: "Comicly can upscale pages on this device while you read, on whichever of its chips is faster. You can also turn it on for one title, from the reader’s settings."
        ) {
            EmptyView()
        } details: {
            VStack(spacing: 14) {
                VStack(spacing: 12) { DeviceRows(status: status) }.padding(14).background(palette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                if status.available {
                    Toggle(isOn: $isOn) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Upscale while reading").foregroundStyle(palette.label)
                            if let slow = status.slow(.animeVideoV3) { Text(slow.text).font(.footnote).foregroundStyle(palette.danger) }
                        }
                    }
                    .accentToggle()
                    .padding(14)
                    .background(palette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
            }
        } actions: {
            Button {
                Task {
                    let on = isOn
                    try? await services.client.run { core in
                        var settings = try core.upscaleSettings()
                        settings.whileReading = on
                        try core.setUpscaleSettings(settings: settings)
                    }
                    await model.advance()
                }
            } label: {
                WideButtonLabel(title: "Continue")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("onboarding.finish")
        }
        .task { await services.upscaler.ensureProbed() }
    }
}

// MARK: O4 Sources

/// O4. Comicly ships with no sources (owner decision #21): add a list by URL or install a
/// source file (.aix). Sources from lists the user added can be installed right here.
struct SourcesStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var browse: BrowseModel?
    @State var lists: [SourceList] = []
    @State var isAddingList = false
    @State var listURL = ""
    @State var isImporting = false
    @State var installedFromFile: String?
    @State var errorMessage: String?

    var body: some View {
        OnboardingPage(
            title: "Add where to read from",
            message: "Comicly doesn’t include any sources. Add a source list, then install the sources you want."
        ) {
            EmptyView()
        } details: {
            VStack(spacing: 10) {
                Button {
                    listURL = ""
                    isAddingList = true
                } label: {
                    SourceOption(systemImage: "link", title: "Add a list by URL", detail: "Any Aidoku-compatible source list", selected: false)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("onboarding.addList")

                Button {
                    isImporting = true
                } label: {
                    SourceOption(systemImage: "doc.badge.plus", title: "Install source files", detail: ".aix files from the Files app", selected: false)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("onboarding.installFile")

                if let installedFromFile {
                    Label(installedFromFile, systemImage: "checkmark.circle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.accentText)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                ForEach(lists) { list in
                    Text(list.name)
                        .font(.headline)
                        .foregroundStyle(palette.label)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.top, 8)
                    ForEach(sources(in: list)) { source in
                        HStack(spacing: 12) {
                            SourceIcon(source: source, size: 30)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(source.name).font(.headline).foregroundStyle(palette.label)
                                Text(source.lang == "multi" ? String(localized: "Multi-language") : source.lang.uppercased())
                                    .font(.footnote)
                                    .foregroundStyle(palette.secondaryLabel)
                            }
                            Spacer()
                            if source.installed {
                                Label("Installed", systemImage: "checkmark")
                                    .font(.footnote.weight(.semibold))
                                    .foregroundStyle(palette.accentText)
                            } else {
                                SourceActionButton(title: "Install", busy: browse?.busy.contains(source.id) == true) {
                                    Task { await browse?.install(source) }
                                }
                            }
                        }
                        .padding(12)
                        .background(palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                }
            }
        } actions: {
            Button {
                Task { await model.advance() }
            } label: {
                WideButtonLabel(title: "Continue")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("onboarding.continue")
        }
        .task(id: app.sourcesRevision) { await load() }
        .alert("Add a source list", isPresented: $isAddingList) {
            TextField("https://…", text: $listURL)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
            Button("Add") { Task { await addList() } }
            Button("Cancel", role: .cancel) {}
        }
        .fileImporter(isPresented: $isImporting, allowedContentTypes: SourcePackage.contentTypes, allowsMultipleSelection: true) { result in
            Task { await installFiles(result) }
        }
        .errorAlert($errorMessage)
    }

    func load() async {
        if browse == nil { browse = BrowseModel(client: app.client) }
        await browse?.load()
        if let message = browse?.errorMessage {
            errorMessage = message
            browse?.errorMessage = nil
        }
        lists = (try? await app.client?.sourceLists()) ?? []
    }

    func sources(in list: SourceList) -> [SourceInfo] {
        (browse?.available ?? []).filter { $0.listUrl == list.url }
    }

    func addList() async {
        guard let client = app.client else { return }
        do {
            try await client.addSourceList(url: listURL.trimmingCharacters(in: .whitespacesAndNewlines))
            await load()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func installFiles(_ result: Result<[URL], any Error>) async {
        guard let client = app.client else { return }
        do {
            let urls = try result.get()
            let summary = await SourcePackage.installAll(urls, client: client)
            installedFromFile = summary.message
            await load()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

struct SourceOption: View {
    let systemImage: String
    let title: LocalizedStringKey
    let detail: LocalizedStringKey
    let selected: Bool
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.title3)
                .foregroundStyle(palette.accentText)
                .frame(width: 30)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.headline).foregroundStyle(palette.label)
                Text(detail).font(.footnote).foregroundStyle(palette.secondaryLabel)
            }
            Spacer()
            if selected {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(palette.accent)
                    .accessibilityHidden(true)
            }
        }
        .padding(14)
        .background(palette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(selected ? palette.accent : palette.separator, lineWidth: selected ? 1.5 : 1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

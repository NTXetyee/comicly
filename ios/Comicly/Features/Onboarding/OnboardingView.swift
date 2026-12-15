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
                case .sources: SourcesStep()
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
    @Environment(\.palette) var palette
    @State var upcoming: Upcoming?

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
                Feature(systemImage: "sparkles", title: "Sharper pages on device", text: "Optional AI upscaling on your Neural Engine or GPU.")
                Feature(systemImage: "puzzlepiece.extension", title: "Bring your own sources", text: "Aidoku-compatible source lists, starting with MangaDex.")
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
            Button {
                upcoming = .backups
            } label: {
                WideButtonLabel(title: "Import a backup", primary: false)
            }
            .buttonStyle(.plain)
            Text("Mihon, Tachiyomi, Aidoku, Paperback or Comicly backups")
                .font(.footnote)
                .foregroundStyle(palette.secondaryLabel)
                .multilineTextAlignment(.center)
        }
        .sheet(item: $upcoming) { ComingSoonSheet(upcoming: $0) }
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

// MARK: O4 Sources

/// O4. The official list's sources with Install buttons, plus adding a list by URL.
struct SourcesStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var browse: BrowseModel?
    @State var lists: [SourceList] = []
    @State var isAddingList = false
    @State var listURL = ""
    @State var errorMessage: String?

    var body: some View {
        OnboardingPage(
            title: "Add where to read from",
            message: "Comicly doesn’t include any sources. Add a source list, then install the sources you want."
        ) {
            EmptyView()
        } details: {
            VStack(spacing: 10) {
                ForEach(lists) { list in
                    SourceOption(systemImage: "list.bullet.rectangle", title: LocalizedStringKey(list.name), detail: LocalizedStringKey(listDetail(list)), selected: true)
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
                                .accessibilityIdentifier("onboarding.install.\(source.id)")
                            }
                        }
                        .padding(12)
                        .background(palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .padding(.leading, 20)
                    }
                }
                Button {
                    listURL = ""
                    isAddingList = true
                } label: {
                    SourceOption(systemImage: "link", title: "Add a list by URL", detail: "Any Aidoku-compatible source list", selected: false)
                }
                .buttonStyle(.plain)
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

    /// Sources from `list`, newest first by the core's order.
    func sources(in list: SourceList) -> [SourceInfo] {
        (browse?.available ?? []).filter { $0.listUrl == list.url }
    }

    func listDetail(_ list: SourceList) -> String {
        if let error = list.error { return error }
        return list.sourceCount == 1 ? String(localized: "1 source") : String(localized: "\(Int(list.sourceCount)) sources")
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

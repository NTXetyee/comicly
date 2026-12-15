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
                Feature(systemImage: "puzzlepiece.extension", title: "Bring your own sources", text: "Aidoku-compatible source lists, starting with Comix.")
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

/// STUB(core 0.2.0): shows what the step will offer. Source lists and installs need the Phase B
/// source API, so the rows are previews and only Continue / Later work.
struct SourcesStep: View {
    @Environment(OnboardingModel.self) var model
    @Environment(\.palette) var palette

    var body: some View {
        OnboardingPage(
            title: "Add where to read from",
            message: "Comicly doesn’t include any sources. Add a source list, then install the sources you want."
        ) {
            EmptyView()
        } details: {
            VStack(spacing: 10) {
                Label("Preview — sources arrive in the next update", systemImage: "hammer")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(palette.onAccent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(palette.accent, in: Capsule())
                    .frame(maxWidth: .infinity, alignment: .leading)
                SourceOption(systemImage: "list.bullet.rectangle", title: "Comicly Official", detail: "Maintained by the Comicly project · includes Comix", selected: true)
                SourceOption(systemImage: "link", title: "Add a list by URL", detail: "Any Aidoku-compatible source list", selected: false)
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
        .opacity(0.7)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityHint("Not available yet")
    }
}

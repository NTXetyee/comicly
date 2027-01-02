import SwiftUI

// MARK: Buttons

/// Lime capsule with dark text (filled primary action).
struct PrimaryButtonStyle: ButtonStyle {
    @Environment(\.palette) var palette

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundStyle(palette.onAccent)
            .padding(.horizontal, 22)
            .padding(.vertical, 13)
            .frame(minHeight: 44)
            .background(palette.accent.opacity(configuration.isPressed ? 0.8 : 1), in: Capsule())
            .contentShape(Capsule())
    }
}

/// Neutral capsule (secondary action). Liquid Glass on iOS 26.
struct SecondaryButton: View {
    let title: LocalizedStringKey
    let action: () -> Void
    @Environment(\.palette) var palette

    init(_ title: LocalizedStringKey, action: @escaping () -> Void) {
        self.title = title
        self.action = action
    }

    var body: some View {
        if #available(iOS 26, *) {
            Button(action: action) {
                Text(title).font(.headline).foregroundStyle(palette.label)
                    .padding(.horizontal, 8).padding(.vertical, 4)
            }
            .buttonStyle(.glass)
        } else {
            Button(action: action) {
                Text(title)
                    .font(.headline)
                    .foregroundStyle(palette.label)
                    .padding(.horizontal, 22)
                    .padding(.vertical, 12)
                    .frame(minHeight: 44)
                    .background(palette.fill, in: Capsule())
                    .overlay(Capsule().strokeBorder(palette.separator))
            }
            .buttonStyle(.plain)
        }
    }
}

// MARK: Empty state

/// Centered icon, title, text and up to three actions (L12 style).
struct EmptyStateView<Actions: View>: View {
    let systemImage: String
    let title: LocalizedStringKey
    let message: LocalizedStringKey
    @ViewBuilder var actions: Actions
    @Environment(\.palette) var palette

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.system(size: 44, weight: .regular))
                .foregroundStyle(palette.secondaryLabel)
                .padding(.bottom, 6)
                .accessibilityHidden(true)
            Text(title)
                .font(.title3.weight(.bold))
                .foregroundStyle(palette.label)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(palette.secondaryLabel)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 520)
            VStack(spacing: 12) { actions }
                .padding(.top, 10)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 32)
        .frame(maxWidth: .infinity)
    }
}

extension EmptyStateView where Actions == EmptyView {
    init(systemImage: String, title: LocalizedStringKey, message: LocalizedStringKey) {
        self.init(systemImage: systemImage, title: title, message: message) { EmptyView() }
    }
}

/// A text-only accent action ("Import a backup").
struct TextLinkButton: View {
    let title: LocalizedStringKey
    let action: () -> Void
    @Environment(\.palette) var palette

    init(_ title: LocalizedStringKey, action: @escaping () -> Void) {
        self.title = title
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(palette.accentText)
                .frame(minHeight: 44)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

// MARK: Lists

extension View {
    /// Grouped list on the themed background.
    func themedList() -> some View {
        modifier(ThemedListModifier())
    }

    /// Row background for grouped lists.
    func themedRow() -> some View {
        modifier(ThemedRowModifier())
    }

    /// The text above and below a list's sections. The system's own gray is too faint on the themed background.
    func listNote() -> some View {
        modifier(ListNoteModifier())
    }

    /// Toggles use the lime fill in every theme.
    func accentToggle() -> some View {
        modifier(AccentToggleModifier())
    }

    /// For what a sheet or popover shows: the colors that stand out from the page behind it.
    func onSheet() -> some View {
        transformEnvironment(\.palette) { $0 = $0.raised }
    }

    /// Screen background for non-list screens.
    func themedBackground() -> some View {
        modifier(ThemedBackgroundModifier())
    }
}

private struct ThemedListModifier: ViewModifier {
    @Environment(\.palette) var palette
    func body(content: Content) -> some View {
        content
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .background(palette.background)
    }
}

/// A list's section with a title in the theme's gray. Lists use this one instead of `Section("…")`.
struct ListSection<Content: View>: View {
    let title: Text
    let content: Content

    init(_ title: LocalizedStringKey, @ViewBuilder content: () -> Content) {
        self.title = Text(title)
        self.content = content()
    }

    init(verbatim title: String, @ViewBuilder content: () -> Content) {
        self.title = Text(title)
        self.content = content()
    }

    var body: some View {
        Section { content } header: { title.listNote() }
    }
}

private struct ListNoteModifier: ViewModifier {
    @Environment(\.palette) var palette
    func body(content: Content) -> some View {
        content.foregroundStyle(palette.secondaryLabel)
    }
}

private struct ThemedRowModifier: ViewModifier {
    @Environment(\.palette) var palette
    func body(content: Content) -> some View {
        content
            .listRowBackground(palette.surface)
            .listRowSeparatorTint(palette.separator)
    }
}

private struct AccentToggleModifier: ViewModifier {
    @Environment(\.palette) var palette
    func body(content: Content) -> some View {
        content.tint(palette.accent)
    }
}

private struct ThemedBackgroundModifier: ViewModifier {
    @Environment(\.palette) var palette
    func body(content: Content) -> some View {
        content.background(palette.background.ignoresSafeArea())
    }
}

/// Rounded colored tile with a white SF Symbol (Settings rows).
struct IconTile: View {
    let systemImage: String
    let color: Color
    @ScaledMetric(relativeTo: .body) var size: CGFloat = 30

    var body: some View {
        Image(systemName: systemImage)
            .font(.system(size: size * 0.52, weight: .semibold))
            .foregroundStyle(SettingsTint.glyph)
            .frame(width: size, height: size)
            .background(color, in: RoundedRectangle(cornerRadius: size * 0.26, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Small rounded count badge (lime fill, dark text).
struct CountBadge: View {
    let count: Int
    var selected = false
    @Environment(\.palette) var palette

    var body: some View {
        Text(count, format: .number)
            .font(.caption.weight(.semibold).monospacedDigit())
            .foregroundStyle(selected ? palette.accent : palette.secondaryLabel)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(selected ? palette.onAccent.opacity(0.85) : palette.fillSecondary, in: Capsule())
    }
}

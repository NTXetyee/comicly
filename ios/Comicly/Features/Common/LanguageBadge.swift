import SwiftUI

/// The language of a title as a small badge, "TR". Nothing when it isn't known.
struct LanguageBadge: View {
    let sourceID: String
    let key: String
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        if let code = app.languages.code(sourceID: sourceID, key: key) {
            Text(LanguageLabels.short(code))
                .font(.caption2.weight(.semibold))
                .foregroundStyle(palette.label)
                .lineLimit(1)
                .fixedSize()
                .padding(.horizontal, 5)
                .padding(.vertical, 2)
                .background(palette.surfaceRaised, in: RoundedRectangle(cornerRadius: 5, style: .continuous))
                .accessibilityLabel(LanguageLabels.name(code))
        }
    }
}

/// The second line of a row, with the title's language before it.
struct LanguageLine<Content: View>: View {
    let sourceID: String
    let key: String
    @ViewBuilder var content: Content

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            LanguageBadge(sourceID: sourceID, key: key)
            content
        }
    }
}

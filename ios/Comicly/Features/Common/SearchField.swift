import SwiftUI

extension View {
    /// A search field that is there without a tap. An iPad would fold it into a button beside the tabs.
    func searchField(_ text: Binding<String>, prompt: Text) -> some View { modifier(SearchField(text: text, prompt: prompt)) }
}

private struct SearchField: ViewModifier {
    @Binding var text: String
    let prompt: Text
    @Environment(\.horizontalSizeClass) var sizeClass

    func body(content: Content) -> some View {
        content.searchable(text: $text, placement: sizeClass == .regular ? .navigationBarDrawer(displayMode: .always) : .automatic, prompt: prompt)
    }
}

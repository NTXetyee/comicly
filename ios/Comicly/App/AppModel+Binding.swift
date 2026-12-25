import SwiftUI

extension AppModel {
    /// Two-way binding to one settings field.
    func binding<Value: Sendable>(
        _ get: @escaping @Sendable (Preferences) -> Value,
        _ set: @escaping @Sendable (inout Preferences, Value) -> Void
    ) -> Binding<Value> {
        Binding(
            get: { get(self.preferences) },
            set: { value in self.edit { set(&$0, value) } }
        )
    }
}

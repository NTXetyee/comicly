import Foundation
import Observation

/// Creates, renames and deletes custom folders through the core and surfaces `CoreError`
/// messages. Validation (blank, duplicate, locked) is the core's job; this only reports it.
@MainActor
@Observable
final class FolderEditorModel {
    /// Message for the error alert; nil when there's nothing to show.
    var errorMessage: String?

    private let app: AppModel

    init(app: AppModel) {
        self.app = app
    }

    @discardableResult
    func create(name: String) async -> Bool {
        await perform { try await $0.createFolder(name: name) }
    }

    @discardableResult
    func rename(_ folder: FolderItem, to name: String) async -> Bool {
        await perform { try await $0.renameFolder(id: folder.id, name: name) }
    }

    @discardableResult
    func delete(_ folder: FolderItem) async -> Bool {
        await perform { try await $0.deleteFolder(id: folder.id) }
    }

    private func perform(_ operation: (CoreClient) async throws -> Void) async -> Bool {
        guard let client = app.client else { return false }
        do {
            try await operation(client)
            // The FoldersChanged event refreshes too; reloading here keeps the list in step.
            await app.handle(.foldersChanged)
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    /// "6 tracker folders · 2 custom"
    static func summary(trackerCount: Int, customCount: Int) -> String {
        String(localized: "\(trackerCount) tracker folders · \(customCount) custom")
    }
}

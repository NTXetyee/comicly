import Foundation
import Observation

/// Loads the titles of one folder (nil = All) from the core.
@MainActor
@Observable
final class LibraryModel {
    enum State: Equatable {
        case loading
        case empty
        case titles([LibraryEntry])
        case failed(String)
    }

    private(set) var state: State = .loading
    var selectedFolderID: Int64?

    private let client: CoreClient?

    init(client: CoreClient?, folderID: Int64? = nil) {
        self.client = client
        self.selectedFolderID = folderID
    }

    func load() async {
        guard let client else {
            state = .empty
            return
        }
        do {
            let items = try await client.library(folderID: selectedFolderID)
            state = items.isEmpty ? .empty : .titles(items)
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    /// Picks a folder from the pill row and reloads.
    func select(folderID: Int64?) async {
        selectedFolderID = folderID
        await load()
    }

    /// The selected folder still exists; otherwise fall back to All.
    func validateSelection(against folders: [FolderItem]) async {
        if let id = selectedFolderID, !folders.contains(where: { $0.id == id }) {
            await select(folderID: nil)
        }
    }

    /// "Reading · 3 titles" style status line under the title.
    static func statusLine(folder: FolderItem?, count: Int) -> String {
        let name = folder?.name ?? String(localized: "All")
        let titles = count == 1 ? String(localized: "1 title") : String(localized: "\(count) titles")
        return "\(name) · \(titles)"
    }
}

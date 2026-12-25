import Foundation
import Observation

/// Runs library refreshes, one at a time: the preferred tracker's pull and the source check together.
/// Which titles are checked and what counts as new are the core's rules.
@MainActor
@Observable
final class LibraryRefresher {
    private(set) var isRunning = false
    /// "Checked 12 titles at 21:41: 3 new chapters."
    private(set) var status: String?

    @ObservationIgnored private let client: CoreClient?
    /// Pulls the preferred tracker; `force` skips the core's "not again so soon" rule.
    @ObservationIgnored var pullTracker: (_ force: Bool) async -> Void = { _ in }
    /// The app's own check for "Only on Wi-Fi" (the core can't see the network).
    @ObservationIgnored var networkAllowed: () -> Bool = { true }
    /// Whether the user is looking at the app: then a manual refresh needs no notification.
    @ObservationIgnored var appInFront: () -> Bool = { true }
    /// Posts the "New chapters" notification.
    @ObservationIgnored var notify: (_ text: String) -> Void = { _ in }

    init(client: CoreClient?) { self.client = client }

    /// Pull to refresh, or (`automatic`) the refresh when the app opens. Ignored while one runs.
    func refresh(automatic: Bool = false) async {
        guard let client, !isRunning else { return }
        isRunning = true
        defer { isRunning = false }
        let pull = Task { await pullTracker(!automatic) }
        let settings = try? await client.preferences()
        if automatic, settings?.refreshWifiOnly == true, !networkAllowed() {
            status = String(localized: "Not checked for new chapters: this isn’t Wi-Fi.")
        } else {
            do {
                let result = try await client.run { try $0.refreshLibrary() }
                if result.newChapters > 0, settings?.notifyNewChapters != false, automatic || !appInFront() { notify(Self.notificationText(result)) }
                status = Self.text(result, at: Date())
            } catch {
                status = String(localized: "Couldn’t check for new chapters. \(error.localizedDescription)")
            }
        }
        await pull.value
    }

    /// nil when there is nothing to say: an empty library says so itself.
    nonisolated static func text(_ result: LibraryRefreshResult, at date: Date) -> String? {
        let time = date.formatted(date: .omitted, time: .shortened)
        let checked = Int(result.checked), failed = Int(result.failed), found = Int(result.newChapters)
        if checked == 0, failed == 0 {
            return result.skipped == 0 ? nil : String(localized: "Nothing checked at \(time): Settings › Library skips every title.")
        }
        let news = found == 0 ? String(localized: "no new chapters") : counted(found, "new chapter", "new chapters")
        let text = String(localized: "Checked \(counted(checked, "title", "titles")) at \(time): \(news).")
        return failed == 0 ? text : "\(text) \(counted(failed, "title", "titles")) couldn’t be checked."
    }

    /// "3 new chapters of Ashen Crown and 2 more."
    nonisolated static func notificationText(_ result: LibraryRefreshResult) -> String {
        let what = counted(Int(result.newChapters), "new chapter", "new chapters")
        let titles = result.updatedTitles
        return switch titles.count {
        case 0: "\(what)."
        case 1: String(localized: "\(what) of \(titles[0]).")
        case 2: String(localized: "\(what) of \(titles[0]) and \(titles[1]).")
        default: String(localized: "\(what) of \(titles[0]) and \(titles.count - 1) more.")
        }
    }
}

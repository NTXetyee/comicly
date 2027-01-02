import Foundation

/// Follows the core's events for as long as it is kept: a model holds one, and it ends with the model.
final class Follower: Sendable {
    private let task: Task<Void, Never>

    @MainActor
    init(_ client: CoreClient?, _ handle: @escaping @MainActor (CoreEvent) async -> Void) {
        let events = client?.events()
        task = Task { @MainActor in
            guard let events else { return }
            for await event in events { await handle(event) }
        }
    }

    deinit { task.cancel() }
}

/// Runs one reload at a time. Requests that come in while it runs lead to one more, not one each.
@MainActor
final class Reloader {
    private var running: Task<Void, Never>?
    private var again = false
    private let work: @MainActor () async -> Void

    init(_ work: @escaping @MainActor () async -> Void) { self.work = work }

    func request() {
        if running != nil {
            again = true
            return
        }
        running = Task {
            repeat {
                again = false
                await work()
            } while again
            running = nil
        }
    }

    /// Reloads and waits until what was asked for is in.
    func reload() async {
        request()
        await running?.value
    }
}

extension Sequence {
    /// The first of each `id`, in order. Some sources list a chapter or title twice.
    func uniqued<ID: Hashable>(by id: (Element) -> ID) -> [Element] {
        var seen: Set<ID> = []
        return filter { seen.insert(id($0)).inserted }
    }
}

/// A title at a source, as a dictionary key.
struct TitleKey: Hashable, Sendable {
    let sourceID: String
    let key: String
}

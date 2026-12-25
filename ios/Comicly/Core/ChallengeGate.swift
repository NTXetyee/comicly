import Foundation

/// What the in-app browser (B6) read after a check: its cookies for the address and its user agent.
struct WebSessionData: Hashable, Sendable {
    let cookies: [String]
    let userAgent: String?
}

/// One browser check at a time (B6). Calls that hit a check while another call's check for the same
/// host is open wait for it and reuse its answer, so several challenged calls show the browser once.
/// The core judges whether the session works: the caller retries its call once afterwards.
actor ChallengeGate {
    typealias Prompt = @Sendable (_ url: String) async -> WebSessionData?

    private struct Answer {
        let sequence: Int
        let session: WebSessionData?
    }

    /// Shows the browser at an address; nil when the user closed it. nil itself while no window is on screen.
    private var prompt: Prompt?
    private let store: @Sendable (String, WebSessionData) throws -> Void

    private var answers: [String: Answer] = [:]
    private var sequence = 0
    private var busy = false
    private var waiting: [CheckedContinuation<Void, Never>] = []

    init(store: @escaping @Sendable (String, WebSessionData) throws -> Void) {
        self.store = store
    }

    func setPrompt(_ prompt: Prompt?) { self.prompt = prompt }

    /// The session that passed, or nil when the user closed the browser.
    func pass(_ url: String) async -> WebSessionData? {
        let host = Self.host(of: url)
        let asked = sequence
        await enter()
        defer { leave() }
        // Another call's check for this host finished while this one waited: same answer.
        if let answer = answers[host], answer.sequence > asked { return answer.session }
        guard let prompt else { return nil }
        let session = await prompt(url)
        if let session { try? store(url, session) }
        sequence += 1
        answers[host] = Answer(sequence: sequence, session: session)
        return session
    }

    /// The session of the last check for the address's host, if it passed.
    func known(_ url: String) -> WebSessionData? { answers[Self.host(of: url)]?.session }

    private func enter() async {
        if !busy {
            busy = true
            return
        }
        await withCheckedContinuation { waiting.append($0) }
    }

    /// Hands the turn on, so nobody can slip in between.
    private func leave() {
        if waiting.isEmpty { busy = false } else { waiting.removeFirst().resume() }
    }

    /// The host without "www.", as the core keys its sessions.
    static func host(of url: String) -> String {
        let host = (URL(string: url)?.host ?? url).lowercased()
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }
}

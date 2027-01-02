import Foundation
import Observation

/// Where sign-ins are kept: the Keychain, and nothing else (project rule). Called from any thread.
protocol TokenStore: Sendable {
    func load(_ tracker: Tracker) -> String?
    /// Written before it returns: a refreshed token retires the old one. False when it couldn't be kept.
    @discardableResult func save(_ token: String, for tracker: Tracker) -> Bool
    func delete(_ tracker: Tracker)
}

/// The same for a sign-in that isn't a tracker's.
protocol SecretStore: Sendable {
    func load(_ key: String) -> String?
    @discardableResult func save(_ secret: String, for key: String) -> Bool
    func delete(_ key: String)
}

final class MemorySecrets: SecretStore, @unchecked Sendable {
    private let lock = NSLock()
    private var secrets: [String: String] = [:]

    func load(_ key: String) -> String? { lock.withLock { secrets[key] } }
    @discardableResult func save(_ secret: String, for key: String) -> Bool { lock.withLock { secrets[key] = secret; return true } }
    func delete(_ key: String) { lock.withLock { secrets[key] = nil } }
}

/// For tests, previews and UI tests.
final class MemoryTokenStore: TokenStore, @unchecked Sendable {
    private let lock = NSLock()
    private var tokens: [Tracker: String] = [:]

    func load(_ tracker: Tracker) -> String? { lock.withLock { tokens[tracker] } }
    @discardableResult func save(_ token: String, for tracker: Tracker) -> Bool { lock.withLock { tokens[tracker] = token; return true } }
    func delete(_ tracker: Tracker) { lock.withLock { tokens[tracker] = nil } }
}

/// How the preferred tracker's sync stands, for as long as the app runs.
struct SyncState: Equatable, Sendable {
    struct Matching: Equatable, Sendable {
        let done: Int, total: Int, linked: Int
        var isRunning: Bool { done < total }
    }

    /// The tracker the rest is about; nil before the first sync.
    var tracker: Tracker?
    var isRunning = false
    /// What the last sync that ran did, and when it finished.
    var result: TrackerSyncResult?
    var finishedAt: Date?
    /// Why the last sync didn't finish.
    var error: String?
    /// The sign-in stopped working (revoked or expired).
    var signInNeeded = false
    /// The automatic source search, while it runs or as it ended.
    var matching: Matching?
}

struct SignInState: Equatable, Sendable {
    /// The tracker a sign-in is being finished with.
    var busy: Tracker?
    /// Signed in; the screen that shows it takes it with `consumeSignIn`.
    var done: Tracker?
    var failed: Tracker?
    var error: String?
}

/// The app-wide tracker services: sign-ins and their tokens, and the preferred tracker's syncs (on start, when
/// the app comes back, after a sign-in, and on "Sync now").
@MainActor
@Observable
final class Tracking {
    let service: any TrackerService
    let tokens: any TokenStore
    let client: CoreClient
    private(set) var sync = SyncState()
    private(set) var signIn = SignInState()

    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var follower: Follower?
    /// The stored tokens reaching the core; a sync waits for it.
    @ObservationIgnored private var ready: Task<Void, Never>?
    @ObservationIgnored private var last: Task<Void, Never>?
    @ObservationIgnored private var lastForced = false
    /// The running sync is for an account that is no longer the preferred one.
    @ObservationIgnored private var lastStale = false
    @ObservationIgnored private var attempt = 0

    init(client: CoreClient, tokens: any TokenStore, service: (any TrackerService)? = nil, now: @escaping () -> Date = Date.init) {
        self.client = client
        self.tokens = tokens
        self.service = service ?? CoreTrackerService(client: client)
        self.now = now
        // On the core's thread, so a refreshed token is stored before anything else happens.
        client.addListener { event in
            if case .trackerTokenChanged(let tracker, let token) = event { tokens.save(token, for: tracker) }
        }
        follower = Follower(client) { [weak self] event in
            if case .trackerMatching(let done, let total, let linked) = event {
                self?.sync.matching = .init(done: Int(done), total: Int(total), linked: Int(linked))
            }
        }
    }

    /// Hands the stored tokens to the core; syncs wait for this.
    func restoreTokens() {
        let (tokens, service) = (tokens, service)
        ready = Task {
            for tracker in Tracker.offered {
                if let token = tokens.load(tracker) { try? await service.use(token: token, for: tracker) }
            }
        }
    }

    // MARK: Sync

    /// Starts a sync that leaving a screen doesn't stop. One that is already running and does at least as
    /// much is joined instead.
    @discardableResult
    func startSync(force: Bool) -> Task<Void, Never> {
        if let last, sync.isRunning, !lastStale, lastForced || !force { return last }
        let before = last
        lastForced = force
        lastStale = false
        sync.isRunning = true
        let task = Task {
            await before?.value
            await run(force: force)
        }
        last = task
        return task
    }

    func syncNow(force: Bool = true) async { await startSync(force: force).value }

    /// Signed out of the preferred tracker, or another one became preferred.
    func resetSync() {
        lastStale = true
        sync = SyncState()
    }

    private func run(force: Bool) async {
        await ready?.value
        guard let tracker = try? await service.preferred(), (try? await service.account(tracker)) != nil else {
            sync.isRunning = false
            return
        }
        if sync.tracker != tracker, sync.tracker != nil { sync = SyncState() }
        sync.tracker = tracker
        sync.isRunning = true
        // Unless the tracker was signed out or switched away from while its sync ran.
        func update(_ change: (inout SyncState) -> Void) { if sync.tracker == tracker { change(&sync) } }
        do {
            let result = try await service.sync(tracker, force: force)
            if let result {
                update { ($0.result, $0.finishedAt, $0.error, $0.signInNeeded) = (result, now(), nil, false) }
            }
        } catch {
            update { ($0.error, $0.signInNeeded) = (error.localizedDescription, (error as? CoreFailure)?.kind == .trackerSignedOut) }
        }
        update { $0.isRunning = false }
    }

    // MARK: Sign-in

    /// Finishes a web sign-in with the address it ended on. The address holds the token: it is never logged.
    func finishSignIn(_ tracker: Tracker, redirect url: String) async {
        if url.contains("error=access_denied") {
            attempt += 1
            signIn = SignInState(failed: tracker, error: String(localized: "You didn’t allow Comicly on \(tracker.displayName)’s page, so nothing was connected."))
            return
        }
        await finish(tracker) { try await $0.signIn(tracker, url: url) }
    }

    /// The password goes to the core once and isn't kept.
    func signIn(_ tracker: Tracker, user: String, password: String) async {
        await finish(tracker) { try await $0.signIn(tracker, user: user, password: password) }
    }

    func signInFailed(_ tracker: Tracker, _ message: String) {
        attempt += 1
        signIn = SignInState(failed: tracker, error: message)
    }

    /// The outcome was shown.
    func consumeSignIn() { (signIn.done, signIn.failed, signIn.error) = (nil, nil, nil) }

    /// The user closed the form: a sign-in still running finishes without opening anything.
    func dismissSignIn() {
        attempt += 1
        signIn = SignInState()
    }

    private func finish(_ tracker: Tracker, _ body: (any TrackerService) async throws -> TrackerSignIn) async {
        attempt += 1
        let mine = attempt
        signIn = SignInState(busy: tracker)
        do {
            let result = try await body(service)
            tokens.save(result.token, for: tracker)
            if try await service.preferred() == tracker {
                resetSync()
                startSync(force: true)
            }
            if mine == attempt { signIn = SignInState(done: tracker) }
        } catch {
            if mine == attempt { signIn = SignInState(failed: tracker, error: error.localizedDescription) }
        }
    }

    func signOut(_ tracker: Tracker) async throws {
        let preferred = try await service.preferred()
        try await service.signOut(tracker)
        tokens.delete(tracker)
        if preferred == tracker { resetSync() }
    }
}

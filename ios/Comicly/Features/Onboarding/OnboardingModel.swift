import Foundation
import Observation

/// Where completed steps are remembered.
protocol OnboardingStore: Sendable {
    func pendingSteps() async throws -> [OnboardingStep]
    func complete(_ step: OnboardingStep) async throws
}

/// Steps come from the core (`onboarding_state`); later milestones append steps (tracker, first
/// sync, upscaling) and an existing user then sees only the new ones.
struct CoreOnboardingStore: OnboardingStore {
    let client: CoreClient

    func pendingSteps() async throws -> [OnboardingStep] {
        try await client.pendingOnboardingSteps()
    }

    func complete(_ step: OnboardingStep) async throws {
        try await client.completeOnboardingStep(step)
    }
}

/// In-memory store for tests and for UI tests that skip onboarding.
actor InMemoryOnboardingStore: OnboardingStore {
    private var pending: [OnboardingStep]

    init(pending: [OnboardingStep] = [.welcome, .sources]) {
        self.pending = pending
    }

    func pendingSteps() async throws -> [OnboardingStep] { pending }

    func complete(_ step: OnboardingStep) async throws {
        pending.removeAll { $0 == step }
    }
}

/// Drives the onboarding flow as a list of steps (O1 Welcome, O4 Sources, …).
@MainActor
@Observable
final class OnboardingModel {
    /// The steps shown this session (pending when it started), for the progress dots.
    private(set) var steps: [OnboardingStep] = []
    private(set) var index = 0
    private(set) var isFinished = true

    private let store: any OnboardingStore

    init(store: any OnboardingStore) {
        self.store = store
    }

    /// Normal launch: steps from the core. UI tests skip onboarding unless `-ui-onboarding` is passed.
    static func live(client: CoreClient?, arguments: [String] = ProcessInfo.processInfo.arguments) -> OnboardingModel {
        if arguments.contains("-ui-testing") && !arguments.contains("-ui-onboarding") {
            return OnboardingModel(store: InMemoryOnboardingStore(pending: []))
        }
        guard let client else { return OnboardingModel(store: InMemoryOnboardingStore(pending: [])) }
        return OnboardingModel(store: CoreOnboardingStore(client: client))
    }

    var current: OnboardingStep? { isFinished || steps.isEmpty ? nil : steps[index] }
    var isPresented: Bool { !isFinished }
    var canGoBack: Bool { index > 0 }

    func load() async {
        steps = (try? await store.pendingSteps()) ?? []
        index = 0
        isFinished = steps.isEmpty
    }

    /// Completes the current step ("Get started", "Continue", "Skip", "Later") and moves on.
    func advance() async {
        guard let step = current else { return }
        try? await store.complete(step)
        if index + 1 < steps.count {
            index += 1
        } else {
            isFinished = true
        }
    }

    func back() {
        if index > 0 { index -= 1 }
    }
}

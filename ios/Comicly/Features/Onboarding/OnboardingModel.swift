import Foundation
import Observation

/// Onboarding steps, in the order the core returns them. Later milestones add steps (tracker,
/// first sync, upscaling); an existing user then sees only the new ones.
enum OnboardingStep: String, CaseIterable, Sendable {
    case welcome
    case sources
}

/// Where completed steps are remembered.
protocol OnboardingStore: Sendable {
    func pendingSteps() async throws -> [OnboardingStep]
    func complete(_ step: OnboardingStep) async throws
}

/// STUB(core 0.2.0): keeps completion in memory only, so onboarding shows on every launch until
/// `core.onboardingState()` / `core.completeOnboardingStep()` land and replace this.
actor InMemoryOnboardingStore: OnboardingStore {
    private var pending: [OnboardingStep]

    init(pending: [OnboardingStep] = OnboardingStep.allCases) {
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

    private let store: OnboardingStore

    init(store: OnboardingStore) {
        self.store = store
    }

    /// Normal launch: in-memory stub. UI tests skip onboarding unless `-ui-onboarding` is passed.
    static func live(arguments: [String] = ProcessInfo.processInfo.arguments) -> OnboardingModel {
        let skip = arguments.contains("-ui-testing") && !arguments.contains("-ui-onboarding")
        return OnboardingModel(store: InMemoryOnboardingStore(pending: skip ? [] : OnboardingStep.allCases))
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

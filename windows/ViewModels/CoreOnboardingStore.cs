using Comicly.Core;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Onboarding progress kept by the core (onboarding_state / complete_onboarding_step).</summary>
public sealed class CoreOnboardingStore(CoreHost core) : IOnboardingStore
{
    public async Task<IReadOnlyList<OnboardingStepKind>> GetPendingStepsAsync() =>
        (await core.GetPendingOnboardingStepsAsync()).Select(Map).OfType<OnboardingStepKind>().ToList();

    public Task CompleteStepAsync(OnboardingStepKind step) => core.CompleteOnboardingStepAsync(step switch
    {
        OnboardingStepKind.Welcome => OnboardingStep.Welcome,
        OnboardingStepKind.Sources => OnboardingStep.Sources,
        OnboardingStepKind.Tracker => OnboardingStep.Tracker,
        _ => throw new NotSupportedException($"The core has no {step} step yet."),
    });

    // Steps the app doesn't know yet (a newer core) are skipped rather than shown blank.
    private static OnboardingStepKind? Map(OnboardingStep step) => step switch
    {
        OnboardingStep.Welcome => OnboardingStepKind.Welcome,
        OnboardingStep.Sources => OnboardingStepKind.Sources,
        OnboardingStep.Tracker => OnboardingStepKind.Tracker,
        _ => null,
    };
}

using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

/// <summary>
/// Onboarding steps in the order the core will report them (core 0.2.0 OnboardingStep).
/// M3 adds Tracker and FirstSync, M4 adds Upscaling; existing users then see only those, once.
/// </summary>
public enum OnboardingStepKind
{
    Welcome,
    Sources,
    Tracker,
    FirstSync,
    Upscaling,
}

/// <summary>Where onboarding progress is kept. The core owns it from 0.2.0.</summary>
public interface IOnboardingStore
{
    Task<IReadOnlyList<OnboardingStepKind>> GetPendingStepsAsync();

    Task CompleteStepAsync(OnboardingStepKind step);
}

/// <summary>
/// STUB until core 0.2.0 (`onboarding_state()` / `complete_onboarding_step()`): keeps progress
/// in memory only, so onboarding shows again on every launch. Replace with the core-backed store.
/// </summary>
public sealed class InMemoryOnboardingStore : IOnboardingStore
{
    private readonly List<OnboardingStepKind> _pending = [OnboardingStepKind.Welcome, OnboardingStepKind.Sources];

    public Task<IReadOnlyList<OnboardingStepKind>> GetPendingStepsAsync() =>
        Task.FromResult<IReadOnlyList<OnboardingStepKind>>(_pending.ToList());

    public Task CompleteStepAsync(OnboardingStepKind step)
    {
        _pending.Remove(step);
        return Task.CompletedTask;
    }
}

/// <summary>The O2 tracker step's wording: one tracker syncs both ways, the rest are edited by hand.</summary>
public static class OnboardingTracker
{
    public const string Preferred = "AniList";

    public static string PreferredText => L.T("Syncs both ways: your lists come in, chapters you read go out.");

    public static string OthersText =>
        L.T("The trackers you don't pick are edited by hand from a title's tracking sheet. Connect them in Settings › Tracking.");

    /// <summary>What each choice says under its name.</summary>
    public static string ChoiceText(Comicly.Core.Tracker t) => t switch
    {
        Comicly.Core.Tracker.AniList => L.T("Signs in on AniList's page."),
        Comicly.Core.Tracker.MyAnimeList => L.T("Signs in on MyAnimeList's page."),
        Comicly.Core.Tracker.Kitsu => L.T("Signs in with your Kitsu email and password."),
        Comicly.Core.Tracker.MangaBaka => L.T("Signs in on MangaBaka's page."),
        _ => L.T("Signs in with a password. Its lists have no covers."),
    };

    public static string Status(string? account) => account is null ? L.T("Not connected") : L.F($"Signed in as {account}");
}

/// <summary>Texts and actions of one onboarding step (O1–O6).</summary>
public sealed record OnboardingStepInfo(
    OnboardingStepKind Kind,
    string Id,
    string Title,
    string Text,
    string PrimaryText,
    string? SecondaryText,
    string SkipText,
    string? Note)
{
    public static OnboardingStepInfo For(OnboardingStepKind kind) => kind switch
    {
        OnboardingStepKind.Welcome => new(kind, "O1", L.T("Welcome to Comicly"),
            L.T("A fast reader for manga, manhwa, manhua and webtoons that keeps your tracker up to date — and doesn’t mind you using other apps too."),
            L.T("Get started"), null, L.T("Skip setup"), null),
        OnboardingStepKind.Sources => new(kind, "O4", L.T("Add where to read from"),
            L.T("Comicly doesn’t include any sources. Add a source list, then install the sources you want."),
            L.T("Continue"), null, L.T("Later"), L.T("You can add sources any time in Browse or Settings › Source Lists")),
        OnboardingStepKind.Tracker => new(kind, "O2", L.T("Pick your preferred tracker"),
            L.T("Changes you make there show up here. Chapters you read and titles you add go there. Other trackers can still be edited by hand."),
            L.T("Continue"), null, L.T("Skip"), L.T("You can connect or change this later in Settings › Tracking")),
        OnboardingStepKind.FirstSync => new(kind, "O5", L.T("Bringing in your lists"),
            L.T("Your lists become library folders. Each title is matched to your preferred source first."),
            L.T("Continue in the background"), null, L.T("Later"), null),
        _ => new(kind, "O6", L.T("Sharper pages, if you want them"),
            L.T("Comicly can upscale pages on this device. It runs on the GPU first, then the NPU. When neither is fast enough, it runs on the fastest one here, which may be the much slower CPU."),
            L.T("Finish"), null, L.T("Later"), null),
    };
}

/// <summary>First-launch setup: a list of steps from <see cref="IOnboardingStore"/>, not hard-coded screens.</summary>
public sealed partial class OnboardingViewModel(IOnboardingStore store) : ObservableObject
{
    private List<OnboardingStepInfo> _steps = [];

    public IReadOnlyList<OnboardingStepInfo> Steps => _steps;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Current), nameof(CanGoBack), nameof(ProgressText))]
    public partial int Index { get; private set; }

    [ObservableProperty]
    public partial bool IsActive { get; private set; }

    public OnboardingStepInfo? Current => Index >= 0 && Index < _steps.Count ? _steps[Index] : null;

    public bool CanGoBack => Index > 0;

    public string ProgressText => _steps.Count > 0 ? L.F($"Step {Index + 1} of {_steps.Count}") : "";

    /// <summary>Raised when the last step is done or skipped.</summary>
    public event EventHandler? Finished;

    public async Task LoadAsync()
    {
        _steps = (await store.GetPendingStepsAsync()).Select(OnboardingStepInfo.For).ToList();
        OnPropertyChanged(nameof(Steps));
        Index = 0;
        OnPropertyChanged(nameof(Current));
        OnPropertyChanged(nameof(ProgressText));
        IsActive = _steps.Count > 0;
    }

    /// <summary>
    /// A tracker was connected during setup: O5 (the first sync with its progress) comes last.
    /// It isn't a core step: it only shows when it follows a sign-in.
    /// </summary>
    public void AddFirstSync()
    {
        if (_steps.Any(s => s.Kind == OnboardingStepKind.FirstSync))
        {
            return;
        }
        _steps.Add(OnboardingStepInfo.For(OnboardingStepKind.FirstSync));
        OnPropertyChanged(nameof(Steps));
        OnPropertyChanged(nameof(ProgressText));
    }

    /// <summary>Primary button: this step is done, go on.</summary>
    public Task NextAsync() => CompleteCurrentAndAdvanceAsync();

    /// <summary>
    /// Skip / Later. On Welcome it skips the whole setup; elsewhere it skips this step.
    /// Skipped steps count as seen, so they don't come back.
    /// </summary>
    public async Task SkipAsync()
    {
        if (Current?.Kind == OnboardingStepKind.Welcome)
        {
            foreach (var step in _steps.Skip(Index))
            {
                await store.CompleteStepAsync(step.Kind);
            }
            Finish();
            return;
        }
        await CompleteCurrentAndAdvanceAsync();
    }

    public void Back()
    {
        if (CanGoBack)
        {
            Index--;
        }
    }

    private async Task CompleteCurrentAndAdvanceAsync()
    {
        if (Current is not { } step)
        {
            return;
        }
        await store.CompleteStepAsync(step.Kind);
        if (Index + 1 < _steps.Count)
        {
            Index++;
        }
        else
        {
            Finish();
        }
    }

    private void Finish()
    {
        IsActive = false;
        Finished?.Invoke(this, EventArgs.Empty);
    }
}

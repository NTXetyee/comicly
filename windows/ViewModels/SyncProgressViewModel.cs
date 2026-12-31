using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>
/// The sync progress screen (O5 "First sync", and Settings › Tracking after connecting or
/// switching trackers): the list is pulled, tracker folders are filled, and each title is matched
/// to a source. Counts come from the core (<c>tracker_overview</c>) and are read again on every
/// matching step. Closing it lets everything carry on in the background.
/// </summary>
public sealed partial class SyncProgressViewModel : CoreViewModel, IDisposable
{
    private readonly TrackerSync _sync;
    private readonly Tracker _tracker;

    public SyncProgressViewModel(CoreHost core, TrackerSync sync, Tracker tracker) : base(core)
    {
        _sync = sync;
        _tracker = tracker;
        TrackerName = TrackerNames.Name(tracker);
        core.TrackerMatching += OnMatching;
        core.TrackersChanged += OnTrackersChanged;
    }

    public string TrackerName { get; }

    public string Title => L.F($"Bringing in your {TrackerName}");

    public string Intro => L.T("Your lists become library folders. Each title is matched to your preferred source first, then your other sources.");

    /// <summary>"Continue in the background" while work is left, "Done" when it's all finished.</summary>
    public string CloseText => IsFinished ? L.T("Done") : L.T("Continue in the background");

    public string Note => L.T("Titles without a sure match wait in Library › Sync › Link titles.");

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PullText), nameof(PullDone), nameof(PullAutomationName), nameof(FoldersDone),
        nameof(FoldersAutomationName), nameof(IsFinished), nameof(CloseText), nameof(StatusText), nameof(HasStatus))]
    public partial bool IsPulling { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PullText), nameof(PullDone), nameof(FoldersText), nameof(FoldersDone),
        nameof(MatchText), nameof(Fraction), nameof(LinkedText), nameof(NeedALookText), nameof(WaitingText),
        nameof(IsFinished), nameof(CloseText), nameof(PullAutomationName), nameof(FoldersAutomationName),
        nameof(MatchAutomationName), nameof(StatusText), nameof(HasStatus))]
    public partial TrackerOverview? Overview { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsFinished), nameof(CloseText), nameof(StatusText), nameof(HasStatus))]
    public partial bool IsMatching { get; private set; }

    /// <summary>Why the pull didn't finish, if it didn't.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(StatusText), nameof(HasStatus), nameof(IsFinished), nameof(CloseText))]
    public partial string? PullError { get; private set; }

    public bool PullDone => !IsPulling && Overview is { Pulled: true };

    public string PullText => IsPulling ? L.T("Pulling…")
        : Overview is { } o ? (o.Total == 1 ? L.T("1 title") : L.F($"{o.Total.ToString(CultureInfo.CurrentCulture)} titles")) : "";

    public bool FoldersDone => PullDone;

    public string FoldersText => Overview is { } o ? o.Folders.ToString(CultureInfo.CurrentCulture) : "";

    /// <summary>"168 / 214": titles looked at so far, of all titles.</summary>
    public string MatchText => Overview is { Total: > 0 } o
        ? $"{(o.Total - o.Waiting).ToString(CultureInfo.CurrentCulture)} / {o.Total.ToString(CultureInfo.CurrentCulture)}"
        : "";

    /// <summary>0–1 for the progress bar.</summary>
    public double Fraction => Overview is { Total: > 0 } o ? (double)(o.Total - o.Waiting) / o.Total : 0;

    public string LinkedText => (Overview?.Linked ?? 0).ToString(CultureInfo.CurrentCulture);

    public string NeedALookText => (Overview?.NeedALook ?? 0).ToString(CultureInfo.CurrentCulture);

    public string WaitingText => (Overview?.Waiting ?? 0).ToString(CultureInfo.CurrentCulture);

    /// <summary>Pulled, and nothing is left to search.</summary>
    public bool IsFinished => PullDone && !IsMatching && Overview is { Waiting: 0 };

    /// <summary>One line under the counts: an error, the matching state, or what's left.</summary>
    public string StatusText => PullError is { } e ? e
        : IsPulling ? L.F($"Reading your {TrackerName} list and saving a backup first…")
        : IsMatching ? L.T("Searching your sources…")
        : Overview is { Waiting: > 0 } o ? (o.Waiting == 1
            ? L.T("1 title waits to be matched. It's matched once you add a source that has it, or from Link titles.")
            : L.F($"{o.Waiting} titles wait to be matched. They're matched once you add sources that have them, or from Link titles."))
        : IsFinished ? L.T("All done. Your library follows your list from now on.") : "";

    public bool HasStatus => StatusText.Length > 0;

    public string PullAutomationName => L.F($"Lists pulled, {(PullDone ? PullText + ", " + L.T("done") : PullText)}");

    public string FoldersAutomationName => L.F($"Folders created, {FoldersText}{(FoldersDone ? ", " + L.T("done") : "")}");

    public string MatchAutomationName => Overview is { } o
        ? L.F($"Matching to sources, {MatchText}. {o.Linked} linked, {o.NeedALook} need a look, {o.Waiting} waiting.")
        : L.T("Matching to sources");

    /// <summary>Pulls the list (when <paramref name="pull"/>), then follows the matching.</summary>
    public async Task StartAsync(bool pull)
    {
        if (pull)
        {
            IsPulling = true;
            PullError = null;
            await _sync.SyncAsync(force: true);
            IsPulling = false;
        }
        await RefreshAsync();
        if (pull && Overview is not { Pulled: true })
        {
            PullError = _sync.StatusText.Length > 0 ? _sync.StatusText : L.F($"Comicly couldn't read your {TrackerName} list. Try again from Settings › Tracking.");
        }
        IsMatching = _sync.IsMatching;
    }

    public async Task RefreshAsync()
    {
        await Attempt(async () => Overview = await Core.GetTrackerOverviewAsync(_tracker), busy: false);
    }

    private async void OnMatching(object? sender, CoreEvent.TrackerMatching m)
    {
        IsMatching = m.Done < m.Total;
        await RefreshAsync();
    }

    private async void OnTrackersChanged(object? sender, EventArgs e) => await RefreshAsync();

    public void Dispose()
    {
        Core.TrackerMatching -= OnMatching;
        Core.TrackersChanged -= OnTrackersChanged;
    }
}

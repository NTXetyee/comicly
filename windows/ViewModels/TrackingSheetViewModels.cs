using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>A tracker status in a picker.</summary>
public sealed record StatusChoice(TrackerStatus? Status, string Name)
{
    public override string ToString() => Name;

    public static string NameOf(TrackerStatus s) => s switch
    {
        TrackerStatus.Reading => L.T("Reading"),
        TrackerStatus.Planning => L.T("Plan to Read"),
        TrackerStatus.Completed => L.T("Completed"),
        TrackerStatus.OnHold => L.T("On Hold"),
        TrackerStatus.Dropped => L.T("Dropped"),
        TrackerStatus.Rereading => L.T("Rereading"),
        _ => s.ToString(),
    };

    public static IReadOnlyList<StatusChoice> All { get; } =
        Enum.GetValues<TrackerStatus>().Select(s => new StatusChoice(s, NameOf(s))).ToList();
}

/// <summary>A title found on the tracker (M8).</summary>
public sealed class TrackerResultRow(TrackerSearchResult r)
{
    public TrackerSearchResult Result { get; } = r;
    public string Title => Result.Title;
    public string? CoverUrl => Result.CoverUrl;

    public string Detail
    {
        get
        {
            var parts = new List<string>();
            if (Result.Format.Length > 0)
            {
                parts.Add(Result.Format switch
                {
                    "MANGA" => "Manga",
                    "ONE_SHOT" => L.T("One-shot"),
                    "NOVEL" => L.T("Novel"),
                    var f => f,
                });
            }
            if (Result.Year is { } y)
            {
                parts.Add(y.ToString(CultureInfo.InvariantCulture));
            }
            if (Result.Chapters > 0)
            {
                parts.Add(L.F($"{Result.Chapters} ch."));
            }
            if (Result.ListStatus is { } s)
            {
                parts.Add(L.F($"on your list: {StatusChoice.NameOf(s)}, Ch. {Result.ListProgress}"));
            }
            return string.Join(" · ", parts);
        }
    }

    public string AutomationName => Detail.Length > 0 ? $"{Title}, {Detail}" : Title;
}

/// <summary>What a row on the sheet's "other trackers" list does.</summary>
public enum OtherTrackerAction
{
    None,
    Connect,
    Track,
    Edit,
}

/// <summary>A tracker that isn't the preferred one, on the tracking sheet (M6).</summary>
public sealed record OtherTrackerRow(string Name, string State, string ActionText, OtherTrackerAction Action, ManualTracker? Info = null, string Behind = "")
{
    public bool CanAct => Action != OtherTrackerAction.None;
    public bool HasBehind => Behind.Length > 0;
    public string AutomationName => $"{Name}, {State}{(HasBehind ? ", " + Behind : "")}";

    public static string TrackerName(Tracker t) => TrackerNames.Name(t);

    public static OtherTrackerRow From(ManualTracker t)
    {
        var name = TrackerName(t.Tracker);
        if (t.Entry is { } e)
        {
            var behind = t.Behind switch
            {
                0 => "",
                1 => L.T("1 chapter behind your progress"),
                var n => L.F($"{n} chapters behind your progress"),
            };
            var state = t.HasProgress
                ? L.F($"Manual · {StatusChoice.NameOf(e.Status)} · Ch. {e.Progress}")
                : L.F($"Manual · {StatusChoice.NameOf(e.Status)}");
            return new(name, state, L.T("Edit"), OtherTrackerAction.Edit, t, behind);
        }
        return t.Connected
            ? new(name, L.T("Not tracked"), L.T("Track"), OtherTrackerAction.Track, t)
            : new(name, L.T("Not connected"), L.T("Connect"), OtherTrackerAction.Connect, t);
    }
}

/// <summary>
/// Tracking sheet (M6): the preferred tracker's entry for a library title (status, chapters, score,
/// sent through the core's queue), finding and tracking an untracked title (M8), and the other trackers.
/// </summary>
public sealed partial class TrackingSheetViewModel(CoreHost core, long titleId, string title) : CoreViewModel(core)
{
    public long TitleId { get; } = titleId;
    public string TitleName { get; } = title;

    public IReadOnlyList<StatusChoice> Statuses { get; } = StatusChoice.All;

    /// <summary>"Automatic" (folder, else reading/planning) and the statuses, for tracking a title.</summary>
    public IReadOnlyList<StatusChoice> TrackStatuses { get; } =
        [new StatusChoice(null, L.T("Automatic")), .. StatusChoice.All];

    public ObservableCollection<TrackerResultRow> Results { get; } = [];

    public ObservableCollection<OtherTrackerRow> Others { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowSearch), nameof(ShowSignIn))]
    public partial bool IsSignedIn { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsTracked), nameof(ShowSearch), nameof(ChaptersText), nameof(IsRemoved))]
    public partial TrackedTitle? Entry { get; private set; }

    public bool IsTracked => Entry is not null;
    public bool IsRemoved => Entry?.Removed == true;
    public bool ShowSearch => IsSignedIn && Entry is null;
    public bool ShowSignIn => !IsSignedIn;

    public string ChaptersText => Entry is { Chapters: > 0 } e ? L.F($"of {e.Chapters}") : "";

    /// <summary>The preferred tracker, whose entry this sheet edits.</summary>
    public string PreferredName => Core.PreferredName;

    public string ConnectText => L.F($"Connect {PreferredName} in Settings › Tracking to keep this title's status and chapters in sync.");
    public string AsOnTracker => L.F($"As on {PreferredName}");
    public string RemoveText => L.F($"Remove from {PreferredName}");
    public string RemoveButtonText => L.F($"Remove from {PreferredName}…");
    public string RemoveQuestion => L.F($"Remove this title from your {PreferredName} list? It stays in your library. You can undo it in the Sync center.");
    public string NotOnListText => L.F($"This title isn't on your {PreferredName}. Pick it to add it, or to link it when it's on your list already.");
    public string SearchName => L.F($"Search {PreferredName}");
    public string ResultsName => L.F($"Results on {PreferredName}");
    public string StatusHeader => L.F($"Status on {PreferredName}");

    /// <summary>AniList takes the score in the user's own format, MangaBaka out of 100, the others out of 10.</summary>
    public double ScoreMax => Core.Preferred is Tracker.AniList or Tracker.MangaBaka ? 100 : 10;

    [ObservableProperty]
    public partial string StateText { get; private set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasChanges))]
    public partial StatusChoice? Status { get; set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasChanges))]
    public partial double Progress { get; set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasChanges))]
    public partial double Score { get; set; }

    public bool HasChanges => Entry is { } e && !e.Removed
        && (Status?.Status != e.Status || !Same(Progress, e.Progress) || !Same(Score, e.Score));

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanTrack))]
    public partial TrackerResultRow? SelectedResult { get; set; }

    [ObservableProperty]
    public partial StatusChoice? TrackStatus { get; set; }

    public bool CanTrack => SelectedResult is not null;

    [ObservableProperty]
    public partial string SearchStatus { get; private set; } = "";

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            IsSignedIn = await Core.GetTrackerAccountAsync(Core.Preferred) is not null;
            Entry = await Core.GetTrackedTitleAsync(TitleId);
            if (Entry is { } e)
            {
                Status = Statuses.FirstOrDefault(s => s.Status == e.Status);
                Progress = e.Progress;
                Score = e.Score;
                var waiting = (await Core.GetSyncQueueAsync(Core.Preferred)).Where(q => q.MediaId == e.MediaId).ToList();
                StateText = e.Removed ? L.F($"Removed on {PreferredName}")
                    : waiting.Count > 0 ? waiting.Any(w => w.Error is not null) ? L.T("Waiting to send") : L.T("Sending…")
                    : L.T("Synced");
            }
            TrackStatus = TrackStatuses[0];
        }, busy: false);
        await LoadOthersAsync();
        if (ShowSearch && Results.Count == 0)
        {
            await SearchAsync(TitleName);
        }
    }

    public async Task LoadOthersAsync()
    {
        Others.Clear();
        try
        {
            foreach (var t in await Core.GetManualTrackersAsync(TitleId))
            {
                Others.Add(OtherTrackerRow.From(t));
            }
        }
        catch (CoreFailure)
        {
        }
    }

    public async Task SearchAsync(string query)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return;
        }
        SearchStatus = L.F($"Searching {PreferredName}…");
        Results.Clear();
        SelectedResult = null;
        try
        {
            foreach (var r in await Core.TrackerSearchAsync(Core.Preferred, query.Trim()))
            {
                Results.Add(new TrackerResultRow(r));
            }
            SearchStatus = Results.Count == 0 ? L.F($"Nothing found on {PreferredName}. Try another name.") : "";
        }
        catch (CoreFailure e)
        {
            SearchStatus = e.Message;
        }
    }

    /// <summary>Sends what changed. False when nothing could be saved.</summary>
    public async Task<bool> SaveAsync()
    {
        if (Entry is not { } e || !HasChanges)
        {
            return true;
        }
        TrackerStatus? status = Status?.Status != e.Status ? Status?.Status : null;
        uint? progress = !Same(Progress, e.Progress) && !double.IsNaN(Progress) ? (uint)Math.Max(0, Math.Round(Progress)) : null;
        double? score = !Same(Score, e.Score) && !double.IsNaN(Score) ? Math.Max(0, Score) : null;
        return await Attempt(() => Core.TrackerUpdateAsync(TitleId, status, progress, score), busy: false) is null;
    }

    public async Task<bool> TrackAsync()
    {
        if (SelectedResult is not { } row)
        {
            return false;
        }
        return await Attempt(() => Core.TrackerTrackAsync(TitleId, row.Result, TrackStatus?.Status), busy: false) is null;
    }

    public async Task<bool> RemoveAsync() =>
        await Attempt(() => Core.TrackerRemoveEntryAsync(TitleId), busy: false) is null;

    private static bool Same(double a, double b) => double.IsNaN(a) ? true : Math.Abs(a - b) < 0.001;
}

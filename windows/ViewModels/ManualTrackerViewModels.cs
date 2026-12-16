using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>A title found on a manual tracker (M8).</summary>
public sealed class ManualResultRow(ManualSearchResult r)
{
    public ManualSearchResult Result { get; } = r;
    public string Title => Result.Title;
    public string? CoverUrl => Result.CoverUrl;

    public string Detail
    {
        get
        {
            var parts = new List<string>();
            if (Result.Format.Length > 0)
            {
                var f = Result.Format.Replace('_', ' ').ToLowerInvariant();
                parts.Add(char.ToUpperInvariant(f[0]) + f[1..]);
            }
            if (Result.Year is { } y)
            {
                parts.Add(y.ToString(CultureInfo.InvariantCulture));
            }
            if (Result.Chapters > 0)
            {
                parts.Add($"{Result.Chapters} ch.");
            }
            if (Result.ListStatus is { } s)
            {
                // MangaDex keeps no chapter count.
                parts.Add(Result.Tracker == Tracker.MangaDex
                    ? $"on your list: {StatusChoice.NameOf(s)}"
                    : $"on your list: {StatusChoice.NameOf(s)}, Ch. {Result.ListProgress}");
            }
            return string.Join(" · ", parts);
        }
    }

    public string AutomationName => Detail.Length > 0 ? $"{Title}, {Detail}" : Title;
}

/// <summary>
/// Editing (M7) or finding (M8) a title on a tracker that is edited by hand. Nothing is sent
/// until Save or Track.
/// </summary>
public sealed partial class ManualTrackerViewModel(CoreHost core, long titleId, string title, ManualTracker info) : CoreViewModel(core)
{
    public long TitleId { get; } = titleId;
    public string TitleName { get; } = title;
    public Tracker Tracker { get; } = info.Tracker;
    public string Name { get; } = OtherTrackerRow.TrackerName(info.Tracker);
    public double ScoreMax { get; } = info.ScoreMax;

    /// <summary>Kitsu takes half points (its 1–20 scale); the others whole ones.</summary>
    public double ScoreStep { get; } = info.Tracker == Tracker.Kitsu ? 0.5 : 1;
    public uint LocalProgress { get; } = info.LocalProgress;

    /// <summary>False for MangaDex, which keeps a status and a score but no chapter count.</summary>
    public bool HasProgress { get; } = info.HasProgress;

    /// <summary>MangaUpdates has no re-reading list, so it doesn't offer Rereading.</summary>
    public IReadOnlyList<StatusChoice> Statuses { get; } = StatusesFor(info.Tracker);

    public IReadOnlyList<StatusChoice> TrackStatuses { get; } =
        [new StatusChoice(null, "Automatic"), .. StatusesFor(info.Tracker)];

    public static IReadOnlyList<StatusChoice> StatusesFor(Tracker tracker) => tracker == Tracker.MangaUpdates
        ? [.. StatusChoice.All.Where(c => c.Status != TrackerStatus.Rereading)]
        : StatusChoice.All;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsTracked), nameof(IsSearching), nameof(ChaptersText))]
    public partial ManualEntry? Entry { get; private set; } = info.Entry;

    public bool IsTracked => Entry is not null;
    public bool IsSearching => Entry is null;

    [ObservableProperty]
    public partial StatusChoice? Status { get; set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(UseLocalVisible))]
    public partial double Progress { get; set; }

    [ObservableProperty]
    public partial double Score { get; set; }

    public string ChaptersText => Entry is { Chapters: > 0 } e ? $"of {e.Chapters}" : "";

    public string LocalText => LocalProgress > 0 ? $"Read in Comicly: Ch. {LocalProgress}" : "Nothing read in Comicly yet";

    /// <summary>The "Use Ch. N" shortcut shows while the form is behind Comicly.</summary>
    public bool UseLocalVisible => HasProgress && LocalProgress > 0 && Math.Abs(Progress - LocalProgress) > 0.001;

    public string UseLocalText => $"Use Ch. {LocalProgress}";

    [ObservableProperty]
    public partial string Note { get; private set; } = "";

    public ObservableCollection<ManualResultRow> Results { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanTrack))]
    public partial ManualResultRow? SelectedResult { get; set; }

    [ObservableProperty]
    public partial StatusChoice? TrackStatus { get; set; }

    public bool CanTrack => SelectedResult is not null;

    [ObservableProperty]
    public partial string SearchStatus { get; private set; } = "";

    public async Task LoadAsync()
    {
        TrackStatus = TrackStatuses[0];
        if (Entry is null)
        {
            await SearchAsync(TitleName);
            return;
        }
        Fill(Entry);
        // Show what the tracker has now; on failure keep what was saved here.
        try
        {
            var fresh = await Core.ManualRefreshAsync(TitleId, Tracker);
            if (fresh is null)
            {
                Note = $"This title isn't on your {Name} list anymore. Track it again to add it.";
                Entry = null;
                await SearchAsync(TitleName);
                return;
            }
            Entry = fresh;
            Fill(fresh);
        }
        catch (CoreFailure e)
        {
            Note = $"Showing what was saved last. {e.Message}";
        }
    }

    private void Fill(ManualEntry e)
    {
        Status = Statuses.FirstOrDefault(s => s.Status == e.Status);
        // M7: chapters are prefilled with Comicly's progress when it is ahead.
        Progress = Math.Max(e.Progress, LocalProgress);
        Score = e.Score;
    }

    public void UseLocal() => Progress = LocalProgress;

    public async Task SearchAsync(string query)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return;
        }
        if (query.Trim().Length < 3)
        {
            SearchStatus = "Type at least 3 letters.";
            return;
        }
        SearchStatus = $"Searching {Name}…";
        Results.Clear();
        SelectedResult = null;
        try
        {
            foreach (var r in await Core.ManualSearchAsync(Tracker, query.Trim()))
            {
                Results.Add(new ManualResultRow(r));
            }
            SearchStatus = Results.Count == 0 ? $"Nothing found on {Name}. Try another name." : "";
        }
        catch (CoreFailure e)
        {
            SearchStatus = e.Message;
        }
    }

    public async Task<bool> SaveAsync()
    {
        if (Status?.Status is not { } status)
        {
            return false;
        }
        var progress = double.IsNaN(Progress) ? 0u : (uint)Math.Max(0, Math.Round(Progress));
        var score = double.IsNaN(Score) ? 0 : Math.Clamp(Score, 0, ScoreMax);
        return await Attempt(async () => Entry = await Core.ManualSaveAsync(TitleId, Tracker, status, progress, score), busy: false) is null;
    }

    public async Task<bool> TrackAsync()
    {
        if (SelectedResult is not { } row)
        {
            return false;
        }
        return await Attempt(async () => Entry = await Core.ManualTrackAsync(TitleId, Tracker, row.Result, TrackStatus?.Status), busy: false) is null;
    }

    public async Task<bool> StopAsync(bool removeFromList) =>
        await Attempt(() => Core.ManualStopAsync(TitleId, Tracker, removeFromList), busy: false) is null;
}

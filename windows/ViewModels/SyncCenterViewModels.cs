using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>One line of recent activity in the Sync center (L8), worded from the core's raw log row.</summary>
public sealed class SyncLogRow(SyncLogItem item, DateTime now)
{
    public SyncLogItem Item { get; } = item;

    public string Title => Item.Kind switch
    {
        SyncLogKind.ProgressSent or SyncLogKind.ProgressPulled => $"{Name} → Ch. {Item.Value}",
        SyncLogKind.StatusSent or SyncLogKind.StatusPulled => $"{Name} → {StatusName(Item.Value)}",
        SyncLogKind.ScoreSent => $"{Name} → score {Item.Value}",
        SyncLogKind.Created => $"{Name} added to AniList",
        SyncLogKind.Removed => $"{Name} removed from AniList",
        SyncLogKind.Added => $"{Name} added",
        SyncLogKind.RemovedOnTracker => $"{Name} removed on AniList",
        _ => Name,
    };

    public string Detail
    {
        get
        {
            var what = Item.Kind switch
            {
                SyncLogKind.ProgressSent when Item.Previous is { } p && uint.TryParse(p, out var had) && uint.TryParse(Item.Value, out var now) && had > now
                    => $"Sent to AniList · lowered from {p}",
                SyncLogKind.ProgressSent when Item.Previous is { } p => $"Sent to AniList · AniList had {p}",
                SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent or SyncLogKind.Created or SyncLogKind.Removed
                    => "Sent to AniList",
                SyncLogKind.ProgressPulled when Item.Previous is { } p => $"Changed on AniList · you were at Ch. {p}",
                SyncLogKind.StatusPulled when Item.Previous is { } p => $"Changed on AniList · was {StatusName(p)}",
                SyncLogKind.Added => $"From AniList · {FolderName(Item.Value)}",
                SyncLogKind.RemovedOnTracker => "Kept in your library and flagged",
                _ => "Changed on AniList",
            };
            var parts = new List<string> { what, Ago(DateTimeOffset.FromUnixTimeSeconds(Item.At).LocalDateTime, now) };
            if (Item.Undone)
            {
                parts.Add("undone");
            }
            return string.Join(" · ", parts);
        }
    }

    public string Glyph => Item.Kind switch
    {
        SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent => "\uE898", // up
        SyncLogKind.Created or SyncLogKind.Added => "\uE710", // add
        SyncLogKind.Removed or SyncLogKind.RemovedOnTracker => "\uE74D", // delete
        _ => "\uE896", // down
    };

    public bool CanUndo => Item.CanUndo;

    public string UndoName => $"Undo: {Title}";

    public string AutomationName => $"{Title}, {Detail}";

    private string Name => Item.Title.Length > 0 ? Item.Title : "A title";

    public static string StatusName(string anilist) => anilist switch
    {
        "CURRENT" => "Reading",
        "PLANNING" => "Plan to Read",
        "COMPLETED" => "Completed",
        "PAUSED" => "On Hold",
        "DROPPED" => "Dropped",
        "REPEATING" => "Rereading",
        _ => anilist,
    };

    public static string FolderName(string key) => key switch
    {
        "reading" => "Reading",
        "planning" => "Plan to Read",
        "completed" => "Completed",
        "on_hold" => "On Hold",
        "dropped" => "Dropped",
        "rereading" => "Rereading",
        _ => key,
    };

    public static string Ago(DateTime at, DateTime now)
    {
        var d = now - at;
        if (d.TotalMinutes < 1) return "just now";
        if (d.TotalMinutes < 60) return $"{(int)d.TotalMinutes} min ago";
        if (d.TotalHours < 24) return $"{(int)d.TotalHours} h ago";
        return at.ToString("d MMM", CultureInfo.CurrentCulture);
    }
}

/// <summary>Sync center (L8): state, Sync now, what needs attention, recent activity with undo.</summary>
public sealed partial class SyncCenterViewModel(CoreHost core) : CoreViewModel(core)
{
    public ObservableCollection<SyncLogRow> Activity { get; } = [];

    [ObservableProperty]
    public partial string Headline { get; private set; } = "AniList";

    [ObservableProperty]
    public partial string Summary { get; private set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasAttention))]
    public partial int UnlinkedCount { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasAttention))]
    public partial int RemovedCount { get; private set; }

    [ObservableProperty]
    public partial int WaitingCount { get; private set; }

    [ObservableProperty]
    public partial bool IsSignedIn { get; private set; }

    [ObservableProperty]
    public partial bool HasActivity { get; private set; }

    public bool HasAttention => UnlinkedCount > 0 || RemovedCount > 0;

    public string UnlinkedText => UnlinkedCount == 1 ? "1 AniList title has no source yet" : $"{UnlinkedCount} AniList titles have no source yet";

    public string RemovedText => RemovedCount == 1 ? "1 title was removed on AniList" : $"{RemovedCount} titles were removed on AniList";

    public async Task LoadAsync(TrackerSync sync)
    {
        await Attempt(async () =>
        {
            var account = await Core.GetTrackerAccountAsync(Tracker.AniList);
            IsSignedIn = account is not null;
            var titles = await Core.GetTrackedTitlesAsync(Tracker.AniList);
            UnlinkedCount = titles.Count(t => t.TitleId is null && !t.Removed);
            RemovedCount = titles.Count(t => t.Removed);
            OnPropertyChanged(nameof(UnlinkedText));
            OnPropertyChanged(nameof(RemovedText));
            var queue = await Core.GetSyncQueueAsync(Tracker.AniList);
            WaitingCount = queue.Length;
            var log = await Core.GetSyncLogAsync(100);
            var now = DateTime.Now;
            Activity.Clear();
            foreach (var item in log)
            {
                Activity.Add(new SyncLogRow(item, now));
            }
            HasActivity = Activity.Count > 0;

            Headline = account is null ? "AniList · not connected"
                : sync.SignInNeeded is not null ? "AniList · sign in again"
                : queue.Any(q => q.Error is not null) ? "AniList · changes waiting"
                : "AniList · in sync";
            var parts = new List<string>();
            if (account is not null)
            {
                parts.Add($"Signed in as {account.Name}");
            }
            if (sync.LastSync is { } last)
            {
                parts.Add($"pulled {SyncLogRow.Ago(last, now)}");
            }
            if (log.FirstOrDefault(l => l.Kind is SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent or SyncLogKind.Created or SyncLogKind.Removed) is { } pushed)
            {
                parts.Add($"pushed {SyncLogRow.Ago(DateTimeOffset.FromUnixTimeSeconds(pushed.At).LocalDateTime, now)}");
            }
            parts.Add(queue.Length == 1 ? "1 waiting" : $"{queue.Length} waiting");
            Summary = string.Join(" · ", parts);
            if (queue.FirstOrDefault(q => q.Error is not null)?.Error is { } why)
            {
                Summary += $"\n{why}";
            }
        }, busy: false);
    }

    public async Task UndoAsync(SyncLogRow row, TrackerSync sync)
    {
        await Attempt(() => Core.SyncUndoAsync(row.Item.Id), busy: false);
        await LoadAsync(sync);
    }
}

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

    /// <summary>The tracker the change went to or came from.</summary>
    private string TrackerLabel => TrackerNames.Name(Item.Tracker);

    public string Title => Item.Kind switch
    {
        SyncLogKind.ProgressSent or SyncLogKind.ProgressPulled => $"{Name} → Ch. {Item.Value}",
        SyncLogKind.StatusSent or SyncLogKind.StatusPulled => $"{Name} → {StatusName(Item.Value)}",
        SyncLogKind.ScoreSent => $"{Name} → score {Item.Value}",
        SyncLogKind.Created => $"{Name} added to {TrackerLabel}",
        SyncLogKind.Removed => $"{Name} removed from {TrackerLabel}",
        SyncLogKind.Added => $"{Name} added",
        SyncLogKind.RemovedOnTracker => $"{Name} removed on {TrackerLabel}",
        _ => Name,
    };

    public string Detail
    {
        get
        {
            var what = Item.Kind switch
            {
                SyncLogKind.ProgressSent when Item.Previous is { } p && uint.TryParse(p, out var had) && uint.TryParse(Item.Value, out var now) && had > now
                    => $"Sent to {TrackerLabel} · lowered from {p}",
                SyncLogKind.ProgressSent when Item.Previous is { } p => $"Sent to {TrackerLabel} · {TrackerLabel} had {p}",
                SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent or SyncLogKind.Created or SyncLogKind.Removed
                    => $"Sent to {TrackerLabel}",
                SyncLogKind.ProgressPulled when Item.Previous is { } p => $"Changed on {TrackerLabel} · you were at Ch. {p}",
                SyncLogKind.StatusPulled when Item.Previous is { } p => $"Changed on {TrackerLabel} · was {StatusName(p)}",
                SyncLogKind.Added => $"From {TrackerLabel} · {FolderName(Item.Value)}",
                SyncLogKind.RemovedOnTracker => "Kept in your library and flagged",
                _ => $"Changed on {TrackerLabel}",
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

    public string UnlinkedText => UnlinkedCount == 1 ? $"1 {Core.PreferredName} title has no source yet" : $"{UnlinkedCount} {Core.PreferredName} titles have no source yet";

    public string RemovedText => RemovedCount == 1 ? $"1 title was removed on {Core.PreferredName}" : $"{RemovedCount} titles were removed on {Core.PreferredName}";

    public async Task LoadAsync(TrackerSync sync)
    {
        await Attempt(async () =>
        {
            var account = await Core.GetTrackerAccountAsync(Core.Preferred);
            IsSignedIn = account is not null;
            var titles = await Core.GetTrackedTitlesAsync(Core.Preferred);
            UnlinkedCount = titles.Count(t => t.TitleId is null && !t.Removed);
            RemovedCount = titles.Count(t => t.Removed);
            OnPropertyChanged(nameof(UnlinkedText));
            OnPropertyChanged(nameof(RemovedText));
            var queue = await Core.GetSyncQueueAsync(Core.Preferred);
            WaitingCount = queue.Length;
            var log = await Core.GetSyncLogAsync(100);
            var now = DateTime.Now;
            Activity.Clear();
            foreach (var item in log)
            {
                Activity.Add(new SyncLogRow(item, now));
            }
            HasActivity = Activity.Count > 0;

            var name = Core.PreferredName;
            Headline = account is null ? $"{name} · not connected"
                : sync.SignInNeeded is not null ? $"{name} · sign in again"
                : queue.Any(q => q.Error is not null) ? $"{name} · changes waiting"
                : $"{name} · in sync";
            var parts = new List<string>();
            if (account is not null)
            {
                parts.Add(sync.SignInNeeded is not null ? $"{account.Name} · the sign-in stopped working" : $"Signed in as {account.Name}");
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

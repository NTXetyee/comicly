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
        SyncLogKind.ProgressSent or SyncLogKind.ProgressPulled => L.F($"{Name} → Ch. {Item.Value}"),
        SyncLogKind.StatusSent or SyncLogKind.StatusPulled => $"{Name} → {StatusName(Item.Value)}",
        SyncLogKind.ScoreSent => L.F($"{Name} → score {Item.Value}"),
        SyncLogKind.Created => L.F($"{Name} added to {TrackerLabel}"),
        SyncLogKind.Removed => L.F($"{Name} removed from {TrackerLabel}"),
        SyncLogKind.Added => L.F($"{Name} added"),
        SyncLogKind.RemovedOnTracker => L.F($"{Name} removed on {TrackerLabel}"),
        _ => Name,
    };

    public string Detail
    {
        get
        {
            var what = Item.Kind switch
            {
                SyncLogKind.ProgressSent when Item.Previous is { } p && uint.TryParse(p, out var had) && uint.TryParse(Item.Value, out var now) && had > now
                    => L.F($"Sent to {TrackerLabel} · lowered from {p}"),
                SyncLogKind.ProgressSent when Item.Previous is { } p => L.F($"Sent to {TrackerLabel} · {TrackerLabel} had {p}"),
                SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent or SyncLogKind.Created or SyncLogKind.Removed
                    => L.F($"Sent to {TrackerLabel}"),
                SyncLogKind.ProgressPulled when Item.Previous is { } p => L.F($"Changed on {TrackerLabel} · you were at Ch. {p}"),
                SyncLogKind.StatusPulled when Item.Previous is { } p => L.F($"Changed on {TrackerLabel} · was {StatusName(p)}"),
                SyncLogKind.Added => L.F($"From {TrackerLabel} · {FolderName(Item.Value)}"),
                SyncLogKind.RemovedOnTracker => L.T("Kept in your library and flagged"),
                _ => L.F($"Changed on {TrackerLabel}"),
            };
            var parts = new List<string> { what, Ago(DateTimeOffset.FromUnixTimeSeconds(Item.At).LocalDateTime, now) };
            if (Item.Undone)
            {
                parts.Add(L.T("undone"));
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

    public string UndoName => L.F($"Undo: {Title}");

    public string AutomationName => $"{Title}, {Detail}";

    private string Name => Item.Title.Length > 0 ? Item.Title : L.T("A title");

    public static string StatusName(string anilist) => anilist switch
    {
        "CURRENT" => L.T("Reading"),
        "PLANNING" => L.T("Plan to Read"),
        "COMPLETED" => L.T("Completed"),
        "PAUSED" => L.T("On Hold"),
        "DROPPED" => L.T("Dropped"),
        "REPEATING" => L.T("Rereading"),
        _ => anilist,
    };

    public static string FolderName(string key) => key switch
    {
        "reading" => L.T("Reading"),
        "planning" => L.T("Plan to Read"),
        "completed" => L.T("Completed"),
        "on_hold" => L.T("On Hold"),
        "dropped" => L.T("Dropped"),
        "rereading" => L.T("Rereading"),
        _ => key,
    };

    public static string Ago(DateTime at, DateTime now)
    {
        var d = now - at;
        if (d.TotalMinutes < 1) return L.T("just now");
        if (d.TotalMinutes < 60) return L.F($"{(int)d.TotalMinutes} min ago");
        if (d.TotalHours < 24) return L.F($"{(int)d.TotalHours} h ago");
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

    public string UnlinkedText => UnlinkedCount == 1 ? L.F($"1 {Core.PreferredName} title has no source yet") : L.F($"{UnlinkedCount} {Core.PreferredName} titles have no source yet");

    public string RemovedText => RemovedCount == 1 ? L.F($"1 title was removed on {Core.PreferredName}") : L.F($"{RemovedCount} titles were removed on {Core.PreferredName}");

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
            Headline = account is null ? L.F($"{name} · not connected")
                : sync.SignInNeeded is not null ? L.F($"{name} · sign in again")
                : queue.Any(q => q.Error is not null) ? L.F($"{name} · changes waiting")
                : L.F($"{name} · in sync");
            var parts = new List<string>();
            if (account is not null)
            {
                parts.Add(sync.SignInNeeded is not null ? L.F($"{account.Name} · the sign-in stopped working") : L.F($"Signed in as {account.Name}"));
            }
            if (sync.LastSync is { } last)
            {
                parts.Add(L.F($"pulled {SyncLogRow.Ago(last, now)}"));
            }
            if (log.FirstOrDefault(l => l.Kind is SyncLogKind.ProgressSent or SyncLogKind.StatusSent or SyncLogKind.ScoreSent or SyncLogKind.Created or SyncLogKind.Removed) is { } pushed)
            {
                parts.Add(L.F($"pushed {SyncLogRow.Ago(DateTimeOffset.FromUnixTimeSeconds(pushed.At).LocalDateTime, now)}"));
            }
            parts.Add(queue.Length == 1 ? L.T("1 waiting") : L.F($"{queue.Length} waiting"));
            Summary = string.Join(" · ", parts);
            if (queue.FirstOrDefault(q => q.Error is not null)?.Error is { } why)
            {
                Summary += $"\n{L.Core(why)}";
            }
        }, busy: false);
    }

    public async Task UndoAsync(SyncLogRow row, TrackerSync sync)
    {
        await Attempt(() => Core.SyncUndoAsync(row.Item.Id), busy: false);
        await LoadAsync(sync);
    }
}

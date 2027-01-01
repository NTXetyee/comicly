using System.Collections.ObjectModel;
using System.Globalization;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

// Updates (L10) and library refresh ---------------------------------------------------------------
// Which titles to check, what counts as new and the skip rules are the core's (refresh_library,
// chapter_updates, core 0.16.0). The app decides when: F5, the Updates page's Refresh, and app open
// when "Refresh when the app opens" is on. A refresh is the tracker pull plus the source check.

/// <summary>Runs library refreshes, one at a time, and says how the last one went.</summary>
public sealed partial class LibraryRefresher : ObservableObject
{
    private readonly CoreHost _core;
    private readonly TrackerSync _sync;

    public LibraryRefresher(CoreHost core, TrackerSync sync)
    {
        _core = core;
        _sync = sync;
    }

    /// <summary>The app's own check for "Only on unmetered networks" (the core can't see the network).</summary>
    public Func<bool> NetworkAllowed { get; set; } = () => true;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanRefresh))]
    public partial bool IsRefreshing { get; private set; }

    public bool CanRefresh => !IsRefreshing;

    /// <summary>"Checked 12 titles at 9:41 PM: 3 new chapters" after a refresh; empty before.</summary>
    [ObservableProperty]
    public partial string StatusText { get; private set; } = "";

    /// <summary>A refresh found new chapters (for the notification).</summary>
    public event EventHandler<LibraryRefreshResult>? NewChapters;

    /// <summary>
    /// F5 / Refresh: the tracker pull and the source check together. <paramref name="automatic"/>
    /// (app open) respects "Only on unmetered networks" and pulls the tracker only when it's due.
    /// </summary>
    public async Task RefreshAsync(bool automatic = false)
    {
        if (IsRefreshing)
        {
            return;
        }
        IsRefreshing = true;
        try
        {
            var pull = _sync.SyncAsync(force: !automatic);
            AppSettings? settings = null;
            try
            {
                settings = await _core.GetSettingsAsync();
            }
            catch (CoreFailure)
            {
                // Defaults below.
            }
            if (settings is { RefreshWifiOnly: true } && !NetworkAllowed())
            {
                StatusText = L.T("Not checked for new chapters: this network is metered.");
                await pull;
                return;
            }
            try
            {
                var r = await _core.RefreshLibraryAsync();
                StatusText = Describe(r, DateTime.Now);
                if (r.NewChapters > 0 && settings?.NotifyNewChapters != false)
                {
                    NewChapters?.Invoke(this, r);
                }
            }
            catch (CoreFailure e)
            {
                StatusText = L.F($"Couldn't check for new chapters. {e.Message}");
            }
            await pull;
        }
        finally
        {
            IsRefreshing = false;
        }
    }

    public static string Describe(LibraryRefreshResult r, DateTime at)
    {
        var time = at.ToString("t", CultureInfo.CurrentCulture);
        if (r.Checked == 0 && r.Failed == 0)
        {
            // An empty library says so itself; a skipped one is the settings' doing.
            return r.Skipped == 0 ? "" : L.F($"Nothing checked at {time}: Settings › Library skips every title.");
        }
        var titles = r.Checked == 1 ? L.T("1 title") : L.F($"{r.Checked} titles");
        var found = r.NewChapters switch
        {
            0 => L.T("no new chapters"),
            1 => L.T("1 new chapter"),
            var n => L.F($"{n} new chapters"),
        };
        var text = L.F($"Checked {titles} at {time}: {found}");
        if (r.Failed > 0)
        {
            text += r.Failed == 1 ? L.T(". 1 title couldn't be checked") : L.F($". {r.Failed} titles couldn't be checked");
        }
        return text + ".";
    }

    /// <summary>Notification body: "3 new chapters of Ashen Crown and 2 more".</summary>
    public static string NotificationText(LibraryRefreshResult r)
    {
        var what = r.NewChapters == 1 ? L.T("1 new chapter") : L.F($"{r.NewChapters} new chapters");
        var whose = Whose(r.UpdatedTitles);
        return whose.Length == 0 ? what + "." : L.F($"{what} of {whose}.");
    }

    /// <summary>"Ashen Crown", "Ashen Crown and Nine Tides", "Ashen Crown and 2 more".</summary>
    public static string Whose(IReadOnlyList<string> titles) => titles.Count switch
    {
        0 => "",
        1 => titles[0],
        2 => L.F($"{titles[0]} and {titles[1]}"),
        _ => L.F($"{titles[0]} and {titles.Count - 1} more"),
    };
}

/// <summary>One new chapter in the Updates list.</summary>
public sealed record UpdateRow(ChapterUpdate Update)
{
    public string Title => Update.Title;
    public string? CoverUrl => Update.CoverUrl;
    public string SourceId => Update.SourceId;
    public string Key => Update.MangaKey;
    public Chapter Chapter => Update.Chapter;
    public bool Read => Update.Read;
    public bool Downloaded => Update.Downloaded;
    public DateTimeOffset FoundAt => DateTimeOffset.FromUnixTimeSeconds(Update.FoundAt).ToLocalTime();

    /// <summary>Read chapters stay in the list, dimmed, like the title page's read rows.</summary>
    public double RowOpacity => Read ? 0.55 : 1.0;

    public string ChapterText
    {
        get
        {
            var c = Update.Chapter;
            var number = c.Number is { } n ? L.F($"Ch. {n.ToString("0.##", CultureInfo.CurrentCulture)}") : null;
            return (number, string.IsNullOrWhiteSpace(c.Title)) switch
            {
                (null, true) => L.T("New chapter"),
                (null, false) => c.Title!,
                (_, true) => number,
                _ => $"{number} · {c.Title}",
            };
        }
    }

    public bool CanDownload => !Downloaded && !Update.Chapter.Locked;
    public string DownloadLabel => L.F($"Download {Title} {ChapterText}");
    public string AutomationName => $"{LanguageLabels.Spoken(Title, SourceId, Key)}, {ChapterText}{(Read ? ", " + L.T("read") : "")}{(Downloaded ? ", " + L.T("downloaded") : "")}";
}

public sealed class UpdateGroup(string header, IEnumerable<UpdateRow> rows) : ObservableCollection<UpdateRow>(rows)
{
    public string Header { get; } = header;
}

/// <summary>L10: new chapters across the library, grouped by the day they were found.</summary>
public sealed partial class UpdatesViewModel : CoreViewModel, IDisposable
{
    public const uint PageSize = 300;

    public UpdatesViewModel(CoreHost core, LibraryRefresher refresher)
        : base(core)
    {
        Refresher = refresher;
        Core.LibraryChanged += OnChanged;
        Core.DownloadsChanged += OnChanged;
    }

    public LibraryRefresher Refresher { get; }

    public ObservableCollection<UpdateGroup> Groups { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsEmpty))]
    public partial int Count { get; private set; } = -1;

    /// <summary>After the first load, with nothing found.</summary>
    public bool IsEmpty => Count == 0;

    public async Task LoadAsync() => await Attempt(async () =>
    {
        var updates = await Core.GetChapterUpdatesAsync(PageSize, 0);
        var groups = new List<UpdateGroup>();
        var today = DateTime.Today;
        foreach (var day in updates.Select(u => new UpdateRow(u)).GroupBy(r => r.FoundAt.LocalDateTime.Date).OrderByDescending(g => g.Key))
        {
            var header = day.Key == today ? L.T("Today")
                : day.Key == today.AddDays(-1) ? L.T("Yesterday")
                : Models.Days.Heading(day.Key, today);
            groups.Add(new UpdateGroup(header, day));
        }
        Groups.Clear();
        foreach (var g in groups)
        {
            Groups.Add(g);
        }
        Count = updates.Length;
    }, busy: false);

    public Task<string?> DownloadAsync(UpdateRow row) =>
        Attempt(() => Core.EnqueueDownloadsAsync(row.SourceId, row.Key, [row.Chapter]));

    public Task<string?> MarkReadAsync(UpdateRow row, bool read) =>
        Attempt(() => Core.MarkReadAsync(row.SourceId, row.Key, [row.Chapter.Key], read));

    /// <summary>The reader at this chapter, with the title's stored chapter list.</summary>
    public async Task<ReaderRef?> ReaderForAsync(UpdateRow row)
    {
        ReaderRef? reader = null;
        await Attempt(async () =>
        {
            IReadOnlyList<Chapter> chapters = await Core.GetStoredChaptersAsync(row.SourceId, row.Key);
            reader = new ReaderRef(row.SourceId, row.Key, row.Title, chapters, row.Chapter);
        }, busy: false);
        return reader;
    }

    public void Dispose()
    {
        Core.LibraryChanged -= OnChanged;
        Core.DownloadsChanged -= OnChanged;
    }

    private async void OnChanged(object? sender, EventArgs e)
    {
        try { await LoadAsync(); } catch (Exception) { }
    }
}

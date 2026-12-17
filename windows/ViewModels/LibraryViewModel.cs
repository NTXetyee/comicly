using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Library sort orders the app can work out today (L3; the rest wait for the core).</summary>
public enum LibrarySort
{
    LastRead,
    Title,
    UnreadCount,
}

/// <summary>
/// L3 sort and filter. STUB (CORE_REQUESTS #19): the core's library() has no sort or filter and
/// AppSettings has no field for them, so Windows sorts and filters the list itself and keeps the
/// choice in windows-ui.json. Replace with the core's version when it lands.
/// </summary>
public sealed record LibraryViewOptions(
    LibrarySort Sort = LibrarySort.LastRead,
    bool Reversed = false,
    bool OnlyUnread = false,
    bool OnlyDownloaded = false)
{
    public bool IsFiltered => OnlyUnread || OnlyDownloaded;

    public IEnumerable<LibraryEntry> Apply(IEnumerable<LibraryEntry> items, IReadOnlyDictionary<long, int> readRank)
    {
        var shown = items.Where(i => (!OnlyUnread || i.UnreadCount > 0) && (!OnlyDownloaded || i.DownloadedCount > 0));
        var byName = StringComparer.CurrentCultureIgnoreCase;
        IOrderedEnumerable<LibraryEntry> sorted = Sort switch
        {
            // Read most recently first; never read last, by name.
            LibrarySort.LastRead => shown.OrderBy(i => readRank.GetValueOrDefault(i.TitleId, int.MaxValue)).ThenBy(i => i.Name, byName),
            LibrarySort.UnreadCount => shown.OrderByDescending(i => i.UnreadCount).ThenBy(i => i.Name, byName),
            _ => shown.OrderBy(i => i.Name, byName),
        };
        return Reversed ? sorted.Reverse() : sorted;
    }
}

/// <summary>A cover in the library grid or a row in the list, with the badges the settings ask for.</summary>
public sealed record LibraryCard(LibraryEntry Entry, AppSettings Settings, string SourceName = "", bool SignedIn = false)
{
    /// <summary>
    /// Tracker badge (M3): always for a title removed on the tracker (red flag, design 3.2); "not on your tracker"
    /// for an untracked title while signed in and the tracker badge is on. Null hides it.
    /// </summary>
    public string? TrackerFlag => Entry.TrackerRemoved ? RemovedFlag
        : SignedIn && Settings.BadgeTrackerStatus && !Entry.Tracked ? NotTrackedFlag : null;

    public const string RemovedFlag = "Removed on your tracker";
    public const string NotTrackedFlag = "Not on your tracker";

    public string Name => Entry.Name;
    public string? CoverUrl => Entry.CoverUrl;
    public string SourceId => Entry.SourceId;
    public bool ShowUnread => Settings.BadgeUnread && Entry.UnreadCount > 0;
    public bool ShowDownloaded => Settings.BadgeDownloaded && Entry.DownloadedCount > 0;
    public string UnreadText => Entry.UnreadCount.ToString(System.Globalization.CultureInfo.CurrentCulture);
    public string DownloadedText => Entry.DownloadedCount.ToString(System.Globalization.CultureInfo.CurrentCulture);
    public bool TitleOnCover => Settings.CoverTitle == CoverTitle.OnCover;
    public bool TitleBelow => Settings.CoverTitle == CoverTitle.Below;
    public bool TitleHidden => Settings.CoverTitle == CoverTitle.Hidden;

    /// <summary>Badge texts for the cover card; null hides the badge.</summary>
    public string? UnreadBadge => ShowUnread ? UnreadText : null;
    public string? DownloadedBadge => ShowDownloaded ? DownloadedText : null;

    public string AutomationName
    {
        get
        {
            var parts = new List<string> { Name };
            if (ShowUnread)
            {
                parts.Add($"{Entry.UnreadCount} unread");
            }
            if (ShowDownloaded)
            {
                parts.Add($"{Entry.DownloadedCount} downloaded");
            }
            if (TrackerFlag is { } flag)
            {
                parts.Add(flag);
            }
            return string.Join(", ", parts);
        }
    }

    public TitleRef ToRef() => new(Entry.SourceId, Entry.Key, Entry.Name, Entry.CoverUrl);
}

/// <summary>Library page (L1/L2, and L12 while the library is empty).</summary>
public sealed partial class LibraryViewModel : ObservableObject, IDisposable
{
    private readonly CoreHost _core;

    public LibraryViewModel(CoreHost core)
    {
        _core = core;
        _core.LibraryChanged += OnChanged;
        _core.FoldersChanged += OnChanged;
        _core.SettingsChanged += OnSettingsChanged;
        _core.HistoryChanged += OnHistoryChanged;
        _core.ChapterDownloaded += OnChapterDownloaded;
    }

    // The downloaded badge counts finished chapters.
    private void OnChapterDownloaded(object? sender, Comicly.Core.CoreEvent.ChapterDownloaded e) => OnChanged(sender, EventArgs.Empty);

    /// <summary>
    /// L4: queues the title's unread chapters (oldest first), or with <paramref name="upscaled"/> "Download
    /// unread upscaled" (M4: downloaded ones only get upscaled). Returns how many, or null on an error.
    /// </summary>
    public async Task<int?> DownloadUnreadAsync(LibraryCard card, bool upscaled = false)
    {
        try
        {
            var (sourceId, key) = (card.Entry.SourceId, card.Entry.Key);
            var result = await _core.GetMangaWithChaptersAsync(sourceId, key);
            var read = (await _core.GetChapterProgressAsync(sourceId, key))
                .Where(p => p.Read).Select(p => p.ChapterKey).ToHashSet();
            var queue = (await _core.GetDownloadsAsync()).Where(d => d.SourceId == sourceId && d.MangaKey == key).ToList();
            // Already queued counts as handled too, so a second click says "nothing to download".
            var done = upscaled
                ? (await _core.GetUpscaledChaptersAsync(sourceId, key)).Select(u => u.ChapterKey)
                    .Concat(queue.Where(d => d.Upscale > 0).Select(d => d.Chapter.Key)).ToHashSet()
                : (await _core.GetDownloadedChaptersAsync(sourceId, key)).Concat(queue.Select(d => d.Chapter.Key)).ToHashSet();
            var chapters = result.Chapters.Reverse()
                .Where(c => !read.Contains(c.Key) && !done.Contains(c.Key) && !c.Locked).ToList();
            if (chapters.Count > 0)
            {
                await (upscaled
                    ? _core.EnqueueUpscaledDownloadsAsync(sourceId, key, chapters)
                    : _core.EnqueueDownloadsAsync(sourceId, key, chapters));
            }
            ErrorMessage = null;
            return chapters.Count;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
            return null;
        }
    }

    // Resume button (settings: "Floating button continues your last read title") ----------------

    /// <summary>The title read most recently (history entry with a chapter), for the floating button.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowResumeButton), nameof(ResumeButtonText))]
    public partial HistoryEntry? LastRead { get; private set; }

    /// <summary>Only where the title is: a folder without it would show a button for something not on the page (U8).</summary>
    public bool ShowResumeButton => _settings.ResumeButton && LastRead is { } h && !IsEmpty && _all.Any(t => t.TitleId == h.TitleId);

    public string ResumeButtonText => LastRead is { } h ? $"Continue {h.Title}" : "";

    private async void OnHistoryChanged(object? sender, EventArgs e) => await LoadLastReadAsync();

    private async Task LoadLastReadAsync()
    {
        try
        {
            // The newest entries are enough: one of them is normally a read chapter.
            LastRead = (await _core.GetHistoryAsync(20, 0)).FirstOrDefault(h => h.ChapterKey is not null);
        }
        catch (CoreFailure)
        {
            LastRead = null;
        }
        OnPropertyChanged(nameof(ShowResumeButton));
    }

    /// <summary>Covers per row (core grid_columns_landscape, which Windows uses for its grid).</summary>
    [ObservableProperty]
    public partial int Columns { get; private set; } = 5;

    /// <summary>Covers per row when the window is taller than it is wide (portrait).</summary>
    [ObservableProperty]
    public partial int ColumnsPortrait { get; private set; } = 3;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(TitleBelowCover), nameof(TitleOnCover))]
    public partial CoverTitle CoverTitle { get; private set; } = CoverTitle.OnCover;

    public bool TitleBelowCover => CoverTitle == CoverTitle.Below;
    public bool TitleOnCover => CoverTitle == CoverTitle.OnCover;

    public ObservableCollection<LibraryCard> Items { get; } = [];

    /// <summary>Grid (L1) or list (L2), saved in the core (library_list_view).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowGridLayout), nameof(ShowListLayout))]
    public partial bool IsListLayout { get; set; }

    public bool ShowGridLayout => ShowGrid && !IsListLayout;
    public bool ShowListLayout => ShowGrid && IsListLayout;

    /// <summary>What clicking a cover does (CoverTapAction).</summary>
    public CoverTapAction TapAction => _settings.TapOnCover;

    /// <summary>The reader where this title was left off (core resume point).</summary>
    public Task<ReaderRef?> ResumeAsync(string sourceId, string key, string title) =>
        ReaderRef.ResumeAsync(_core, sourceId, key, title);

    private AppSettings _settings = ShellViewModel.Defaults;
    private bool _applyingLayout;

    partial void OnIsListLayoutChanged(bool value)
    {
        if (_applyingLayout || _settings.LibraryListView == value)
        {
            return;
        }
        _settings = _settings with { LibraryListView = value };
        _ = SaveLayoutAsync(value);
    }

    private async Task SaveLayoutAsync(bool listView)
    {
        try
        {
            await _core.SetSettingsAsync((await _core.GetSettingsAsync()) with { LibraryListView = listView });
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    /// <summary>Null shows every title ("All").</summary>
    [ObservableProperty]
    public partial long? FolderId { get; private set; }

    [ObservableProperty]
    public partial string FolderName { get; private set; } = ShellViewModel.AllFolderName;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmptyState), nameof(ShowGrid), nameof(ShowGridLayout), nameof(ShowListLayout))]
    public partial bool IsEmpty { get; private set; } = true;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmptyState), nameof(ShowGrid))]
    public partial bool IsLoading { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; private set; }

    public bool HasError => ErrorMessage is not null;

    public bool ShowEmptyState => IsEmpty;
    public bool ShowGrid => !IsEmpty;

    /// <summary>Page subtitle: the folder being shown.</summary>
    public string Subtitle => FolderId is null ? "All titles" : FolderName;

    /// <summary>Page header, like Windows Settings: "Library" for All, "Library › On Hold" for a folder.</summary>
    public IReadOnlyList<string> Crumbs => FolderId is null ? ["Library"] : ["Library", FolderName];

    // Sort and filter (L3) -------------------------------------------------------------------

    private IReadOnlyList<LibraryEntry> _all = [];
    private bool _libraryHasTitles;
    private IReadOnlyDictionary<long, int> _readRank = new Dictionary<long, int>();
    private Dictionary<string, string> _names = [];
    private bool _signedIn;

    /// <summary>Signed in to AniList: the library shows the sync line (L8) and tracker badges.</summary>
    [ObservableProperty]
    public partial bool IsSignedIn { get; private set; }

    /// <summary>Kept for the app's run; the page loads and saves it with the UI prefs.</summary>
    public static LibraryViewOptions Options { get; set; } = new();

    public LibraryViewOptions CurrentOptions => Options;

    /// <summary>The library has titles, but this folder has none (B2).</summary>
    [ObservableProperty]
    public partial bool FolderEmpty { get; private set; }

    /// <summary>The library has titles, but none pass the filters.</summary>
    [ObservableProperty]
    public partial bool NothingMatches { get; private set; }

    public void SetOptions(LibraryViewOptions options)
    {
        Options = options;
        OnPropertyChanged(nameof(CurrentOptions));
        ApplyOptions();
    }

    private void ApplyOptions()
    {
        Items.Clear();
        foreach (var i in Options.Apply(_all, _readRank))
        {
            Items.Add(new LibraryCard(i, _settings, _names.GetValueOrDefault(i.SourceId, i.SourceId), _signedIn));
        }
        IsEmpty = !_libraryHasTitles;
        FolderEmpty = _libraryHasTitles && _all.Count == 0;
        NothingMatches = _all.Count > 0 && Items.Count == 0;
    }

    // Position of each title in history (0 = read most recently).
    private async Task<IReadOnlyDictionary<long, int>> LoadReadRankAsync()
    {
        var rank = new Dictionary<long, int>();
        try
        {
            var history = await _core.GetHistoryAsync(1000, 0);
            for (var i = 0; i < history.Length; i++)
            {
                rank.TryAdd(history[i].TitleId, i);
            }
        }
        catch (CoreFailure)
        {
            // Falls back to name order.
        }
        return rank;
    }

    /// <summary>U6: remove from the context menu; the list reloads on the core's LibraryChanged.</summary>
    public async Task RemoveAsync(LibraryCard card)
    {
        try
        {
            await _core.RemoveFromLibraryAsync(card.Entry.TitleId);
            ErrorMessage = null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    public async Task LoadAsync(long? folderId)
    {
        FolderId = folderId;
        await LoadSettingsAsync();
        IsLoading = true;
        try
        {
            if (folderId is { } id)
            {
                var folder = (await _core.GetFoldersAsync()).FirstOrDefault(f => f.Id == id);
                FolderName = folder?.Name ?? ShellViewModel.AllFolderName;
            }
            else
            {
                FolderName = ShellViewModel.AllFolderName;
            }
            OnPropertyChanged(nameof(Subtitle));
            OnPropertyChanged(nameof(Crumbs));

            _all = await _core.GetLibraryAsync(folderId);
            // B2 (2026-12-17): an empty folder is not an empty library.
            _libraryHasTitles = folderId is null ? _all.Count > 0 : (await _core.GetLibraryAsync(null)).Count > 0;
            try
            {
                _signedIn = await _core.GetTrackerAccountAsync(_core.Preferred) is not null;
            }
            catch (CoreFailure)
            {
                _signedIn = false;
            }
            IsSignedIn = _signedIn;
            _readRank = await LoadReadRankAsync();
            var names = new Dictionary<string, string>();
            try
            {
                foreach (var source in await _core.GetInstalledSourcesAsync())
                {
                    names[source.Id] = source.Name;
                }
            }
            catch (CoreFailure)
            {
                // Names are cosmetic; fall back to ids.
            }
            _names = names;
            ApplyOptions();
            ErrorMessage = null;
            await LoadLastReadAsync();
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
        finally
        {
            IsLoading = false;
        }
    }

    private async Task LoadSettingsAsync()
    {
        try
        {
            var s = await _core.GetSettingsAsync();
            var badgesChanged = s.BadgeUnread != _settings.BadgeUnread || s.BadgeDownloaded != _settings.BadgeDownloaded || s.CoverTitle != _settings.CoverTitle
                || s.BadgeTrackerStatus != _settings.BadgeTrackerStatus;
            _settings = s;
            _applyingLayout = true;
            IsListLayout = s.LibraryListView;
            _applyingLayout = false;
            Columns = s.GridColumnsLandscape;
            ColumnsPortrait = s.GridColumnsPortrait;
            CoverTitle = s.CoverTitle;
            if (badgesChanged)
            {
                var cards = Items.Select(c => c with { Settings = s }).ToList();
                Items.Clear();
                foreach (var c in cards)
                {
                    Items.Add(c);
                }
            }
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    private async void OnSettingsChanged(object? sender, EventArgs e)
    {
        try
        {
            await LoadSettingsAsync();
            OnPropertyChanged(nameof(ShowResumeButton));
        }
        catch (Exception)
        {
            // Reported through ErrorMessage.
        }
    }

    public void Dispose()
    {
        _core.SettingsChanged -= OnSettingsChanged;
        _core.LibraryChanged -= OnChanged;
        _core.FoldersChanged -= OnChanged;
        _core.ChapterDownloaded -= OnChapterDownloaded;
    }

    private async void OnChanged(object? sender, EventArgs e)
    {
        try
        {
            await LoadAsync(FolderId);
        }
        catch (Exception)
        {
            // LoadAsync reports core errors itself.
        }
    }
}

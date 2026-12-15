using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>A cover in the library grid or a row in the list, with the badges the settings ask for.</summary>
public sealed record LibraryCard(LibraryEntry Entry, AppSettings Settings, string SourceName = "")
{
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

    /// <summary>L4: queues the title's unread chapters (oldest first). Returns how many, or null on an error.</summary>
    public async Task<int?> DownloadUnreadAsync(LibraryCard card)
    {
        try
        {
            var result = await _core.GetMangaWithChaptersAsync(card.Entry.SourceId, card.Entry.Key);
            var read = (await _core.GetChapterProgressAsync(card.Entry.SourceId, card.Entry.Key))
                .Where(p => p.Read).Select(p => p.ChapterKey).ToHashSet();
            var downloaded = (await _core.GetDownloadedChaptersAsync(card.Entry.SourceId, card.Entry.Key)).ToHashSet();
            // Already queued counts as handled too, so a second click says "nothing to download".
            downloaded.UnionWith((await _core.GetDownloadsAsync())
                .Where(d => d.SourceId == card.Entry.SourceId && d.MangaKey == card.Entry.Key)
                .Select(d => d.Chapter.Key));
            var chapters = result.Chapters.Reverse()
                .Where(c => !read.Contains(c.Key) && !downloaded.Contains(c.Key) && !c.Locked).ToList();
            if (chapters.Count > 0)
            {
                await _core.EnqueueDownloadsAsync(card.Entry.SourceId, card.Entry.Key, chapters);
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

    public bool ShowResumeButton => _settings.ResumeButton && LastRead is not null && !IsEmpty;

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

    /// <summary>What clicking a cover does (CoverTapAction). Resume reading opens details until M2.</summary>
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

            var items = await _core.GetLibraryAsync(folderId);
            Items.Clear();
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
            foreach (var i in items)
            {
                Items.Add(new LibraryCard(i, _settings, names.GetValueOrDefault(i.SourceId, i.SourceId)));
            }
            IsEmpty = Items.Count == 0;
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
            var badgesChanged = s.BadgeUnread != _settings.BadgeUnread || s.BadgeDownloaded != _settings.BadgeDownloaded || s.CoverTitle != _settings.CoverTitle;
            _settings = s;
            _applyingLayout = true;
            IsListLayout = s.LibraryListView;
            _applyingLayout = false;
            Columns = s.GridColumnsLandscape;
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

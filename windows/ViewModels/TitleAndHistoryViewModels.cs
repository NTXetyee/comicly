using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Navigation parameter for the title page.</summary>
public sealed record TitleRef(string SourceId, string Key, string? Title = null, string? CoverUrl = null);

// Title page (M1/M2, M9) -----------------------------------------------------------------

/// <summary>
/// W5.6: the chapter actions that apply to some chapters. An action shows when it changes at least
/// one of them (Download for one not downloaded or queued, Mark unread for one read or started…).
/// </summary>
public sealed record ChapterActions(bool Download, bool DeleteDownload, bool MarkRead, bool MarkUnread, bool DownloadUpscaled = false)
{
    /// <param name="canUpscale">This device can upscale (M4): "Download upscaled" shows only then.</param>
    public static ChapterActions For(IReadOnlyCollection<ChapterRow> rows, bool canUpscale = false) => new(
        Download: rows.Any(r => !r.IsDownloaded && r.QueueState is null && !r.Chapter.Locked && !r.IsOwnFile),
        DeleteDownload: rows.Any(r => r.IsDownloaded),
        MarkRead: rows.Any(r => !r.IsRead),
        MarkUnread: rows.Any(r => r.IsRead || r.HasProgressText),
        DownloadUpscaled: canUpscale && rows.Any(r => r.CanDownloadUpscaled));
}

public sealed record ChapterRow(Chapter Chapter, ChapterProgress? Progress = null)
{
    public bool IsRead => Progress?.Read == true;

    /// <summary>One of the reader's own files: it is on this PC already.</summary>
    public bool IsOwnFile { get; init; }

    /// <summary>All pages are on disk (reads offline).</summary>
    public bool IsDownloaded { get; init; }

    /// <summary>In the download queue: queued, downloading, paused or failed.</summary>
    public DownloadState? QueueState { get; init; }

    /// <summary>Saved upscaled at this scale ("Download upscaled", M4); 0 when not.</summary>
    public uint UpscaledScale { get; init; }

    /// <summary>In the queue to be upscaled at this scale; 0 for a plain download or none.</summary>
    public uint QueueUpscale { get; init; }

    public bool IsUpscaled => UpscaledScale > 0;

    /// <summary>"Download upscaled" would change something: not upscaled or on its way to it.</summary>
    public bool CanDownloadUpscaled => !IsUpscaled && QueueUpscale == 0 && !Chapter.Locked && !IsOwnFile;

    /// <summary>Export as CBZ: from the download, or from the source unless the chapter is locked there.</summary>
    public bool CanExport => (IsDownloaded || !Chapter.Locked) && !IsOwnFile;

    /// <summary>M1: " · " and "Upscaled 2×" after the date and group (the badge is in the accent colour).</summary>
    public string UpscaledSeparator => IsUpscaled && Subtitle.Length > 0 ? " · " : "";

    public string UpscaledText => IsUpscaled ? L.F($"Upscaled {UpscaledScale}×") : "";

    public bool HasDownloadMark => IsDownloaded || QueueState is not null;

    /// <summary>Segoe Fluent: downloaded (check), failed (warning), in the queue (download arrow).</summary>
    public string DownloadGlyph => IsDownloaded ? "\uE73E" : QueueState == DownloadState.Failed ? "\uE7BA" : "\uE896";

    public string DownloadText => (QueueState, IsDownloaded) switch
    {
        (DownloadState.Upscaling, _) => L.T("Downloaded, upscaling"),
        (DownloadState.WaitingToUpscale, _) => L.T("Downloaded, waiting to upscale"),
        (DownloadState.Paused, true) => L.T("Downloaded, upscaling paused"),
        (DownloadState.Failed, true) => L.T("Downloaded, upscaling failed"),
        (_, true) => IsUpscaled ? L.F($"Downloaded, upscaled {UpscaledScale}×") : L.T("Downloaded"),
        (DownloadState.Downloading, _) => L.T("Downloading"),
        (DownloadState.Paused, _) => L.T("Download paused"),
        (DownloadState.Failed, _) => L.T("Download failed"),
        (DownloadState.Queued, _) => L.T("Waiting to download"),
        _ => "",
    };

    /// <summary>Read chapters are dimmed (the list's own text colours, at lower opacity).</summary>
    public double ContentOpacity => IsRead ? 0.5 : 1.0;

    /// <summary>Where Start / Continue opens: its play button stays visible (W35).</summary>
    public bool IsResume { get; init; }

    public double PlayOpacity => IsResume ? 1.0 : 0.0;

    /// <summary>"Page 5 of 12" for a chapter in progress; empty otherwise.</summary>
    public string ProgressText => Progress is { Read: false, Page: > 0 } p
        ? p.PageCount is { } count ? L.F($"Page {p.Page + 1} of {count}") : L.F($"Page {p.Page + 1}")
        : "";

    public bool HasProgressText => ProgressText.Length > 0;

    /// <summary>Where the reader opens this chapter: the saved page, unless it was finished.</summary>
    public uint StartPage => Progress is { Read: false } p ? p.Page : 0;

    public string Title
    {
        get
        {
            var number = Chapter.Number is { } n ? L.F($"Chapter {n.ToString("0.##", CultureInfo.CurrentCulture)}") : null;
            var volume = Chapter.Volume is { } v ? L.F($"Vol. {v.ToString("0.##", CultureInfo.CurrentCulture)}") : null;
            var head = string.Join(" ", new[] { volume, number }.Where(s => s is not null));
            return (head.Length, string.IsNullOrWhiteSpace(Chapter.Title)) switch
            {
                (0, true) => L.T("Untitled chapter"),
                (0, false) => Chapter.Title!,
                (_, true) => head,
                _ => $"{head} · {Chapter.Title}",
            };
        }
    }

    public string Subtitle
    {
        get
        {
            var parts = new List<string>();
            if (Chapter.DateUploaded is { } d)
            {
                parts.Add(DateTimeOffset.FromUnixTimeSeconds(d).LocalDateTime.ToString("d", CultureInfo.CurrentCulture));
            }
            if (Chapter.Scanlators.Length > 0)
            {
                parts.Add(string.Join(", ", Chapter.Scanlators));
            }
            if (Chapter.Locked)
            {
                parts.Add(L.T("Locked"));
            }
            return string.Join(" · ", parts);
        }
    }

    public string AutomationName
    {
        get
        {
            var parts = new List<string> { Title };
            if (Subtitle.Length > 0)
            {
                parts.Add(Subtitle);
            }
            if (IsRead)
            {
                parts.Add(L.T("read"));
            }
            if (DownloadText.Length > 0)
            {
                parts.Add(L.Lower(DownloadText));
            }
            else if (HasProgressText)
            {
                parts.Add(ProgressText);
            }
            return string.Join(", ", parts);
        }
    }
}

/// <summary>A folder in the add-to-library picker.</summary>
public sealed partial class FolderChoiceViewModel(FolderInfo folder, bool selected) : ObservableObject
{
    public FolderInfo Folder { get; } = folder;
    public long Id => Folder.Id;
    public string Name => Folder.Name;
    public string Kind => Folder.IsTracker ? L.T("Tracker status") : L.T("Folder");

    [ObservableProperty]
    public partial bool IsSelected { get; set; } = selected;
}

/// <summary>Title page: details, chapters, add to / remove from library and folders, downloads.</summary>
public sealed partial class TitleViewModel : CoreViewModel, IDisposable
{
    public TitleViewModel(CoreHost core, TitleRef title) : base(core)
    {
        Ref = title;
        Core.DownloadsChanged += OnDownloadsChanged;
        Core.ChapterDownloaded += OnChapterDownloaded;
        Core.TrackersChanged += OnTrackersChanged;
        Core.LibraryChanged += OnTrackersChanged;
    }

    public TitleRef Ref { get; }

    public void Dispose()
    {
        Core.DownloadsChanged -= OnDownloadsChanged;
        Core.ChapterDownloaded -= OnChapterDownloaded;
        Core.TrackersChanged -= OnTrackersChanged;
        Core.LibraryChanged -= OnTrackersChanged;
    }

    // Tracking (M1 tracker chip and tile, M6) ---------------------------------------------------

    private bool _trackingQueued;

    private async void OnTrackersChanged(object? sender, EventArgs e)
    {
        // Adding a title puts it on AniList in the background: show it when it lands.
        if (_trackingQueued)
        {
            return;
        }
        _trackingQueued = true;
        await Task.Delay(300);
        _trackingQueued = false;
        await LoadTrackingAsync();
    }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(TrackerLine), nameof(TrackerTileText), nameof(IsTracked), nameof(FolderTileText), nameof(TrackerTileName))]
    public partial TrackedTitle? Tracked { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(TrackerLine), nameof(TrackerTileText), nameof(TrackerTileName))]
    public partial bool IsSignedIn { get; private set; }

    /// <summary>A change to this title waits in the sync queue.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(TrackerLine))]
    public partial bool Sending { get; private set; }

    public bool IsTracked => Tracked is { Removed: false };

    /// <summary>Under the source name: "AniList · Ch. 97 synced" (the preferred tracker), or why it isn't.</summary>
    public string TrackerLine => !IsSignedIn || !InLibrary ? ""
        : Tracked is null ? L.F($"Not on {Core.PreferredName}")
        : Tracked.Removed ? L.F($"Removed on {TrackerNames.Name(Tracked.Tracker)}")
        : Sending ? L.F($"{TrackerNames.Name(Tracked.Tracker)} · waiting to send")
        : Tracked.Progress > 0 ? L.F($"{TrackerNames.Name(Tracked.Tracker)} · Ch. {Tracked.Progress} synced") : L.F($"{TrackerNames.Name(Tracked.Tracker)} · not started");

    public string TrackerTileText => IsTracked ? TrackerNames.Name(Tracked!.Tracker) : L.T("Tracking");

    /// <summary>W6.1: the Tracking tile's tooltip. A title outside the library can't be tracked yet.</summary>
    public string TrackingTileTip => TrackingTip(InLibrary);

    public static string TrackingTip(bool inLibrary) => inLibrary ? L.T("Tracking") : L.T("Add to library first");

    public string TrackerTileName => IsTracked ? L.F($"Tracking on {TrackerNames.Name(Tracked!.Tracker)}: {StatusChoice.NameOf(Tracked!.Status)}, chapter {Tracked.Progress}") : L.T("Tracking");

    /// <summary>The library tile: the tracker status folder (Reading…) or "In library".</summary>
    public string FolderTileText => Tracked is { Removed: false } t ? StatusChoice.NameOf(t.Status) : L.T("In library");

    partial void OnTitleIdChanged(long? value)
    {
        _ = LoadTrackingAsync();
        _ = RefreshCompletedFolderAsync();
        _ = PullTrackerAsync();
    }

    /// <summary>
    /// Design, sync triggers: opening the title page fetches just this entry from the preferred
    /// tracker. A change made there shows here at once (read marks, folder, the tracker line).
    /// </summary>
    private async Task PullTrackerAsync()
    {
        if (TitleId is not { } id)
        {
            return;
        }
        try
        {
            if (await Core.TrackerPullTitleAsync(id))
            {
                await RefreshProgressAsync();
                await RefreshCompletedFolderAsync();
            }
        }
        catch (CoreFailure)
        {
            // Offline or signed out: the page shows what the last sync brought.
        }
    }

    public async Task LoadTrackingAsync()
    {
        try
        {
            IsSignedIn = await Core.GetTrackerAccountAsync(Core.Preferred) is not null;
            var tracked = TitleId is { } id ? await Core.GetTrackedTitleAsync(id) : null;
            // B20: a change still on its way shows as waiting, not as the tracker's older state.
            Sending = tracked is { Removed: false } t && (await Core.GetSyncQueueAsync(t.Tracker)).Any(q => q.MediaId == t.MediaId);
            Tracked = tracked;
            if (TitleId is { } tid && Details?.CoverUrl is not { Length: > 0 } && Ref.CoverUrl is not { Length: > 0 })
            {
                FallbackCover = await Core.GetTitleCoverFallbackAsync(tid);
            }
        }
        catch (CoreFailure)
        {
            // The chip stays empty.
        }
    }

    /// <summary>The tracker's cover when the source has none (CORE_REQUESTS #14).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CoverUrl))]
    public partial string? FallbackCover { get; private set; }

    // Downloads (M3/M4) ----------------------------------------------------------------------

    private async void OnDownloadsChanged(object? sender, EventArgs e) => await RefreshDownloadsAsync();

    private async void OnChapterDownloaded(object? sender, CoreEvent.ChapterDownloaded e)
    {
        if (e.SourceId == Ref.SourceId && e.MangaKey == Ref.Key)
        {
            await RefreshDownloadsAsync();
        }
    }

    /// <summary>Which chapters are on disk or in the queue.</summary>
    public async Task RefreshDownloadsAsync()
    {
        try
        {
            var downloaded = (await Core.GetDownloadedChaptersAsync(Ref.SourceId, Ref.Key)).ToHashSet();
            var upscaled = (await Core.GetUpscaledChaptersAsync(Ref.SourceId, Ref.Key))
                .ToDictionary(u => u.ChapterKey, u => u.Scale);
            var queue = (await Core.GetDownloadsAsync())
                .Where(d => d.SourceId == Ref.SourceId && d.MangaKey == Ref.Key)
                .GroupBy(d => d.Chapter.Key)
                .ToDictionary(g => g.Key, g => g.First());
            for (var i = 0; i < Chapters.Count; i++)
            {
                var key = Chapters[i].Chapter.Key;
                var queued = queue.GetValueOrDefault(key);
                var updated = Chapters[i] with
                {
                    IsDownloaded = downloaded.Contains(key),
                    QueueState = queued?.State,
                    QueueUpscale = queued?.Upscale ?? 0,
                    UpscaledScale = upscaled.GetValueOrDefault(key),
                };
                if (updated != Chapters[i])
                {
                    ReplaceRow(i, updated);
                }
            }
            OnPropertyChanged(nameof(DownloadedCount));
            OnPropertyChanged(nameof(UnreadToDownload));
            OnPropertyChanged(nameof(UnreadToUpscale));
        }
        catch (CoreFailure)
        {
            // The chapters still open.
        }
    }

    public int DownloadedCount => Chapters.Count(c => c.IsDownloaded);

    /// <summary>
    /// True while a row is swapped for its updated copy, so the list's selection (W35) can tell a
    /// replacement from the user deselecting the row.
    /// </summary>
    public bool ReplacingRow { get; private set; }

    private void ReplaceRow(int index, ChapterRow row)
    {
        ReplacingRow = true;
        try
        {
            Chapters[index] = row;
        }
        finally
        {
            ReplacingRow = false;
        }
    }

    /// <summary>Unread chapters not downloaded or queued yet.</summary>
    public int UnreadToDownload => Chapters.Count(c => !c.IsRead && !c.HasDownloadMark && !c.Chapter.Locked);

    public Task DownloadAsync(IReadOnlyList<ChapterRow> rows)
    {
        // Oldest first, so the queue follows reading order (the source lists newest first).
        var chapters = rows.Where(r => !r.IsDownloaded && !r.Chapter.Locked)
            .OrderByDescending(r => Chapters.IndexOf(r)).Select(r => r.Chapter).ToList();
        return chapters.Count == 0 ? Task.CompletedTask
            : Attempt(() => Core.EnqueueDownloadsAsync(Ref.SourceId, Ref.Key, chapters), busy: false);
    }

    public Task DownloadUnreadAsync() => DownloadAsync(Chapters.Where(c => !c.IsRead).ToList());

    /// <summary>"Download upscaled" (M3, M4): downloads what isn't, then upscales (core, design 5.2).</summary>
    public Task DownloadUpscaledAsync(IReadOnlyList<ChapterRow> rows)
    {
        var chapters = rows.Where(r => r.CanDownloadUpscaled)
            .OrderByDescending(r => Chapters.IndexOf(r)).Select(r => r.Chapter).ToList();
        return chapters.Count == 0 ? Task.CompletedTask
            : Attempt(() => Core.EnqueueUpscaledDownloadsAsync(Ref.SourceId, Ref.Key, chapters), busy: false);
    }

    public Task DownloadUnreadUpscaledAsync() => DownloadUpscaledAsync(Chapters.Where(c => !c.IsRead).ToList());

    /// <summary>Unread chapters "Download unread upscaled" would change.</summary>
    public int UnreadToUpscale => Chapters.Count(c => !c.IsRead && c.CanDownloadUpscaled);

    public Task DownloadAllAsync() => DownloadAsync(Chapters.ToList());

    public async Task DeleteDownloadsAsync(IReadOnlyList<ChapterRow> rows)
    {
        var keys = rows.Where(r => r.IsDownloaded).Select(r => r.Chapter.Key).ToList();
        if (keys.Count > 0)
        {
            await Attempt(() => Core.DeleteDownloadsAsync(Ref.SourceId, Ref.Key, keys), busy: false);
            await RefreshDownloadsAsync();
        }
    }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Title), nameof(Authors), nameof(StatusText), nameof(Description), nameof(Tags), nameof(CoverUrl), nameof(Url), nameof(HasDetails), nameof(ShowActions), nameof(ShowChapterHeader), nameof(CanDownload))]
    public partial MangaDetails? Details { get; private set; }

    public ObservableCollection<ChapterRow> Chapters { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(InLibrary), nameof(CanChangeSource), nameof(LibraryButtonText), nameof(ShowActions), nameof(TrackerLine), nameof(TrackingTileTip))]
    public partial long? TitleId { get; private set; }

    /// <summary>B11: the source was uninstalled; the page shows what the library knows and a way back to Browse.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(StatusText), nameof(CanReinstall), nameof(HasResume))]
    public partial bool SourceMissing { get; private set; }

    /// <summary>Imported from an app with other sources (Mihon, Paperback).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanReinstall), nameof(CanDownload), nameof(ShowSavedNote))]
    public partial bool FromAnotherApp { get; private set; }

    public bool CanReinstall => SourceMissing && !FromAnotherApp;

    public bool CanDownload => ShowChapterHeader && !FromAnotherApp && !IsOwnFiles;

    /// <summary>Made of files on this PC: nothing to download, no other source, no web page.</summary>
    public bool IsOwnFiles => Ref.SourceId == ComiclyCoreMethods.OwnFilesSource();

    public bool HasWebPage => !IsOwnFiles;

    public bool CanChangeSource => InLibrary && !IsOwnFiles;

    /// <summary>"Showing the chapters saved last time": not for a title that never had a source here.</summary>
    public bool ShowSavedNote => IsOffline && !FromAnotherApp;

    [ObservableProperty]
    public partial string SourceName { get; private set; } = "";

    [ObservableProperty]
    public partial bool IsLoading { get; private set; } = true;

    public bool HasDetails => Details is not null;
    /// <summary>Library actions show with details, and for a library title whose source is gone (to remove it).</summary>
    public bool ShowActions => HasDetails || InLibrary || IsOffline;
    public bool InLibrary => TitleId is not null;
    public string LibraryButtonText => InLibrary ? L.T("In library") : L.T("Add to library");
    public string Title => Details?.Title ?? Ref.Title ?? "";
    // Some sources give details without a cover (or an empty one); keep the one from the list.
    public string? CoverUrl => Details?.CoverUrl is { Length: > 0 } cover ? cover : Ref.CoverUrl is { Length: > 0 } r ? r : FallbackCover;
    public string? Url => Details?.Url;
    public string? Description => Details?.Description;
    public IReadOnlyList<string> Tags => Details?.Tags ?? [];

    public string Authors
    {
        get
        {
            if (Details is null)
            {
                return "";
            }
            var people = Details.Authors.Concat(Details.Artists).Distinct().ToList();
            return people.Count == 0 ? IsOwnFiles ? "" : L.T("Unknown author") : string.Join(", ", people);
        }
    }

    public string StatusText => Details is null
        ? SourceMissing ? L.T("Source not installed") : ""
        : Details.Status switch
    {
        MangaStatus.Ongoing => L.T("Ongoing"),
        MangaStatus.Completed => L.T("Completed"),
        MangaStatus.Cancelled => L.T("Cancelled"),
        MangaStatus.Hiatus => L.T("On hiatus"),
        _ => IsOwnFiles ? "" : L.T("Unknown status"),
    };

    public string ChapterCountText => Chapters.Count switch
    {
        0 => L.T("No chapters from this source"), // U11
        1 => L.T("1 chapter"),
        var n => L.F($"{n} chapters"),
    };

    public async Task LoadAsync()
    {
        IsLoading = true;
        try
        {
            MangaWithChapters? result = null;
            await Attempt(async () =>
            {
                result = await Core.GetMangaWithChaptersAsync(Ref.SourceId, Ref.Key);
                var sources = await Core.GetInstalledSourcesAsync();
                SourceName = IsOwnFiles ? L.T("Your files") : sources.FirstOrDefault(s => s.Id == Ref.SourceId)?.Name ?? Ref.SourceId;
            }, busy: false);
            if (result is null)
            {
                await FindInLibraryAsync();
                await LoadStoredChaptersAsync();
                return;
            }
            Details = result.Details;
            TitleId = result.Details.InLibrary;
            Chapters.Clear();
            foreach (var c in result.Chapters)
            {
                Chapters.Add(new ChapterRow(c) { IsOwnFile = IsOwnFiles });
            }
            OnPropertyChanged(nameof(ChapterCountText));
            await RefreshProgressAsync();
            await RefreshDownloadsAsync();
            // History records opened titles (the core skips this in incognito mode).
            try
            {
                await Core.RecordOpenedAsync(Ref.SourceId, Ref.Key);
            }
            catch (CoreFailure)
            {
                // History is best effort.
            }
        }
        finally
        {
            IsLoading = false;
        }
    }

    // Reading progress (M2) ----------------------------------------------------------------

    /// <summary>Where Start / Continue opens; null while there are no chapters.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasResume), nameof(ResumeText))]
    public partial ResumePoint? Resume { get; private set; }

    public bool HasResume => Resume is not null && !SourceMissing;

    // W5.4 Mark as completed ----------------------------------------------------------------

    /// <summary>The title sits in the Completed folder.</summary>
    [ObservableProperty]
    public partial bool InCompletedFolder { get; private set; }

    [ObservableProperty]
    public partial bool OffersMarkCompleted { get; private set; }

    /// <summary>
    /// The Mark as completed button shows on a library title when everything is read but it isn't in
    /// Completed yet, or when the source calls the series completed and Continue is at its last
    /// chapter. An ongoing or paused series' newest chapter isn't its end: being up to date isn't being finished.
    /// </summary>
    public static bool Offers(bool inLibrary, IReadOnlyList<ChapterRow> chapters, string? resumeKey, MangaStatus? status, bool inCompletedFolder)
    {
        if (!inLibrary || chapters.Count == 0 || status is MangaStatus.Ongoing or MangaStatus.Hiatus)
        {
            return false;
        }
        if (chapters.All(c => c.IsRead))
        {
            return !inCompletedFolder;
        }
        var last = chapters.MaxBy(c => c.Chapter.Number ?? float.MinValue)!;
        return status == MangaStatus.Completed && resumeKey == last.Chapter.Key;
    }

    private void UpdateOffersMarkCompleted() =>
        OffersMarkCompleted = Offers(InLibrary, Chapters, Resume?.Chapter.Key, Details?.Status, InCompletedFolder);

    /// <summary>Reads whether the title sits in Completed, then updates the button.</summary>
    public async Task RefreshCompletedFolderAsync()
    {
        if (TitleId is not { } id)
        {
            InCompletedFolder = false;
        }
        else
        {
            try
            {
                var completed = (await Core.GetFoldersAsync()).FirstOrDefault(f => f.StatusKey == "completed")?.Id;
                InCompletedFolder = completed is { } c && (await Core.GetTitleFoldersAsync(id)).Contains(c);
            }
            catch (CoreFailure)
            {
                InCompletedFolder = false;
            }
        }
        UpdateOffersMarkCompleted();
    }

    /// <summary>Every chapter read, moved to Completed, sent to the preferred tracker (core).</summary>
    public async Task MarkCompletedAsync()
    {
        if (TitleId is not { } id)
        {
            return;
        }
        await Attempt(() => Core.MarkTitleCompletedAsync(id), busy: false);
        await RefreshProgressAsync();
        await RefreshCompletedFolderAsync();
        await LoadTrackingAsync();
    }

    /// <summary>This chapter or one before it (in reading order) is unread: "Mark previous as read" applies.</summary>
    public bool HasUnreadFrom(ChapterRow row)
    {
        var index = Chapters.IndexOf(row);
        return index >= 0 && Chapters.Skip(index).Any(c => !c.IsRead);
    }

    public string ResumeText => Resume switch
    {
        null => "",
        { Started: false } => L.T("Start reading"),
        { } r => L.F($"Continue · {new ChapterRow(r.Chapter).Title}"),
    };

    /// <summary>Read state per chapter and the resume point, from the core.</summary>
    public async Task RefreshProgressAsync()
    {
        try
        {
            var progress = (await Core.GetChapterProgressAsync(Ref.SourceId, Ref.Key)).ToDictionary(p => p.ChapterKey);
            Resume = Chapters.Count == 0 ? null : await Core.GetResumePointAsync(Ref.SourceId, Ref.Key);
            var resumeKey = Resume?.Chapter.Key;
            for (var i = 0; i < Chapters.Count; i++)
            {
                var updated = Chapters[i] with
                {
                    Progress = progress.GetValueOrDefault(Chapters[i].Chapter.Key),
                    IsResume = Chapters[i].Chapter.Key == resumeKey,
                };
                if (updated != Chapters[i])
                {
                    ReplaceRow(i, updated);
                }
            }
        }
        catch (CoreFailure)
        {
            // Without progress the chapters still open.
        }
        UpdateOffersMarkCompleted();
    }

    /// <summary>The reader for a chapter of this title (opens on its saved page).</summary>
    public ReaderRef ReaderFor(ChapterRow row) =>
        new(Ref.SourceId, Ref.Key, Title, Chapters.Select(c => c.Chapter).ToList(), row.Chapter, row.StartPage, Details?.Status);

    /// <summary>The reader at the resume point (Start / Continue).</summary>
    public ReaderRef? ReaderForResume() => Resume is { } r
        ? new(Ref.SourceId, Ref.Key, Title, Chapters.Select(c => c.Chapter).ToList(), r.Chapter, r.Page, Details?.Status)
        : null;

    /// <summary>Mark as read / unread (works in incognito: it's an explicit action).</summary>
    public async Task SetReadAsync(IReadOnlyList<ChapterRow> rows, bool read)
    {
        await Attempt(() => Core.MarkReadAsync(Ref.SourceId, Ref.Key, rows.Select(r => r.Chapter.Key).ToList(), read), busy: false);
        await RefreshProgressAsync();
    }

    /// <summary>Marks this chapter and every chapter before it (in reading order) as read.</summary>
    public Task MarkPreviousReadAsync(ChapterRow row)
    {
        // The source lists newest first, so the earlier chapters are the ones after it in the list.
        var index = Chapters.IndexOf(row);
        return index < 0 ? Task.CompletedTask : SetReadAsync(Chapters.Skip(index).ToList(), true);
    }

    // Offline (or the source fails): the chapters the core stored last time, so downloaded ones
    // still open and progress still shows.
    private async Task LoadStoredChaptersAsync()
    {
        try
        {
            var stored = await Core.GetStoredChaptersAsync(Ref.SourceId, Ref.Key);
            if (stored.Length == 0)
            {
                return;
            }
            Chapters.Clear();
            foreach (var c in stored)
            {
                Chapters.Add(new ChapterRow(c) { IsOwnFile = IsOwnFiles });
            }
            IsOffline = true;
            OnPropertyChanged(nameof(ChapterCountText));
            await RefreshProgressAsync();
            await RefreshDownloadsAsync();
        }
        catch (CoreFailure)
        {
            // The load error is already shown.
        }
    }

    /// <summary>Showing stored chapters because the source couldn't be reached.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowActions), nameof(ShowChapterHeader), nameof(ShowSavedNote), nameof(CanDownload))]
    public partial bool IsOffline { get; private set; }

    public bool ShowChapterHeader => HasDetails || IsOffline;

    // Without the source, the library still knows whether the title is in it.
    private async Task FindInLibraryAsync()
    {
        try
        {
            var sources = await Core.GetInstalledSourcesAsync();
            SourceMissing = !IsOwnFiles && sources.All(s => s.Id != Ref.SourceId);
            if (SourceMissing)
            {
                var from = (await Core.GetTitlesWithoutSourceAsync()).FirstOrDefault(t => t.SourceId == Ref.SourceId && t.Key == Ref.Key)?.From;
                SourceName = from is { Length: > 0 } ? from : Ref.SourceId;
                // Another app's source can't be installed here; the way on is Change source.
                FromAnotherApp = AnotherApp.Is(Ref.SourceId);
                if (FromAnotherApp)
                {
                    // Not an error: the page says what to do instead.
                    ErrorMessage = null;
                }
            }
            var entries = await Core.GetLibraryAsync(null);
            TitleId = entries.FirstOrDefault(e => e.SourceId == Ref.SourceId && e.Key == Ref.Key)?.TitleId;
        }
        catch (CoreFailure)
        {
            // The load error is already shown.
        }
    }

    /// <summary>
    /// The folder to add to without asking (Settings › Library › Default folder), or null when the
    /// user should pick.
    /// </summary>
    public async Task<long?> GetDefaultFolderAsync()
    {
        var settings = await Core.GetSettingsAsync();
        if (settings.DefaultFolderId is not { } id)
        {
            return null;
        }
        var folders = await Core.GetFoldersAsync();
        return folders.Any(f => f.Id == id) ? id : null;
    }

    /// <summary>Every folder, ticked when the title is in it (M9).</summary>
    public async Task<IReadOnlyList<FolderChoiceViewModel>> GetFolderChoicesAsync()
    {
        var folders = await Core.GetFoldersAsync();
        var current = TitleId is { } id ? await Core.GetTitleFoldersAsync(id) : [];
        return folders.Select(f => new FolderChoiceViewModel(f, current.Contains(f.Id))).ToList();
    }

    /// <summary>U13: a folder made from the folder picker; null and ErrorMessage set when refused.</summary>
    public async Task<FolderChoiceViewModel?> CreateFolderAsync(string name)
    {
        FolderInfo? folder = null;
        await Attempt(async () => folder = await Core.CreateFolderAsync(name.Trim()), busy: false);
        return folder is null ? null : new FolderChoiceViewModel(folder, true);
    }

    public Task<string?> AddToLibraryAsync(IReadOnlyList<long> folderIds) =>
        Attempt(async () => TitleId = await Core.AddToLibraryAsync(Ref.SourceId, Ref.Key, folderIds));

    public Task<string?> SetFoldersAsync(IReadOnlyList<long> folderIds) =>
        TitleId is { } id ? Attempt(() => Core.SetTitleFoldersAsync(id, folderIds)) : AddToLibraryAsync(folderIds);

    public Task<string?> RemoveFromLibraryAsync() => TitleId is { } id
        ? Attempt(async () =>
        {
            await Core.RemoveFromLibraryAsync(id);
            TitleId = null;
        })
        : Task.FromResult<string?>(null);
}

// History (H1) ---------------------------------------------------------------------------

public sealed record HistoryRow(HistoryEntry Entry)
{
    public long Id => Entry.Id;
    public string Title => Entry.Title;
    public string? CoverUrl => Entry.CoverUrl;
    public string SourceId => Entry.SourceId;
    public string Key => Entry.Key;
    public DateTimeOffset When => DateTimeOffset.FromUnixTimeSeconds(Entry.LastReadAt).ToLocalTime();

    public string Subtitle
    {
        get
        {
            var time = When.ToString("t", CultureInfo.CurrentCulture);
            return Entry.ChapterLabel is { } c ? $"{L.Chapter(c)} · {time}" : L.F($"Opened · {time}");
        }
    }

    public string RemoveLabel => L.F($"Remove {Title} from history");
    public string AutomationName => $"{LanguageLabels.Spoken(Title, SourceId, Key)}, {Subtitle}";
}

public sealed class HistoryGroup(string header, IEnumerable<HistoryRow> rows) : ObservableCollection<HistoryRow>(rows)
{
    public string Header { get; } = header;

    /// <summary>What a screen reader says for the group.</summary>
    public override string ToString() => Header;
}

/// <summary>History: titles opened, newest first, grouped by day. Incognito records nothing.</summary>
public sealed partial class HistoryViewModel : CoreViewModel, IDisposable
{
    public const uint PageSize = 200;

    public HistoryViewModel(CoreHost core)
        : base(core)
    {
        Core.HistoryChanged += OnChanged;
        Core.SettingsChanged += OnChanged;
    }

    public ObservableCollection<HistoryGroup> Groups { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsEmpty))]
    public partial int Count { get; private set; }

    [ObservableProperty]
    public partial bool Incognito { get; private set; }

    public bool IsEmpty => Count == 0;

    public async Task LoadAsync() => await Attempt(async () =>
    {
        var entries = await Core.GetHistoryAsync(PageSize, 0);
        Incognito = (await Core.GetSettingsAsync()).Incognito;
        Groups.Clear();
        var today = DateTime.Today;
        foreach (var day in entries.Select(e => new HistoryRow(e)).GroupBy(r => r.When.LocalDateTime.Date).OrderByDescending(g => g.Key))
        {
            var header = day.Key == today ? L.T("Today")
                : day.Key == today.AddDays(-1) ? L.T("Yesterday")
                : Models.Days.Heading(day.Key, today);
            Groups.Add(new HistoryGroup(header, day.OrderByDescending(r => r.When)));
        }
        Count = entries.Length;
    }, busy: false);

    public Task<string?> RemoveAsync(HistoryRow row) => Attempt(() => Core.RemoveHistoryAsync(row.Id));

    public Task<string?> ClearAsync() => Attempt(() => Core.ClearHistoryAsync());

    public void Dispose()
    {
        Core.HistoryChanged -= OnChanged;
        Core.SettingsChanged -= OnChanged;
    }

    private async void OnChanged(object? sender, EventArgs e)
    {
        try { await LoadAsync(); } catch (Exception) { }
    }
}

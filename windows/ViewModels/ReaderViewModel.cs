using System.Collections.ObjectModel;
using System.Globalization;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

// Reader (M2, R1–R5) -----------------------------------------------------------------------------
// Chapter order, read state, the resume point and the reading mode all come from the core: the
// reader says which page is on screen (record_progress), asks for the previous / next chapter
// (adjacent_chapters) and the mode (effective_reading_mode). Incognito is the core's job too.
// This view model owns the page position: spreads in the paged modes, the end-of-chapter page and
// crossing into the next or previous chapter.

/// <summary>What the reader opens: a title's chapters (the source's list) and where to start.</summary>
public sealed record ReaderRef(
    string SourceId,
    string Key,
    string MangaTitle,
    IReadOnlyList<Chapter> Chapters,
    Chapter Start,
    uint StartPage = 0,
    MangaStatus? Status = null)
{
    /// <summary>
    /// Opens where the user left off: the core's resume point, with the chapters it has stored for
    /// the title (fetched from the source if it has none yet). Null when the title has no chapters.
    /// </summary>
    public static async Task<ReaderRef?> ResumeAsync(CoreHost core, string sourceId, string key, string title)
    {
        // Its chapters came with the backup, but there is nothing to read them from yet.
        if (AnotherApp.Is(sourceId))
        {
            return null;
        }
        IReadOnlyList<Chapter> chapters = await core.GetStoredChaptersAsync(sourceId, key);
        if (chapters.Count == 0)
        {
            chapters = (await core.GetMangaWithChaptersAsync(sourceId, key)).Chapters;
        }
        var resume = await core.GetResumePointAsync(sourceId, key);
        return resume is null ? null : new ReaderRef(sourceId, key, title, chapters, resume.Chapter, resume.Page);
    }
}

/// <summary>One page: an image to load with its headers, or a text page.</summary>
public sealed record ReaderPageRow(string SourceId, Page Page)
{
    public string? ImageUrl => Page.Url;
    public IReadOnlyDictionary<string, string> Headers => Page.Headers;
    public string? Text => Page.Text;
    public bool IsText => Page.Url is null;
    public bool ShowPlaceholder => !IsText;
    public int Index => (int)Page.Index;
    public string AutomationName => L.F($"Page {Page.Index + 1}");
}

/// <summary>What the paged modes show at once: one page, or two side by side.</summary>
public sealed record Spread(int First, int? Second)
{
    public int Last => Second ?? First;
    public bool Contains(int page) => page == First || page == Second;
}

/// <summary>A reading mode choice for the title (R3 / W17), as the menu lists them.</summary>
public sealed record ReadingModeOption(TitleReadingMode Mode, string Label)
{
    public static IReadOnlyList<ReadingModeOption> All { get; } =
    [
        new(TitleReadingMode.Default, L.T("Default")),
        new(TitleReadingMode.Automatic, L.T("Automatic")),
        new(TitleReadingMode.RightToLeft, L.T("Right to left")),
        new(TitleReadingMode.LeftToRight, L.T("Left to right")),
        new(TitleReadingMode.Vertical, L.T("Vertical")),
        new(TitleReadingMode.Webtoon, L.T("Long strip")),
    ];
}

public sealed partial class ReaderViewModel(CoreHost core, ReaderRef reader) : CoreViewModel(core)
{
    /// <summary>Progress is written at most this often while reading; the last page always is.</summary>
    public static readonly TimeSpan ProgressInterval = TimeSpan.FromSeconds(1);

    /// <summary>Opening a chapter on this page means its last page.</summary>
    public const int LastPage = int.MaxValue;

    public ReaderRef Ref { get; } = reader;

    public ObservableCollection<ReaderPageRow> Pages { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ChapterTitle), nameof(HasPrevious), nameof(HasNext), nameof(ShowSeriesEnd), nameof(ChipText), nameof(NextChapterTitle))]
    public partial Chapter Chapter { get; private set; } = reader.Start;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PageCountText), nameof(ChipText), nameof(ShowSeriesEnd))]
    public partial bool IsLoading { get; private set; }

    /// <summary>0-based page on screen (the last page of a spread).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PageCountText), nameof(ChipText))]
    public partial int CurrentPage { get; private set; }

    /// <summary>Page to bring into view once the chapter's pages are in (strip modes); -1 when there's none.</summary>
    public int PendingScrollPage { get; private set; } = -1;

    public string ChapterTitle => new ChapterRow(Chapter).Title;

    public string PageCountText => IsLoading
        ? L.T("Loading…")
        : Pages.Count == 0 ? "" : L.F($"Page {CurrentPage + 1} of {Pages.Count}");

    /// <summary>The small chip while the bars are hidden (R2): "Ch. 98 · 34 %".</summary>
    public string ChipText
    {
        get
        {
            var chapter = Chapter.Number is { } n ? L.F($"Ch. {n.ToString("0.##", CultureInfo.CurrentCulture)}") : ChapterTitle;
            if (Pages.Count == 0)
            {
                return chapter;
            }
            var percent = (int)Math.Round(100.0 * (CurrentPage + 1) / Pages.Count);
            return L.F($"{chapter} · {percent} %");
        }
    }

    private AdjacentChapters Adjacent => CoreHost.Adjacent(Ref.Chapters, Chapter.Key);

    public bool HasNext => Adjacent.Next is not null;

    /// <summary>The strip's end block after the last chapter, once there are pages above it.</summary>
    public bool ShowSeriesEnd => !HasNext && !IsLoading && Pages.Count > 0;

    // W5.5: leaving on the last page of the last chapter asks to mark the title completed -------

    public string MangaTitle => reader.MangaTitle;

    /// <summary>On the last page of the last chapter.</summary>
    public bool AtSeriesEnd => !HasNext && Pages.Count > 0
        && (IsAtEnd || (IsPaged && CurrentSpread is { } s ? s.Last : CurrentPage) >= Pages.Count - 1);

    /// <summary>
    /// Whether leaving now asks (the setting is on, the reader is at the series' end, and the source
    /// doesn't call it ongoing: an ongoing series' newest chapter isn't its end).
    /// </summary>
    public bool MayAskCompleted => Settings.ReaderAskMarkCompleted && AtSeriesEnd
        && reader.Status is not (MangaStatus.Ongoing or MangaStatus.Hiatus);

    /// <summary>The library title to offer it for: null when not in the library or already in Completed.</summary>
    public async Task<long?> CompletableTitleIdAsync()
    {
        try
        {
            var entry = (await Core.GetLibraryAsync(null)).FirstOrDefault(e => e.SourceId == reader.SourceId && e.Key == reader.Key);
            if (entry is null)
            {
                return null;
            }
            var completed = (await Core.GetFoldersAsync()).FirstOrDefault(f => f.StatusKey == "completed")?.Id;
            return completed is { } c && (await Core.GetTitleFoldersAsync(entry.TitleId)).Contains(c) ? null : entry.TitleId;
        }
        catch (CoreFailure)
        {
            return null;
        }
    }

    public async Task MarkTitleCompletedAsync(long titleId)
    {
        await FlushProgressAsync();
        try
        {
            await Core.MarkTitleCompletedAsync(titleId);
        }
        catch (CoreFailure)
        {
            // Nothing lost: the chapter read so far is saved; the title page still offers the button.
        }
    }

    /// <summary>"Don't ask again" (Settings › Reader turns it back on).</summary>
    public async Task StopAskingCompletedAsync()
    {
        var updated = Settings with { ReaderAskMarkCompleted = false };
        Settings = updated;
        try
        {
            await Core.SetSettingsAsync(updated);
        }
        catch (CoreFailure)
        {
        }
    }
    public bool HasPrevious => Adjacent.Previous is not null;

    /// <summary>R5: what comes next ("" at the last chapter).</summary>
    public string NextChapterTitle => Adjacent.Next is { } next ? new ChapterRow(next).Title : "";

    // Mode and settings --------------------------------------------------------------------------

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsPaged), nameof(IsStrip), nameof(IsRightToLeft), nameof(ModeLabel))]
    public partial ReadingMode Mode { get; private set; } = ReadingMode.RightToLeft;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ModeLabel))]
    public partial TitleReadingMode TitleMode { get; private set; } = TitleReadingMode.Default;

    [ObservableProperty]
    public partial AppSettings Settings { get; private set; } = ShellViewModel.Defaults;

    public bool IsPaged => Mode is ReadingMode.LeftToRight or ReadingMode.RightToLeft;
    public bool IsStrip => !IsPaged;
    public bool IsRightToLeft => Mode == ReadingMode.RightToLeft;

    /// <summary>"Right to left", or "Automatic · Long strip" when the choice isn't a fixed mode.</summary>
    public string ModeLabel
    {
        get
        {
            var mode = Mode switch
            {
                ReadingMode.LeftToRight => L.T("Left to right"),
                ReadingMode.RightToLeft => L.T("Right to left"),
                ReadingMode.Vertical => L.T("Vertical"),
                _ => L.T("Long strip"),
            };
            return TitleMode switch
            {
                TitleReadingMode.Default => L.F($"Default · {mode}"),
                TitleReadingMode.Automatic => L.F($"Automatic · {mode}"),
                _ => mode,
            };
        }
    }

    /// <summary>W17: the title's reading mode. Keeps the page on screen.</summary>
    public async Task SetTitleModeAsync(TitleReadingMode mode)
    {
        var before = Mode;
        await Attempt(async () =>
        {
            await Core.SetTitleReadingModeAsync(Ref.SourceId, Ref.Key, mode);
            TitleMode = mode;
            await LoadModeAsync();
        }, busy: false);
        if (IsPaged || Mode != before)
        {
            PlaceAt(CurrentPage);
        }
    }

    /// <summary>"Crop borders" works for this title, the way it is read now.</summary>
    public bool CanCrop { get; private set; } = true;

    private async Task LoadModeAsync()
    {
        var mode = await Core.GetEffectiveReadingModeAsync(Ref.SourceId, Ref.Key);
        var crop = await Core.CropFitsAsync(Ref.SourceId, Ref.Key);
        var (sameMode, sameCrop) = (mode == Mode, crop == CanCrop);
        CanCrop = crop; // Known before the page hears of the mode and loads its pictures for it.
        Mode = mode;
        if (sameMode && !sameCrop)
        {
            OnPropertyChanged(nameof(CanCrop));
        }
    }

    /// <summary>R3: changes a reader setting (they apply to every title) and applies it here.</summary>
    public async Task UpdateSettingsAsync(Func<AppSettings, AppSettings> change)
    {
        await Attempt(async () => await Core.SetSettingsAsync(change(await Core.GetSettingsAsync())), busy: false);
        await ReloadSettingsAsync();
    }

    // Upscaling (R1 chip, R3, R7, R8) ------------------------------------------------------------
    // The core keeps the title's own choice and Settings › Upscaling; the page runs the upscaler.

    private TitleUpscale _upscale = new(false, Comicly.Core.UpscaleModel.AnimeVideoV3, 2);
    private UpscaleSettings? _upscaleSettings;

    public bool UpscaleOn => _upscale.On;
    public int UpscaleScale => (int)_upscale.Scale;

    /// <summary>The model's name as R3, R7 and R8 show it.</summary>
    public string UpscaleModel => _upscale.Model == Comicly.Core.UpscaleModel.Anime4K ? "Anime4K" : "animevideov3";

    public Comicly.Core.UpscaleModel UpscaleModelValue => _upscale.Model;
    public bool ShowOriginalWhileHeld => _upscaleSettings?.ShowOriginalWhileHeld ?? true;
    public uint UpscalePagesAhead => _upscaleSettings?.PagesAhead ?? 3;
    public int UpscaleSkipTallerThan => (int)(_upscaleSettings?.SkipTallerThan ?? 4000);

    /// <summary>Reads the title's choice and the settings (when the reader opens or settings change).</summary>
    public async Task LoadUpscaleAsync()
    {
        try
        {
            _upscaleSettings = await Core.GetUpscaleSettingsAsync();
            _upscale = await Core.GetTitleUpscaleAsync(Ref.SourceId, Ref.Key);
        }
        catch (Exception)
        {
            // Unknown title (not opened before): settings' defaults.
            if (_upscaleSettings is { } s)
            {
                _upscale = new TitleUpscale(s.WhileReading, s.Model, s.Scale);
            }
        }
        RaiseUpscale();
    }

    public void SetUpscale(bool? on = null, Comicly.Core.UpscaleModel? model = null, int? scale = null)
    {
        _upscale = new TitleUpscale(on ?? _upscale.On, model ?? _upscale.Model, (uint)Math.Clamp(scale ?? (int)_upscale.Scale, 2, 4));
        RaiseUpscale();
        var choice = _upscale;
        _ = Attempt(() => Core.SetTitleUpscaleAsync(Ref.SourceId, Ref.Key, choice), busy: false);
    }

    public void SetShowOriginalWhileHeld(bool on)
    {
        if (_upscaleSettings is not { } s)
        {
            return;
        }
        _upscaleSettings = s with { ShowOriginalWhileHeld = on };
        OnPropertyChanged(nameof(ShowOriginalWhileHeld));
        var saved = _upscaleSettings;
        _ = Attempt(() => Core.SetUpscaleSettingsAsync(saved), busy: false);
    }

    private void RaiseUpscale()
    {
        OnPropertyChanged(nameof(UpscaleOn));
        OnPropertyChanged(nameof(UpscaleModel));
        OnPropertyChanged(nameof(UpscaleScale));
        OnPropertyChanged(nameof(ShowOriginalWhileHeld));
    }

    // R4: chapter list ----------------------------------------------------------------------------

    /// <summary>The title's chapters as the source lists them, with read state, for the chapter pane.</summary>
    public async Task<IReadOnlyList<ChapterRow>> ChapterListAsync()
    {
        IReadOnlyList<ChapterProgress> progress = [];
        try
        {
            progress = await Core.GetChapterProgressAsync(Ref.SourceId, Ref.Key);
        }
        catch (CoreFailure)
        {
            // Without progress the list still opens chapters.
        }
        var byKey = progress.ToDictionary(p => p.ChapterKey);
        return Ref.Chapters.Select(c => new ChapterRow(c, byKey.GetValueOrDefault(c.Key))).ToList();
    }

    /// <summary>Settings changed elsewhere (Settings › Reader, the reader's pane).</summary>
    public async Task ReloadSettingsAsync()
    {
        var (mode, page) = (Mode, IsPaged ? CurrentSpread?.First ?? CurrentPage : CurrentPage);
        try
        {
            Settings = await Core.GetSettingsAsync();
            await LoadModeAsync();
        }
        catch (CoreFailure)
        {
            // Keep reading with what we have.
        }
        RebuildSpreads();
        if (!IsPaged && Mode != mode)
        {
            PlaceAt(page);
        }
    }

    // Spreads (paged modes) --------------------------------------------------------------------

    private bool _wideWindow;
    private readonly HashSet<int> _widePages = [];

    /// <summary>Spreads of the chapter; the end-of-chapter page (R5) comes after the last one.</summary>
    public IReadOnlyList<Spread> Spreads { get; private set; } = [];

    /// <summary>Index in <see cref="Spreads"/>; equal to its count on the end-of-chapter page.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsAtEnd), nameof(CurrentSpread))]
    public partial int SpreadIndex { get; private set; }

    public bool IsAtEnd => IsPaged && Pages.Count > 0 && SpreadIndex >= Spreads.Count;

    public Spread? CurrentSpread => SpreadIndex < Spreads.Count ? Spreads[SpreadIndex] : null;

    /// <summary>Two pages side by side: Settings › Page layout, and for Auto a wide window.</summary>
    public bool DoublePage => Settings.ReaderPageLayout switch
    {
        PageLayout.Single => false,
        PageLayout.Double => true,
        _ => _wideWindow,
    };

    /// <summary>The view says whether the window is wide (landscape) enough for two pages.</summary>
    public void SetWideWindow(bool wide)
    {
        if (_wideWindow != wide)
        {
            _wideWindow = wide;
            RebuildSpreads();
        }
    }

    /// <summary>A page turned out wider than tall (a double spread in one image): it stands alone.</summary>
    public void MarkWide(int page)
    {
        if (_widePages.Add(page))
        {
            RebuildSpreads();
        }
    }

    /// <summary>
    /// Pairs pages: the first page (cover) alone, then two by two; a wide page stands alone and
    /// the page before it does too.
    /// </summary>
    public static IReadOnlyList<Spread> BuildSpreads(int count, bool doublePage, IReadOnlySet<int> wide)
    {
        var spreads = new List<Spread>();
        for (var i = 0; i < count;)
        {
            var pair = doublePage && i > 0 && i + 1 < count && !wide.Contains(i) && !wide.Contains(i + 1);
            spreads.Add(new Spread(i, pair ? i + 1 : null));
            i += pair ? 2 : 1;
        }
        return spreads;
    }

    /// <summary>Pages never paired: wide images and text pages.</summary>
    private HashSet<int> AlonePages()
    {
        var alone = new HashSet<int>(_widePages);
        foreach (var page in Pages.Where(p => p.IsText))
        {
            alone.Add(page.Index);
        }
        return alone;
    }

    private void RebuildSpreads()
    {
        var atEnd = IsAtEnd;
        Spreads = BuildSpreads(Pages.Count, DoublePage, AlonePages());
        OnPropertyChanged(nameof(Spreads));
        if (atEnd)
        {
            SpreadIndex = Spreads.Count;
            OnPropertyChanged(nameof(CurrentSpread));
        }
        else if (IsPaged) // The strip stays where it is; nothing would take it to a page.
        {
            // Anchor on the first page shown, so a pair that splits keeps that page on screen.
            PlaceAt(CurrentSpread?.First ?? CurrentPage);
        }
    }

    private void PlaceAt(int page)
    {
        if (IsPaged)
        {
            var index = Spreads.ToList().FindIndex(s => s.Contains(page));
            SpreadIndex = Math.Max(0, index);
            if (CurrentSpread is { } spread)
            {
                CurrentPage = spread.Last;
            }
            OnPropertyChanged(nameof(CurrentSpread));
        }
        else if (Pages.Count > 0)
        {
            PendingScrollPage = page;
        }
    }

    /// <summary>Forward one spread; past the last one the end-of-chapter page, then the next chapter.</summary>
    public async Task TurnForwardAsync()
    {
        if (!IsPaged || IsLoading)
        {
            return;
        }
        if (SpreadIndex < Spreads.Count)
        {
            SpreadIndex++;
            if (CurrentSpread is { } spread)
            {
                await ReportPageAsync(spread.Last);
            }
        }
        else if (HasNext)
        {
            await NextAsync();
        }
    }

    /// <summary>Back one spread; before the first one the previous chapter's last page.</summary>
    public async Task TurnBackAsync()
    {
        if (!IsPaged || IsLoading)
        {
            return;
        }
        if (SpreadIndex > 0)
        {
            SpreadIndex--;
            if (CurrentSpread is { } spread)
            {
                CurrentPage = spread.Last;
            }
        }
        else if (Adjacent.Previous is { } previous)
        {
            await FlushProgressAsync();
            await LoadChapterAsync(previous, LastPage);
        }
    }

    /// <summary>Jumps to a page (slider, page overview, Home / End).</summary>
    public async Task GoToPageAsync(int page)
    {
        if (Pages.Count == 0)
        {
            return;
        }
        page = Math.Clamp(page, 0, Pages.Count - 1);
        PlaceAt(page);
        await ReportPageAsync(IsPaged && CurrentSpread is { } s ? s.Last : page);
    }

    /// <summary>Pages to load ahead of the one on screen (Settings › Pages to preload).</summary>
    public IEnumerable<ReaderPageRow> PagesToPreload()
    {
        var from = (IsPaged && CurrentSpread is { } s ? s.Last : CurrentPage) + 1;
        return Pages.Skip(from).Take(Settings.ReaderPreloadPages).Where(p => !p.IsText);
    }

    // Chapters -----------------------------------------------------------------------------------

    public async Task LoadAsync()
    {
        try
        {
            Settings = await Core.GetSettingsAsync();
            TitleMode = await Core.GetTitleReadingModeAsync(Ref.SourceId, Ref.Key);
            await LoadModeAsync();
        }
        catch (CoreFailure)
        {
            // An unknown title reads right to left with the default settings.
        }
        await LoadChapterAsync(Ref.Start, (int)Math.Min(Ref.StartPage, int.MaxValue - 1));
    }

    public async Task NextAsync()
    {
        if (Adjacent.Next is { } next)
        {
            await FlushProgressAsync();
            await LoadChapterAsync(next, 0);
        }
    }

    public async Task PreviousAsync()
    {
        if (Adjacent.Previous is { } previous)
        {
            await FlushProgressAsync();
            await LoadChapterAsync(previous, 0);
        }
    }

    /// <summary>Opens another chapter of the title (chapter list).</summary>
    public async Task OpenChapterAsync(Chapter chapter, int page = 0)
    {
        await FlushProgressAsync();
        await LoadChapterAsync(chapter, page);
    }

    private int _generation;

    /// <summary>The chapter on screen was saved upscaled ("Download upscaled") at this scale; 0 if not.
    /// Its pages are already upscaled, so nothing is upscaled while reading it.</summary>
    public uint ChapterUpscaledScale { get; private set; }

    private async Task LoadChapterAsync(Chapter chapter, int startPage)
    {
        var generation = ++_generation;
        Chapter = chapter;
        Pages.Clear();
        _widePages.Clear();
        Spreads = [];
        SpreadIndex = 0;
        CurrentPage = 0;
        _recordedPage = -1;
        _pendingPage = -1;
        PendingScrollPage = -1;
        ErrorMessage = null;
        IsLoading = true;
        Page[]? pages = null;
        await Attempt(async () => pages = await Core.GetPagesAsync(Ref.SourceId, Ref.Key, chapter), busy: false);
        uint baked = 0;
        try
        {
            baked = (await Core.GetUpscaledChaptersAsync(Ref.SourceId, Ref.Key)).FirstOrDefault(u => u.ChapterKey == chapter.Key)?.Scale ?? 0;
        }
        catch (CoreFailure)
        {
            // Read as not upscaled.
        }
        if (generation != _generation)
        {
            return;
        }
        ChapterUpscaledScale = baked;
        foreach (var p in pages ?? [])
        {
            Pages.Add(new ReaderPageRow(Ref.SourceId, p));
        }
        IsLoading = false;
        if (pages is { Length: 0 } && ErrorMessage is null)
        {
            ErrorMessage = L.T("This chapter has no pages.");
        }
        Spreads = BuildSpreads(Pages.Count, DoublePage, AlonePages());
        OnPropertyChanged(nameof(Spreads));
        if (Pages.Count == 0)
        {
            OnPropertyChanged(nameof(CurrentSpread));
            return;
        }
        var page = Math.Clamp(startPage, 0, Pages.Count - 1);
        CurrentPage = page;
        if (IsPaged)
        {
            PlaceAt(page);
            page = CurrentSpread?.Last ?? page;
        }
        else
        {
            PendingScrollPage = page > 0 ? page : -1;
        }
        OnPropertyChanged(nameof(ChipText));
        // Opening a chapter counts: history shows it even before the first turn.
        await ReportPageAsync(page);
    }

    /// <summary>The view brought the pending page into view.</summary>
    public void ScrolledToPending() => PendingScrollPage = -1;

    // Progress -----------------------------------------------------------------------------------

    private int _recordedPage = -1;
    private int _pendingPage = -1;
    private DateTimeOffset _lastRecorded = DateTimeOffset.MinValue;

    /// <summary>For tests: when "now" is.</summary>
    public Func<DateTimeOffset> Clock { get; set; } = () => DateTimeOffset.UtcNow;

    /// <summary>
    /// The page on screen. Written to the core right away when the last write was a while ago or
    /// this is the last page (which marks the chapter read); otherwise kept until the next report
    /// or <see cref="FlushProgressAsync"/>.
    /// </summary>
    public async Task ReportPageAsync(int page)
    {
        if (Pages.Count == 0 || page < 0 || page >= Pages.Count)
        {
            return;
        }
        CurrentPage = page;
        if (page == _recordedPage)
        {
            _pendingPage = -1;
            return;
        }
        var last = page == Pages.Count - 1;
        if (!last && Clock() - _lastRecorded < ProgressInterval)
        {
            _pendingPage = page;
            return;
        }
        await RecordAsync(page);
    }

    /// <summary>Writes a page that was held back (leaving the reader, changing chapter).</summary>
    public Task FlushProgressAsync() => _pendingPage >= 0 ? RecordAsync(_pendingPage) : Task.CompletedTask;

    private async Task RecordAsync(int page)
    {
        _pendingPage = -1;
        _recordedPage = page;
        _lastRecorded = Clock();
        try
        {
            await Core.RecordProgressAsync(Ref.SourceId, Ref.Key, Chapter, (uint)page, (uint)Pages.Count);
        }
        catch (CoreFailure)
        {
            // Progress is best effort; reading goes on.
        }
    }
}

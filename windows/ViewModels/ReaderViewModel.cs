using System.Collections.ObjectModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

// Reader (M2) ----------------------------------------------------------------------------------
// Chapter order, read state and the resume point all come from the core: the reader only says
// which page is on screen (record_progress) and asks for the previous / next chapter
// (adjacent_chapters). Incognito is the core's job too.

/// <summary>What the reader opens: a title's chapters (the source's list) and where to start.</summary>
public sealed record ReaderRef(
    string SourceId,
    string Key,
    string MangaTitle,
    IReadOnlyList<Chapter> Chapters,
    Chapter Start,
    uint StartPage = 0)
{
    /// <summary>
    /// Opens where the user left off: the core's resume point, with the chapters it has stored for
    /// the title (fetched from the source if it has none yet). Null when the title has no chapters.
    /// </summary>
    public static async Task<ReaderRef?> ResumeAsync(CoreHost core, string sourceId, string key, string title)
    {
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
    public string AutomationName => $"Page {Page.Index + 1}";
}

public sealed partial class ReaderViewModel(CoreHost core, ReaderRef reader) : CoreViewModel(core)
{
    /// <summary>Progress is written at most this often while scrolling; the last page always is.</summary>
    public static readonly TimeSpan ProgressInterval = TimeSpan.FromSeconds(1);

    public ReaderRef Ref { get; } = reader;

    public ObservableCollection<ReaderPageRow> Pages { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ChapterTitle), nameof(HasPrevious), nameof(HasNext))]
    public partial Chapter Chapter { get; private set; } = reader.Start;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PageCountText))]
    public partial bool IsLoading { get; private set; }

    /// <summary>0-based page on screen, as the view last reported it.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PageCountText))]
    public partial int CurrentPage { get; private set; }

    /// <summary>Page to bring into view once the chapter's pages are in (resume); -1 when there's none.</summary>
    public int PendingScrollPage { get; private set; } = -1;

    public string ChapterTitle => new ChapterRow(Chapter).Title;

    public string PageCountText => IsLoading
        ? "Loading…"
        : Pages.Count == 0 ? "" : $"Page {CurrentPage + 1} of {Pages.Count}";

    private AdjacentChapters Adjacent => CoreHost.Adjacent(Ref.Chapters, Chapter.Key);

    public bool HasNext => Adjacent.Next is not null;
    public bool HasPrevious => Adjacent.Previous is not null;

    public Task LoadAsync() => LoadChapterAsync(Ref.Start, (int)Ref.StartPage);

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

    private int _generation;

    private async Task LoadChapterAsync(Chapter chapter, int startPage)
    {
        var generation = ++_generation;
        Chapter = chapter;
        Pages.Clear();
        CurrentPage = 0;
        _recordedPage = -1;
        _pendingPage = -1;
        IsLoading = true;
        Page[]? pages = null;
        await Attempt(async () => pages = await Core.GetPagesAsync(Ref.SourceId, Ref.Key, chapter), busy: false);
        if (generation != _generation)
        {
            return;
        }
        foreach (var p in pages ?? [])
        {
            Pages.Add(new ReaderPageRow(Ref.SourceId, p));
        }
        IsLoading = false;
        if (pages is { Length: 0 } && ErrorMessage is null)
        {
            ErrorMessage = "This chapter has no pages.";
        }
        PendingScrollPage = startPage > 0 && startPage < Pages.Count ? startPage : -1;
        CurrentPage = PendingScrollPage > 0 ? PendingScrollPage : 0;
        if (Pages.Count > 0)
        {
            // Opening a chapter counts: history shows it even before the first scroll.
            await ReportPageAsync(CurrentPage);
        }
    }

    /// <summary>The view brought the resume page into view.</summary>
    public void ScrolledToPending() => PendingScrollPage = -1;

    private int _recordedPage = -1;
    private int _pendingPage = -1;
    private DateTimeOffset _lastRecorded = DateTimeOffset.MinValue;

    /// <summary>For tests: when "now" is.</summary>
    public Func<DateTimeOffset> Clock { get; set; } = () => DateTimeOffset.UtcNow;

    /// <summary>
    /// The view says which page is on screen. Written to the core right away when the last write
    /// was a while ago or this is the last page (which marks the chapter read); otherwise kept
    /// until the next report or <see cref="FlushProgressAsync"/>.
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

using System.Collections.ObjectModel;
using Comicly.Core;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

// Reader (alpha) ------------------------------------------------------------------------------
// A deliberately simple reader: one chapter's pages in a vertical strip, previous/next chapter.
// Reading progress, history per chapter, paged modes and downloads arrive with M2.

/// <summary>What the reader opens: a title's chapters (in the source's order) and which one.</summary>
public sealed record ReaderRef(string SourceId, string Key, string MangaTitle, IReadOnlyList<Chapter> Chapters, int Index);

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
    public ReaderRef Ref { get; } = reader;

    public ObservableCollection<ReaderPageRow> Pages { get; } = [];

    /// <summary>Position in <see cref="ReaderRef.Chapters"/>.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ChapterTitle), nameof(HasPrevious), nameof(HasNext), nameof(PageCountText))]
    public partial int Index { get; private set; } = reader.Index;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PageCountText))]
    public partial bool IsLoading { get; private set; }

    public Chapter Chapter => Ref.Chapters[Index];

    public string ChapterTitle => new ChapterRow(Chapter).Title;

    public string PageCountText => IsLoading ? "Loading…" : Pages.Count == 1 ? "1 page" : $"{Pages.Count} pages";

    // Sources list chapters newest first, so the next chapter to read is the one before it in
    // the list. Sorting by number would be wrong for sources whose numbers are missing.
    private bool NewestFirst => Ref.Chapters.Count < 2
        || (Ref.Chapters[0].Number, Ref.Chapters[^1].Number) is not ({ } first, { } last)
        || first >= last;

    private int NextIndex => NewestFirst ? Index - 1 : Index + 1;
    private int PreviousIndex => NewestFirst ? Index + 1 : Index - 1;

    public bool HasNext => NextIndex >= 0 && NextIndex < Ref.Chapters.Count;
    public bool HasPrevious => PreviousIndex >= 0 && PreviousIndex < Ref.Chapters.Count;

    public Task LoadAsync() => LoadChapterAsync(Index);

    public Task NextAsync() => HasNext ? LoadChapterAsync(NextIndex) : Task.CompletedTask;

    public Task PreviousAsync() => HasPrevious ? LoadChapterAsync(PreviousIndex) : Task.CompletedTask;

    private int _generation;

    private async Task LoadChapterAsync(int index)
    {
        var generation = ++_generation;
        Index = index;
        Pages.Clear();
        IsLoading = true;
        Page[]? pages = null;
        await Attempt(async () => pages = await Core.GetPagesAsync(Ref.SourceId, Ref.Key, Ref.Chapters[index]), busy: false);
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
    }
}

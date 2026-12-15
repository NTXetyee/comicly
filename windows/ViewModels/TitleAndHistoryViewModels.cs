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

public sealed record ChapterRow(Chapter Chapter, ChapterProgress? Progress = null)
{
    public bool IsRead => Progress?.Read == true;

    /// <summary>Read chapters are dimmed (the list's own text colours, at lower opacity).</summary>
    public double ContentOpacity => IsRead ? 0.5 : 1.0;

    /// <summary>"Page 5 of 12" for a chapter in progress; empty otherwise.</summary>
    public string ProgressText => Progress is { Read: false, Page: > 0 } p
        ? p.PageCount is { } count ? $"Page {p.Page + 1} of {count}" : $"Page {p.Page + 1}"
        : "";

    public bool HasProgressText => ProgressText.Length > 0;

    /// <summary>Where the reader opens this chapter: the saved page, unless it was finished.</summary>
    public uint StartPage => Progress is { Read: false } p ? p.Page : 0;

    public string Title
    {
        get
        {
            var number = Chapter.Number is { } n ? $"Chapter {n.ToString("0.##", CultureInfo.CurrentCulture)}" : null;
            var volume = Chapter.Volume is { } v ? $"Vol. {v.ToString("0.##", CultureInfo.CurrentCulture)}" : null;
            var head = string.Join(" ", new[] { volume, number }.Where(s => s is not null));
            return (head.Length, string.IsNullOrWhiteSpace(Chapter.Title)) switch
            {
                (0, true) => "Untitled chapter",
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
                parts.Add("Locked");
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
                parts.Add("read");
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
    public string Kind => Folder.IsTracker ? "Tracker status" : "Folder";

    [ObservableProperty]
    public partial bool IsSelected { get; set; } = selected;
}

/// <summary>Title page: details, chapters, add to / remove from library and folders.</summary>
public sealed partial class TitleViewModel(CoreHost core, TitleRef title) : CoreViewModel(core)
{
    public TitleRef Ref { get; } = title;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Title), nameof(Authors), nameof(StatusText), nameof(Description), nameof(Tags), nameof(CoverUrl), nameof(Url), nameof(HasDetails), nameof(ShowActions))]
    public partial MangaDetails? Details { get; private set; }

    public ObservableCollection<ChapterRow> Chapters { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(InLibrary), nameof(LibraryButtonText), nameof(ShowActions))]
    public partial long? TitleId { get; private set; }

    /// <summary>B11: the source was uninstalled; the page shows what the library knows and a way back to Browse.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(StatusText))]
    public partial bool SourceMissing { get; private set; }

    [ObservableProperty]
    public partial string SourceName { get; private set; } = "";

    [ObservableProperty]
    public partial bool IsLoading { get; private set; } = true;

    public bool HasDetails => Details is not null;
    /// <summary>Library actions show with details, and for a library title whose source is gone (to remove it).</summary>
    public bool ShowActions => HasDetails || InLibrary;
    public bool InLibrary => TitleId is not null;
    public string LibraryButtonText => InLibrary ? "In library" : "Add to library";
    public string Title => Details?.Title ?? Ref.Title ?? "";
    // Some sources give details without a cover (or an empty one); keep the one from the list.
    public string? CoverUrl => Details?.CoverUrl is { Length: > 0 } cover ? cover : Ref.CoverUrl;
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
            return people.Count == 0 ? "Unknown author" : string.Join(", ", people);
        }
    }

    public string StatusText => Details is null
        ? SourceMissing ? "Source not installed" : ""
        : Details.Status switch
    {
        MangaStatus.Ongoing => "Ongoing",
        MangaStatus.Completed => "Completed",
        MangaStatus.Cancelled => "Cancelled",
        MangaStatus.Hiatus => "On hiatus",
        _ => "Unknown status",
    };

    public string ChapterCountText => Chapters.Count switch
    {
        0 => "No chapters from this source", // U11
        1 => "1 chapter",
        var n => $"{n} chapters",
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
                SourceName = sources.FirstOrDefault(s => s.Id == Ref.SourceId)?.Name ?? Ref.SourceId;
            }, busy: false);
            if (result is null)
            {
                await FindInLibraryAsync();
                return;
            }
            Details = result.Details;
            TitleId = result.Details.InLibrary;
            Chapters.Clear();
            foreach (var c in result.Chapters)
            {
                Chapters.Add(new ChapterRow(c));
            }
            OnPropertyChanged(nameof(ChapterCountText));
            await RefreshProgressAsync();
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

    public bool HasResume => Resume is not null;

    public string ResumeText => Resume switch
    {
        null => "",
        { Started: false } => "Start reading",
        { } r => $"Continue · {new ChapterRow(r.Chapter).Title}",
    };

    /// <summary>Read state per chapter and the resume point, from the core.</summary>
    public async Task RefreshProgressAsync()
    {
        try
        {
            var progress = (await Core.GetChapterProgressAsync(Ref.SourceId, Ref.Key)).ToDictionary(p => p.ChapterKey);
            for (var i = 0; i < Chapters.Count; i++)
            {
                var updated = Chapters[i] with { Progress = progress.GetValueOrDefault(Chapters[i].Chapter.Key) };
                if (updated != Chapters[i])
                {
                    Chapters[i] = updated;
                }
            }
            Resume = Chapters.Count == 0 ? null : await Core.GetResumePointAsync(Ref.SourceId, Ref.Key);
        }
        catch (CoreFailure)
        {
            // Without progress the chapters still open.
        }
    }

    /// <summary>The reader for a chapter of this title (opens on its saved page).</summary>
    public ReaderRef ReaderFor(ChapterRow row) =>
        new(Ref.SourceId, Ref.Key, Title, Chapters.Select(c => c.Chapter).ToList(), row.Chapter, row.StartPage);

    /// <summary>The reader at the resume point (Start / Continue).</summary>
    public ReaderRef? ReaderForResume() => Resume is { } r
        ? new(Ref.SourceId, Ref.Key, Title, Chapters.Select(c => c.Chapter).ToList(), r.Chapter, r.Page)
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

    // Without the source, the library still knows whether the title is in it.
    private async Task FindInLibraryAsync()
    {
        try
        {
            var sources = await Core.GetInstalledSourcesAsync();
            SourceMissing = sources.All(s => s.Id != Ref.SourceId);
            if (SourceMissing)
            {
                SourceName = Ref.SourceId;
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
            return Entry.ChapterLabel is { } c ? $"{c} · {time}" : $"Opened · {time}";
        }
    }

    public string RemoveLabel => $"Remove {Title} from history";
    public string AutomationName => $"{Title}, {Subtitle}";
}

public sealed class HistoryGroup(string header, IEnumerable<HistoryRow> rows) : ObservableCollection<HistoryRow>(rows)
{
    public string Header { get; } = header;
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
            var header = day.Key == today ? "Today"
                : day.Key == today.AddDays(-1) ? "Yesterday"
                : day.Key.ToString("dddd, MMM d", CultureInfo.CurrentCulture);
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

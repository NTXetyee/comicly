using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

// Downloads (L11, T6). The core owns the queue, the worker and the files; these only show them.

/// <summary>One chapter in the download queue.</summary>
public sealed partial class DownloadRowViewModel(DownloadItem item) : ObservableObject
{
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Heading), nameof(Detail), nameof(Progress), nameof(IsIndeterminate), nameof(ShowProgress),
        nameof(IsFailed), nameof(IsChallenge), nameof(ShowRetry), nameof(CanMove), nameof(AutomationName))]
    public partial DownloadItem Item { get; set; } = item;

    public long Id => Item.Id;
    public string SourceId => Item.SourceId;
    public string Key => Item.MangaKey;

    public string Heading => $"{Item.Title} · {new ChapterRow(Item.Chapter).Title}";

    public string Detail => Item.State switch
    {
        DownloadState.Upscaling when Item.PageCount is { } n => L.F($"Upscaling {Item.PagesDone} of {n} pages · {Item.Upscale}×"),
        DownloadState.Upscaling => L.F($"Upscaling · {Item.Upscale}×"),
        DownloadState.WaitingToUpscale => L.T("Downloaded · waiting to upscale"),
        DownloadState.Downloading when Item.PageCount is { } n => L.F($"{Item.PagesDone} of {n} pages"),
        DownloadState.Downloading => L.T("Starting"),
        DownloadState.Paused => L.T("Paused"),
        DownloadState.Failed when IsChallenge => L.T("The site asks for a quick browser check"),
        DownloadState.Failed => Item.Error is { Length: > 0 } e ? L.F($"Failed: {L.Core(e)}") : L.T("Failed"),
        _ when Item.Upscale > 0 => L.F($"Waiting · then upscaled {Item.Upscale}×"),
        _ => L.T("Waiting"),
    };

    public bool ShowProgress => Item.State is DownloadState.Downloading or DownloadState.Upscaling;

    public bool IsIndeterminate => Item.PageCount is null or 0;

    public double Progress => Item.PageCount is { } n and > 0 ? 100.0 * Item.PagesDone / n : 0;

    public bool IsFailed => Item.State == DownloadState.Failed;

    /// <summary>A Cloudflare-style check failed the item; its error is the page to open (B6).</summary>
    public bool IsChallenge => IsFailed && Item.Error is { } e && e.StartsWith("http", StringComparison.OrdinalIgnoreCase);

    public bool ShowRetry => IsFailed && !IsChallenge;

    /// <summary>Waiting rows can be reordered; the one downloading and failed ones can't.</summary>
    public bool CanMove => Item.State is DownloadState.Queued or DownloadState.Paused or DownloadState.WaitingToUpscale;

    public string AutomationName => $"{LanguageLabels.Spoken(Heading, SourceId, Key)}, {Detail}";

    public void SetProgress(uint done, uint count) => Item = Item with { PagesDone = done, PageCount = count };
}

/// <summary>A section of the queue (Downloading, Waiting, Failed) with its own header.</summary>
public sealed class DownloadGroup(string header, IEnumerable<DownloadRowViewModel> rows) : ObservableCollection<DownloadRowViewModel>(rows)
{
    public string Header { get; } = header;
}

/// <summary>L11: the download queue, its pause state and what downloads use on disk.</summary>
public sealed partial class DownloadsViewModel : CoreViewModel, IDisposable
{
    public DownloadsViewModel(CoreHost core) : base(core)
    {
        Core.DownloadsChanged += OnDownloadsChanged;
        Core.DownloadProgress += OnDownloadProgress;
        Core.ChapterDownloaded += OnChapterDownloaded;
    }

    /// <summary>The queue in the core's order.</summary>
    public ObservableCollection<DownloadRowViewModel> Rows { get; } = [];

    /// <summary>The same rows in sections, for the list.</summary>
    public ObservableCollection<DownloadGroup> Groups { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsEmpty), nameof(HasRows))]
    public partial int Count { get; private set; }

    public bool IsEmpty => Count == 0;
    public bool HasRows => Count > 0;

    /// <summary>The whole queue is paused (Pause all / Resume all).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(PauseButtonText), nameof(PauseGlyph))]
    public partial bool IsPaused { get; private set; }

    public string PauseButtonText => IsPaused ? L.T("Resume all") : L.T("Pause all");
    public string PauseGlyph => IsPaused ? "" : "";

    [ObservableProperty]
    public partial string StorageText { get; private set; } = "";

    public async Task LoadAsync()
    {
        DownloadItem[] items = [];
        await Attempt(async () => items = await Core.GetDownloadsAsync(), busy: false);
        Apply(items);
        await RefreshStorageAsync();
    }

    private void Apply(IReadOnlyList<DownloadItem> items)
    {
        // Keep row objects (and their containers) where the item is the same.
        var byId = Rows.ToDictionary(r => r.Id);
        Rows.Clear();
        foreach (var item in items)
        {
            var row = byId.TryGetValue(item.Id, out var known) ? known : new DownloadRowViewModel(item);
            row.Item = item;
            Rows.Add(row);
        }
        Groups.Clear();
        foreach (var group in Rows.GroupBy(r => SectionOf(r.Item.State)))
        {
            Groups.Add(new DownloadGroup(group.Key, group));
        }
        Count = Rows.Count;
        // Paused when something waits and nothing runs; an empty queue counts as running.
        IsPaused = items.Any(i => i.State == DownloadState.Paused)
            && items.All(i => i.State is not (DownloadState.Downloading or DownloadState.Upscaling));
    }

    private static string SectionOf(DownloadState state) => state switch
    {
        DownloadState.Downloading => L.T("Downloading"),
        DownloadState.Upscaling => L.T("Upscaling"),
        DownloadState.Failed => L.T("Failed"),
        _ => L.T("Waiting"),
    };

    public async Task RefreshStorageAsync()
    {
        try
        {
            var bytes = await Core.GetDownloadSizeAsync();
            StorageText = bytes == 0 ? "" : L.F($"Downloads use {FormatBytes(bytes)}");
        }
        catch (CoreFailure)
        {
            StorageText = "";
        }
    }

    public Task TogglePauseAsync() => Attempt(() => IsPaused ? Core.ResumeDownloadsAsync() : Core.PauseDownloadsAsync(), busy: false);

    public Task CancelAsync(DownloadRowViewModel row) => Attempt(() => Core.CancelDownloadAsync(row.Id), busy: false);

    /// <summary>W34: empties the queue (partial files go too; finished chapters stay).</summary>
    public Task CancelAllAsync() => Attempt(() => Core.CancelAllDownloadsAsync(), busy: false);

    public Task RetryAsync(DownloadRowViewModel row) => Attempt(() => Core.RetryDownloadAsync(row.Id), busy: false);

    /// <summary>
    /// Moves a waiting row up or down (-1 / +1), or to the top of the waiting rows (int.MinValue).
    /// The core's index counts the queue without failed items; the chapter downloading stays first.
    /// </summary>
    public Task MoveAsync(DownloadRowViewModel row, int by)
    {
        if (!row.CanMove)
        {
            return Task.CompletedTask;
        }
        var queue = Rows.Where(r => !r.IsFailed).ToList();
        var index = queue.IndexOf(row);
        var first = queue.FindIndex(r => r.CanMove);
        if (index < 0 || first < 0)
        {
            return Task.CompletedTask;
        }
        var to = by == int.MinValue ? first : Math.Clamp(index + by, first, queue.Count - 1);
        return to == index ? Task.CompletedTask : Attempt(() => Core.MoveDownloadAsync(row.Id, to), busy: false);
    }

    /// <summary>A failed item asked for a browser check: pass it, then retry.</summary>
    public async Task PassCheckAndRetryAsync(DownloadRowViewModel row)
    {
        if (row.Item.Error is { } url && await Core.PassBrowserCheckAsync(url) is not null)
        {
            await Attempt(async () =>
            {
                await Core.RetryDownloadAsync(row.Id);
                await Core.ResumeDownloadsAsync();
            }, busy: false);
        }
    }

    private async void OnDownloadsChanged(object? sender, EventArgs e) => await LoadAsync();

    private void OnDownloadProgress(object? sender, CoreEvent.DownloadProgress e)
    {
        var row = Rows.FirstOrDefault(r => r.Id == e.Id);
        if (row is not null)
        {
            var running = row.Item.State == DownloadState.WaitingToUpscale ? DownloadState.Upscaling
                : row.Item.State == DownloadState.Upscaling ? DownloadState.Upscaling : DownloadState.Downloading;
            if (row.Item.State != running)
            {
                row.Item = row.Item with { State = running };
            }
            row.SetProgress(e.PagesDone, e.PageCount);
        }
    }

    private async void OnChapterDownloaded(object? sender, CoreEvent.ChapterDownloaded e) => await RefreshStorageAsync();

    public void Dispose()
    {
        Core.DownloadsChanged -= OnDownloadsChanged;
        Core.DownloadProgress -= OnDownloadProgress;
        Core.ChapterDownloaded -= OnChapterDownloaded;
    }

    /// <summary>"1.42 GB", "618 MB", "12 KB".</summary>
    public static string FormatBytes(ulong bytes)
    {
        string[] units = ["bytes", "KB", "MB", "GB", "TB"];
        double value = bytes;
        var unit = 0;
        while (value >= 1000 && unit < units.Length - 1)
        {
            value /= 1024;
            unit++;
        }
        return unit == 0
            ? L.F($"{bytes} bytes")
            : value.ToString(value < 10 ? "0.##" : value < 100 ? "0.#" : "0", CultureInfo.CurrentCulture) + " " + units[unit];
    }
}

/// <summary>T6 Settings › Downloads: where downloads go and what they use.</summary>
public sealed partial class DownloadSettingsViewModel(CoreHost core) : CoreViewModel(core)
{
    [ObservableProperty]
    public partial string Location { get; private set; } = "";

    [ObservableProperty]
    public partial string UsedText { get; private set; } = "";

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            Location = await Core.GetDownloadDirAsync();
            var bytes = await Core.GetDownloadSizeAsync();
            UsedText = bytes == 0 ? L.T("Nothing downloaded") : DownloadsViewModel.FormatBytes(bytes);
        }, busy: false);
    }

    /// <summary>New downloads go to <paramref name="path"/>; existing ones stay where they are and keep working.</summary>
    public async Task SetLocationAsync(string path)
    {
        if (await Attempt(() => Core.SetDownloadDirAsync(path), busy: false) is null)
        {
            Location = await Core.GetDownloadDirAsync();
        }
    }
}

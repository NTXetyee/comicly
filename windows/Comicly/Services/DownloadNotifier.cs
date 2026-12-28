using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Microsoft.Windows.AppNotifications;
using Microsoft.Windows.AppNotifications.Builder;

namespace Comicly.Services;

/// <summary>
/// A Windows notification when the download queue empties: one per batch ("3 chapters of Ashen
/// Crown downloaded"), not one per chapter. Clicking it opens Downloads. If notifications can't be
/// registered (policy, unusual installs) downloads work the same, just without the notice.
/// </summary>
public sealed class DownloadNotifier
{
    private readonly CoreHost _core;
    private readonly Action<string> _openPage;
    // Title name per finished chapter; an upscaled download reports twice (downloaded, upscaled).
    private readonly Dictionary<string, string> _finished = [];
    private bool _registered;

    public DownloadNotifier(CoreHost core, Action<string> openPage)
    {
        _core = core;
        _openPage = openPage;
        try
        {
            // Each notice says which page it opens ("downloads" or "updates").
            AppNotificationManager.Default.NotificationInvoked += (_, e) =>
                _openPage(e.Arguments.TryGetValue("open", out var page) ? page : "downloads");
            AppNotificationManager.Default.Register();
            _registered = true;
        }
        catch (Exception e)
        {
            CrashLog.Note("Notifications unavailable: " + e.Message);
        }
        _core.ChapterDownloaded += OnChapterDownloaded;
        _core.DownloadsChanged += OnDownloadsChanged;
    }

    private async void OnChapterDownloaded(object? sender, CoreEvent.ChapterDownloaded e)
    {
        string? title = null;
        try
        {
            title = (await _core.GetDownloadsAsync()).FirstOrDefault(d => d.SourceId == e.SourceId && d.MangaKey == e.MangaKey)?.Title;
            title ??= (await _core.GetLibraryAsync(null)).FirstOrDefault(l => l.SourceId == e.SourceId && l.Key == e.MangaKey)?.Name;
        }
        catch (CoreFailure)
        {
            // The notice just says how many.
        }
        _finished[$"{e.SourceId}\u001f{e.MangaKey}\u001f{e.ChapterKey}"] = title ?? "";
        await NotifyIfDoneAsync();
    }

    private async void OnDownloadsChanged(object? sender, EventArgs e) => await NotifyIfDoneAsync();

    private async Task NotifyIfDoneAsync()
    {
        if (_finished.Count == 0)
        {
            return;
        }
        try
        {
            var queue = await _core.GetDownloadsAsync();
            // Paused (Pause all, or a browser check) still counts as pending; failed ones don't.
            if (queue.Any(d => d.State is not DownloadState.Failed))
            {
                return;
            }
        }
        catch (CoreFailure)
        {
            return;
        }
        var count = _finished.Count;
        var titles = _finished.Values.Where(t => t.Length > 0).Distinct().ToList();
        _finished.Clear();
        if (!_registered)
        {
            return;
        }
        var what = count == 1 ? "1 chapter" : $"{count} chapters";
        var of = titles.Count switch
        {
            0 => "",
            1 => $" of {titles[0]}",
            2 => $" of {titles[0]} and {titles[1]}",
            _ => $" of {titles[0]} and {titles.Count - 1} more",
        };
        try
        {
            AppNotificationManager.Default.Show(new AppNotificationBuilder()
                .AddArgument("open", "downloads")
                .AddText("Downloads finished")
                .AddText($"{what}{of} ready to read offline.")
                .BuildNotification());
        }
        catch (Exception e)
        {
            CrashLog.Note("Notification failed: " + e.Message);
        }
    }

    /// <summary>A library refresh found new chapters ("Notify about new chapters"). Opens Updates.</summary>
    public void NotifyNewChapters(LibraryRefreshResult r)
    {
        if (!_registered)
        {
            return;
        }
        try
        {
            AppNotificationManager.Default.Show(new AppNotificationBuilder()
                .AddArgument("open", "updates")
                .AddText("New chapters")
                .AddText(Comicly.ViewModels.LibraryRefresher.NotificationText(r))
                .BuildNotification());
        }
        catch (Exception e)
        {
            CrashLog.Note("Notification failed: " + e.Message);
        }
    }
}

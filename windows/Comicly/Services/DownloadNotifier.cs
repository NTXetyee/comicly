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
    private readonly Action _openDownloads;
    private readonly List<string> _finished = []; // title names, one per chapter
    private bool _registered;

    public DownloadNotifier(CoreHost core, Action openDownloads)
    {
        _core = core;
        _openDownloads = openDownloads;
        try
        {
            AppNotificationManager.Default.NotificationInvoked += (_, _) => _openDownloads();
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
        _finished.Add(title ?? "");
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
        var titles = _finished.Where(t => t.Length > 0).Distinct().ToList();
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
                .AddText("Downloads finished")
                .AddText($"{what}{of} ready to read offline.")
                .BuildNotification());
        }
        catch (Exception e)
        {
            CrashLog.Note("Notification failed: " + e.Message);
        }
    }
}

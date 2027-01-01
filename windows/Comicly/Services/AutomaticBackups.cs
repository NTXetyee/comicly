using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;

namespace Comicly.Services;

/// <summary>
/// Asks the core for the daily backup: after the app started, and every hour for a window that stays open.
/// The core decides whether one is due; a failure shows on Settings › Backups &amp; import.
/// </summary>
public static class AutomaticBackups
{
    /// <summary>Documents\Comicly\Backups; a test run's own data folder keeps them out of the user's documents.</summary>
    public static string DefaultFolder =>
        Environment.GetEnvironmentVariable("COMICLY_DATA_DIR") is { Length: > 0 }
            ? Path.Combine(App.DataDirectory, "automatic-backups")
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Comicly", "Backups");

    private static DispatcherTimer? _timer;

    public static void Start(CoreHost core)
    {
        // Without the library there is nothing to save, and an empty backup would take the place of today's.
        if (core.OpenError is not null)
        {
            return;
        }
        // Out of the way of the start: covers, sync and the library refresh go first.
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(20) };
        _timer.Tick += async (t, _) =>
        {
            ((DispatcherTimer)t!).Interval = TimeSpan.FromHours(1);
            try
            {
                await core.AutomaticBackupAsync(DefaultFolder);
            }
            catch (CoreFailure e)
            {
                CrashLog.Note("Automatic backup: " + e.Message);
            }
        };
        _timer.Start();
    }
}

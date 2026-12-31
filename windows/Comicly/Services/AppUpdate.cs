using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;
using Microsoft.Win32;

namespace Comicly.Services;

/// <summary>Where the reader was when an update closed Comicly; kept in windows-ui.json until the next start.</summary>
public sealed record Whereabouts(string Tag, long? Folder, string? SourceId, string? Key, string? Title);

/// <summary>
/// Updates this copy of Comicly (<see cref="AppUpdater"/> finds and fetches the version): a click makes a backup and
/// starts the setup program, which asks for Windows' permission, closes Comicly, installs and opens it again.
/// </summary>
internal static class AppUpdate
{
    private const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\{6E5B0C1A-7C0D-4B52-9C1F-6B9C0E6B7A31}_is1";

    private static DispatcherTimer? _timer;

    public static AppUpdater Updater { get; } = new(Options());

    private static UpdaterOptions Options()
    {
        var o = new UpdaterOptions(new AboutViewModel(typeof(App).Assembly).AppVersion,
            RuntimeInformation.ProcessArchitecture == Architecture.Arm64 ? "arm64" : "x64", Path.Combine(App.DataDirectory, "update"))
        {
            Installed = IsInstalled(),
            Unmetered = MeteredNetwork.IsUnmetered,
            Enabled = () => App.Prefs.CheckForUpdates,
        };
        // Tests answer in GitHub's place, on this PC only; other test runs ask nobody.
        return Environment.GetEnvironmentVariable("COMICLY_UPDATE_FEED") is { } feed && Uri.TryCreate(feed, UriKind.Absolute, out var u) && u is { Scheme: "http", Host: "127.0.0.1" }
            ? o with { Feed = feed, Downloads = u.GetLeftPart(UriPartial.Authority) + "/" }
            : Environment.GetEnvironmentVariable("COMICLY_DATA_DIR") is { Length: > 0 } ? o with { Enabled = () => false } : o;
    }

    private static bool IsInstalled()
    {
        try
        {
            using var key = Registry.LocalMachine.OpenSubKey(UninstallKey);
            return key?.GetValue("InstallLocation") is string folder
                && string.Equals(Path.TrimEndingDirectorySeparator(folder), Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory), StringComparison.OrdinalIgnoreCase);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            return false;
        }
    }

    public static void Start()
    {
        Updater.Load();
        // Out of the way of the start; then every hour whether a day has passed, for a window that stays open.
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(15) };
        _timer.Tick += (t, _) =>
        {
            ((DispatcherTimer)t!).Interval = TimeSpan.FromHours(1);
            _ = Updater.CheckAsync();
        };
        _timer.Start();
    }

    /// <summary>The click on "Update to v…".</summary>
    public static async Task InstallAsync()
    {
        if (!Updater.CanStart)
        {
            return;
        }
        if (!Updater.Installed)
        {
            await Windows.System.Launcher.LaunchUriAsync(new Uri(Updater.Page));
            return;
        }
        if (await Updater.TakeAsync() is not { } setup)
        {
            return;
        }
        await using (setup)
        {
            try
            {
                await App.Core.BackupBeforeUpdateAsync();
            }
            catch (CoreFailure e)
            {
                Updater.Fail(L.F($"Nothing was changed: the backup before the update didn't work. {L.Core(e.Message)}"));
                return;
            }
            App.Prefs.Reopen = App.MainWindow.Whereabouts();
            App.Prefs.Save();
            try
            {
                // Started as the reader, so Comicly opens as the reader again; the setup program asks for its rights itself.
                using var process = Process.Start(new ProcessStartInfo(setup.Name, "/SILENT /SUPPRESSMSGBOXES /NORESTART /UPDATE") { UseShellExecute = false });
                if (process is null)
                {
                    Updater.PutBack();
                    return;
                }
                // The setup program closes this window on its way. Still here when it ends: the reader said no, or it failed.
                await process.WaitForExitAsync();
                CrashLog.Note($"Update: the setup program ended with {process.ExitCode} before closing Comicly");
                if (process.ExitCode is 0 or 1 or 2 or 5)
                {
                    Updater.PutBack();
                }
                else
                {
                    Updater.Fail(L.T("The setup program stopped. Nothing was changed."));
                }
            }
            catch (Exception e) when (e is Win32Exception or InvalidOperationException)
            {
                CrashLog.Note("Update: " + e.Message);
                Updater.Fail(L.T("Windows didn't start the setup program."));
            }
            App.Prefs.Reopen = null;
            App.Prefs.Save();
        }
    }
}

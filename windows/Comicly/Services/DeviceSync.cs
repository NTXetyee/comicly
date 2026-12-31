using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;

namespace Comicly.Services;

/// <summary>
/// When the devices sync (the core does it, device_sync.rs): after the start, some seconds after something changed
/// here or in the folder, now and then while the window is open, and once more when it closes.
/// </summary>
internal static class DeviceSync
{
    private static CoreHost _core = null!;
    private static DispatcherTimer _soon = null!;
    private static DispatcherTimer _often = null!;
    private static FileSystemWatcher? _watcher;
    private static Task? _round;
    private static bool _again;
    private static bool _dirty;

    public static bool IsSyncing => _round is not null;

    public static DeviceSyncResult? LastResult { get; private set; }

    /// <summary>A round began or ended, or syncing was turned on or off. On the UI thread.</summary>
    public static event Action? Changed;

    public static void Start(CoreHost core)
    {
        _core = core;
        _soon = new DispatcherTimer();
        _soon.Tick += (_, _) => _ = SyncAsync();
        _often = new DispatcherTimer { Interval = TimeSpan.FromMinutes(10) };
        _often.Tick += (_, _) => _ = SyncAsync();
        _often.Start();
        core.LibraryChanged += OnChanged;
        core.HistoryChanged += OnChanged;
        core.FoldersChanged += OnChanged;
        core.SourcesChanged += OnChanged;
        _ = WatchAsync();
        Soon(TimeSpan.FromSeconds(3));
    }

    /// <summary>The folder was picked or changed, or syncing turned off.</summary>
    public static async Task SettingsChangedAsync()
    {
        LastResult = null;
        await WatchAsync();
        await SyncAsync();
    }

    public static async Task SyncAsync()
    {
        _soon.Stop();
        if (_round is not null)
        {
            _again = true;
            await _round;
            return;
        }
        _dirty = false;
        _round = RoundAsync();
        Changed?.Invoke();
        await _round;
        _round = null;
        Changed?.Invoke();
        if (_again)
        {
            _again = false;
            Soon(TimeSpan.FromSeconds(5));
        }
    }

    private static async Task RoundAsync()
    {
        try
        {
            LastResult = await _core.SyncDevicesAsync();
        }
        catch (CoreFailure e)
        {
            LastResult = null; // The core keeps the reason; Settings › Sync shows it.
            CrashLog.Step("Device sync: " + e.Message);
        }
    }

    private static void OnChanged(object? sender, EventArgs e)
    {
        _dirty = true;
        // Not put off by the next change: reading page after page would never sync.
        Soon(TimeSpan.FromSeconds(20));
    }

    private static void Soon(TimeSpan wait)
    {
        if (!_soon.IsEnabled || _soon.Interval > wait)
        {
            _soon.Stop();
            _soon.Interval = wait;
            _soon.Start();
        }
    }

    private static async Task WatchAsync()
    {
        _watcher?.Dispose();
        _watcher = null;
        try
        {
            if ((await _core.GetDeviceSyncAsync()).Folder is not { } folder)
            {
                return;
            }
            var ui = Microsoft.UI.Dispatching.DispatcherQueue.GetForCurrentThread();
            var watcher = new FileSystemWatcher(folder, "*.comiclysync") { IncludeSubdirectories = true };
            void Arrived(object sender, FileSystemEventArgs e) => ui.TryEnqueue(() =>
            {
                if (_round is null) // Our own file, otherwise.
                {
                    Soon(TimeSpan.FromSeconds(4));
                }
            });
            watcher.Changed += Arrived;
            watcher.Created += Arrived;
            watcher.Renamed += Arrived;
            watcher.EnableRaisingEvents = true;
            _watcher = watcher;
        }
        catch (Exception e) when (e is CoreFailure or ArgumentException or IOException)
        {
            // The folder is away: the round says so, and the ten minutes try again.
        }
    }

    /// <summary>The window closes: what was read last should be there on the next device. Waits a moment at most.</summary>
    public static void Finish()
    {
        if (_dirty && _round is null)
        {
            try
            {
                _core.SyncDevicesAsync().Wait(TimeSpan.FromSeconds(4));
            }
            catch (AggregateException)
            {
                // Next time.
            }
        }
    }
}

using System.Diagnostics.CodeAnalysis;
using Comicly.Services;
using Comicly.ViewModels;
using Comicly.ViewModels.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;

namespace Comicly;

public partial class App : Application
{
    public App()
    {
        InitializeComponent();
        UnhandledException += (_, e) => CrashLog.Write(e.Exception, "XAML");
        // Missing resource keys and failed bindings name the culprit, unlike XamlParseException.
        DebugSettings.XamlResourceReferenceFailed += (_, e) => CrashLog.Note("XAML resource: " + e.Message);
        DebugSettings.BindingFailed += (_, e) => CrashLog.Note("Binding: " + e.Message);
    }

    /// <summary>The app's single core connection, opened at launch.</summary>
    public static CoreHost Core { get; private set; } = null!;

    public static ShellViewModel Shell { get; private set; } = null!;

    public static MainWindow MainWindow { get; private set; } = null!;

    /// <summary>Onboarding progress, kept by the core.</summary>
    public static IOnboardingStore OnboardingStore { get; private set; } = null!;

    /// <summary>AniList sync runs (M3).</summary>
    public static TrackerSync Sync { get; private set; } = null!;

    /// <summary>Library refresh (L10): tracker pull plus new chapters from sources.</summary>
    public static LibraryRefresher Refresher { get; private set; } = null!;

    public static UiPrefs Prefs { get; } = UiPrefs.Load();

    /// <summary>Demo list and source (Advanced › Developer, or COMICLY_DEMO_SOURCES=1 for UI tests).</summary>
    public static bool DemoSources => Prefs.DemoSources || Environment.GetEnvironmentVariable("COMICLY_DEMO_SOURCES") == "1";

    /// <summary>
    /// %LOCALAPPDATA%\Comicly (the app is unpackaged). COMICLY_DATA_DIR overrides it, which the
    /// UI tests use to start from an empty library.
    /// </summary>
    /// <summary>Kept alive for the app's lifetime (it listens to the core).</summary>
    public static Services.DownloadNotifier? Notifier { get; private set; }

    public static string DataDirectory =>
        Environment.GetEnvironmentVariable("COMICLY_DATA_DIR") is { Length: > 0 } dir
            ? dir
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Comicly");

    [SuppressMessage("Usage", "VSTHRD100:Avoid async void methods", Justification = "WinUI entry point.")]
    protected override async void OnLaunched(LaunchActivatedEventArgs args)
    {
        try
        {
            var dispatcher = new DispatcherQueueUiDispatcher(DispatcherQueue.GetForCurrentThread());
            ViewModels.LibraryViewModel.Options = Prefs.LibraryView ?? new();
            Services.BrowserCheck.UseProfileFolder();
            Core = CoreHost.Open(DataDirectory, dispatcher, DemoSources);
            Core.SetPdfReader(new Services.PdfPages());
            Core.BrowserCheck = new Services.BrowserCheck(DispatcherQueue.GetForCurrentThread());
            // M3: the tracker token lives in Credential Manager; the core only keeps it in memory.
            foreach (var tracker in new[] { Comicly.Core.Tracker.AniList, Comicly.Core.Tracker.MyAnimeList, Comicly.Core.Tracker.Kitsu, Comicly.Core.Tracker.MangaUpdates, Comicly.Core.Tracker.MangaBaka })
            {
                if (Services.TokenStore.Load(Services.TokenStore.KeyFor(tracker)) is { } token)
                {
                    Core.TrackerUseToken(tracker, token);
                }
            }
            // MangaDex isn't offered any more (core 0.22.0): forget a sign-in kept from an older build.
            Services.TokenStore.Delete(Services.TokenStore.KeyFor(Comicly.Core.Tracker.MangaDex));
            // MyAnimeList, Kitsu and MangaBaka tokens are refreshed by the core; keep the new
            // one (MangaBaka's old refresh token stops working the moment it is used).
            Core.TrackerTokenChanged += (_, e) => Services.TokenStore.Save(Services.TokenStore.KeyFor(e.Tracker), e.Token);
            Core.UseGoogleToken(Services.TokenStore.Load(Services.TokenStore.GoogleDrive));
            Sync = new TrackerSync(Core);
            Refresher = new LibraryRefresher(Core, Sync) { NetworkAllowed = Services.MeteredNetwork.IsUnmetered };
            OnboardingStore = new CoreOnboardingStore(Core);
            Shell = new ShellViewModel(Core);
            _ = ViewModels.Services.LanguageLabels.StartAsync(Core);

            MainWindow = new MainWindow(Shell);
            Notifier = new Services.DownloadNotifier(Core, page => MainWindow.DispatcherQueue.TryEnqueue(() =>
            {
                MainWindow.Activate();
                MainWindow.Navigate(page);
            }));
            MainWindow.Activate();
            await MainWindow.InitializeAsync();
            // Design 5: find out once (and after updates) whether this device can upscale.
            _ = Upscaler.EnsureProbedAsync(Prefs.UpscaleOnCpu);
            // Design 5.2: "Download upscaled" bakes in the core with this device's upscaler.
            BakeUpscaler.Register(Core);
            Services.AutomaticBackups.Start(Core);
            Services.DeviceSync.Start(Core);
            Services.AppUpdate.Start();
            // Design 3.1: pull on app open and when the window comes back (the core waits 5 minutes
            // between pulls); there is no background timer.
            // "Refresh when the app opens" adds the source check to that pull.
            Refresher.NewChapters += (_, r) => Notifier?.NotifyNewChapters(r);
            if ((await Core.GetSettingsAsync()).RefreshOnAppOpen)
            {
                _ = Refresher.RefreshAsync(automatic: true);
            }
            else
            {
                _ = Sync.SyncAsync(force: false);
            }
            MainWindow.Activated += (_, a) =>
            {
                if (a.WindowActivationState != WindowActivationState.Deactivated)
                {
                    _ = Sync.SyncAsync(force: false);
                }
            };
        }
        catch (Exception e)
        {
            CrashLog.Write(e);
            throw;
        }
    }
}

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
        UnhandledException += (_, e) => CrashLog.Write(e.Exception);
        // Missing resource keys and failed bindings name the culprit, unlike XamlParseException.
        DebugSettings.XamlResourceReferenceFailed += (_, e) => CrashLog.Note("XAML resource: " + e.Message);
        DebugSettings.BindingFailed += (_, e) => CrashLog.Note("Binding: " + e.Message);
    }

    /// <summary>The app's single core connection, opened at launch.</summary>
    public static CoreHost Core { get; private set; } = null!;

    public static ShellViewModel Shell { get; private set; } = null!;

    public static MainWindow MainWindow { get; private set; } = null!;

    /// <summary>STUB until core 0.2.0: onboarding progress in memory (see InMemoryOnboardingStore).</summary>
    public static IOnboardingStore OnboardingStore { get; } = new InMemoryOnboardingStore();

    /// <summary>
    /// %LOCALAPPDATA%\Comicly (the app is unpackaged). COMICLY_DATA_DIR overrides it, which the
    /// UI tests use to start from an empty library.
    /// </summary>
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
            Core = CoreHost.Open(DataDirectory, dispatcher);
            Shell = new ShellViewModel(Core);

            MainWindow = new MainWindow(Shell);
            MainWindow.Activate();
            await MainWindow.InitializeAsync();
        }
        catch (Exception e)
        {
            CrashLog.Write(e);
            throw;
        }
    }
}

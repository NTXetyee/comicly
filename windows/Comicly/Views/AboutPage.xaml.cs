using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Views;

public sealed partial class AboutPage : Page
{
    public AboutPage()
    {
        InitializeComponent();
        // External links get an "open in browser" icon; each card needs its own element.
        foreach (var card in Rows.Children.OfType<CommunityToolkit.WinUI.Controls.SettingsCard>())
        {
            if (card.Tag is string url && url.StartsWith("https://", StringComparison.Ordinal))
            {
                card.ActionIcon = new FontIcon { Glyph = "\uE8A7" };
            }
        }
        // B4: text selection marks Tapped as handled, so listen to handled taps too.
        VersionText.AddHandler(TappedEvent, new Microsoft.UI.Xaml.Input.TappedEventHandler(OnVersionTapped), handledEventsToo: true);
        Loaded += async (_, _) =>
        {
            await Updates.LoadAsync();
            if (Updates.CheckForUpdates)
            {
                await Services.AppUpdate.AskAsync(); // Who looks here wants to know now.
            }
            Updates.PropertyChanged += async (_, e) =>
            {
                if (e.PropertyName == nameof(Updates.CheckForUpdates) && Updates.CheckForUpdates)
                {
                    await Updates.PendingSave;
                    await Services.AppUpdate.AskAsync();
                }
            };
        };
        Unloaded += (_, _) => Updates.Dispose();
    }

    public Comicly.ViewModels.Services.UpdateSettingsViewModel Updates { get; } = new(App.Core);

    public Comicly.ViewModels.Services.AppUpdater Updater => Services.AppUpdate.Updater;

    private async void OnWhatsNewClick(object sender, RoutedEventArgs e) =>
        await Windows.System.Launcher.LaunchUriAsync(new Uri(Updater.Page));

    public AboutViewModel ViewModel { get; } = new(typeof(App).Assembly);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("About")];

    private int _versionTaps;

    // Clicking the version five times shows the Developer section in Settings › Advanced.
    private void OnVersionTapped(object sender, Microsoft.UI.Xaml.Input.TappedRoutedEventArgs e)
    {
        if (App.Prefs.DeveloperMode)
        {
            DeveloperInfo.IsOpen = true; // Already on: say so instead of doing nothing.
            return;
        }
        if (++_versionTaps < 5)
        {
            return;
        }
        App.Prefs.DeveloperMode = true;
        App.Prefs.Save();
        DeveloperInfo.IsOpen = true;
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnLinkClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: string url } && Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            await Windows.System.Launcher.LaunchUriAsync(uri);
        }
    }
}

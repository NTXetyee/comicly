using Comicly.ViewModels.Models;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class AdvancedPage : Page
{
    public AdvancedPage()
    {
        InitializeComponent();
    }

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Advanced")];

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        DeveloperSection.Visibility = App.Prefs.DeveloperMode ? Visibility.Visible : Visibility.Collapsed;
        DemoToggle.IsOn = App.Prefs.DemoSources;
        CpuUpscaleToggle.IsOn = App.Prefs.UpscaleOnCpu;
        await LoadSessionsAsync();
    }

    private async Task LoadSessionsAsync()
    {
        try
        {
            var sessions = await App.Core.GetWebSessionsAsync();
            SessionsCard.Description = sessions.Length == 0
                ? L.T("No site has asked for a browser check yet.")
                : string.Join(", ", sessions.Select(s => s.Host).Order(StringComparer.OrdinalIgnoreCase));
            ClearSessionsButton.IsEnabled = sessions.Length > 0;
        }
        catch (CoreFailure f)
        {
            SessionsCard.Description = f.Message;
        }
    }

    private async void OnClearSessionsClick(object sender, RoutedEventArgs e)
    {
        try
        {
            await App.Core.ClearWebSessionsAsync();
            // The in-app browser keeps its own copy; it drops them the next time it opens.
            Services.BrowserCheck.ClearCookiesOnNextOpen();
        }
        catch (CoreFailure f)
        {
            SessionsCard.Description = f.Message;
            return;
        }
        await LoadSessionsAsync();
    }

    private void OnDemoToggled(object sender, RoutedEventArgs e)
    {
        if (App.Prefs.DemoSources != DemoToggle.IsOn)
        {
            App.Prefs.DemoSources = DemoToggle.IsOn;
            App.Prefs.Save();
        }
    }

    private void OnCpuUpscaleToggled(object sender, RoutedEventArgs e)
    {
        if (App.Prefs.UpscaleOnCpu != CpuUpscaleToggle.IsOn)
        {
            App.Prefs.UpscaleOnCpu = CpuUpscaleToggle.IsOn;
            App.Prefs.Save();
            _ = Comicly.Services.Upscaler.EnsureProbedAsync(App.Prefs.UpscaleOnCpu);
        }
    }

    private void OnHideDeveloperClick(object sender, RoutedEventArgs e)
    {
        App.Prefs.DeveloperMode = false;
        App.Prefs.Save();
        DeveloperSection.Visibility = Visibility.Collapsed;
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

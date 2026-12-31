using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class DownloadSettingsPage : Page
{
    public DownloadSettingsPage()
    {
        InitializeComponent();
    }

    public DownloadSettingsViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Downloads")];

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnOpenFolderClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.Location.Length == 0)
        {
            return;
        }
        Directory.CreateDirectory(ViewModel.Location);
        await Windows.System.Launcher.LaunchFolderPathAsync(ViewModel.Location);
    }

    private async void OnChangeFolderClick(object sender, RoutedEventArgs e)
    {
        if (await FolderDialog.PickAsync(ViewModel.Location) is { } folder)
        {
            await ViewModel.SetLocationAsync(folder);
        }
    }
}

using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class LibraryPage : Page
{
    public LibraryPage()
    {
        InitializeComponent();
    }

    public LibraryViewModel ViewModel { get; } = new(App.Core);

    /// <summary>The folder shown; null for All.</summary>
    public long? FolderId => ViewModel.FolderId;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync(e.Parameter as long?);
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        ViewModel.Dispose();
    }

    private void OnUpdatesClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("updates");

    private void OnDisplayClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), new ComingSoonInfo("Display & filter", "M1", "Library"));

    private void OnConnectTrackerClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), ComingSoonInfo.From(SettingsCatalog.Find("tracking")!));

    private void OnBrowseSourcesClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

    private void OnImportBackupClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), ComingSoonInfo.From(SettingsCatalog.Find("backups")!));
}

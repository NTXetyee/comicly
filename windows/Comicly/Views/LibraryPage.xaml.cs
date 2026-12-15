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
        ViewModel.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(LibraryViewModel.Columns))
            {
                LayoutGrid();
            }
        };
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

    // Cover size follows "Covers per row" (2–10): the row is split evenly, covers keep 2:3.
    private void OnGridSizeChanged(object sender, SizeChangedEventArgs e) => LayoutGrid();

    private void LayoutGrid()
    {
        if (Grid.ItemsPanelRoot is not ItemsWrapGrid panel || Grid.ActualWidth <= 0)
        {
            return;
        }
        var columns = Math.Max(2, ViewModel.Columns);
        var width = Math.Floor((Grid.ActualWidth - Grid.Padding.Left - Grid.Padding.Right) / columns) - 4;
        panel.ItemWidth = Math.Max(80, width);
        panel.ItemHeight = Math.Max(80, width) * 1.5 + 64; // cover + two title lines
        panel.MaximumRowsOrColumns = columns;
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

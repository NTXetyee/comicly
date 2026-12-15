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
            if (e.PropertyName == nameof(LibraryViewModel.IsListLayout))
            {
                GridLayoutItem.IsChecked = !ViewModel.IsListLayout;
                ListLayoutItem.IsChecked = ViewModel.IsListLayout;
            }
            if (e.PropertyName is nameof(LibraryViewModel.Columns) or nameof(LibraryViewModel.CoverTitle) or nameof(LibraryViewModel.ShowGridLayout))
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
        panel.ItemHeight = Math.Max(80, width) * 1.5 + (ViewModel.TitleBelowCover ? 64 : 16); // cover (+ two title lines)
        panel.MaximumRowsOrColumns = columns;
    }

    private void OnUpdatesClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("updates");

    private void OnGridLayoutClick(object sender, RoutedEventArgs e) => ViewModel.IsListLayout = false;

    private void OnListLayoutClick(object sender, RoutedEventArgs e) => ViewModel.IsListLayout = true;

    private void OnDisplayMoreClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), new ComingSoonInfo("Sort and filter", "M2", "Library"));

    // Click on a cover: open details (Resume reading comes with the reader in M2).
    private void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is LibraryCard card)
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), card.ToRef());
        }
    }

    private void OnOpenItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: LibraryCard card })
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), card.ToRef());
        }
    }

    private async void OnRemoveItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: LibraryCard card })
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = $"Remove “{card.Name}” from your library?",
            Content = "It leaves every folder. History and your tracker are not changed.",
            PrimaryButtonText = "Remove",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.RemoveAsync(card);
        }
    }

    // B9: these are Settings pages; open them inside the Settings tab so the pane and Back agree.
    private void OnConnectTrackerClick(object sender, RoutedEventArgs e) => OpenSetting("tracking");

    private void OnBrowseSourcesClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

    private void OnImportBackupClick(object sender, RoutedEventArgs e) => OpenSetting("backups");

    private static void OpenSetting(string id)
    {
        App.MainWindow.Navigate("settings");
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), ComingSoonInfo.From(SettingsCatalog.Find(id)!));
    }

    // "Library" in "Library › On Hold" goes to All.
    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0 && ViewModel.FolderId is not null)
        {
            App.MainWindow.OpenLibraryFolder(null);
        }
    }
}

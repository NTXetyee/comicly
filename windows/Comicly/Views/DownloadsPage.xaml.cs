using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class DownloadsPage : Page
{
    public DownloadsPage()
    {
        InitializeComponent();
    }

    public DownloadsViewModel ViewModel { get; } = new(App.Core);

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        ViewModel.Dispose();
    }

    private static DownloadRowViewModel? RowOf(object sender) => (sender as FrameworkElement)?.Tag as DownloadRowViewModel;

    private async void OnPauseAllClick(object sender, RoutedEventArgs e) => await ViewModel.TogglePauseAsync();

    private async void OnCancelAllClick(object sender, RoutedEventArgs e)
    {
        var count = ViewModel.Count;
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = count == 1 ? L.T("Cancel 1 download?") : L.F($"Cancel all {count} downloads?"),
            Content = L.T("The queue is emptied. Chapters already downloaded stay."),
            PrimaryButtonText = L.T("Cancel all"),
            CloseButtonText = L.T("Keep"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.CancelAllAsync();
        }
    }

    private void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is DownloadRowViewModel row)
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(row.Item.SourceId, row.Item.MangaKey, row.Item.Title));
        }
    }

    private async void OnCancelClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await ViewModel.CancelAsync(row);
        }
    }

    private async void OnRetryClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await (row.IsChallenge ? ViewModel.PassCheckAndRetryAsync(row) : ViewModel.RetryAsync(row));
        }
    }

    private async void OnCheckClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await ViewModel.PassCheckAndRetryAsync(row);
        }
    }

    private async void OnMoveTopClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await ViewModel.MoveAsync(row, int.MinValue);
        }
    }

    private async void OnMoveUpClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await ViewModel.MoveAsync(row, -1);
        }
    }

    private async void OnMoveDownClick(object sender, RoutedEventArgs e)
    {
        if (RowOf(sender) is { } row)
        {
            await ViewModel.MoveAsync(row, 1);
        }
    }
}

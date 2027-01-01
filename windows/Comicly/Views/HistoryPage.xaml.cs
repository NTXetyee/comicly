using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class HistoryPage : Page
{
    public HistoryPage()
    {
        InitializeComponent();
    }

    public HistoryViewModel ViewModel { get; } = new(App.Core);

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

    private void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is HistoryRow row)
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(row.SourceId, row.Key, row.Title, row.CoverUrl));
        }
    }

    private async void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: HistoryRow row })
        {
            await ViewModel.RemoveAsync(row);
        }
    }

    // Clearing everything asks first (H2).
    private async void OnClearClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.IsEmpty)
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.T("Clear history?"),
            Content = L.T("This removes every entry. Your library isn't changed."),
            PrimaryButtonText = L.T("Clear"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.ClearAsync();
        }
    }
}

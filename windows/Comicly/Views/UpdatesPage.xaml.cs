using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class UpdatesPage : Page
{
    public UpdatesPage()
    {
        InitializeComponent();
    }

    public UpdatesViewModel ViewModel { get; } = new(App.Core, App.Refresher);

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

    private async void OnRefreshClick(object sender, RoutedEventArgs e) => await ViewModel.Refresher.RefreshAsync();

    private async void OnRefreshInvoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        await ViewModel.Refresher.RefreshAsync();
    }

    // A click reads the chapter, like a chapter row on the title page.
    private async void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is UpdateRow row && await ViewModel.ReaderForAsync(row) is { } reader)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), reader);
        }
    }

    private async void OnDownloadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: UpdateRow row })
        {
            await ViewModel.DownloadAsync(row);
        }
    }

    // Right-click / Shift+F10: only what applies to this chapter.
    private void OnRowContextRequested(UIElement sender, ContextRequestedEventArgs args)
    {
        if (sender is not FrameworkElement { DataContext: UpdateRow row } element)
        {
            return;
        }
        args.Handled = true;
        var menu = new MenuFlyout();
        void Add(string text, string glyph, Func<Task> action)
        {
            var item = new MenuFlyoutItem { Text = text, Icon = new FontIcon { Glyph = glyph } };
            item.Click += async (_, _) => await action();
            menu.Items.Add(item);
        }
        Add(L.T("Read"), "", async () =>
        {
            if (await ViewModel.ReaderForAsync(row) is { } reader)
            {
                App.MainWindow.NavigateSub(typeof(ReaderPage), reader);
            }
        });
        Add(L.T("Open title"), "", () =>
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(row.SourceId, row.Key, row.Title, row.CoverUrl));
            return Task.CompletedTask;
        });
        menu.Items.Add(new MenuFlyoutSeparator());
        if (row.Read)
        {
            Add(L.T("Mark unread"), "", () => ViewModel.MarkReadAsync(row, false));
        }
        else
        {
            Add(L.T("Mark read"), "", () => ViewModel.MarkReadAsync(row, true));
        }
        if (row.CanDownload)
        {
            Add(L.T("Download"), "", () => ViewModel.DownloadAsync(row));
        }
        if (args.TryGetPosition(element, out var point))
        {
            menu.ShowAt(element, point);
        }
        else
        {
            menu.ShowAt(element);
        }
    }
}

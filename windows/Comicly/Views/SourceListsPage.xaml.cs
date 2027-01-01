using System.ComponentModel;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class SourceListsPage : Page, INotifyPropertyChanged
{
    public SourceListsPage()
    {
        InitializeComponent();
        // B6: TextBox marks Enter as handled, so listen to handled key presses too.
        UrlBox.AddHandler(KeyDownEvent, new KeyEventHandler(OnUrlKeyDown), handledEventsToo: true);
        ViewModel.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(SourceListsViewModel.IsBusy))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(NotBusy)));
            }
        };
    }

    public SourceListsViewModel ViewModel { get; } = new(App.Core);

    public bool NotBusy => !ViewModel.IsBusy;

    public event PropertyChangedEventHandler? PropertyChanged;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        // Opened from Settings or from Browse; the breadcrumb says which.
        Crumbs.ItemsSource = new[] { e.Parameter as string ?? L.T("Settings"), L.T("Source Lists") };
        await ViewModel.LoadAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        ViewModel.Dispose();
    }

    private async void OnAddClick(object sender, RoutedEventArgs e) => await ViewModel.AddAsync();

    private async void OnUrlKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == Windows.System.VirtualKey.Enter && !ViewModel.IsBusy)
        {
            e.Handled = true;
            await ViewModel.AddAsync();
        }
    }

    private async void OnRefreshClick(object sender, RoutedEventArgs e) => await ViewModel.RefreshAsync();

    private async void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: SourceListRow row })
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.F($"Remove “{row.Name}”?"),
            Content = L.T("Sources you installed from it stay installed."),
            PrimaryButtonText = L.T("Remove"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.RemoveAsync(row.Url);
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

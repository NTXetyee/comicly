using System.ComponentModel;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class BrowsePage : Page, INotifyPropertyChanged
{
    public BrowsePage()
    {
        InitializeComponent();
        ViewModel.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName is nameof(BrowseViewModel.Revision) or nameof(BrowseViewModel.LastInstallSummary))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasContent)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ShowEmptyState)));
            }
            if (e.PropertyName == nameof(BrowseViewModel.LastInstallHadFailures))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SummarySeverity)));
            }
        };
    }

    public BrowseViewModel ViewModel { get; } = new(App.Core);

    public bool HasContent => !ViewModel.ShowEmpty || ViewModel.HasInstallSummary;

    public bool ShowEmptyState => !HasContent;

    public InfoBarSeverity SummarySeverity => ViewModel.LastInstallHadFailures ? InfoBarSeverity.Warning : InfoBarSeverity.Success;

    private void OnSummaryClosed(InfoBar sender, InfoBarClosedEventArgs args) => ViewModel.LastInstallSummary = null;

    public event PropertyChangedEventHandler? PropertyChanged;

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

    private void OnSourceListsClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(SourceListsPage), L.T("Browse"));

    private async void OnInstallFileClick(object sender, RoutedEventArgs e)
    {
        var files = await App.MainWindow.PickSourceFilesAsync();
        await ViewModel.InstallFilesAsync(files);
    }

    private void OnOpenSourceClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: SourceRowViewModel row })
        {
            App.MainWindow.NavigateSub(typeof(SourcePage), row.Id);
        }
    }

    private async void OnInstallClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: SourceRowViewModel row })
        {
            await ViewModel.InstallAsync(row);
        }
    }

    private async void OnUpdateClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: SourceRowViewModel row })
        {
            await ViewModel.UpdateAsync(row);
        }
    }

    private async void OnPreferredClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: SourceRowViewModel row })
        {
            await ViewModel.SetPreferredAsync(row);
        }
    }

    private async void OnUninstallClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: SourceRowViewModel row })
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.F($"Uninstall {row.Name}?"),
            Content = L.T("Titles from this source stay in your library and history."),
            PrimaryButtonText = L.T("Uninstall"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.UninstallAsync(row);
        }
    }
}

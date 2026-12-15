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
            if (e.PropertyName == nameof(BrowseViewModel.Revision))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasContent)));
            }
        };
    }

    public BrowseViewModel ViewModel { get; } = new(App.Core);

    public bool HasContent => !ViewModel.ShowEmpty;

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

    private void OnSourceListsClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(SourceListsPage), "Browse");

    private async void OnInstallFileClick(object sender, RoutedEventArgs e)
    {
        if (await App.MainWindow.PickSourceFileAsync() is { } data)
        {
            await ViewModel.InstallFileAsync(data);
        }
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
            Title = $"Uninstall {row.Name}?",
            Content = "Titles from this source stay in your library and history.",
            PrimaryButtonText = "Uninstall",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.UninstallAsync(row);
        }
    }
}

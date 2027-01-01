using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class LibrarySettingsPage : Page
{
    public LibrarySettingsPage()
    {
        InitializeComponent();
    }

    public LibrarySettingsViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Library")];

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

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private void OnErrorClosed(InfoBar sender, InfoBarClosedEventArgs args) => ViewModel.ErrorMessage = null;

    private async void OnNewFolderClick(object sender, RoutedEventArgs e) =>
        await ShowNameDialogAsync(L.T("New folder"), L.T("Create"), "", ViewModel.CreateFolderAsync);

    private async void OnRenameClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: FolderRowViewModel row })
        {
            await ShowNameDialogAsync(L.F($"Rename “{row.Name}”"), L.T("Rename"), row.Name, name => ViewModel.RenameFolderAsync(row.Id, name));
        }
    }

    private async void OnMoveUpClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: FolderRowViewModel row })
        {
            await ViewModel.MoveFolderAsync(row.Id, -1);
        }
    }

    private async void OnMoveDownClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: FolderRowViewModel row })
        {
            await ViewModel.MoveFolderAsync(row.Id, 1);
        }
    }

    private async void OnDeleteClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: FolderRowViewModel row })
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.F($"Delete “{row.Name}”?"),
            Content = L.T("The folder is removed. Its titles stay in your library."),
            PrimaryButtonText = L.T("Delete"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.DeleteFolderAsync(row.Id);
        }
    }

    // Name dialog for create / rename. Core errors (empty, duplicate …) show inside the dialog,
    // which stays open so the name can be fixed.
    private async Task ShowNameDialogAsync(string title, string action, string initial, Func<string, Task<string?>> submit)
    {
        var box = new TextBox
        {
            Text = initial,
            PlaceholderText = L.T("Folder name"),
            Header = L.T("Name"),
            SelectionStart = 0,
            SelectionLength = initial.Length,
        };
        AutomationProperties.SetAutomationId(box, "FolderName");
        var error = new TextBlock
        {
            Style = (Style)Application.Current.Resources["DangerBodyTextStyle"],
            TextWrapping = TextWrapping.Wrap,
            Visibility = Visibility.Collapsed,
        };
        AutomationProperties.SetLiveSetting(error, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Assertive);
        var panel = new StackPanel { Spacing = 8, MinWidth = 320 };
        panel.Children.Add(box);
        panel.Children.Add(error);

        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = title,
            Content = panel,
            PrimaryButtonText = action,
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = ActualTheme,
        };
        dialog.PrimaryButtonClick += async (d, args) =>
        {
            var deferral = args.GetDeferral();
            try
            {
                var message = await submit(box.Text);
                if (message is not null)
                {
                    args.Cancel = true;
                    error.Text = message;
                    error.Visibility = Visibility.Visible;
                    ViewModel.ErrorMessage = null; // shown in the dialog instead of the page
                }
            }
            finally
            {
                deferral.Complete();
            }
        };
        await dialog.ShowAsync();
    }
}

using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class TrackingSettingsPage : Page
{
    public TrackingSettingsPage()
    {
        InitializeComponent();
    }

    public TrackingViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = ["Settings", "Tracking"];

    public string UnavailableText => ViewModel.SignInUnavailable
        ? "AniList sign-in isn't set up in this build yet (it needs Comicly's AniList client id)."
        : "";

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
        Bindings.Update();
        if (ViewModel.IsConnected)
        {
            await ViewModel.CountListAsync();
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnConnectClick(object sender, RoutedEventArgs e)
    {
        string url;
        try
        {
            url = App.Core.TrackerSignInUrl(TrackingViewModel.AniList);
        }
        catch (Exception ex) when (ex is Comicly.Core.CoreException)
        {
            return;
        }
        var callback = await TrackerSignInWindow.ShowAsync(XamlRoot, "AniList", url, App.Core.TrackerRedirectUri(TrackingViewModel.AniList));
        if (callback is null)
        {
            return;
        }
        if (await ViewModel.CompleteSignInAsync(callback) is { } token)
        {
            TokenStore.Save("anilist", token);
        }
    }

    private async void OnSignOutClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of AniList?",
            Content = "Comicly forgets the sign-in on this PC. Your list on AniList stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutAsync();
            TokenStore.Delete("anilist");
        }
    }

    private async void OnCheckListClick(object sender, RoutedEventArgs e) => await ViewModel.CountListAsync();

    // Owner decision 25: back the list up before anything syncs. The file goes where the user picks.
    private async void OnBackUpClick(object sender, RoutedEventArgs e)
    {
        var picker = new Windows.Storage.Pickers.FileSavePicker
        {
            SuggestedFileName = $"AniList manga list {DateTime.Now:yyyy-MM-dd}",
        };
        picker.FileTypeChoices.Add("JSON", [".json"]);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickSaveFileAsync() is not { } file)
        {
            return;
        }
        try
        {
            var json = await ViewModel.ExportAsync();
            await File.WriteAllTextAsync(file.Path, json);
            await new ContentDialog
            {
                XamlRoot = XamlRoot,
                Title = "List backed up",
                Content = $"Saved to {file.Path}.",
                CloseButtonText = "OK",
                RequestedTheme = ActualTheme,
            }.ShowAsync();
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or Comicly.ViewModels.Models.CoreFailure)
        {
            await new ContentDialog
            {
                XamlRoot = XamlRoot,
                Title = "The backup wasn't saved",
                Content = ex.Message,
                CloseButtonText = "OK",
                RequestedTheme = ActualTheme,
            }.ShowAsync();
        }
    }
}

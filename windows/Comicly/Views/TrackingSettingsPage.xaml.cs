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

    public TrackerSync Sync => App.Sync;

    /// <summary>The automatic source search while it runs, else what's left to link.</summary>
    public string LinkDescription => Sync.IsMatching ? Sync.MatchingText : ViewModel.LinkText;

    public string[] Crumbs { get; } = ["Settings", "Tracking"];

    public string UnavailableText => ViewModel.SignInUnavailable
        ? "AniList sign-in isn't set up in this build yet (it needs Comicly's AniList client id)."
        : "";

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
        await ViewModel.LoadMalAsync();
        Bindings.Update();
        App.Core.TrackersChanged += OnTrackersChanged;
        Sync.PropertyChanged += OnSyncChanged;
        ViewModel.PropertyChanged += OnSyncChanged;
        if (ViewModel.IsConnected)
        {
            await ViewModel.RefreshSyncInfoAsync();
            await ViewModel.CountListAsync();
        }
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.Core.TrackersChanged -= OnTrackersChanged;
        Sync.PropertyChanged -= OnSyncChanged;
        ViewModel.PropertyChanged -= OnSyncChanged;
    }

    private void OnSyncChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName is nameof(TrackerSync.MatchingText) or nameof(TrackingViewModel.LinkText))
        {
            Bindings.Update();
        }
    }

    private async void OnTrackersChanged(object? sender, EventArgs e)
    {
        if (ViewModel.IsConnected)
        {
            await ViewModel.RefreshSyncInfoAsync();
        }
    }

    private async void OnSyncClick(object sender, RoutedEventArgs e)
    {
        await App.Sync.SyncAsync(force: true);
        await ViewModel.RefreshSyncInfoAsync();
    }

    private void OnLinkTitlesClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(LinkTitlesPage));

    private async void OnSendNowClick(object sender, RoutedEventArgs e) => await ViewModel.SendNowAsync();

    private void OnOpenBackupsClick(object sender, RoutedEventArgs e)
    {
        var folder = App.Core.TrackerBackupFolder();
        Directory.CreateDirectory(folder);
        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(folder) { UseShellExecute = true });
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
        var callback = await TrackerSignInWindow.ShowAsync(XamlRoot, "AniList", url, u => App.Core.TrackerIsRedirect(TrackingViewModel.AniList, u));
        if (callback is null)
        {
            return;
        }
        if (await ViewModel.CompleteSignInAsync(callback) is { } token)
        {
            TokenStore.Save("anilist", token);
            // The first sync writes the list backup before anything is sent.
            await App.Sync.SyncAsync(force: true);
            await ViewModel.RefreshSyncInfoAsync();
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

    private async void OnConnectMalClick(object sender, RoutedEventArgs e)
    {
        if (await SignInMalAsync(this))
        {
            await ViewModel.LoadMalAsync();
        }
    }

    /// <summary>MyAnimeList sign-in (PKCE in the in-app web view); also used by the tracking sheet.</summary>
    public static async Task<bool> SignInMalAsync(FrameworkElement owner)
    {
        string url;
        try
        {
            url = App.Core.TrackerSignInUrl(TrackingViewModel.Mal);
        }
        catch (Exception ex) when (ex is Comicly.Core.CoreException)
        {
            return false;
        }
        var callback = await TrackerSignInWindow.ShowAsync(owner.XamlRoot, "MyAnimeList", url, u => App.Core.TrackerIsRedirect(TrackingViewModel.Mal, u));
        if (callback is null)
        {
            return false;
        }
        var vm = new TrackingViewModel(App.Core);
        if (await vm.CompleteMalSignInAsync(callback) is { } token)
        {
            TokenStore.Save(TokenStore.KeyFor(TrackingViewModel.Mal), token);
            return true;
        }
        await new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = "MyAnimeList sign-in didn't finish",
            Content = vm.ErrorMessage ?? "Try again.",
            CloseButtonText = "OK",
            RequestedTheme = owner.ActualTheme,
        }.ShowAsync();
        return false;
    }

    private async void OnSignOutMalClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of MyAnimeList?",
            Content = "Comicly forgets the sign-in on this PC. Your list on MyAnimeList stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutMalAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.Mal));
        }
    }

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

using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;
using Tracker = Comicly.Core.Tracker;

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

    /// <summary>B26/B27: the sign-in stopped working (revoked or expired); the account and the queue stay.</summary>
    public bool SignInBroken => Sync.SignInNeeded is not null && ViewModel.IsConnected;

    public string AccountLine => SignInBroken && ViewModel.Account is { } a
        ? $"{a.Name} · the sign-in stopped working"
        : ViewModel.AccountText;

    // A dead sign-in has no "valid until"; "Waiting to send" right below says what's queued.
    public string ExpiryLine => SignInBroken ? "" : ViewModel.ExpiryText;

    public Visibility SignOutVisibility => ViewModel.IsConnected && !SignInBroken ? Visibility.Visible : Visibility.Collapsed;

    public Visibility SignInAgainVisibility => SignInBroken ? Visibility.Visible : Visibility.Collapsed;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
        await ViewModel.LoadAniListAsync();
        await ViewModel.LoadMalAsync();
        await ViewModel.LoadKitsuAsync();
        await ViewModel.LoadMangaUpdatesAsync();
        await ViewModel.LoadMangaDexAsync();
        await ViewModel.LoadMangaBakaAsync();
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
        if (e.PropertyName is nameof(TrackerSync.MatchingText) or nameof(TrackingViewModel.LinkText)
            or nameof(TrackerSync.SignInNeeded) or nameof(TrackingViewModel.AccountText) or nameof(TrackingViewModel.ExpiryText))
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
        if (await ConnectAsync(this, ViewModel.Preferred, ViewModel, sync: false))
        {
            await ReloadAccountsAsync();
            await SyncProgressDialog.ShowAsync(this, pull: true);
            await ViewModel.RefreshSyncInfoAsync();
        }
    }

    private async Task ReloadAccountsAsync()
    {
        await ViewModel.LoadAsync();
        await ViewModel.LoadMalAsync();
        await ViewModel.LoadKitsuAsync();
        await ViewModel.LoadMangaUpdatesAsync();
        await ViewModel.LoadMangaDexAsync();
        await ViewModel.LoadMangaBakaAsync();
    }

    private async void OnProgressClick(object sender, RoutedEventArgs e)
    {
        await SyncProgressDialog.ShowAsync(this, pull: false);
        await ViewModel.RefreshSyncInfoAsync();
    }

    /// <summary>
    /// Signs in to any tracker in its own way: AniList, MyAnimeList and MangaBaka in the in-app web view, the
    /// others with a password (MangaDex also with the user's API client). True when signed in.
    /// </summary>
    public static async Task<bool> ConnectAsync(FrameworkElement owner, Tracker tracker, TrackingViewModel? vm = null, bool sync = true) => tracker switch
    {
        Tracker.AniList => await SignInAniListAsync(owner, vm, sync) is not null,
        Tracker.MyAnimeList or Tracker.MangaBaka => await SignInWebAsync(owner, tracker),
        _ => await SignInPasswordAsync(owner, tracker),
    };

    // T13: pick a tracker, confirm, sign in to it when needed, switch, then show the first sync.
    private async void OnChangeClick(object sender, RoutedEventArgs e)
    {
        var choices = await ViewModel.ChoicesAsync();
        var list = new ListView
        {
            SelectionMode = ListViewSelectionMode.Single,
            ItemsSource = choices,
            ItemTemplate = (DataTemplate)Resources["PreferredChoiceTemplate"],
        };
        AutomationProperties.SetName(list, "Trackers");
        AutomationProperties.SetAutomationId(list, "PreferredChoices");
        list.SelectedItem = choices.FirstOrDefault(c => c.Current);
        var picker = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Preferred tracker",
            Content = new StackPanel
            {
                Spacing = 12,
                MinWidth = 340,
                Children =
                {
                    new TextBlock
                    {
                        Text = "The preferred tracker syncs both ways. The others are edited by hand on a title's tracking sheet. MangaDex can't be preferred: it keeps no chapter count.",
                        TextWrapping = TextWrapping.Wrap,
                        Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"],
                    },
                    list,
                },
            },
            PrimaryButtonText = "Next",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary,
            IsPrimaryButtonEnabled = false,
            RequestedTheme = ActualTheme,
        };
        list.SelectionChanged += (_, _) =>
            picker.IsPrimaryButtonEnabled = list.SelectedItem is PreferredChoice { Current: false };
        if (await picker.ShowAsync() != ContentDialogResult.Primary
            || list.SelectedItem is not PreferredChoice choice)
        {
            return;
        }
        var (title, text, button) = TrackingViewModel.SwitchText(ViewModel.Preferred, choice.Tracker, ViewModel.IsConnected);
        var confirm = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = title,
            Content = new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap },
            PrimaryButtonText = button,
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = ActualTheme,
        };
        if (await confirm.ShowAsync() != ContentDialogResult.Primary)
        {
            return;
        }
        if (!choice.Connected && !await ConnectAsync(this, choice.Tracker, sync: false))
        {
            return;
        }
        if (!await ViewModel.SwitchAsync(choice.Tracker))
        {
            await new ContentDialog
            {
                XamlRoot = XamlRoot,
                Title = $"Still on {ViewModel.PreferredName}",
                Content = new TextBlock { Text = ViewModel.ErrorMessage ?? "The switch didn't finish. Try again.", TextWrapping = TextWrapping.Wrap },
                CloseButtonText = "OK",
                RequestedTheme = ActualTheme,
            }.ShowAsync();
            return;
        }
        await ReloadAccountsAsync();
        Bindings.Update();
        await SyncProgressDialog.ShowAsync(this, pull: true);
        await ViewModel.RefreshSyncInfoAsync();
        await ViewModel.CountListAsync();
    }

    /// <summary>
    /// AniList sign-in in the in-app web view, then (with <paramref name="sync"/>, while AniList is
    /// the preferred tracker) the first sync, which backs the list up before anything is sent.
    /// Returns the account name, or null. Also used by onboarding (O2).
    /// </summary>
    public static async Task<string?> SignInAniListAsync(FrameworkElement owner, TrackingViewModel? vm = null, bool sync = true)
    {
        string url;
        try
        {
            url = App.Core.TrackerSignInUrl(TrackingViewModel.AniList);
        }
        catch (Exception ex) when (ex is Comicly.Core.CoreException)
        {
            return null;
        }
        var callback = await TrackerSignInWindow.ShowAsync(owner.XamlRoot, "AniList", url, u => App.Core.TrackerIsRedirect(TrackingViewModel.AniList, u));
        if (callback is null)
        {
            return null;
        }
        vm ??= new TrackingViewModel(App.Core);
        if (await vm.CompleteSignInAsync(callback) is not { } token)
        {
            return null;
        }
        TokenStore.Save("anilist", token);
        if (sync && App.Core.Preferred == TrackingViewModel.AniList)
        {
            await App.Sync.SyncAsync(force: true);
        }
        return vm.AniListAccount?.Name ?? "";
    }

    private async void OnSignOutClick(object sender, RoutedEventArgs e)
    {
        var name = ViewModel.PreferredName;
        var tracker = ViewModel.Preferred;
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = $"Sign out of {name}?",
            Content = $"Comicly forgets the sign-in on this PC. Your list on {name} stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutAsync();
            TokenStore.Delete(TokenStore.KeyFor(tracker));
        }
    }

    private async void OnConnectAniListClick(object sender, RoutedEventArgs e)
    {
        if (await SignInAniListAsync(this, ViewModel) is not null)
        {
            await ViewModel.LoadAniListAsync();
        }
    }

    private async void OnSignOutAniListClick(object sender, RoutedEventArgs e)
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
            await ViewModel.SignOutAniListAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.AniList));
        }
    }

    private async void OnConnectMalClick(object sender, RoutedEventArgs e)
    {
        if (await SignInWebAsync(this, TrackingViewModel.Mal))
        {
            await ViewModel.LoadMalAsync();
        }
    }

    private async void OnConnectMangaBakaClick(object sender, RoutedEventArgs e)
    {
        if (await SignInWebAsync(this, TrackingViewModel.MangaBaka))
        {
            await ViewModel.LoadMangaBakaAsync();
        }
    }

    private async void OnSignOutMangaBakaClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of MangaBaka?",
            Content = "Comicly forgets the sign-in on this PC. Your list on MangaBaka stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutMangaBakaAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.MangaBaka));
        }
    }

    /// <summary>
    /// MyAnimeList or MangaBaka sign-in (PKCE in the in-app web view); also used by the tracking
    /// sheet. Closing the window cancels it quietly.
    /// </summary>
    public static async Task<bool> SignInWebAsync(FrameworkElement owner, Tracker tracker)
    {
        var name = ViewModels.Models.TrackerNames.Name(tracker);
        string url;
        try
        {
            url = App.Core.TrackerSignInUrl(tracker);
        }
        catch (Exception ex) when (ex is Comicly.Core.CoreException)
        {
            return false;
        }
        var callback = await TrackerSignInWindow.ShowAsync(owner.XamlRoot, name, url, u => App.Core.TrackerIsRedirect(tracker, u));
        if (callback is null)
        {
            return false;
        }
        var vm = new TrackingViewModel(App.Core);
        if (await vm.CompleteWebSignInAsync(tracker, callback) is { } token)
        {
            TokenStore.Save(TokenStore.KeyFor(tracker), token);
            return true;
        }
        await new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = $"{name} sign-in didn't finish",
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

    private async void OnConnectKitsuClick(object sender, RoutedEventArgs e)
    {
        if (await SignInPasswordAsync(this, TrackingViewModel.Kitsu))
        {
            await ViewModel.LoadKitsuAsync();
        }
    }

    private async void OnConnectMangaUpdatesClick(object sender, RoutedEventArgs e)
    {
        if (await SignInPasswordAsync(this, TrackingViewModel.MangaUpdates))
        {
            await ViewModel.LoadMangaUpdatesAsync();
        }
    }

    private async void OnConnectMangaDexClick(object sender, RoutedEventArgs e)
    {
        if (await SignInPasswordAsync(this, TrackingViewModel.MangaDex))
        {
            await ViewModel.LoadMangaDexAsync();
        }
    }

    private async void OnSignOutMangaDexClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of MangaDex?",
            Content = "Comicly forgets the sign-in and your API client on this PC. Your list on MangaDex stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutMangaDexAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.MangaDex));
        }
    }

    /// <summary>
    /// Password sign-in (Kitsu: email; MangaUpdates: username; MangaDex: the user's API client and
    /// username) in a Comicly dialog. The password
    /// goes to the tracker once through the core and is never stored; only the token goes to
    /// Credential Manager. Also used by the tracking sheet.
    /// </summary>
    public static async Task<bool> SignInPasswordAsync(FrameworkElement owner, Tracker tracker)
    {
        var (name, userHeader, userHint) = TrackingViewModel.PasswordSignIn(tracker);
        var email = new TextBox { Header = userHeader, PlaceholderText = userHint };
        if (tracker == Tracker.Kitsu)
        {
            email.InputScope = new Microsoft.UI.Xaml.Input.InputScope { Names = { new Microsoft.UI.Xaml.Input.InputScopeName(Microsoft.UI.Xaml.Input.InputScopeNameValue.EmailSmtpAddress) } };
        }
        AutomationProperties.SetAutomationId(email, tracker == Tracker.Kitsu ? "KitsuEmail" : $"{name}User");
        var password = new PasswordBox { Header = "Password" };
        AutomationProperties.SetAutomationId(password, $"{name}Password");
        // MangaDex: the user's own personal API client.
        var withClient = tracker == Tracker.MangaDex;
        var (idHeader, secretHeader, clientNote) = TrackingViewModel.ClientSignIn;
        var clientId = new TextBox { Header = idHeader, PlaceholderText = "personal-client-…" };
        AutomationProperties.SetAutomationId(clientId, $"{name}ClientId");
        var clientSecret = new PasswordBox { Header = secretHeader };
        AutomationProperties.SetAutomationId(clientSecret, $"{name}ClientSecret");
        var error = new TextBlock
        {
            TextWrapping = TextWrapping.Wrap,
            Visibility = Visibility.Collapsed,
            Foreground = (Microsoft.UI.Xaml.Media.Brush)Application.Current.Resources["SystemFillColorCriticalBrush"],
        };
        AutomationProperties.SetLiveSetting(error, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Assertive);
        var note = new TextBlock
        {
            Text = withClient ? clientNote : $"Comicly sends these to {name} once to sign in. The password isn't kept.",
            TextWrapping = TextWrapping.Wrap,
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
        };
        var progress = new ProgressRing { IsActive = false, Width = 20, Height = 20, HorizontalAlignment = HorizontalAlignment.Left };
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = $"Connect {name}",
            Content = withClient
                ? new StackPanel { Spacing = 12, MinWidth = 320, Children = { clientId, clientSecret, email, password, note, error, progress } }
                : new StackPanel { Spacing = 12, MinWidth = 320, Children = { email, password, note, error, progress } },
            PrimaryButtonText = "Sign in",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary,
            IsPrimaryButtonEnabled = false,
            RequestedTheme = owner.ActualTheme,
        };
        void Validate() => dialog.IsPrimaryButtonEnabled =
            !progress.IsActive && !string.IsNullOrWhiteSpace(email.Text) && password.Password.Length > 0
            && (!withClient || (!string.IsNullOrWhiteSpace(clientId.Text) && clientSecret.Password.Length > 0));
        email.TextChanged += (_, _) => Validate();
        password.PasswordChanged += (_, _) => Validate();
        clientId.TextChanged += (_, _) => Validate();
        clientSecret.PasswordChanged += (_, _) => Validate();
        var vm = new TrackingViewModel(App.Core);
        var signedIn = false;
        dialog.PrimaryButtonClick += async (_, args) =>
        {
            // Stay open while signing in; close only when it worked.
            args.Cancel = true;
            var deferral = args.GetDeferral();
            progress.IsActive = true;
            error.Visibility = Visibility.Collapsed;
            email.IsEnabled = password.IsEnabled = clientId.IsEnabled = clientSecret.IsEnabled = false;
            Validate();
            var token = await vm.SignInPasswordAsync(tracker, email.Text.Trim(), password.Password, clientId.Text.Trim(), clientSecret.Password.Trim());
            progress.IsActive = false;
            email.IsEnabled = password.IsEnabled = clientId.IsEnabled = clientSecret.IsEnabled = true;
            if (token is not null)
            {
                TokenStore.Save(TokenStore.KeyFor(tracker), token);
                password.Password = "";
                signedIn = true;
                deferral.Complete();
                dialog.Hide();
                return;
            }
            error.Text = vm.ErrorMessage ?? $"{name} sign-in didn't finish. Try again.";
            error.Visibility = Visibility.Visible;
            password.Password = "";
            password.Focus(FocusState.Programmatic);
            Validate();
            deferral.Complete();
        };
        await dialog.ShowAsync();
        password.Password = "";
        clientSecret.Password = "";
        return signedIn;
    }

    private async void OnSignOutKitsuClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of Kitsu?",
            Content = "Comicly forgets the sign-in on this PC. Your list on Kitsu stays as it is.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutKitsuAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.Kitsu));
        }
    }

    private async void OnSignOutMangaUpdatesClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = "Sign out of MangaUpdates?",
            Content = "Comicly forgets the sign-in on this PC. Your lists on MangaUpdates stay as they are.",
            PrimaryButtonText = "Sign out",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.SignOutMangaUpdatesAsync();
            TokenStore.Delete(TokenStore.KeyFor(TrackingViewModel.MangaUpdates));
        }
    }

    // Owner decision 25: back the list up before anything syncs. The file goes where the user picks.
    private async void OnBackUpClick(object sender, RoutedEventArgs e)
    {
        var picker = new Windows.Storage.Pickers.FileSavePicker
        {
            SuggestedFileName = $"{ViewModel.PreferredName} manga list {DateTime.Now:yyyy-MM-dd}",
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

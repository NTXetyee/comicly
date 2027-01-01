using Comicly.Services;
using Comicly.ViewModels;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class DeviceSyncPage : Page
{
    public DeviceSyncPage()
    {
        InitializeComponent();
    }

    public DeviceSyncViewModel ViewModel { get; } = new(App.Core, Environment.MachineName);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Sync between devices")];

    private string PlaceGlyph(bool google) => google ? "\uE753" : "\uE8B7";

    private string StopText(bool google) => google ? L.T("Sign out") : L.T("Stop syncing");

    private Visibility NoOthers(bool has) => has ? Visibility.Collapsed : Visibility.Visible;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        DeviceSync.Changed += OnSyncChanged;
        await ShowAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        DeviceSync.Changed -= OnSyncChanged;
    }

    private async void OnSyncChanged() => await ShowAsync();

    private async Task ShowAsync() => await ViewModel.LoadAsync(DeviceSync.LastResult, DeviceSync.IsSyncing);

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnGoogleClick(object sender, RoutedEventArgs e)
    {
        using var reply = new LoopbackReply();
        var url = await App.Core.GoogleSignInUrlAsync(reply.Address);
        var answer = await TrackerSignIn.ShowAsync(XamlRoot, "Google Drive", url,
            cancel => reply.WaitAsync(L.T("Done. You can close this page and go back to Comicly."), cancel));
        if (answer is not null && await ViewModel.FinishGoogleAsync(answer) is { } token)
        {
            TokenStore.Save(TokenStore.GoogleDrive, token);
            await DeviceSync.SettingsChangedAsync();
        }
    }

    private async void OnStopClick(object sender, RoutedEventArgs e)
    {
        await ViewModel.TurnOffAsync();
        TokenStore.Delete(TokenStore.GoogleDrive);
        await DeviceSync.SettingsChangedAsync();
    }

    private async void OnChangeFolderClick(object sender, RoutedEventArgs e)
    {
        // Where a synced folder most likely is.
        var start = ViewModel.IsOn ? ViewModel.Folder
            : new[] { Environment.GetEnvironmentVariable("OneDrive"), Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments) }.FirstOrDefault(Directory.Exists) ?? "";
        if (await FolderDialog.PickAsync(start) is not { } folder)
        {
            return;
        }
        // The folder Comicly made in it, picked by itself on the second device.
        if (Path.GetFileName(folder.TrimEnd('\\')) == "Comicly Sync" && Path.GetDirectoryName(folder.TrimEnd('\\')) is { } above)
        {
            folder = above;
        }
        if (await ViewModel.TurnOnAsync(folder))
        {
            await DeviceSync.SettingsChangedAsync();
        }
    }

    private async void OnSyncNowClick(object sender, RoutedEventArgs e) => await DeviceSync.SyncAsync();

    private async void OnNameLostFocus(object sender, RoutedEventArgs e) => await RenameAsync();

    private async void OnNameKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == Windows.System.VirtualKey.Enter)
        {
            e.Handled = true;
            await RenameAsync();
        }
    }

    private async Task RenameAsync()
    {
        var before = ViewModel.DeviceName;
        await ViewModel.RenameAsync(NameBox.Text);
        NameBox.Text = ViewModel.DeviceName;
        if (ViewModel.DeviceName != before)
        {
            await DeviceSync.SyncAsync();
        }
    }
}

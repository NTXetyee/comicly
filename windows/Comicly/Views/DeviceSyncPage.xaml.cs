using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class DeviceSyncPage : Page
{
    private bool _showing;
    private bool _picking;

    public DeviceSyncPage()
    {
        InitializeComponent();
    }

    public DeviceSyncViewModel ViewModel { get; } = new(App.Core, Environment.MachineName);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Sync between devices")];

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

    private async Task ShowAsync()
    {
        await ViewModel.LoadAsync(DeviceSync.LastResult, DeviceSync.IsSyncing);
        if (!_picking)
        {
            _showing = true;
            OnSwitch.IsOn = ViewModel.IsOn;
            _showing = false;
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    // On asks for the folder; without one the switch goes back.
    private async void OnToggled(object sender, RoutedEventArgs e)
    {
        if (_showing || OnSwitch.IsOn == ViewModel.IsOn)
        {
            return;
        }
        if (!OnSwitch.IsOn)
        {
            await ViewModel.TurnOffAsync();
            await DeviceSync.SettingsChangedAsync();
        }
        else if (!await PickFolderAsync())
        {
            _showing = true;
            OnSwitch.IsOn = false;
            _showing = false;
        }
    }

    private async void OnChangeFolderClick(object sender, RoutedEventArgs e) => await PickFolderAsync();

    private async Task<bool> PickFolderAsync()
    {
        // Where a synced folder most likely is.
        var start = ViewModel.IsOn ? ViewModel.Folder
            : new[] { Environment.GetEnvironmentVariable("OneDrive"), Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments) }.FirstOrDefault(Directory.Exists) ?? "";
        _picking = true;
        var picked = await FolderDialog.PickAsync(start);
        _picking = false;
        if (picked is not { } folder)
        {
            return false;
        }
        // The folder Comicly made in it, picked by itself on the second device.
        if (Path.GetFileName(folder.TrimEnd('\\')) == "Comicly Sync" && Path.GetDirectoryName(folder.TrimEnd('\\')) is { } above)
        {
            folder = above;
        }
        if (!await ViewModel.TurnOnAsync(folder))
        {
            return false;
        }
        await DeviceSync.SettingsChangedAsync();
        return true;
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

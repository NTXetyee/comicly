using System.ComponentModel;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

/// <summary>L8 Sync center, opened from the library's sync line.</summary>
public sealed partial class SyncCenterPage : Page, INotifyPropertyChanged
{
    public SyncCenterPage()
    {
        InitializeComponent();
    }

    public SyncCenterViewModel ViewModel { get; } = new(App.Core);

    public TrackerSync Sync => App.Sync;

    public string[] Crumbs { get; } = [L.T("Library"), L.T("Sync center")];

    public bool HasUnlinked => ViewModel.UnlinkedCount > 0;
    public bool HasRemoved => ViewModel.RemovedCount > 0;
    public bool NoActivity => !ViewModel.HasActivity;
    public bool SignInNeeded => Sync.SignInNeeded is not null;

    public event PropertyChangedEventHandler? PropertyChanged;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel.PropertyChanged += (_, a) =>
        {
            if (a.PropertyName is nameof(SyncCenterViewModel.UnlinkedCount) or nameof(SyncCenterViewModel.RemovedCount) or nameof(SyncCenterViewModel.HasActivity))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasUnlinked)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasRemoved)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(NoActivity)));
            }
        };
        Sync.PropertyChanged += OnSyncChanged;
        App.Core.TrackersChanged += OnTrackersChanged;
        await ViewModel.LoadAsync(Sync);
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        Sync.PropertyChanged -= OnSyncChanged;
        App.Core.TrackersChanged -= OnTrackersChanged;
    }

    private void OnSyncChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(TrackerSync.SignInNeeded))
        {
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SignInNeeded)));
        }
    }

    // Sends and pulls raise TrackersChanged; reload once things settle.
    private bool _reloading;
    private bool _changedAgain;

    private async void OnTrackersChanged(object? sender, EventArgs e)
    {
        if (_reloading)
        {
            _changedAgain = true;
            return;
        }
        _reloading = true;
        try
        {
            do
            {
                _changedAgain = false;
                await Task.Delay(400);
                await ViewModel.LoadAsync(Sync);
            }
            while (_changedAgain);
        }
        finally
        {
            _reloading = false;
        }
    }

    private async void OnSyncNowClick(object sender, RoutedEventArgs e)
    {
        await Sync.SyncAsync(force: true);
        await ViewModel.LoadAsync(Sync);
    }

    private async void OnUndoClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is SyncLogRow row)
        {
            await ViewModel.UndoAsync(row, Sync);
        }
    }

    private void OnLinkTitlesClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(LinkTitlesPage));

    private void OnOpenTrackingClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(TrackingSettingsPage));

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class UpscaleSettingsPage : Page
{
    private bool _syncing;

    public UpscaleSettingsPage()
    {
        InitializeComponent();
    }

    public UpscaleSettingsViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = ["Settings", "Upscaling"];

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        Upscaler.Changed += OnUpscalerChanged;
        await ViewModel.LoadAsync();
        Sync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        Upscaler.Changed -= OnUpscalerChanged;
    }

    private void OnUpscalerChanged() => DispatcherQueue.TryEnqueue(Sync);

    private void Sync()
    {
        _syncing = true;
        WhileReadingSwitch.IsOn = ViewModel.WhileReading;
        ScaleBox.SelectedIndex = ViewModel.ScaleIndex;
        AheadBox.Value = ViewModel.PagesAhead;
        SkipBox.SelectedIndex = ViewModel.SkipIndex;
        CacheBox.SelectedIndex = ViewModel.CacheIndex;
        ClearButton.IsEnabled = !ViewModel.CacheEmpty;
        FormatBox.SelectedIndex = ViewModel.FormatIndex;
        ChargingSwitch.IsOn = ViewModel.OnlyWhileCharging;
        SaverSwitch.IsOn = ViewModel.PauseInBatterySaver;
        _syncing = false;
        // A PC without a battery is always charging: the switch would do nothing.
        ChargingCard.Visibility = HasBattery() ? Visibility.Visible : Visibility.Collapsed;

        var probe = Upscaler.Probe;
        ProbeRing.IsActive = Upscaler.IsProbing;
        ProbeRing.Visibility = Upscaler.IsProbing ? Visibility.Visible : Visibility.Collapsed;
        DeviceCard.Header = Upscaler.Available ? "Ready" : Upscaler.IsProbing ? "Checking…" : "Unavailable";
        DeviceCard.Description = Upscaler.Available
            ? $"Upscaling runs on the {Upscaler.DeviceLabel} ({Upscaler.DeviceName})."
            : Upscaler.UnavailableReason;
        Describe(NpuCard, NpuRole, probe?.Npu, probe?.Device == UpscaleDevice.Npu, "Used first");
        Describe(GpuCard, GpuRole, probe?.Gpu, probe?.Device == UpscaleDevice.Gpu, "Fallback");
        CpuCard.Visibility = probe?.Cpu is null ? Visibility.Collapsed : Visibility.Visible;
        Describe(CpuCard, CpuRole, probe?.Cpu, probe?.Device == UpscaleDevice.Cpu, "Last resort");

        // Disabled looks disabled and says why on hover.
        var reason = Upscaler.Available ? null : Upscaler.UnavailableReason;
        foreach (var card in new Control[] { WhileReadingCard, ScaleCard, AheadCard, SkipCard, FormatCard, ChargingCard, SaverCard })
        {
            card.IsEnabled = Upscaler.Available;
        }
        ToolTipService.SetToolTip(ReadingGroup, reason);
        ToolTipService.SetToolTip(BakeGroup, reason);
    }

    private static bool HasBattery()
    {
        try
        {
            return Microsoft.Windows.System.Power.PowerManager.BatteryStatus != Microsoft.Windows.System.Power.BatteryStatus.NotPresent;
        }
        catch (Exception)
        {
            return true;
        }
    }

    private static void Describe(CommunityToolkit.WinUI.Controls.SettingsCard card, TextBlock role, UpscalePathResult? r, bool used, string fallbackRole)
    {
        if (r is null)
        {
            card.Description = "";
            role.Text = "";
            return;
        }
        if (r.TileMs is { } ms)
        {
            var page = Upscaler.PageMs(ms);
            card.Description = $"{r.Name} · about {(page >= 1000 ? $"{page / 1000:0.#} s" : $"{page:0} ms")} a page";
            role.Text = used ? "In use" : page > Upscaler.PageBudgetMs ? "Too slow" : fallbackRole;
        }
        else
        {
            card.Description = r.Problem ?? "";
            role.Text = "Not available";
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnWhileReadingToggled(object sender, RoutedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetWhileReadingAsync(WhileReadingSwitch.IsOn);
        }
    }

    private async void OnScaleChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetScaleIndexAsync(ScaleBox.SelectedIndex);
        }
    }

    private async void OnAheadChanged(NumberBox sender, NumberBoxValueChangedEventArgs args)
    {
        if (!_syncing)
        {
            await ViewModel.SetPagesAheadAsync(args.NewValue);
            _syncing = true;
            AheadBox.Value = ViewModel.PagesAhead;
            _syncing = false;
        }
    }

    private async void OnSkipChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetSkipIndexAsync(SkipBox.SelectedIndex);
        }
    }

    private async void OnFormatChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetFormatIndexAsync(FormatBox.SelectedIndex);
        }
    }

    private async void OnChargingToggled(object sender, RoutedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetOnlyWhileChargingAsync(ChargingSwitch.IsOn);
        }
    }

    private async void OnSaverToggled(object sender, RoutedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetPauseInBatterySaverAsync(SaverSwitch.IsOn);
        }
    }

    private async void OnCacheChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing)
        {
            await ViewModel.SetCacheIndexAsync(CacheBox.SelectedIndex);
            ClearButton.IsEnabled = !ViewModel.CacheEmpty;
        }
    }

    private async void OnClearClick(object sender, RoutedEventArgs e)
    {
        await ViewModel.ClearCacheAsync();
        ClearButton.IsEnabled = !ViewModel.CacheEmpty;
    }
}

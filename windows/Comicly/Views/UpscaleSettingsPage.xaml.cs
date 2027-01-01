using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class UpscaleSettingsPage : Page
{
    private bool _syncing;

    /// <summary>What each line of the graphics card box stands for; null is Automatic.</summary>
    private List<string?> _gpuNames = [];

    public UpscaleSettingsPage()
    {
        InitializeComponent();
    }

    public UpscaleSettingsViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Upscaling")];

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
        ModelBox.SelectedIndex = ViewModel.ModelIndex;
        AheadBox.Value = ViewModel.PagesAhead;
        SkipBox.SelectedIndex = ViewModel.SkipIndex;
        CacheBox.SelectedIndex = ViewModel.CacheIndex;
        ClearButton.IsEnabled = !ViewModel.CacheEmpty;
        FormatBox.SelectedIndex = ViewModel.FormatIndex;
        ChargingSwitch.IsOn = ViewModel.OnlyWhileCharging;
        SaverSwitch.IsOn = ViewModel.PauseInBatterySaver;
        SyncGpus();
        _syncing = false;
        // A PC without a battery is always charging: the switch would do nothing.
        ChargingCard.Visibility = HasBattery() ? Visibility.Visible : Visibility.Collapsed;

        var probe = Upscaler.Probe;
        ProbeRing.IsActive = Upscaler.IsProbing;
        ProbeRing.Visibility = Upscaler.IsProbing ? Visibility.Visible : Visibility.Collapsed;
        // Another card was picked: the old one's numbers go while the new one is measured.
        if (Upscaler.IsProbing)
        {
            probe = null;
        }
        DeviceCard.Header = Upscaler.IsProbing ? L.T("Checking…") : Upscaler.Available ? L.T("Ready") : L.T("Unavailable");
        DeviceCard.Description = Upscaler.IsProbing ? L.T("Measuring how fast this PC upscales.")
            : Upscaler.Available ? string.Join(" ", new[] { Comicly.Core.UpscaleModel.AnimeVideoV3, Comicly.Core.UpscaleModel.Anime4K }
                .Where(Upscaler.IsAvailable)
                .Select(m => L.F($"{Upscaler.ModelName(m)} runs on the {Upscaler.DeviceLabelFor(m)} ({Upscaler.DeviceNameFor(m)}).")))
            : Upscaler.UnavailableReason;
        Describe(GpuCard, GpuRole, probe?.Gpu, probe?.Device == UpscaleDevice.Gpu, L.T("Used first"));
        Describe(NpuCard, NpuRole, probe?.Npu, probe?.Device == UpscaleDevice.Npu, L.T("Fallback"));
        if (!Upscaler.IsProbing) // Rows don't jump while it measures.
        {
            CpuCard.Visibility = probe?.Cpu is null ? Visibility.Collapsed : Visibility.Visible;
        }
        Describe(CpuCard, CpuRole, probe?.Cpu, probe?.Device == UpscaleDevice.Cpu, L.T("Last resort"), cpu: true);
        Describe(Anime4KCard, Anime4KRole, probe?.Anime4K, Upscaler.IsAvailable(Comicly.Core.UpscaleModel.Anime4K), "", anime4k: true);

        // The model that runs, and what each one is; one this device can't run is disabled and says why.
        var run = Upscaler.Resolve(ViewModel.Model) ?? ViewModel.Model;
        ModelCard.Description = run == Comicly.Core.UpscaleModel.Anime4K
            ? L.T("Shader upscaler · GPU only · fastest, lighter cleanup")
            : L.T("Real-ESRGAN AnimeVideo v3 · GPU, NPU or CPU · cleaner lines");
        if (run != ViewModel.Model)
        {
            ModelCard.Description += L.F($" · used because {Upscaler.ModelName(ViewModel.Model)} can't run here");
        }
        foreach (var (item, model) in new[] { (ModelVideoItem, Comicly.Core.UpscaleModel.AnimeVideoV3), (ModelAnime4KItem, Comicly.Core.UpscaleModel.Anime4K) })
        {
            item.IsEnabled = Upscaler.IsAvailable(model);
            ToolTipService.SetToolTip(item, item.IsEnabled ? null : Upscaler.UnavailableReasonFor(model));
        }

        // The processor is slow: say so where upscaling is turned on, with this PC's time a page.
        var slow = Upscaler.SlowWarningFor(ViewModel.Model);
        WhileReadingCard.Description = slow.Length > 0 ? slow : L.T("Titles you set in the reader keep their own choice.");
        FormatCard.Description = (slow.Length > 0 ? slow + " " : "")
            + L.T("Chapters are upscaled at the scale above after they download. WebP keeps every pixel in about a third less space than PNG.");

        // Disabled looks disabled and says why on hover.
        var reason = Upscaler.Available ? null : Upscaler.UnavailableReason;
        foreach (var card in new Control[] { WhileReadingCard, ModelCard, ScaleCard, AheadCard, SkipCard, FormatCard, ChargingCard, SaverCard })
        {
            card.IsEnabled = Upscaler.Available;
        }
        ToolTipService.SetToolTip(ReadingGroup, reason);
        ToolTipService.SetToolTip(BakeGroup, reason);
    }

    private void SyncGpus()
    {
        var picked = App.Prefs.UpscaleGpu;
        var gpus = Upscaler.Gpus;
        // A picked card that isn't there now stays in the list, so the choice can be seen and changed.
        var missing = picked is not null && gpus.Count > 0 && !gpus.Contains(picked);
        GpuPickCard.Visibility = gpus.Count > 1 || missing ? Visibility.Visible : Visibility.Collapsed;
        GpuPickCard.Description = missing ? L.T("Your card isn't available right now, so Comicly uses Automatic until it's back.")
            : L.T("Automatic uses the fastest one.");
        List<string?> names = [null, .. gpus];
        List<string> lines = [L.F($"Automatic ({gpus.FirstOrDefault()})"), .. gpus];
        if (missing)
        {
            names.Add(picked);
            lines.Add(L.F($"{picked} (not available)"));
        }
        // Filled again only when the cards changed: an open list would close.
        if (!lines.SequenceEqual(GpuBox.Items.Cast<string>()))
        {
            GpuBox.Items.Clear();
            lines.ForEach(GpuBox.Items.Add);
        }
        _gpuNames = names;
        GpuBox.SelectedIndex = names.IndexOf(picked);
    }

    private async void OnGpuPicked(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing && GpuBox.SelectedIndex >= 0 && _gpuNames[GpuBox.SelectedIndex] is var name && name != App.Prefs.UpscaleGpu)
        {
            await Upscaler.PickGpuAsync(name);
        }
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

    private static void Describe(CommunityToolkit.WinUI.Controls.SettingsCard card, TextBlock role, UpscalePathResult? r, bool used, string fallbackRole, bool anime4k = false, bool cpu = false)
    {
        if (r is null)
        {
            card.Description = Upscaler.IsProbing ? L.T("Checking…") : "";
            role.Text = "";
            return;
        }
        if (r.TileMs is { } ms)
        {
            var page = anime4k ? Upscaler.Anime4KPageMs(ms) : Upscaler.PageMs(ms);
            card.Description = L.F($"{r.Name} · about {Upscaler.FormatMs(page)} a page");
            role.Text = anime4k ? used ? L.T("Ready") : L.T("Too slow")
                : used ? L.T("In use") : !cpu && page > Upscaler.PageBudgetMs ? L.T("Too slow") : fallbackRole;
        }
        else
        {
            card.Description = L.Core(r.Problem ?? "");
            role.Text = L.T("Not available");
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

    private async void OnModelChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncing && ModelBox.SelectedIndex >= 0)
        {
            await ViewModel.SetModelIndexAsync(ModelBox.SelectedIndex);
            Sync();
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

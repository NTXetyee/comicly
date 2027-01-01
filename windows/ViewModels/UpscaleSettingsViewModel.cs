using Comicly.Core;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

/// <summary>
/// T5 Settings › Upscaling: the reading defaults and the cache. The device card comes from the
/// app's upscaler (it runs the probe); the core keeps these settings.
/// </summary>
public sealed partial class UpscaleSettingsViewModel(CoreHost core) : CoreViewModel(core)
{
    /// <summary>"Skip images taller than" choices, in px; 0 = no limit.</summary>
    public static readonly uint[] SkipChoices = [2000, 4000, 8000, 0];

    /// <summary>"Upscale cache limit" choices, in MB.</summary>
    public static readonly uint[] CacheChoices = [250, 500, 1000, 2000];

    private UpscaleSettings _settings = new(false, UpscaleModel.AnimeVideoV3, 2, 3, 4000, 500, false, true, BakeFormat.WebpLossless, true);

    [ObservableProperty]
    public partial string CacheUsedText { get; private set; } = "";

    [ObservableProperty]
    public partial bool CacheEmpty { get; private set; } = true;

    public bool WhileReading => _settings.WhileReading;
    public int ScaleIndex => (int)_settings.Scale - 2;
    public UpscaleModel Model => _settings.Model;
    public int ModelIndex => _settings.Model == UpscaleModel.Anime4K ? 1 : 0;
    public double PagesAhead => _settings.PagesAhead;
    public int SkipIndex => Array.IndexOf(SkipChoices, _settings.SkipTallerThan) is var i && i >= 0 ? i : 1;
    public int CacheIndex => Array.IndexOf(CacheChoices, _settings.CacheLimitMb) is var i && i >= 0 ? i : 1;

    // Download upscaled (M4): saved format and the power rules the core applies.
    public int FormatIndex => _settings.BakeFormat == BakeFormat.Png ? 1 : 0;
    public bool OnlyWhileCharging => _settings.OnlyWhileCharging;
    public bool PauseInBatterySaver => _settings.PauseInBatterySaver;

    public Task SetFormatIndexAsync(int index) =>
        index < 0 ? Task.CompletedTask : SaveAsync(_settings with { BakeFormat = index == 1 ? BakeFormat.Png : BakeFormat.WebpLossless });

    public Task SetOnlyWhileChargingAsync(bool on) => SaveAsync(_settings with { OnlyWhileCharging = on });

    public Task SetPauseInBatterySaverAsync(bool on) => SaveAsync(_settings with { PauseInBatterySaver = on });

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            _settings = await Core.GetUpscaleSettingsAsync();
            await RefreshCacheAsync();
        }, busy: false);
        OnPropertyChanged(string.Empty);
    }

    public Task SetWhileReadingAsync(bool on) => SaveAsync(_settings with { WhileReading = on });

    public Task SetModelIndexAsync(int index) =>
        SaveAsync(_settings with { Model = index == 1 ? UpscaleModel.Anime4K : UpscaleModel.AnimeVideoV3 });

    public Task SetScaleIndexAsync(int index) => SaveAsync(_settings with { Scale = (uint)Math.Clamp(index + 2, 2, 4) });

    public Task SetPagesAheadAsync(double pages) =>
        double.IsNaN(pages) ? Task.CompletedTask : SaveAsync(_settings with { PagesAhead = (uint)Math.Clamp(Math.Round(pages), 0, 10) });

    public Task SetSkipIndexAsync(int index) =>
        index < 0 ? Task.CompletedTask : SaveAsync(_settings with { SkipTallerThan = SkipChoices[index] });

    public async Task SetCacheIndexAsync(int index)
    {
        if (index >= 0)
        {
            await SaveAsync(_settings with { CacheLimitMb = CacheChoices[index] });
            await RefreshCacheAsync();
        }
    }

    public async Task ClearCacheAsync()
    {
        await Attempt(() => Core.ClearUpscaleCacheAsync(), busy: false);
        await RefreshCacheAsync();
    }

    private async Task SaveAsync(UpscaleSettings next)
    {
        if (next == _settings)
        {
            return;
        }
        _settings = next;
        if (await Attempt(() => Core.SetUpscaleSettingsAsync(next), busy: false) is not null)
        {
            _settings = await Core.GetUpscaleSettingsAsync();
            OnPropertyChanged(string.Empty);
        }
    }

    private async Task RefreshCacheAsync()
    {
        var bytes = await Core.UpscaleCacheSizeAsync();
        CacheEmpty = bytes == 0;
        CacheUsedText = bytes == 0 ? L.T("Empty") : L.F($"{DownloadsViewModel.FormatBytes(bytes)} used");
    }
}

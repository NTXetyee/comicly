using Comicly.Core;
using Microsoft.Windows.System.Power;

namespace Comicly.Services;

/// <summary>
/// "Download upscaled" (design 5.2): the core's bake thread calls this for each page of a downloaded
/// chapter. Same pipeline as live reading (<see cref="Upscaler"/>), one page at a time; it also tells
/// the core about power so "Only while charging" and "Pause in energy saver" hold.
/// </summary>
public sealed class BakeUpscaler : Comicly.Core.PageUpscaler
{
    public static void Register(ViewModels.Services.CoreHost core)
    {
        core.SetPageUpscaler(new BakeUpscaler());
        void Report(object? sender, object? args)
        {
            try
            {
                var onBattery = PowerManager.BatteryStatus != BatteryStatus.NotPresent
                    && PowerManager.PowerSupplyStatus != PowerSupplyStatus.Adequate;
                core.SetPowerState(onBattery, PowerManager.EnergySaverStatus == EnergySaverStatus.On);
            }
            catch (Exception e)
            {
                CrashLog.Note("Power state unavailable: " + e.Message);
            }
        }
        Report(null, null);
        try
        {
            PowerManager.PowerSupplyStatusChanged += Report;
            PowerManager.BatteryStatusChanged += Report;
            PowerManager.EnergySaverStatusChanged += Report;
        }
        catch (Exception e)
        {
            CrashLog.Note("Power notifications unavailable: " + e.Message);
        }
    }

    public BakeOutcome Upscale(byte[] image, UpscaleModel model, uint scale, uint skipTallerThan)
    {
        // The capability probe may still be running right after start.
        for (var i = 0; Upscaler.IsProbing && i < 240; i++)
        {
            Thread.Sleep(500);
        }
        try
        {
            if (Upscaler.Resolve(model) is not { } run)
            {
                return new BakeOutcome.Unavailable();
            }
            var (outcome, file) = Upscaler.UpscalePageAsync(image, run, (int)scale, (int)skipTallerThan, CancellationToken.None)
                .GetAwaiter().GetResult();
            if (outcome == Upscaler.Outcome.Done && file is not null)
            {
                var png = File.ReadAllBytes(file);
                File.Delete(file);
                return new BakeOutcome.Done(png);
            }
            return outcome switch
            {
                Upscaler.Outcome.Skipped => new BakeOutcome.Skipped(),
                Upscaler.Outcome.Unavailable => new BakeOutcome.Unavailable(),
                _ => new BakeOutcome.Failed("upscale failed"),
            };
        }
        catch (Exception e)
        {
            return new BakeOutcome.Failed(e.Message);
        }
    }
}

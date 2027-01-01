using System.Globalization;

namespace Comicly.Services;

/// <summary>
/// Where animevideov3 runs on this device (design 5, owner 2026-12-18): the GPU first, then the NPU,
/// then the processor when neither is fast enough. A slow device says so.
/// </summary>
public enum UpscaleDevice
{
    Npu,
    Gpu,
    /// <summary>No GPU or NPU within the page budget and the processor is faster, or none works (or the developer switch forces it).</summary>
    Cpu,
}

/// <summary>
/// Which device animevideov3 runs on, from the probe's estimates for a whole reference page, and the
/// "slow" warning (QUESTIONS decisions 28 and 29). Pure, so it is tested with made-up times.
/// </summary>
public static class UpscaleChoice
{
    /// <summary>
    /// "Slower than 4× real-time budget" (design 5): the target is a 1200×1700 page at 2× in about
    /// 150 ms, so 600 ms a page is the limit.
    /// </summary>
    public const double PageBudgetMs = 600;

    public static bool Within(double? pageMs) => pageMs is { } ms && ms <= PageBudgetMs;

    /// <summary>
    /// The processor is only tried when neither the GPU nor the NPU is within the budget (or it's forced), and
    /// not when the user picked a GPU that works.
    /// </summary>
    public static bool NeedsCpuProbe(bool cpuForced, double? gpuPageMs, double? npuPageMs, bool gpuPicked = false) =>
        cpuForced || !(Within(gpuPageMs) || Within(npuPageMs) || (gpuPicked && gpuPageMs is not null));

    /// <summary>
    /// GPU, then NPU, when within the budget. When neither is, the fastest device that works, slow or
    /// not (decision 29); a tie keeps the order GPU, NPU, CPU. Null when nothing works. Times are page
    /// estimates; null means that device can't run. A GPU the user picked runs, slow or not.
    /// </summary>
    public static UpscaleDevice? Choose(bool cpuForced, double? gpuPageMs, double? npuPageMs, double? cpuPageMs, bool gpuPicked = false)
    {
        if (cpuForced && cpuPageMs is not null)
        {
            return UpscaleDevice.Cpu;
        }
        if (Within(gpuPageMs) || (gpuPicked && gpuPageMs is not null))
        {
            return UpscaleDevice.Gpu;
        }
        if (Within(npuPageMs))
        {
            return UpscaleDevice.Npu;
        }
        UpscaleDevice? best = null;
        var bestMs = double.MaxValue;
        foreach (var (device, ms) in new[] { (UpscaleDevice.Gpu, gpuPageMs), (UpscaleDevice.Npu, npuPageMs), (UpscaleDevice.Cpu, cpuPageMs) })
        {
            if (ms is { } m && m < bestMs)
            {
                best = device;
                bestMs = m;
            }
        }
        return best;
    }

    /// <summary>
    /// A PC's GPUs, fastest first: by Windows' own ranking, then graphics cards before built-in graphics. The
    /// runtime lists them in the order Windows started them, which can change with every restart. The one
    /// <paramref name="picked"/> in Settings comes before all; a name that isn't there changes nothing.
    /// </summary>
    /// <param name="info">What the runtime knows about a GPU, by name; null when it doesn't say.</param>
    public static IEnumerable<T> FastestFirst<T>(IEnumerable<T> gpus, Func<T, string, string?> info, string picked = "") => gpus
        .OrderBy(g => picked.Length > 0 && info(g, "Description")?.Trim() == picked ? 0 : 1)
        .ThenBy(g => int.TryParse(info(g, "DxgiHighPerformanceIndex"), NumberStyles.None, CultureInfo.InvariantCulture, out var rank) ? rank : int.MaxValue)
        .ThenBy(g => info(g, "Discrete") == "1" ? 0 : 1);

    /// <summary>
    /// The plain-text warning where upscaling is turned on: empty within the budget. The CPU says why
    /// when no GPU or NPU works at all; a slow GPU or NPU (or the CPU beating them) only says how slow.
    /// </summary>
    public static string SlowWarning(UpscaleDevice? device, double? pageMs, bool gpuOrNpuWorks) =>
        device is null || pageMs is not { } ms || ms <= PageBudgetMs ? ""
        : device == UpscaleDevice.Cpu && !gpuOrNpuWorks
            ? L.F($"Slow on this PC: about {FormatMs(ms)} a page. There's no GPU or NPU that can upscale, so the CPU does it.")
            : L.F($"Slow on this PC: about {FormatMs(ms)} a page.");

    public static string FormatMs(double ms) => ms >= 1000 ? L.F($"{ms / 1000:0.#} s") : $"{ms:0} ms";
}

using System.Diagnostics;
using System.Runtime.InteropServices.WindowsRuntime;
using System.Text.Json;
using System.Text.Json.Serialization;
using Microsoft.ML.OnnxRuntime;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace Comicly.Services;

/// <summary>One path the probe tried: the device it found, its time per tile, or why it can't run.</summary>
public sealed record UpscalePathResult(string? Name, double? TileMs, string? Problem);

/// <summary>
/// The cached capability probe (design 5): shown in T5 and O6. <see cref="Device"/> is where
/// animevideov3 runs; <see cref="Anime4K"/> is the GPU path for the shader model.
/// </summary>
public sealed record UpscaleProbeResult(
    string Key,
    bool CpuAllowed,
    UpscaleDevice? Device,
    UpscalePathResult Npu,
    UpscalePathResult Gpu,
    UpscalePathResult? Cpu,
    UpscalePathResult? Anime4K = null,
    double OverheadMs = 0);

[JsonSerializable(typeof(UpscaleProbeResult))]
[JsonSerializable(typeof(UpscalePathResult))]
[JsonSourceGenerationOptions(UseStringEnumConverter = true)]
internal sealed partial class UpscaleJson : JsonSerializerContext
{
}

/// <summary>
/// The native upscaler for Windows (design chapter 5). animevideov3 (Real-ESRGAN AnimeVideo v3) is
/// ONNX through Windows ML, on the GPU first (DirectML), then the NPU, then the processor; pages are cut into 256 px tiles
/// with 16 px of overlap, run through the model (always 4×) and scaled down to 2× or 3×. Anime4K is
/// HLSL on the GPU (<see cref="Services.Anime4K"/>). The core decides what to upscale next and keeps
/// the results; this turns page bytes into an upscaled PNG.
/// </summary>
public static class Upscaler
{
    private const int Tile = 256;
    private const int Overlap = 16;
    private const int Step = Tile - 2 * Overlap;
    private const int ModelScale = 4;

    /// <summary>Largest side of an upscaled page: what one texture holds.</summary>
    private const int MaxSide = 16384;

    /// <summary>600 ms for a 1200×1700 page at 2× (design 5); see <see cref="UpscaleChoice"/>.</summary>
    public const double PageBudgetMs = UpscaleChoice.PageBudgetMs;

    /// <summary>Live upscaling stops after this many failed tiles (design 5, power and failures).</summary>
    public const int MaxFailedTiles = 10;

    private static readonly int TilesPerReferencePage = TileCount(1200) * TileCount(1700);

    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static InferenceSession? _session;
    private static (UpscaleDevice Device, string Gpu)? _sessionOn;
    private static int _failedTiles;
    private static Anime4K? _anime4k;
    private static string _anime4kGpu = "";
    private static bool _probeAgain;

    /// <summary>Anime4K's reference page: 512 px tiles of a 1200×1700 page.</summary>
    private static readonly int Anime4KTilesPerPage = (int)(Math.Ceiling(1200.0 / Anime4K.Tile) * Math.Ceiling(1700.0 / Anime4K.Tile));

    public static string ModelPath => Path.Combine(AppContext.BaseDirectory, "Assets", "Models", "animevideov3.onnx");

    private static string ProbePath => Path.Combine(App.DataDirectory, "upscale-probe.json");

    /// <summary>The probe's result, once it has run (or been read from its cache).</summary>
    public static UpscaleProbeResult? Probe { get; private set; }

    public static bool IsProbing { get; private set; }

    /// <summary>The PC's GPUs by name, fastest first; empty until the probe's first look.</summary>
    public static IReadOnlyList<string> Gpus { get; private set; } = [];

    /// <summary>
    /// The GPU picked in Settings › Upscaling, for both models; empty for the fastest. One that isn't there now
    /// (a laptop that switched its card off) counts as the fastest until it is back. COMICLY_UPSCALE_GPU sets it for a test.
    /// </summary>
    public static string PickedGpu => App.Prefs.UpscaleGpu ?? Environment.GetEnvironmentVariable("COMICLY_UPSCALE_GPU") ?? "";

    /// <summary>Uses <paramref name="name"/> (null: the fastest GPU) from the next page on, and measures it.</summary>
    public static Task PickGpuAsync(string? name)
    {
        App.Prefs.UpscaleGpu = name;
        App.Prefs.Save();
        _failedTiles = 0; // Another card, another try.
        return EnsureProbedAsync(App.Prefs.UpscaleOnCpu);
    }

    /// <summary>True after <see cref="MaxFailedTiles"/> failed tiles; live upscaling stops until restart.</summary>
    public static bool Stopped => _failedTiles >= MaxFailedTiles;

    internal static int FailedTiles => _failedTiles;

    /// <summary>Raised on the calling (UI) thread when the probe starts or finishes, or upscaling stops.</summary>
    public static event Action? Changed;

    /// <summary>Some model can run here (menus offer "Download upscaled", R3 its switch).</summary>
    public static bool Available => (Probe?.Device is not null || Anime4KReady) && !Stopped;

    private static bool Anime4KReady => Probe?.Anime4K?.TileMs is { } ms
        && (Anime4KPageMs(ms) <= PageBudgetMs || Probe.CpuAllowed);

    public static bool IsAvailable(Comicly.Core.UpscaleModel model) => !Stopped
        && (model == Comicly.Core.UpscaleModel.Anime4K ? Anime4KReady : Probe?.Device is not null);

    /// <summary>The model that runs for a choice: the chosen one, else the other if only it can run here.</summary>
    public static Comicly.Core.UpscaleModel? Resolve(Comicly.Core.UpscaleModel model) =>
        IsAvailable(model) ? model
        : IsAvailable(Other(model)) ? Other(model)
        : null;

    public static Comicly.Core.UpscaleModel Other(Comicly.Core.UpscaleModel model) =>
        model == Comicly.Core.UpscaleModel.Anime4K ? Comicly.Core.UpscaleModel.AnimeVideoV3 : Comicly.Core.UpscaleModel.Anime4K;

    public static string ModelName(Comicly.Core.UpscaleModel model) =>
        model == Comicly.Core.UpscaleModel.Anime4K ? "Anime4K" : "animevideov3";

    /// <summary>Where a model runs: "NPU", "GPU", "CPU".</summary>
    public static string DeviceLabelFor(Comicly.Core.UpscaleModel model) =>
        model == Comicly.Core.UpscaleModel.Anime4K
            ? Probe?.Anime4K?.Name?.StartsWith("WARP", StringComparison.Ordinal) == true ? "CPU" : "GPU"
            : DeviceLabel;

    public static string DeviceNameFor(Comicly.Core.UpscaleModel model) =>
        model == Comicly.Core.UpscaleModel.Anime4K ? Probe?.Anime4K?.Name ?? "" : DeviceName;

    /// <summary>Why a model can't run, in the user's words; empty when it can.</summary>
    public static string UnavailableReasonFor(Comicly.Core.UpscaleModel model) =>
        model != Comicly.Core.UpscaleModel.Anime4K || IsAvailable(model) || Stopped || Probe is null ? UnavailableReason
        : Probe.Anime4K?.TileMs is not null ? L.T("This device's GPU is too slow for Anime4K.")
        : L.T("Anime4K needs a GPU, and this device has none it can use.");

    public static double Anime4KPageMs(double tileMs) => tileMs * Anime4KTilesPerPage;

    /// <summary>"NPU", "GPU", "CPU" — the chip and R3 say where upscaling runs.</summary>
    public static string DeviceLabel => Probe?.Device switch
    {
        UpscaleDevice.Npu => "NPU",
        UpscaleDevice.Gpu => "GPU",
        UpscaleDevice.Cpu => "CPU",
        _ => "",
    };

    /// <summary>Why upscaling can't run, in the user's words; empty when it can.</summary>
    /// <summary>The device the probe chose, by its driver name.</summary>
    public static string DeviceName => Probe?.Device switch
    {
        UpscaleDevice.Npu => Probe.Npu.Name ?? "",
        UpscaleDevice.Gpu => Probe.Gpu.Name ?? "",
        UpscaleDevice.Cpu => Probe.Cpu?.Name ?? "",
        _ => "",
    };

    public static string UnavailableReason =>
        Stopped ? L.T("Upscaling stopped after repeated errors. It starts again when Comicly restarts.")
        : IsProbing && Probe is null ? L.T("Checking this device…")
        : Probe is null ? L.T("Not checked yet.")
        : Probe.Device is null && !Anime4KReady ? L.T("Upscaling can't run on this device.")
        : Probe.Device is null ? L.T("animevideov3 can't run on this device. Anime4K runs here.")
        : "";

    /// <summary>animevideov3 runs on the processor here: far slower than a GPU or NPU.</summary>
    public static bool OnCpu => Probe?.Device == UpscaleDevice.Cpu && !Stopped;

    /// <summary>The chosen device's estimate for a whole reference page (null when none runs).</summary>
    public static double? ChosenPageMs => Probe?.Device switch
    {
        UpscaleDevice.Gpu => Probe.Gpu.TileMs is { } ms ? PageMs(ms) : null,
        UpscaleDevice.Npu => Probe.Npu.TileMs is { } ms ? PageMs(ms) : null,
        UpscaleDevice.Cpu => Probe.Cpu?.TileMs is { } ms ? PageMs(ms) : null,
        _ => null,
    };

    /// <summary>
    /// The "slow" warning (decisions 28 and 29) where upscaling is turned on (T5, O6, R3, Download
    /// upscaled): this PC's estimated time a page, when animevideov3 runs over the budget.
    /// </summary>
    public static string SlowWarningFor(Comicly.Core.UpscaleModel model) =>
        Stopped || Resolve(model) != Comicly.Core.UpscaleModel.AnimeVideoV3 ? ""
        : UpscaleChoice.SlowWarning(Probe?.Device, ChosenPageMs, Probe?.Gpu.TileMs is not null || Probe?.Npu.TileMs is not null);

    public static string FormatMs(double ms) => UpscaleChoice.FormatMs(ms);

    public static int TileCount(int side) => side <= Tile ? 1 : (int)Math.Ceiling((side - 2.0 * Overlap) / Step);

    /// <summary>
    /// Estimated time for the whole reference page at the probed speed: every tile through the model,
    /// plus decoding, copying tiles and the PNG, measured on this PC by the probe.
    /// </summary>
    public static double PageMs(double tileMs) => PageMs(tileMs, Probe?.OverheadMs ?? 0);

    private static double PageMs(double tileMs, double overheadMs) => tileMs * TilesPerReferencePage + overheadMs;

    // Capability probe -------------------------------------------------------------------------

    /// <summary>
    /// Reads the cached probe, or runs it (first launch, after an update, with another GPU, or when the
    /// developer switch changed). Each path runs in a child process: a driver that fails hard ends that
    /// process, not Comicly.
    /// </summary>
    public static async Task EnsureProbedAsync(bool cpuAllowed, bool force = false)
    {
        var key = await Task.Run(CacheKey);
        if (IsProbing)
        {
            _probeAgain = true; // Something changed meanwhile: look again when this one is done.
            return;
        }
        if (!force && Probe is null && ReadCache() is { } cached && cached.Key == key && cached.CpuAllowed == cpuAllowed)
        {
            Probe = cached;
            Changed?.Invoke();
            return;
        }
        if (!force && Probe is { } p && p.Key == key && p.CpuAllowed == cpuAllowed)
        {
            return;
        }
        IsProbing = true;
        Changed?.Invoke();
        try
        {
            // GPU first, then NPU (decision 28), on whole-page estimates. The processor only when
            // neither is within the budget; then the fastest that works (decision 29). The developer
            // switch (cpuAllowed) forces the processor for testing.
            var gpu = await ProbeInChildAsync("gpu");
            var npu = await ProbeInChildAsync("npu");
            var overhead = await MeasureOverheadMsAsync();
            double? Page(UpscalePathResult? r) => r?.TileMs is { } ms ? PageMs(ms, overhead) : null;
            var picked = Gpus.Contains(PickedGpu);
            var cpu = UpscaleChoice.NeedsCpuProbe(cpuAllowed, Page(gpu), Page(npu), picked) ? await ProbeInChildAsync("cpu") : null;
            var anime4k = await ProbeInChildAsync(cpuAllowed ? "anime4k-dev" : "anime4k");
            var device = UpscaleChoice.Choose(cpuAllowed, Page(gpu), Page(npu), Page(cpu), picked);
            Probe = new UpscaleProbeResult(key, cpuAllowed, device, npu, gpu, cpu, anime4k, overhead);
            WriteCache(Probe);
        }
        finally
        {
            IsProbing = false;
            Changed?.Invoke();
        }
        if (_probeAgain)
        {
            _probeAgain = false;
            await EnsureProbedAsync(App.Prefs.UpscaleOnCpu);
        }
    }


    private static async Task<UpscalePathResult> ProbeInChildAsync(string kind)
    {
        var output = Path.Combine(Path.GetTempPath(), $"comicly-probe-{kind}-{Environment.ProcessId}.json");
        try
        {
            File.Delete(output);
            var start = new ProcessStartInfo(Environment.ProcessPath!)
            {
                UseShellExecute = false,
                CreateNoWindow = true,
            };
            foreach (var a in new[] { "--probe-upscaler", kind, ModelPath, output, PickedGpu })
            {
                start.ArgumentList.Add(a);
            }
            using var process = Process.Start(start)!;
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(90));
            try
            {
                await process.WaitForExitAsync(timeout.Token);
            }
            catch (OperationCanceledException)
            {
                process.Kill();
                return new UpscalePathResult(null, null, "Took too long to start");
            }
            if (File.Exists(output) && JsonSerializer.Deserialize(await File.ReadAllTextAsync(output), UpscaleJson.Default.UpscalePathResult) is { } r)
            {
                return r;
            }
            return new UpscalePathResult(null, null, "The driver stopped while testing");
        }
        catch (Exception e)
        {
            CrashLog.Note($"Upscale probe ({kind}) failed: {e.Message}");
            return new UpscalePathResult(null, null, "Couldn't be tested");
        }
        finally
        {
            try
            {
                File.Delete(output);
            }
            catch (IOException)
            {
            }
        }
    }

    /// <summary>
    /// The child side of the probe (<c>Comicly.exe --probe-upscaler npu|gpu|cpu|anime4k model out gpu-name</c>):
    /// opens the model on that device, times a 256×256 tile (Anime4K: a 512 px tile) and writes the
    /// result to <c>out</c>.
    /// </summary>
    public static int RunProbeChild(string kind, string model, string output, string gpu)
    {
        UpscalePathResult result;
        if (kind.StartsWith("anime4k", StringComparison.Ordinal))
        {
            try
            {
                using var engine = Anime4K.Open(allowSoftware: kind == "anime4k-dev", gpu, out var problem);
                result = engine is null
                    ? new UpscalePathResult(null, null, problem)
                    : new UpscalePathResult(engine.DeviceName, engine.TimeTileMs(), null);
            }
            catch (Exception e)
            {
                result = new UpscalePathResult(null, null, "Couldn't run the shaders: " + FirstLine(e.Message));
            }
            File.WriteAllText(output, JsonSerializer.Serialize(result, UpscaleJson.Default.UpscalePathResult));
            return 0;
        }
        try
        {
            var device = kind switch
            {
                "npu" => UpscaleDevice.Npu,
                "gpu" => UpscaleDevice.Gpu,
                _ => UpscaleDevice.Cpu,
            };
            RegisterCertifiedProviders();
            if (FindDevices(device, gpu) is not { Count: > 0 } devices)
            {
                result = new UpscalePathResult(null, null, device == UpscaleDevice.Npu ? "No NPU found" : "No GPU found");
            }
            else
            {
                // Write a marker first: if the driver ends the process, the parent sees no result.
                using var session = CreateSession(device, devices);
                var input = new float[3 * Tile * Tile];
                for (var i = 0; i < input.Length; i++)
                {
                    input[i] = (i * 31 % 251) / 251f;
                }
                var outBuffer = new float[3 * Tile * ModelScale * Tile * ModelScale];
                RunTile(session, input, outBuffer); // warm-up
                var sw = Stopwatch.StartNew();
                const int runs = 3;
                for (var i = 0; i < runs; i++)
                {
                    RunTile(session, input, outBuffer);
                }
                result = new UpscalePathResult(NameOf(devices[0]), Math.Round(sw.Elapsed.TotalMilliseconds / runs, 1), null);
            }
        }
        catch (Exception e)
        {
            result = new UpscalePathResult(null, null, "Couldn't run the model: " + FirstLine(e.Message));
        }
        File.WriteAllText(output, JsonSerializer.Serialize(result, UpscaleJson.Default.UpscalePathResult));
        return 0;
    }

    private static string FirstLine(string s)
    {
        var line = s.Split('\n')[0].Trim();
        var i = line.LastIndexOf(") ", StringComparison.Ordinal);
        return i > 0 && i < line.Length - 2 ? line[(i + 2)..] : line;
    }

    private static void RegisterCertifiedProviders()
    {
        try
        {
            // NPU providers (QNN, OpenVINO, Vitis AI) come through Windows ML's catalog.
            Microsoft.Windows.AI.MachineLearning.ExecutionProviderCatalog.GetDefault()
                .EnsureAndRegisterCertifiedAsync().AsTask().Wait(TimeSpan.FromSeconds(60));
        }
        catch (Exception e)
        {
            Debug.WriteLine("Windows ML catalog: " + e.Message);
        }
    }

    private static List<OrtEpDevice> FindDevices(UpscaleDevice device, string gpu)
    {
        var all = OrtEnv.Instance().GetEpDevices();
        return device switch
        {
            UpscaleDevice.Npu => all.Where(d => d.HardwareDevice.Type == OrtHardwareDeviceType.NPU).Take(1).ToList(),
            // DirectML on the picked or the fastest GPU, the one Anime4K uses too.
            UpscaleDevice.Gpu => UpscaleChoice.FastestFirst(
                    all.Where(d => d.HardwareDevice.Type == OrtHardwareDeviceType.GPU && d.EpName.Contains("Dml", StringComparison.Ordinal)),
                    (d, key) => d.HardwareDevice.Metadata.Entries.GetValueOrDefault(key), gpu)
                .Take(1).ToList(),
            _ => all.Where(d => d.EpName == "CPUExecutionProvider").Take(1).ToList(),
        };
    }

    private static string NameOf(OrtEpDevice d) =>
        d.HardwareDevice.Metadata.Entries.TryGetValue("Description", out var name) && !string.IsNullOrWhiteSpace(name)
            ? name.Trim()
            : d.HardwareDevice.Vendor;

    private static InferenceSession CreateSession(UpscaleDevice device, List<OrtEpDevice> devices)
    {
        using var options = new SessionOptions
        {
            // DirectML needs these; the others don't mind.
            EnableMemoryPattern = false,
            ExecutionMode = ExecutionMode.ORT_SEQUENTIAL,
            GraphOptimizationLevel = GraphOptimizationLevel.ORT_ENABLE_ALL,
        };
        // NPUs want fixed shapes: every tile is 256×256.
        options.AddFreeDimensionOverrideByName("h", Tile);
        options.AddFreeDimensionOverrideByName("w", Tile);
        if (device == UpscaleDevice.Cpu)
        {
            options.IntraOpNumThreads = Math.Max(1, Environment.ProcessorCount / 2);
        }
        if (device != UpscaleDevice.Gpu || !ComputeQueue.TryAppend(options, NameOf(devices[0])))
        {
            options.AppendExecutionProvider(OrtEnv.Instance(), devices, new Dictionary<string, string>());
        }
        return new InferenceSession(ModelPath, options);
    }

    private static void RunTile(InferenceSession session, float[] input, float[] output)
    {
        using var inValue = OrtValue.CreateTensorValueFromMemory(input, [1, 3, Tile, Tile]);
        using var outValue = OrtValue.CreateTensorValueFromMemory(output, [1, 3, Tile * ModelScale, Tile * ModelScale]);
        using var run = new RunOptions();
        session.Run(run, ["input"], [inValue], ["output"], [outValue]);
    }

    private static UpscaleProbeResult? ReadCache()
    {
        try
        {
            return File.Exists(ProbePath) ? JsonSerializer.Deserialize(File.ReadAllText(ProbePath), UpscaleJson.Default.UpscaleProbeResult) : null;
        }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private static void WriteCache(UpscaleProbeResult result)
    {
        try
        {
            Directory.CreateDirectory(App.DataDirectory);
            File.WriteAllText(ProbePath, JsonSerializer.Serialize(result, UpscaleJson.Default.UpscaleProbeResult));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            CrashLog.Note("Couldn't save the upscale probe: " + e.Message);
        }
    }

    /// <summary>
    /// What a cached probe is good for: this build on the GPU it uses. A laptop can switch its graphics card off, a
    /// card can be added or replaced, and another can be picked; the PC is measured again then.
    /// </summary>
    private static string CacheKey()
    {
        Gpus = Services.Anime4K.Gpus();
        var picked = PickedGpu;
        // Picked by name counts as different from the fastest: only a picked one runs when it's slow.
        var gpu = Gpus.Contains(picked) ? "picked " + picked : Gpus.FirstOrDefault() ?? "";
        return typeof(Upscaler).Assembly.GetName().Version?.ToString() + "|" + File.GetLastWriteTimeUtc(Environment.ProcessPath!).Ticks + "|" + gpu;
    }

    // Developer benchmark ----------------------------------------------------------------------

    /// <summary>
    /// <c>Comicly.exe --bench-upscaler &lt;out folder&gt; &lt;page files…&gt;</c>: probes this device, then runs
    /// every page through each available model at 2×, 3× and 4× (one warm-up, then three timed runs of
    /// the same work the reader's worker does: decode, upscale, PNG). Writes <c>bench.txt</c> and the last output
    /// of each run to the folder, for checking speed against <see cref="PageBudgetMs"/> and seams by eye.
    /// Each line also splits a page's time into stages: decode, tiles in (copying tiles to the model;
    /// for Anime4K, uploading), model, tiles out (copying back and scaling; for Anime4K, the readback,
    /// which waits for the GPU), Anime4K (its whole run) and PNG. COMICLY_BENCH_CPU=1 allows the CPU
    /// and software Anime4K like the developer switch; COMICLY_BENCH_MODEL=Anime4K (or animevideov3)
    /// runs one model only.
    /// </summary>
    public static async Task<int> RunBenchmarkAsync(string outDir, string[] images)
    {
        Directory.CreateDirectory(outDir);
        var benchFile = Path.Combine(outDir, "bench.txt");
        File.WriteAllText(benchFile, "");
        void Line(string s)
        {
            // Written at once, so a run that is stopped keeps the numbers so far.
            Console.WriteLine(s);
            File.AppendAllText(benchFile, s + Environment.NewLine);
        }
        // COMICLY_BENCH_CPU=1: like the developer switch, for timing the CPU-side work on a PC without a GPU.
        await EnsureProbedAsync(cpuAllowed: Environment.GetEnvironmentVariable("COMICLY_BENCH_CPU") == "1", force: true);
        Line($"Probe: device {Probe?.Device?.ToString() ?? "none"} ({DeviceName}); page overhead {Probe?.OverheadMs} ms; " +
            $"animevideov3 tile {Probe?.Gpu?.TileMs} ms (page est. {(Probe?.Gpu?.TileMs is { } g ? PageMs(g) : 0):0} ms); " +
            $"Anime4K tile {Probe?.Anime4K?.TileMs} ms (page est. {(Probe?.Anime4K?.TileMs is { } a ? Anime4KPageMs(a) : 0):0} ms)");
        foreach (var image in images)
        {
            var bytes = await File.ReadAllBytesAsync(image);
            foreach (var model in new[] { Comicly.Core.UpscaleModel.AnimeVideoV3, Comicly.Core.UpscaleModel.Anime4K })
            {
                if (Environment.GetEnvironmentVariable("COMICLY_BENCH_MODEL") is { } only && only != ModelName(model))
                {
                    continue;
                }
                if (!IsAvailable(model))
                {
                    Line($"{Path.GetFileName(image)} {ModelName(model)}: not available here");
                    continue;
                }
                foreach (var scale in new[] { 2, 3, 4 })
                {
                    var job = JobFor(bytes, model, scale, 0);
                    var (outcome, png) = await UpscaleHereAsync(job, CancellationToken.None);
                    if (outcome != Outcome.Done)
                    {
                        Line($"{Path.GetFileName(image)} {ModelName(model)} {scale}x: {outcome}");
                        continue;
                    }
                    var times = new List<double>();
                    StageTimes.Reset();
                    for (var i = 0; i < 3; i++)
                    {
                        var sw = Stopwatch.StartNew();
                        (_, png) = await UpscaleHereAsync(job, CancellationToken.None);
                        times.Add(sw.Elapsed.TotalMilliseconds);
                    }
                    var name = $"{Path.GetFileNameWithoutExtension(image)}-{ModelName(model)}-{scale}x.png";
                    await File.WriteAllBytesAsync(Path.Combine(outDir, name), png!);
                    Line($"{Path.GetFileName(image)} {ModelName(model)} {scale}x: " +
                        $"{times.Average():0} ms (min {times.Min():0}, max {times.Max():0}); per page: {StageTimes.Summary(times.Count)}");
                }
            }
        }
        return 0;
    }

    // Upscaling a page -------------------------------------------------------------------------

    /// <summary>Milliseconds spent in each stage since the last <see cref="StageTimes.Reset"/> (the benchmark).</summary>
    public static class StageTimes
    {
        public static double Decode, TilesIn, Model, TilesOut, Anime4K, Encode;

        public static void Reset() => Decode = TilesIn = Model = TilesOut = Anime4K = Encode = 0;

        public static double Since(long start) => Stopwatch.GetElapsedTime(start).TotalMilliseconds;

        public static string Summary(int runs) =>
            $"decode {Decode / runs:0}, tiles in {TilesIn / runs:0}, model {Model / runs:0}, " +
            $"tiles out {TilesOut / runs:0}, Anime4K {Anime4K / runs:0}, PNG {Encode / runs:0}";
    }

    public enum Outcome
    {
        Done,
        /// <summary>Taller than "Skip images taller than", or too big for one texture once upscaled.</summary>
        Skipped,
        Unavailable,
        Failed,
    }

    /// <summary>
    /// Upscales encoded page bytes to <paramref name="scale"/>× with <paramref name="model"/> in the
    /// worker process (<see cref="UpscaleWorker"/>) and returns a PNG file in the temp folder, which the
    /// caller moves or deletes. One page runs at a time; <paramref name="ct"/> drops a page that's no
    /// longer wanted before or between tiles. The caller resolves the model (<see cref="Resolve"/>); a
    /// model that can't run here is Unavailable. <paramref name="pixels"/> gets the page as soon as it is
    /// upscaled, before the PNG is made (on another thread; dispose what it's given).
    /// </summary>
    public static async Task<(Outcome Outcome, string? File)> UpscalePageAsync(byte[] bytes, Comicly.Core.UpscaleModel model, int scale, int skipTallerThan, CancellationToken ct, Action<SharedPixels>? pixels = null)
    {
        if (!IsAvailable(model))
        {
            return (Outcome.Unavailable, null);
        }
        var result = await UpscaleWorker.RunAsync(JobFor(bytes, model, scale, skipTallerThan), pixels, ct);
        if (result.DeviceFailed && Interlocked.Increment(ref _failedTiles) == MaxFailedTiles)
        {
            Changed?.Invoke();
        }
        return (result.Outcome, result.File);
    }

    private static UpscaleWorker.Job JobFor(byte[] bytes, Comicly.Core.UpscaleModel model, int scale, int skipTallerThan) =>
        new(bytes, model, Probe!.Device ?? UpscaleDevice.Gpu, PickedGpu, Probe.CpuAllowed, Math.Clamp(scale, 2, 4), skipTallerThan);

    /// <summary>Upscales a page in this process (the worker, the benchmark) and returns PNG bytes;
    /// <paramref name="upscaled"/> gets its pixels, width and height before the PNG is made.</summary>
    internal static async Task<(Outcome Outcome, byte[]? Png)> UpscaleHereAsync(UpscaleWorker.Job job, CancellationToken ct, Action<byte[], int, int>? upscaled = null)
    {
        var (bytes, model, device, gpu, software, scale, skipTallerThan) = job;
        BitmapDecoder decoder;
        byte[] pixels;
        int w, h;
        var decodeStart = Stopwatch.GetTimestamp();
        try
        {
            using var input = new InMemoryRandomAccessStream();
            await input.WriteAsync(bytes.AsBuffer());
            input.Seek(0);
            decoder = await BitmapDecoder.CreateAsync(input);
            w = (int)decoder.OrientedPixelWidth;
            h = (int)decoder.OrientedPixelHeight;
            if ((skipTallerThan > 0 && h > skipTallerThan) || Math.Max(w, h) * scale > MaxSide)
            {
                return (Outcome.Skipped, null);
            }
            var data = await decoder.GetPixelDataAsync(
                BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore, new BitmapTransform(),
                ExifOrientationMode.RespectExifOrientation, ColorManagementMode.DoNotColorManage);
            pixels = data.DetachPixelData();
            StageTimes.Decode += StageTimes.Since(decodeStart);
        }
        catch (Exception e) when (e is not OperationCanceledException)
        {
            Debug.WriteLine("Upscale decode failed: " + e.Message);
            return (Outcome.Failed, null);
        }

        await Gate.WaitAsync(ct);
        byte[] result;
        try
        {
            ct.ThrowIfCancellationRequested();
            var a4kStart = Stopwatch.GetTimestamp();
            result = model == Comicly.Core.UpscaleModel.Anime4K
                ? await Task.Run(() => UpscaleAnime4K(software, gpu, pixels, w, h, scale, ct), ct)
                : await Task.Run(() => UpscalePixels(device, gpu, pixels, w, h, scale, ct), ct);
            if (model == Comicly.Core.UpscaleModel.Anime4K)
            {
                StageTimes.Anime4K += StageTimes.Since(a4kStart);
            }
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch (Exception e)
        {
            Debug.WriteLine("Upscale failed: " + e.Message);
            return (Outcome.Failed, null);
        }
        finally
        {
            Gate.Release();
        }

        upscaled?.Invoke(result, w * scale, h * scale);
        var encodeStart = Stopwatch.GetTimestamp();
        var png = await Task.Run(() => FastPng.Encode(result, w * scale, h * scale));
        StageTimes.Encode += StageTimes.Since(encodeStart);
        return (Outcome.Done, png);
    }

    /// <summary>Runs on the worker: tiles in, model, tiles out, scaled to <paramref name="scale"/>.</summary>
    private static byte[] UpscalePixels(UpscaleDevice device, string gpu, byte[] src, int w, int h, int scale, CancellationToken ct)
    {
        if (_session is null || _sessionOn != (device, gpu))
        {
            _session?.Dispose();
            if (device == UpscaleDevice.Npu)
            {
                RegisterCertifiedProviders(); // Each process registers them for itself.
            }
            _session = null;
            _session = CreateSession(device, FindDevices(device, gpu));
            _sessionOn = (device, gpu);
        }
        var dst = new byte[w * scale * h * scale * 4];
        var input = new float[3 * Tile * Tile];
        var output = new float[3 * Tile * ModelScale * Tile * ModelScale];
        var taps = TapsFor(scale);
        var parallel = new ParallelOptions { CancellationToken = ct };
        for (var cy = 0; cy < h; cy += Step)
        {
            for (var cx = 0; cx < w; cx += Step)
            {
                ct.ThrowIfCancellationRequested();
                var inStart = Stopwatch.GetTimestamp();
                // The 256 px window around this tile's core, kept inside the page; pages smaller
                // than a tile repeat their edge pixels.
                var sx = Math.Clamp(cx - Overlap, 0, Math.Max(0, w - Tile));
                var sy = Math.Clamp(cy - Overlap, 0, Math.Max(0, h - Tile));
                CopyIn(src, w, h, sx, sy, input, parallel);
                StageTimes.TilesIn += StageTimes.Since(inStart);
                var modelStart = Stopwatch.GetTimestamp();
                try
                {
                    RunTile(_session, input, output);
                }
                catch (Exception)
                {
                    // The page fails and its original stays on screen.
                    Interlocked.Increment(ref _failedTiles);
                    throw;
                }
                StageTimes.Model += StageTimes.Since(modelStart);
                var outStart = Stopwatch.GetTimestamp();
                CopyOut(output, dst, w, h, cx, cy, sx, sy, scale, taps, parallel);
                StageTimes.TilesOut += StageTimes.Since(outStart);
            }
        }
        return dst;
    }

    /// <summary>The 256 px window at (sx, sy) into the model's input planes (RGB, 0–1).</summary>
    private static void CopyIn(byte[] src, int w, int h, int sx, int sy, float[] input, ParallelOptions parallel)
    {
        const int plane = Tile * Tile;
        Parallel.For(0, Tile, parallel, y =>
        {
            var py = Math.Min(sy + y, h - 1);
            for (var x = 0; x < Tile; x++)
            {
                var px = Math.Min(sx + x, w - 1);
                var s = (py * w + px) * 4;
                var t = y * Tile + x;
                input[t] = UnitByte[src[s + 2]];
                input[plane + t] = UnitByte[src[s + 1]];
                input[2 * plane + t] = UnitByte[src[s]];
            }
        });
    }

    /// <summary>The tile's core (from the model's 4× output) into place in the page at the target scale.</summary>
    private static void CopyOut(float[] output, byte[] dst, int w, int h, int cx, int cy, int sx, int sy, int scale, Taps[] taps, ParallelOptions parallel)
    {
        const int outSide = Tile * ModelScale;
        const int outPlane = outSide * outSide;
        // Copy the core (cw × ch source pixels) into place, averaging 4×-output pixels
        // down to the target scale with the precomputed taps (same sums, same order as
        // computing each pixel's footprint, so the bytes don't change).
        var cw = Math.Min(Step, w - cx);
        var ch = Math.Min(Step, h - cy);
        var ox = (cx - sx) * ModelScale;
        var oy = (cy - sy) * ModelScale;
        var dw = w * scale;
        var (cyS, cxS) = (cy * scale, cx * scale);
        Parallel.For(0, ch * scale, parallel, ty =>
        {
            var ry = taps[ty];
            var d = ((cyS + ty) * dw + cxS) * 4;
            for (var tx = 0; tx < cw * scale; tx++, d += 4)
            {
                var rx = taps[tx];
                double r = 0, g = 0, b = 0, area = 0;
                for (var j = 0; j < ry.Count; j++)
                {
                    var wy = ry.Weights[j];
                    var row = (oy + ry.First + j) * outSide + ox + rx.First;
                    for (var k = 0; k < rx.Count; k++)
                    {
                        var a = rx.Weights[k] * wy;
                        var i = row + k;
                        r += output[i] * a;
                        g += output[outPlane + i] * a;
                        b += output[2 * outPlane + i] * a;
                        area += a;
                    }
                }
                dst[d] = ToByte(b / area);
                dst[d + 1] = ToByte(g / area);
                dst[d + 2] = ToByte(r / area);
                dst[d + 3] = 255;
            }
        });
    }

    /// <summary>
    /// What a page costs besides the model (decision 29: whole-page estimates): decoding the
    /// reference page, copying its tiles in and out at 2×, and the PNG, measured on this PC. The best
    /// of four runs after a warm-up, taken after the GPU and NPU probes so app startup doesn't skew it.
    /// </summary>
    private static async Task<double> MeasureOverheadMsAsync()
    {
        const int w = 1200, h = 1700, scale = 2;
        // Line art on a light ground, like a page: noise would make the PNG far slower than real pages.
        static bool Ink(int x, int y) => x % 37 < 2 || y % 53 < 2 || (x + y) % 89 < 2;
        var page = new byte[w * h * 4];
        for (var y = 0; y < h; y++)
        {
            for (var x = 0; x < w; x++)
            {
                page.AsSpan((y * w + x) * 4, 4).Fill(Ink(x, y) ? (byte)20 : (byte)235);
            }
        }
        var encoded = FastPng.Encode(page, w, h);
        var input = new float[3 * Tile * Tile];
        const int outSide = Tile * ModelScale;
        var output = new float[3 * outSide * outSide];
        for (var i = 0; i < output.Length; i++)
        {
            var p = i % (outSide * outSide);
            output[i] = Ink(p % outSide / ModelScale, p / outSide / ModelScale) ? 0.08f : 0.92f;
        }
        var dst = new byte[w * scale * h * scale * 4];
        var taps = TapsFor(scale);
        var parallel = new ParallelOptions();
        var best = double.MaxValue;
        for (var run = 0; run < 5; run++)
        {
            var start = Stopwatch.GetTimestamp();
            using (var stream = new InMemoryRandomAccessStream())
            {
                await stream.WriteAsync(encoded.AsBuffer());
                stream.Seek(0);
                var decoder = await BitmapDecoder.CreateAsync(stream);
                (await decoder.GetPixelDataAsync(
                    BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore, new BitmapTransform(),
                    ExifOrientationMode.RespectExifOrientation, ColorManagementMode.DoNotColorManage)).DetachPixelData();
            }
            await Task.Run(() =>
            {
                for (var cy = 0; cy < h; cy += Step)
                {
                    for (var cx = 0; cx < w; cx += Step)
                    {
                        var sx = Math.Clamp(cx - Overlap, 0, w - Tile);
                        var sy = Math.Clamp(cy - Overlap, 0, h - Tile);
                        CopyIn(page, w, h, sx, sy, input, parallel);
                        CopyOut(output, dst, w, h, cx, cy, sx, sy, scale, taps, parallel);
                    }
                }
                FastPng.Encode(dst, w * scale, h * scale);
            });
            if (run > 0)
            {
                best = Math.Min(best, StageTimes.Since(start));
            }
        }
        return Math.Round(best);
    }

    private static byte[] UpscaleAnime4K(bool software, string gpu, byte[] src, int w, int h, int scale, CancellationToken ct)
    {
        try
        {
            if (_anime4kGpu != gpu)
            {
                _anime4k?.Dispose();
                _anime4k = null;
                _anime4kGpu = gpu;
            }
            _anime4k ??= Anime4K.Open(software, gpu, out var problem)
                ?? throw new InvalidOperationException(problem);
            return _anime4k.Upscale(src, w, h, scale, ct);
        }
        catch (OperationCanceledException)
        {
            throw;
        }
        catch (Exception)
        {
            // A lost device (driver update, TDR) opens again on the next page.
            _anime4k?.Dispose();
            _anime4k = null;
            Interlocked.Increment(ref _failedTiles);
            throw;
        }
    }

    /// <summary>Byte value to 0–1, as the model takes it (the same floats as <c>v / 255f</c>).</summary>
    private static readonly float[] UnitByte = Enumerable.Range(0, 256).Select(v => v / 255f).ToArray();

    /// <summary>The 4×-output pixels one target pixel covers along one axis, and their weights.</summary>
    private sealed record Taps(int First, int Count, double[] Weights);

    private static readonly Taps[]?[] TapsByScale = new Taps[]?[ModelScale + 1];

    /// <summary>
    /// Target pixel t at <paramref name="scale"/> covers model pixels [t·4/scale, (t+1)·4/scale); the
    /// pattern is the same in every tile, so it is worked out once per scale.
    /// </summary>
    private static Taps[] TapsFor(int scale) => TapsByScale[scale] ??= Enumerable.Range(0, Step * scale).Select(t =>
    {
        var t0 = t * ModelScale / (double)scale;
        var t1 = (t + 1) * ModelScale / (double)scale;
        var first = (int)t0;
        var weights = new List<double>();
        for (var m = first; m < Math.Ceiling(t1); m++)
        {
            weights.Add(Math.Min(m + 1, t1) - Math.Max(m, t0));
        }
        return new Taps(first, weights.Count, [.. weights]);
    }).ToArray();

    private static byte ToByte(double v) => (byte)Math.Clamp((int)Math.Round(v * 255), 0, 255);
}

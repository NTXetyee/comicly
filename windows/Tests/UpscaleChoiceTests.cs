using System.Globalization;
using Comicly.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>Decisions 28 and 29: where animevideov3 runs, from made-up whole-page estimates.</summary>
public class UpscaleChoiceTests : IDisposable
{
    // The warning shows the time in the user's number format ("11,9 s" in Turkish); the expected texts are English.
    private readonly CultureInfo _previous = CultureInfo.CurrentCulture;

    public UpscaleChoiceTests() => CultureInfo.CurrentCulture = CultureInfo.InvariantCulture;

    public void Dispose() => CultureInfo.CurrentCulture = _previous;

    [Fact]
    public void WithinTheBudgetKeepsTheOrder()
    {
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 515, 300, null));
        Assert.Equal(UpscaleDevice.Npu, UpscaleChoice.Choose(false, 900, 450, null));
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 600, null, null));
        Assert.False(UpscaleChoice.NeedsCpuProbe(false, 515, null));
        Assert.True(UpscaleChoice.NeedsCpuProbe(true, 515, null));
    }

    private static readonly Dictionary<string, string> BuiltIn = new() { ["Name"] = "Radeon 780M", ["Description"] = "AMD Radeon(TM) 780M Graphics ", ["DxgiHighPerformanceIndex"] = "1", ["Discrete"] = "0" };
    private static readonly Dictionary<string, string> Card = new() { ["Name"] = "RTX 5060", ["Description"] = "NVIDIA GeForce RTX 5060 Laptop GPU", ["DxgiHighPerformanceIndex"] = "0", ["Discrete"] = "1" };
    private static readonly Dictionary<string, string> CardAgain = new() { ["Name"] = "RTX 5060 for a virtual display", ["Description"] = "NVIDIA GeForce RTX 5060 Laptop GPU", ["DxgiHighPerformanceIndex"] = "3" };

    private static string Fastest(params Dictionary<string, string>[] gpus) =>
        UpscaleChoice.FastestFirst(gpus, (g, key) => g.GetValueOrDefault(key)).First()["Name"];

    [Fact]
    public void TheFastestGpuWinsWhateverTheOrder()
    {
        // The owner's laptop after a restart (2026-12-24), and before it.
        Assert.Equal("RTX 5060", Fastest(BuiltIn, Card, CardAgain));
        Assert.Equal("RTX 5060", Fastest(CardAgain, Card, BuiltIn));
    }

    [Fact]
    public void ThePickedGpuWinsWhileItIsThere()
    {
        string First(string picked, params Dictionary<string, string>[] gpus) =>
            UpscaleChoice.FastestFirst(gpus, (g, key) => g.GetValueOrDefault(key), picked).First()["Name"];
        Assert.Equal("Radeon 780M", First("AMD Radeon(TM) 780M Graphics", CardAgain, Card, BuiltIn));
        // Two entries of the same card: still the faster one.
        Assert.Equal("RTX 5060", First("NVIDIA GeForce RTX 5060 Laptop GPU", BuiltIn, CardAgain, Card));
        // The laptop switched its card off: the fastest of what's left.
        Assert.Equal("Radeon 780M", First("NVIDIA GeForce RTX 5060 Laptop GPU", BuiltIn));
    }

    [Fact]
    public void APickedGpuRunsEvenWhenSlow()
    {
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 1600, 450, null, gpuPicked: true));
        Assert.False(UpscaleChoice.NeedsCpuProbe(false, 1600, null, gpuPicked: true));
        // One that doesn't work at all doesn't stop upscaling.
        Assert.True(UpscaleChoice.NeedsCpuProbe(false, null, null, gpuPicked: true));
        Assert.Equal(UpscaleDevice.Npu, UpscaleChoice.Choose(false, null, 450, null, gpuPicked: true));
        Assert.Equal(UpscaleDevice.Cpu, UpscaleChoice.Choose(false, null, null, 15000, gpuPicked: true));
    }

    [Fact]
    public void WithoutWindowsRankingAGraphicsCardGoesFirst()
    {
        var builtIn = new Dictionary<string, string> { ["Name"] = "Built in", ["Discrete"] = "0" };
        var card = new Dictionary<string, string> { ["Name"] = "Card", ["Discrete"] = "1" };
        Assert.Equal("Card", Fastest(builtIn, card));
        Assert.Equal("Built in", Fastest(builtIn));
    }

    [Fact]
    public void SlowGpuOnly()
    {
        Assert.True(UpscaleChoice.NeedsCpuProbe(false, 1400, null));
        // The CPU was probed too and is slower: the GPU runs, with the short warning.
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 1400, null, 11900));
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 1400, null, null));
        Assert.Equal("Slow on this PC: about 1.4 s a page.", UpscaleChoice.SlowWarning(UpscaleDevice.Gpu, 1400, gpuOrNpuWorks: true));
    }

    [Fact]
    public void SlowGpuWithAFasterNpu()
    {
        Assert.Equal(UpscaleDevice.Npu, UpscaleChoice.Choose(false, 1400, 800, 11900));
        Assert.Equal("Slow on this PC: about 800 ms a page.", UpscaleChoice.SlowWarning(UpscaleDevice.Npu, 800, gpuOrNpuWorks: true));
    }

    [Fact]
    public void SlowGpuWithASlowerCpuAndACpuThatBeatsIt()
    {
        Assert.Equal(UpscaleDevice.Gpu, UpscaleChoice.Choose(false, 2500, null, 11900));
        // A CPU faster than a struggling GPU wins, and doesn't claim there's no GPU.
        Assert.Equal(UpscaleDevice.Cpu, UpscaleChoice.Choose(false, 9000, null, 4000));
        Assert.Equal("Slow on this PC: about 4 s a page.", UpscaleChoice.SlowWarning(UpscaleDevice.Cpu, 4000, gpuOrNpuWorks: true));
    }

    [Fact]
    public void OnlyTheCpuWorks()
    {
        Assert.Equal(UpscaleDevice.Cpu, UpscaleChoice.Choose(false, null, null, 11900));
        Assert.Equal(
            "Slow on this PC: about 11.9 s a page. There's no GPU or NPU that can upscale, so the CPU does it.",
            UpscaleChoice.SlowWarning(UpscaleDevice.Cpu, 11900, gpuOrNpuWorks: false));
    }

    [Fact]
    public void NothingWorks()
    {
        Assert.Null(UpscaleChoice.Choose(false, null, null, null));
        Assert.Null(UpscaleChoice.Choose(true, null, null, null));
        Assert.Equal("", UpscaleChoice.SlowWarning(null, null, gpuOrNpuWorks: false));
    }

    [Fact]
    public void TheDeveloperSwitchForcesTheCpu()
    {
        Assert.Equal(UpscaleDevice.Cpu, UpscaleChoice.Choose(true, 400, null, 11900));
        // Forced while the GPU works: no claim that there's no GPU.
        Assert.Equal("Slow on this PC: about 11.9 s a page.", UpscaleChoice.SlowWarning(UpscaleDevice.Cpu, 11900, gpuOrNpuWorks: true));
    }

    [Fact]
    public void FastIsQuiet() =>
        Assert.Equal("", UpscaleChoice.SlowWarning(UpscaleDevice.Gpu, 515, gpuOrNpuWorks: true));
}

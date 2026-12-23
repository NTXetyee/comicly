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

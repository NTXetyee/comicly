using System.Diagnostics;
using System.Runtime.InteropServices;
using Vortice.D3DCompiler;
using Vortice.Direct3D;
using Vortice.Direct3D11;
using Vortice.DXGI;

namespace Comicly.Services;

/// <summary>
/// Anime4K on Windows (design 5.1): its mode A, Restore CNN (M) and then Upscale CNN x2 (M), as HLSL compute
/// shaders on Direct3D 11, GPU only. Restore redraws worn lines and takes out compression noise; Upscale alone
/// keeps a page as it is, only sharper. The shaders are ported from the upstream mpv shaders by <c>tools/anime4k_to_hlsl.py</c>
/// and compiled here at first use. Pages run in 512 px tiles (plus 16 px of overlap, more than the
/// two networks' reach) so a long page needs no more video memory than a short one. One run doubles a
/// page; 4× runs Upscale twice and 3× is scaled down from 4×.
/// </summary>
public sealed class Anime4K : IDisposable
{
    public const int Tile = 512;
    private const int Pad = 16;
    private const int Side = Tile + 2 * Pad;

    private readonly ID3D11Device _device;
    private readonly ID3D11DeviceContext _context;
    private const string Page = "MAIN";
    private const string Restored = "RESTORED";

    private readonly List<Pass> _passes = [];
    private readonly int _restorePasses;
    private readonly Dictionary<string, (ID3D11Texture2D Tex, ID3D11ShaderResourceView Srv, ID3D11UnorderedAccessView? Uav)> _textures = [];
    private readonly ID3D11Texture2D _output;
    private readonly ID3D11UnorderedAccessView _outputUav;
    private readonly ID3D11ShaderResourceView _outputSrv;
    private readonly ID3D11Texture2D _staging;
    private readonly ID3D11Buffer _region;

    private sealed record Pass(ID3D11ComputeShader Shader, string Save, string[] Bind);

    /// <summary>The adapter's name, as the probe and T5 show it.</summary>
    public string DeviceName { get; }

    private Anime4K(ID3D11Device device, ID3D11DeviceContext context, string name)
    {
        _device = device;
        _context = context;
        DeviceName = name;
        var folder = Path.Combine(AppContext.BaseDirectory, "Assets", "Shaders", "Anime4K");
        foreach (var line in File.ReadAllLines(Path.Combine(folder, "passes.txt")).Where(l => l.Length > 0))
        {
            var parts = line.Split('\t');
            var source = File.ReadAllText(Path.Combine(folder, parts[0]));
            var code = Compiler.Compile(source, "main", parts[0], "cs_5_0", ShaderFlags.OptimizationLevel3);
            _passes.Add(new Pass(device.CreateComputeShader(code.Span), parts[1], parts[2].Split(' ')));
        }
        _restorePasses = _passes.FindIndex(p => p.Save == Restored) + 1;
        // MAIN is the page tile (8-bit RGBA); every convolution writes a half-float texture.
        _textures["MAIN"] = Make(Format.R8G8B8A8_UNorm, Side, Side, uav: false);
        foreach (var p in _passes.Where(p => p.Save != Page).DistinctBy(p => p.Save))
        {
            _textures[p.Save] = Make(Format.R16G16B16A16_Float, Side, Side, uav: true);
        }
        _output = device.CreateTexture2D(new Texture2DDescription(Format.R8G8B8A8_UNorm, 2 * Side, 2 * Side, 1, 1,
            BindFlags.UnorderedAccess | BindFlags.ShaderResource));
        _outputUav = device.CreateUnorderedAccessView(_output);
        _outputSrv = device.CreateShaderResourceView(_output);
        _staging = device.CreateTexture2D(new Texture2DDescription(Format.R8G8B8A8_UNorm, 2 * Side, 2 * Side, 1, 1,
            BindFlags.None, ResourceUsage.Staging, CpuAccessFlags.Read));
        _region = device.CreateBuffer(new BufferDescription(16, BindFlags.ConstantBuffer));
    }

    private (ID3D11Texture2D, ID3D11ShaderResourceView, ID3D11UnorderedAccessView?) Make(Format format, int w, int h, bool uav)
    {
        var tex = _device.CreateTexture2D(new Texture2DDescription(format, (uint)w, (uint)h, 1, 1,
            uav ? BindFlags.ShaderResource | BindFlags.UnorderedAccess : BindFlags.ShaderResource));
        return (tex, _device.CreateShaderResourceView(tex), uav ? _device.CreateUnorderedAccessView(tex) : null);
    }

    /// <summary>
    /// Opens the GPU called <paramref name="gpu"/>, or the fastest one when it's empty or isn't there.
    /// Microsoft's software renderer (WARP) counts as no GPU, except with the developer switch, which uses it
    /// for testing on machines without one.
    /// </summary>
    public static Anime4K? Open(bool allowSoftware, string gpu, out string? problem)
    {
        problem = null;
        ID3D11Device? device = null;
        ID3D11DeviceContext? context = null;
        string? name = null;
        var adapters = new List<IDXGIAdapter1>();
        try
        {
            using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory6>();
            adapters.AddRange(FastestFirst(factory));
            foreach (var adapter in adapters.OrderBy(a => NameOf(a) == gpu ? 0 : 1))
            {
                if (D3D11.D3D11CreateDevice(adapter, DriverType.Unknown, DeviceCreationFlags.None,
                        [FeatureLevel.Level_11_0], out device, out context).Success)
                {
                    name = NameOf(adapter);
                    break;
                }
            }
            if (device is null && allowSoftware && D3D11.D3D11CreateDevice(null, DriverType.Warp, DeviceCreationFlags.None,
                    [FeatureLevel.Level_11_0], out device, out context).Success)
            {
                name = "WARP (software)";
            }
            if (device is null || context is null)
            {
                problem = "No GPU found";
                return null;
            }
            return new Anime4K(device, context, name!);
        }
        catch (Exception e)
        {
            context?.Dispose();
            device?.Dispose();
            problem = "Couldn't run the shaders: " + e.Message.Split('\n')[0].Trim();
            return null;
        }
        finally
        {
            adapters.ForEach(a => a.Dispose());
        }
    }

    /// <summary>The PC's GPUs as Windows ranks them, without its software one; the caller disposes them.</summary>
    internal static IEnumerable<IDXGIAdapter1> FastestFirst(IDXGIFactory6 factory)
    {
        for (uint i = 0; factory.EnumAdapterByGpuPreference(i, GpuPreference.HighPerformance, out IDXGIAdapter1? adapter).Success; i++)
        {
            var d = adapter!.Description1;
            if ((d.Flags & AdapterFlags.Software) != 0 || (d.VendorId == 0x1414 && d.DeviceId == 0x8c))
            {
                adapter.Dispose(); // Microsoft Basic Render Driver
                continue;
            }
            yield return adapter;
        }
    }

    internal static string NameOf(IDXGIAdapter1 adapter) => adapter.Description1.Description.Trim();

    /// <summary>
    /// The names of the PC's GPUs, fastest first as Windows ranks them, each once: a card that also draws for a
    /// virtual display is listed twice. Asking doesn't wake a sleeping card.
    /// </summary>
    public static IReadOnlyList<string> Gpus()
    {
        var names = new List<string>();
        try
        {
            using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory6>();
            foreach (var adapter in FastestFirst(factory))
            {
                names.Add(NameOf(adapter));
                adapter.Dispose();
            }
        }
        catch (Exception e)
        {
            Debug.WriteLine("GPU list: " + e.Message);
        }
        return names.Distinct().ToList();
    }

    /// <summary>Upscales BGRA pixels by 2, 3 or 4 and returns BGRA pixels.</summary>
    public byte[] Upscale(byte[] bgra, int w, int h, int scale, CancellationToken ct)
    {
        var twice = Run2x(bgra, w, h, restore: true, ct);
        if (scale == 2)
        {
            return twice;
        }
        var four = Run2x(twice, 2 * w, 2 * h, restore: false, ct);
        return scale == 4 ? four : Downscale(four, 4 * w, 4 * h, 3 * w, 3 * h);
    }

    /// <summary>Times one full tile (the probe): the warm-up compiles the pipeline, then three runs.</summary>
    public double TimeTileMs()
    {
        var pixels = new byte[Tile * Tile * 4];
        for (var i = 0; i < pixels.Length; i++)
        {
            pixels[i] = (byte)(i * 31 % 251);
        }
        Run2x(pixels, Tile, Tile, restore: true, CancellationToken.None);
        var sw = Stopwatch.StartNew();
        const int runs = 3;
        for (var i = 0; i < runs; i++)
        {
            Run2x(pixels, Tile, Tile, restore: true, CancellationToken.None);
        }
        return Math.Round(sw.Elapsed.TotalMilliseconds / runs, 1);
    }

    private byte[] Run2x(byte[] src, int w, int h, bool restore, CancellationToken ct)
    {
        var dw = 2 * w;
        var dst = new byte[dw * 2 * h * 4];
        var tile = new byte[Side * Side * 4];
        var main = _textures[Page];
        for (var cy = 0; cy < h; cy += Tile)
        {
            for (var cx = 0; cx < w; cx += Tile)
            {
                ct.ThrowIfCancellationRequested();
                var inStart = Stopwatch.GetTimestamp();
                // The window around this tile's core, inside the page; the shaders clamp at its edge,
                // which is the page edge wherever the window stops short of the padding.
                var sx = Math.Max(0, cx - Pad);
                var sy = Math.Max(0, cy - Pad);
                var rw = Math.Min(w, cx + Tile + Pad) - sx;
                var rh = Math.Min(h, cy + Tile + Pad) - sy;
                for (var y = 0; y < rh; y++)
                {
                    var s = ((sy + y) * w + sx) * 4;
                    var t = y * Side * 4;
                    for (var x = 0; x < rw; x++, s += 4, t += 4)
                    {
                        tile[t] = src[s + 2];
                        tile[t + 1] = src[s + 1];
                        tile[t + 2] = src[s];
                        tile[t + 3] = 255;
                    }
                }
                _context.UpdateSubresource(tile, main.Tex, 0, (uint)(Side * 4), 0);
                _context.UpdateSubresource(new[] { rw, rh, 0, 0 }, _region);
                _context.CSSetConstantBuffer(0, _region);
                Upscaler.StageTimes.TilesIn += Upscaler.StageTimes.Since(inStart);
                foreach (var p in restore ? _passes : _passes.Skip(_restorePasses))
                {
                    var final = p.Save == Page;
                    _context.CSSetShader(p.Shader);
                    _context.CSSetShaderResources(0, p.Bind.Select(b => _textures[!restore && b == Restored ? Page : b].Srv).ToArray());
                    _context.CSSetUnorderedAccessView(0, final ? _outputUav : _textures[p.Save].Uav);
                    var gw = final ? 2 * rw : rw;
                    var gh = final ? 2 * rh : rh;
                    _context.Dispatch((uint)((gw + 7) / 8), (uint)((gh + 7) / 8), 1);
                    // Unbind so the next pass may read what this one wrote.
                    _context.CSSetUnorderedAccessView(0, null);
                    _context.CSSetShaderResources(0, new ID3D11ShaderResourceView[p.Bind.Length]);
                }
                // Reading back waits for the GPU to finish this tile's passes.
                var outStart = Stopwatch.GetTimestamp();
                _context.CopyResource(_staging, _output);
                var map = _context.Map(_staging, 0, MapMode.Read);
                try
                {
                    // Copy the core back, RGBA to BGRA.
                    var cw = Math.Min(Tile, w - cx);
                    var ch = Math.Min(Tile, h - cy);
                    var ox = 2 * (cx - sx);
                    var oy = 2 * (cy - sy);
                    var row = new byte[2 * cw * 4];
                    for (var y = 0; y < 2 * ch; y++)
                    {
                        Marshal.Copy(map.DataPointer + (nint)((oy + y) * map.RowPitch + ox * 4), row, 0, row.Length);
                        var d = ((2 * cy + y) * dw + 2 * cx) * 4;
                        for (var x = 0; x < row.Length; x += 4, d += 4)
                        {
                            dst[d] = row[x + 2];
                            dst[d + 1] = row[x + 1];
                            dst[d + 2] = row[x];
                            dst[d + 3] = 255;
                        }
                    }
                }
                finally
                {
                    _context.Unmap(_staging, 0);
                    Upscaler.StageTimes.TilesOut += Upscaler.StageTimes.Since(outStart);
                }
            }
        }
        return dst;
    }

    /// <summary>Area-averages BGRA pixels down to <paramref name="tw"/>×<paramref name="th"/>.</summary>
    private static byte[] Downscale(byte[] src, int w, int h, int tw, int th)
    {
        var dst = new byte[tw * th * 4];
        var fx = w / (double)tw;
        var fy = h / (double)th;
        Parallel.For(0, th, ty =>
        {
            var y0 = ty * fy;
            var y1 = y0 + fy;
            for (var tx = 0; tx < tw; tx++)
            {
                var x0 = tx * fx;
                var x1 = x0 + fx;
                double b = 0, g = 0, r = 0, area = 0;
                for (var sy = (int)y0; sy < Math.Min(h, Math.Ceiling(y1)); sy++)
                {
                    var wy = Math.Min(sy + 1, y1) - Math.Max(sy, y0);
                    for (var sx = (int)x0; sx < Math.Min(w, Math.Ceiling(x1)); sx++)
                    {
                        var a = (Math.Min(sx + 1, x1) - Math.Max(sx, x0)) * wy;
                        var i = (sy * w + sx) * 4;
                        b += src[i] * a;
                        g += src[i + 1] * a;
                        r += src[i + 2] * a;
                        area += a;
                    }
                }
                var d = (ty * tw + tx) * 4;
                dst[d] = (byte)Math.Round(b / area);
                dst[d + 1] = (byte)Math.Round(g / area);
                dst[d + 2] = (byte)Math.Round(r / area);
                dst[d + 3] = 255;
            }
        });
        return dst;
    }

    public void Dispose()
    {
        foreach (var p in _passes)
        {
            p.Shader.Dispose();
        }
        foreach (var (tex, srv, uav) in _textures.Values)
        {
            uav?.Dispose();
            srv.Dispose();
            tex.Dispose();
        }
        _outputUav.Dispose();
        _outputSrv.Dispose();
        _output.Dispose();
        _staging.Dispose();
        _region.Dispose();
        _context.Dispose();
        _device.Dispose();
    }
}

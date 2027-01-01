using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>
/// The long strip's renderer (windows/StripRenderer, comicly_strip.dll): it decodes pages, keeps them on
/// the graphics card and draws and scrolls them on its own thread, so nothing the app's UI thread does
/// can hold up a frame (W9.2). Offsets are a ScrollViewer's (zoomed), page positions unzoomed.
/// </summary>
internal sealed class GpuStrip : IDisposable
{
    public enum Event
    {
        /// <summary>A page is ready: its key, whether it's the upscaled one, its size.</summary>
        Loaded = 0,
        Failed = 1,
        /// <summary>The graphics card went away (sleep, a driver update): this strip draws no more.</summary>
        Lost = 2,
    }

    [StructLayout(LayoutKind.Sequential)]
    public readonly record struct Page(ulong Key, double Top, double Height);

    /// <param name="Missed">Screen refreshes without a new frame while the strip moved.</param>
    [StructLayout(LayoutKind.Sequential)]
    public readonly record struct Stats(uint Frames, uint Missed, float WorstMs, float RefreshMs, uint LoadedMb);

    private delegate void Callback(nint context, int happened, ulong key, int upscaled, uint a, uint b);

    // Native threads call back through one delegate that never goes away; a strip that did is ignored.
    private static readonly ConcurrentDictionary<nint, GpuStrip> Alive = new();
    private static readonly Callback OnNative = (context, happened, key, upscaled, a, b) =>
    {
        if (Alive.TryGetValue(context, out var strip))
        {
            strip.Happened?.Invoke(strip, (Event)happened, key, upscaled != 0, (int)a, (int)b);
        }
    };

    private static int _lastId;
    private readonly nint _id = Interlocked.Increment(ref _lastId);
    private nint _strip;
    private SwapChainPanel? _panel;

    /// <summary>Raised on the strip's own threads: strip, event, page key, upscaled, width, height.</summary>
    public event Action<GpuStrip, Event, ulong, bool, int, int>? Happened;

    private GpuStrip()
    {
    }

    /// <summary>Takes about 100 ms the first time: call it off the UI thread. Null when nothing can draw here.</summary>
    public static GpuStrip? TryCreate()
    {
        var strip = new GpuStrip();
        Alive[strip._id] = strip;
        try
        {
            strip._strip = strip_create(OnNative, strip._id);
        }
        catch (Exception e) when (e is DllNotFoundException or EntryPointNotFoundException or BadImageFormatException)
        {
            CrashLog.Note("The strip's renderer is missing: " + e.Message);
        }
        if (strip._strip != 0)
        {
            return strip;
        }
        Alive.TryRemove(strip._id, out _);
        return null;
    }

    public void Attach(SwapChainPanel panel)
    {
        Marshal.ThrowExceptionForHR(strip_attach(_strip, Pointer(panel)));
        _panel = panel;
    }

    public void Dispose()
    {
        if (_strip == 0)
        {
            return;
        }
        Alive.TryRemove(_id, out _);
        if (_panel is not null)
        {
            _ = strip_detach(Pointer(_panel));
            _panel = null;
        }
        strip_destroy(_strip);
        _strip = 0;
    }

    private static nint Pointer(SwapChainPanel panel) => ((WinRT.IWinRTObject)panel).NativeObject.ThisPtr;

    /// <summary>Drawn by Windows' software renderer: no graphics card it can use.</summary>
    public bool Software => strip_software(_strip) != 0;

    public void Resize(double width, double height, double scale) => strip_resize(_strip, width, height, scale);

    public void SetBackground(Windows.UI.Color c) => strip_background(_strip, c.R / 255f, c.G / 255f, c.B / 255f);

    /// <summary>Where the pages are; <paramref name="shift"/> keeps the view still when one above it changed height.</summary>
    public void SetPages(Page[] pages, double width, double contentHeight, double shift) =>
        strip_pages(_strip, pages, pages.Length, width, contentHeight, shift);

    public void Jump(double x, double y, double zoom) => strip_jump(_strip, x, y, zoom);

    /// <summary>The viewer has moved here (a trackpad, a finger, the scroll bar): the strip comes after it, evenly.</summary>
    public void ComeAfter(double x, double y, double zoom) => strip_follow(_strip, x, y, zoom);

    /// <summary>Eases by this much more; a call mid-motion extends the same motion.</summary>
    public void ScrollBy(double by) => strip_scroll_by(_strip, by);

    /// <summary>Moves on at this speed (DIPs a second) until told otherwise.</summary>
    public void Speed(double x, double y) => strip_speed(_strip, x, y);

    /// <summary>Slides on at this speed (DIPs a second) after a drag, ever slower, like a page flung on Android.</summary>
    public void Glide(double x, double y) => strip_glide(_strip, x, y);

    /// <summary>Sliding on after a drag, fast enough to see.</summary>
    public bool Gliding => strip_position(_strip, out _, out _, out _) == 2;

    /// <summary>The same slide for another viewer: how far it has come after <paramref name="t"/> seconds, and how long it takes.</summary>
    public static (double X, double Y, double Seconds) GlidePath(double vx, double vy, double t)
    {
        var seconds = strip_glide_path(vx, vy, t, out var x, out var y);
        return (x, y, seconds);
    }

    public void Stop() => strip_stop(_strip);

    public (double X, double Y, double Zoom, bool Moving) Position()
    {
        var moving = strip_position(_strip, out var x, out var y, out var zoom);
        return (x, y, zoom, moving != 0);
    }

    /// <summary>Decodes a page in the background; <paramref name="first"/> puts it ahead of what's waiting.</summary>
    public void Load(ulong key, bool upscaled, bool first, byte[] file) =>
        strip_load_memory(_strip, key, upscaled ? 1 : 0, first ? 1 : 0, file, file.Length);

    public void Load(ulong key, bool upscaled, bool first, string path) =>
        strip_load_file(_strip, key, upscaled ? 1 : 0, first ? 1 : 0, path, path.Length);

    /// <summary>False when the pixels are gone already.</summary>
    public bool Load(ulong key, bool upscaled, bool first, SharedPixels pixels) =>
        strip_load_shared(_strip, key, upscaled ? 1 : 0, first ? 1 : 0, pixels.Name, pixels.Name.Length, (uint)pixels.Width, (uint)pixels.Height) >= 0;

    public void Drop(ulong key, bool upscaled) => strip_drop(_strip, key, upscaled ? 1 : 0);

    public void Clear() => strip_clear(_strip);

    /// <summary>Frame times since the last call.</summary>
    public Stats TakeStats()
    {
        strip_stats(_strip, out var stats);
        return stats;
    }

    private const string Dll = "comicly_strip";

    [DllImport(Dll)] private static extern nint strip_create(Callback callback, nint context);
    [DllImport(Dll)] private static extern void strip_destroy(nint strip);
    [DllImport(Dll)] private static extern int strip_attach(nint strip, nint panel);
    [DllImport(Dll)] private static extern int strip_detach(nint panel);
    [DllImport(Dll)] private static extern int strip_software(nint strip);
    [DllImport(Dll)] private static extern void strip_resize(nint strip, double width, double height, double scale);
    [DllImport(Dll)] private static extern void strip_background(nint strip, float red, float green, float blue);
    [DllImport(Dll)] private static extern void strip_pages(nint strip, [In] Page[] pages, int count, double width, double height, double shift);
    [DllImport(Dll)] private static extern void strip_jump(nint strip, double x, double y, double zoom);
    [DllImport(Dll)] private static extern void strip_follow(nint strip, double x, double y, double zoom);
    [DllImport(Dll)] private static extern void strip_scroll_by(nint strip, double by);
    [DllImport(Dll)] private static extern void strip_speed(nint strip, double x, double y);
    [DllImport(Dll)] private static extern void strip_glide(nint strip, double x, double y);
    [DllImport(Dll)] private static extern double strip_glide_path(double vx, double vy, double t, out double x, out double y);
    [DllImport(Dll)] private static extern void strip_stop(nint strip);
    [DllImport(Dll)] private static extern int strip_position(nint strip, out double x, out double y, out double zoom);
    [DllImport(Dll)] private static extern void strip_load_memory(nint strip, ulong key, int upscaled, int first, [In] byte[] bytes, int length);
    [DllImport(Dll, CharSet = CharSet.Unicode)] private static extern void strip_load_file(nint strip, ulong key, int upscaled, int first, string path, int length);
    [DllImport(Dll, CharSet = CharSet.Unicode)] private static extern int strip_load_shared(nint strip, ulong key, int upscaled, int first, string name, int length, uint width, uint height);
    [DllImport(Dll)] private static extern void strip_drop(nint strip, ulong key, int upscaled);
    [DllImport(Dll)] private static extern void strip_clear(nint strip);
    [DllImport(Dll)] private static extern void strip_stats(nint strip, out Stats stats);
}

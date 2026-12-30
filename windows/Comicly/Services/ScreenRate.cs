using System.Runtime.InteropServices;
using Microsoft.UI.Dispatching;

namespace Comicly.Services;

/// <summary>
/// Windows' dynamic refresh rate lets the screen rest at a low rate. While something scrolls, Comicly asks for the high
/// one and keeps it for a moment: going down and up again between two turns of the wheel costs the screen a few
/// refreshes each time. The strip does the same on its own thread (StripRenderer/src/pace.rs). With a fixed rate, and
/// before Windows 11, asking does nothing. UI thread only.
/// </summary>
internal static class ScreenRate
{
    private const int KeepMs = 2000;
    private static DispatcherQueueTimer? _timer;
    private static long _until;
    private static bool _held;
    private static bool _missing;

    /// <summary>Call on every frame of a motion, or when one begins.</summary>
    public static void Hold()
    {
        _until = Environment.TickCount64 + KeepMs;
        if (_held || _missing || !Ask(true))
        {
            return;
        }
        _held = true;
        if (_timer is null)
        {
            _timer = DispatcherQueue.GetForCurrentThread().CreateTimer();
            _timer.Interval = TimeSpan.FromMilliseconds(500);
            _timer.Tick += (_, _) =>
            {
                if (Environment.TickCount64 >= _until)
                {
                    _timer.Stop();
                    _held = false;
                    Ask(false);
                }
            };
        }
        _timer.Start();
    }

    private static bool Ask(bool high)
    {
        try
        {
            return DCompositionBoostCompositorClock(high) >= 0;
        }
        catch (EntryPointNotFoundException)
        {
            _missing = true; // Before Windows 11.
            return false;
        }
    }

    [DllImport("dcomp.dll")]
    private static extern int DCompositionBoostCompositorClock([MarshalAs(UnmanagedType.Bool)] bool enable);
}

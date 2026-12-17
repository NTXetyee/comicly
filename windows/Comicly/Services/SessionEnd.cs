using System.Runtime.InteropServices;

namespace Comicly.Services;

/// <summary>
/// B15 (2026-12-17): Windows ends the app without closing its window when it restarts or signs
/// out, so the next start said "Comicly closed unexpectedly". A shutdown isn't a crash: when
/// Windows says the session is ending, the run counts as closed normally.
/// </summary>
internal static class SessionEnd
{
    private const uint WM_QUERYENDSESSION = 0x0011;
    private const uint WM_ENDSESSION = 0x0016;

    private delegate IntPtr SubclassProc(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam, UIntPtr id, UIntPtr data);

    // Kept alive for the window's lifetime: the native side holds only a pointer.
    private static SubclassProc? _proc;

    public static void Watch(IntPtr hwnd)
    {
        _proc = OnMessage;
        SetWindowSubclass(hwnd, _proc, 0xC0AC, UIntPtr.Zero);
    }

    private static IntPtr OnMessage(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam, UIntPtr id, UIntPtr data)
    {
        if (msg == WM_QUERYENDSESSION || (msg == WM_ENDSESSION && wParam != IntPtr.Zero))
        {
            CrashLog.EndSession();
        }
        return DefSubclassProc(hwnd, msg, wParam, lParam);
    }

    [DllImport("comctl32.dll")]
    private static extern bool SetWindowSubclass(IntPtr hwnd, SubclassProc proc, uint id, UIntPtr data);

    [DllImport("comctl32.dll")]
    private static extern IntPtr DefSubclassProc(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam);
}

using System.Runtime.InteropServices;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Windows.Graphics;

namespace Comicly.Services;

/// <summary>
/// Full screen as a framed window whose frame lies just outside the screen. WinUI's
/// FullScreenPresenter makes a frameless window, and scrolling in one dropped from 200 to 13 frames
/// a second within seconds (measured on an RX 9060 XT at 200 Hz; Mica, acrylic and the window's size
/// made no difference, only the frame did). A framed window keeps the display's full rate.
/// </summary>
internal sealed class FullScreenWindow(Window window)
{
    private readonly nint _hwnd = WinRT.Interop.WindowNative.GetWindowHandle(window);
    private AppWindowPresenter? _before;
    private WindowPlacement _placement;
    private RectInt32 _screen;
    private bool _fitting;

    public bool IsOn { get; private set; }

    public void Enter()
    {
        if (IsOn)
        {
            return;
        }
        _before = window.AppWindow.Presenter;
        _placement = new WindowPlacement { Length = Marshal.SizeOf<WindowPlacement>() };
        GetWindowPlacement(_hwnd, ref _placement);
        // The screen it is on now: switching presenters can restore a maximized window elsewhere.
        var screen = CurrentScreen();
        var presenter = OverlappedPresenter.Create();
        presenter.SetBorderAndTitleBar(true, false);
        presenter.IsMaximizable = false;
        window.AppWindow.SetPresenter(presenter);
        Style(square: true);
        IsOn = true;
        Fit(screen);
        MarkFullScreen(true);
        window.AppWindow.Changed += OnChanged;
    }

    public void Exit()
    {
        if (!IsOn)
        {
            return;
        }
        IsOn = false;
        window.AppWindow.Changed -= OnChanged;
        MarkFullScreen(false);
        Style(square: false);
        window.AppWindow.SetPresenter(_before);
        // Size, position and maximized state from before.
        SetWindowPlacement(_hwnd, ref _placement);
    }

    // The resolution changed or the window went to another screen (Win+Shift+arrow): fill that one.
    private void OnChanged(AppWindow sender, AppWindowChangedEventArgs args)
    {
        if (!IsOn || _fitting || !(args.DidPositionChange || args.DidSizeChange) || IsIconic(_hwnd))
        {
            return;
        }
        var screen = CurrentScreen();
        if (!screen.Equals(_screen))
        {
            Fit(screen);
        }
    }

    private RectInt32 CurrentScreen() =>
        DisplayArea.GetFromWindowId(window.AppWindow.Id, DisplayAreaFallback.Nearest).OuterBounds;

    /// <summary>Sizes the window so that its content, not its frame, covers the screen exactly.</summary>
    private void Fit(RectInt32 screen)
    {
        _fitting = true;
        try
        {
            _screen = screen;
            SetWindowPos(_hwnd, 0, screen.X, screen.Y, screen.Width, screen.Height, NoZOrder | FrameChanged);
            if (!GetWindowRect(_hwnd, out var outer) || !GetClientRect(_hwnd, out var client))
            {
                return;
            }
            var origin = default(PointInt32);
            ClientToScreen(_hwnd, ref origin);
            var left = origin.X - outer.Left;
            // The first row of a window whose content fills its title bar is the frame's top line.
            var top = origin.Y - outer.Top + TopLine;
            SetWindowPos(_hwnd, 0, screen.X - left, screen.Y - top,
                screen.Width + (outer.Right - outer.Left - client.Right),
                screen.Height + (outer.Bottom - outer.Top - client.Bottom) + TopLine, NoZOrder);
        }
        finally
        {
            _fitting = false;
        }
    }

    // Windows 11 rounds the corners and draws a one-pixel border; neither belongs at the screen's edge.
    // Windows 10 has neither and ignores both attributes.
    private void Style(bool square)
    {
        var corners = square ? 1 : 0; // DWMWCP_DONOTROUND : DWMWCP_DEFAULT
        _ = DwmSetWindowAttribute(_hwnd, 33, ref corners, sizeof(int));
        var border = square ? unchecked((int)0xFFFFFFFE) : unchecked((int)0xFFFFFFFF); // none : default
        _ = DwmSetWindowAttribute(_hwnd, 34, ref border, sizeof(int));
    }

    // Windows recognises full screen by a window without a frame. This one has a frame, so the taskbar
    // has to be told, or it can stay on top of the page (W8.2).
    private void MarkFullScreen(bool on)
    {
        try
        {
            var taskbar = (ITaskbarList2)new TaskbarList();
            taskbar.HrInit();
            taskbar.MarkFullscreenWindow(_hwnd, on);
            Marshal.ReleaseComObject(taskbar);
        }
        catch (COMException)
        {
            // No taskbar (another shell, Explorer restarting): nothing to move out of the way.
        }
    }

    [ComImport, Guid("56FDF344-FD6D-11d0-958A-006097C9A090")]
    private class TaskbarList;

    [ComImport, Guid("602D4995-B13A-429b-A66E-1935E44F4317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface ITaskbarList2
    {
        void HrInit();
        void AddTab(nint hwnd);
        void DeleteTab(nint hwnd);
        void ActivateTab(nint hwnd);
        void SetActiveAlt(nint hwnd);
        void MarkFullscreenWindow(nint hwnd, [MarshalAs(UnmanagedType.Bool)] bool fullScreen);
    }

    private const int TopLine = 1;
    private const uint NoZOrder = 0x0004;
    private const uint FrameChanged = 0x0020;

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect
    {
        public int Left, Top, Right, Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WindowPlacement
    {
        public int Length, Flags, ShowCmd;
        public PointInt32 Min, Max;
        public Rect Normal;
    }

    [DllImport("user32.dll")]
    private static extern bool SetWindowPos(nint hwnd, nint after, int x, int y, int width, int height, uint flags);

    [DllImport("user32.dll")]
    private static extern bool GetWindowRect(nint hwnd, out Rect rect);

    [DllImport("user32.dll")]
    private static extern bool GetClientRect(nint hwnd, out Rect rect);

    [DllImport("user32.dll")]
    private static extern bool ClientToScreen(nint hwnd, ref PointInt32 point);

    [DllImport("user32.dll")]
    private static extern bool IsIconic(nint hwnd);

    [DllImport("user32.dll")]
    private static extern bool GetWindowPlacement(nint hwnd, ref WindowPlacement placement);

    [DllImport("user32.dll")]
    private static extern bool SetWindowPlacement(nint hwnd, ref WindowPlacement placement);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(nint hwnd, int attribute, ref int value, int size);
}

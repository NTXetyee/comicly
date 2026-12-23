using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using Comicly.Views;
using Microsoft.UI.Input;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;

namespace Comicly.Services;

/// <summary>
/// App-wide smooth mouse-wheel scrolling and middle-click autoscroll (W33/W32 outside the reader).
/// WinUI's own wheel animation restarts on every notch and leaps ahead for a frame; here each notch
/// moves a target and the view eases towards it, once per screen refresh. A touchpad keeps the
/// system's scrolling. The reader has its own copy of both (tied to its strip layout) and opts out.
/// </summary>
public static class SmoothScroll
{
    private static readonly ConditionalWeakTable<ScrollViewer, Animator> Attached = new();
    private static Panel? _root;
    private static FrameworkElement? _marker;

    /// <summary>Hooks the window: wheel and middle button on everything under <paramref name="root"/>.</summary>
    public static void Initialize(Panel root, FrameworkElement marker)
    {
        _root = root;
        _marker = marker;
        // Finds scroll viewers as the wheel reaches them; pages also attach theirs on load.
        root.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler(OnRootWheel), handledEventsToo: true);
        root.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler(OnRootPressed), handledEventsToo: true);
        root.AddHandler(UIElement.PointerReleasedEvent, new PointerEventHandler(OnRootReleased), handledEventsToo: true);
        root.AddHandler(UIElement.PointerMovedEvent, new PointerEventHandler(OnRootMoved), handledEventsToo: true);
        root.PointerCaptureLost += (_, _) =>
        {
            if (_auto is not null && _autoMoved)
            {
                StopAuto();
            }
        };
    }

    /// <summary>Attaches every scroll viewer under <paramref name="tree"/> (a page that just loaded).</summary>
    public static void AttachAll(DependencyObject tree)
    {
        var queue = new Queue<DependencyObject>([tree]);
        while (queue.Count > 0)
        {
            var node = queue.Dequeue();
            if (node is ScrollViewer sv)
            {
                Attach(sv);
            }
            for (var i = 0; i < VisualTreeHelper.GetChildrenCount(node); i++)
            {
                queue.Enqueue(VisualTreeHelper.GetChild(node, i));
            }
        }
    }

    private static void Attach(ScrollViewer sv)
    {
        if (Attached.TryGetValue(sv, out _) || IsInReader(sv) || sv.Content is not UIElement content)
        {
            return;
        }
        var animator = new Animator(sv);
        Attached.Add(sv, animator);
        // The content sees the wheel before its ScrollViewer does; handling it there stops the built-in scroll.
        content.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler(animator.OnWheel), handledEventsToo: false);
        sv.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler((_, _) => animator.Stop()), handledEventsToo: true);
        sv.Unloaded += (_, _) => animator.Stop();
    }

    private static bool IsInReader(DependencyObject element)
    {
        for (var e = element; e is not null; e = VisualTreeHelper.GetParent(e))
        {
            if (e is ReaderPage)
            {
                return true;
            }
        }
        return false;
    }

    private static ScrollViewer? ScrollerAt(DependencyObject? source, bool vertical)
    {
        for (var e = source; e is not null; e = VisualTreeHelper.GetParent(e))
        {
            if (e is ScrollViewer sv && (vertical
                ? sv.ScrollableHeight > 0 && sv.VerticalScrollMode != ScrollMode.Disabled
                : sv.ScrollableHeight > 0 || sv.ScrollableWidth > 0))
            {
                return sv;
            }
        }
        return null;
    }

    private static void OnRootWheel(object sender, PointerRoutedEventArgs e)
    {
        if (!e.Handled && ScrollerAt(e.OriginalSource as DependencyObject, vertical: true) is { } sv)
        {
            Attach(sv); // From the next notch on.
        }
    }

    /// <summary>Lines per notch from Windows' mouse settings (3 by default; 0 or less means a screen).</summary>
    public static int WheelLines() =>
        SystemParametersInfo(0x0068, 0, out var lines, 0) ? (lines == uint.MaxValue ? -1 : (int)lines) : 3;

    [DllImport("user32.dll")]
    private static extern bool SystemParametersInfo(uint action, uint param, out uint value, uint winIni);

    /// <summary>Whether a wheel event is a mouse notch (a touchpad sends uneven deltas and keeps the system's scrolling).</summary>
    public static bool IsMouseNotch(PointerPoint point) =>
        point.PointerDeviceType == PointerDeviceType.Mouse && !point.Properties.IsHorizontalMouseWheel
        && point.Properties.MouseWheelDelta != 0 && point.Properties.MouseWheelDelta % 120 == 0;

    /// <summary>Autoscroll speed in pixels per second for a pointer this far from the anchor: a curve,
    /// fine near the anchor and fast further out (about 0.6k px/s at 50, 2k at 100, 13k at 300).</summary>
    public static double AutoSpeed(double distance)
    {
        const double deadZone = 10;
        var d = Math.Abs(distance) - deadZone;
        return d <= 0 ? 0 : Math.Sign(distance) * Math.Min(5 * d + 0.12 * d * d, 40000);
    }

    private sealed class Animator(ScrollViewer sv)
    {
        private const double Ease = 0.09; // seconds
        private readonly System.Diagnostics.Stopwatch _clock = new();
        private bool _active;
        private double _pos;
        private double _target;

        public void OnWheel(object sender, PointerRoutedEventArgs e)
        {
            var point = e.GetCurrentPoint(sv);
            if (e.KeyModifiers != Windows.System.VirtualKeyModifiers.None || !IsMouseNotch(point)
                || sv.VerticalScrollMode == ScrollMode.Disabled || sv.ScrollableHeight <= 0)
            {
                return;
            }
            var delta = point.Properties.MouseWheelDelta;
            // At an end already: let an outer scroller have it.
            if (!_active && (delta > 0 ? sv.VerticalOffset <= 0 : sv.VerticalOffset >= sv.ScrollableHeight))
            {
                return;
            }
            e.Handled = true;
            if (!_active)
            {
                _pos = _target = sv.VerticalOffset;
                _active = true;
                _clock.Restart();
                CompositionTarget.Rendering += OnFrame;
            }
            var lines = WheelLines();
            var step = lines <= 0 ? sv.ViewportHeight * 0.85 : lines * 48.0;
            _target = Math.Clamp(_target - delta / 120.0 * step, 0, sv.ScrollableHeight);
        }

        private void OnFrame(object? sender, object e)
        {
            var dt = Math.Min(_clock.Elapsed.TotalSeconds, 0.05);
            _clock.Restart();
            _target = Math.Clamp(_target, 0, sv.ScrollableHeight);
            var remaining = _target - _pos;
            if (Math.Abs(remaining) < 0.5)
            {
                sv.ChangeView(null, _target, null, disableAnimation: true);
                Stop();
                return;
            }
            _pos += remaining * (1 - Math.Exp(-dt / Ease));
            sv.ChangeView(null, _pos, null, disableAnimation: true);
        }

        public void Stop()
        {
            if (_active)
            {
                _active = false;
                CompositionTarget.Rendering -= OnFrame;
            }
        }
    }

    // Middle-click autoscroll: hold the wheel and move, or click it once and move; any click ends a
    // click-started one. Speed grows with the distance from where it was pressed.
    private static ScrollViewer? _auto;
    private static bool _autoMoved;
    private static Point _autoAnchor;
    private static Point _autoPointer;
    private static DateTimeOffset _autoStarted;
    private static double _autoX;
    private static double _autoY;
    private static readonly System.Diagnostics.Stopwatch AutoClock = new();

    private static void OnRootPressed(object sender, PointerRoutedEventArgs e)
    {
        if (_root is null)
        {
            return;
        }
        var point = e.GetCurrentPoint(_root);
        if (_auto is not null)
        {
            StopAuto();
            e.Handled = true;
            return;
        }
        if (!point.Properties.IsMiddleButtonPressed || IsInReader((DependencyObject)e.OriginalSource)
            || ScrollerAt(e.OriginalSource as DependencyObject, vertical: false) is not { } sv)
        {
            return;
        }
        e.Handled = true;
        _auto = sv;
        if (Attached.TryGetValue(sv, out var animator))
        {
            animator.Stop();
        }
        _autoMoved = false;
        _autoAnchor = _autoPointer = point.Position;
        _autoStarted = DateTimeOffset.UtcNow;
        _autoX = sv.HorizontalOffset;
        _autoY = sv.VerticalOffset;
        if (_marker is not null)
        {
            _marker.Margin = new Thickness(point.Position.X - 16, point.Position.Y - 16, 0, 0);
            _marker.Visibility = Visibility.Visible;
        }
        _root.CapturePointer(e.Pointer);
        AutoClock.Restart();
        CompositionTarget.Rendering += OnAutoFrame;
    }

    private static void OnRootMoved(object sender, PointerRoutedEventArgs e)
    {
        if (_auto is null || _root is null)
        {
            return;
        }
        _autoPointer = e.GetCurrentPoint(_root).Position;
        if (Math.Abs(_autoPointer.X - _autoAnchor.X) > 8 || Math.Abs(_autoPointer.Y - _autoAnchor.Y) > 8)
        {
            _autoMoved = true;
        }
    }

    private static void OnRootReleased(object sender, PointerRoutedEventArgs e)
    {
        if (_auto is null || _root is null
            || e.GetCurrentPoint(_root).Properties.PointerUpdateKind != PointerUpdateKind.MiddleButtonReleased)
        {
            return;
        }
        // Held and moved: stop on release. A quick click keeps scrolling until the next click.
        if (_autoMoved || DateTimeOffset.UtcNow - _autoStarted > TimeSpan.FromMilliseconds(400))
        {
            StopAuto();
        }
    }

    private static void OnAutoFrame(object? sender, object e)
    {
        if (_auto is not { } sv)
        {
            return;
        }
        if (sv.XamlRoot is null)
        {
            StopAuto(); // The page went away.
            return;
        }
        var dt = Math.Min(AutoClock.Elapsed.TotalSeconds, 0.05);
        AutoClock.Restart();
        var vx = sv.ScrollableWidth > 0 ? AutoSpeed(_autoPointer.X - _autoAnchor.X) : 0;
        var vy = sv.ScrollableHeight > 0 ? AutoSpeed(_autoPointer.Y - _autoAnchor.Y) : 0;
        if (vx == 0 && vy == 0)
        {
            _autoX = sv.HorizontalOffset;
            _autoY = sv.VerticalOffset;
            return;
        }
        _autoX = Math.Clamp(_autoX + vx * dt, 0, sv.ScrollableWidth);
        _autoY = Math.Clamp(_autoY + vy * dt, 0, sv.ScrollableHeight);
        sv.ChangeView(_autoX, _autoY, null, disableAnimation: true);
    }

    private static void StopAuto()
    {
        if (_auto is null)
        {
            return;
        }
        _auto = null;
        CompositionTarget.Rendering -= OnAutoFrame;
        if (_marker is not null)
        {
            _marker.Visibility = Visibility.Collapsed;
        }
        _root?.ReleasePointerCaptures();
    }
}

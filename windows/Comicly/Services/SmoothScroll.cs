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
/// system's scrolling.
///
/// W9.1: every ScrollViewer gets it by itself. Styles.xaml's style for all of them sets
/// <see cref="OnProperty"/>, also inside lists, dialogs, menus and drop-down lists, whenever they are
/// made. The reader's two page viewers turn it off: they have their own.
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
        if (InputLog.On)
        {
            root.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler(LogWheel), handledEventsToo: true);
        }
        root.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler((_, _) => ScreenRate.Hold()), handledEventsToo: true);
        root.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler(OnRootPressed), handledEventsToo: true);
        root.AddHandler(UIElement.PointerReleasedEvent, new PointerEventHandler(OnRootReleased), handledEventsToo: true);
        root.AddHandler(UIElement.PointerMovedEvent, new PointerEventHandler(OnRootMoved), handledEventsToo: true);
        root.PointerCaptureLost += (_, _) =>
        {
            if (_auto is not null && _autoMoved)
            {
                StopAuto();
                SetShield(false);
            }
        };
    }

    public static readonly DependencyProperty OnProperty = DependencyProperty.RegisterAttached(
        "On", typeof(bool), typeof(SmoothScroll), new PropertyMetadata(false, (d, e) =>
        {
            if (d is ScrollViewer sv && (bool)e.NewValue)
            {
                sv.Loaded += (_, _) => Attach(sv);
                if (sv.IsLoaded)
                {
                    Attach(sv);
                }
            }
        }));

    public static bool GetOn(DependencyObject o) => (bool)o.GetValue(OnProperty);

    public static void SetOn(DependencyObject o, bool value) => o.SetValue(OnProperty, value);

    private static void Attach(ScrollViewer sv)
    {
        // The template's root, not the content: the wheel works over the padding beside the content too
        // (W8.6). It gets the wheel before the viewer does; handling it there stops the built-in scroll.
        if (!GetOn(sv) || Attached.TryGetValue(sv, out _))
        {
            return;
        }
        if (VisualTreeHelper.GetChildrenCount(sv) == 0 || VisualTreeHelper.GetChild(sv, 0) is not UIElement inside)
        {
            // Hidden until it has something to show: its template comes with its first size.
            void OnSized(object sender, SizeChangedEventArgs e)
            {
                sv.SizeChanged -= OnSized;
                Attach(sv);
            }
            sv.SizeChanged += OnSized;
            return;
        }
        var animator = new Animator(sv);
        Attached.Add(sv, animator);
        inside.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler(animator.OnWheel), handledEventsToo: false);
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

    private static long _smoothAt;

    /// <summary>Diagnostic: which wheel notches WinUI's own scrolling took.</summary>
    private static void LogWheel(object sender, PointerRoutedEventArgs e)
    {
        var page = "?";
        for (var o = e.OriginalSource as DependencyObject; o is not null; o = VisualTreeHelper.GetParent(o))
        {
            if (o is Page or NavigationView)
            {
                page = o.GetType().Name;
                break;
            }
        }
        var how = Environment.TickCount64 - _smoothAt < 5 ? "SMOOTH" : e.Handled ? "ROUGH" : "nothing scrolls";
        InputLog.Write($"WHEEL {how} on {page} over {e.OriginalSource?.GetType().Name}");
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
        private bool _sideways;
        private double _pos;
        private double _target;
        private int _frames;
        private double _worst;
        private int _long;

        private double Offset => _sideways ? sv.HorizontalOffset : sv.VerticalOffset;

        private double End => _sideways ? sv.ScrollableWidth : sv.ScrollableHeight;

        public void OnWheel(object sender, PointerRoutedEventArgs e)
        {
            var point = e.GetCurrentPoint(sv);
            if (e.KeyModifiers != Windows.System.VirtualKeyModifiers.None || !IsMouseNotch(point))
            {
                Stop(); // Zoom, or the touchpad's own scrolling.
                return;
            }
            if (sv.ScrollableHeight > 0 && sv.ViewportHeight < sv.ActualHeight / 4)
            {
                return; // Counts in items, not pixels (WinUI's own drop-down panel): nothing in between to ease through.
            }
            var down = sv.VerticalScrollMode != ScrollMode.Disabled && sv.ScrollableHeight > 0;
            // A row that only goes sideways scrolls sideways.
            var sideways = !down && sv.HorizontalScrollMode != ScrollMode.Disabled && sv.ScrollableWidth > 0;
            if (!down && !sideways)
            {
                return;
            }
            if (sideways != _sideways)
            {
                Stop();
                _sideways = sideways;
            }
            var delta = point.Properties.MouseWheelDelta;
            // At an end already: let an outer scroller have it.
            if (!_active && (delta > 0 ? Offset <= 0 : Offset >= End))
            {
                return;
            }
            e.Handled = true;
            _smoothAt = Environment.TickCount64;
            if (!_active)
            {
                _pos = _target = Offset;
                _active = true;
                (_frames, _worst, _long) = (0, 0, 0);
                _clock.Restart();
                CompositionTarget.Rendering += OnFrame;
            }
            var lines = WheelLines();
            var step = lines <= 0 ? (_sideways ? sv.ViewportWidth : sv.ViewportHeight) * 0.85 : lines * 48.0;
            _target = Math.Clamp(_target - delta / 120.0 * step, 0, End);
        }

        private void OnFrame(object? sender, object e)
        {
            ScreenRate.Hold();
            var gap = _clock.Elapsed.TotalSeconds;
            _clock.Restart();
            _frames++;
            _worst = Math.Max(_worst, gap);
            _long += gap > 0.020 ? 1 : 0;
            _target = Math.Clamp(_target, 0, End);
            var remaining = _target - _pos;
            if (Math.Abs(remaining) < 0.5)
            {
                MoveTo(_target);
                Stop();
                return;
            }
            _pos += remaining * (1 - Math.Exp(-Math.Min(gap, 0.05) / Ease));
            MoveTo(_pos);
        }

        private void MoveTo(double offset) =>
            sv.ChangeView(_sideways ? offset : null, _sideways ? null : offset, null, disableAnimation: true);

        public void Stop()
        {
            if (_active)
            {
                _active = false;
                CompositionTarget.Rendering -= OnFrame;
                InputLog.Write($"SMOOTH {(_sideways ? "sideways" : "down")} to {_pos:F0} of {End:F0}, {_frames} frames, {_long} over 20 ms, longest {_worst * 1000:F0} ms, GCs so far {GC.CollectionCount(2)}");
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

    // Lies over the window while it scrolls by itself, until the click that ends it is over: that click
    // would otherwise also open the cover or press the button under it.
    private static readonly Border Shield = new() { Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent) };

    private static void SetShield(bool on)
    {
        if (_root is null || _root.Children.Contains(Shield) == on)
        {
            return;
        }
        if (on)
        {
            Grid.SetRowSpan(Shield, 100);
            Grid.SetColumnSpan(Shield, 100);
            _root.Children.Add(Shield);
        }
        else
        {
            _root.Children.Remove(Shield);
        }
    }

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
        SetShield(true);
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
        if (_auto is null)
        {
            SetShield(false);
            return;
        }
        if (_root is null || e.GetCurrentPoint(_root).Properties.PointerUpdateKind != PointerUpdateKind.MiddleButtonReleased)
        {
            return;
        }
        // Held and moved: stop on release. A quick click keeps scrolling until the next click.
        if (_autoMoved || DateTimeOffset.UtcNow - _autoStarted > TimeSpan.FromMilliseconds(400))
        {
            StopAuto();
            SetShield(false);
        }
    }

    private static void OnAutoFrame(object? sender, object e)
    {
        ScreenRate.Hold();
        if (_auto is not { } sv)
        {
            return;
        }
        if (sv.XamlRoot is null)
        {
            StopAuto(); // The page went away.
            SetShield(false);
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

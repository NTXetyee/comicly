using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Comicly.Views;

/// <summary>
/// The strip modes (vertical, long strip). <see cref="GpuStrip"/> draws the pages and owns the motion;
/// WinUI's ScrollViewer lies over it, transparent, with what isn't a picture: text pages, placeholders,
/// "Try again", the end of the chapter, the scroll bar and the names screen readers use.
///
/// Whoever moves the strip leads. The wheel, zoom, autoscroll, panning and jumps go to the renderer and
/// the viewer follows it (<see cref="Follow"/>); a touchpad, touch and the scroll bar move the viewer
/// and the renderer follows that (<see cref="OnStripViewChanged"/>).
/// </summary>
public sealed partial class ReaderPage
{
    private sealed class StripPage
    {
        public bool Asked, Shown, Failed;
        public bool UpscaleAsked, Upscaled;
        public long Bytes, UpscaledBytes;
    }

    private GpuStrip? _gpu;
    private bool _gpuStarting;
    private bool _left;
    private readonly Dictionary<int, StripPage> _stripPages = [];

    // Chapters reuse page numbers: a page decoded for the last one is told apart by this.
    private uint _stripChapter;

    /// <summary>What the pages in the renderer may take, unless those on screen and the next need more.</summary>
    private const long StripBudget = 500L * 1024 * 1024;

    /// <summary>A page in the renderer, with the smaller copies it draws from.</summary>
    private static long StripBytes(int width, int height) => 4L * width * height * 4 / 3;

    private ulong StripKey(int index) => ((ulong)_stripChapter << 32) | (uint)index;

    private void InitStrip()
    {
        PageList.ElementPrepared += (_, e) => UpdateStripCell(e.Index);
        StripLayout.ImageHeight = StripImageHeight;
        StripSurface.SizeChanged += (_, _) => SizeStripSurface();
        StripSurface.CompositionScaleChanged += (_, _) => SizeStripSurface();
        StripContent.SizeChanged += (_, _) => OnStripLayoutChanged();
        PageList.SizeChanged += (_, _) => OnStripLayoutChanged();
        Strip.SizeChanged += (_, _) => FitStripToWindow();
        Strip.DirectManipulationCompleted += (_, _) => OnStripGestureEnded();
    }

    /// <summary>Starts the renderer for a strip mode, or ends it (and frees its pages) for a paged one.</summary>
    private async void StartOrStopStrip()
    {
        _pageUpscaler.PagePixels = ViewModel.IsStrip ? OnUpscaledPixels : null;
        if (!ViewModel.IsStrip || _left)
        {
            StopStrip();
            return;
        }
        if (_gpu is not null || _gpuStarting)
        {
            return;
        }
        _gpuStarting = true;
        var gpu = await Task.Run(GpuStrip.TryCreate);
        _gpuStarting = false;
        if (gpu is null)
        {
            CrashLog.Note("The strip's renderer didn't start.");
            return;
        }
        if (_left || !ViewModel.IsStrip)
        {
            gpu.Dispose();
            return;
        }
        gpu.Happened += (from, what, key, upscaled, a, b) =>
            DispatcherQueue.TryEnqueue(() => OnStripEvent(from, what, key, upscaled, a, b));
        gpu.Attach(StripSurface);
        _gpu = gpu;
        InputLog.Write($"strip renderer ready, software={gpu.Software}");
        SizeStripSurface();
        ColorStrip();
        PlaceStripPages(0);
        gpu.Jump(Strip.HorizontalOffset, Strip.VerticalOffset, Strip.ZoomFactor);
        LoadStripPages();
        ScheduleUpscale();
    }

    private void StopStrip()
    {
        EndFollow();
        EndLed();
        _gpu?.Dispose();
        _gpu = null;
        _stripPages.Clear();
    }

    private void OnStripEvent(GpuStrip from, GpuStrip.Event what, ulong key, bool upscaled, int width, int height)
    {
        if (from != _gpu)
        {
            return;
        }
        if (what == GpuStrip.Event.Lost)
        {
            CrashLog.Note("The graphics card was reset; the strip starts again.");
            StopStrip();
            StartOrStopStrip();
            return;
        }
        var index = (int)(uint)key;
        if (key >> 32 != _stripChapter || !_stripPages.TryGetValue(index, out var page))
        {
            return;
        }
        if (what == GpuStrip.Event.Failed)
        {
            if (upscaled)
            {
                page.UpscaleAsked = false; // Its original stays.
            }
            else
            {
                FailStripPage(index, page);
            }
            return;
        }
        if (upscaled)
        {
            (page.Upscaled, page.UpscaledBytes) = (true, StripBytes(width, height));
            InputLog.Write($"upscaled shown {index}");
            UpdateUpscaleStatus();
        }
        else
        {
            (page.Shown, page.Failed, page.Bytes) = (true, false, StripBytes(width, height));
            SetStripAspect(index, (double)height / width);
            UpdateStripCell(index);
        }
        TrimStripPages();
    }

    // Where the pages are ------------------------------------------------------------------------

    // Heights come from each page's proportions, known once it has loaded (W33).
    private readonly Dictionary<int, double> _aspect = [];

    // Pages not loaded yet use the first loaded page's proportions, fixed for the chapter, so a page
    // loading never changes the estimate of the others (a running average moved pages above the view).
    private double? _estimatedAspect;

    private double? StripImageHeight(int index, double width)
    {
        if (ViewModel is null || index >= ViewModel.Pages.Count || ViewModel.Pages[index].IsText)
        {
            return null;
        }
        var aspect = _aspect.TryGetValue(index, out var known) ? known : _estimatedAspect ?? 1.4;
        return width * aspect;
    }

    private void SetStripAspect(int index, double aspect)
    {
        if (_aspect.TryGetValue(index, out var old) && Math.Abs(old - aspect) <= 0.0001)
        {
            return;
        }
        // Pages above the view may grow or shrink, now or with the first estimate: the view stays on its page.
        var (_, top, zoom, _) = StripPosition();
        var (anchor, _) = VisibleStripPages();
        var before = StripLayout.TopOf(anchor);
        var above = anchor > index && top > 0;
        _aspect[index] = aspect;
        if (_estimatedAspect is null)
        {
            _estimatedAspect = aspect;
            above = anchor > 0 && top > 0;
        }
        StripLayout.Refresh();
        var shift = above ? (StripLayout.TopOf(anchor) - before) * zoom : 0;
        PlaceStripPages(shift);
        _panOrigin.Y += shift; // A drag goes on from there, instead of pulling the view back.
        if (above)
        {
            Follow(); // During a gesture too: the viewer catches up in a few frames, and the gesture goes on.
        }
    }

    /// <summary>Widest a page gets in the strip.</summary>
    private const double StripWidth = 900;

    /// <summary>In a window narrower than the pages they shrink to fit it, and the view stays where it was in its page.</summary>
    private void FitStripToWindow()
    {
        var width = Math.Min(StripWidth, Strip.ActualWidth);
        if (width <= 0 || width == StripContent.MaxWidth)
        {
            return;
        }
        var (_, y, zoom, _) = StripPosition();
        var page = StripLayout.IndexAt(y / zoom);
        var into = page < 0 ? 0 : (y / zoom - StripLayout.TopOf(page)) / Math.Max(1, StripLayout.TopOf(page + 1) - StripLayout.TopOf(page));
        StripContent.MaxWidth = width;
        Strip.UpdateLayout();
        PlaceStripPages(0);
        if (page >= 0 && y > 0)
        {
            var top = StripLayout.TopOf(page);
            MoveStrip(null, (top + into * (StripLayout.TopOf(page + 1) - top)) * zoom);
        }
    }

    private void SizeStripSurface() =>
        _gpu?.Resize(StripSurface.ActualWidth, StripSurface.ActualHeight, StripSurface.CompositionScaleX);

    private void ColorStrip()
    {
        if (Root.Background is SolidColorBrush brush)
        {
            _gpu?.SetBackground(brush.Color);
        }
    }

    private void OnStripLayoutChanged()
    {
        PlaceStripPages(0);
        LoadStripPages();
    }

    private void PlaceStripPages(double shift)
    {
        if (_gpu is null || ViewModel is null)
        {
            return;
        }
        var width = StripContent.ActualWidth;
        var (tops, total) = StripLayout.Tops(ViewModel.Pages.Count, width);
        var pages = ViewModel.Pages.Where(r => !r.IsText)
            .Select(r => new GpuStrip.Page(StripKey(r.Index), tops[r.Index], StripImageHeight(r.Index, width) ?? 0)).ToArray();
        // What follows the pages: the end of the chapter.
        var rest = Math.Max(0, StripContent.ActualHeight - PageList.ActualHeight);
        _gpu.SetPages(pages, width, total + rest, shift);
    }

    private (double X, double Y, double Zoom, bool Moving) StripPosition() =>
        _gpu?.Position() ?? (Strip.HorizontalOffset, Strip.VerticalOffset, Strip.ZoomFactor, false);

    private (int First, int Last) VisibleStripPages()
    {
        var (_, y, zoom, _) = StripPosition();
        var first = StripLayout.IndexAt(y / zoom);
        var last = StripLayout.IndexAt((y + Strip.ViewportHeight) / zoom);
        return (Math.Max(0, first), Math.Max(0, last));
    }

    // Loading pages ------------------------------------------------------------------------------

    /// <summary>Has the renderer load the pages in view, then those around it, and drop the far ones.</summary>
    private void LoadStripPages()
    {
        if (_gpu is null || !ViewModel.IsStrip || ViewModel.Pages.Count == 0 || ViewModel.PendingScrollPage >= 0)
        {
            return;
        }
        var (first, last) = VisibleStripPages();
        var count = ViewModel.Pages.Count;
        for (var i = first; i <= last; i++)
        {
            LoadStripPage(i, visible: true);
        }
        for (var i = 1; i <= 4; i++)
        {
            if (last + i < count)
            {
                LoadStripPage(last + i, visible: false);
            }
            if (i <= 2 && first - i >= 0)
            {
                LoadStripPage(first - i, visible: false);
            }
        }
        foreach (var far in _stripPages.Keys.Where(i => i < first - 4 || i > last + 6).ToList())
        {
            _gpu.Drop(StripKey(far), upscaled: false);
            _gpu.Drop(StripKey(far), upscaled: true);
            _stripPages.Remove(far);
        }
        TrimStripPages();
    }

    /// <summary>Large upscaled pages: the furthest go first when they take too much memory.</summary>
    private void TrimStripPages()
    {
        var total = _stripPages.Values.Sum(p => p.Bytes + p.UpscaledBytes);
        if (_gpu is null || total <= StripBudget)
        {
            return;
        }
        var (first, last) = VisibleStripPages();
        foreach (var (index, page) in _stripPages.Where(p => p.Value.Upscaled && (p.Key < first || p.Key > last + 1))
            .OrderByDescending(p => p.Key < first ? 2 * (first - p.Key) : p.Key - last).ToList())
        {
            if (total <= StripBudget)
            {
                return;
            }
            _gpu.Drop(StripKey(index), upscaled: true);
            total -= page.UpscaledBytes;
            (page.Upscaled, page.UpscaleAsked, page.UpscaledBytes) = (false, false, 0);
        }
    }

    private async void LoadStripPage(int index, bool visible)
    {
        var row = ViewModel.Pages[index];
        if (row.IsText || row.ImageUrl is not { } url || (_stripPages.TryGetValue(index, out var known) && known.Asked))
        {
            return;
        }
        var page = _stripPages[index] = known ?? new StripPage();
        page.Asked = true;
        var chapter = _stripChapter;
        var bytes = await ShownBytesAsync(url, row.Headers);
        // Scrolled away, or another chapter, meanwhile.
        if (_gpu is null || chapter != _stripChapter || !_stripPages.TryGetValue(index, out var now) || now != page)
        {
            return;
        }
        if (bytes is null)
        {
            FailStripPage(index, page);
            return;
        }
        _gpu.Load(StripKey(index), upscaled: false, first: visible, bytes);
    }

    private void FailStripPage(int index, StripPage page)
    {
        _gpu?.Drop(StripKey(index), upscaled: false);
        (page.Shown, page.Failed, page.Bytes) = (false, true, 0);
        UpdateStripCell(index);
    }

    /// <summary>A realized cell shows its placeholder, the retry button, or nothing over the page.</summary>
    private void UpdateStripCell(int index)
    {
        if (PageList.TryGetElement(index) is not Panel cell || index >= ViewModel.Pages.Count)
        {
            return;
        }
        var text = ViewModel.Pages[index].IsText;
        var page = _stripPages.GetValueOrDefault(index);
        foreach (var part in cell.Children.OfType<FrameworkElement>())
        {
            var show = part.Name switch
            {
                "PagePlaceholder" => !text && page is not { Shown: true } and not { Failed: true },
                "PageFailed" => !text && page is { Failed: true },
                _ => part.Visibility == Visibility.Visible,
            };
            part.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private void OnRetryStripPageClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Parent: FrameworkElement { Parent: Panel cell } } && PageList.GetElementIndex(cell) is >= 0 and var index)
        {
            ReloadStripPage(index);
        }
    }

    /// <summary>From the network again; the page stays as it is until the new one is there.</summary>
    private void ReloadStripPage(int index)
    {
        if (ViewModel.Pages[index].ImageUrl is { } url)
        {
            ImageLoader.EvictPage(url);
        }
        if (_stripPages.TryGetValue(index, out var page))
        {
            (page.Asked, page.Failed) = (false, false);
            UpdateStripCell(index);
        }
        LoadStripPage(index, visible: true);
    }

    /// <summary>The same chapter's pages, loaded another way (crop borders): back to the page in view.</summary>
    private void ReloadStrip()
    {
        var page = _gpu is null ? -1 : VisibleStripPages().First;
        OnStripChapterChanged();
        _placedChapter = _stripChapter;
        StripLayout.Refresh();
        if (page >= 0)
        {
            ScrollStripTo(page);
        }
        for (var i = 0; i < ViewModel.Pages.Count; i++)
        {
            UpdateStripCell(i);
        }
        LoadStripPages();
    }

    private void OnStripChapterChanged()
    {
        _aspect.Clear();
        _estimatedAspect = null;
        _stripPages.Clear();
        _stripChapter++;
        _gpu?.Clear();
    }

    // Upscaled pages -----------------------------------------------------------------------------

    /// <summary>Straight from the upscaling process; its file, for the cache, follows.</summary>
    private void OnUpscaledPixels(string url, SharedPixels pixels)
    {
        using (pixels)
        {
            ShowUpscaledInStrip(url, (key, visible) => _gpu!.Load(key, upscaled: true, first: visible, pixels), again: true);
        }
    }

    private void OnUpscaledStripFile(string url, string path) => ShowUpscaledInStrip(url, (key, visible) =>
    {
        _gpu!.Load(key, upscaled: true, first: visible, path);
        return true;
    }, again: false);

    private void ShowUpscaledInStrip(string url, Func<ulong, bool, bool> load, bool again)
    {
        if (_gpu is null || !UpscaleActive)
        {
            return;
        }
        var (first, last) = VisibleStripPages();
        foreach (var row in ViewModel.Pages.Where(r => r.ImageUrl == url))
        {
            if (_stripPages.TryGetValue(row.Index, out var page) && (again || !page.UpscaleAsked))
            {
                page.UpscaleAsked = load(StripKey(row.Index), row.Index >= first && row.Index <= last);
            }
        }
    }

    /// <summary>Upscaling was turned off or changed: the originals show at once.</summary>
    private void DropUpscaledStripPages()
    {
        foreach (var (index, page) in _stripPages)
        {
            _gpu?.Drop(StripKey(index), upscaled: true);
            (page.Upscaled, page.UpscaleAsked, page.UpscaledBytes) = (false, false, 0);
        }
    }

    // Moving -------------------------------------------------------------------------------------

    private bool _following;
    private int _followFrames;

    /// <summary>Keeps the viewer on the renderer's position until both have come to rest there.</summary>
    private void Follow()
    {
        _followFrames = 0;
        if (!_following && _gpu is not null)
        {
            _following = true;
            CompositionTarget.Rendering += OnFollowFrame;
        }
    }

    private void EndFollow()
    {
        if (_following)
        {
            _following = false;
            CompositionTarget.Rendering -= OnFollowFrame;
            if (InputLog.On)
            {
                DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, LogStripRest);
            }
        }
    }

    /// <summary>Diagnostic: the drawn page and WinUI's cell over it must be in the same place.</summary>
    private void LogStripRest()
    {
        var (x, y, zoom, _) = StripPosition();
        var (first, last) = VisibleStripPages();
        var cells = string.Join(' ', Enumerable.Range(first, last - first + 1).Select(i => PageList.TryGetElement(i) is { } cell
            ? $"{i}:{cell.TransformToVisual(StripSurface).TransformPoint(default).Y - (StripLayout.TopOf(i) * zoom - y):F1}" : $"{i}:none"));
        InputLog.Write($"REST y={y:F1} x={x:F1} zoom={zoom:F3} viewer={Strip.VerticalOffset:F1},{Strip.HorizontalOffset:F1},{Strip.ZoomFactor:F3} page={ViewModel.CurrentPage} off by {cells} upscaled={string.Join(',', _stripPages.Where(p => p.Value.Upscaled).Select(p => p.Key))} of {string.Join(',', _stripPages.Keys)}");
    }

    private void OnFollowFrame(object? sender, object e)
    {
        if (_gpu is null)
        {
            EndFollow();
            return;
        }
        var (x, y, zoom, moving) = _gpu.Position();
        var there = Math.Abs(Strip.VerticalOffset - y) < 0.75 && Math.Abs(Strip.HorizontalOffset - x) < 0.75 && Math.Abs(Strip.ZoomFactor - zoom) < 0.001;
        if (!there)
        {
            Strip.ChangeView(x, y, (float)zoom, disableAnimation: true);
        }
        if (moving)
        {
            _followFrames = 0;
        }
        else if (there)
        {
            EndFollow();
        }
        else if (++_followFrames > 30)
        {
            // The viewer can't get there (its content is shorter than thought): it has the last word.
            EndFollow();
            _gpu.Jump(Strip.HorizontalOffset, Strip.VerticalOffset, Strip.ZoomFactor);
        }
    }

    /// <summary>Puts the strip somewhere at once.</summary>
    private void MoveStrip(double? x, double? y, double? zoom = null)
    {
        if (_gpu is null)
        {
            Strip.ChangeView(x, y, (float?)zoom, disableAnimation: true);
            return;
        }
        var now = _gpu.Position();
        _gpu.Jump(x ?? now.X, y ?? now.Y, zoom ?? now.Zoom);
        Follow();
        OnStripMoved();
    }

    /// <summary>
    /// A drag: the strip comes after the mouse, drawn once per screen refresh. Mice report 125 times a second, or 1000;
    /// putting the strip where each report says drew as many frames as the mouse had reports, whatever the screen shows.
    /// </summary>
    private void DragStrip(double x, double y)
    {
        if (_gpu is null)
        {
            Strip.ChangeView(x, y, null, disableAnimation: true);
            return;
        }
        _gpu.ComeAfter(x, y, _gpu.Position().Zoom);
        Follow();
        OnStripMoved();
    }

    // W33: each wheel notch moves the target; the view eases towards it, so a notch arriving mid-motion
    // just extends the same motion (no restart, no leap).
    private void WheelScroll(int delta)
    {
        var lines = SmoothScroll.WheelLines();
        var step = lines <= 0 ? Strip.ViewportHeight * 0.85 : lines * 48.0;
        _gpu!.ScrollBy(-delta / 120.0 * step);
        Follow();
    }

    /// <summary>The reader takes hold (a press, a touchpad): the strip stops where it is.</summary>
    private void StopWheelScroll()
    {
        if (_following && _gpu is not null)
        {
            _gpu.Stop();
            var (x, y, zoom, _) = _gpu.Position();
            Strip.ChangeView(x, y, (float)zoom, disableAnimation: true);
            EndFollow();
        }
    }

    /// <summary>The chapter the strip was last put in place for.</summary>
    private uint? _placedChapter;

    // Runs twice when a chapter opens (its pages arrive, the reader is ready). The second time, with nothing
    // pending any more, used to send a half-read chapter back to its first page.
    private async Task ScrollToPendingAsync()
    {
        var page = ViewModel.PendingScrollPage;
        var placed = _placedChapter == _stripChapter;
        _placedChapter = _stripChapter;
        if (page < 0)
        {
            if (!placed)
            {
                MoveStrip(0, 0, 1);
            }
            LoadStripPages();
            return;
        }
        await Task.Yield();
        ScrollStripTo(page);
        ViewModel.ScrolledToPending();
        LoadStripPages();
    }

    // The strip layout knows every page's position (W33), so jumps go straight there.
    private void ScrollStripTo(int page)
    {
        Strip.UpdateLayout();
        PlaceStripPages(0);
        var top = PageList.TransformToVisual(StripContent).TransformPoint(default).Y + StripLayout.TopOf(page);
        MoveStrip(null, top * StripPosition().Zoom);
    }

    /// <summary>One screen forward or back in the strip (clicks, Space, Page Up / Down).</summary>
    private void ScrollStripBy(int direction)
    {
        var by = direction * Strip.ViewportHeight * 0.85;
        if (_gpu is null)
        {
            Strip.ChangeView(null, Strip.VerticalOffset + by, null, disableAnimation: false);
            return;
        }
        _gpu.ScrollBy(by);
        Follow();
    }

    // While the viewer leads (a trackpad, a finger, the scroll bar): where it was last seen, and for how many frames.
    private bool _led;
    private int _ledFrames;
    private (double X, double Y, double Zoom) _ledTo;

    // The viewer itself goes further than this (ReaderPage.xaml), so its own limit isn't met: there it stretches like a
    // rubber band and reports that as scrolling.
    private const double StripMinZoom = 0.25, StripMaxZoom = 4;

    /// <summary>A pinch went past the limit: the strip stays where it was when it got there.</summary>
    private (double X, double Y, double Zoom)? _atLimit;

    /// <summary>Where the strip belongs for a place of the viewer.</summary>
    private (double X, double Y, double Zoom) WithinZoom((double X, double Y, double Zoom) before, (double X, double Y, double Zoom) at)
    {
        var limit = Math.Clamp(at.Zoom, StripMinZoom, StripMaxZoom);
        if (Math.Abs(limit - at.Zoom) < 0.0005)
        {
            _atLimit = null;
            return at;
        }
        // Place and zoom change together in a pinch, so the place at the limit lies between the last two frames.
        var part = Math.Abs(at.Zoom - before.Zoom) < 1e-9 ? 1 : Math.Clamp((limit - before.Zoom) / (at.Zoom - before.Zoom), 0, 1);
        return _atLimit ??= (before.X + (at.X - before.X) * part, before.Y + (at.Y - before.Y) * part, limit);
    }

    /// <summary>The fingers are off: the viewer comes back to the limit too.</summary>
    private void OnStripGestureEnded()
    {
        if (_atLimit is { } at)
        {
            _atLimit = null;
            EndLed();
            MoveStrip(at.X, at.Y, at.Zoom);
        }
    }

    /// <summary>
    /// W14: tells the renderer once per screen refresh where the viewer is. A pinch changes the zoom and the place in two
    /// steps, with an event for each: passing on the first drew every third frame with the new zoom in the old place.
    /// </summary>
    private void OnLedFrame(object? sender, object e)
    {
        if (_gpu is null || _following)
        {
            EndLed(); // The renderer leads now (the wheel, a drag, a jump).
            return;
        }
        var at = (X: Strip.HorizontalOffset, Y: Strip.VerticalOffset, Zoom: (double)Strip.ZoomFactor);
        if (at != _ledTo)
        {
            var (x, y, zoom) = WithinZoom(_ledTo, at);
            (_ledTo, _ledFrames) = (at, 0);
            _gpu.ComeAfter(x, y, zoom);
        }
        else if (++_ledFrames > 30)
        {
            EndLed();
            OnStripGestureEnded();
        }
    }

    private void EndLed()
    {
        if (_led)
        {
            _led = false;
            CompositionTarget.Rendering -= OnLedFrame;
        }
    }

    private void OnStripViewChanged(object? sender, ScrollViewerViewChangedEventArgs e)
    {
        if (!_following && !_led && _gpu is not null)
        {
            _led = true;
            _ledFrames = 0;
            var (x, y, zoom, _) = _gpu.Position();
            _ledTo = (x, y, zoom);
            CompositionTarget.Rendering += OnLedFrame;
        }
        OnStripMoved();
        if (!e.IsIntermediate && ViewModel?.IsStrip == true && ViewModel.Settings.ReaderHideBars && _barsVisible && !_pointerNearEdge)
        {
            HideBars();
        }
    }

    private (int First, int Last) _stripRange = (-1, -1);

    // The page on screen is the last one whose top is above the middle of the viewport; at the very
    // bottom it is the last page (which marks the chapter read).
    private async void OnStripMoved()
    {
        if (ViewModel is null || !ViewModel.IsStrip || ViewModel.Pages.Count == 0 || ViewModel.PendingScrollPage >= 0)
        {
            return;
        }
        var range = VisibleStripPages();
        if (range != _stripRange)
        {
            _stripRange = range;
            LoadStripPages();
            ScheduleUpscale();
        }
        int page;
        if (Strip.ScrollableHeight > 0 && Strip.VerticalOffset >= Strip.ScrollableHeight - 2)
        {
            page = ViewModel.Pages.Count - 1;
        }
        else
        {
            var (_, y, zoom, _) = StripPosition();
            page = Math.Clamp(StripLayout.IndexAt((y + Strip.ViewportHeight / 2) / zoom), 0, ViewModel.Pages.Count - 1);
        }
        if (page != ViewModel.CurrentPage)
        {
            await ViewModel.ReportPageAsync(page);
            Preload();
        }
    }
}

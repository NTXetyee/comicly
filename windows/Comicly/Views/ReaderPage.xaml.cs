using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.WindowsRuntime;
using Comicly.Core;
using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Input;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Microsoft.UI.Xaml.Navigation;
using Windows.ApplicationModel.DataTransfer;
using Windows.Foundation;
using Windows.Storage;
using Windows.Storage.Pickers;
using Windows.Storage.Streams;
using Windows.System;

namespace Comicly.Views;

/// <summary>
/// Reader (R1/R2/R5, chapter 10). The view model owns the position (spreads, end page, chapter
/// boundaries); this page draws it and turns input into page turns: keys, the wheel, clicks on
/// the left / right half (W16), a double click for full screen, Ctrl+wheel zoom (W14), right-drag pan (W15) and a right-click menu
/// (R7) when the right button didn't drag.
/// </summary>
public sealed partial class ReaderPage : Microsoft.UI.Xaml.Controls.Page
{
    public ReaderViewModel ViewModel { get; private set; } = null!;

    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _hideTimer;
    private bool _barsVisible = true;
    private bool _syncingSlider;

    public ReaderPage()
    {
        InitializeComponent();
        _hideTimer = DispatcherQueue.CreateTimer();
        _hideTimer.Interval = TimeSpan.FromSeconds(2.5);
        _hideTimer.IsRepeating = false;
        _hideTimer.Tick += (_, _) => HideBarsUnlessHovered();

        // Zoom and wheel scrolling happen here, before the ScrollViewer sees the wheel.
        CatchWheel(Paged);
        CatchWheel(Strip);
        // Right button: pan when dragged, the page menu when not. ScrollViewers mark presses handled.
        Root.AddHandler(PointerPressedEvent, new PointerEventHandler(OnRootPointerPressed), handledEventsToo: true);
        Root.AddHandler(PointerReleasedEvent, new PointerEventHandler(OnRootPointerReleased), handledEventsToo: true);
        Root.AddHandler(PointerMovedEvent, new PointerEventHandler(OnRootPointerDragged), handledEventsToo: true);
        Root.ContextRequested += OnContextRequested;
        Root.PointerCaptureLost += (_, _) =>
        {
            EndPan();
            if (_autoScroll && _autoMoved)
            {
                StopAutoScroll();
            }
        };
        Root.SizeChanged += (_, _) => LayoutPane();
        TopBar.OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(150) };
        BottomBar.OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(150) };
        TopBar.GotFocus += OnBarGotFocus;
        BottomBar.GotFocus += OnBarGotFocus;
        Paged.SizeChanged += (_, _) => OnPagedSizeChanged();
        Paged.ViewChanged += (_, e) => { if (!e.IsIntermediate) { _zoom.Remove(Paged); } };
        BuildModeTiles();
        InitStrip();
        if (InputLog.On)
        {
            Root.AddHandler(PointerPressedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("pressed", e, Root)), handledEventsToo: true);
            Root.AddHandler(PointerReleasedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("released", e, Root)), handledEventsToo: true);
            Root.AddHandler(PointerWheelChangedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("wheel", e, Root)), handledEventsToo: true);
            Paged.ViewChanging += (_, e) => InputLog.Write($"page at {System.Diagnostics.Stopwatch.GetTimestamp() * 1000.0 / System.Diagnostics.Stopwatch.Frequency:F2} {e.NextView.HorizontalOffset:F2} {e.NextView.VerticalOffset:F2}");
            Strip.ViewChanging += (_, e) => InputLog.Write($"strip changing next={e.NextView.VerticalOffset:F0} final={e.FinalView.VerticalOffset:F0} inertial={e.IsInertial}");
            Strip.ViewChanged += (_, e) => InputLog.Write($"strip changed off={Strip.VerticalOffset:F0} extent={Strip.ExtentHeight:F0} inter={e.IsIntermediate}");
            PageList.ElementPrepared += (_, e) =>
            {
                InputLog.Write($"prepared {e.Index} off={Strip.VerticalOffset:F0} extent={Strip.ExtentHeight:F0} h={((FrameworkElement)e.Element).ActualHeight:F0}");
            };
            PageList.ElementClearing += (_, e) => InputLog.Write($"clearing {PageList.GetElementIndex(e.Element)}");
            Root.AddHandler(PointerMovedEvent, new PointerEventHandler((_, e) =>
            {
                if (e.Pointer.PointerDeviceType != PointerDeviceType.Mouse || e.GetCurrentPoint(Root).Properties.IsRightButtonPressed)
                {
                    InputLog.Pointer("moved", e, Root);
                }
            }), handledEventsToo: true);
            Strip.DirectManipulationStarted += (_, _) => InputLog.Write("viewer's own gesture starts");
            Strip.DirectManipulationCompleted += (_, _) => InputLog.Write("viewer's own gesture ends");
            var lastSeen = "";
            var lastFrame = System.Diagnostics.Stopwatch.StartNew();
            var second = System.Diagnostics.Stopwatch.StartNew();
            var (frames, worst) = (0, 0.0);
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += (_, _) =>
            {
                var gap = lastFrame.Elapsed.TotalMilliseconds;
                lastFrame.Restart();
                var at = StripPosition();
                var seen = $"FRAME viewer={Strip.VerticalOffset:F1},{Strip.HorizontalOffset:F1},{Strip.ZoomFactor:F4} strip={at.Y:F1},{at.X:F1},{at.Zoom:F4} moving={at.Moving} follow={_following}";
                if (seen != lastSeen)
                {
                    InputLog.Write($"{seen} gap={gap:F1}");
                    lastSeen = seen;
                }
                frames++;
                worst = Math.Max(worst, gap);
                if (second.ElapsedMilliseconds >= 1000)
                {
                    InputLog.Write($"FPS {frames / second.Elapsed.TotalSeconds:F0} worst={worst:F0}ms full={App.MainWindow.IsFullScreen} bars={_barsVisible} wheel={_following} auto={_autoFrames} off={Strip.VerticalOffset:F0} size={Root.ActualWidth:F0}x{Root.ActualHeight:F0}");
                    (frames, worst) = (0, 0);
                    if (_gpu?.TakeStats() is { Frames: > 0 } g)
                    {
                        InputLog.Write($"STRIP frames={g.Frames} missed={g.Missed} worst={g.WorstMs:F1}ms refresh={g.RefreshMs:F2}ms pages={g.LoadedMb}MB y={StripPosition().Y:F1}");
                    }
                    second.Restart();
                }
                if (gap > 20)
                {
                    InputLog.Write($"UI frame gap {gap:F0} ms off={Strip.VerticalOffset:F0}");
                }
            };
        }
    }

    public Visibility NoNext(bool hasNext) => hasNext ? Visibility.Collapsed : Visibility.Visible;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel = new ReaderViewModel(App.Core, (ReaderRef)e.Parameter);
        ViewModel.Pages.CollectionChanged += (_, _) =>
        {
            if (ViewModel.Pages.Count == 0)
            {
                OnStripChapterChanged();
            }
        };
        ViewModel.PropertyChanged += OnViewModelChanged;
        ViewModel.Pages.CollectionChanged += (_, _) => SyncSlider();
        Bindings.Update();
        App.MainWindow.SetReaderMode(true);
        // W8.4: keys come from the whole window. On the page alone they were lost whenever focus was
        // outside it (after the title page closed, or a focused button disappeared).
        App.MainWindow.Content.PreviewKeyDown += OnPreviewKeyDown;
        await ViewModel.LoadAsync();
        await ViewModel.LoadUpscaleAsync();
        if (_left)
        {
            return; // Closed again before the chapter was there: nothing may start now (the screen would stay on).
        }
        _pageUpscaler.PageReady += OnUpscaledPageReady;
        StartOrStopStrip();
        Upscaler.Changed += OnUpscalerChanged;
        OnUpscaleChanged();
        ApplySettings();
        KeepScreenOn(ViewModel.Settings.ReaderKeepScreenOn);
        AfterChapterLoaded();
        ShowBars();
        var focused = Focus(FocusState.Programmatic);
        // A chapter that is there at once is ready before the page is on screen: it has no XamlRoot yet.
        InputLog.Write($"reader open, focus={focused} on={(XamlRoot is null ? "nothing yet" : FocusManager.GetFocusedElement(XamlRoot)?.GetType().Name)}");
    }

    private bool _completionAsked;

    // W5.5: going back from the last page of the last chapter asks first (the back stays on hold).
    protected override async void OnNavigatingFrom(NavigatingCancelEventArgs e)
    {
        base.OnNavigatingFrom(e);
        if (_completionAsked || e.NavigationMode != NavigationMode.Back || !ViewModel.MayAskCompleted)
        {
            return;
        }
        e.Cancel = true;
        _completionAsked = true;
        if (await ViewModel.CompletableTitleIdAsync() is { } titleId)
        {
            await AskMarkCompletedAsync(titleId);
        }
        App.MainWindow.GoBack();
    }

    private async Task AskMarkCompletedAsync(long titleId)
    {
        var theme = ((FrameworkElement)App.MainWindow.Content).ActualTheme;
        // B8: name the tracker only when one is signed in.
        string? tracker = null;
        try
        {
            if (await App.Core.GetTrackerAccountAsync(App.Core.Preferred) is not null)
            {
                tracker = App.Core.PreferredName;
            }
        }
        catch (Comicly.ViewModels.Models.CoreFailure)
        {
        }
        var ask = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.T("Mark as completed?"),
            Content = new TextBlock
            {
                Text = tracker is null
                    ? L.F($"That was the last page of {ViewModel.MangaTitle}. Mark every chapter read and move it to Completed?")
                    : L.F($"That was the last page of {ViewModel.MangaTitle}. Mark every chapter read, move it to Completed and update {tracker}?"),
                TextWrapping = TextWrapping.Wrap,
            },
            PrimaryButtonText = L.T("Yes"),
            SecondaryButtonText = L.T("Don't ask again"),
            CloseButtonText = L.T("No"),
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = theme,
        };
        switch (await ask.ShowAsync())
        {
            case ContentDialogResult.Primary:
                await ViewModel.MarkTitleCompletedAsync(titleId);
                break;
            case ContentDialogResult.Secondary:
                await ViewModel.StopAskingCompletedAsync();
                await new ContentDialog
                {
                    XamlRoot = XamlRoot,
                    Title = L.T("Won't ask again"),
                    Content = new TextBlock
                    {
                        Text = L.T("You can turn this back on in Settings › Reader › Ask to mark as completed."),
                        TextWrapping = TextWrapping.Wrap,
                    },
                    CloseButtonText = "OK",
                    DefaultButton = ContentDialogButton.Close,
                    RequestedTheme = theme,
                }.ShowAsync();
                break;
        }
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.MainWindow.Content.PreviewKeyDown -= OnPreviewKeyDown;
        _left = true;
        StopGlide();
        StopStrip();
        _ = ViewModel.FlushProgressAsync();
        _hideTimer.Stop();
        _pageUpscaler.Dispose();
        Upscaler.Changed -= OnUpscalerChanged;
        KeepScreenOn(false);
        App.MainWindow.SetReaderMode(false);
    }

    private void OnViewModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(ReaderViewModel.Settings):
                ApplySettings();
                break;
            case nameof(ReaderViewModel.Mode):
                StripLayout.Spacing = StripSpacing();
                SyncSlider();
                DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, AfterModeChanged);
                break;
            case nameof(ReaderViewModel.CanCrop): // Without another mode; with one, AfterModeChanged does it.
                DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, ApplyCrop);
                break;
            case nameof(ReaderViewModel.CurrentSpread):
                DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => _ = ShowSpreadAsync());
                SyncSlider();
                break;
            case nameof(ReaderViewModel.CurrentPage):
                SyncSlider();
                break;
            case nameof(ReaderViewModel.UpscaleOn):
            case nameof(ReaderViewModel.UpscaleScale):
            case nameof(ReaderViewModel.UpscaleModel):
                OnUpscaleChanged();
                break;
            case nameof(ReaderViewModel.IsLoading) when !ViewModel.IsLoading:
                // Runs after the view model has placed the new chapter's position.
                DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, AfterChapterLoaded);
                break;
        }
    }

    private void AfterChapterLoaded()
    {
        _decoded.Clear();
        ResetZoom();
        SyncSlider();
        if (ViewModel.IsPaged)
        {
            _ = ShowSpreadAsync();
        }
        else
        {
            _ = ScrollToPendingAsync();
        }
        Preload();
    }

    private void AfterModeChanged()
    {
        ResetZoom();
        ApplyCrop();
        StartOrStopStrip();
        if (ViewModel.IsPaged)
        {
            OnPagedSizeChanged();
            _ = ShowSpreadAsync();
        }
        else
        {
            _ = ScrollToPendingAsync();
        }
    }

    private void ApplySettings()
    {
        var s = ViewModel.Settings;
        Root.Background = (Brush)Application.Current.Resources[s.ReaderBackground switch
        {
            ReaderBackground.White => "ReaderBackgroundWhiteBrush",
            ReaderBackground.Gray => "ReaderBackgroundGrayBrush",
            _ => "ReaderBackgroundBlackBrush",
        }];
        // Bars and text follow the background, not the app theme.
        Root.RequestedTheme = s.ReaderBackground == ReaderBackground.White ? ElementTheme.Light : ElementTheme.Dark;
        ColorStrip();
        StripLayout.Spacing = StripSpacing();
        PlaceStripPages(0);
        ApplyCrop();
        if (!s.ReaderHideBars)
        {
            ShowBars();
        }
        OnPagedSizeChanged();
    }

    /// <summary>Vertical keeps gaps between pages; long strip only with Settings › Gaps.</summary>
    private double StripSpacing() =>
        ViewModel.Settings.ReaderStripGaps || ViewModel.Mode == ReadingMode.Vertical ? 12 : 0;

    // Crop borders -------------------------------------------------------------------------------

    private bool _cropped;

    /// <summary>Not in a webtoon's strip: its pictures are one long drawing, cut into pages of one width. A manga read as a strip has pages of its own.</summary>
    private bool CropWanted => ViewModel is not null && ViewModel.Settings.ReaderCropBorders && ViewModel.CanCrop;

    /// <summary>A page's bytes as the reader shows them.</summary>
    private async Task<byte[]?> ShownBytesAsync(string url, IReadOnlyDictionary<string, string> headers) =>
        _cropped ? (await CroppedPages.GetAsync(url, headers))?.Bytes : await ImageLoader.GetPageBytesAsync(url, headers);

    /// <summary>The setting or the mode changed: the pages on screen are loaded the other way, and the reader stays where it is.</summary>
    private void ApplyCrop()
    {
        if (CropWanted == _cropped)
        {
            return;
        }
        _cropped = CropWanted;
        _decoded.Clear();
        _decodedOrder.Clear();
        if (!ViewModel.IsPaged)
        {
            ReloadStrip();
        }
        OnUpscaleChanged();
        if (ViewModel.IsPaged)
        {
            _ = ShowSpreadAsync();
        }
    }

    // Paged modes: one spread at a time ----------------------------------------------------------

    private int _spreadGeneration;
    private readonly Dictionary<string, BitmapImage> _decoded = [];
    private readonly Queue<string> _decodedOrder = new();

    private async Task<BitmapImage?> BitmapAsync(ReaderPageRow row)
    {
        if (row.ImageUrl is not { } url)
        {
            return null;
        }
        if (_decoded.TryGetValue(url, out var cached))
        {
            return cached;
        }
        var cropped = _cropped;
        var bytes = await ShownBytesAsync(url, row.Headers);
        if (bytes is null)
        {
            return null;
        }
        var bitmap = await ImageLoader.DecodeAsync(bytes, 0);
        if (cropped != _cropped)
        {
            return await BitmapAsync(row); // Switched meanwhile.
        }
        if (_decoded.TryAdd(url, bitmap))
        {
            _decodedOrder.Enqueue(url);
            while (_decodedOrder.Count > 10 && _decodedOrder.TryDequeue(out var old))
            {
                _decoded.Remove(old);
            }
        }
        return bitmap;
    }

    private async Task ShowSpreadAsync()
    {
        var generation = ++_spreadGeneration;
        SpreadFailed.Visibility = Visibility.Collapsed;
        TextPage.Visibility = Visibility.Collapsed;
        if (!ViewModel.IsPaged || ViewModel.CurrentSpread is not { } spread || ViewModel.Pages.Count == 0)
        {
            LeftImage.Source = RightImage.Source = null;
            SpreadRing.IsActive = false;
            return;
        }
        ResetZoom();
        var first = ViewModel.Pages[spread.First];
        var second = spread.Second is { } s ? ViewModel.Pages[s] : null;
        if (first.IsText)
        {
            LeftImage.Source = RightImage.Source = null;
            TextPage.Text = first.Text;
            TextPage.Visibility = Visibility.Visible;
            return;
        }
        // Right to left puts the first page of a pair on the right.
        var (leftRow, rightRow) = second is null
            ? (first, (ReaderPageRow?)null)
            : ViewModel.IsRightToLeft ? (second, first) : (first, second);

        SpreadRing.IsActive = !(_decoded.ContainsKey(leftRow.ImageUrl ?? "") && (rightRow is null || _decoded.ContainsKey(rightRow.ImageUrl ?? "")));
        var leftTask = BitmapAsync(leftRow);
        var rightTask = rightRow is null ? Task.FromResult<BitmapImage?>(null) : BitmapAsync(rightRow);
        BitmapImage? left, right;
        try
        {
            left = await leftTask;
            right = await rightTask;
        }
        catch (Exception)
        {
            left = right = null;
        }
        if (generation != _spreadGeneration)
        {
            return;
        }
        SpreadRing.IsActive = false;
        if (left is null || (rightRow is not null && right is null))
        {
            LeftImage.Source = RightImage.Source = null;
            SpreadFailed.Visibility = Visibility.Visible;
            return;
        }
        // A page wider than tall is a double spread on its own: it stands alone.
        var wide = new List<int>();
        bool IsWide(ReaderPageRow row, BitmapImage page) =>
            _cropped && CroppedPages.Known(row.ImageUrl) is { Width: > 0 } whole ? whole.IsWide : page.PixelWidth > page.PixelHeight;
        if (IsWide(leftRow, left))
        {
            wide.Add(leftRow.Index);
        }
        if (right is not null && IsWide(rightRow!, right))
        {
            wide.Add(rightRow!.Index);
        }
        if (wide.Count > 0)
        {
            foreach (var page in wide)
            {
                ViewModel.MarkWide(page);
            }
            if (second is not null)
            {
                return; // The spreads were rebuilt; CurrentSpread changes and this runs again.
            }
        }
        if (UpscaleActive && !_showingOriginal)
        {
            left = UpscaledFor(leftRow) ?? left;
            right = rightRow is null ? null : UpscaledFor(rightRow) ?? right;
        }
        _shownLeft = leftRow;
        _shownRight = rightRow;
        LeftImage.Source = left;
        RightImage.Source = right;
        RightImage.Visibility = right is null ? Visibility.Collapsed : Visibility.Visible;
        LayoutSpread();
        Preload();
        ScheduleUpscale();
    }

    // Live upscaling (design 5): the original shows at once; the page on screen is upscaled first,
    // then the pages ahead; each replaces its original when it's ready. ---------------------------

    private readonly LiveUpscaler _pageUpscaler = new();
    private readonly Dictionary<string, BitmapImage> _upscaled = [];
    private readonly Queue<string> _upscaledOrder = new();
    private readonly System.Runtime.CompilerServices.ConditionalWeakTable<BitmapImage, object> _upscaleFactor = [];
    private string _upscaleSignature = "";
    private ReaderPageRow? _shownLeft, _shownRight;

    /// <summary>R7 "Upscale again with": pages shown with the other model, until upscaling changes.</summary>
    private readonly Dictionary<string, Comicly.Core.UpscaleModel> _pageModel = [];

    /// <summary>The model that runs for this title: its choice, or the other one where only that can run.</summary>
    private Comicly.Core.UpscaleModel? RunModel => ViewModel is null ? null : Upscaler.Resolve(ViewModel.UpscaleModelValue);

    private bool UpscaleActive => ViewModel is not null && ViewModel.UpscaleOn && RunModel is not null && ViewModel.ChapterUpscaledScale == 0;

    private Comicly.Core.UpscaleModel ModelFor(ReaderPageRow row) =>
        row.ImageUrl is { } url && _pageModel.TryGetValue(url, out var m) ? m : RunModel ?? ViewModel.UpscaleModelValue;

    private UpscaleKey KeyFor(ReaderPageRow row) => new(
        ViewModel.Ref.SourceId, ViewModel.Ref.Key, ViewModel.Chapter.Key, (uint)row.Index,
        ModelFor(row), (uint)ViewModel.UpscaleScale, _cropped);

    private BitmapImage? UpscaledFor(ReaderPageRow row) =>
        row.ImageUrl is { } url && _upscaled.TryGetValue(url, out var bitmap) ? bitmap : null;

    /// <summary>A page's height before upscaling (the "Original" scaling shows pages at their own size).</summary>
    private int SourceHeight(BitmapImage bitmap) =>
        _upscaleFactor.TryGetValue(bitmap, out var f) ? bitmap.PixelHeight / (int)f : bitmap.PixelHeight;

    private void ScheduleUpscale()
    {
        if (!UpscaleActive || ViewModel.Pages.Count == 0)
        {
            _pageUpscaler.Clear();
            return;
        }
        // In the strip, from the first page in view: more than one can be.
        var (first, last) = ViewModel.IsPaged ? default : VisibleStripPages();
        var current = !ViewModel.IsPaged ? first : ViewModel.CurrentSpread is { } spread ? spread.First : ViewModel.CurrentPage;
        if (current < 0 || current >= ViewModel.Pages.Count)
        {
            return;
        }
        // A spread shows two pages: count the second one as on screen.
        var ahead = ViewModel.UpscalePagesAhead + (!ViewModel.IsPaged ? (uint)(last - first) : ViewModel.CurrentSpread?.Second is not null ? 1u : 0u);
        var order = App.Core.UpscaleOrder((uint)current, (uint)ViewModel.Pages.Count, ahead, true);
        var skip = ViewModel.UpscaleSkipTallerThan;
        _pageUpscaler.Schedule(order
            .Select(i => ViewModel.Pages[(int)i])
            .Where(r => r.ImageUrl is { } u && !(ViewModel.IsPaged ? _upscaled.ContainsKey(u) : _stripPages.TryGetValue(r.Index, out var p) && p.UpscaleAsked))
            .Select(r => new LiveUpscaler.Job(r.ImageUrl!, r.Headers, KeyFor(r), skip)));
    }

    private async void OnUpscaledPageReady(string url, string path)
    {
        if (!ViewModel.IsPaged)
        {
            OnUpscaledStripFile(url, path);
            return;
        }
        var signature = _upscaleSignature;
        BitmapImage bitmap;
        try
        {
            bitmap = await ImageLoader.DecodeFileAsync(path);
        }
        catch (Exception)
        {
            return;
        }
        if (signature != _upscaleSignature || !UpscaleActive)
        {
            return;
        }
        _upscaleFactor.AddOrUpdate(bitmap, ViewModel.UpscaleScale);
        if (_upscaled.TryAdd(url, bitmap))
        {
            _upscaledOrder.Enqueue(url);
            while (_upscaledOrder.Count > 8 && _upscaledOrder.TryDequeue(out var old))
            {
                _upscaled.Remove(old);
            }
        }
        if (_showingOriginal || !ViewModel.IsPaged)
        {
            return;
        }
        if (_shownLeft?.ImageUrl == url)
        {
            LeftImage.Source = bitmap;
        }
        if (_shownRight?.ImageUrl == url)
        {
            RightImage.Source = bitmap;
        }
        LayoutSpread();
        UpdateUpscaleStatus();
    }

    private void OnUpscalerChanged() => DispatcherQueue.TryEnqueue(OnUpscaleChanged);

    /// <summary>Sizes the spread to the viewport (Settings › Scaling) and lets it scroll when bigger.</summary>
    private void LayoutSpread()
    {
        var width = Paged.ViewportWidth > 0 ? Paged.ViewportWidth : Paged.ActualWidth;
        var height = Paged.ViewportHeight > 0 ? Paged.ViewportHeight : Paged.ActualHeight;
        var images = new[] { LeftImage, RightImage }
            .Where(i => i.Visibility == Visibility.Visible && i.Source is BitmapImage { PixelHeight: > 0 })
            .ToList();
        if (images.Count == 0 || width <= 0 || height <= 0)
        {
            SpreadHost.Width = double.NaN;
            SpreadHost.Height = double.NaN;
            return;
        }
        // Pages of a spread share one height; their widths follow their own aspect ratios.
        var ratios = images.Select(i => (double)((BitmapImage)i.Source).PixelWidth / ((BitmapImage)i.Source).PixelHeight).ToList();
        // Cut pages side by side keep one scale and stand as they stood: each has its part of the common height.
        var parts = images.Select(_ => (Top: 0.0, Height: 1.0)).ToList();
        if (_cropped && images.Count == 2 && CroppedPages.Known(_shownLeft?.ImageUrl) is { Height: > 0 } a && CroppedPages.Known(_shownRight?.ImageUrl) is { Height: > 0 } b)
        {
            var spans = new[] { a, b }.Select(p => (Top: (double)p.Shown.Top / p.Height, Bottom: (double)p.Shown.Bottom / p.Height)).ToList();
            var (from, to) = (spans.Min(s => s.Top), spans.Max(s => s.Bottom));
            parts = spans.Select(s => ((s.Top - from) / (to - from), (s.Bottom - s.Top) / (to - from))).ToList();
        }
        var sum = ratios.Zip(parts, (r, p) => r * p.Height).Sum();
        var scale = XamlRoot?.RasterizationScale ?? 1.0;
        var pageHeight = ViewModel.Settings.ReaderScaling switch
        {
            PageScaling.FitWidth => width / sum,
            PageScaling.FitHeight => height,
            PageScaling.Original => images.Max(i => SourceHeight((BitmapImage)i.Source)) / scale,
            _ => Math.Min(height, width / sum),
        };
        for (var i = 0; i < images.Count; i++)
        {
            images[i].Height = pageHeight * parts[i].Height;
            images[i].Width = images[i].Height * ratios[i];
            images[i].Margin = new Thickness(0, pageHeight * parts[i].Top, 0, 0);
            images[i].VerticalAlignment = images.Count == 2 ? VerticalAlignment.Top : VerticalAlignment.Center;
        }
        SpreadHost.Width = Math.Max(width, pageHeight * sum);
        SpreadHost.Height = Math.Max(height, pageHeight);
    }

    private void OnPagedSizeChanged()
    {
        if (ViewModel is null)
        {
            return;
        }
        var width = Paged.ActualWidth;
        var height = Paged.ActualHeight;
        if (width > 0 && height > 0)
        {
            ViewModel.SetWideWindow(width > height);
        }
        LayoutSpread();
    }

    private void Preload()
    {
        if (ViewModel is null)
        {
            return;
        }
        var ahead = ViewModel.PagesToPreload().ToList();
        ImageLoader.Preload(ahead.Select(p => (p.ImageUrl!, p.Headers)));
        if (ViewModel.IsPaged)
        {
            // Decode the next couple of pages too, so the turn is instant.
            foreach (var row in ahead.Take(2))
            {
                _ = BitmapAsync(row);
            }
        }
    }

    private void OnRetrySpreadClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.CurrentSpread is { } spread)
        {
            foreach (var page in new[] { spread.First, spread.Second }.OfType<int>())
            {
                if (ViewModel.Pages[page].ImageUrl is { } url)
                {
                    ImageLoader.EvictPage(url);
                    _decoded.Remove(url);
                }
            }
        }
        _ = ShowSpreadAsync();
    }

    // Turning pages -----------------------------------------------------------------------------

    private async Task ForwardAsync()
    {
        if (ViewModel.IsPaged)
        {
            await ViewModel.TurnForwardAsync();
        }
        else
        {
            ScrollStripBy(1);
        }
        HideBarsWhileReading();
    }

    private async Task BackAsync()
    {
        if (ViewModel.IsPaged)
        {
            await ViewModel.TurnBackAsync();
        }
        else
        {
            ScrollStripBy(-1);
        }
        HideBarsWhileReading();
    }

    /// <summary>The page to the left / right on screen: in right to left, the left one is forward.</summary>
    private Task LeftAsync() => ViewModel.IsRightToLeft ? ForwardAsync() : BackAsync();

    private Task RightAsync() => ViewModel.IsRightToLeft ? BackAsync() : ForwardAsync();

    private async Task GoToAsync(int page)
    {
        if (ViewModel.IsPaged)
        {
            await ViewModel.GoToPageAsync(page);
        }
        else if (ViewModel.Pages.Count > 0)
        {
            ScrollStripTo(Math.Clamp(page, 0, ViewModel.Pages.Count - 1));
        }
    }

    private void SyncSlider()
    {
        if (ViewModel is null)
        {
            return;
        }
        _syncingSlider = true;
        PageSlider.Maximum = Math.Max(0, ViewModel.Pages.Count - 1);
        PageSlider.Value = ViewModel.CurrentPage;
        PageSlider.IsEnabled = ViewModel.Pages.Count > 1;
        // The slider runs the way the pages do.
        PageSlider.FlowDirection = ViewModel.IsRightToLeft ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        _syncingSlider = false;
    }

    private async void OnSliderValueChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (!_syncingSlider && ViewModel is not null)
        {
            await GoToAsync((int)Math.Round(e.NewValue));
        }
    }

    private async void OnNextChapterClick(object sender, RoutedEventArgs e) => await ViewModel.NextAsync();

    private async void OnPreviousChapterClick(object sender, RoutedEventArgs e) => await ViewModel.PreviousAsync();

    private void OnBackClick(object sender, RoutedEventArgs e) => App.MainWindow.GoBack();

    // W8.3: after the last chapter. Opened from Library or Updates, the title page isn't behind the
    // reader yet; it goes there first, so leaving still asks about completing the title (W5.5).
    private void OnReturnToTitleClick(object sender, RoutedEventArgs e)
    {
        if (Frame.BackStack.LastOrDefault()?.SourcePageType != typeof(TitlePage))
        {
            Frame.BackStack.Add(new PageStackEntry(typeof(TitlePage),
                new TitleRef(ViewModel.Ref.SourceId, ViewModel.Ref.Key, ViewModel.MangaTitle), null));
        }
        App.MainWindow.GoBack();
    }

    private void OnFullScreenClick(object sender, RoutedEventArgs e) => ToggleFullScreen();

    private void ToggleFullScreen()
    {
        App.MainWindow.SetFullScreen(!App.MainWindow.IsFullScreen);
        FullScreenIcon.Glyph = App.MainWindow.IsFullScreen ? "" : "";
    }

    // Keyboard (chapter 10) ---------------------------------------------------------------------

    /// <summary>Esc backs out one step: autoscroll, compare, the pane, full screen, then the reader.</summary>
    public void HandleEscape()
    {
        if (_autoScroll)
        {
            StopAutoScroll();
        }
        else if (CompareView.Visibility == Visibility.Visible)
        {
            CloseCompare();
        }
        else if (PaneOpen)
        {
            ClosePane();
        }
        else if (App.MainWindow.IsFullScreen)
        {
            ToggleFullScreen();
        }
        else
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnPreviewKeyDown(object sender, KeyRoutedEventArgs e)
    {
        InputLog.Write($"key {e.Key} src={e.OriginalSource?.GetType().Name}");
        // An open menu, drop-down list or dialog has the keys: Esc closes that, not the reader behind it.
        // The window's root: the page has none until it is on screen.
        if (VisualTreeHelper.GetOpenPopupsForXamlRoot(App.MainWindow.Content.XamlRoot).Any(p => p.Child is not (null or ToolTip)))
        {
            return;
        }
        // Typing in the title bar's search stays there.
        if (e.OriginalSource is TextBox box && !IsInside(box, this))
        {
            return;
        }
        if (e.OriginalSource is TextBox or Slider && e.Key is VirtualKey.Left or VirtualKey.Right or VirtualKey.Up or VirtualKey.Down)
        {
            return;
        }
        var shift = InputKeyboardSource.GetKeyStateForCurrentThread(VirtualKey.Shift).HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down);
        var paged = ViewModel.IsPaged;
        e.Handled = true;
        switch (e.Key)
        {
            case VirtualKey.Escape:
                HandleEscape();
                break;
            case VirtualKey.F11:
                ToggleFullScreen();
                break;
            // The strip goes up and down only.
            case VirtualKey.Left when paged:
                await LeftAsync();
                break;
            case VirtualKey.Right when paged:
                await RightAsync();
                break;
            case VirtualKey.Down:
            case VirtualKey.PageDown:
                await ForwardAsync();
                break;
            case VirtualKey.Up:
            case VirtualKey.PageUp:
                await BackAsync();
                break;
            case VirtualKey.Space:
                await (shift ? BackAsync() : ForwardAsync());
                break;
            case VirtualKey.Home:
                await GoToAsync(0);
                break;
            case VirtualKey.End:
                await GoToAsync(ViewModel.Pages.Count - 1);
                break;
            case (VirtualKey)219: // [
                await ViewModel.PreviousAsync();
                break;
            case (VirtualKey)221: // ]
                await ViewModel.NextAsync();
                break;
            default:
                e.Handled = false;
                break;
        }
    }

    // Mouse --------------------------------------------------------------------------------------

    // W14: Ctrl+wheel zooms at once, around the pointer. ZoomFactor lags behind quick notches, so
    // the target of the last step is kept until the view settles.
    private readonly Dictionary<ScrollViewer, (double Zoom, double X, double Y)> _zoom = [];

    // W8.1: the whole viewer, not just its pages. Over the margins beside a page the ScrollViewer's own
    // wheel scrolling took over, which jumps (W33). Its template exists once it has a size.
    private void CatchWheel(ScrollViewer viewer)
    {
        void Attach(object sender, SizeChangedEventArgs e)
        {
            if (VisualTreeHelper.GetChildrenCount(viewer) > 0 && VisualTreeHelper.GetChild(viewer, 0) is UIElement inside)
            {
                viewer.SizeChanged -= Attach;
                inside.PointerWheelChanged += (_, args) => OnWheel(viewer, args);
            }
        }
        viewer.SizeChanged += Attach;
    }

    private void OnWheel(ScrollViewer viewer, PointerRoutedEventArgs e)
    {
        var point = e.GetCurrentPoint(viewer);
        var delta = point.Properties.MouseWheelDelta;
        StopGlide();
        if (e.KeyModifiers.HasFlag(VirtualKeyModifiers.Control))
        {
            e.Handled = true;
            StopWheelScroll();
            ZoomAt(viewer, point.Position, delta);
            return;
        }
        // W24: the wheel never turns pages; it scrolls (a zoomed page, the strip).
        // W33: a mouse wheel in the strip scrolls with our own animation. The built-in one restarts
        // on every notch and leaps ahead for a frame. A touchpad (uneven deltas) keeps the system's.
        if (viewer == Strip && _gpu is not null && point.PointerDeviceType == PointerDeviceType.Mouse
            && !point.Properties.IsHorizontalMouseWheel && delta != 0 && delta % 120 == 0)
        {
            e.Handled = true;
            WheelScroll(delta);
        }
        else if (viewer == Strip)
        {
            StopWheelScroll(); // The touchpad has it now.
        }
    }

    private (double Zoom, double X, double Y) CurrentZoom(ScrollViewer viewer) =>
        viewer == Strip && StripPosition() is var strip ? (strip.Zoom, strip.X, strip.Y)
        : _zoom.TryGetValue(viewer, out var z) ? z : (viewer.ZoomFactor, viewer.HorizontalOffset, viewer.VerticalOffset);

    private void ZoomAt(ScrollViewer viewer, Point at, int delta)
    {
        var (zoom, x, y) = CurrentZoom(viewer);
        var (min, max) = viewer == Strip ? (StripMinZoom, StripMaxZoom) : (viewer.MinZoomFactor, viewer.MaxZoomFactor);
        var target = Math.Clamp(zoom * Math.Pow(1.25, delta / 120.0), min, max);
        // Keep the content point under the pointer where it is.
        var contentX = (x + at.X) / zoom;
        var contentY = (y + at.Y) / zoom;
        var newX = Math.Max(0, contentX * target - at.X);
        var newY = Math.Max(0, contentY * target - at.Y);
        if (viewer == Strip)
        {
            MoveStrip(newX, newY, target);
            return;
        }
        _zoom[viewer] = (target, newX, newY);
        viewer.ChangeView(newX, newY, (float)target, disableAnimation: true);
    }

    /// <summary>Ctrl+plus / Ctrl+minus / Ctrl+0 (from the window): zoom the page around the middle of the view.</summary>
    public void ZoomPage(int step)
    {
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        StopGlide();
        if (step == 0)
        {
            if (viewer == Strip)
            {
                // Around the middle too, so the page being read stays in view.
                var (zoom, x, y) = CurrentZoom(viewer);
                var (midX, midY) = (viewer.ViewportWidth / 2, viewer.ViewportHeight / 2);
                MoveStrip((x + midX) / zoom - midX, (y + midY) / zoom - midY, 1);
                return;
            }
            _zoom.Remove(viewer);
            viewer.ChangeView(null, null, 1, disableAnimation: true);
            return;
        }
        ZoomAt(viewer, new Point(viewer.ViewportWidth / 2, viewer.ViewportHeight / 2), step * 120);
    }

    private void ResetZoom()
    {
        StopGlide();
        _zoom.Clear();
        Paged.ChangeView(0, 0, 1, disableAnimation: true);
    }

    // W15: right-drag pans; a right click that didn't move opens the page menu (R7).
    private bool _rightDown;
    private bool _panned;
    private Point _panStart;
    private (double X, double Y) _panOrigin;
    private const double DragThreshold = 4;

    // W11: let go while moving, the page slides on, as on Android. A press catches it, and is only that:
    // no page menu, no page turn.
    private readonly DragSpeed _dragSpeed = new();
    private bool _caught;

    // The strip slides on its renderer's thread. A zoomed page, a WinUI viewer, once per screen refresh.
    private ScrollViewer? _gliding;
    private (double X, double Y) _glideSpeed;
    private (double X, double Y) _glideFrom;
    private (double X, double Y) _glideAt;
    private readonly System.Diagnostics.Stopwatch _glideClock = new();

    private void StartGlide(ScrollViewer viewer, double vx, double vy)
    {
        vx = viewer.ScrollableWidth > 0 ? vx : 0;
        vy = viewer.ScrollableHeight > 0 ? vy : 0;
        InputLog.Write($"glide {vx:F0},{vy:F0}");
        if (viewer == Strip && _gpu is not null)
        {
            _gpu.Glide(vx, vy);
            Follow();
            return;
        }
        if (GpuStrip.GlidePath(vx, vy, 0).Seconds <= 0)
        {
            return;
        }
        (_gliding, _glideSpeed) = (viewer, (vx, vy));
        _glideAt = _glideFrom = _panAt;
        _glideClock.Restart();
        CompositionTarget.Rendering += OnGlideFrame;
    }

    private void OnGlideFrame(object? sender, object e)
    {
        if (_gliding is not { } viewer)
        {
            return;
        }
        ScreenRate.Hold();
        var t = _glideClock.Elapsed.TotalSeconds;
        var (dx, dy, seconds) = GpuStrip.GlidePath(_glideSpeed.X, _glideSpeed.Y, t);
        var (x, y) = (_glideFrom.X + dx, _glideFrom.Y + dy);
        _glideAt = (Math.Clamp(x, 0, viewer.ScrollableWidth), Math.Clamp(y, 0, viewer.ScrollableHeight));
        _zoom.Remove(viewer);
        viewer.ChangeView(_glideAt.X, _glideAt.Y, null, disableAnimation: true);
        // Over, or at the edge of the page in every direction it was going.
        if (t >= seconds || ((dx == 0 || x != _glideAt.X) && (dy == 0 || y != _glideAt.Y)))
        {
            StopGlide();
        }
    }

    private void StopGlide()
    {
        if (_gliding is not null)
        {
            _gliding = null;
            CompositionTarget.Rendering -= OnGlideFrame;
        }
    }

    /// <summary>Where the drag has put the view; the viewer itself says so a frame later.</summary>
    private (double X, double Y) _panAt;

    // Hold the left button on an upscaled page to see the original (R8, Settings: show original while held).
    private Microsoft.UI.Dispatching.DispatcherQueueTimer? _holdTimer;
    private bool _showingOriginal;
    private bool _suppressTap;

    // Only a left click (or touch / pen) turns pages: a middle click for autoscroll can also be
    // reported as a tap when it's quick, or arrive while the previous autoscroll is ending.
    private bool _lastPressLeft = true;
    private DateTimeOffset _lastMiddle;

    private void StartHold()
    {
        if (!ViewModel.IsPaged || !UpscaleActive || !ViewModel.ShowOriginalWhileHeld)
        {
            return;
        }
        _holdTimer ??= CreateHoldTimer();
        _holdTimer.Start();
    }

    private Microsoft.UI.Dispatching.DispatcherQueueTimer CreateHoldTimer()
    {
        var timer = DispatcherQueue.CreateTimer();
        timer.Interval = TimeSpan.FromMilliseconds(350);
        timer.IsRepeating = false;
        timer.Tick += (_, _) =>
        {
            _showingOriginal = true;
            _suppressTap = true;
            _ = ShowSpreadAsync();
        };
        return timer;
    }

    private void EndHold()
    {
        _holdTimer?.Stop();
        if (_showingOriginal)
        {
            _showingOriginal = false;
            _ = ShowSpreadAsync();
        }
    }

    // W25: middle-click autoscroll. Hold the wheel and move to scroll, or click it once and move;
    // speed grows with the distance from where it was pressed. Any click ends a click-started one.
    private bool _autoScroll;
    private bool _autoMoved;
    private Point _autoAnchor;
    private Point _autoPointer;
    private DateTimeOffset _autoStarted;
    // Moves once per screen refresh (not a 16 ms timer, which stutters on fast displays), from a
    // position kept here rather than re-read each frame (the viewer reports it a frame late).
    private bool _autoFrames;
    private double _autoX;
    private double _autoY;
    private readonly System.Diagnostics.Stopwatch _autoClock = new();

    private void StartAutoScroll(Point at, Pointer pointer)
    {
        StopWheelScroll();
        _autoScroll = true;
        _autoMoved = false;
        _autoAnchor = _autoPointer = at;
        _autoStarted = DateTimeOffset.UtcNow;
        AutoScrollMark.Margin = new Thickness(at.X - 16, at.Y - 16, 0, 0);
        AutoScrollMark.Visibility = Visibility.Visible;
        Root.CapturePointer(pointer);
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        _autoX = viewer.HorizontalOffset;
        _autoY = viewer.VerticalOffset;
        _autoClock.Restart();
        if (!_autoFrames)
        {
            _autoFrames = true;
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += OnAutoScrollFrame;
        }
    }

    private void StopAutoScroll()
    {
        _autoScroll = false;
        if (_autoFrames)
        {
            _autoFrames = false;
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering -= OnAutoScrollFrame;
            _gpu?.Stop();
        }
        AutoScrollMark.Visibility = Visibility.Collapsed;
        Root.ReleasePointerCaptures();
    }

    private void OnAutoScrollFrame(object? sender, object e)
    {
        ScreenRate.Hold();
        var dt = Math.Min(_autoClock.Elapsed.TotalSeconds, 0.05);
        _autoClock.Restart();
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        var vx = SmoothScroll.AutoSpeed(_autoPointer.X - _autoAnchor.X);
        var vy = SmoothScroll.AutoSpeed(_autoPointer.Y - _autoAnchor.Y);
        if (viewer == Strip && _gpu is not null)
        {
            if (vx == 0 && vy == 0)
            {
                _gpu.Stop();
            }
            else
            {
                _gpu.Speed(vx, vy);
                Follow();
            }
            return;
        }
        if (vx == 0 && vy == 0)
        {
            // Pick up any change made meanwhile (a page above resized, the end reached).
            _autoX = viewer.HorizontalOffset;
            _autoY = viewer.VerticalOffset;
            return;
        }
        _autoX = Math.Clamp(_autoX + vx * dt, 0, viewer.ScrollableWidth);
        _autoY = Math.Clamp(_autoY + vy * dt, 0, viewer.ScrollableHeight);
        _zoom.Remove(viewer);
        viewer.ChangeView(_autoX, _autoY, null, disableAnimation: true);
    }

    private void OnRootPointerPressed(object sender, PointerRoutedEventArgs e)
    {
        var paging = ViewModel.IsPaged;
        _caught = paging ? _gliding is not null : _gliding is not null || _gpu?.Gliding == true;
        // Where the view is now: a moving viewer is a frame behind.
        var at = _gliding is not null ? _glideAt
            : !paging && StripPosition() is var strip ? (strip.X, strip.Y) : (Paged.HorizontalOffset, Paged.VerticalOffset);
        StopGlide();
        StopWheelScroll();
        var point = e.GetCurrentPoint(Root);
        _lastPressLeft = e.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse
            || point.Properties.PointerUpdateKind == Microsoft.UI.Input.PointerUpdateKind.LeftButtonPressed;
        if (point.Properties.IsMiddleButtonPressed)
        {
            _lastMiddle = DateTimeOffset.UtcNow;
        }
        if (_autoScroll)
        {
            // A click (any button) ends autoscroll started by a click.
            StopAutoScroll();
            _suppressTap = true;
            return;
        }
        if (point.Properties.IsMiddleButtonPressed)
        {
            StartAutoScroll(point.Position, e.Pointer);
            e.Handled = true;
            return;
        }
        if (_lastPressLeft)
        {
            _clicks++;
        }
        if (point.Properties.IsLeftButtonPressed && !IsInside(e.OriginalSource as DependencyObject, TopBar, BottomBar, SidePane, CompareView))
        {
            _suppressTap = _caught;
            if (!_caught)
            {
                StartHold();
            }
            _pagePressed = true;
            return;
        }
        if (!point.Properties.IsRightButtonPressed)
        {
            return;
        }
        _rightDown = true;
        _panned = false;
        _panStart = point.Position;
        _panAt = _panOrigin = at;
        _dragSpeed.Start(point.Timestamp / 1e6, point.Position.X, point.Position.Y);
        Root.CapturePointer(e.Pointer);
    }

    private void OnRootPointerDragged(object sender, PointerRoutedEventArgs e)
    {
        if (_autoScroll)
        {
            _autoPointer = e.GetCurrentPoint(Root).Position;
            if (Math.Abs(_autoPointer.X - _autoAnchor.X) > 8 || Math.Abs(_autoPointer.Y - _autoAnchor.Y) > 8)
            {
                _autoMoved = true;
            }
            return;
        }
        if (!_rightDown)
        {
            return;
        }
        var current = e.GetCurrentPoint(Root);
        if (!current.Properties.IsRightButtonPressed)
        {
            EndPan();
            return;
        }
        // Every move since the last event, so a busy moment doesn't look like a rest.
        foreach (var move in e.GetIntermediatePoints(Root).OrderBy(m => m.Timestamp))
        {
            _dragSpeed.Add(move.Timestamp / 1e6, move.Position.X, move.Position.Y);
        }
        var position = current.Position;
        var dx = position.X - _panStart.X;
        var dy = position.Y - _panStart.Y;
        if (!_panned && Math.Abs(dx) < DragThreshold && Math.Abs(dy) < DragThreshold)
        {
            return;
        }
        _panned = true;
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        if (viewer == Strip)
        {
            DragStrip(_panOrigin.X - dx, _panOrigin.Y - dy);
            return;
        }
        ScreenRate.Hold();
        _panAt = (Math.Clamp(_panOrigin.X - dx, 0, viewer.ScrollableWidth), Math.Clamp(_panOrigin.Y - dy, 0, viewer.ScrollableHeight));
        _zoom.Remove(viewer);
        if (!_panFrames)
        {
            (_panFrames, _panShown) = (true, _panOrigin);
            _panClock.Restart();
            CompositionTarget.Rendering += OnPanFrame;
        }
    }

    // A zoomed page comes after the mouse once per screen refresh, as the strip does (view.rs): moving it with each of the
    // mouse's reports showed some of them twice and others not at all.
    private bool _panFrames;
    private (double X, double Y) _panShown;
    private readonly System.Diagnostics.Stopwatch _panClock = new();

    private void OnPanFrame(object? sender, object e)
    {
        if (!_panned || !ViewModel.IsPaged)
        {
            StopPanFrames();
            return;
        }
        var part = 1 - Math.Exp(-_panClock.Elapsed.TotalSeconds / 0.014);
        _panClock.Restart();
        var (dx, dy) = (_panAt.X - _panShown.X, _panAt.Y - _panShown.Y);
        if (dx == 0 && dy == 0)
        {
            return;
        }
        _panShown = Math.Abs(dx) < 0.3 && Math.Abs(dy) < 0.3 ? _panAt : (_panShown.X + dx * part, _panShown.Y + dy * part);
        Paged.ChangeView(_panShown.X, _panShown.Y, null, disableAnimation: true);
    }

    private void StopPanFrames()
    {
        if (_panFrames)
        {
            _panFrames = false;
            CompositionTarget.Rendering -= OnPanFrame;
        }
    }

    private bool _pagePressed;

    private void OnRootPointerReleased(object sender, PointerRoutedEventArgs e)
    {
        if (_pagePressed)
        {
            // A click on a page moves focus to the first button in the strip (Continue, Return to title),
            // which Enter would then press, or out of the reader. The page keeps it (W8.4).
            _pagePressed = false;
            DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => Focus(FocusState.Programmatic));
        }
        if (e.GetCurrentPoint(Root).Properties.PointerUpdateKind == PointerUpdateKind.MiddleButtonReleased)
        {
            _lastMiddle = DateTimeOffset.UtcNow;
        }
        if (_autoScroll && e.GetCurrentPoint(Root).Properties.PointerUpdateKind == PointerUpdateKind.MiddleButtonReleased)
        {
            // Held and moved: stop on release. A quick click keeps scrolling until the next click.
            if (_autoMoved || DateTimeOffset.UtcNow - _autoStarted > TimeSpan.FromMilliseconds(400))
            {
                StopAutoScroll();
            }
            return;
        }
        if (e.GetCurrentPoint(Root).Properties.PointerUpdateKind == PointerUpdateKind.LeftButtonReleased)
        {
            EndHold();
            return;
        }
        if (!_rightDown || e.GetCurrentPoint(Root).Properties.PointerUpdateKind != PointerUpdateKind.RightButtonReleased)
        {
            return;
        }
        var panned = _panned;
        Root.ReleasePointerCapture(e.Pointer);
        EndPan();
        if (panned)
        {
            var (vx, vy) = _dragSpeed.At(e.GetCurrentPoint(Root).Timestamp / 1e6);
            StartGlide(ViewModel.IsPaged ? Paged : Strip, -vx, -vy);
        }
        else if (!_caught)
        {
            ShowPageMenu(e.GetCurrentPoint(Root).Position);
        }
    }

    private void EndPan()
    {
        _rightDown = false;
        _panned = false;
        if (_panFrames)
        {
            StopPanFrames();
            _panAt = _panShown; // The slide goes on from what is on screen.
        }
    }

    // Shift+F10 / the menu key.
    private void OnContextRequested(UIElement sender, ContextRequestedEventArgs args)
    {
        args.Handled = true;
        if (!args.TryGetPosition(Root, out var point))
        {
            point = new Point(Root.ActualWidth / 2, Root.ActualHeight / 2);
            ShowPageMenu(point);
        }
    }

    // Clicks. Pages: the left / right half turns the page (W16, Settings › Click zones), at once, however quickly the
    // next click follows. The strip scrolls, so a click there does nothing; a tap shows or hides the bars, which a
    // finger can't bring back by hovering. A double click toggles full screen wherever a click turns no page.
    private int _clicks;
    private int _clickTaken;
    private bool _clickIdle;
    private bool _barsBefore;

    private async void OnRootTapped(object sender, TappedRoutedEventArgs e) =>
        await OnClickAsync(e.OriginalSource, e.GetPosition(Root), e.PointerDeviceType == PointerDeviceType.Mouse, second: false);

    // Windows reports the second of two quick clicks here, and not as a tap.
    private async void OnRootDoubleTapped(object sender, DoubleTappedRoutedEventArgs e) =>
        await OnClickAsync(e.OriginalSource, e.GetPosition(Root), e.PointerDeviceType == PointerDeviceType.Mouse, second: true);

    private async Task OnClickAsync(object source, Point at, bool mouse, bool second)
    {
        var firstWasIdle = _clickIdle;
        _clickIdle = false;
        if (IsInside(source as DependencyObject, TopBar, BottomBar, EndPage, SpreadFailed, SidePane, CompareView))
        {
            return;
        }
        InputLog.Write($"click {_clicks} second={second} taken={_clickTaken} mouse={mouse} left={_lastPressLeft} auto={_autoScroll} sinceMiddle={(DateTimeOffset.UtcNow - _lastMiddle).TotalMilliseconds:F0}ms");
        // Some mice report a middle click with an extra left click: ignore taps right after one.
        if (!_lastPressLeft || _autoScroll || DateTimeOffset.UtcNow - _lastMiddle < TimeSpan.FromMilliseconds(500))
        {
            _suppressTap = false;
            return;
        }
        // The hold that showed the original isn't also a page turn.
        if (_suppressTap)
        {
            _suppressTap = false;
            return;
        }
        // A click on the pages closes an open pane instead of turning.
        if (PaneOpen)
        {
            ClosePane();
            return;
        }
        var zone = ViewModel.IsStrip ? 0 : ClickZone(at.X);
        if (zone != 0)
        {
            if (_clickTaken != _clicks)
            {
                _clickTaken = _clicks;
                await (zone < 0 ? LeftAsync() : RightAsync());
                InputLog.Write($"click {_clickTaken} turned to spread {ViewModel.SpreadIndex} of {ViewModel.Spreads.Count}, page {ViewModel.CurrentPage} of {ViewModel.Pages.Count}, chapter {ViewModel.ChapterTitle}");
            }
            return;
        }
        if (second && firstWasIdle && mouse)
        {
            ToggleFullScreen();
            if (_barsVisible != _barsBefore)
            {
                ToggleBars(); // The first click's doing.
            }
            return;
        }
        _clickTaken = _clicks;
        _clickIdle = true;
        _barsBefore = _barsVisible;
        if (ViewModel.IsPaged || !mouse)
        {
            ToggleBars();
        }
    }

    /// <summary>-1 for the page on the left, 1 for the one on the right, 0 where a click turns none.</summary>
    private int ClickZone(double x)
    {
        var width = Root.ActualWidth;
        var s = ViewModel.Settings;
        var zone = s.ReaderTapZones switch
        {
            TapZones.Halves => x < width / 2 ? -1 : 1,
            TapZones.Edges => x < width / 3 ? -1 : x > width * 2 / 3 ? 1 : 0,
            _ => 0,
        };
        return s.ReaderInvertTapZones ? -zone : zone;
    }

    private void ToggleBars()
    {
        if (_barsVisible)
        {
            HideBars();
        }
        else
        {
            ShowBars();
        }
    }

    private static bool IsInside(DependencyObject? element, params FrameworkElement[] containers)
    {
        for (var e = element; e is not null; e = VisualTreeHelper.GetParent(e))
        {
            if (containers.Any(c => ReferenceEquals(c, e)) || e is ButtonBase or Slider)
            {
                return true;
            }
        }
        return false;
    }

    // Bars ---------------------------------------------------------------------------------------

    private bool _pointerNearEdge;

    // Moving the mouse near the top or bottom brings the bars back; they hide again while reading.
    private void OnRootPointerMoved(object sender, PointerRoutedEventArgs e)
    {
        var y = e.GetCurrentPoint(Root).Position.Y;
        _pointerNearEdge = y < 96 || y > Root.ActualHeight - 96;
        if (_pointerNearEdge)
        {
            ShowBars();
        }
    }

    private void ShowBars()
    {
        _barsVisible = true;
        SetBarsShown(true);
        Chip.Visibility = Visibility.Collapsed;
        _hideTimer.Stop();
        if (ViewModel?.Settings.ReaderHideBars == true)
        {
            _hideTimer.Start();
        }
    }

    private void HideBars()
    {
        if (ViewModel?.Settings.ReaderHideBars == false || PaneOpen || _menuOpen)
        {
            return;
        }
        // Keys go through the page: don't leave focus on a button that is about to disappear.
        var focusInBars = XamlRoot is not null
            && IsInside(FocusManager.GetFocusedElement(XamlRoot) as DependencyObject, TopBar, BottomBar);
        _barsVisible = false;
        _hideTimer.Stop();
        SetBarsShown(false);
        Chip.Visibility = ViewModel?.Pages.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (focusInBars)
        {
            Focus(FocusState.Programmatic);
        }
    }

    // Hidden bars fade out but stay in the tree, so screen readers and Tab still reach them;
    // focus moving into a bar brings it back.
    private void SetBarsShown(bool shown)
    {
        foreach (var bar in new[] { TopBar, BottomBar })
        {
            bar.Opacity = shown ? 1 : 0;
            bar.IsHitTestVisible = shown;
        }
    }

    private void OnBarGotFocus(object sender, RoutedEventArgs e)
    {
        if (!_barsVisible)
        {
            ShowBars();
        }
    }

    private void HideBarsUnlessHovered()
    {
        if (_pointerNearEdge)
        {
            _hideTimer.Start();
        }
        else
        {
            HideBars();
        }
    }

    private void HideBarsWhileReading()
    {
        if (_barsVisible && !_pointerNearEdge)
        {
            HideBars();
        }
    }

    // R3 reader settings / R4 chapters ---------------------------------------------------------

    private bool _syncingPane;

    private static readonly (TitleReadingMode Mode, string Label, string Glyph)[] ModeTileSpecs =
    [
        (TitleReadingMode.RightToLeft, L.T("Right to left"), "\uE736"),
        (TitleReadingMode.LeftToRight, L.T("Left to right"), "\uE736"),
        (TitleReadingMode.Vertical, L.T("Vertical"), "\uE8A9"),
        (TitleReadingMode.Webtoon, L.T("Long strip"), "\uE7C3"),
    ];

    private void BuildModeTiles()
    {
        for (var i = 0; i < ModeTileSpecs.Length; i++)
        {
            var (mode, label, glyph) = ModeTileSpecs[i];
            var content = new StackPanel { Spacing = 6, HorizontalAlignment = HorizontalAlignment.Center };
            var icon = new FontIcon { Glyph = glyph, FontSize = 20 };
            if (mode == TitleReadingMode.RightToLeft)
            {
                // The same book, read the other way.
                icon.RenderTransformOrigin = new Point(0.5, 0.5);
                icon.RenderTransform = new ScaleTransform { ScaleX = -1 };
            }
            content.Children.Add(icon);
            content.Children.Add(new TextBlock
            {
                Text = label,
                TextAlignment = TextAlignment.Center,
                TextWrapping = TextWrapping.Wrap,
                Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            });
            var tile = new ToggleButton
            {
                Content = content,
                Tag = mode,
                HorizontalAlignment = HorizontalAlignment.Stretch,
                VerticalAlignment = VerticalAlignment.Stretch,
                Padding = new Thickness(4, 10, 4, 10),
            };
            Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(tile, label);
            tile.Click += OnModeTileClick;
            Grid.SetColumn(tile, i);
            ModeTiles.Children.Add(tile);
        }
        DefaultModeButton.Tag = TitleReadingMode.Default;
        AutomaticModeButton.Tag = TitleReadingMode.Automatic;
    }

    private async void OnModeTileClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: TitleReadingMode mode })
        {
            await ViewModel.SetTitleModeAsync(mode);
            SyncPane();
        }
    }

    /// <summary>Shows the current values in the pane without writing them back.</summary>
    private void SyncPane()
    {
        _syncingPane = true;
        foreach (var tile in ModeTiles.Children.OfType<ToggleButton>().Append(DefaultModeButton).Append(AutomaticModeButton))
        {
            tile.IsChecked = (TitleReadingMode)tile.Tag == ViewModel.TitleMode;
        }
        var s = ViewModel.Settings;
        LayoutBox.SelectedIndex = s.ReaderPageLayout switch { PageLayout.Single => 1, PageLayout.Double => 2, _ => 0 };
        ScalingBox.SelectedIndex = s.ReaderScaling switch { PageScaling.FitWidth => 1, PageScaling.FitHeight => 2, PageScaling.Original => 3, _ => 0 };
        BackgroundBox.SelectedIndex = s.ReaderBackground switch { ReaderBackground.Gray => 1, ReaderBackground.White => 2, _ => 0 };
        ZonesBox.SelectedIndex = s.ReaderTapZones switch { TapZones.Edges => 1, TapZones.Off => 2, _ => 0 };
        UpscaleSwitch.IsOn = ViewModel.UpscaleOn;
        ScaleBox.SelectedIndex = ViewModel.UpscaleScale - 2;
        // Where only the other model can run, that's the one in use.
        ModelBox.SelectedIndex = (RunModel ?? ViewModel.UpscaleModelValue) == Comicly.Core.UpscaleModel.Anime4K ? 1 : 0;
        UpdateUpscaleStatus();
        HoldSwitch.IsOn = ViewModel.ShowOriginalWhileHeld;
        GapsSwitch.IsOn = s.ReaderStripGaps;
        CropSwitch.IsOn = s.ReaderCropBorders;
        CropRow.Visibility = ViewModel.CanCrop ? Visibility.Visible : Visibility.Collapsed;
        InvertSwitch.IsOn = s.ReaderInvertTapZones;
        HideBarsSwitch.IsOn = s.ReaderHideBars;
        ScreenOnSwitch.IsOn = s.ReaderKeepScreenOn;
        _syncingPane = false;
    }

    private async Task ChangeSettingAsync(Func<AppSettings, AppSettings> change)
    {
        if (_syncingPane)
        {
            return;
        }
        await ViewModel.UpdateSettingsAsync(change);
        KeepScreenOn(ViewModel.Settings.ReaderKeepScreenOn);
    }

    private async void OnLayoutChanged(object sender, SelectionChangedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderPageLayout = LayoutBox.SelectedIndex switch { 1 => PageLayout.Single, 2 => PageLayout.Double, _ => PageLayout.Auto } });

    private async void OnScalingChanged(object sender, SelectionChangedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderScaling = ScalingBox.SelectedIndex switch { 1 => PageScaling.FitWidth, 2 => PageScaling.FitHeight, 3 => PageScaling.Original, _ => PageScaling.FitScreen } });

    private async void OnBackgroundChanged(object sender, SelectionChangedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderBackground = BackgroundBox.SelectedIndex switch { 1 => ReaderBackground.Gray, 2 => ReaderBackground.White, _ => ReaderBackground.Black } });

    private async void OnZonesChanged(object sender, SelectionChangedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderTapZones = ZonesBox.SelectedIndex switch { 1 => TapZones.Edges, 2 => TapZones.Off, _ => TapZones.Halves } });

    private async void OnGapsToggled(object sender, RoutedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderStripGaps = GapsSwitch.IsOn });

    private async void OnCropToggled(object sender, RoutedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderCropBorders = CropSwitch.IsOn });

    private async void OnInvertToggled(object sender, RoutedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderInvertTapZones = InvertSwitch.IsOn });

    private async void OnHideBarsToggled(object sender, RoutedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderHideBars = HideBarsSwitch.IsOn });

    private async void OnScreenOnToggled(object sender, RoutedEventArgs e) =>
        await ChangeSettingAsync(s => s with { ReaderKeepScreenOn = ScreenOnSwitch.IsOn });

    private void OnUpscaleToggled(object sender, RoutedEventArgs e)
    {
        if (!_syncingPane)
        {
            ViewModel.SetUpscale(on: UpscaleSwitch.IsOn);
        }
    }

    private void OnScaleChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncingPane && ScaleBox.SelectedIndex >= 0)
        {
            ViewModel.SetUpscale(scale: ScaleBox.SelectedIndex + 2);
        }
    }

    private void OnModelChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_syncingPane && ModelBox.SelectedIndex >= 0)
        {
            ViewModel.SetUpscale(model: ModelBox.SelectedIndex == 1 ? Comicly.Core.UpscaleModel.Anime4K : Comicly.Core.UpscaleModel.AnimeVideoV3);
        }
    }

    private void OnHoldToggled(object sender, RoutedEventArgs e)
    {
        if (!_syncingPane)
        {
            ViewModel.SetShowOriginalWhileHeld(HoldSwitch.IsOn);
        }
    }

    /// <summary>Upscaling changed (the title's choice, or the probe): chip, R3 and the pages on screen.</summary>
    private void OnUpscaleChanged()
    {
        if (ViewModel is null)
        {
            return;
        }
        var signature = $"{UpscaleActive}|{RunModel}|{ViewModel.UpscaleScale}|{_cropped}";
        if (signature != _upscaleSignature)
        {
            _upscaleSignature = signature;
            _pageModel.Clear();
            _upscaled.Clear();
            _upscaledOrder.Clear();
            _pageUpscaler.Clear();
            if (ViewModel.IsPaged)
            {
                _ = ShowSpreadAsync();
            }
            else
            {
                DropUpscaledStripPages();
                ScheduleUpscale();
            }
        }
        UpdateUpscaleStatus();
    }

    /// <summary>The chip (R1, R2) and the R3 rows say where upscaling runs, or why it can't.</summary>
    private void UpdateUpscaleStatus()
    {
        // A chapter saved upscaled ("Download upscaled") says so; nothing runs while reading it.
        var baked = ViewModel.ChapterUpscaledScale;
        var stopped = baked == 0 && ViewModel.UpscaleOn && Upscaler.Stopped;
        var show = UpscaleActive || stopped || baked > 0 ? Visibility.Visible : Visibility.Collapsed;
        UpscaleChip.Visibility = show;
        MiniUpscale.Visibility = show;
        var run = RunModel ?? ViewModel.UpscaleModelValue;
        var device = Upscaler.DeviceLabelFor(run);
        UpscaleChipLabel.Text = baked > 0 ? L.F($"Upscaled {baked}×") : stopped ? L.T("Upscaling stopped") : $"{ViewModel.UpscaleScale}× · {device}";
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(UpscaleChip,
            baked > 0 ? L.F($"Saved upscaled {baked}×") : stopped ? L.T("Upscaling stopped") : L.F($"Upscaling {ViewModel.UpscaleScale}× with {Upscaler.ModelName(run)} on the {device}"));
        var available = Upscaler.Available;
        UpscaleSwitch.IsEnabled = available;
        ScaleBox.IsEnabled = available && ViewModel.UpscaleOn;
        HoldSwitch.IsEnabled = available && ViewModel.UpscaleOn;
        ModelBox.IsEnabled = available && ViewModel.UpscaleOn;
        var slow = Upscaler.SlowWarningFor(run);
        UpscaleStatusText.Text = !available ? Upscaler.UnavailableReason
            : slow.Length > 0 ? slow
            : ViewModel.UpscaleOn ? L.F($"Running on the {device} · {Upscaler.DeviceNameFor(run)}")
            : L.F($"Runs on the {device} · {Upscaler.DeviceNameFor(run)}");
        ToolTipService.SetToolTip(UpscaleRow, available ? null : Upscaler.UnavailableReason);
        // A model this device can't run looks disabled and says why.
        foreach (var (item, model) in new[] { (ModelVideoItem, Comicly.Core.UpscaleModel.AnimeVideoV3), (ModelAnime4KItem, Comicly.Core.UpscaleModel.Anime4K) })
        {
            item.IsEnabled = Upscaler.IsAvailable(model);
            ToolTipService.SetToolTip(item, item.IsEnabled ? null : Upscaler.UnavailableReasonFor(model));
        }
    }

    private bool PaneOpen => SidePane.Visibility == Visibility.Visible;

    // W22: the button that opened a pane closes it again.
    private void OnSettingsClick(object sender, RoutedEventArgs e) => TogglePane(chapters: false);

    private void OnChaptersClick(object sender, RoutedEventArgs e) => TogglePane(chapters: true);

    private async void OnExportClick(object sender, RoutedEventArgs e) =>
        await App.MainWindow.ExportChaptersAsync(ViewModel.Ref.SourceId, ViewModel.Ref.Key, [ViewModel.Chapter.Key]);

    private void TogglePane(bool chapters)
    {
        var showingChapters = ChapterPane.Visibility == Visibility.Visible;
        if (PaneOpen && showingChapters == chapters)
        {
            ClosePane();
        }
        else
        {
            OpenPane(chapters);
        }
    }

    // W21: the pane takes the margin beside the page, between the bars, never over them.
    private void LayoutPane()
    {
        if (!PaneOpen)
        {
            return;
        }
        // Wider with larger text, so words stay whole; never more than most of a small window.
        SidePane.Width = Math.Min(Math.Clamp(Root.ActualWidth * 0.2, 320, 420) * Math.Min(TextSize.Scale, 1.7), Math.Max(320, Root.ActualWidth * 0.8));
        SidePane.Margin = new Thickness(0, TopBar.ActualHeight, 0, BottomBar.ActualHeight);
    }

    // W20: the chip shows the title's mode and changes it from a short menu; the pane has the rest.
    private void OnModeChipClick(object sender, RoutedEventArgs e)
    {
        var menu = new MenuFlyout { Placement = FlyoutPlacementMode.BottomEdgeAlignedRight };
        foreach (var option in ReadingModeOption.All)
        {
            var item = new RadioMenuFlyoutItem
            {
                Text = option.Label,
                GroupName = "ReadingMode",
                IsChecked = option.Mode == ViewModel.TitleMode,
            };
            item.Click += async (_, _) =>
            {
                await ViewModel.SetTitleModeAsync(option.Mode);
                SyncPane();
            };
            menu.Items.Add(item);
            if (option.Mode == TitleReadingMode.Automatic)
            {
                menu.Items.Add(new MenuFlyoutSeparator());
            }
        }
        menu.Closed += (_, _) => _menuOpen = false;
        _menuOpen = true;
        menu.ShowAt(ModeButton);
    }

    private bool _menuOpen;

    private void OnClosePaneClick(object sender, RoutedEventArgs e) => ClosePane();

    private async void OpenPane(bool chapters)
    {
        PaneTitle.Text = chapters ? L.T("Chapters") : L.T("Reader settings");
        SettingsPane.Visibility = chapters ? Visibility.Collapsed : Visibility.Visible;
        ChapterPane.Visibility = chapters ? Visibility.Visible : Visibility.Collapsed;
        SidePane.Visibility = Visibility.Visible;
        ShowBars();
        LayoutPane();
        if (chapters)
        {
            var rows = await ViewModel.ChapterListAsync();
            ChapterPane.ItemsSource = rows;
            var current = rows.FirstOrDefault(r => r.Chapter.Key == ViewModel.Chapter.Key);
            ChapterPane.SelectedItem = current;
            if (current is not null)
            {
                ChapterPane.ScrollIntoView(current, ScrollIntoViewAlignment.Leading);
            }
            ChapterPane.Focus(FocusState.Programmatic);
        }
        else
        {
            SyncPane();
            ModeTiles.Children.OfType<ToggleButton>().FirstOrDefault(t => t.IsChecked == true)?.Focus(FocusState.Programmatic);
        }
    }

    private void ClosePane()
    {
        if (!PaneOpen)
        {
            return;
        }
        SidePane.Visibility = Visibility.Collapsed;
        Focus(FocusState.Programmatic);
        ShowBars();
    }

    private async void OnChapterPaneClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is ChapterRow row)
        {
            ClosePane();
            if (row.Chapter.Key != ViewModel.Chapter.Key)
            {
                await ViewModel.OpenChapterAsync(row.Chapter, (int)row.StartPage);
            }
        }
    }

    // R7: page actions --------------------------------------------------------------------------

    private void ShowPageMenu(Point at)
    {
        if (PageAt(at) is not { ImageUrl: { } url } row)
        {
            return;
        }
        var menu = new MenuFlyout();
        var save = new MenuFlyoutItem { Text = L.T("Save image…"), Icon = new FontIcon { Glyph = "" } };
        save.Click += async (_, _) => await SavePageAsync(row);
        var copy = new MenuFlyoutItem { Text = L.T("Copy image"), Icon = new FontIcon { Glyph = "" } };
        copy.Click += async (_, _) => await CopyPageAsync(row);
        var reload = new MenuFlyoutItem { Text = L.T("Reload page"), Icon = new FontIcon { Glyph = "" } };
        reload.Click += (_, _) => ReloadPage(row, url);
        var share = new MenuFlyoutItem { Text = L.T("Share…"), Icon = new FontIcon { Glyph = "\uE72D" } };
        share.Click += async (_, _) => await SharePageAsync(row);
        menu.Items.Add(save);
        menu.Items.Add(share);
        menu.Items.Add(copy);
        menu.Items.Add(new MenuFlyoutSeparator());
        if (UpscaleActive)
        {
            var compare = new MenuFlyoutItem { Text = L.T("Compare with original"), Icon = new FontIcon { Glyph = "\uE7B3" } };
            compare.Click += async (_, _) => await OpenCompareAsync(row);
            menu.Items.Add(compare);
            // R7: this page with the other model, when that one can run here.
            var other = Upscaler.Other(ModelFor(row));
            if (Upscaler.IsAvailable(other))
            {
                var again = new MenuFlyoutItem { Text = L.F($"Upscale again with {Upscaler.ModelName(other)}"), Icon = new FontIcon { Glyph = "\uE945" } };
                again.Click += (_, _) => UpscaleAgain(row, url, other);
                menu.Items.Add(again);
            }
        }
        menu.Items.Add(reload);
        menu.ShowAt(Root, at);
    }

    /// <summary>R7: upscales one page again with the other model; the current version stays until the new one is ready.</summary>
    private void UpscaleAgain(ReaderPageRow row, string url, Comicly.Core.UpscaleModel model)
    {
        _pageModel[url] = model;
        _upscaled.Remove(url);
        if (_stripPages.TryGetValue(row.Index, out var page))
        {
            page.UpscaleAsked = false;
        }
        ScheduleUpscale();
    }

    private ReaderPageRow? PageAt(Point at)
    {
        if (ViewModel.Pages.Count == 0)
        {
            return null;
        }
        if (ViewModel.IsPaged)
        {
            if (ViewModel.CurrentSpread is not { } spread)
            {
                return null;
            }
            if (spread.Second is not { } second)
            {
                return ViewModel.Pages[spread.First];
            }
            // Which half of the pair is under the pointer.
            var right = at.X > Root.ActualWidth / 2;
            var firstIsRight = ViewModel.IsRightToLeft;
            return ViewModel.Pages[right == firstIsRight ? spread.First : second];
        }
        for (var i = 0; i < ViewModel.Pages.Count; i++)
        {
            if (PageList.TryGetElement(i) is not { } element)
            {
                continue;
            }
            var top = element.TransformToVisual(Root).TransformPoint(default).Y;
            if (at.Y >= top && at.Y < top + element.ActualSize.Y * Strip.ZoomFactor)
            {
                return ViewModel.Pages[i];
            }
        }
        return null;
    }

    private async Task<byte[]?> PageBytesAsync(ReaderPageRow row) =>
        row.ImageUrl is { } url ? ImageLoader.CachedPage(url) ?? await ImageLoader.GetPageBytesAsync(url, row.Headers) : null;

    private async Task SavePageAsync(ReaderPageRow row)
    {
        if (await PageBytesAsync(row) is not { } bytes)
        {
            return;
        }
        var extension = ImageExtension(bytes);
        var picker = new FileSavePicker
        {
            SuggestedStartLocation = PickerLocationId.PicturesLibrary,
            SuggestedFileName = SafeFileName($"{ViewModel.Ref.MangaTitle} - {ViewModel.ChapterTitle} - {row.Index + 1:000}"),
        };
        picker.FileTypeChoices.Add(L.T("Image"), [extension]);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickSaveFileAsync().OrExplainAsync() is { } file)
        {
            try
            {
                await FileIO.WriteBytesAsync(file, bytes);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Runtime.InteropServices.COMException)
            {
                await Pickers.ExplainAsync(L.T("The page wasn't saved"), L.F($"Windows couldn't write {file.Name} there: {e.Message}"));
            }
        }
    }

    private async Task CopyPageAsync(ReaderPageRow row)
    {
        if (await PageBytesAsync(row) is not { } bytes)
        {
            return;
        }
        var stream = new InMemoryRandomAccessStream();
        await stream.WriteAsync(bytes.AsBuffer());
        stream.Seek(0);
        var package = new DataPackage();
        package.SetBitmap(RandomAccessStreamReference.CreateFromStream(stream));
        Clipboard.SetContent(package);
    }

    private void ReloadPage(ReaderPageRow row, string url)
    {
        ImageLoader.EvictPage(url);
        _decoded.Remove(url);
        if (ViewModel.IsPaged)
        {
            _ = ShowSpreadAsync();
        }
        else
        {
            ReloadStripPage(row.Index);
        }
    }

    // R8: compare --------------------------------------------------------------------------------

    private double _compareSplit = 0.5;
    private bool _compareDragging;

    private async Task OpenCompareAsync(ReaderPageRow row)
    {
        if (row.ImageUrl is not { } url || await ShownBytesAsync(url, row.Headers) is not { } bytes)
        {
            return;
        }
        var original = await ImageLoader.DecodeAsync(bytes, 0);
        var key = KeyFor(row);
        var path = await LiveUpscaler.CachedAsync(key);
        if (path is null)
        {
            SpreadRing.IsActive = true;
            try
            {
                var (outcome, file) = await Upscaler.UpscalePageAsync(bytes, key.Model, ViewModel.UpscaleScale, 0, CancellationToken.None);
                if (outcome != Upscaler.Outcome.Done || file is null)
                {
                    return;
                }
                path = await App.Core.UpscaleStoreFileAsync(key, file);
            }
            finally
            {
                SpreadRing.IsActive = false;
            }
        }
        var upscaled = await ImageLoader.DecodeFileAsync(path);
        CompareOriginal.Source = original;
        CompareUpscaled.Source = upscaled;
        CompareLeftText.Text = L.F($"Original · {original.PixelWidth} px");
        CompareRightText.Text = $"{Upscaler.ModelName(key.Model)} {ViewModel.UpscaleScale}× · {upscaled.PixelWidth} px";
        _compareSplit = 0.5;
        CompareView.Visibility = Visibility.Visible;
        HideBars();
        LayoutCompare();
        CompareSlider.Value = 50;
        CompareSlider.Focus(FocusState.Programmatic);
    }

    private void CloseCompare()
    {
        CompareView.Visibility = Visibility.Collapsed;
        CompareOriginal.Source = CompareUpscaled.Source = null;
        Focus(FocusState.Programmatic);
    }

    private void OnCloseCompareClick(object sender, RoutedEventArgs e) => CloseCompare();

    private void OnCompareSizeChanged(object sender, SizeChangedEventArgs e) => LayoutCompare();

    private void LayoutCompare()
    {
        if (CompareOriginal.Source is not BitmapImage { PixelHeight: > 0 } page)
        {
            return;
        }
        var width = CompareCanvas.ActualWidth;
        var height = CompareCanvas.ActualHeight;
        var ratio = (double)page.PixelWidth / page.PixelHeight;
        var h = Math.Min(height, width / ratio);
        var w = h * ratio;
        var left = (width - w) / 2;
        var top = (height - h) / 2;
        foreach (var image in new[] { CompareOriginal, CompareUpscaled })
        {
            image.Width = w;
            image.Height = h;
            Canvas.SetLeft(image, left);
            Canvas.SetTop(image, top);
        }
        // The upscaled page shows to the right of the divider.
        var x = left + w * _compareSplit;
        CompareUpscaled.Clip = new RectangleGeometry { Rect = new Rect(w * _compareSplit, 0, Math.Max(0, w * (1 - _compareSplit)), h) };
        CompareLine.Height = height;
        Canvas.SetLeft(CompareLine, x - 1);
        Canvas.SetTop(CompareLine, 0);
        Canvas.SetLeft(CompareHandle, x - 18);
        Canvas.SetTop(CompareHandle, height / 2 - 18);
        CompareLeftLabel.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity));
        Canvas.SetLeft(CompareLeftLabel, x - CompareLeftLabel.DesiredSize.Width - 12);
        Canvas.SetTop(CompareLeftLabel, 16);
        Canvas.SetLeft(CompareRightLabel, x + 12);
        Canvas.SetTop(CompareRightLabel, 16);
    }

    private void MoveDivider(double x)
    {
        if (CompareOriginal.Width is not > 0 || double.IsNaN(CompareOriginal.Width))
        {
            return;
        }
        var left = Canvas.GetLeft(CompareOriginal);
        _compareSplit = Math.Clamp((x - left) / CompareOriginal.Width, 0, 1);
        CompareSlider.Value = _compareSplit * 100;
        LayoutCompare();
    }

    private void OnComparePressed(object sender, PointerRoutedEventArgs e)
    {
        _compareDragging = true;
        CompareCanvas.CapturePointer(e.Pointer);
        MoveDivider(e.GetCurrentPoint(CompareCanvas).Position.X);
    }

    private void OnCompareDrag(object sender, PointerRoutedEventArgs e)
    {
        if (_compareDragging)
        {
            MoveDivider(e.GetCurrentPoint(CompareCanvas).Position.X);
        }
    }

    private void OnCompareReleased(object sender, PointerRoutedEventArgs e)
    {
        _compareDragging = false;
        CompareCanvas.ReleasePointerCapture(e.Pointer);
    }

    // Keyboard and screen readers move the divider with the (nearly invisible) slider.
    private void OnCompareSliderChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (Math.Abs(e.NewValue / 100 - _compareSplit) > 0.001)
        {
            _compareSplit = e.NewValue / 100;
            LayoutCompare();
        }
    }

    // R7: share ---------------------------------------------------------------------------------

    private async Task SharePageAsync(ReaderPageRow row)
    {
        if (await PageBytesAsync(row) is not { } bytes)
        {
            return;
        }
        var name = SafeFileName($"{ViewModel.Ref.MangaTitle} - {ViewModel.ChapterTitle} - {row.Index + 1:000}") + ImageExtension(bytes);
        var folder = await StorageFolder.GetFolderFromPathAsync(Path.GetTempPath());
        var file = await folder.CreateFileAsync(name, CreationCollisionOption.ReplaceExisting);
        await FileIO.WriteBytesAsync(file, bytes);
        var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow);
        var manager = ShareInterop.GetForWindow(hwnd);
        void OnRequested(DataTransferManager sender, DataRequestedEventArgs args)
        {
            sender.DataRequested -= OnRequested;
            args.Request.Data.Properties.Title = name;
            args.Request.Data.SetStorageItems([file]);
        }
        manager.DataRequested += OnRequested;
        ShareInterop.ShowShareUIForWindow(hwnd);
    }

    private static class ShareInterop
    {
        [ComImport]
        [Guid("3A3DCD6C-3EAB-43DC-BCDE-45671CE800C8")]
        [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IDataTransferManagerInterop
        {
            IntPtr GetForWindow([In] IntPtr appWindow, [In] ref Guid riid);
            void ShowShareUIForWindow(IntPtr appWindow);
        }

        private static readonly Guid DataTransferManagerIid = new(0xa5caee9b, 0x8708, 0x49d1, 0x8d, 0x36, 0x67, 0xd2, 0x5a, 0x8d, 0xa0, 0x0c);

        private static IDataTransferManagerInterop Interop => DataTransferManager.As<IDataTransferManagerInterop>();

        public static DataTransferManager GetForWindow(IntPtr hwnd)
        {
            var iid = DataTransferManagerIid;
            return WinRT.MarshalInterface<DataTransferManager>.FromAbi(Interop.GetForWindow(hwnd, ref iid));
        }

        public static void ShowShareUIForWindow(IntPtr hwnd) => Interop.ShowShareUIForWindow(hwnd);
    }

    private static string ImageExtension(byte[] b) => b switch
    {
        [0x89, 0x50, ..] => ".png",
        [0x47, 0x49, ..] => ".gif",
        [0x52, 0x49, 0x46, 0x46, _, _, _, _, 0x57, 0x45, ..] => ".webp",
        [0x42, 0x4D, ..] => ".bmp",
        [_, _, _, _, 0x66, 0x74, 0x79, 0x70, ..] => ".avif",
        _ => ".jpg",
    };

    private static string SafeFileName(string name) =>
        string.Concat(name.Select(c => Path.GetInvalidFileNameChars().Contains(c) ? '_' : c));

    // Keep screen on (Settings › Reader) ---------------------------------------------------------

    [DllImport("kernel32.dll")]
    private static extern uint SetThreadExecutionState(uint flags);

    private const uint EsContinuous = 0x80000000;
    private const uint EsDisplayRequired = 0x00000002;

    private static void KeepScreenOn(bool on) =>
        SetThreadExecutionState(on ? EsContinuous | EsDisplayRequired : EsContinuous);
}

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
/// the left / right half (W16), Ctrl+wheel zoom (W14), right-drag pan (W15) and a right-click menu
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
        Strip.ViewChanged += (_, e) => { if (!e.IsIntermediate) { _zoom.Remove(Strip); } };
        BuildModeTiles();
        PageList.ElementPrepared += OnStripElementPrepared;
        StripLayout.ImageHeight = StripImageHeight;
        StripContent.SizeChanged += (_, a) => { if (a.PreviousSize.Width != a.NewSize.Width) { ResizeStripCells(); } };
        if (InputLog.On)
        {
            Root.AddHandler(PointerPressedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("pressed", e, Root)), handledEventsToo: true);
            Root.AddHandler(PointerReleasedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("released", e, Root)), handledEventsToo: true);
            Root.AddHandler(PointerWheelChangedEvent, new PointerEventHandler((_, e) => InputLog.Pointer("wheel", e, Root)), handledEventsToo: true);
            Strip.ViewChanging += (_, e) => InputLog.Write($"strip changing next={e.NextView.VerticalOffset:F0} final={e.FinalView.VerticalOffset:F0} inertial={e.IsInertial}");
            Strip.ViewChanged += (_, e) => InputLog.Write($"strip changed off={Strip.VerticalOffset:F0} extent={Strip.ExtentHeight:F0} inter={e.IsIntermediate}");
            PageList.ElementPrepared += (_, e) =>
            {
                InputLog.Write($"prepared {e.Index} off={Strip.VerticalOffset:F0} extent={Strip.ExtentHeight:F0} h={((FrameworkElement)e.Element).ActualHeight:F0}");
            };
            PageList.ElementClearing += (_, e) => InputLog.Write($"clearing {PageList.GetElementIndex(e.Element)}");
            var lastFrame = System.Diagnostics.Stopwatch.StartNew();
            var second = System.Diagnostics.Stopwatch.StartNew();
            var (frames, worst) = (0, 0.0);
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += (_, _) =>
            {
                var gap = lastFrame.Elapsed.TotalMilliseconds;
                lastFrame.Restart();
                frames++;
                worst = Math.Max(worst, gap);
                if (second.ElapsedMilliseconds >= 1000)
                {
                    InputLog.Write($"FPS {frames / second.Elapsed.TotalSeconds:F0} worst={worst:F0}ms full={App.MainWindow.IsFullScreen} bars={_barsVisible} wheel={_wheelActive} auto={_autoFrames} off={Strip.VerticalOffset:F0} size={Root.ActualWidth:F0}x{Root.ActualHeight:F0}");
                    (frames, worst) = (0, 0);
                    second.Restart();
                }
                if (gap > 34)
                {
                    InputLog.Write($"UI frame gap {gap:F0} ms off={Strip.VerticalOffset:F0}");
                }
            };
        }
    }

    // W33: strip cells get their final height the moment they're realized. The repeater recycles
    // cells, and one measured first at its old page's height (a text page, a placeholder) and then
    // at the new one's moved everything above the viewport, so the wheel's scroll jumped. Heights
    // come from each page's proportions; pages not loaded yet take the average of the loaded ones.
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

    private void OnStripElementPrepared(ItemsRepeater sender, ItemsRepeaterElementPreparedEventArgs e)
    {
        if (e.Element is not Grid cell)
        {
            return;
        }
        if (cell.Tag is not Image)
        {
            if (cell.Children.OfType<Image>().FirstOrDefault() is not { } image)
            {
                return;
            }
            cell.Tag = image;
            // The loader decodes before it sets the source, so ImageOpened doesn't fire: watch the source.
            image.RegisterPropertyChangedCallback(Image.SourceProperty, (_, _) =>
            {
                SizeStripCell(cell, PageList.GetElementIndex(cell));
                SwapInUpscaled(image);
            });
        }
        SizeStripCell(cell, e.Index);
    }

    private void SizeStripCell(Grid cell, int index)
    {
        if (index < 0 || index >= ViewModel.Pages.Count)
        {
            return;
        }
        if (ViewModel.Pages[index].IsText)
        {
            cell.Height = double.NaN;
            return;
        }
        // A decoded page (loaded now or set from the cache when the cell was rebound) gives its own proportions.
        if (cell.Tag is Image { Source: BitmapImage { PixelWidth: > 0, PixelHeight: > 0 } bitmap }
            && ImageLoader.GetUrl((Image)cell.Tag) == ViewModel.Pages[index].ImageUrl)
        {
            var aspect = (double)bitmap.PixelHeight / bitmap.PixelWidth;
            _estimatedAspect ??= aspect;
            if (!_aspect.TryGetValue(index, out var old) || Math.Abs(old - aspect) > 0.0001)
            {
                var width0 = StripContent.ActualWidth;
                var before = StripImageHeight(index, width0) ?? 0;
                var bottom = (StripLayout.TopOf(index) + before) * Strip.ZoomFactor;
                _aspect[index] = aspect;
                if (bottom <= Strip.VerticalOffset)
                {
                    ShiftWheelScroll(((StripImageHeight(index, width0) ?? 0) - before) * Strip.ZoomFactor);
                }
                StripLayout.Refresh();
            }
        }
        var width = StripContent.ActualWidth;
        cell.Height = width > 0 && StripImageHeight(index, width) is { } height ? height : double.NaN;
        if (InputLog.On)
        {
            var bmp = (cell.Tag as Image)?.Source as BitmapImage;
            InputLog.Write($"size {index} w={width:F0} h={cell.Height:F0} aspect={(_aspect.TryGetValue(index, out var a) ? a : -1):F3} est={_estimatedAspect:F3} bmp={bmp?.PixelWidth}x{bmp?.PixelHeight} url-ok={ImageLoader.GetUrl((Image)cell.Tag!) == ViewModel.Pages[index].ImageUrl}");
        }
    }

    private void ResizeStripCells()
    {
        for (var i = 0; i < ViewModel?.Pages.Count; i++)
        {
            if (PageList.TryGetElement(i) is Grid cell)
            {
                SizeStripCell(cell, i);
            }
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
                _aspect.Clear();
                _estimatedAspect = null;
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
        _pageUpscaler.PageReady += OnUpscaledPageReady;
        Upscaler.Changed += OnUpscalerChanged;
        OnUpscaleChanged();
        ApplySettings();
        KeepScreenOn(ViewModel.Settings.ReaderKeepScreenOn);
        AfterChapterLoaded();
        ShowBars();
        var focused = Focus(FocusState.Programmatic);
        InputLog.Write($"reader open, focus={focused} on={FocusManager.GetFocusedElement(XamlRoot)?.GetType().Name}");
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
            Title = "Mark as completed?",
            Content = new TextBlock
            {
                Text = tracker is null
                    ? $"That was the last page of {ViewModel.MangaTitle}. Mark every chapter read and move it to Completed?"
                    : $"That was the last page of {ViewModel.MangaTitle}. Mark every chapter read, move it to Completed and update {tracker}?",
                TextWrapping = TextWrapping.Wrap,
            },
            PrimaryButtonText = "Yes",
            SecondaryButtonText = "Don't ask again",
            CloseButtonText = "No",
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
                    Title = "Won't ask again",
                    Content = new TextBlock
                    {
                        Text = "You can turn this back on in Settings › Reader › Ask to mark as completed.",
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
        StopWheelScroll();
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
            case nameof(ReaderViewModel.CurrentSpread):
                DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => _ = ShowSpreadAsync());
                SyncSlider();
                break;
            case nameof(ReaderViewModel.CurrentPage):
                SyncSlider();
                if (!ViewModel.IsPaged)
                {
                    ScheduleUpscale();
                }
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
        StripLayout.Spacing = StripSpacing();
        if (!s.ReaderHideBars)
        {
            ShowBars();
        }
        OnPagedSizeChanged();
    }

    /// <summary>Vertical keeps gaps between pages; long strip only with Settings › Gaps.</summary>
    private double StripSpacing() =>
        ViewModel.Settings.ReaderStripGaps || ViewModel.Mode == ReadingMode.Vertical ? 12 : 0;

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
        var bytes = await ImageLoader.GetPageBytesAsync(url, row.Headers);
        if (bytes is null)
        {
            return null;
        }
        var bitmap = await ImageLoader.DecodeAsync(bytes, 0);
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
        if (left.PixelWidth > left.PixelHeight)
        {
            wide.Add(leftRow.Index);
        }
        if (right is not null && right.PixelWidth > right.PixelHeight)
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

    /// <summary>Pages being upscaled again (R7): their new version replaces the old one on screen.</summary>
    private readonly HashSet<string> _replacing = [];

    /// <summary>The model that runs for this title: its choice, or the other one where only that can run.</summary>
    private Comicly.Core.UpscaleModel? RunModel => ViewModel is null ? null : Upscaler.Resolve(ViewModel.UpscaleModelValue);

    private bool UpscaleActive => ViewModel is not null && ViewModel.UpscaleOn && RunModel is not null && ViewModel.ChapterUpscaledScale == 0;

    private Comicly.Core.UpscaleModel ModelFor(ReaderPageRow row) =>
        row.ImageUrl is { } url && _pageModel.TryGetValue(url, out var m) ? m : RunModel ?? ViewModel.UpscaleModelValue;

    private UpscaleKey KeyFor(ReaderPageRow row) => new(
        ViewModel.Ref.SourceId, ViewModel.Ref.Key, ViewModel.Chapter.Key, (uint)row.Index,
        ModelFor(row), (uint)ViewModel.UpscaleScale);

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
        var current = ViewModel.IsPaged && ViewModel.CurrentSpread is { } spread ? spread.First : ViewModel.CurrentPage;
        if (current < 0 || current >= ViewModel.Pages.Count)
        {
            return;
        }
        // A spread shows two pages: count the second one as on screen.
        var ahead = ViewModel.UpscalePagesAhead + (ViewModel.IsPaged && ViewModel.CurrentSpread?.Second is not null ? 1u : 0u);
        var order = App.Core.UpscaleOrder((uint)current, (uint)ViewModel.Pages.Count, ahead, true);
        var skip = ViewModel.UpscaleSkipTallerThan;
        _pageUpscaler.Schedule(order
            .Select(i => ViewModel.Pages[(int)i])
            .Where(r => r.ImageUrl is { } u && !_upscaled.ContainsKey(u))
            .Select(r => new LiveUpscaler.Job(r.ImageUrl!, r.Headers, KeyFor(r), skip)));
    }

    private async void OnUpscaledPageReady(string url, string path)
    {
        var signature = _upscaleSignature;
        BitmapImage bitmap;
        try
        {
            bitmap = await ImageLoader.DecodeAsync(await File.ReadAllBytesAsync(path), 0);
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
        if (ViewModel.IsPaged)
        {
            if (_showingOriginal)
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
        }
        else
        {
            var replace = _replacing.Remove(url);
            foreach (var row in ViewModel.Pages.Where(r => r.ImageUrl == url))
            {
                if (PageList.TryGetElement(row.Index) is Panel cell && cell.Children.OfType<Image>().FirstOrDefault() is { } image)
                {
                    if (replace && ImageLoader.GetUrl(image) == url)
                    {
                        image.Source = bitmap;
                    }
                    else
                    {
                        SwapInUpscaled(image);
                    }
                }
            }
        }
        UpdateUpscaleStatus();
    }

    /// <summary>Strip: the loader just set (or recycled) a page; show its upscaled version if there is one.</summary>
    private void SwapInUpscaled(Image image)
    {
        if (!UpscaleActive || ViewModel.IsPaged || ImageLoader.GetUrl(image) is not { } url
            || !_upscaled.TryGetValue(url, out var bitmap) || ReferenceEquals(image.Source, bitmap))
        {
            return;
        }
        if (image.Source is BitmapImage current && _upscaleFactor.TryGetValue(current, out _))
        {
            return;
        }
        image.Source = bitmap;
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
        var sum = ratios.Sum();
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
            images[i].Height = pageHeight;
            images[i].Width = pageHeight * ratios[i];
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

    // Strip modes -------------------------------------------------------------------------------

    private async Task ScrollToPendingAsync()
    {
        var page = ViewModel.PendingScrollPage;
        if (page < 0)
        {
            Strip.ChangeView(0, 0, 1, disableAnimation: true);
            return;
        }
        await Task.Yield();
        ScrollStripTo(page);
        ViewModel.ScrolledToPending();
    }

    // The strip layout knows every page's position (W33), so jumps go straight there.
    private void ScrollStripTo(int page)
    {
        StopWheelScroll();
        Strip.UpdateLayout();
        var top = PageList.TransformToVisual(StripContent).TransformPoint(default).Y + StripLayout.TopOf(page);
        Strip.ChangeView(null, top * Strip.ZoomFactor, null, disableAnimation: true);
    }

    // The page on screen is the last one whose top is above the middle of the viewport; at the very
    // bottom it is the last page (which marks the chapter read).
    private async void OnStripViewChanged(object? sender, ScrollViewerViewChangedEventArgs e)
    {
        if (ViewModel is null || !ViewModel.IsStrip || ViewModel.Pages.Count == 0 || ViewModel.PendingScrollPage >= 0)
        {
            return;
        }
        int page;
        if (Strip.ScrollableHeight > 0 && Strip.VerticalOffset >= Strip.ScrollableHeight - 2)
        {
            page = ViewModel.Pages.Count - 1;
        }
        else
        {
            var middle = (Strip.VerticalOffset + Strip.ViewportHeight / 2) / Strip.ZoomFactor;
            page = Math.Clamp(StripLayout.IndexAt(middle - PageList.TransformToVisual(StripContent).TransformPoint(default).Y), 0, ViewModel.Pages.Count - 1);
        }
        if (page >= 0 && page != ViewModel.CurrentPage)
        {
            await ViewModel.ReportPageAsync(page);
            Preload();
        }
        if (!e.IsIntermediate && ViewModel.Settings.ReaderHideBars && _barsVisible && !_pointerNearEdge)
        {
            HideBars();
        }
    }

    private void OnRetryStripPageClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Parent: FrameworkElement { Parent: Panel cell } }
            && cell.Children.OfType<Image>().FirstOrDefault() is { } image)
        {
            ImageLoader.Reload(image);
        }
    }

    /// <summary>One screen forward or back in the strip (clicks, Space, Page Up / Down).</summary>
    private void ScrollStripBy(int direction)
    {
        StopWheelScroll();
        Strip.ChangeView(null, Strip.VerticalOffset + direction * Strip.ViewportHeight * 0.85, null, disableAnimation: false);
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
            case VirtualKey.Left:
                await LeftAsync();
                break;
            case VirtualKey.Right:
                await RightAsync();
                break;
            case VirtualKey.Down when paged:
            case VirtualKey.PageDown:
                await ForwardAsync();
                break;
            case VirtualKey.Up when paged:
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
        if (viewer == Strip && point.PointerDeviceType == PointerDeviceType.Mouse
            && !point.Properties.IsHorizontalMouseWheel && delta != 0 && delta % 120 == 0)
        {
            e.Handled = true;
            WheelScroll(delta);
        }
    }

    // W33: smooth wheel scrolling. Each notch moves the target; the view eases towards it, so a
    // notch arriving mid-motion just extends the same motion (no restart, no leap).
    private const double WheelEase = 0.09; // seconds; time constant of the ease
    private bool _wheelActive;
    private double _wheelPos;
    private double _wheelTarget;
    private readonly System.Diagnostics.Stopwatch _wheelClock = new();

    private void WheelScroll(int delta)
    {
        if (!_wheelActive)
        {
            _wheelPos = _wheelTarget = Strip.VerticalOffset;
            _wheelActive = true;
            _wheelClock.Restart();
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += OnWheelFrame;
        }
        var lines = SmoothScroll.WheelLines();
        var step = lines <= 0 ? Strip.ViewportHeight * 0.85 : lines * 48.0;
        _wheelTarget = Math.Clamp(_wheelTarget - delta / 120.0 * step, 0, Strip.ScrollableHeight);
    }

    private void OnWheelFrame(object? sender, object e)
    {
        var dt = Math.Min(_wheelClock.Elapsed.TotalSeconds, 0.05);
        _wheelClock.Restart();
        _wheelTarget = Math.Clamp(_wheelTarget, 0, Strip.ScrollableHeight);
        var remaining = _wheelTarget - _wheelPos;
        if (Math.Abs(remaining) < 0.5)
        {
            _wheelPos = _wheelTarget;
            Strip.ChangeView(null, _wheelPos, null, disableAnimation: true);
            StopWheelScroll();
            return;
        }
        _wheelPos += remaining * (1 - Math.Exp(-dt / WheelEase));
        Strip.ChangeView(null, _wheelPos, null, disableAnimation: true);
    }

    private void StopWheelScroll()
    {
        if (_wheelActive)
        {
            _wheelActive = false;
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering -= OnWheelFrame;
        }
    }

    /// <summary>A page above the view changed height and the strip kept the view anchored.</summary>
    private void ShiftWheelScroll(double by)
    {
        if (_autoFrames)
        {
            _autoY += by;
        }
        if (_wheelActive)
        {
            _wheelPos += by;
            _wheelTarget += by;
        }
    }


    private (double Zoom, double X, double Y) CurrentZoom(ScrollViewer viewer) =>
        _zoom.TryGetValue(viewer, out var z) ? z : (viewer.ZoomFactor, viewer.HorizontalOffset, viewer.VerticalOffset);

    private void ZoomAt(ScrollViewer viewer, Point at, int delta)
    {
        var (zoom, x, y) = CurrentZoom(viewer);
        var target = Math.Clamp(zoom * Math.Pow(1.25, delta / 120.0), viewer.MinZoomFactor, viewer.MaxZoomFactor);
        // Keep the content point under the pointer where it is.
        var contentX = (x + at.X) / zoom;
        var contentY = (y + at.Y) / zoom;
        var newX = Math.Max(0, contentX * target - at.X);
        var newY = Math.Max(0, contentY * target - at.Y);
        _zoom[viewer] = (target, newX, newY);
        viewer.ChangeView(newX, newY, (float)target, disableAnimation: true);
    }

    /// <summary>Ctrl+plus / Ctrl+minus / Ctrl+0 (from the window): zoom the page around the middle of the view.</summary>
    public void ZoomPage(int step)
    {
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        if (step == 0)
        {
            _zoom.Remove(viewer);
            viewer.ChangeView(null, null, 1, disableAnimation: true);
            return;
        }
        ZoomAt(viewer, new Point(viewer.ViewportWidth / 2, viewer.ViewportHeight / 2), step * 120);
    }

    private void ResetZoom()
    {
        _zoom.Clear();
        Paged.ChangeView(0, 0, 1, disableAnimation: true);
    }

    // W15: right-drag pans; a right click that didn't move opens the page menu (R7).
    private bool _rightDown;
    private bool _panned;
    private Point _panStart;
    private (double X, double Y) _panOrigin;
    private const double DragThreshold = 4;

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
        }
        AutoScrollMark.Visibility = Visibility.Collapsed;
        Root.ReleasePointerCaptures();
    }

    private void OnAutoScrollFrame(object? sender, object e)
    {
        var dt = Math.Min(_autoClock.Elapsed.TotalSeconds, 0.05);
        _autoClock.Restart();
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        var vx = SmoothScroll.AutoSpeed(_autoPointer.X - _autoAnchor.X);
        var vy = SmoothScroll.AutoSpeed(_autoPointer.Y - _autoAnchor.Y);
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
        if (point.Properties.IsLeftButtonPressed && !IsInside(e.OriginalSource as DependencyObject, TopBar, BottomBar, SidePane, CompareView))
        {
            _suppressTap = false;
            StartHold();
            _pagePressed = true;
            return;
        }
        if (!point.Properties.IsRightButtonPressed)
        {
            return;
        }
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        _rightDown = true;
        _panned = false;
        _panStart = point.Position;
        _panOrigin = (viewer.HorizontalOffset, viewer.VerticalOffset);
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
        var position = current.Position;
        var dx = position.X - _panStart.X;
        var dy = position.Y - _panStart.Y;
        if (!_panned && Math.Abs(dx) < DragThreshold && Math.Abs(dy) < DragThreshold)
        {
            return;
        }
        _panned = true;
        var viewer = ViewModel.IsPaged ? Paged : Strip;
        _zoom.Remove(viewer);
        viewer.ChangeView(_panOrigin.X - dx, _panOrigin.Y - dy, null, disableAnimation: true);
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
        if (!panned)
        {
            ShowPageMenu(e.GetCurrentPoint(Root).Position);
        }
    }

    private void EndPan()
    {
        _rightDown = false;
        _panned = false;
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

    // W16: a click on the left / right half turns the page (Settings › Tap zones).
    private async void OnRootTapped(object sender, TappedRoutedEventArgs e)
    {
        if (IsInside(e.OriginalSource as DependencyObject, TopBar, BottomBar, EndPage, SpreadFailed, SidePane, CompareView))
        {
            return;
        }
        InputLog.Write($"tapped left={_lastPressLeft} auto={_autoScroll} sinceMiddle={(DateTimeOffset.UtcNow - _lastMiddle).TotalMilliseconds:F0}ms");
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
        var x = e.GetPosition(Root).X;
        var width = Root.ActualWidth;
        var s = ViewModel.Settings;
        var zone = s.ReaderTapZones switch
        {
            TapZones.Halves => x < width / 2 ? -1 : 1,
            TapZones.Edges => x < width / 3 ? -1 : x > width * 2 / 3 ? 1 : 0,
            _ => 0,
        };
        if (s.ReaderInvertTapZones)
        {
            zone = -zone;
        }
        switch (zone)
        {
            case -1:
                await LeftAsync();
                break;
            case 1:
                await RightAsync();
                break;
            default:
                if (_barsVisible)
                {
                    HideBars();
                }
                else
                {
                    ShowBars();
                }
                break;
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
        (TitleReadingMode.RightToLeft, "Right to left", "\uE736"),
        (TitleReadingMode.LeftToRight, "Left to right", "\uE736"),
        (TitleReadingMode.Vertical, "Vertical", "\uE8A9"),
        (TitleReadingMode.Webtoon, "Long strip", "\uE7C3"),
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
        var signature = $"{UpscaleActive}|{RunModel}|{ViewModel.UpscaleScale}";
        if (signature != _upscaleSignature)
        {
            _upscaleSignature = signature;
            _pageModel.Clear();
            _replacing.Clear();
            _upscaled.Clear();
            _upscaledOrder.Clear();
            _pageUpscaler.Clear();
            if (ViewModel.IsPaged)
            {
                _ = ShowSpreadAsync();
            }
            else
            {
                // Put the originals back; the upscaled pages come in again.
                for (var i = 0; i < ViewModel.Pages.Count; i++)
                {
                    if (PageList.TryGetElement(i) is Panel cell && cell.Children.OfType<Image>().FirstOrDefault() is { Source: BitmapImage b } image && _upscaleFactor.TryGetValue(b, out _))
                    {
                        ImageLoader.Reload(image);
                    }
                }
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
        UpscaleChipLabel.Text = baked > 0 ? $"Upscaled {baked}×" : stopped ? "Upscaling stopped" : $"{ViewModel.UpscaleScale}× · {device}";
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(UpscaleChip,
            baked > 0 ? $"Saved upscaled {baked}×" : stopped ? "Upscaling stopped" : $"Upscaling {ViewModel.UpscaleScale}× with {Upscaler.ModelName(run)} on the {device}");
        var available = Upscaler.Available;
        UpscaleSwitch.IsEnabled = available;
        ScaleBox.IsEnabled = available && ViewModel.UpscaleOn;
        HoldSwitch.IsEnabled = available && ViewModel.UpscaleOn;
        ModelBox.IsEnabled = available && ViewModel.UpscaleOn;
        var slow = Upscaler.SlowWarningFor(run);
        UpscaleStatusText.Text = !available ? Upscaler.UnavailableReason
            : slow.Length > 0 ? slow
            : $"{(ViewModel.UpscaleOn ? "Running" : "Runs")} on the {device} · {Upscaler.DeviceNameFor(run)}";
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
        SidePane.Width = Math.Clamp(Root.ActualWidth * 0.2, 320, 420);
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
        PaneTitle.Text = chapters ? "Chapters" : "Reader settings";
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
        var save = new MenuFlyoutItem { Text = "Save image…", Icon = new FontIcon { Glyph = "" } };
        save.Click += async (_, _) => await SavePageAsync(row);
        var copy = new MenuFlyoutItem { Text = "Copy image", Icon = new FontIcon { Glyph = "" } };
        copy.Click += async (_, _) => await CopyPageAsync(row);
        var reload = new MenuFlyoutItem { Text = "Reload page", Icon = new FontIcon { Glyph = "" } };
        reload.Click += (_, _) => ReloadPage(row, url);
        var share = new MenuFlyoutItem { Text = "Share…", Icon = new FontIcon { Glyph = "\uE72D" } };
        share.Click += async (_, _) => await SharePageAsync(row);
        menu.Items.Add(save);
        menu.Items.Add(share);
        menu.Items.Add(copy);
        menu.Items.Add(new MenuFlyoutSeparator());
        if (UpscaleActive)
        {
            var compare = new MenuFlyoutItem { Text = "Compare with original", Icon = new FontIcon { Glyph = "\uE7B3" } };
            compare.Click += async (_, _) => await OpenCompareAsync(row);
            menu.Items.Add(compare);
            // R7: this page with the other model, when that one can run here.
            var other = Upscaler.Other(ModelFor(row));
            if (Upscaler.IsAvailable(other))
            {
                var again = new MenuFlyoutItem { Text = $"Upscale again with {Upscaler.ModelName(other)}", Icon = new FontIcon { Glyph = "\uE945" } };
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
        _replacing.Add(url);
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
        picker.FileTypeChoices.Add("Image", [extension]);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickSaveFileAsync() is { } file)
        {
            await FileIO.WriteBytesAsync(file, bytes);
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
        else if (PageList.TryGetElement(row.Index) is Panel cell && cell.Children.OfType<Image>().FirstOrDefault() is { } image)
        {
            ImageLoader.Reload(image);
        }
    }

    // R8: compare --------------------------------------------------------------------------------

    private double _compareSplit = 0.5;
    private bool _compareDragging;

    private async Task OpenCompareAsync(ReaderPageRow row)
    {
        if (row.ImageUrl is not { } url || await PageBytesAsync(row) is not { } bytes)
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
                var (outcome, png) = await Upscaler.UpscalePageAsync(bytes, key.Model, ViewModel.UpscaleScale, 0, CancellationToken.None);
                if (outcome != Upscaler.Outcome.Done || png is null)
                {
                    return;
                }
                path = await App.Core.UpscaleStoreAsync(key, png);
            }
            finally
            {
                SpreadRing.IsActive = false;
            }
        }
        var upscaled = await ImageLoader.DecodeAsync(await File.ReadAllBytesAsync(path), 0);
        CompareOriginal.Source = original;
        CompareUpscaled.Source = upscaled;
        CompareLeftText.Text = $"Original · {original.PixelWidth} px";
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

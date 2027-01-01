using System.ComponentModel;
using System.Runtime.InteropServices;
using Comicly.Services;
using Comicly.ViewModels;
using Comicly.Views;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media.Animation;
using Microsoft.UI.Xaml.Navigation;
using Windows.Graphics;

namespace Comicly;

public sealed partial class MainWindow : Window
{
    private readonly ShellViewModel _shell;
    private readonly ThemeService _theme;
    private bool _syncingSelection;

    private static readonly Dictionary<string, Type> TopLevelPages = new()
    {
        ["library"] = typeof(LibraryPage),
        ["updates"] = typeof(UpdatesPage),
        ["downloads"] = typeof(DownloadsPage),
        ["browse"] = typeof(BrowsePage),
        ["history"] = typeof(HistoryPage),
        ["search"] = typeof(SearchPage),
        ["settings"] = typeof(SettingsPage),
    };

    // Ctrl+1…5 (design 2.2): Library, Browse, History, Search, Settings.
    private static readonly string[] NumberedDestinations = ["library", "browse", "history", "search", "settings"];

    public MainWindow(ShellViewModel shell)
    {
        _shell = shell;
        try
        {
            InitializeComponent();
            IncognitoNavIcon.Data = Icons.IncognitoGeometry();
        }
        catch (Microsoft.UI.Xaml.Markup.XamlParseException)
        {
            XamlDiagnostics.Explain("MainWindow.xaml");
            throw;
        }

        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);
        // W5.3: pages can react to a press anywhere in the window, the title bar's empty (caption)
        // area included, which XAML never sees.
        RootGrid.AddHandler(UIElement.PointerPressedEvent,
            new PointerEventHandler((_, e) => PointerPressedAnywhere?.Invoke(e.OriginalSource)), true);
        Microsoft.UI.Input.InputNonClientPointerSource.GetForWindowId(AppWindow.Id).PointerPressed +=
            (_, _) => DispatcherQueue.TryEnqueue(() => PointerPressedAnywhere?.Invoke(null));
        InitZoom();
        AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "Comicly.ico"));
        AppWindow.Title = "Comicly";
        SizeAndCenter(1280, 800);

        _theme = new ThemeService(this, RootGrid);
        _theme.Apply(_shell.Settings);
        RootGrid.ActualThemeChanged += (_, _) => _theme.Apply(_shell.Settings);

        SmoothScroll.Initialize(RootGrid, AutoScrollMark);
        QuietFocusReturn.Attach(RootGrid);
        _shell.PropertyChanged += OnShellPropertyChanged;
        _shell.FoldersRefreshed += (_, _) => RebuildFolderItems();
        _shell.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(ShellViewModel.LastError) && _shell.LastError is { } error)
            {
                CrashLog.Note("Shell: " + error);
                StartupInfoBar.Title = L.T("Something went wrong");
                StartupInfoBar.Message = error;
                StartupInfoBar.IsOpen = true;
            }
        };
    }

    public async Task InitializeAsync()
    {
        await _shell.LoadAsync();
        RebuildFolderItems();
        _theme.Apply(_shell.Settings);
        await LoadIncognitoAsync();

        if (_shell.StartupError is { } error)
        {
            StartupInfoBar.Message = L.F($"Comicly is running without saving changes this time. {error}");
            StartupInfoBar.IsOpen = true;
        }

        CrashInfoBar.IsOpen = Services.CrashLog.LastRunCrashed && _shell.StartupError is null;
        Closed += (_, _) =>
        {
            Services.DeviceSync.Finish();
            Services.CrashLog.EndSession();
        };
        Services.SessionEnd.Watch(WinRT.Interop.WindowNative.GetWindowHandle(this));

        Navigate("library");
        ReturnAfterUpdate();
        ShowUpdate();
        Services.AppUpdate.Updater.PropertyChanged += (_, _) => DispatcherQueue.TryEnqueue(ShowUpdate);
        await StartOnboardingAsync();
    }

    // Updates of Comicly itself ----------------------------------------------------------------

    private void ShowUpdate()
    {
        var u = Services.AppUpdate.Updater;
        UpdateNavItem.Visibility = u.HasUpdate ? Visibility.Visible : Visibility.Collapsed;
        UpdateNavItem.Content = u.Label;
        UpdateNavItem.IsEnabled = u.CanStart;
        UpdateBadge.Visibility = u.CanStart ? Visibility.Visible : Visibility.Collapsed;
        AutomationProperties.SetName(UpdateNavItem, u.Label);
        ToolTipService.SetToolTip(UpdateNavItem, u.Hint);
    }

    /// <summary>Where the reader is, for the start after an update.</summary>
    public Services.Whereabouts Whereabouts()
    {
        var (tag, folder) = CurrentDestination();
        var title = (ContentFrame.Content as TitlePage)?.ViewModel.Ref;
        return new(tag, folder, title?.SourceId, title?.Key, title?.Title);
    }

    private void ReturnAfterUpdate()
    {
        if (App.Prefs.Reopen is not { } at)
        {
            return;
        }
        App.Prefs.Reopen = null;
        App.Prefs.Save();
        Navigate(at.Tag, at.Tag == "library" ? at.Folder : null);
        if (at is { SourceId: { } source, Key: { } key })
        {
            NavigateSub(typeof(TitlePage), new TitleRef(source, key, at.Title));
        }
    }

    private void OnOpenCrashFolderClick(object sender, RoutedEventArgs e)
    {
        Services.CrashLog.OpenFolder();
        CrashInfoBar.IsOpen = false;
    }

    /// <summary>The page on screen.</summary>
    public object? CurrentPage => ContentFrame.Content;

    // Your own comics dropped anywhere on the window go to the library (a page with a use of its own for files handles them first).
    private void OnDragOver(object sender, DragEventArgs e)
    {
        if (!e.Handled && OnboardingHost.Visibility != Visibility.Visible && !OwnFiles.Busy
            && e.DataView.Contains(Windows.ApplicationModel.DataTransfer.StandardDataFormats.StorageItems))
        {
            e.AcceptedOperation = Windows.ApplicationModel.DataTransfer.DataPackageOperation.Link;
            e.DragUIOverride.Caption = L.T("Add to library");
        }
    }

    private async void OnDrop(object sender, DragEventArgs e)
    {
        if (e.Handled || !e.DataView.Contains(Windows.ApplicationModel.DataTransfer.StandardDataFormats.StorageItems))
        {
            return;
        }
        e.Handled = true;
        var folder = (ContentFrame.Content as LibraryPage)?.FolderId;
        var items = await e.DataView.GetStorageItemsAsync();
        await OwnFiles.AddAsync(items.Select(i => i.Path), folder);
    }

    private IncognitoViewModel? _incognito;

    private void UpdateIncognito()
    {
        var on = _incognito?.Incognito ?? _shell.Settings.Incognito;
        IncognitoBadge.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        IncognitoSwitch.IsOn = on;
        var state = on ? L.T("on") : L.T("off");
        AutomationProperties.SetName(IncognitoNavItem, L.F($"Incognito mode, {state}"));
        ToolTipService.SetToolTip(IncognitoNavItem, on ? L.T("Incognito mode: on. History and tracker sync are paused") : L.T("Incognito mode: off"));
    }

    private async Task LoadIncognitoAsync()
    {
        _incognito = new IncognitoViewModel(App.Core);
        await _incognito.LoadAsync();
        _incognito.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(IncognitoViewModel.Incognito))
            {
                UpdateIncognito();
            }
        };
        UpdateIncognito();
    }

    private void ToggleIncognito()
    {
        if (_incognito is { IsLoaded: true } vm)
        {
            vm.Incognito = !vm.Incognito;
        }
    }

    private bool OnboardingVisible => OnboardingHost.Visibility == Visibility.Visible;

    // Pending onboarding steps cover the shell until they are done or skipped.
    private async Task StartOnboardingAsync()
    {
        var onboarding = new OnboardingViewModel(App.OnboardingStore);
        await onboarding.LoadAsync();
        if (!onboarding.IsActive)
        {
            return;
        }
        onboarding.Finished += (_, _) =>
        {
            OnboardingHost.Visibility = Visibility.Collapsed;
            Nav.Visibility = Visibility.Visible;
            TitleSearchBox.IsEnabled = true;
            CompactSearchButton.IsEnabled = true;
            TitleSearchBox.Opacity = 1;
            AppTitleBar.IsBackButtonVisible = true;
            Navigate("library");
        };
        OnboardingHost.Attach(onboarding);
        Nav.Visibility = Visibility.Collapsed;
        TitleSearchBox.IsEnabled = false;
        CompactSearchButton.IsEnabled = false;
        // B13: a disabled box still looked usable; hide it (keeping its space) and the back button.
        TitleSearchBox.Opacity = 0;
        AppTitleBar.IsBackButtonVisible = false;
        OnboardingHost.Visibility = Visibility.Visible;
    }

    /// <summary>
    /// Opens a top-level destination. From the pane it clears the back stack like the platform's own
    /// apps; from a button on a page (Library › Updates, "Show downloads") <paramref name="keepBack"/>
    /// keeps it, so Back and Esc return to that page (W37).
    /// </summary>
    public void Navigate(string tag, object? parameter = null, bool keepBack = false)
    {
        if (!TopLevelPages.TryGetValue(tag, out var page))
        {
            return;
        }
        ContentFrame.Navigate(page, parameter, keepBack ? new DrillInNavigationTransitionInfo() : new EntranceNavigationTransitionInfo());
        if (!keepBack)
        {
            ContentFrame.BackStack.Clear();
        }
        UpdateBackButton();
        // W3: Navigated ran while the old page was still on the back stack and picked the old tab.
        SyncSelection();
    }

    /// <summary>Opens a sub page (Settings › Appearance, Coming soon …) that Back returns from.</summary>
    public void NavigateSub(Type page, object? parameter = null) =>
        ContentFrame.Navigate(page, parameter, new DrillInNavigationTransitionInfo());

    /// <summary>Shows another page in place of the current one (Back skips the replaced page).</summary>
    public void ReplaceSub(Type page, object? parameter = null)
    {
        ContentFrame.Navigate(page, parameter, new SuppressNavigationTransitionInfo());
        if (ContentFrame.BackStack.Count > 0)
        {
            ContentFrame.BackStack.RemoveAt(ContentFrame.BackStack.Count - 1);
        }
    }

    public void OpenLibraryFolder(long? folderId) => Navigate("library", folderId);

    /// <summary>Lets the user pick one or more source files (.aix). Empty when cancelled.</summary>
    public async Task<IReadOnlyList<BrowseViewModel.SourceFile>> PickSourceFilesAsync()
    {
        var picker = new Windows.Storage.Pickers.FileOpenPicker();
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add(".aix");
        var files = await picker.PickMultipleFilesAsync().OrExplainAsync() ?? [];
        var result = new List<BrowseViewModel.SourceFile>();
        foreach (var file in files)
        {
            try
            {
                result.Add(new BrowseViewModel.SourceFile(file.Name, await File.ReadAllBytesAsync(file.Path)));
            }
            catch (IOException e)
            {
                // An unreadable file still shows up in the summary as failed.
                CrashLog.Note($"Couldn't read source file {file.Name}: {e.Message}");
                result.Add(new BrowseViewModel.SourceFile(file.Name, []));
            }
        }
        return result;
    }

    // Reader (M2, W13) ---------------------------------------------------------------------------

    /// <summary>The reader hides the navigation pane while it is open, so pages get the whole width.</summary>
    public void SetReaderMode(bool on)
    {
        Nav.IsPaneVisible = !on;
        // The empty header row still takes space above the content.
        Nav.AlwaysShowHeader = !on;
        // Closed InfoBars keep their top margin: a band above the reader.
        StartupInfoBar.Visibility = on && !StartupInfoBar.IsOpen ? Visibility.Collapsed : Visibility.Visible;
        CrashInfoBar.Visibility = on && !CrashInfoBar.IsOpen ? Visibility.Collapsed : Visibility.Visible;
        FlattenContentHost(on);
        if (on && Environment.GetEnvironmentVariable("COMICLY_DATA_DIR") is not null)
        {
            // Test runs: log what sits around the reader (W13 edge to edge).
            DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, LogReaderHost);
        }
        if (!on)
        {
            SetFullScreen(false);
        }
    }

    private void LogReaderHost()
    {
        var lines = new List<string> { "Reader host (ContentFrame up to the window):" };
        for (DependencyObject? e = ContentFrame; e is not null; e = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(e))
        {
            if (e is FrameworkElement f)
            {
                var padding = f switch { Control c => c.Padding, Grid g => g.Padding, Border b => b.Padding, _ => default };
                lines.Add($"  {f.GetType().Name} '{f.Name}' offset={f.ActualOffset} size={f.ActualWidth:0}x{f.ActualHeight:0} margin={f.Margin} padding={padding}");
            }
        }
        Services.CrashLog.Note(string.Join("\n", lines));
    }

    // NavigationView frames its content with a margin, border and rounded corner; the reader's
    // pages go edge to edge, so those are taken off while it is open and put back after.
    private readonly Dictionary<FrameworkElement, (Thickness Margin, Thickness? Border, CornerRadius? Corner)> _contentChrome = [];

    private void FlattenContentHost(bool flat)
    {
        if (!flat)
        {
            foreach (var (element, chrome) in _contentChrome)
            {
                element.Margin = chrome.Margin;
                switch (element)
                {
                    case Grid g:
                        g.BorderThickness = chrome.Border ?? default;
                        g.CornerRadius = chrome.Corner ?? default;
                        break;
                    case Border b:
                        b.BorderThickness = chrome.Border ?? default;
                        b.CornerRadius = chrome.Corner ?? default;
                        break;
                }
            }
            _contentChrome.Clear();
            return;
        }
        for (DependencyObject? e = ContentFrame; e is not null && !ReferenceEquals(e, Nav); e = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(e))
        {
            if (e is not FrameworkElement element || _contentChrome.ContainsKey(element))
            {
                continue;
            }
            switch (element)
            {
                case Grid g:
                    _contentChrome[g] = (g.Margin, g.BorderThickness, g.CornerRadius);
                    g.BorderThickness = default;
                    g.CornerRadius = default;
                    break;
                case Border b:
                    _contentChrome[b] = (b.Margin, b.BorderThickness, b.CornerRadius);
                    b.BorderThickness = default;
                    b.CornerRadius = default;
                    break;
                default:
                    _contentChrome[element] = (element.Margin, null, null);
                    break;
            }
            element.Margin = default;
        }
    }

    private FullScreenWindow? _fullScreen;

    public bool IsFullScreen => _fullScreen?.IsOn == true;

    /// <summary>W13: full screen shows the reader alone: no title bar, no navigation.</summary>
    public void SetFullScreen(bool on)
    {
        if (on == IsFullScreen)
        {
            return;
        }
        _fullScreen ??= new FullScreenWindow(this);
        if (on)
        {
            _fullScreen.Enter();
        }
        else
        {
            _fullScreen.Exit();
        }
        AppTitleBar.Visibility = on ? Visibility.Collapsed : Visibility.Visible;
    }

    /// <summary>A press anywhere in the window: what was pressed, or null for the title bar's caption.</summary>
    public event Action<object?>? PointerPressedAnywhere;

    public bool GoBack()
    {
        if (!ContentFrame.CanGoBack)
        {
            return false;
        }
        ContentFrame.GoBack();
        return true;
    }

    private void OnShellPropertyChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(ShellViewModel.Settings))
        {
            _theme.Apply(_shell.Settings);
            UpdateIncognito();
        }
    }

    // Folder items under Library: "All" first, then the core's folders.
    private void RebuildFolderItems()
    {
        var current = LibraryNavItem.MenuItems.OfType<NavigationViewItem>().Select(i => i.Tag).OfType<NavFolderViewModel>()
            .Select(f => (f.Id, f.Name, f.Count, f.IsTracker));
        var next = _shell.Folders.Select(f => (f.Id, f.Name, f.Count, f.IsTracker));
        if (current.SequenceEqual(next))
        {
            return;
        }

        LibraryNavItem.MenuItems.Clear();
        foreach (var folder in _shell.Folders)
        {
            LibraryNavItem.MenuItems.Add(CreateFolderItem(folder));
        }
        // NavigationView doesn't always realize children added to an item that is already
        // expanded; collapsing and expanding again makes it re-create them.
        if (LibraryNavItem.IsExpanded)
        {
            LibraryNavItem.IsExpanded = false;
            LibraryNavItem.IsExpanded = true;
        }
        SyncSelection();
    }

    private static NavigationViewItem CreateFolderItem(NavFolderViewModel folder)
    {
        var content = new Grid { ColumnSpacing = 8 };
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        content.Children.Add(new TextBlock { Text = folder.Name, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis, VerticalAlignment = VerticalAlignment.Center });
        var count = new TextBlock
        {
            Text = folder.CountText,
            Style = (Style)Application.Current.Resources["TertiaryCaptionTextStyle"],
            VerticalAlignment = VerticalAlignment.Center,
        };
        Grid.SetColumn(count, 1);
        content.Children.Add(count);

        // W9: folders are plain text rows, shorter and smaller than the destinations above them.
        var item = new NavigationViewItem
        {
            Content = content,
            Tag = folder,
        };
        item.Resources["NavigationViewItemOnLeftMinHeight"] = 30.0;
        AutomationProperties.SetName(item, folder.AutomationName);
        AutomationProperties.SetAutomationId(item, folder.IsAll ? "Folder_all" : $"Folder_{folder.Id}");
        return item;
    }

    private void OnNavItemInvoked(NavigationView sender, NavigationViewItemInvokedEventArgs args)
    {
        if (_syncingSelection)
        {
            return;
        }
        if (ReferenceEquals(args.InvokedItemContainer, UpdateNavItem))
        {
            _ = Services.AppUpdate.InstallAsync();
            return;
        }
        if (ReferenceEquals(args.InvokedItemContainer, IncognitoNavItem))
        {
            ToggleIncognito();
            return;
        }
        // W8: ItemInvoked comes before the pane selects the clicked item; with nothing selected
        // the bar appears on the new item instead of sliding there from the old one.
        if (!ReferenceEquals(Nav.SelectedItem, args.InvokedItemContainer))
        {
            Nav.SelectedItem = null;
        }
        var invoked = args.InvokedItemContainer?.Tag;
        if (ReferenceEquals(args.InvokedItemContainer, LibraryNavItem))
        {
            // U5: the click toggled the folder list; going to Library should show it, so open it
            // again after the toggle. The chevron still collapses it.
            DispatcherQueue.TryEnqueue(() => LibraryNavItem.IsExpanded = true);
        }
        var isCurrent = invoked switch
        {
            NavFolderViewModel f => IsCurrent("library", f.Id),
            string t => IsCurrent(t, null), // "Library" itself stands for All
            _ => false,
        };
        if (isCurrent)
        {
            PopToRootOrScrollToTop();
            return;
        }
        switch (invoked)
        {
            case NavFolderViewModel folder:
                OpenLibraryFolder(folder.Id);
                break;
            case string tag:
                Navigate(tag);
                break;
        }
    }

    // F1: invoking the destination already shown pops its sub-pages, then scrolls to the top.
    private bool IsCurrent(string tag, long? folderId)
    {
        var (currentTag, currentFolder) = CurrentDestination();
        return currentTag == tag && (tag != "library" || currentFolder == folderId);
    }

    // The tab a page belongs to is the tab of the root of the back stack (sub pages such as a
    // title or a source stay in the tab they were opened from).
    private (string Tag, long? Folder) CurrentDestination()
    {
        // A top-level page opened from a button on another page (W37: Library › Updates) keeps
        // the back stack, but it is its own tab.
        if (ContentFrame.Content is LibraryPage current)
        {
            return ("library", current.FolderId);
        }
        if (ContentFrame.Content is { } content && TopLevelPages.FirstOrDefault(p => p.Value == content.GetType()).Key is { } own)
        {
            return (own, null);
        }
        var (type, parameter) = ContentFrame.BackStack.Count > 0
            ? (ContentFrame.BackStack[0].SourcePageType, ContentFrame.BackStack[0].Parameter)
            : (ContentFrame.Content?.GetType(), ContentFrame.Content is LibraryPage page ? (object?)page.FolderId : null);
        if (type == typeof(LibraryPage))
        {
            return ("library", parameter as long?);
        }
        if (ContentFrame.Content is ComingSoonPage { Info.Section: "Library" })
        {
            return ("library", null);
        }
        var tag = TopLevelPages.FirstOrDefault(p => p.Value == type).Key;
        return (tag ?? "settings", null);
    }

    private void PopToRootOrScrollToTop()
    {
        // On a top-level page itself (W37: Updates opened from Library) there is nothing to pop.
        var onTopLevel = ContentFrame.Content is { } content && TopLevelPages.ContainsValue(content.GetType());
        if (ContentFrame.CanGoBack && !onTopLevel)
        {
            var root = ContentFrame.BackStack[0];
            ContentFrame.Navigate(root.SourcePageType, root.Parameter, new DrillInNavigationTransitionInfo());
            ContentFrame.BackStack.Clear();
            UpdateBackButton();
            return;
        }
        if (ContentFrame.Content is DependencyObject page && FindScroller(page) is { } scroller)
        {
            scroller.ChangeView(null, 0, null);
        }
    }

    private static ScrollViewer? FindScroller(DependencyObject root)
    {
        var queue = new Queue<DependencyObject>([root]);
        while (queue.Count > 0)
        {
            var node = queue.Dequeue();
            if (node is ScrollViewer { ScrollableHeight: > 0 } sv)
            {
                return sv;
            }
            for (var i = 0; i < Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChildrenCount(node); i++)
            {
                queue.Enqueue(Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChild(node, i));
            }
        }
        return null;
    }

    private void OnFrameNavigated(object sender, NavigationEventArgs e)
    {
        Services.CrashLog.Step($"Open {e.SourcePageType.Name}{(e.Parameter is null or string { Length: 0 } ? "" : " (" + e.Parameter.GetType().Name + ")")}");
        UpdateBackButton();
        SyncSelection();
        ApplyZoom();
        // A finished export's result belongs to the page it was started from; don't let it sit
        // over the next page (the reader's slider). A running export keeps its bar.
        if (!IsExporting)
        {
            ExportInfoBar.IsOpen = false;
        }
        // B12 (2026-12-17): the query belongs to the search page; elsewhere the box starts empty.
        if (e.SourcePageType != typeof(Views.SearchPage))
        {
            TitleSearchBox.Text = "";
        }
    }

    // Keeps the pane's selection in step with the page shown (also after Back).
    private void SyncSelection()
    {
        var (tag, folder) = CurrentDestination();
        NavigationViewItem? target = tag == "library"
            ? FindFolderItem(folder) ?? LibraryNavItem
            : tag == "settings"
                ? SettingsNavItem
                : Nav.MenuItems.OfType<NavigationViewItem>().FirstOrDefault(i => Equals(i.Tag, tag));
        if (target is null || ReferenceEquals(Nav.SelectedItem, target))
        {
            return;
        }
        _syncingSelection = true;
        try
        {
            // W8: the bar slides only when the selection moves from one item to another;
            // clearing it first makes it appear on the new item at once.
            Nav.SelectedItem = null;
            Nav.SelectedItem = target;
        }
        finally
        {
            _syncingSelection = false;
        }
    }

    private static string? TagOf(object? page) => TopLevelPages.FirstOrDefault(p => p.Value == page?.GetType()).Key;

    private NavigationViewItem? FindFolderItem(long? id) =>
        LibraryNavItem.MenuItems.OfType<NavigationViewItem>().FirstOrDefault(i => i.Tag is NavFolderViewModel f && f.Id == id);

    // B19: the back button always takes its place (disabled at a root page), so the search box
    // in the title bar no longer jumps sideways when it appears.
    private void UpdateBackButton() => AppTitleBar.IsBackButtonEnabled = ContentFrame.CanGoBack;

    /// <summary>U10: the Search page's query shows in the title-bar box too.</summary>
    public void ShowQuery(string query) => TitleSearchBox.Text = query;

    // Minimal mode (< 641 epx): hamburger and a search button move into the title bar (compact mockups).
    private void OnNavDisplayModeChanged(NavigationView sender, NavigationViewDisplayModeChangedEventArgs args)
    {
        var minimal = args.DisplayMode == NavigationViewDisplayMode.Minimal;
        Nav.IsPaneToggleButtonVisible = !minimal;
        AppTitleBar.IsPaneToggleButtonVisible = minimal;
        TitleSearchBox.Visibility = minimal ? Visibility.Collapsed : Visibility.Visible;
        CompactSearchButton.Visibility = minimal ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnTitleBarPaneToggleRequested(TitleBar sender, object args) => Nav.IsPaneOpen = !Nav.IsPaneOpen;

    private void OnTitleBarBackRequested(TitleBar sender, object args) => GoBack();

    private void OnBackAccelerator(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args) =>
        args.Handled = GoBack();

    // W31: Esc = Back, unless typing (a text box keeps Esc for itself) or onboarding is showing.
    private void OnEscapeAccelerator(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        // A dialog or menu that's open gets Esc for itself (it closes), never the page behind it. A
        // tooltip under the mouse is a popup too, but has no use for Esc (W8.4).
        if (Microsoft.UI.Xaml.Media.VisualTreeHelper.GetOpenPopupsForXamlRoot(RootGrid.XamlRoot).Any(p => p.Child is not ToolTip)
            || OnboardingVisible || FocusManager.GetFocusedElement(RootGrid.XamlRoot) is TextBox or AutoSuggestBox or PasswordBox)
        {
            return;
        }
        // The reader sees Esc before this, except when nothing in the window has focus.
        if (ContentFrame.Content is ReaderPage reader)
        {
            args.Handled = true;
            Services.InputLog.Write("Esc through the window");
            reader.HandleEscape();
            return;
        }
        // A page can use Esc first (the title page clears its chapter selection).
        if (ContentFrame.Content is IHandlesEscape page && page.HandleEscape())
        {
            args.Handled = true;
            return;
        }
        args.Handled = GoBack();
    }

    private void OnSearchAccelerator(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        if (OnboardingVisible)
        {
            return;
        }
        if (TitleSearchBox.Visibility == Visibility.Visible)
        {
            TitleSearchBox.Focus(FocusState.Keyboard);
        }
        else
        {
            Navigate("search");
        }
    }

    private void OnDestinationAccelerator(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        var index = sender.Key - Windows.System.VirtualKey.Number1;
        if (OnboardingVisible)
        {
            args.Handled = true;
            return;
        }
        if (index >= 0 && index < NumberedDestinations.Length)
        {
            Navigate(NumberedDestinations[index]);
            args.Handled = true;
        }
    }

    private void OnCompactSearchClick(object sender, RoutedEventArgs e) => Navigate("search");

    private void OnTitleSearchSubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        Navigate("search", args.QueryText);

    private void SizeAndCenter(int width, int height)
    {
        var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
        var scale = GetDpiForWindow(hwnd) / 96.0;
        if (scale <= 0)
        {
            scale = 1;
        }
        var size = new SizeInt32((int)(width * scale), (int)(height * scale));
        var area = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        size.Width = Math.Min(size.Width, area.Width);
        size.Height = Math.Min(size.Height, area.Height);
        AppWindow.MoveAndResize(new RectInt32(
            area.X + ((area.Width - size.Width) / 2),
            area.Y + ((area.Height - size.Height) / 2),
            size.Width,
            size.Height));
    }

    [DllImport("user32.dll")]
    private static extern uint GetDpiForWindow(IntPtr hwnd);
}

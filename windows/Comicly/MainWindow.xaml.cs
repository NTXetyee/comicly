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
        }
        catch (Microsoft.UI.Xaml.Markup.XamlParseException)
        {
            XamlDiagnostics.Explain("MainWindow.xaml");
            throw;
        }

        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);
        AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "Comicly.ico"));
        AppWindow.Title = "Comicly";
        SizeAndCenter(1280, 800);

        _theme = new ThemeService(this, RootGrid);
        _theme.Apply(_shell.Settings);
        RootGrid.ActualThemeChanged += (_, _) => _theme.Apply(_shell.Settings);

        _shell.PropertyChanged += OnShellPropertyChanged;
        _shell.FoldersRefreshed += (_, _) => RebuildFolderItems();
        _shell.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(ShellViewModel.LastError) && _shell.LastError is { } error)
            {
                CrashLog.Note("Shell: " + error);
                StartupInfoBar.Title = "Something went wrong";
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

        if (_shell.StartupError is { } error)
        {
            StartupInfoBar.Message = $"Comicly is running without saving changes this time. {error}";
            StartupInfoBar.IsOpen = true;
        }

        Navigate("library");
    }

    /// <summary>Opens a top-level destination; clears the back stack like the platform's own apps.</summary>
    public void Navigate(string tag, object? parameter = null)
    {
        if (!TopLevelPages.TryGetValue(tag, out var page))
        {
            return;
        }
        ContentFrame.Navigate(page, parameter, new EntranceNavigationTransitionInfo());
        ContentFrame.BackStack.Clear();
        UpdateBackButton();
    }

    /// <summary>Opens a sub page (Settings › Appearance, Coming soon …) that Back returns from.</summary>
    public void NavigateSub(Type page, object? parameter = null) =>
        ContentFrame.Navigate(page, parameter, new DrillInNavigationTransitionInfo());

    public void OpenLibraryFolder(long? folderId) => Navigate("library", folderId);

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
        content.Children.Add(new TextBlock { Text = folder.Name, TextTrimming = TextTrimming.CharacterEllipsis, VerticalAlignment = VerticalAlignment.Center });
        var count = new TextBlock
        {
            Text = folder.CountText,
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = (Microsoft.UI.Xaml.Media.Brush)Application.Current.Resources["TextFillColorTertiaryBrush"],
            VerticalAlignment = VerticalAlignment.Center,
        };
        Grid.SetColumn(count, 1);
        content.Children.Add(count);

        var item = new NavigationViewItem
        {
            Content = content,
            Tag = folder,
            Icon = new FontIcon { Glyph = folder.IsAll ? "" : folder.IsTracker ? "" : "", FontSize = 14 },
        };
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
        switch (args.InvokedItemContainer?.Tag)
        {
            case NavFolderViewModel folder:
                OpenLibraryFolder(folder.Id);
                break;
            case string tag:
                Navigate(tag);
                break;
        }
    }

    private void OnFrameNavigated(object sender, NavigationEventArgs e)
    {
        UpdateBackButton();
        SyncSelection();
    }

    // Keeps the pane's selection in step with the page shown (also after Back).
    private void SyncSelection()
    {
        NavigationViewItem? target = ContentFrame.Content switch
        {
            LibraryPage page => FindFolderItem(page.FolderId) ?? LibraryNavItem,
            ComingSoonPage { Info.Section: "Library" } => FindFolderItem(null) ?? LibraryNavItem,
            UpdatesPage or DownloadsPage or BrowsePage or HistoryPage or SearchPage =>
                Nav.MenuItems.OfType<NavigationViewItem>().FirstOrDefault(i => Equals(i.Tag, TagOf(ContentFrame.Content))),
            _ => SettingsNavItem,
        };
        if (target is null || ReferenceEquals(Nav.SelectedItem, target))
        {
            return;
        }
        _syncingSelection = true;
        try
        {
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

    private void UpdateBackButton()
    {
        AppTitleBar.IsBackButtonVisible = ContentFrame.CanGoBack;
        AppTitleBar.IsBackButtonEnabled = ContentFrame.CanGoBack;
    }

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

    private void OnSearchAccelerator(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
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

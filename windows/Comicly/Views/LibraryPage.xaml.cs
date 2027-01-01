using Comicly.Controls;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Comicly.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class LibraryPage : Page
{
    public LibraryPage()
    {
        InitializeComponent();
        Grid.RegisterPropertyChangedCallback(Control.PaddingProperty, (_, _) => LayoutGrid());
        ViewModel.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(LibraryViewModel.IsListLayout))
            {
                GridLayoutItem.IsChecked = !ViewModel.IsListLayout;
                ListLayoutItem.IsChecked = ViewModel.IsListLayout;
            }
            if (e.PropertyName is nameof(LibraryViewModel.CoverTitle) or nameof(LibraryViewModel.ShowGridLayout))
            {
                LayoutGrid();
            }
        };
    }

    public LibraryViewModel ViewModel { get; } = new(App.Core);

    /// <summary>The folder shown; null for All.</summary>
    public long? FolderId => ViewModel.FolderId;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        App.MainWindow.PointerPressedAnywhere -= OnWindowPointerPressed;
        App.MainWindow.PointerPressedAnywhere += OnWindowPointerPressed;
        OwnFiles.BusyChanged += ShowAdding;
        ShowAdding();
        ShowSortOptions();
        await ViewModel.LoadAsync(e.Parameter as long?);
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.MainWindow.PointerPressedAnywhere -= OnWindowPointerPressed;
        OwnFiles.BusyChanged -= ShowAdding;
        ViewModel.Dispose();
    }

    private async void OnAddFilesClick(object sender, RoutedEventArgs e) => await OwnFiles.PickAsync(FolderId);

    private void ShowAdding()
    {
        AddingFiles.Visibility = OwnFiles.Busy ? Visibility.Visible : Visibility.Collapsed;
        AddFilesButton.IsEnabled = !OwnFiles.Busy;
    }

    // As many covers per row as fit (CoverGrid). The row is split evenly, covers keep 2:3.
    private void OnGridSizeChanged(object sender, SizeChangedEventArgs e) => LayoutGrid();

    private void LayoutGrid()
    {
        if (Grid.ItemsPanelRoot is not ItemsWrapGrid panel || Grid.ActualWidth <= 0)
        {
            return;
        }
        var room = Grid.ActualWidth - Grid.Padding.Left - Grid.Padding.Right;
        var width = CoverGrid.CellWidth(room);
        panel.ItemWidth = width;
        panel.ItemHeight = width * 1.5 + (ViewModel.TitleBelowCover ? Services.TextSize.TitleBelowCover : 16); // cover (+ two title lines)
        panel.MaximumRowsOrColumns = CoverGrid.Columns(room);
    }


    public TrackerSync Sync => App.Sync;

    private void OnSyncLineClick(object sender, RoutedEventArgs e) => App.MainWindow.NavigateSub(typeof(SyncCenterPage));

    private void OnGridLayoutClick(object sender, RoutedEventArgs e) => ViewModel.IsListLayout = false;

    private void OnListLayoutClick(object sender, RoutedEventArgs e) => ViewModel.IsListLayout = true;

    // L3 sort and filter: the menu shows the current choice; every click rebuilds it from the menu.
    private void ShowSortOptions()
    {
        var o = ViewModel.CurrentOptions;
        SortLastReadItem.IsChecked = o.Sort == LibrarySort.LastRead;
        SortTitleItem.IsChecked = o.Sort == LibrarySort.Title;
        SortUnreadItem.IsChecked = o.Sort == LibrarySort.UnreadCount;
        ReverseItem.IsChecked = o.Reversed;
        FilterUnreadItem.IsChecked = o.OnlyUnread;
        FilterDownloadedItem.IsChecked = o.OnlyDownloaded;
    }

    private void OnSortClick(object sender, RoutedEventArgs e)
    {
        var sort = SortTitleItem.IsChecked ? LibrarySort.Title : SortUnreadItem.IsChecked ? LibrarySort.UnreadCount : LibrarySort.LastRead;
        var options = new LibraryViewOptions(sort, ReverseItem.IsChecked, FilterUnreadItem.IsChecked, FilterDownloadedItem.IsChecked);
        ViewModel.SetOptions(options);
        App.Prefs.LibraryView = options;
        App.Prefs.Save();
    }

    // Click on a cover: open details, or resume reading (Settings › Library › Tap on cover).
    private async void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not LibraryCard card)
        {
            return;
        }
        if (ViewModel.TapAction == Comicly.Core.CoverTapAction.ResumeReading)
        {
            await ResumeAsync(card.Entry.SourceId, card.Entry.Key, card.Name);
        }
        else
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), card.ToRef());
        }
    }

    private async void OnResumeItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: LibraryCard card })
        {
            await ResumeAsync(card.Entry.SourceId, card.Entry.Key, card.Name);
        }
    }

    private async void OnResumeButtonClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.LastRead is { } h)
        {
            await ResumeAsync(h.SourceId, h.Key, h.Title);
        }
    }

    // Opens the reader at the resume point; falls back to the title page when that fails (offline,
    // source not installed, no chapters).
    private async Task ResumeAsync(string sourceId, string key, string title)
    {
        ReaderRef? reader = null;
        try
        {
            reader = await ViewModel.ResumeAsync(sourceId, key, title);
        }
        catch (CoreFailure)
        {
        }
        if (reader is not null)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), reader);
        }
        else
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(sourceId, key, title));
        }
    }

    private void OnImportBackupClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(BackupsPage), BackupsPage.OpenFile);

    private void OnOpenItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: LibraryCard card })
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), card.ToRef());
        }
    }

    private void OnDownloadUnreadItemClick(object sender, RoutedEventArgs e) => DownloadUnread(sender, upscaled: false);

    private void OnDownloadUnreadUpscaledItemClick(object sender, RoutedEventArgs e) => DownloadUnread(sender, upscaled: true);

    // M4: "Download unread upscaled" only when this device can upscale (design 5).
    // Your own files have nothing to download and no other source.
    private void OnCardMenuOpening(object sender, object e)
    {
        var own = ((MenuFlyout)sender).Target is CoverCard { SourceId: var id } ? id == OwnFiles.SourceId
            : ((MenuFlyout)sender).Items.FirstOrDefault() is { Tag: LibraryCard card } && card.SourceId == OwnFiles.SourceId;
        foreach (var item in ((MenuFlyout)sender).Items)
        {
            var show = Microsoft.UI.Xaml.Automation.AutomationProperties.GetAutomationId(item) switch
            {
                "MenuDownloadUnread" or "MenuChangeSource" => !own,
                "MenuDownloadUnreadUpscaled" => !own && Upscaler.Available,
                _ => true,
            };
            item.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private async void DownloadUnread(object sender, bool upscaled)
    {
        if (sender is not FrameworkElement { Tag: LibraryCard card })
        {
            return;
        }
        // Says what happened: the queue runs in the background (Downloads shows it).
        var count = await ViewModel.DownloadUnreadAsync(card, upscaled);
        if (count is { } n)
        {
            var tip = new TeachingTip
            {
                Title = n == 0 ? L.T("Nothing to download") : n == 1 ? L.T("1 chapter added to Downloads") : L.F($"{n} chapters added to Downloads"),
                Subtitle = n == 0
                    ? upscaled ? L.F($"Every unread chapter of {card.Name} is already upscaled or queued.") : L.F($"Every unread chapter of {card.Name} is already downloaded or queued.")
                    : card.Name,
                IsLightDismissEnabled = true,
                PreferredPlacement = TeachingTipPlacementMode.Bottom,
            };
            if (n > 0)
            {
                tip.ActionButtonContent = L.T("Show downloads");
                tip.ActionButtonClick += (t, _) => { t.IsOpen = false; App.MainWindow.Navigate("downloads", keepBack: true); };
            }
            tip.XamlRoot = XamlRoot;
            ((Panel)Content).Children.Add(tip);
            tip.Closed += (t, _) => ((Panel)Content).Children.Remove(t);
            tip.IsOpen = true;
        }
    }

    // Selection (Select, Ctrl+A) and moving titles to another source ----------------------------

    private ListViewBase Shown => ViewModel.ShowListLayout ? List : Grid;

    private bool IsSelecting => SelectButton.IsChecked == true;

    private void SetSelecting(bool on)
    {
        SelectButton.IsChecked = on;
        foreach (var view in new ListViewBase[] { Grid, List })
        {
            view.SelectionMode = on ? ListViewSelectionMode.Multiple : ListViewSelectionMode.None;
            view.IsItemClickEnabled = !on;
        }
        var v = on ? Visibility.Visible : Visibility.Collapsed;
        MoveSelectedButton.Visibility = v;
        AddFilesButton.Visibility = on ? Visibility.Collapsed : Visibility.Visible;
        SelectAllButton.Visibility = v;
        UpdateSelectionLabel();
    }

    private void OnSelectClick(object sender, RoutedEventArgs e) => SetSelecting(SelectButton.IsChecked == true);

    private void OnSelectAllClick(object sender, RoutedEventArgs e) => Shown.SelectAll();

    private void OnSelectAllInvoked(Microsoft.UI.Xaml.Input.KeyboardAccelerator sender, Microsoft.UI.Xaml.Input.KeyboardAcceleratorInvokedEventArgs args)
    {
        // Ctrl+A in a text box selects its text, not the library.
        if (Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(XamlRoot) is TextBox or AutoSuggestBox)
        {
            return;
        }
        args.Handled = true;
        if (!IsSelecting)
        {
            SetSelecting(true);
        }
        Shown.SelectAll();
    }

    private void OnEscapeInvoked(Microsoft.UI.Xaml.Input.KeyboardAccelerator sender, Microsoft.UI.Xaml.Input.KeyboardAcceleratorInvokedEventArgs args)
    {
        if (IsSelecting)
        {
            args.Handled = true;
            SetSelecting(false);
        }
    }

    // Library refresh: the same full pull as Sync now; the library reloads when the core reports the change.
    private async void OnRefreshInvoked(Microsoft.UI.Xaml.Input.KeyboardAccelerator sender, Microsoft.UI.Xaml.Input.KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        await App.Refresher.RefreshAsync();
    }

    private void OnSelectionChanged(object sender, SelectionChangedEventArgs e) => UpdateSelectionLabel();

    // W5.8 (like the title page's W5.3): a press anywhere but a cover, the toolbar or a scroll bar
    // ends selecting: the navigation pane, the title bar, the header, empty space between covers.
    private void OnWindowPointerPressed(object? source)
    {
        if (!ReferenceEquals(Frame?.Content, this) || XamlRoot is null || !IsSelecting)
        {
            return;
        }
        var onItem = false;
        for (var node = source as DependencyObject; node is not null; node = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(node))
        {
            if (ReferenceEquals(node, LibraryCommands) || node is Microsoft.UI.Xaml.Controls.Primitives.ScrollBar)
            {
                return;
            }
            onItem |= node is GridViewItem or ListViewItem;
            if (ReferenceEquals(node, Grid) || ReferenceEquals(node, List))
            {
                if (onItem)
                {
                    return;
                }
                break;
            }
        }
        // After the press has been routed (it may be starting a navigation away).
        DispatcherQueue.TryEnqueue(() =>
        {
            if (ReferenceEquals(Frame?.Content, this) && IsSelecting)
            {
                SetSelecting(false);
            }
        });
    }

    private void UpdateSelectionLabel()
    {
        var n = IsSelecting ? Shown.SelectedItems.Count : 0;
        var movable = IsSelecting ? Movable.Count : 0;
        MoveSelectedButton.IsEnabled = movable > 0;
        MoveSelectedButton.Label = movable == 0 ? L.T("Change source…") : movable == 1 ? L.T("Change source of 1…") : L.F($"Change source of {movable}…");
        SelectButton.Label = IsSelecting ? (n == 0 ? L.T("Done") : L.F($"{n} selected")) : L.T("Select");
    }

    /// <summary>The selected titles that can have another source: not your own files.</summary>
    private List<LibraryCard> Movable => Shown.SelectedItems.OfType<LibraryCard>().Where(c => c.SourceId != OwnFiles.SourceId).ToList();

    private async void OnMoveSelectedClick(object sender, RoutedEventArgs e)
    {
        var ids = Movable.Select(c => c.Entry.TitleId).ToList();
        if (ids.Count == 0)
        {
            return;
        }
        if (ids.Count == 1 && Movable[0] is { } one)
        {
            await Services.MigrationDialogs.ChangeSourceAsync(this, one.Entry.TitleId, one.SourceId, one.Name);
        }
        else if (!await Services.MigrationDialogs.MoveTitlesAsync(this, ids))
        {
            return;
        }
        SetSelecting(false);
    }

    private async void OnChangeSourceItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: LibraryCard card })
        {
            await Services.MigrationDialogs.ChangeSourceAsync(this, card.Entry.TitleId, card.SourceId, card.Name);
        }
    }

    private async void OnRemoveItemClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: LibraryCard card })
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.F($"Remove “{card.Name}” from your library?"),
            Content = card.SourceId == OwnFiles.SourceId
                ? L.T("It leaves every folder and, once a tracker is connected, your tracker list too. Your files stay where they are.")
                : L.T("It leaves every folder and, once a tracker is connected, your tracker list too. History stays."),
            PrimaryButtonText = L.T("Remove"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.RemoveAsync(card);
        }
    }

    // B9: these are Settings pages; open them inside the Settings tab so the pane and Back agree.
    // M3: Settings › Tracking, where AniList connects.
    private void OnConnectTrackerClick(object sender, RoutedEventArgs e)
    {
        App.MainWindow.Navigate("settings");
        App.MainWindow.NavigateSub(typeof(TrackingSettingsPage));
    }

    private void OnBrowseSourcesClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

    // "Library" in "Library › On Hold" goes to All.
    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0 && ViewModel.FolderId is not null)
        {
            App.MainWindow.OpenLibraryFolder(null);
        }
    }
}

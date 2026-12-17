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
        ViewModel.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(LibraryViewModel.IsListLayout))
            {
                GridLayoutItem.IsChecked = !ViewModel.IsListLayout;
                ListLayoutItem.IsChecked = ViewModel.IsListLayout;
            }
            if (e.PropertyName is nameof(LibraryViewModel.Columns) or nameof(LibraryViewModel.ColumnsPortrait) or nameof(LibraryViewModel.CoverTitle) or nameof(LibraryViewModel.ShowGridLayout))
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
        ShowSortOptions();
        await ViewModel.LoadAsync(e.Parameter as long?);
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.MainWindow.PointerPressedAnywhere -= OnWindowPointerPressed;
        ViewModel.Dispose();
    }

    // Cover size follows "Covers per row": the landscape count (2–10), or the portrait one (2–5) when
    // the page is taller than it is wide. The row is split evenly, covers keep 2:3.
    private void OnGridSizeChanged(object sender, SizeChangedEventArgs e) => LayoutGrid();

    private void LayoutGrid()
    {
        if (Grid.ItemsPanelRoot is not ItemsWrapGrid panel || Grid.ActualWidth <= 0)
        {
            return;
        }
        var portrait = ActualHeight > ActualWidth;
        var columns = Math.Max(2, portrait ? ViewModel.ColumnsPortrait : ViewModel.Columns);
        var width = Math.Floor((Grid.ActualWidth - Grid.Padding.Left - Grid.Padding.Right) / columns) - 4;
        panel.ItemWidth = Math.Max(80, width);
        panel.ItemHeight = Math.Max(80, width) * 1.5 + (ViewModel.TitleBelowCover ? 64 : 16); // cover (+ two title lines)
        panel.MaximumRowsOrColumns = columns;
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
    private void OnCardMenuOpening(object sender, object e)
    {
        foreach (var item in ((MenuFlyout)sender).Items)
        {
            if (Microsoft.UI.Xaml.Automation.AutomationProperties.GetAutomationId(item) == "MenuDownloadUnreadUpscaled")
            {
                item.Visibility = Upscaler.Available ? Visibility.Visible : Visibility.Collapsed;
            }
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
                Title = n == 0 ? "Nothing to download" : n == 1 ? "1 chapter added to Downloads" : $"{n} chapters added to Downloads",
                Subtitle = n == 0
                    ? upscaled ? $"Every unread chapter of {card.Name} is already upscaled or queued." : $"Every unread chapter of {card.Name} is already downloaded or queued."
                    : card.Name,
                IsLightDismissEnabled = true,
                PreferredPlacement = TeachingTipPlacementMode.Bottom,
            };
            if (n > 0)
            {
                tip.ActionButtonContent = "Show downloads";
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
        MoveSelectedButton.IsEnabled = n > 0;
        MoveSelectedButton.Label = n == 0 ? "Change source…" : n == 1 ? "Change source of 1…" : $"Change source of {n}…";
        SelectButton.Label = IsSelecting ? (n == 0 ? "Done" : $"{n} selected") : "Select";
    }

    private async void OnMoveSelectedClick(object sender, RoutedEventArgs e)
    {
        var ids = Shown.SelectedItems.OfType<LibraryCard>().Select(c => c.Entry.TitleId).ToList();
        if (ids.Count == 0)
        {
            return;
        }
        if (ids.Count == 1 && Shown.SelectedItems[0] is LibraryCard one)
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
            Title = $"Remove “{card.Name}” from your library?",
            Content = "It leaves every folder and, once a tracker is connected, your tracker list too. History stays.",
            PrimaryButtonText = "Remove",
            CloseButtonText = "Cancel",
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

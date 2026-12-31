using System.ComponentModel;
using Comicly.ViewModels;
using Comicly.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class TitlePage : Page, INotifyPropertyChanged, IHandlesEscape
{
    public TitlePage()
    {
        InitializeComponent();
        SelectionBar.SizeChanged += (_, _) => FitSelectionBar();
        SizeChanged += (_, e) =>
        {
            ApplyLayout(e.NewSize.Width < StackedBelow);
            LimitWidth(e.NewSize.Width);
        };
    }

    // Portrait and narrow windows (design: compact window, 600 epx): details on top, chapters
    // below, in one scroll. The details move into the chapter list's header so the list stays
    // virtualized however many chapters there are.
    private const double StackedBelow = 760;
    private bool _stacked;
    private StackPanel? _stackedHeader;

    // W8.6: both columns together stop at PageMaxWidth and stay centred, like the other pages.
    private void LimitWidth(double width)
    {
        var max = (double)Application.Current.Resources["PageMaxWidth"] / App.MainWindow.UiZoom;
        var extra = Services.ContentWidth.Extra(width, max);
        PageHeader.Margin = new Thickness(36 + extra, 14, 36 + extra, 10);
        LeftColumn.Width = new GridLength(460 + extra);
        if (_stacked)
        {
            return; // too narrow for a limit; ApplyLayout set the list's own margins
        }
        DetailsScroller.Padding = new Thickness(36 + extra, 0, 20, 36);
        ChapterHeaderRow.Margin = new Thickness(20, 0, 36 + extra, 4);
        ChapterList.Padding = new Thickness(20, 0, 36 + extra, 36);
    }

    private void ApplyLayout(bool stacked)
    {
        if (stacked == _stacked)
        {
            return;
        }
        _stacked = stacked;
        if (stacked)
        {
            DetailsScroller.Content = null;
            ChapterArea.Children.Remove(ChapterHeaderRow);
            DetailsPanel.Margin = new Thickness(12, 0, 12, 20);
            ChapterHeaderRow.Margin = new Thickness(0, 0, 0, 4);
            _stackedHeader = new StackPanel { Children = { DetailsPanel, ChapterHeaderRow } };
            ChapterList.Header = _stackedHeader;
            ChapterList.Padding = new Thickness(24, 0, 24, 36);
            DetailsScroller.Visibility = Visibility.Collapsed;
            Grid.SetColumn(ChapterArea, 0);
            Grid.SetColumnSpan(ChapterArea, 2);
        }
        else
        {
            ChapterList.Header = null;
            _stackedHeader?.Children.Clear();
            _stackedHeader = null;
            DetailsPanel.Margin = new Thickness(0);
            ChapterHeaderRow.Margin = new Thickness(20, 0, 36, 4);
            DetailsScroller.Content = DetailsPanel;
            ChapterArea.Children.Insert(0, ChapterHeaderRow);
            ChapterList.Padding = new Thickness(20, 0, 36, 36);
            DetailsScroller.Visibility = Visibility.Visible;
            Grid.SetColumn(ChapterArea, 1);
            Grid.SetColumnSpan(ChapterArea, 1);
        }
    }

    public TitleViewModel ViewModel { get; private set; } = null!;

    public bool NotInLibrary => ViewModel is { HasDetails: true, InLibrary: false };

    public bool NotTracked => ViewModel is null || !ViewModel.IsTracked;

    public string TagsText => ViewModel is null || ViewModel.Tags.Count == 0 ? "" : string.Join(" · ", ViewModel.Tags);

    public event PropertyChangedEventHandler? PropertyChanged;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        // W5.3. Tied to navigation, not Loaded/Unloaded: Loaded can come twice, which left a page
        // that was gone listening (a press on Library then crashed clearing its list).
        App.MainWindow.PointerPressedAnywhere -= OnWindowPointerPressed;
        App.MainWindow.PointerPressedAnywhere += OnWindowPointerPressed;
        ViewModel = new TitleViewModel(App.Core, e.Parameter as TitleRef ?? new TitleRef("", ""));
        ViewModel.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName is nameof(TitleViewModel.IsTracked) or nameof(TitleViewModel.Tracked))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(NotTracked)));
            }
            if (args.PropertyName is nameof(TitleViewModel.InLibrary) or nameof(TitleViewModel.HasDetails) or nameof(TitleViewModel.Details))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(NotInLibrary)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(TagsText)));
            }
        };
        Bindings.Update();
        // After Bindings.Update, so the list has handled a replacement before this re-selects it.
        ViewModel.Chapters.CollectionChanged += OnChaptersChanged;
        await ViewModel.LoadAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.MainWindow.PointerPressedAnywhere -= OnWindowPointerPressed;
        ViewModel.Dispose();
    }

    // Downloads (M3/M4) -------------------------------------------------------------------------

    private async void OnDownloadUnreadClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadUnreadAsync();

    private async void OnDownloadAllClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadAllAsync();

    private async void OnDownloadUnreadUpscaledClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadUnreadUpscaledAsync();

    /// <summary>"Download upscaled" on the processor is slow: its tooltip says how slow (owner, 2026-12-18).</summary>
    private static string? SlowBakeWarning()
    {
        // The bake uses the settings' model; Anime4K never runs on the processor.
        var model = Upscaler.IsAvailable(Comicly.Core.UpscaleModel.Anime4K) ? Comicly.Core.UpscaleModel.Anime4K : Comicly.Core.UpscaleModel.AnimeVideoV3;
        var slow = Upscaler.SlowWarningFor(model);
        return slow.Length > 0 ? slow : null;
    }

    private async void OnDownloadUpscaledClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadUpscaledAsync(Targets(sender));

    // Only what applies: "Download unread upscaled" when this device can upscale and it would change
    // something (M4), "Delete downloaded chapters" when some are downloaded.
    private void OnDownloadMenuOpening(object sender, object e)
    {
        DownloadUnreadUpscaledItem.Visibility = Show(Upscaler.Available && ViewModel.UnreadToUpscale > 0);
        DeleteAllDownloadsItem.Visibility = DeleteAllDownloadsSeparator.Visibility = Show(ViewModel.DownloadedCount > 0);
    }

    private async void OnDeleteAllDownloadsClick(object sender, RoutedEventArgs e)
    {
        var count = ViewModel.DownloadedCount;
        if (count == 0)
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = count == 1 ? L.T("Delete 1 downloaded chapter?") : L.F($"Delete {count} downloaded chapters?"),
            Content = L.T("They are removed from this PC. You can download them again."),
            PrimaryButtonText = L.T("Delete"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.DeleteDownloadsAsync(ViewModel.Chapters.ToList());
        }
    }

    private async void OnDownloadChapterClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadAsync(Targets(sender));

    private async void OnDeleteChapterDownloadClick(object sender, RoutedEventArgs e)
    {
        if (Targets(sender) is { Count: > 0 } rows)
        {
            await ViewModel.DeleteDownloadsAsync(rows);
        }
    }

    // W6/W7: the chevron shows only while the text is cut off, or while it is expanded (to fold it again).
    private void OnClampedTextTrimmedChanged(TextBlock sender, IsTextTrimmedChangedEventArgs args)
    {
        var toggle = ToggleFor(sender);
        if (sender.MaxLines != 0)
        {
            toggle.Visibility = sender.IsTextTrimmed ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private Button ToggleFor(TextBlock text) => ReferenceEquals(text, DescriptionText) ? DescriptionToggle : TagsToggle;

    private void OnExpandToggleClick(object sender, RoutedEventArgs e)
    {
        var button = (Button)sender;
        var text = (TextBlock)button.Tag;
        var collapsedLines = ReferenceEquals(text, DescriptionText) ? 6 : 1;
        var expand = text.MaxLines != 0;
        text.MaxLines = expand ? 0 : collapsedLines;
        ((FontIcon)button.Content).Glyph = expand ? "\uE70E" : "\uE70D";
        AutomationProperties.SetName(button, ReferenceEquals(text, DescriptionText)
            ? expand ? L.T("Show less of the description") : L.T("Show full description")
            : expand ? L.T("Show less of the tags") : L.T("Show all tags"));
    }

    private void OnGoToBrowseClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

    // M6: the tracking sheet (status, chapters, score on AniList, or find the title there).
    private async void OnTrackingClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.TitleId is not { } id)
        {
            return;
        }
        if (await Services.TrackingDialogs.TrackingAsync(this, id, ViewModel.Title))
        {
            await ViewModel.LoadTrackingAsync();
            await ViewModel.RefreshProgressAsync();
        }
    }

    // Add: straight into the default folder when one is set (Settings › Library), otherwise ask (M9).
    private async void OnAddClick(object sender, RoutedEventArgs e)
    {
        if (await ViewModel.GetDefaultFolderAsync() is { } folder)
        {
            await ViewModel.AddToLibraryAsync([folder]);
            return;
        }
        if (await PickFoldersAsync(L.T("Add to library"), L.T("Add")) is { } ids)
        {
            await ViewModel.AddToLibraryAsync(ids);
        }
    }

    private async void OnEditFoldersClick(object sender, RoutedEventArgs e)
    {
        if (await PickFoldersAsync(L.T("Folders"), L.T("Save")) is { } ids)
        {
            await ViewModel.SetFoldersAsync(ids);
        }
    }

    // M10: the same series on another source; the page then shows it there.
    private async void OnChangeSourceClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.TitleId is not { } id)
        {
            return;
        }
        var title = ViewModel.Title;
        if (await Services.MigrationDialogs.ChangeSourceAsync(this, id, ViewModel.Ref.SourceId, title) is { } moved)
        {
            App.MainWindow.ReplaceSub(typeof(TitlePage), new TitleRef(moved.SourceId, moved.Key, title));
        }
    }

    private async void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.F($"Remove “{ViewModel.Title}” from your library?"),
            Content = ViewModel.IsOwnFiles
                ? L.T("It leaves every folder and, once a tracker is connected, your tracker list too. Your files stay where they are.")
                : L.T("It leaves every folder and, once a tracker is connected, your tracker list too. History stays."),
            PrimaryButtonText = L.T("Remove"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.RemoveFromLibraryAsync();
        }
    }

    /// <summary>M9: tick the folders (tracker status folders and custom folders). Null when cancelled.</summary>
    private async Task<IReadOnlyList<long>?> PickFoldersAsync(string title, string action)
    {
        var choices = await ViewModel.GetFolderChoicesAsync();
        var panel = new StackPanel { Spacing = 2, MinWidth = 300 };
        panel.Children.Add(new TextBlock
        {
            Text = L.T("Choose one or more folders. A title can also be in no folder; it still shows under All."),
            Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"],
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 0, 0, 8),
        });
        var boxes = new List<(CheckBox Box, FolderChoiceViewModel Choice)>();
        var list = new StackPanel { Spacing = 2 };
        void AddBox(FolderChoiceViewModel choice)
        {
            var box = new CheckBox { Content = choice.Name, IsChecked = choice.IsSelected };
            AutomationProperties.SetAutomationId(box, $"PickFolder_{choice.Id}");
            AutomationProperties.SetName(box, $"{choice.Name}, {choice.Kind}");
            boxes.Add((box, choice));
            list.Children.Add(box);
        }
        foreach (var choice in choices)
        {
            AddBox(choice);
        }
        panel.Children.Add(list);

        // U13: make a folder right here, ticked, instead of leaving for Settings › Library.
        var newRow = new Grid { ColumnSpacing = 8, Margin = new Thickness(0, 8, 0, 0) };
        newRow.ColumnDefinitions.Add(new ColumnDefinition());
        newRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var nameBox = new TextBox { PlaceholderText = L.T("New folder name") };
        AutomationProperties.SetName(nameBox, L.T("New folder name"));
        var create = new Button { Content = L.T("Create") };
        var createError = new TextBlock { TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed, Style = (Style)Application.Current.Resources["DangerBodyTextStyle"] };
        create.Click += async (_, _) =>
        {
            if (await ViewModel.CreateFolderAsync(nameBox.Text) is { } made)
            {
                AddBox(made);
                nameBox.Text = "";
                createError.Visibility = Visibility.Collapsed;
            }
            else
            {
                createError.Text = ViewModel.ErrorMessage ?? "";
                createError.Visibility = Visibility.Visible;
                ViewModel.ErrorMessage = null; // shown here, not on the page behind the dialog
            }
        };
        Grid.SetColumn(create, 1);
        newRow.Children.Add(nameBox);
        newRow.Children.Add(create);
        panel.Children.Add(newRow);
        panel.Children.Add(createError);
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = title,
            Content = new ScrollViewer { Content = panel, MaxHeight = 420 },
            PrimaryButtonText = action,
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = ActualTheme,
        };
        AutomationProperties.SetAutomationId(dialog, "FolderPicker");
        if (await dialog.ShowAsync() != ContentDialogResult.Primary)
        {
            return null;
        }
        return boxes.Where(b => b.Box.IsChecked == true).Select(b => b.Choice.Id).ToList();
    }

    // The file of the chapter that's next, or the first one.
    private async void OnShowInFolderClick(object sender, RoutedEventArgs e)
    {
        if ((ViewModel.Chapters.FirstOrDefault(c => c.IsResume) ?? ViewModel.Chapters.LastOrDefault()) is { } row)
        {
            await OwnFiles.ShowInFolderAsync(row.Chapter.Key);
        }
    }

    private async void OnOpenInBrowserClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.Url is { } url && Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            await Windows.System.Launcher.LaunchUriAsync(uri);
        }
    }

    // W35: a click selects (Ctrl / Shift extend it); a double click or Enter opens the chapter on
    // its saved page.
    private void OpenChapter(ChapterRow row)
    {
        if (!ViewModel.SourceMissing || row.IsDownloaded)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), ViewModel.ReaderFor(row));
        }
    }

    private void OnChapterDoubleTapped(object sender, DoubleTappedRoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            e.Handled = true;
            OpenChapter(row);
        }
    }

    // Enter opens the focused chapter (the keyboard's double click).
    private void OnChapterListKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == Windows.System.VirtualKey.Enter
            && FocusManager.GetFocusedElement(XamlRoot) is ListViewItem { Content: ChapterRow row })
        {
            e.Handled = true;
            OpenChapter(row);
        }
    }

    // Selection (W35) --------------------------------------------------------------------------

    private readonly HashSet<string> _selectedKeys = [];

    private void OnChapterSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        foreach (var row in e.AddedItems.OfType<ChapterRow>())
        {
            _selectedKeys.Add(row.Chapter.Key);
        }
        // A row swapped for its updated copy (progress, download state) stays selected.
        if (!ViewModel.ReplacingRow)
        {
            foreach (var row in e.RemovedItems.OfType<ChapterRow>())
            {
                _selectedKeys.Remove(row.Chapter.Key);
            }
        }
        UpdateSelectionBar();
    }

    private void OnChaptersChanged(object? sender, System.Collections.Specialized.NotifyCollectionChangedEventArgs e)
    {
        if (e.Action == System.Collections.Specialized.NotifyCollectionChangedAction.Replace
            && e.NewItems?[0] is ChapterRow row && _selectedKeys.Contains(row.Chapter.Key))
        {
            DispatcherQueue.TryEnqueue(() =>
            {
                if (ViewModel.Chapters.Contains(row) && !ChapterList.SelectedItems.Contains(row))
                {
                    ChapterList.SelectedItems.Add(row);
                }
            });
        }
        else if (e.Action == System.Collections.Specialized.NotifyCollectionChangedAction.Reset)
        {
            _selectedKeys.Clear();
            UpdateSelectionBar();
        }
    }

    // W5.1: the selection bar takes the header's place (count and Download hide meanwhile) and
    // shows only the actions that apply to the selection (W5.6).
    private void UpdateSelectionBar()
    {
        var rows = ChapterList.SelectedItems.OfType<ChapterRow>().ToList();
        var selecting = rows.Count > 0;
        SelectionBar.Visibility = selecting ? Visibility.Visible : Visibility.Collapsed;
        ChapterHeaderText.Opacity = selecting ? 0 : 1;
        TitleDownloadButton.Opacity = selecting ? 0 : 1;
        TitleDownloadButton.IsHitTestVisible = !selecting;
        TitleDownloadButton.IsTabStop = !selecting;
        if (!selecting)
        {
            return;
        }
        // B1 (2026-12-17): short and on one line, so the four actions never squeeze it letter by letter.
        SelectionCount.Text = L.F($"{rows.Count} selected");
        AutomationProperties.SetName(SelectionCount, rows.Count == 1 ? L.T("1 chapter selected") : L.F($"{rows.Count} chapters selected"));
        var actions = ChapterActions.For(rows, Upscaler.Available);
        SelDownload.Visibility = Show(actions.Download);
        SelDownloadUpscaled.Visibility = Show(actions.DownloadUpscaled);
        ToolTipService.SetToolTip(SelDownloadUpscaled, SlowBakeWarning());
        SelDeleteDownload.Visibility = Show(actions.DeleteDownload);
        SelMarkRead.Visibility = Show(actions.MarkRead);
        SelMarkUnread.Visibility = Show(actions.MarkUnread);
        SelExport.Visibility = Show(rows.Any(r => r.CanExport));
        FitSelectionBar();
    }

    private static Visibility Show(bool show) => show ? Visibility.Visible : Visibility.Collapsed;

    private Button[] SelectionButtons => [SelDownload, SelDownloadUpscaled, SelMarkRead, SelMarkUnread, SelExport, SelDeleteDownload];

    private static TextBlock LabelOf(Button b) => (TextBlock)((StackPanel)b.Content).Children[1];

    private bool _selectionNamed;

    // B1 (2026-12-17): when the count and every labelled action don't fit (a normal window with all
    // four actions), the actions show their icons only; the label stays as tooltip and name.
    private void FitSelectionBar()
    {
        if (SelectionBar.Visibility != Visibility.Visible || SelectionBar.ActualWidth <= 0)
        {
            return;
        }
        if (!_selectionNamed)
        {
            _selectionNamed = true;
            foreach (var b in SelectionButtons)
            {
                ToolTipService.SetToolTip(b, LabelOf(b).Text);
                AutomationProperties.SetName(b, LabelOf(b).Text);
            }
        }
        foreach (var b in SelectionButtons)
        {
            LabelOf(b).Visibility = Visibility.Visible;
        }
        var needed = 0.0;
        SelectionCount.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
        needed += SelectionCount.DesiredSize.Width + 24;
        foreach (var b in SelectionButtons.Where(b => b.Visibility == Visibility.Visible))
        {
            b.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
            needed += b.DesiredSize.Width + 4;
        }
        if (needed > SelectionBar.ActualWidth)
        {
            foreach (var b in SelectionButtons)
            {
                LabelOf(b).Visibility = Visibility.Collapsed;
            }
        }
    }

    // W5.6: the right-click menu offers only what applies to the chapters it acts on.
    private void OnChapterMenuOpening(object sender, object e)
    {
        if (sender is not MenuFlyout { Target: FrameworkElement { Tag: ChapterRow row } } menu)
        {
            return;
        }
        var rows = Targets(menu.Target);
        var actions = ChapterActions.For(rows, Upscaler.Available);
        var previous = rows.Count == 1 && ViewModel.HasUnreadFrom(row);
        var export = rows.Any(r => r.CanExport);
        foreach (var item in menu.Items)
        {
            item.Visibility = Show(AutomationProperties.GetAutomationId(item) switch
            {
                "MenuMarkRead" => actions.MarkRead,
                "MenuMarkUnread" => actions.MarkUnread,
                "MenuMarkPrevious" => previous,
                "MenuDownload" => actions.Download,
                "MenuDeleteDownload" => actions.DeleteDownload,
                "MenuDownloadUpscaled" => actions.DownloadUpscaled,
                "MenuExport" => export,
                "MenuSeparator" => (actions.MarkRead || actions.MarkUnread || previous) && (actions.Download || actions.DownloadUpscaled || actions.DeleteDownload || export),
                _ => true,
            });
            if (AutomationProperties.GetAutomationId(item) == "MenuDownloadUpscaled")
            {
                ToolTipService.SetToolTip(item, SlowBakeWarning());
            }
        }
    }

    // W5.3: a press anywhere but a chapter, the selection bar or the list's scroll bar clears the
    // selection: the rest of the page, the navigation pane, the title bar, empty space in the list.
    private void OnWindowPointerPressed(object? source)
    {
        if (!ReferenceEquals(Frame?.Content, this) || XamlRoot is null || ChapterList.SelectedItems.Count == 0)
        {
            return;
        }
        var onRow = false;
        for (var node = source as DependencyObject; node is not null; node = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(node))
        {
            if (ReferenceEquals(node, SelectionBar) || node is Microsoft.UI.Xaml.Controls.Primitives.ScrollBar)
            {
                return;
            }
            onRow |= node is ListViewItem;
            if (ReferenceEquals(node, ChapterList))
            {
                if (onRow)
                {
                    return;
                }
                break;
            }
        }
        // After the press has been routed (the press may be starting a navigation away).
        DispatcherQueue.TryEnqueue(() =>
        {
            if (ReferenceEquals(Frame?.Content, this) && ChapterList.SelectedItems.Count > 0)
            {
                ChapterList.SelectedItems.Clear();
            }
        });
    }

    private async void OnMarkCompletedClick(object sender, RoutedEventArgs e) => await ViewModel.MarkCompletedAsync();

    /// <summary>Esc clears a selection before it goes back (MainWindow asks first).</summary>
    public bool HandleEscape()
    {
        if (ChapterList.SelectedItems.Count == 0)
        {
            return false;
        }
        ChapterList.SelectedItems.Clear();
        return true;
    }

    // The rows an action applies to: the selection when the clicked row is part of it (or the
    // action came from the selection bar), else just the clicked row.
    private List<ChapterRow> Targets(object sender)
    {
        var selected = ChapterList.SelectedItems.OfType<ChapterRow>().ToList();
        if (sender is FrameworkElement { Tag: ChapterRow row } && !selected.Contains(row))
        {
            return [row];
        }
        return selected;
    }

    private async void OnDownloadSelectedClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadAsync(Targets(sender));

    // One chapter: a .cbz; several: a .zip with a .cbz each (core 0.20.0). Locked chapters that
    // aren't downloaded can't be fetched, so they're left out.
    private async void OnExportClick(object sender, RoutedEventArgs e)
    {
        var keys = Targets(sender).Where(r => r.CanExport).Select(r => r.Chapter.Key).ToList();
        await App.MainWindow.ExportChaptersAsync(ViewModel.Ref.SourceId, ViewModel.Ref.Key, keys);
    }

    private void OnResumeClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.ReaderForResume() is { } reader && !ViewModel.SourceMissing)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), reader);
        }
    }

    private async void OnMarkReadClick(object sender, RoutedEventArgs e)
    {
        if (Targets(sender) is { Count: > 0 } rows)
        {
            await ViewModel.SetReadAsync(rows, true);
        }
    }

    private async void OnMarkUnreadClick(object sender, RoutedEventArgs e)
    {
        if (Targets(sender) is { Count: > 0 } rows)
        {
            await ViewModel.SetReadAsync(rows, false);
        }
    }

    private async void OnMarkPreviousReadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.MarkPreviousReadAsync(row);
        }
    }
}

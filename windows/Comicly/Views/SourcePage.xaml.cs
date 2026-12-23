using Comicly.Core;
using Page = Microsoft.UI.Xaml.Controls.Page;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class SourcePage : Page
{
    // Covers per row: 6, or 3 when the page is taller than it is wide (design: compact window).

    public SourcePage()
    {
        InitializeComponent();
        ResultsGrid.RegisterPropertyChangedCallback(Control.PaddingProperty, (_, _) => LayoutGrid());
        ListingScroller.AddHandler(PointerWheelChangedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler(OnListingWheel), handledEventsToo: true);
        ListingButtons.SizeChanged += (_, _) => SyncListingArrows();
    }

    public SourceBrowseViewModel ViewModel { get; private set; } = null!;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        // From Search › See all the page opens with that query.
        var (sourceId, query) = e.Parameter switch
        {
            SourceSearch s => (s.SourceId, s.Query),
            string id => (id, ""),
            _ => ("", ""),
        };
        // B5: the page is cached; coming back from a title keeps search, filters, listing and
        // scroll position. Any other arrival starts fresh (the Frame may hand us a cached page).
        if (e.NavigationMode == NavigationMode.Back && ViewModel is not null && ViewModel.SourceId == sourceId)
        {
            return;
        }
        QueryBox.Text = "";
        ViewModel = new SourceBrowseViewModel(App.Core, sourceId);
        Bindings.Update();
        Crumbs.ItemsSource = new[] { "Browse", "…" };
        await ViewModel.LoadAsync();
        if (query.Length > 0)
        {
            QueryBox.Text = query;
            ViewModel.Query = query;
            await ViewModel.SearchAsync();
        }
        Crumbs.ItemsSource = new[] { "Browse", ViewModel.SourceName };
        BuildListingButtons();
        BuildFilters();
        UpdateFiltersLabel();
        FiltersButton.Visibility = ViewModel.Filters.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    // Listings (Popular, Latest …) as toggle buttons; searching clears them.
    private void BuildListingButtons()
    {
        ListingButtons.Children.Clear();
        for (var i = 0; i < ViewModel.Listings.Count; i++)
        {
            var index = i;
            var button = new ToggleButton { Content = ViewModel.Listings[i].Name, IsChecked = ViewModel.ListingIndex == i };
            AutomationProperties.SetAutomationId(button, "Listing_" + i);
            button.Click += async (_, _) =>
            {
                QueryBox.Text = "";
                ViewModel.Query = "";
                await ViewModel.SelectListingAsync(index);
                SyncListingButtons();
            };
            ListingButtons.Children.Add(button);
        }
    }

    // W28: the wheel scrolls the listing row sideways; arrows show where there is more.
    private void OnListingWheel(object sender, Microsoft.UI.Xaml.Input.PointerRoutedEventArgs e)
    {
        var delta = e.GetCurrentPoint(ListingScroller).Properties.MouseWheelDelta;
        if (ListingScroller.ScrollableWidth > 0)
        {
            ListingScroller.ChangeView(ListingScroller.HorizontalOffset - delta, null, null);
            e.Handled = true;
        }
    }

    private void OnListingLeftClick(object sender, RoutedEventArgs e) =>
        ListingScroller.ChangeView(ListingScroller.HorizontalOffset - ListingScroller.ViewportWidth * 0.8, null, null);

    private void OnListingRightClick(object sender, RoutedEventArgs e) =>
        ListingScroller.ChangeView(ListingScroller.HorizontalOffset + ListingScroller.ViewportWidth * 0.8, null, null);

    private void OnListingScrolled(object? sender, ScrollViewerViewChangedEventArgs e) => SyncListingArrows();

    private void OnListingSizeChanged(object sender, SizeChangedEventArgs e) => SyncListingArrows();

    private void SyncListingArrows()
    {
        ListingLeft.Visibility = ListingScroller.HorizontalOffset > 1 ? Visibility.Visible : Visibility.Collapsed;
        ListingRight.Visibility = ListingScroller.HorizontalOffset < ListingScroller.ScrollableWidth - 1 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void SyncListingButtons()
    {
        for (var i = 0; i < ListingButtons.Children.Count; i++)
        {
            ((ToggleButton)ListingButtons.Children[i]).IsChecked = ViewModel.ListingIndex == i;
        }
    }

    private async void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args)
    {
        ViewModel.Query = args.QueryText;
        await ViewModel.SearchAsync();
        SyncListingButtons();
    }

    private async void OnApplyFiltersClick(object sender, RoutedEventArgs e)
    {
        FiltersFlyout.Hide();
        UpdateFiltersLabel();
        ViewModel.Query = QueryBox.Text;
        await ViewModel.SearchAsync();
        SyncListingButtons();
    }

    // U8: "Filters (2)" while filters differ from the source's defaults.
    private void UpdateFiltersLabel()
    {
        var active = ViewModel.CurrentFilterValues().Count;
        FiltersLabel.Text = active == 0 ? "Filters" : $"Filters ({active})";
        AutomationProperties.SetName(FiltersButton, active == 0 ? "Filters" : $"Filters, {active} active");
    }

    private void OnResetFiltersClick(object sender, RoutedEventArgs e)
    {
        ViewModel.ResetFilters();
        BuildFilters();
        UpdateFiltersLabel();
    }

    // B3: one control per Aidoku filter kind.
    private void BuildFilters()
    {
        FilterPanel.Children.Clear();
        foreach (var filter in ViewModel.Filters)
        {
            FrameworkElement? control = filter switch
            {
                TextFilterViewModel t => TextControl(t),
                SortFilterViewModel s => SortControl(s),
                CheckFilterViewModel c => CheckControl(c),
                SelectFilterViewModel s => SelectControl(s),
                MultiSelectFilterViewModel m => MultiSelectControl(m),
                RangeFilterViewModel r => RangeControl(r),
                NoteFilterViewModel n => new TextBlock { Text = n.Text, TextWrapping = TextWrapping.Wrap, Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"] },
                _ => null,
            };
            if (control is not null)
            {
                FilterPanel.Children.Add(control);
            }
        }
    }

    private static TextBox TextControl(TextFilterViewModel f)
    {
        var box = new TextBox { Header = f.Title, PlaceholderText = f.Placeholder, Text = f.Text };
        box.TextChanged += (_, _) => f.Text = box.Text;
        return box;
    }

    private static StackPanel SortControl(SortFilterViewModel f)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        var combo = new ComboBox { Header = f.Title.Length > 0 ? f.Title : "Sort by", ItemsSource = f.Options, SelectedIndex = f.Index, MinWidth = 200 };
        combo.SelectionChanged += (_, _) => f.Index = combo.SelectedIndex;
        panel.Children.Add(combo);
        if (f.CanAscend)
        {
            var asc = new ToggleButton { Content = "Ascending", IsChecked = f.Ascending, VerticalAlignment = VerticalAlignment.Bottom };
            asc.Click += (_, _) => f.Ascending = asc.IsChecked == true;
            panel.Children.Add(asc);
        }
        return panel;
    }

    // Three-state when the source allows excluding: checked = include, indeterminate = exclude.
    private static CheckBox CheckControl(CheckFilterViewModel f)
    {
        var box = new CheckBox { Content = f.Name, IsThreeState = f.CanExclude, IsChecked = f.State switch { true => true, false => null, _ => false } };
        box.Click += (_, _) => f.State = box.IsChecked switch { true => true, null => false, _ => null };
        return box;
    }

    private static ComboBox SelectControl(SelectFilterViewModel f)
    {
        var combo = new ComboBox { Header = f.Title, ItemsSource = f.Options, SelectedIndex = f.Index, MinWidth = 200 };
        combo.SelectionChanged += (_, _) => f.Index = combo.SelectedIndex;
        return combo;
    }

    private static StackPanel MultiSelectControl(MultiSelectFilterViewModel f)
    {
        var panel = new StackPanel { Spacing = 2 };
        panel.Children.Add(new TextBlock { Text = f.Title, Style = (Style)Application.Current.Resources["BodyStrongTextBlockStyle"] });
        if (f.Options.Any(o => o.CanExclude))
        {
            panel.Children.Add(new TextBlock { Text = "Click again to exclude.", Style = (Style)Application.Current.Resources["TertiaryCaptionTextStyle"] });
        }
        foreach (var option in f.Options)
        {
            var box = new CheckBox { Content = option.Name, IsThreeState = option.CanExclude, IsChecked = ToCheck(option.State) };
            AutomationProperties.SetName(box, option.AutomationName);
            box.Click += (_, _) =>
            {
                option.State = box.IsChecked switch { true => 1, null => 2, _ => 0 };
                AutomationProperties.SetName(box, option.AutomationName);
            };
            panel.Children.Add(box);
        }
        return panel;

        static bool? ToCheck(int state) => state switch { 1 => true, 2 => null, _ => false };
    }

    private static StackPanel RangeControl(RangeFilterViewModel f)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        var from = new NumberBox { Header = $"{f.Title} from", Minimum = f.Minimum, Maximum = f.Maximum, Value = f.From, Width = 150 };
        var to = new NumberBox { Header = "to", Minimum = f.Minimum, Maximum = f.Maximum, Value = f.To, Width = 150 };
        from.ValueChanged += (_, a) => f.From = a.NewValue;
        to.ValueChanged += (_, a) => f.To = a.NewValue;
        panel.Children.Add(from);
        panel.Children.Add(to);
        return panel;
    }

    private void OnItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is MangaSummary item)
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(item.SourceId, item.Key, item.Title, item.CoverUrl));
        }
    }

    // Next page when the grid is scrolled near its end.
    private void OnResultsLoaded(object sender, RoutedEventArgs e)
    {
        if (FindScrollViewer(ResultsGrid) is { } scroller)
        {
            scroller.ViewChanged += async (_, _) =>
            {
                if (scroller.ScrollableHeight - scroller.VerticalOffset < 600)
                {
                    await ViewModel.LoadMoreAsync();
                }
            };
        }
    }

    private void OnGridSizeChanged(object sender, SizeChangedEventArgs e) => LayoutGrid();

    private void LayoutGrid()
    {
        if (ResultsGrid.ItemsPanelRoot is ItemsWrapGrid panel && ResultsGrid.ActualWidth > 0)
        {
            var width = CoverGrid.CellWidth(ResultsGrid.ActualWidth - ResultsGrid.Padding.Left - ResultsGrid.Padding.Right);
            panel.ItemWidth = width;
            panel.ItemHeight = width * 1.5 + 64;
        }
    }

    private static ScrollViewer? FindScrollViewer(DependencyObject root)
    {
        for (var i = 0; i < Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var child = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChild(root, i);
            if (child is ScrollViewer sv)
            {
                return sv;
            }
            if (FindScrollViewer(child) is { } found)
            {
                return found;
            }
        }
        return null;
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

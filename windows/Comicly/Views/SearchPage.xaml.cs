using Comicly.Core;
using Page = Microsoft.UI.Xaml.Controls.Page;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class SearchPage : Page
{
    public SearchPage()
    {
        InitializeComponent();
    }

    public SearchViewModel ViewModel { get; } = new(App.Core);

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        // Ctrl+K / compact search land here: put the cursor in the box.
        Loaded += FocusQuery;
        if (e.Parameter is string query && query.Length > 0)
        {
            QueryBox.Text = query;
            await SearchAsync(query);
        }
    }

    private void FocusQuery(object sender, RoutedEventArgs e)
    {
        Loaded -= FocusQuery;
        QueryBox.Focus(FocusState.Programmatic);
    }

    private async void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        await SearchAsync(args.QueryText);

    private int _searchedScope = -1;

    private async void OnScopeChanged(object sender, SelectionChangedEventArgs e)
    {
        // The selector also raises SelectionChanged while it loads; only a real change of scope
        // re-runs the search (it used to start a second, overlapping search).
        if (ViewModel.HasSearched && ScopeSelector.SelectedIndex != _searchedScope)
        {
            await SearchAsync(QueryBox.Text);
        }
    }

    private async Task SearchAsync(string query)
    {
        ViewModel.Query = query;
        App.MainWindow.ShowQuery(query);
        _searchedScope = ViewModel.Scope;
        await ViewModel.SearchAsync();
    }

    private void OnSeeAllClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: SearchSectionViewModel section })
        {
            App.MainWindow.NavigateSub(typeof(SourcePage), new SourceSearch(section.Id, ViewModel.Query.Trim()));
        }
    }

    private void OnResultClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: MangaSummary item })
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(item.SourceId, item.Key, item.Title, item.CoverUrl));
        }
    }
}

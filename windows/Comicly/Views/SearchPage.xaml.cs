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

    protected override void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        if (e.Parameter is string query && query.Length > 0)
        {
            QueryBox.Text = query;
            ShowNoResults(query);
        }
        // Ctrl+K / compact search land here: put the cursor in the box.
        Loaded += FocusQuery;
    }

    private void FocusQuery(object sender, RoutedEventArgs e)
    {
        Loaded -= FocusQuery;
        QueryBox.Focus(FocusState.Programmatic);
    }

    private void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        ShowNoResults(args.QueryText);

    // M0: the library is empty and there are no sources, so every search comes back empty.
    private void ShowNoResults(string query)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return;
        }
        Empty.Title = $"No results for “{query.Trim()}”";
        Empty.Text = "Your library is empty and no sources are installed yet. Add a source list to search sources.";
        Empty.Refresh();
    }
}

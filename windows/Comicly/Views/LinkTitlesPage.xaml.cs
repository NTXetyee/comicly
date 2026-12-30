using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class LinkTitlesPage : Page
{
    public LinkTitlesPage()
    {
        InitializeComponent();
    }

    public LinkTitlesViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Tracking"), L.T("Link titles")];

    public TrackerSync Sync => App.Sync;

    public string UnlinkedHeader => ViewModel.UnlinkedCount switch
    {
        0 => L.F($"Every {App.Core.PreferredName} title has a source"),
        1 => L.T("1 title to link"),
        var n => L.F($"{n} titles to link"),
    };

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel.PropertyChanged += (_, a) =>
        {
            if (a.PropertyName == nameof(LinkTitlesViewModel.UnlinkedCount))
            {
                Bindings.Update();
            }
        };
        App.Core.TrackersChanged += OnTrackersChanged;
        await ViewModel.LoadAsync();
        Bindings.Update();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        App.Core.TrackersChanged -= OnTrackersChanged;
    }

    // Titles linked by the automatic search move from "to link" to "Linked" as it goes.
    private bool _reloading;
    private bool _changedAgain;

    private async void OnTrackersChanged(object? sender, EventArgs e)
    {
        if (_reloading)
        {
            _changedAgain = true;
            return;
        }
        _reloading = true;
        try
        {
            do
            {
                _changedAgain = false;
                await Task.Delay(500);
                await ViewModel.LoadAsync();
                Bindings.Update();
            }
            while (_changedAgain);
        }
        finally
        {
            _reloading = false;
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        for (var i = args.Index; i < Crumbs.Length - 1; i++)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnLinkClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not TrackedRow row)
        {
            return;
        }
        var query = new TextBox { Text = row.Title, PlaceholderText = L.T("Search your sources") };
        Services.DialogEscape.Attach(query);
        AutomationProperties.SetName(query, L.T("Search your sources"));
        var search = new Button { Content = L.T("Search") };
        var results = new ListView
        {
            ItemsSource = ViewModel.Candidates,
            SelectionMode = ListViewSelectionMode.Single,
            Height = 320,
            ItemTemplate = (DataTemplate)Resources["CandidateTemplate"],
        };
        AutomationProperties.SetName(results, L.T("Matching titles"));
        var empty = new TextBlock
        {
            Text = L.T("Searching…"),
            Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"],
        };
        var top = new Grid { ColumnSpacing = 8 };
        top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        top.Children.Add(query);
        Grid.SetColumn(search, 1);
        top.Children.Add(search);
        // ContentDialog content is at most ~500 px wide; a wider body was cut off on the right.
        var body = new StackPanel { Spacing = 10, Width = 480 };
        body.Children.Add(new TextBlock
        {
            Text = L.F($"Pick the title to read “{row.Title}” from. It's added to your library with your {App.Core.PreferredName} progress."),
            TextWrapping = TextWrapping.Wrap,
        });
        body.Children.Add(top);
        body.Children.Add(empty);
        body.Children.Add(results);

        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = L.T("Link to a source"),
            Content = body,
            PrimaryButtonText = L.T("Link"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Primary,
            IsPrimaryButtonEnabled = false,
            RequestedTheme = ActualTheme,
        };
        results.SelectionChanged += (_, _) => dialog.IsPrimaryButtonEnabled = results.SelectedItem is LinkCandidate;

        async Task RunSearch()
        {
            empty.Text = L.T("Searching…");
            empty.Visibility = Visibility.Visible;
            await ViewModel.SearchAsync(query.Text);
            empty.Text = ViewModel.Candidates.Count == 0
                ? L.T("Nothing found in your sources. Try another name, or install more sources.")
                : "";
            empty.Visibility = ViewModel.Candidates.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        }
        search.Click += async (_, _) => await RunSearch();
        query.KeyDown += async (_, a) =>
        {
            if (a.Key == Windows.System.VirtualKey.Enter)
            {
                a.Handled = true;
                await RunSearch();
            }
        };
        dialog.Opened += async (_, _) => await RunSearch();

        if (await dialog.ShowAsync() == ContentDialogResult.Primary && results.SelectedItem is LinkCandidate pick)
        {
            await ViewModel.LinkAsync(row, pick);
            Bindings.Update();
        }
        ViewModel.Candidates.Clear();
    }

    private async void OnSearchAgainClick(object sender, RoutedEventArgs e) => await ViewModel.SearchAgainAsync();

    private async void OnUnlinkClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is TrackedRow row)
        {
            await ViewModel.UnlinkAsync(row);
            Bindings.Update();
        }
    }

    private async void OnKeepClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is TrackedRow row)
        {
            await ViewModel.KeepAsync(row);
        }
    }

    private async void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is TrackedRow row)
        {
            await ViewModel.RemoveAsync(row);
        }
    }
}

using Comicly.Core;
using Comicly.ViewModels;
using Xunit;

namespace Comicly.Tests;

/// <summary>M1 view models against the in-memory core, which always has the demo source.</summary>
public sealed class SourcesTests
{
    private const string Demo = "comicly.demo";
    private const string DemoJa = "comicly.demo-ja";

    [Fact]
    public void Source_lists_include_the_demo_list() => UiThread.Run(async core =>
    {
        var vm = new SourceListsViewModel(core);
        await vm.LoadAsync();

        Assert.False(vm.IsEmpty);
        Assert.Contains(vm.Lists, l => l.Name.Contains("Demo", StringComparison.Ordinal));
        Assert.Null(vm.ErrorMessage);
    });

    [Fact]
    public void Adding_an_empty_url_asks_for_one() => UiThread.Run(async core =>
    {
        var vm = new SourceListsViewModel(core);
        await vm.LoadAsync();
        vm.NewUrl = "   ";

        Assert.Equal("Paste the address of a source list first.", await vm.AddAsync());
    });

    [Fact]
    public void Browse_shows_installed_and_available_sources_and_installs_updates_uninstalls() => UiThread.Run(async core =>
    {
        var vm = new BrowseViewModel(core);
        await vm.LoadAsync();

        var demo = Assert.Single(vm.Installed, s => s.Id == Demo);
        Assert.True(demo.UpdateAvailable);
        var ja = Assert.Single(vm.Available, s => s.Id == DemoJa);
        Assert.Contains("Japanese", ja.Subtitle);

        Assert.Null(await vm.InstallAsync(ja));
        await vm.LoadAsync();
        // W10: it moves to Installed straight away.
        Assert.Contains(vm.Installed, s => s.Id == DemoJa);
        Assert.DoesNotContain(vm.Available, s => s.Id == DemoJa);

        Assert.Null(await vm.UpdateAsync(vm.Installed.Single(s => s.Id == Demo)));
        await vm.LoadAsync();
        Assert.False(vm.Installed.Single(s => s.Id == Demo).UpdateAvailable);

        Assert.Null(await vm.SetPreferredAsync(vm.Installed.Single(s => s.Id == DemoJa)));
        await vm.LoadAsync();
        Assert.Equal(DemoJa, vm.Installed[0].Id);
        Assert.True(vm.Installed[0].Preferred);

        Assert.Null(await vm.UninstallAsync(vm.Installed.Single(s => s.Id == DemoJa)));
        await vm.LoadAsync();
        Assert.DoesNotContain(vm.Installed, s => s.Id == DemoJa);
    });

    [Fact]
    public void Browse_filters_available_sources_by_name_and_language() => UiThread.Run(async core =>
    {
        var vm = new BrowseViewModel(core);
        await vm.LoadAsync();
        var ja = Assert.Single(vm.Available, s => s.Id == DemoJa);

        vm.AvailableQuery = "no such source";
        Assert.Empty(vm.Available);
        Assert.StartsWith("0 of ", vm.AvailableCountText);

        vm.AvailableQuery = "";
        vm.LanguageIndex = vm.Languages.ToList().IndexOf("Japanese");
        Assert.Contains(vm.Available, s => s.Id == DemoJa);
        Assert.All(vm.Available, s => Assert.Contains("Japanese", s.Subtitle));

        vm.LanguageIndex = 0;
        Assert.Contains(vm.Available, s => s.Id == ja.Id);
    });

    [Fact]
    public void Source_page_pages_through_a_listing() => UiThread.Run(async core =>
    {
        var vm = new SourceBrowseViewModel(core, Demo);
        await vm.LoadAsync();

        Assert.Null(vm.ErrorMessage);
        Assert.Equal(["Popular", "Latest"], vm.Listings.Select(l => l.Name));
        Assert.Equal(0, vm.ListingIndex);
        Assert.Equal(20, vm.Items.Count);
        Assert.True(vm.HasNext);

        await vm.LoadMoreAsync();
        Assert.Equal(40, vm.Items.Count);
        Assert.Equal(vm.Items.Count, vm.Items.Select(i => i.Key).Distinct().Count());
    });

    [Fact]
    public void Source_page_searches_with_query_and_filters() => UiThread.Run(async core =>
    {
        var vm = new SourceBrowseViewModel(core, Demo);
        await vm.LoadAsync();
        Assert.Contains(vm.Filters, f => f is SortFilterViewModel);
        Assert.Contains(vm.Filters, f => f is CheckFilterViewModel);
        Assert.Contains(vm.Filters, f => f is NoteFilterViewModel);
        var firstTitle = vm.Items[0].Title;

        vm.Query = firstTitle;
        await vm.SearchAsync();
        Assert.True(vm.IsSearching);
        Assert.Contains(vm.Items, i => i.Title == firstTitle);

        // Every filter produces a value the core accepts.
        var check = vm.Filters.OfType<CheckFilterViewModel>().First();
        check.State = true;
        vm.Query = "";
        await vm.SearchAsync();
        Assert.Null(vm.ErrorMessage);
        Assert.Contains(vm.CurrentFilterValues(), v => v is FilterValue.Check { Value: 1 });

        vm.ResetFilters();
        Assert.DoesNotContain(vm.CurrentFilterValues(), v => v is FilterValue.Check);
        // W12: filters left at their defaults aren't sent.
        Assert.Empty(vm.CurrentFilterValues());
    });

    [Fact]
    public void Multi_select_options_cycle_include_exclude_off()
    {
        var option = new FilterOptionViewModel("Action", "action", canExclude: true);
        option.Cycle();
        Assert.True(option.IsIncluded);
        option.Cycle();
        Assert.True(option.IsExcluded);
        option.Cycle();
        Assert.Equal(0, option.State);
    }

    [Fact]
    public void Global_search_streams_results_per_source() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var title = browse.Items[0].Title;

        var vm = new SearchViewModel(core) { Query = title };
        await vm.SearchAsync();

        Assert.Equal(SearchViewModel.LibrarySectionId, vm.Sections[0].Id);
        var demo = Assert.Single(vm.Sections, s => s.Id == Demo);
        Assert.False(demo.IsLoading);
        Assert.Contains(demo.Items, i => i.Title == title);
        Assert.False(vm.IsBusy);
    });

    [Fact]
    public void Overlapping_searches_finish_with_one_section_per_source() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var title = browse.Items[0].Title;

        // Opening Search with a query used to start a second search from the scope selector.
        var vm = new SearchViewModel(core) { Query = title };
        var first = vm.SearchAsync();
        var second = vm.SearchAsync();
        var both = Task.WhenAll(first, second);
        Assert.Same(both, await Task.WhenAny(both, Task.Delay(TimeSpan.FromSeconds(20))));

        var demo = Assert.Single(vm.Sections, s => s.Id == Demo);
        Assert.False(demo.IsLoading);
        Assert.Contains(demo.Items, i => i.Title == title);
        Assert.False(vm.IsBusy);
    });

    [Fact]
    public void Library_search_ignores_case_in_turkish_culture() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var item = browse.Items.First(i => i.Title.Contains('i', StringComparison.Ordinal) || i.Title.Contains('I', StringComparison.Ordinal));
        await core.AddToLibraryAsync(Demo, item.Key, []);

        var previous = System.Globalization.CultureInfo.CurrentCulture;
        System.Globalization.CultureInfo.CurrentCulture = new System.Globalization.CultureInfo("tr-TR");
        try
        {
            var vm = new SearchViewModel(core) { Query = item.Title.ToUpperInvariant(), Scope = 1 };
            await vm.SearchAsync();
            var library = Assert.Single(vm.Sections, s => s.Id == SearchViewModel.LibrarySectionId);
            Assert.Contains(library.Items, i => i.Key == item.Key);

            vm.Query = item.Title.ToLowerInvariant();
            await vm.SearchAsync();
            library = Assert.Single(vm.Sections, s => s.Id == SearchViewModel.LibrarySectionId);
            Assert.Contains(library.Items, i => i.Key == item.Key);
        }
        finally
        {
            System.Globalization.CultureInfo.CurrentCulture = previous;
        }
    });

    [Fact]
    public void Reader_loads_a_chapter_and_moves_between_chapters() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var title = new TitleViewModel(core, new TitleRef(Demo, browse.Items[0].Key, browse.Items[0].Title));
        await title.LoadAsync();
        var chapters = title.Chapters.Select(c => c.Chapter).ToList();
        Assert.True(chapters.Count > 1);

        // Open the last chapter in the list (the oldest when the list is newest first).
        var reader = new ReaderViewModel(core, new ReaderRef(Demo, title.Ref.Key, title.Title, chapters, chapters.Count - 1));
        await reader.LoadAsync();
        Assert.Null(reader.ErrorMessage);
        Assert.NotEmpty(reader.Pages);
        Assert.All(reader.Pages, p => Assert.True(p.ImageUrl is not null || p.Text is not null));
        Assert.True(reader.HasNext);
        Assert.False(reader.HasPrevious);

        var first = reader.Index;
        await reader.NextAsync();
        Assert.NotEqual(first, reader.Index);
        Assert.NotEmpty(reader.Pages);
        Assert.True(reader.HasPrevious);
    });

    [Fact]
    public void Title_from_an_uninstalled_source_shows_library_state_and_can_be_removed() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var item = browse.Items[0];
        var first = new TitleViewModel(core, new TitleRef(Demo, item.Key, item.Title));
        await first.LoadAsync();
        Assert.Null(await first.AddToLibraryAsync([]));

        var sources = new BrowseViewModel(core);
        await sources.LoadAsync();
        Assert.Null(await sources.UninstallAsync(sources.Installed.Single(s => s.Id == Demo)));

        var vm = new TitleViewModel(core, new TitleRef(Demo, item.Key, item.Title));
        await vm.LoadAsync();
        Assert.True(vm.SourceMissing);
        Assert.True(vm.InLibrary);
        Assert.True(vm.ShowActions);
        Assert.Equal("Source not installed", vm.StatusText);
        Assert.Null(await vm.RemoveFromLibraryAsync());
        Assert.False(vm.InLibrary);
    });

    [Fact]
    public void Title_page_loads_adds_to_a_folder_and_records_history() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var item = browse.Items[0];
        var folders = new LibrarySettingsViewModel(core);
        await folders.LoadAsync();
        await folders.CreateFolderAsync("Favorites");
        var favorites = (await core.GetFoldersAsync()).Single(f => f.Name == "Favorites");

        var vm = new TitleViewModel(core, new TitleRef(Demo, item.Key, item.Title));
        await vm.LoadAsync();
        Assert.Null(vm.ErrorMessage);
        Assert.Equal(item.Title, vm.Title);
        Assert.NotEmpty(vm.Chapters);
        Assert.False(vm.InLibrary);
        Assert.Null(await vm.GetDefaultFolderAsync());

        Assert.Null(await vm.AddToLibraryAsync([favorites.Id]));
        Assert.True(vm.InLibrary);
        var choices = await vm.GetFolderChoicesAsync();
        Assert.True(choices.Single(c => c.Id == favorites.Id).IsSelected);

        var library = new LibraryViewModel(core);
        await library.LoadAsync(favorites.Id);
        var card = Assert.Single(library.Items);
        Assert.Equal(item.Key, card.Entry.Key);
        Assert.NotNull(card.CoverUrl);

        var history = new HistoryViewModel(core);
        await history.LoadAsync();
        Assert.Equal(item.Title, history.Groups[0][0].Title);
        Assert.Equal("Today", history.Groups[0].Header);

        Assert.Null(await vm.RemoveFromLibraryAsync());
        Assert.False(vm.InLibrary);
    });

    [Fact]
    public void Default_folder_skips_the_picker() => UiThread.Run(async core =>
    {
        var reading = (await core.GetFoldersAsync())[0];
        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { DefaultFolderId = reading.Id });
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();

        var vm = new TitleViewModel(core, new TitleRef(Demo, browse.Items[1].Key));
        await vm.LoadAsync();

        Assert.Equal(reading.Id, await vm.GetDefaultFolderAsync());
    });

    [Fact]
    public void Incognito_records_no_history_and_history_can_be_cleared() => UiThread.Run(async core =>
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        await new TitleViewModel(core, new TitleRef(Demo, browse.Items[0].Key)).LoadAsync();

        var history = new HistoryViewModel(core);
        await history.LoadAsync();
        Assert.Equal(1, history.Count);

        Assert.Null(await history.ClearAsync());
        await history.LoadAsync();
        Assert.True(history.IsEmpty);

        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { Incognito = true });
        await new TitleViewModel(core, new TitleRef(Demo, browse.Items[2].Key)).LoadAsync();
        await history.LoadAsync();
        Assert.True(history.IsEmpty);
        Assert.True(history.Incognito);
    });

    [Fact]
    public void Onboarding_progress_is_kept_by_the_core() => UiThread.Run(async core =>
    {
        var store = new CoreOnboardingStore(core);
        var vm = new OnboardingViewModel(store);
        await vm.LoadAsync();
        Assert.Equal(["O1", "O4"], vm.Steps.Select(s => s.Id));

        await vm.SkipAsync(); // Skip setup on Welcome

        var again = new OnboardingViewModel(new CoreOnboardingStore(core));
        await again.LoadAsync();
        Assert.False(again.IsActive);
    });

    [Fact]
    public void Grid_or_list_is_saved_in_the_core() => UiThread.Run(async core =>
    {
        var vm = new LibraryViewModel(core);
        await vm.LoadAsync(null);
        Assert.False(vm.IsListLayout);

        vm.IsListLayout = true;
        await Task.Delay(200, TestContext.Current.CancellationToken);

        Assert.True((await core.GetSettingsAsync()).LibraryListView);
        var again = new LibraryViewModel(core);
        await again.LoadAsync(null);
        Assert.True(again.IsListLayout);
    });

    [Fact]
    public void A_broken_source_file_reports_an_error() => UiThread.Run(async core =>
    {
        var vm = new BrowseViewModel(core);
        Assert.Null(await vm.InstallFileAsync([1, 2, 3]));
        Assert.NotNull(vm.ErrorMessage);
    });

    [Fact]
    public void Several_source_files_install_with_one_summary() => UiThread.Run(async core =>
    {
        var vm = new BrowseViewModel(core);
        var summary = await vm.InstallFilesAsync([
            new BrowseViewModel.SourceFile("broken.aix", [1, 2, 3]),
            new BrowseViewModel.SourceFile("empty.aix", []),
        ]);

        Assert.NotNull(summary);
        Assert.StartsWith("Installed 0 sources, 2 failed: broken.aix: ", summary);
        Assert.Contains("empty.aix: ", summary);
        Assert.True(vm.LastInstallHadFailures);
        Assert.Null(await vm.InstallFilesAsync([]));
    });

    [Fact]
    public void Runtime_errors_read_as_friendly_text()
    {
        Assert.StartsWith("This source needs the source runtime",
            SearchViewModel.FriendlySourceError("source error: the WASM runtime is not available in this build yet"));
    }
}

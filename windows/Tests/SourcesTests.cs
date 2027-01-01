using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Services;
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

    // Reader (M2) -----------------------------------------------------------------------------

    private static async Task<TitleViewModel> OpenDemoTitleAsync(CoreHost core)
    {
        var browse = new SourceBrowseViewModel(core, Demo);
        await browse.LoadAsync();
        var title = new TitleViewModel(core, new TitleRef(Demo, browse.Items[0].Key, browse.Items[0].Title));
        await title.LoadAsync();
        Assert.True(title.Chapters.Count > 2);
        return title;
    }

    [Fact]
    public void Reader_loads_a_chapter_and_moves_between_chapters_in_reading_order() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);

        // The source lists newest first: the last row is the first chapter to read.
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        Assert.Null(reader.ErrorMessage);
        Assert.NotEmpty(reader.Pages);
        Assert.All(reader.Pages, p => Assert.True(p.ImageUrl is not null || p.Text is not null));
        Assert.True(reader.HasNext);
        Assert.False(reader.HasPrevious);
        Assert.Equal($"Page 1 of {reader.Pages.Count}", reader.PageCountText);

        await reader.NextAsync();
        Assert.Equal(title.Chapters[^2].Chapter.Key, reader.Chapter.Key);
        Assert.NotEmpty(reader.Pages);
        Assert.True(reader.HasPrevious);
        await reader.PreviousAsync();
        Assert.Equal(title.Chapters[^1].Chapter.Key, reader.Chapter.Key);
    });

    [Fact]
    public void Reader_records_progress_throttled_and_marks_the_chapter_read_on_the_last_page() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        var row = title.Chapters[^1];
        var now = DateTimeOffset.UnixEpoch;
        var reader = new ReaderViewModel(core, title.ReaderFor(row)) { Clock = () => now };
        await reader.LoadAsync();
        Assert.True(reader.Pages.Count > 3);

        async Task<ChapterProgress?> Progress() =>
            (await core.GetChapterProgressAsync(Demo, title.Ref.Key)).FirstOrDefault(p => p.ChapterKey == row.Chapter.Key);

        // Opening the chapter wrote page 0; a quick scroll is held back until the interval passes.
        await reader.ReportPageAsync(1);
        await reader.ReportPageAsync(2);
        Assert.Equal(0u, (await Progress())!.Page);
        await reader.FlushProgressAsync();
        Assert.Equal(2u, (await Progress())!.Page);
        Assert.Equal("Page 3 of " + reader.Pages.Count, reader.PageCountText);

        now += ReaderViewModel.ProgressInterval;
        await reader.ReportPageAsync(3);
        Assert.Equal(3u, (await Progress())!.Page);

        // The last page is always written at once and marks the chapter read.
        await reader.ReportPageAsync(reader.Pages.Count - 1);
        Assert.True((await Progress())!.Read);

        // The title page shows it, and Continue moves on to the next chapter.
        await title.RefreshProgressAsync();
        Assert.True(title.Chapters[^1].IsRead);
        Assert.Equal(0.5, title.Chapters[^1].ContentOpacity);
        Assert.Contains("read", title.Chapters[^1].AutomationName);
        Assert.NotNull(title.Resume);
        Assert.Equal(title.Chapters[^2].Chapter.Key, title.Resume!.Chapter.Key);
        Assert.StartsWith("Continue", title.ResumeText);
    });

    [Fact]
    public void Title_resumes_on_the_saved_page_and_marks_chapters_read_or_unread() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        Assert.Equal("Start reading", title.ResumeText);
        Assert.Equal(title.Chapters[^1].Chapter.Key, title.ReaderForResume()!.Start.Key);

        var row = title.Chapters[^1];
        var reader = new ReaderViewModel(core, title.ReaderFor(row)) { Clock = () => DateTimeOffset.UnixEpoch };
        await reader.LoadAsync();
        await reader.ReportPageAsync(2);
        await reader.FlushProgressAsync();

        await title.RefreshProgressAsync();
        row = title.Chapters[^1];
        Assert.False(row.IsRead);
        Assert.Equal($"Page 3 of {reader.Pages.Count}", row.ProgressText);
        Assert.Equal(2u, row.StartPage);
        var resume = title.ReaderForResume()!;
        Assert.Equal(row.Chapter.Key, resume.Start.Key);
        Assert.Equal(2u, resume.StartPage);

        // Reopening lands on the saved page.
        var again = new ReaderViewModel(core, title.ReaderFor(row));
        await again.LoadAsync();
        Assert.Equal(2, again.CurrentPage);
        Assert.True(again.IsPaged ? again.CurrentSpread!.Contains(2) : again.PendingScrollPage == 2);

        // In the strip a setting or a resized window doesn't ask for a jump: the page view would wait for it forever.
        await again.SetTitleModeAsync(TitleReadingMode.Vertical);
        Assert.Equal(2, again.PendingScrollPage);
        again.ScrolledToPending();
        await again.UpdateSettingsAsync(s => s with { ReaderBackground = ReaderBackground.Gray });
        again.SetWideWindow(true);
        await again.SetTitleModeAsync(TitleReadingMode.Vertical); // The mode that's on already.
        Assert.Equal((-1, 2), (again.PendingScrollPage, again.CurrentPage));
        await again.SetTitleModeAsync(TitleReadingMode.Default);
        again.ScrolledToPending();

        // Mark previous as read from the third chapter (reading order) marks three chapters.
        await title.MarkPreviousReadAsync(title.Chapters[^3]);
        Assert.True(title.Chapters[^1].IsRead && title.Chapters[^2].IsRead && title.Chapters[^3].IsRead);
        Assert.False(title.Chapters[^4].IsRead);

        await title.SetReadAsync([title.Chapters[^1]], false);
        Assert.False(title.Chapters[^1].IsRead);
        Assert.Equal("", title.Chapters[^1].ProgressText);
    });

    [Fact]
    public void Spreads_keep_the_first_page_and_wide_pages_alone()
    {
        Assert.Equal([new Spread(0, null), new Spread(1, null), new Spread(2, null)],
            ReaderViewModel.BuildSpreads(3, false, new HashSet<int>()));
        Assert.Equal([new Spread(0, null), new Spread(1, 2), new Spread(3, 4), new Spread(5, null)],
            ReaderViewModel.BuildSpreads(6, true, new HashSet<int>()));
        // Page 3 is a double spread in one image: it stands alone, and so does page 2 before it.
        Assert.Equal([new Spread(0, null), new Spread(1, 2), new Spread(3, null), new Spread(4, 5)],
            ReaderViewModel.BuildSpreads(6, true, new HashSet<int> { 3 }));
        Assert.Equal([new Spread(0, null), new Spread(1, null), new Spread(2, null), new Spread(3, 4)],
            ReaderViewModel.BuildSpreads(5, true, new HashSet<int> { 2 }));
    }

    [Fact]
    public void Paged_reader_turns_spreads_shows_the_end_page_and_crosses_chapters() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.SetTitleReadingModeAsync(Demo, title.Ref.Key, TitleReadingMode.RightToLeft);
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1])) { Clock = () => DateTimeOffset.UnixEpoch };
        await reader.LoadAsync();
        Assert.True(reader.IsPaged && reader.IsRightToLeft);
        Assert.Equal(TitleReadingMode.RightToLeft, reader.TitleMode);
        var count = reader.Pages.Count;
        Assert.Equal(count, reader.Spreads.Count);

        // Two pages side by side in a wide window, the cover alone.
        reader.SetWideWindow(true);
        Assert.Equal(new Spread(0, null), reader.CurrentSpread);
        await reader.TurnForwardAsync();
        Assert.Equal(new Spread(1, 2), reader.CurrentSpread);
        Assert.Equal(2, reader.CurrentPage);
        // A pair that splits keeps its first page on screen.
        reader.SetWideWindow(false);
        Assert.Equal(new Spread(1, null), reader.CurrentSpread);
        Assert.Equal(1, reader.CurrentPage);
        reader.SetWideWindow(true);
        Assert.Equal(new Spread(1, 2), reader.CurrentSpread);
        reader.MarkWide(1);
        Assert.Equal(new Spread(1, null), reader.CurrentSpread);

        // Back before the first page opens the previous chapter: there is none here.
        await reader.GoToPageAsync(0);
        await reader.TurnBackAsync();
        Assert.Equal(title.Chapters[^1].Chapter.Key, reader.Chapter.Key);

        // Past the last page: the end page (the chapter is read), then the next chapter.
        await reader.GoToPageAsync(count - 1);
        Assert.False(reader.IsAtEnd);
        await reader.TurnForwardAsync();
        Assert.True(reader.IsAtEnd);
        Assert.Null(reader.CurrentSpread);
        Assert.Equal(new ChapterRow(title.Chapters[^2].Chapter).Title, reader.NextChapterTitle);
        var progress = (await core.GetChapterProgressAsync(Demo, title.Ref.Key)).Single(p => p.ChapterKey == title.Chapters[^1].Chapter.Key);
        Assert.True(progress.Read);
        await reader.TurnForwardAsync();
        Assert.Equal(title.Chapters[^2].Chapter.Key, reader.Chapter.Key);
        Assert.Equal(0, reader.CurrentPage);
        Assert.False(reader.IsAtEnd);

        // Back from the first page of a chapter lands on the last page of the one before.
        await reader.TurnBackAsync();
        Assert.Equal(title.Chapters[^1].Chapter.Key, reader.Chapter.Key);
        Assert.Equal(count - 1, reader.CurrentPage);
    });

    [Fact]
    public void Reading_mode_is_chosen_per_title() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        Assert.Equal(TitleReadingMode.Default, reader.TitleMode);
        Assert.StartsWith("Default · ", reader.ModeLabel);

        await reader.SetTitleModeAsync(TitleReadingMode.Webtoon);
        Assert.True(reader.IsStrip);
        Assert.Equal("Long strip", reader.ModeLabel);
        Assert.Equal(await core.CropFitsAsync(Demo, title.Ref.Key), reader.CanCrop);
        await reader.SetTitleModeAsync(TitleReadingMode.LeftToRight);
        Assert.True(reader.CanCrop);
        Assert.True(reader.IsPaged && !reader.IsRightToLeft);
        await reader.SetTitleModeAsync(TitleReadingMode.Vertical);
        Assert.Equal(ReadingMode.Vertical, reader.Mode);

        // The choice is the title's: a new reader opens in it.
        var again = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^2]));
        await again.LoadAsync();
        Assert.Equal(ReadingMode.Vertical, again.Mode);
        Assert.Equal(TitleReadingMode.Vertical, again.TitleMode);

        // Settings › Reader › Default mode applies to titles left on Default.
        await again.SetTitleModeAsync(TitleReadingMode.Default);
        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { ReaderDefaultMode = ReadingMode.LeftToRight });
        await again.ReloadSettingsAsync();
        Assert.Equal(ReadingMode.LeftToRight, again.Mode);
        Assert.Equal(6, ReadingModeOption.All.Count);
    });

    [Fact]
    public void Reopening_a_finished_chapter_keeps_it_read_and_continue_where_it_was() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        var first = title.Chapters[^1];
        var reader = new ReaderViewModel(core, title.ReaderFor(first));
        await reader.LoadAsync();
        await reader.ReportPageAsync(reader.Pages.Count - 1);
        await title.RefreshProgressAsync();
        var resumeKey = title.Resume!.Chapter.Key;
        Assert.Equal(title.Chapters[^2].Chapter.Key, resumeKey);

        // Opening it again from the top writes page 0, but it stays read and Continue doesn't move.
        var again = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await again.LoadAsync();
        await again.ReportPageAsync(1);
        await again.FlushProgressAsync();
        await title.RefreshProgressAsync();
        Assert.True(title.Chapters[^1].IsRead);
        Assert.Equal(resumeKey, title.Resume!.Chapter.Key);
    });

    [Fact]
    public void Preload_takes_the_pages_after_the_one_on_screen() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { ReaderPreloadPages = 2 });
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        await reader.GoToPageAsync(1);
        Assert.Equal([2, 3], reader.PagesToPreload().Select(p => p.Index));
    });

    [Fact]
    public void Reader_pane_changes_settings_lists_chapters_and_keeps_text_pages_alone() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.SetTitleReadingModeAsync(Demo, title.Ref.Key, TitleReadingMode.RightToLeft);
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();

        // R3: settings apply to every title and to this reader at once.
        await reader.UpdateSettingsAsync(s => s with { ReaderPageLayout = PageLayout.Double, ReaderBackground = ReaderBackground.White });
        Assert.True(reader.DoublePage);
        Assert.Equal(ReaderBackground.White, (await core.GetSettingsAsync()).ReaderBackground);

        // The demo chapter ends with a text page: never paired with an image.
        var last = reader.Pages.Count - 1;
        Assert.True(reader.Pages[last].IsText);
        Assert.Contains(new Spread(last, null), reader.Spreads);

        // R4: the title's chapters with read state, the one open among them.
        var rows = await reader.ChapterListAsync();
        Assert.Equal(title.Chapters.Count, rows.Count);
        Assert.Contains(rows, r => r.Chapter.Key == reader.Chapter.Key);
        await reader.OpenChapterAsync(title.Chapters[^2].Chapter);
        Assert.Equal(title.Chapters[^2].Chapter.Key, reader.Chapter.Key);

        // Upscaling: the core keeps the title's choice; Settings › Upscaling is the default.
        await reader.LoadUpscaleAsync();
        Assert.False(reader.UpscaleOn);
        reader.SetUpscale(on: true, scale: 3);
        Assert.Equal(3, reader.UpscaleScale);
        Assert.Equal("animevideov3", reader.UpscaleModel);
        await Task.Delay(200);
        var again = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await again.LoadUpscaleAsync();
        Assert.True(again.UpscaleOn);
        Assert.Equal(3, again.UpscaleScale);
        reader.SetUpscale(on: false);
    });

    [Fact]
    public void Incognito_reader_records_no_progress() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { Incognito = true });
        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        await reader.ReportPageAsync(reader.Pages.Count - 1);
        Assert.Empty(await core.GetChapterProgressAsync(Demo, title.Ref.Key));
    });

    [Fact]
    public void Library_resume_button_continues_the_title_read_last() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.AddToLibraryAsync(Demo, title.Ref.Key, []);
        var library = new LibraryViewModel(core);
        await library.LoadAsync(null);
        Assert.False(library.ShowResumeButton);

        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        await library.LoadAsync(null);
        Assert.True(library.ShowResumeButton);
        Assert.Equal($"Continue {title.Title}", library.ResumeButtonText);

        var resume = await library.ResumeAsync(Demo, title.Ref.Key, title.Title);
        Assert.NotNull(resume);
        Assert.Equal(title.Chapters[^1].Chapter.Key, resume!.Start.Key);
        Assert.Equal(title.Chapters.Count, resume.Chapters.Count);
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
        // M3: the tracker step (O2) sits between Welcome and Sources; M4 adds upscaling (O6) last.
        Assert.Equal(["O1", "O2", "O4", "O6"], vm.Steps.Select(s => s.Id));

        await vm.SkipAsync(); // Skip setup on Welcome, the tracker step included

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

    // Downloads (M2) --------------------------------------------------------------------------

    private static async Task WaitUntilAsync(Func<Task<bool>> done, int seconds = 30)
    {
        var until = DateTime.UtcNow.AddSeconds(seconds);
        while (!await done())
        {
            Assert.True(DateTime.UtcNow < until, "timed out");
            await Task.Delay(100);
        }
    }

    [Fact]
    public void A_downloaded_chapter_reads_from_disk_and_can_be_deleted() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        var first = title.Chapters[^1];
        await title.DownloadAsync([first]);
        await WaitUntilAsync(async () => (await core.GetDownloadedChaptersAsync(Demo, title.Ref.Key)).Contains(first.Chapter.Key));

        await title.RefreshDownloadsAsync();
        Assert.True(title.Chapters[^1].IsDownloaded);
        Assert.Equal("Downloaded", title.Chapters[^1].DownloadText);
        Assert.Equal(1, title.DownloadedCount);
        Assert.True(await core.GetDownloadSizeAsync() > 0);

        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        Assert.All(reader.Pages.Where(p => p.ImageUrl is not null), p => Assert.StartsWith("file://", p.ImageUrl));

        await title.DeleteDownloadsAsync([title.Chapters[^1]]);
        Assert.False(title.Chapters[^1].IsDownloaded);
        Assert.Empty(await core.GetDownloadedChaptersAsync(Demo, title.Ref.Key));
    });

    [Fact]
    public void Download_queue_pauses_cancels_and_resumes() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.PauseDownloadsAsync();
        await title.DownloadAsync([title.Chapters[^1], title.Chapters[^2]]);

        var queue = new DownloadsViewModel(core);
        await queue.LoadAsync();
        Assert.Equal(2, queue.Count);
        Assert.True(queue.IsPaused);
        Assert.Equal("Resume all", queue.PauseButtonText);
        Assert.Equal("Waiting", Assert.Single(queue.Groups).Header);
        Assert.Equal(2, queue.Groups[0].Count);
        // Oldest chapter first (the source lists newest first).
        Assert.Equal(title.Chapters[^1].Chapter.Key, queue.Rows[0].Item.Chapter.Key);

        await title.RefreshDownloadsAsync();
        Assert.Equal(DownloadState.Paused, title.Chapters[^1].QueueState);

        await queue.CancelAsync(queue.Rows[1]);
        await queue.LoadAsync();
        Assert.Equal(1, queue.Count);
        await title.DownloadAsync([title.Chapters[^3], title.Chapters[^4]]);
        await queue.LoadAsync();
        Assert.Equal(3, queue.Count);
        await queue.CancelAllAsync();
        await queue.LoadAsync();
        Assert.True(queue.IsEmpty);
        await title.DownloadAsync([title.Chapters[^1]]);
        await queue.LoadAsync();

        await queue.TogglePauseAsync();
        await WaitUntilAsync(async () => (await core.GetDownloadedChaptersAsync(Demo, title.Ref.Key)).Length == 1);
        await queue.LoadAsync();
        Assert.True(queue.IsEmpty);
        queue.Dispose();
    });

    [Fact]
    public void Library_downloads_unread_chapters() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.AddToLibraryAsync(Demo, title.Ref.Key, []);
        await core.PauseDownloadsAsync();
        await title.SetReadAsync([title.Chapters[^1]], true);
        var library = new LibraryViewModel(core);
        await library.LoadAsync(null);
        var count = await library.DownloadUnreadAsync(library.Items.Single());
        Assert.Equal(title.Chapters.Count - 1, count);
        Assert.Equal(title.Chapters.Count - 1, (await core.GetDownloadsAsync()).Length);
        Assert.Equal(0, await library.DownloadUnreadAsync(library.Items.Single()));
    });

    [Fact]
    public void Download_queue_reorders_waiting_rows() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await core.PauseDownloadsAsync();
        await title.DownloadAsync([title.Chapters[^1], title.Chapters[^2], title.Chapters[^3]]);
        var queue = new DownloadsViewModel(core);
        await queue.LoadAsync();
        var last = queue.Rows[2];
        await queue.MoveAsync(last, int.MinValue);
        await queue.LoadAsync();
        Assert.Equal(last.Id, queue.Rows[0].Id);
        await queue.MoveAsync(queue.Rows[0], 1);
        await queue.LoadAsync();
        Assert.Equal(last.Id, queue.Rows[1].Id);
        queue.Dispose();
    });

    [Fact]
    public void Old_downloads_keep_working_after_the_location_changes() => UiThread.Run(async core =>
    {
        var title = await OpenDemoTitleAsync(core);
        await title.DownloadAsync([title.Chapters[^1]]);
        await WaitUntilAsync(async () => (await core.GetDownloadedChaptersAsync(Demo, title.Ref.Key)).Length == 1);

        var settings = new DownloadSettingsViewModel(core);
        var folder = Path.Combine(Path.GetTempPath(), "comicly-dl-" + Guid.NewGuid().ToString("N"));
        await settings.SetLocationAsync(folder);
        Assert.Equal(folder, settings.Location);

        await title.DownloadAsync([title.Chapters[^2]]);
        await WaitUntilAsync(async () => (await core.GetDownloadedChaptersAsync(Demo, title.Ref.Key)).Length == 2);
        Assert.NotEmpty(Directory.GetFiles(folder, "*", SearchOption.AllDirectories));

        var reader = new ReaderViewModel(core, title.ReaderFor(title.Chapters[^1]));
        await reader.LoadAsync();
        var page = reader.Pages.First(p => p.ImageUrl is not null).ImageUrl!;
        Assert.StartsWith("file://", page);
        Assert.True(File.Exists(new Uri(page).LocalPath));
        Assert.DoesNotContain(folder, new Uri(page).LocalPath);
    });

    // Trackers (M3 slice 1) --------------------------------------------------------------------

    [Fact]
    public void Tracking_starts_disconnected_and_rejects_a_redirect_without_a_token() => UiThread.Run(async core =>
    {
        var vm = new TrackingViewModel(core);
        await vm.LoadAsync();
        Assert.False(vm.IsConnected);
        Assert.Equal("Not connected", vm.AccountText);
        // Comicly's AniList client id is built in, so Connect is available.
        Assert.False(vm.SignInUnavailable);
        Assert.Contains("client_id=60281", core.TrackerSignInUrl(TrackingViewModel.AniList));
        Assert.Null(await vm.CompleteSignInAsync("comicly://auth/anilist#error=access_denied"));
        Assert.Contains("refused", vm.ErrorMessage);
        Assert.Equal("comicly://auth/anilist", core.TrackerRedirectUri(TrackingViewModel.AniList));
        // The count reads the list the last sync stored (2026-12-17): signed out, nothing to report
        // and no error (the card is hidden then).
        await vm.CountListAsync();
        Assert.Null(vm.ErrorMessage);
        Assert.Equal("Nothing on your AniList list yet", vm.LinkText);
    });

    [Fact]
    public void Sync_summary_and_empty_link_page() => UiThread.Run(async core =>
    {
        var at = new DateTime(2026, 12, 16, 9, 5, 0);
        var quiet = new TrackerSyncResult(0, 0, 0, 0, 0, 0, null, null);
        Assert.EndsWith("Everything matches.", TrackerSync.Describe(quiet, at));
        var busy = new TrackerSyncResult(3, 1, 1, 2, 4, 2, "Sign in to AniList again", "x.json");
        var text = TrackerSync.Describe(busy, at);
        Assert.Contains("3 new, 1 updated, 4 sent, 1 removed on AniList", text);
        Assert.EndsWith("2 waiting: Sign in to AniList again.", text);

        // Not signed in: no sync runs, nothing is listed and nothing waits.
        var sync = new TrackerSync(core);
        await sync.SyncAsync(force: true);
        Assert.Equal("", sync.StatusText);
        var page = new LinkTitlesViewModel(core);
        await page.LoadAsync();
        Assert.Equal(0, page.UnlinkedCount);
        Assert.True(page.HasNothing);
        Assert.Empty(await core.GetSyncQueueAsync());
    });

    [Fact]
    public void Change_source_moves_a_title_and_reports_misses() => UiThread.Run(async core =>
    {
        var item = (await core.BrowseAsync(Demo, null, "crimson", [], 1)).Items[0];
        var id = await core.AddToLibraryAsync(Demo, item.Key, []);

        // Only one source installed: nowhere to go.
        var alone = new ChangeSourceViewModel(core, id, Demo, item.Title);
        await alone.SearchAsync();
        Assert.Empty(alone.Results);
        Assert.StartsWith("Install another source", alone.StatusText);

        await core.InstallSourceAsync(DemoJa);
        var vm = new ChangeSourceViewModel(core, id, Demo, item.Title);
        await vm.SearchAsync();
        Assert.NotEmpty(vm.Results);
        Assert.All(vm.Results, r => Assert.Equal(DemoJa, r.SourceId));
        Assert.Contains("% match", vm.Results[0].Detail);
        vm.Selected = vm.Results[0];
        var moved = await vm.SwitchAsync();
        Assert.NotNull(moved);
        var library = await core.GetLibraryAsync(null);
        var entry = Assert.Single(library);
        Assert.Equal(DemoJa, entry.SourceId);

        // Back to the first source by name: "ja …" has no clear match there, so it stays.
        var move = new MoveTitlesViewModel(core, [entry.TitleId]);
        await move.LoadAsync();
        move.Target = move.Sources.Single(s => s.Id == Demo);
        var result = await move.MoveAsync();
        Assert.NotNull(result);
        Assert.Equal(0u, result!.Moved);
        Assert.Single(result.NotFound);
        Assert.Contains("No clear match", MoveTitlesViewModel.Describe(result, "Demo"));
    });

    [Theory]
    [InlineData(0UL, "0 bytes")]
    [InlineData(2048UL, "2 KB")]
    [InlineData(1_524_000_000UL, "1.42 GB")]
    public void Download_sizes_read_like_the_design(ulong bytes, string text) =>
        Assert.Equal(text, DownloadsViewModel.FormatBytes(bytes).Replace(',', '.'));
}

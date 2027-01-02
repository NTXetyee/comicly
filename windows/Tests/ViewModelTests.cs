using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

public sealed class ViewModelTests
{
    [Fact]
    public void Shell_lists_All_then_six_tracker_folders() => UiThread.Run(async _core =>
    {
        var shell = new ShellViewModel(_core);
        await shell.LoadAsync();

        Assert.Equal(7, shell.Folders.Count);
        Assert.True(shell.Folders[0].IsAll);
        Assert.Equal("All", shell.Folders[0].Name);
        Assert.All(shell.Folders.Skip(1), f => Assert.True(f.IsTracker));
        Assert.Equal("Reading", shell.Folders[1].Name);
    });

    [Fact]
    public void Shell_refreshes_on_FoldersChanged() => UiThread.Run(async _core =>
    {
        var shell = new ShellViewModel(_core);
        await shell.LoadAsync();
        var refreshed = new TaskCompletionSource();
        shell.FoldersRefreshed += (_, _) => refreshed.TrySetResult();

        await _core.CreateFolderAsync("Favorites");
        await refreshed.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);

        Assert.Equal("Favorites", shell.Folders[^1].Name);
        Assert.False(shell.Folders[^1].IsTracker);
    });

    [Fact]
    public void Library_is_empty_in_M0_and_shows_empty_state() => UiThread.Run(async _core =>
    {
        var vm = new LibraryViewModel(_core);
        await vm.LoadAsync(null);

        Assert.True(vm.IsEmpty);
        Assert.True(vm.ShowEmptyState);
        Assert.False(vm.ShowGrid);
        Assert.Null(vm.ErrorMessage);
    });

    [Fact]
    public void Library_follows_the_title_setting() => UiThread.Run(async _core =>
    {
        var vm = new LibraryViewModel(_core);
        await vm.LoadAsync(null);
        Assert.True(vm.TitleOnCover);

        var changed = new TaskCompletionSource();
        vm.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(vm.CoverTitle)) changed.TrySetResult(); };
        await _core.SetSettingsAsync((await _core.GetSettingsAsync()) with { CoverTitle = CoverTitle.Below });
        await changed.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);

        Assert.True(vm.TitleBelowCover);
    });

    [Fact]
    public void Library_shows_folder_name_for_a_folder() => UiThread.Run(async _core =>
    {
        var shell = new ShellViewModel(_core);
        await shell.LoadAsync();
        var reading = shell.Folders[1];
        var vm = new LibraryViewModel(_core);

        await vm.LoadAsync(reading.Id);

        Assert.Equal("Reading", vm.FolderName);
        Assert.Equal("Reading", vm.Subtitle);
    });

    [Fact]
    public void Appearance_reads_defaults_and_writes_changes() => UiThread.Run(async _core =>
    {
        var vm = new AppearanceViewModel(_core);
        await vm.LoadAsync();
        Assert.Equal(0, vm.ThemeIndex);
        Assert.False(vm.TrueBlack);
        Assert.Equal(0, vm.CoverTitleIndex);

        vm.ThemeIndex = 2;
        vm.TrueBlack = true;
        vm.CoverTitleIndex = 1;
        await vm.PendingSave;

        var s = await _core.GetSettingsAsync();
        Assert.Equal(Theme.Dark, s.Theme);
        Assert.True(s.TrueBlack);
        Assert.Equal(CoverTitle.Below, s.CoverTitle);
    });

    [Theory]
    [InlineData(100, 2)]   // never one huge cover
    [InlineData(496, 3)]
    [InlineData(1000, 5)]
    [InlineData(2168, 11)] // maximized on a 2560-wide screen
    public void Covers_per_row_follow_the_width(double width, int columns)
    {
        Assert.Equal(columns, CoverGrid.Columns(width));
        Assert.True(CoverGrid.CellWidth(width) * columns <= Math.Max(width, 160));
    }

    [Fact]
    public void True_black_shows_only_for_dark() => UiThread.Run(async _core =>
    {
        var vm = new AppearanceViewModel(_core) { SystemIsDark = false };
        await vm.LoadAsync();
        Assert.False(vm.ShowTrueBlack); // System + light Windows
        vm.SystemIsDark = true;
        Assert.True(vm.ShowTrueBlack);  // System + dark Windows
        vm.ThemeIndex = 1;
        Assert.False(vm.ShowTrueBlack); // Light
        vm.ThemeIndex = 2;
        Assert.True(vm.ShowTrueBlack);  // Dark
        await vm.PendingSave;
    });

    [Fact]
    public void Upscale_settings_save_and_clamp() => UiThread.Run(async core =>
    {
        var vm = new UpscaleSettingsViewModel(core);
        await vm.LoadAsync();
        Assert.False(vm.WhileReading);
        Assert.Equal((0, 3.0, 1, 1), (vm.ScaleIndex, vm.PagesAhead, vm.SkipIndex, vm.CacheIndex));
        Assert.Equal("Empty", vm.CacheUsedText);

        await vm.SetWhileReadingAsync(true);
        await vm.SetScaleIndexAsync(1);
        await vm.SetPagesAheadAsync(42);
        await vm.SetSkipIndexAsync(3);
        await vm.SetCacheIndexAsync(2);

        var s = await core.GetUpscaleSettingsAsync();
        Assert.Equal((true, 3u, 10u, 0u, 1000u), (s.WhileReading, s.Scale, s.PagesAhead, s.SkipTallerThan, s.CacheLimitMb));
        Assert.True(s.ShowOriginalWhileHeld);

        // Download upscaled: WebP by default, pause in energy saver on.
        Assert.Equal((0, false, true), (vm.FormatIndex, vm.OnlyWhileCharging, vm.PauseInBatterySaver));
        await vm.SetFormatIndexAsync(1);
        await vm.SetOnlyWhileChargingAsync(true);
        await vm.SetPauseInBatterySaverAsync(false);
        s = await core.GetUpscaleSettingsAsync();
        Assert.Equal((BakeFormat.Png, true, false), (s.BakeFormat, s.OnlyWhileCharging, s.PauseInBatterySaver));
        Assert.Equal(3u, s.Scale);

        // Model: animevideov3 by default, Anime4K kept.
        Assert.Equal(0, vm.ModelIndex);
        await vm.SetModelIndexAsync(1);
        s = await core.GetUpscaleSettingsAsync();
        Assert.Equal((UpscaleModel.Anime4K, 1, BakeFormat.Png), (s.Model, vm.ModelIndex, s.BakeFormat));
    });

    [Fact]
    public void Appearance_keeps_fields_it_does_not_edit() => UiThread.Run(async _core =>
    {
        var start = await _core.GetSettingsAsync();
        await _core.SetSettingsAsync(start with { Incognito = true, BadgeUpscaled = true, ResumeButton = false });
        var vm = new AppearanceViewModel(_core);
        await vm.LoadAsync();

        vm.ThemeIndex = 1;
        await vm.PendingSave;

        var s = await _core.GetSettingsAsync();
        Assert.Equal(Theme.Light, s.Theme);
        Assert.True(s.Incognito);
        Assert.True(s.BadgeUpscaled);
        Assert.False(s.ResumeButton);
    });

    [Fact]
    public void Appearance_picks_up_changes_made_elsewhere() => UiThread.Run(async _core =>
    {
        var vm = new AppearanceViewModel(_core);
        await vm.LoadAsync();
        var changed = new TaskCompletionSource();
        vm.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(vm.ThemeIndex)) changed.TrySetResult(); };

        await _core.SetSettingsAsync((await _core.GetSettingsAsync()) with { Theme = Theme.Light });
        await changed.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);

        Assert.Equal(1, vm.ThemeIndex);
    });

    [Fact]
    public void Shell_tracks_settings_for_theming() => UiThread.Run(async _core =>
    {
        var shell = new ShellViewModel(_core);
        await shell.LoadAsync();
        var changed = new TaskCompletionSource();
        shell.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(shell.Settings)) changed.TrySetResult(); };

        await _core.SetSettingsAsync(shell.Settings with { Theme = Theme.Dark, TrueBlack = true });
        await changed.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);

        Assert.Equal(Theme.Dark, shell.Settings.Theme);
        Assert.True(shell.Settings.TrueBlack);
    });

    [Fact]
    public void Shell_hides_All_when_turned_off() => UiThread.Run(async _core =>
    {
        var vm = new LibrarySettingsViewModel(_core);
        await vm.LoadAsync();
        vm.ShowAllFolder = false;
        await vm.PendingSave;

        var shell = new ShellViewModel(_core);
        await shell.LoadAsync();
        Assert.Equal(6, shell.Folders.Count);
        Assert.DoesNotContain(shell.Folders, f => f.IsAll);
    });

    [Fact]
    public void LibrarySettings_writes_options_to_the_core() => UiThread.Run(async _core =>
    {
        var vm = new LibrarySettingsViewModel(_core);
        await vm.LoadAsync();
        Assert.Null(await vm.CreateFolderAsync("Favorites"));
        await vm.LoadFoldersAsync();
        Assert.Equal(LibrarySettingsViewModel.AskEveryTime, vm.DefaultFolderOptions[0].Name);
        var fav = vm.DefaultFolderOptions.ToList().FindIndex(o => o.Name == "Favorites");

        vm.DefaultFolderIndex = fav;
        vm.BadgeUpscaled = true;
        vm.TapOnCoverIndex = 1;
        vm.RefreshWifiOnly = true;
        vm.RefreshOnAppOpen = true;
        vm.RefreshSkipUnstarted = true;
        vm.NotifyNewChapters = false;
        await vm.PendingSave;

        var s = await _core.GetSettingsAsync();
        Assert.Equal(vm.DefaultFolderOptions[fav].Id, s.DefaultFolderId);
        Assert.True(s.BadgeUpscaled);
        Assert.Equal(CoverTapAction.ResumeReading, s.TapOnCover);
        Assert.True(s.RefreshWifiOnly);
        Assert.True(s.RefreshOnAppOpen);
        Assert.True(s.RefreshSkipUnstarted);
        Assert.False(s.NotifyNewChapters);
    });

    [Fact]
    public void ReaderSettings_writes_defaults_to_the_core() => UiThread.Run(async _core =>
    {
        var vm = new ReaderSettingsViewModel(_core);
        await vm.LoadAsync();
        Assert.Equal(0, vm.ModeIndex);

        vm.ModeIndex = 4;
        vm.LayoutIndex = 1;
        vm.BackgroundIndex = 2;
        vm.ScalingIndex = 1;
        vm.ZonesIndex = 1;
        vm.InvertZones = true;
        vm.HideBars = false;
        vm.PreloadPages = 25;
        vm.StripGaps = true;
        vm.CropBorders = false;
        vm.KeepScreenOn = false;
        await vm.PendingSave;

        var s = await _core.GetSettingsAsync();
        Assert.Equal(ReadingMode.Webtoon, s.ReaderDefaultMode);
        Assert.Equal(PageLayout.Single, s.ReaderPageLayout);
        Assert.Equal(ReaderBackground.White, s.ReaderBackground);
        Assert.Equal(PageScaling.FitWidth, s.ReaderScaling);
        Assert.Equal(TapZones.Edges, s.ReaderTapZones);
        Assert.True(s.ReaderInvertTapZones);
        Assert.False(s.ReaderHideBars);
        Assert.Equal(10, s.ReaderPreloadPages);
        Assert.True(s.ReaderStripGaps);
        Assert.False(s.ReaderCropBorders);
        Assert.False(s.ReaderKeepScreenOn);

        vm.ModeIndex = 0;
        await vm.PendingSave;
        Assert.Null((await _core.GetSettingsAsync()).ReaderDefaultMode);
    });

    [Fact]
    public void LibrarySettings_reorders_custom_folders() => UiThread.Run(async _core =>
    {
        var vm = new LibrarySettingsViewModel(_core);
        await vm.LoadAsync();
        await vm.CreateFolderAsync("A");
        await vm.CreateFolderAsync("B");
        await vm.LoadFoldersAsync();
        var b = vm.Folders.Single(f => f.Name == "B");
        Assert.True(b.CanMoveUp);
        Assert.False(b.CanMoveDown);

        Assert.Null(await vm.MoveFolderAsync(b.Id, -1));
        await vm.LoadFoldersAsync();

        Assert.Equal(["B", "A"], vm.Folders.Where(f => f.IsCustom).Select(f => f.Name));
    });

    [Fact]
    public void Incognito_switch_writes_to_the_core() => UiThread.Run(async _core =>
    {
        var vm = new IncognitoViewModel(_core);
        await vm.LoadAsync();
        Assert.False(vm.Incognito);
        vm.Incognito = true;
        await vm.PendingSave;
        Assert.True((await _core.GetSettingsAsync()).Incognito);
    });

    [Fact]
    public void LibrarySettings_creates_renames_and_deletes_custom_folders() => UiThread.Run(async _core =>
    {
        var vm = new LibrarySettingsViewModel(_core);
        await vm.LoadAsync();
        Assert.Equal("6 tracker folders · 0 custom", vm.Summary);

        Assert.Null(await vm.CreateFolderAsync("Weekend binge"));
        await vm.LoadAsync();
        var folder = Assert.Single(vm.Folders, f => f.IsCustom);
        Assert.Equal("6 tracker folders · 1 custom", vm.Summary);

        Assert.Null(await vm.RenameFolderAsync(folder.Id, "Weekend"));
        await vm.LoadAsync();
        Assert.Equal("Weekend", Assert.Single(vm.Folders, f => f.IsCustom).Name);

        Assert.Null(await vm.DeleteFolderAsync(folder.Id));
        await vm.LoadAsync();
        Assert.DoesNotContain(vm.Folders, f => f.IsCustom);
    });

    [Fact]
    public void LibrarySettings_shows_core_errors() => UiThread.Run(async _core =>
    {
        var vm = new LibrarySettingsViewModel(_core);
        await vm.LoadAsync();

        Assert.Equal("Folder names can't be empty.", await vm.CreateFolderAsync("   "));
        Assert.True(vm.HasError);

        Assert.Null(await vm.CreateFolderAsync("Favorites"));
        Assert.False(vm.HasError);
        Assert.Equal("A folder with this name already exists.", await vm.CreateFolderAsync("favorites"));

        var reading = vm.Folders.First(f => f.IsTracker);
        var locked = await vm.DeleteFolderAsync(reading.Id);
        Assert.NotNull(locked);
        Assert.Contains("can't be renamed or deleted", locked);
    });

    [Fact]
    public void Settings_root_has_every_row_from_the_design()
    {
        var titles = SettingsCatalog.AllRows.Select(r => r.Title).ToArray();
        Assert.Equal(
            ["Preferred tracker", "Appearance", "Library", "Reader", "Upscaling", "Downloads",
             "Tracking", "Source Lists", "Sync between devices", "Backups & import", "Advanced", "About"],
            titles);
        Assert.Equal(["General", "Sync & data", "Other"], SettingsCatalog.Groups.Select(g => g.Header).OfType<string>());
        Assert.All(SettingsCatalog.AllRows.Where(r => r.Target == SettingsTarget.ComingSoon), r => Assert.StartsWith("M", r.Milestone));
    }

    [Fact]
    public void Day_headings_follow_the_windows_language()
    {
        var before = System.Globalization.CultureInfo.CurrentCulture;
        try
        {
            var today = new DateTime(2026, 12, 29);
            System.Globalization.CultureInfo.CurrentCulture = new("en-US");
            Assert.Equal("Saturday, December 26", Comicly.ViewModels.Models.Days.Heading(new(2026, 12, 26), today));
            Assert.Contains("2024", Comicly.ViewModels.Models.Days.Heading(new(2024, 3, 9), today));
            System.Globalization.CultureInfo.CurrentCulture = new("tr-TR");
            Assert.Equal("Cumartesi, 26 Aralık", Comicly.ViewModels.Models.Days.Heading(new(2026, 12, 26), today));
        }
        finally
        {
            System.Globalization.CultureInfo.CurrentCulture = before;
        }
    }

    [Fact]
    public void Library_sorts_and_filters()
    {
        LibraryEntry E(long id, string name, uint unread, uint downloaded) => new(id, name, null, "s", "k" + id, unread, downloaded);
        var items = new[] { E(1, "beta", 0, 2), E(2, "Alpha", 5, 0), E(3, "gamma", 2, 1) };
        var rank = new Dictionary<long, int> { [3] = 0, [1] = 1 };
        static string[] Names(IEnumerable<LibraryEntry> e) => e.Select(i => i.Name).ToArray();

        Assert.Equal(["gamma", "beta", "Alpha"], Names(new LibraryViewOptions().Apply(items, rank)));
        Assert.Equal(["Alpha", "beta", "gamma"], Names(new LibraryViewOptions(LibrarySort.Title).Apply(items, rank)));
        Assert.Equal(["gamma", "beta", "Alpha"], Names(new LibraryViewOptions(LibrarySort.Title, Reversed: true).Apply(items, rank)));
        Assert.Equal(["Alpha", "gamma", "beta"], Names(new LibraryViewOptions(LibrarySort.UnreadCount).Apply(items, rank)));
        Assert.Equal(["gamma", "Alpha"], Names(new LibraryViewOptions(OnlyUnread: true).Apply(items, rank)));
        Assert.Equal(["gamma"], Names(new LibraryViewOptions(OnlyUnread: true, OnlyDownloaded: true).Apply(items, rank)));
    }

    [Fact]
    public void ComingSoon_names_the_milestone()
    {
        // No row is unbuilt now (no placeholder UI); the page stays for rows that will be.
        var info = new ComingSoonInfo("Upscaling", "M4");
        Assert.Equal("Coming in M4", info.Heading);
        Assert.Equal("Upscaling", info.Title);
    }

    [Fact]
    public void About_shows_app_and_core_versions()
    {
        var vm = new AboutViewModel(typeof(ShellViewModel).Assembly);
        Assert.Equal("2.1.0", vm.AppVersion);
        Assert.Equal("Version 2.1.0 (15)", vm.VersionLine);
        Assert.Equal("Core " + CoreHost.CoreVersion, vm.CoreLine);
        Assert.Matches(@"^\d+\.\d+\.\d+$", vm.CoreVersion);
        Assert.Contains("GPL-3.0", vm.License);
    }

    [Fact]
    public void Open_falls_back_to_memory_when_the_data_dir_is_unusable()
    {
        // A file where the data directory should be.
        var file = Path.GetTempFileName();
        using var host = CoreHost.Open(file, InlineDispatcher.Instance);
        Assert.NotNull(host.OpenError);
        File.Delete(file);
    }

    [Fact]
    public async Task Open_persists_to_disk()
    {
        var dir = Path.Combine(Path.GetTempPath(), "comicly-test-" + Guid.NewGuid().ToString("N"));
        try
        {
            using (var host = CoreHost.Open(dir, InlineDispatcher.Instance))
            {
                Assert.Null(host.OpenError);
                await host.CreateFolderAsync("Kept");
            }
            using var again = CoreHost.Open(dir, InlineDispatcher.Instance);
            Assert.Contains(await again.GetFoldersAsync(), f => f.Name == "Kept");
        }
        finally
        {
            try { Directory.Delete(dir, true); } catch (IOException) { } catch (UnauthorizedAccessException) { }
        }
    }
}

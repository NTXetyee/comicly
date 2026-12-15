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
        Assert.Equal(3, vm.GridColumnsPortrait);

        vm.ThemeIndex = 2;
        await vm.PendingSave;
        vm.TrueBlack = true;
        await vm.PendingSave;
        vm.GridColumnsPortrait = 4;
        await vm.PendingSave;

        var s = await _core.GetSettingsAsync();
        Assert.Equal(new SettingsSnapshot(AppTheme.Dark, true, 4), s);
    });

    [Fact]
    public void Appearance_picks_up_changes_made_elsewhere() => UiThread.Run(async _core =>
    {
        var vm = new AppearanceViewModel(_core);
        await vm.LoadAsync();
        var changed = new TaskCompletionSource();
        vm.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(vm.ThemeIndex)) changed.TrySetResult(); };

        await _core.SetSettingsAsync(new SettingsSnapshot(AppTheme.Light, false, 3));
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

        await _core.SetSettingsAsync(new SettingsSnapshot(AppTheme.Dark, true, 3));
        await changed.Task.WaitAsync(TimeSpan.FromSeconds(5), TestContext.Current.CancellationToken);

        Assert.Equal(AppTheme.Dark, shell.Settings.Theme);
        Assert.True(shell.Settings.TrueBlack);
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
            ["Preferred tracker", "Incognito mode", "Appearance", "Library", "Reader", "Upscaling", "Downloads",
             "Tracking", "Source Lists", "Backups & Import", "Advanced", "About", "Donate"],
            titles);
        Assert.Equal(["General", "Sync & data", "Other"], SettingsCatalog.Groups.Select(g => g.Header).OfType<string>());
        Assert.All(SettingsCatalog.AllRows.Where(r => r.Target == SettingsTarget.ComingSoon), r => Assert.StartsWith("M", r.Milestone));
    }

    [Fact]
    public void ComingSoon_names_the_milestone()
    {
        var info = ComingSoonInfo.From(SettingsCatalog.Find("reader")!);
        Assert.Equal("Coming in M2", info.Heading);
        Assert.Equal("Reader", info.Title);
    }

    [Fact]
    public void About_shows_app_and_core_versions()
    {
        var vm = new AboutViewModel(typeof(ShellViewModel).Assembly);
        Assert.Equal("0.1.0", vm.AppVersion);
        Assert.Equal("Version 0.1.0 (1) · sideloaded", vm.VersionLine);
        Assert.Equal("Core 0.1.0", vm.CoreLine);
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

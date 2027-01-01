using Xunit;
using Comicly.Core;
using Comicly.ViewModels;

namespace Comicly.Tests;

/// <summary>Settings › Backups &amp; import (T10) over a real in-memory core.</summary>
public sealed class BackupTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("comicly-backup-test").FullName;

    public void Dispose() => Directory.Delete(_dir, true);

    [Fact]
    public void A_backup_opens_previews_and_imports() => UiThread.Run(async core =>
    {
        var file = Path.Combine(_dir, "a.comicly");
        var item = (await core.BrowseAsync("comicly.demo", null, "crimson", [], 1)).Items[0];
        await core.AddToLibraryAsync("comicly.demo", item.Key, []);
        await core.SetSettingsAsync((await core.GetSettingsAsync()) with { TrueBlack = true });
        var page = new BackupsViewModel(core, Path.Combine(_dir, "auto"));
        await page.CreateAsync(file);
        Assert.Equal($"Saved to {file}", page.CreateText);

        // The library isn't empty: its settings stay unless asked.
        await page.Import.OpenAsync(file);
        Assert.True(page.Import.IsPreview);
        Assert.True(page.Import.OffersSettings);
        Assert.False(page.Import.UseSettings);
        Assert.Contains("in your library already", page.Import.Lines[0]);
        page.Import.Clear();
        Assert.Equal(ImportStage.None, page.Import.Stage);
        Assert.Empty(page.Import.Lines);

        await page.Import.OpenAsync(file);
        await page.Import.ImportAsync();
        Assert.True(page.Import.IsDone);
        Assert.StartsWith("No new titles", page.Import.Lines[0]);
        Assert.False(page.HasUnsourced);

        await page.LoadAsync();
        Assert.True(page.Automatic);
        await page.SetFolderAsync(Path.Combine(_dir, "mine"));
        Assert.Contains("today", page.AutomaticText);
        Assert.Single(Directory.GetFiles(page.Folder));
        page.Dispose();
    });

    [Fact]
    public void A_file_that_is_no_backup_says_so() => UiThread.Run(async core =>
    {
        var file = Path.Combine(_dir, "photo.jpg");
        await File.WriteAllTextAsync(file, "no");
        var vm = new ImportViewModel(core);
        await vm.OpenAsync(file);
        Assert.Equal(ImportStage.None, vm.Stage);
        Assert.Contains("isn't a backup Comicly can read", vm.ErrorMessage);
        vm.Clear();
        Assert.False(vm.HasError);
    });

    [Fact]
    public void Previews_and_results_read_well()
    {
        var s = new BackupSummary(BackupApp.Mihon, null, 214, 200, 9, 3120, [], [], ["MangaSite", "Other"], 214, false);
        Assert.Equal("Mihon or Tachiyomi backup", ImportViewModel.TitleOf(s));
        var lines = ImportViewModel.Describe(s, 3).ToArray();
        Assert.StartsWith("214 titles, 9 folders, ", lines[0]);
        Assert.EndsWith(" 14 of them are in your library already.", lines[0]);
        Assert.StartsWith("214 titles are from sources you don't have here: MangaSite, Other. Comicly looks", lines[1]);
        Assert.Contains("You have no sources yet", ImportViewModel.Describe(s, 0).Last());

        var r = new ImportResult(1, 2, 0, 5, [], 1, [new UnsourcedTitle(1, "A", "mihon:1", "k", "MangaSite")], [], false);
        Assert.Equal(
            ["1 new title in your library, 2 were there already.", "Added 5 read chapters.", "1 title found in your sources.", "1 title still needs a source."],
            ImportViewModel.Describe(r));
        Assert.StartsWith("3 titles sent. Comicly isn't sure which title on AniList this one is", BackupsViewModel.SentText(3, 1, "AniList"));
        Assert.StartsWith("Comicly isn't sure which titles", BackupsViewModel.SentText(0, 2, "AniList"));
        Assert.Equal("a, b, c, d, e, f, g, h and 2 more", ImportViewModel.Names("abcdefghij".Select(c => c.ToString()).ToList()));
    }
}

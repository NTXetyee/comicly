using System.Security.Cryptography;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>What Windows does with an update. Finding and checking it is the core's (app_update.rs, with its own tests).</summary>
public sealed class AppUpdaterTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("comicly-update").FullName;
    private static readonly byte[] Setup = [.. Enumerable.Range(0, 3000).Select(i => (byte)(i * 7))];

    public void Dispose() => Directory.Delete(_dir, recursive: true);

    private static AppUpdate Version(string v) => new(v, $"https://github.com/NTXetyee/comicly/releases/tag/windows-v{v}",
        $"Comicly-Setup-v{v}-x64.exe", "https://x", (ulong)Setup.Length, Convert.ToHexStringLower(SHA256.HashData(Setup)));

    private sealed class Source(AppUpdate? update) : IUpdateSource
    {
        public AppUpdate? Newer { get; set; } = update;
        public bool Offline { get; set; }
        public byte[] Content { get; set; } = Setup;
        public long? CheckedAt { get; set; }
        public List<string> Asked { get; } = [];

        public Task<AppUpdate?> FindAsync(bool now)
        {
            Asked.Add(now ? "now" : "find");
            return Offline ? throw new CoreFailure(CoreFailureKind.Network, "network error: offline") : Task.FromResult(Newer);
        }

        public Task<string> DownloadAsync(AppUpdate update, string folder)
        {
            Asked.Add("download");
            if (Offline)
            {
                throw new CoreFailure(CoreFailureKind.Network, "network error: the download stopped");
            }
            var path = Path.Combine(folder, update.FileName);
            if (!File.Exists(path))
            {
                File.WriteAllBytes(path, Content);
            }
            return Task.FromResult(path);
        }

        public Task<long?> CheckedAtAsync() => Task.FromResult(CheckedAt);
    }

    private AppUpdater Updater(Source s, bool installed = true, bool unmetered = true, string version = "2.1.0") =>
        new(new UpdaterOptions(version, _dir) { Installed = installed, Unmetered = () => unmetered }, s);

    [Fact]
    public async Task It_is_fetched_first_then_offered_and_held_until_it_runs()
    {
        var s = new Source(Version("2.2"));
        var u = Updater(s);
        Assert.Equal((false, "Not checked yet"), (u.HasUpdate, u.AboutText));
        await u.CheckAsync();
        Assert.Equal((UpdateState.Ready, "Update to v2.2", "Version 2.2 is out"), (u.State, u.Label, u.AboutTitle));
        await using (var file = await u.TakeAsync())
        {
            Assert.NotNull(file);
            Assert.Equal(UpdateState.Installing, u.State);
            Assert.ThrowsAny<IOException>(() => File.WriteAllBytes(file.Name, [1]));
            Assert.ThrowsAny<IOException>(() => File.Delete(file.Name));
            await u.CheckAsync(); // The hourly look changes nothing under it.
            Assert.Equal(UpdateState.Installing, u.State);
        }
        u.PutBack();
        Assert.True(u.CanStart);

        // The new version clears away what brought it.
        s.Newer = null;
        var updated = Updater(s, version: "2.2.0");
        await updated.CheckAsync();
        Assert.False(updated.HasUpdate);
        Assert.Empty(Directory.GetFiles(_dir));
        Assert.EndsWith("windows-v2.2", updated.Page);
    }

    [Fact]
    public async Task A_file_that_isnt_the_released_one_is_never_handed_out()
    {
        var u = Updater(new Source(Version("2.2")) { Content = [1, 2, 3] });
        await u.CheckAsync();
        Assert.Null(await u.TakeAsync());
        Assert.Equal((UpdateState.Failed, "The download was damaged."), (u.State, u.Hint));
        Assert.True(u.CanStart);
    }

    [Fact]
    public async Task Offline_metered_and_the_zip_copy()
    {
        var s = new Source(Version("2.2")) { Offline = true };
        var offline = Updater(s);
        await offline.CheckAsync();
        Assert.False(offline.HasUpdate);
        Assert.StartsWith("GitHub couldn't be reached", offline.AboutText);

        s.Offline = false;
        var zip = Updater(s, installed: false);
        s.Asked.Clear();
        await zip.CheckAsync();
        Assert.Equal((UpdateState.Available, "Opens the download page"), (zip.State, zip.Hint));
        Assert.Null(await zip.TakeAsync());
        Assert.Equal(["find"], s.Asked);

        // A connection that costs money: said, but fetched only with the click. Losing it then is said too.
        var metered = Updater(s, unmetered: false);
        await metered.CheckAsync();
        Assert.Equal(UpdateState.Available, metered.State);
        s.Offline = true;
        Assert.Null(await metered.TakeAsync());
        Assert.Equal(UpdateState.Failed, metered.State);
        Assert.Contains("stopped", metered.Hint);
        s.Offline = false;
        await using var file = await metered.TakeAsync();
        Assert.NotNull(file);
    }

    [Fact]
    public async Task Opening_About_again_right_away_doesnt_ask_again()
    {
        var s = new Source(null) { CheckedAt = DateTimeOffset.UtcNow.ToUnixTimeSeconds() - 5 };
        var u = Updater(s);
        await u.CheckAsync(now: true);
        s.CheckedAt -= 3600;
        await u.CheckAsync(now: true);
        Assert.Equal(["find", "now"], s.Asked);
        Assert.StartsWith("Checked ", u.AboutText); // Today, or yesterday just after midnight.
    }
}

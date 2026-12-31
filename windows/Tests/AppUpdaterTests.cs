using System.Net;
using System.Security.Cryptography;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>Finding, fetching and checking a newer Comicly, against made-up answers of GitHub.</summary>
public sealed class AppUpdaterTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("comicly-update").FullName;
    private static readonly byte[] Setup = [.. Enumerable.Range(0, 300_000).Select(i => (byte)(i * 7))];
    private static CancellationToken Cancel => TestContext.Current.CancellationToken;

    public void Dispose() => Directory.Delete(_dir, recursive: true);

    private static string Hash(byte[] b) => Convert.ToHexStringLower(SHA256.HashData(b));

    private static string Release(string tag, string? asset = null, bool draft = false, bool pre = false, string? sha = null, string? url = null, long? size = null)
    {
        var assets = asset is null ? "" : $$"""
            {"name":"{{asset}}","size":{{size ?? Setup.Length}},"digest":"sha256:{{sha ?? Hash(Setup)}}","browser_download_url":"{{url ?? $"https://github.com/NTXetyee/comicly/releases/download/{tag}/{asset}"}}"}
            """;
        return $$"""{"tag_name":"{{tag}}","draft":{{(draft ? "true" : "false")}},"prerelease":{{(pre ? "true" : "false")}},"assets":[{{assets}}]}""";
    }

    private sealed class GitHub(string feed, byte[]? file = null) : HttpMessageHandler
    {
        public List<string> Asked { get; } = [];
        public string? Feed { get; set; } = feed;

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            var url = request.RequestUri!.ToString();
            Asked.Add(url);
            if (Feed is null)
            {
                throw new HttpRequestException("offline");
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = url.Contains("api.github.com") ? new StringContent(Feed) : new ByteArrayContent(file ?? Setup),
            });
        }
    }

    private UpdaterOptions Options(bool installed = true, bool unmetered = true, DateTimeOffset? now = null, string version = "2.1.0") =>
        new(version, "x64", _dir) { Installed = installed, Unmetered = () => unmetered, Now = () => now ?? DateTimeOffset.UtcNow };

    [Fact]
    public void Only_a_published_Windows_version_counts_and_the_highest_wins()
    {
        var feed = "[" + string.Join(",",
            Release("android-v9.0", "comicly.apk"),
            Release("windows-v9.0", "Comicly-Setup-v9.0-x64.exe", draft: true),
            Release("windows-beta-v8.0", "Comicly-Setup-v8.0-x64.exe", pre: true),
            Release("windows-v7.0", "Comicly-Setup-v7.0-x64.exe", pre: true),
            Release("windows-v2.9", "Comicly-Setup-v2.9-x64.exe"),
            Release("windows-v2.10", "Comicly-Setup-v2.10-x64.exe"),
            Release("windows-v2.0", "Comicly-Setup-v2.0-x64.exe")) + "]";
        var r = AppUpdater.Newest(feed, "x64", new UpdaterOptions("1", "x64", "").Downloads)!;
        Assert.Equal("2.10", r.Version);
        Assert.Equal("https://github.com/NTXetyee/comicly/releases/tag/windows-v2.10", r.Page);
        Assert.NotNull(r.Setup);
        // No setup program for this PC: only the page.
        Assert.Null(AppUpdater.Newest(feed, "arm64", new UpdaterOptions("1", "x64", "").Downloads)!.Setup);
        // From somewhere else, or without a checksum: not to be run.
        foreach (var bad in new[] { Release("windows-v3.0", "Comicly-Setup-v3.0-x64.exe", url: "https://example.com/Comicly-Setup-v3.0-x64.exe"), Release("windows-v3.0", "Comicly-Setup-v3.0-x64.exe", sha: "") })
        {
            Assert.Null(AppUpdater.Newest($"[{bad}]", "x64", new UpdaterOptions("1", "x64", "").Downloads)!.Setup);
        }
        Assert.True(AppUpdater.IsNewer("2.1.1", "2.1") && !AppUpdater.IsNewer("2.1", "2.1.0") && !AppUpdater.IsNewer("2.0", "2.1.0"));
    }

    [Fact]
    public async Task It_is_fetched_in_the_background_and_held_until_it_runs()
    {
        var web = new GitHub($"[{Release("windows-v2.2", "Comicly-Setup-v2.2-x64.exe")}]");
        using var u = new AppUpdater(Options(), web);
        u.Load();
        Assert.False(u.HasUpdate);
        await u.CheckAsync(cancel: Cancel);
        Assert.Equal((UpdateState.Ready, "Update to v2.2"), (u.State, u.Label));
        Assert.Equal(2, web.Asked.Count);

        // The same day, and after a restart: nothing is asked or fetched again.
        await u.CheckAsync(cancel: Cancel);
        using var again = new AppUpdater(Options(), web);
        again.Load();
        Assert.Equal(UpdateState.Ready, again.State);
        await again.CheckAsync(cancel: Cancel);
        Assert.Equal(2, web.Asked.Count);

        await using (var file = await again.TakeAsync(Cancel))
        {
            Assert.NotNull(file);
            Assert.Equal(UpdateState.Installing, again.State);
            Assert.ThrowsAny<IOException>(() => File.WriteAllBytes(file.Name, [1]));
            Assert.ThrowsAny<IOException>(() => File.Delete(file.Name));
        }
        again.PutBack();
        Assert.Equal(UpdateState.Ready, again.State);

        // The new version clears away what brought it.
        using var updated = new AppUpdater(Options(version: "2.2.0"), web);
        updated.Load();
        Assert.False(updated.HasUpdate);
        Assert.Empty(Directory.GetFiles(_dir, "*.exe"));
        Assert.EndsWith("windows-v2.2", updated.Page);
    }

    [Fact]
    public async Task A_file_that_was_changed_is_never_handed_out()
    {
        var feed = $"[{Release("windows-v2.2", "Comicly-Setup-v2.2-x64.exe")}]";
        using var u = new AppUpdater(Options(), new GitHub(feed));
        await u.CheckAsync(cancel: Cancel);
        var path = Assert.Single(Directory.GetFiles(_dir, "*.exe"));
        var bytes = (byte[])Setup.Clone();
        bytes[5] ^= 1;
        await File.WriteAllBytesAsync(path, bytes, Cancel);
        await using (var file = await u.TakeAsync(Cancel)) // Fetched once more.
        {
            Assert.NotNull(file);
            Assert.Equal(Hash(Setup), Convert.ToHexStringLower(await SHA256.HashDataAsync(Rewound(file), Cancel)));
        }

        using var bad = new AppUpdater(Options(), new GitHub(feed, bytes));
        File.Delete(path);
        bad.Load();
        Assert.Null(await bad.TakeAsync(Cancel));
        Assert.Equal((UpdateState.Failed, "The download was damaged."), (bad.State, bad.Hint));
        Assert.True(bad.CanStart);
        Assert.Empty(Directory.GetFiles(_dir, "*.exe*"));
        static FileStream Rewound(FileStream f) { f.Position = 0; return f; }
    }

    [Fact]
    public async Task Offline_metered_switched_off_and_the_zip_copy()
    {
        var feed = $"[{Release("windows-v2.2", "Comicly-Setup-v2.2-x64.exe")}]";
        var web = new GitHub(feed) { Feed = null };
        using (var offline = new AppUpdater(Options(), web))
        {
            await offline.CheckAsync(cancel: Cancel);
            Assert.False(offline.HasUpdate);
            Assert.StartsWith("GitHub couldn't be reached", offline.AboutText);
        }
        using (var off = new AppUpdater(Options() with { Enabled = () => false }, web))
        {
            web.Asked.Clear();
            await off.CheckAsync(now: true, cancel: Cancel);
            Assert.Empty(web.Asked);
        }
        web.Feed = feed;
        using (var zip = new AppUpdater(Options(installed: false), web))
        {
            await zip.CheckAsync(cancel: Cancel);
            Assert.Equal((UpdateState.Available, "Opens the download page"), (zip.State, zip.Hint));
            Assert.Null(await zip.TakeAsync(Cancel));
            Assert.Single(web.Asked);
        }
        // A connection that costs money: said, but fetched only with the click.
        using var metered = new AppUpdater(Options(unmetered: false), web);
        metered.Load();
        Assert.Equal(UpdateState.Available, metered.State);
        await using var file = await metered.TakeAsync(Cancel);
        Assert.NotNull(file);
    }

    [Fact]
    public async Task It_looks_once_a_day()
    {
        var web = new GitHub("[]");
        var start = DateTimeOffset.UtcNow;
        foreach (var (hours, asked) in new[] { (0, 1), (23, 1), (25, 2), (-100, 3) })
        {
            using var u = new AppUpdater(Options(now: start.AddHours(hours)), web);
            u.Load();
            await u.CheckAsync(cancel: Cancel);
            Assert.Equal(asked, web.Asked.Count);
        }
    }
}

using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>Settings › Sync between devices over two real cores and one folder.</summary>
public sealed class DeviceSyncTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("comicly-sync").FullName;

    public void Dispose() => Directory.Delete(_dir, recursive: true);

    [Fact]
    public void The_page_turns_syncing_on_names_the_others_and_turns_it_off() => UiThread.Run(async a =>
    {
        var b = CoreHost.OpenInMemory(new AtOnce());
        await a.GetMangaWithChaptersAsync("comicly.demo", "demo-1");
        await a.AddToLibraryAsync("comicly.demo", "demo-1", []);
        var desk = new DeviceSyncViewModel(a, "DESK");
        await desk.LoadAsync();
        Assert.False(desk.IsOn || desk.CanSync);
        Assert.Equal("DESK", desk.DeviceName);
        Assert.True(await desk.TurnOnAsync(_dir));
        await a.SyncDevicesAsync();

        var laptop = new DeviceSyncViewModel(b, "LAPTOP");
        Assert.True(await laptop.TurnOnAsync(_dir));
        var result = await b.SyncDevicesAsync();
        await laptop.LoadAsync(result);
        Assert.StartsWith("Last synced today", laptop.StatusText);
        Assert.EndsWith("1 title came in", laptop.StatusText);
        Assert.Equal("DESK", Assert.Single(laptop.Others).Name);
        await laptop.RenameAsync("Couch");
        await b.SyncDevicesAsync();
        await desk.LoadAsync(await a.SyncDevicesAsync());
        Assert.Equal("Couch", Assert.Single(desk.Others).Name);
        Assert.False(desk.HasProblem);
        Assert.Equal(" · 2 titles came in, 1 title changed to the other device's source",
            DeviceSyncViewModel.Brought(new DeviceSyncResult(2, 0, 0, [], [], 1)));

        await laptop.TurnOffAsync();
        Assert.False(laptop.IsOn);
        Assert.Single(await b.GetLibraryAsync(null));
        Assert.False(await laptop.TurnOnAsync(Path.Combine(_dir, "nowhere")));
        Assert.Contains("isn't there any more", laptop.ErrorMessage);
    });

    private sealed class AtOnce : IUiDispatcher
    {
        public void Post(Action action) => action();
    }
}

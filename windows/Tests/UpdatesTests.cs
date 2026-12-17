using Comicly.Core;
using Comicly.ViewModels;
using Xunit;

namespace Comicly.Tests;

public sealed class UpdatesTests
{
    private static LibraryRefreshResult Result(uint checkedTitles, uint failed, uint found, params string[] titles) =>
        new(checkedTitles, 0, failed, found, titles);

    [Fact]
    public void Refresh_status_says_what_was_checked_and_found()
    {
        var at = new DateTime(2026, 12, 18, 4, 20, 0);
        Assert.Contains("Checked 3 titles at", LibraryRefresher.Describe(Result(3, 0, 3, "A"), at));
        Assert.EndsWith(": 3 new chapters.", LibraryRefresher.Describe(Result(3, 0, 3, "A"), at));
        Assert.EndsWith(": no new chapters.", LibraryRefresher.Describe(Result(1, 0, 0), at));
        Assert.EndsWith(": 1 new chapter. 2 titles couldn't be checked.", LibraryRefresher.Describe(Result(5, 2, 1, "A"), at));
    }

    [Fact]
    public void Notification_names_the_titles()
    {
        Assert.Equal("1 new chapter of Ashen Crown.", LibraryRefresher.NotificationText(Result(1, 0, 1, "Ashen Crown")));
        Assert.Equal("5 new chapters of A and B.", LibraryRefresher.NotificationText(Result(2, 0, 5, "A", "B")));
        Assert.Equal("7 new chapters of A and 2 more.", LibraryRefresher.NotificationText(Result(3, 0, 7, "A", "B", "C")));
    }

    [Fact]
    public void Updates_start_empty_and_refresh_without_titles() => UiThread.Run(async core =>
    {
        var refresher = new LibraryRefresher(core, new TrackerSync(core));
        var vm = new UpdatesViewModel(core, refresher);
        await vm.LoadAsync();
        Assert.True(vm.IsEmpty);
        await refresher.RefreshAsync();
        Assert.False(refresher.IsRefreshing);
        Assert.EndsWith(": no new chapters.", refresher.StatusText);
        vm.Dispose();
    });
}

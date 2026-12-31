using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>The browser's answer reaches the Comicly that waits for it.</summary>
public class SignInReplyTests
{
    private static bool IsAniList(string link) => link.StartsWith("comicly://auth/anilist", StringComparison.Ordinal);

    [Fact]
    public async Task The_link_arrives_whole_and_other_links_are_ignored()
    {
        using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(20));
        var pipe = SignInReply.NewPipeName();
        var waiting = SignInReply.WaitAsync(pipe, IsAniList, stop.Token);

        // Another tracker's answer, then the right one with a long token after the '#'.
        Assert.True(await Task.Run(() => SignInReply.Send(pipe, "comicly://auth/mangabaka?code=x"), stop.Token));
        var link = "comicly://auth/anilist#access_token=" + new string('a', 3000) + "&expires_in=1";
        Assert.True(await Task.Run(() => SignInReply.Send(pipe, link), stop.Token));

        Assert.Equal(link, await waiting);
    }

    [Fact]
    public async Task After_a_cancel_nobody_takes_the_link()
    {
        using var stop = new CancellationTokenSource();
        var pipe = SignInReply.NewPipeName();
        var waiting = SignInReply.WaitAsync(pipe, IsAniList, stop.Token);
        await stop.CancelAsync();

        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => waiting);
        Assert.False(await Task.Run(() => SignInReply.Send(pipe, "comicly://auth/anilist#access_token=t"), TestContext.Current.CancellationToken));
    }
}

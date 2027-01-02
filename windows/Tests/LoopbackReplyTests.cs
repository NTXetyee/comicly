using System.Net;
using System.Net.Sockets;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>Google's answer reaches the Comicly that waits on 127.0.0.1.</summary>
public class LoopbackReplyTests
{
    [Fact]
    public async Task The_answer_arrives_whole_past_other_requests_and_silent_connections()
    {
        var cancel = TestContext.Current.CancellationToken;
        using var reply = new LoopbackReply();
        var waiting = reply.WaitAsync("Done <now>", cancel);
        // Stays open and says nothing, as browsers do: the answer doesn't wait for it.
        using var silent = new TcpClient();
        await silent.ConnectAsync(IPAddress.Loopback, new Uri(reply.Address).Port, cancel);
        var asked = System.Diagnostics.Stopwatch.StartNew();
        using var browser = new HttpClient();
        Assert.Equal(HttpStatusCode.NotFound, (await browser.GetAsync(reply.Address + "favicon.ico", cancel)).StatusCode);
        var page = await browser.GetStringAsync(reply.Address + "?state=abc&code=4%2F0A", cancel);
        Assert.Contains("Done &lt;now&gt;", page);
        Assert.Equal(reply.Address + "?state=abc&code=4%2F0A", await waiting);
        Assert.True(asked.Elapsed < TimeSpan.FromSeconds(3), $"took {asked.Elapsed}");
    }

    [Fact]
    public async Task Saying_no_is_an_answer_too_and_cancelling_ends_the_wait()
    {
        using var reply = new LoopbackReply();
        var waiting = reply.WaitAsync("x", TestContext.Current.CancellationToken);
        using var browser = new HttpClient();
        await browser.GetStringAsync(reply.Address + "?error=access_denied&state=a", TestContext.Current.CancellationToken);
        Assert.Contains("access_denied", await waiting);

        using var stop = new CancellationTokenSource();
        var again = reply.WaitAsync("x", stop.Token);
        await stop.CancelAsync();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => again);
    }
}

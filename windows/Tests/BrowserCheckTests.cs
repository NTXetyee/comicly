using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>B6: a source call that meets a browser check opens it once, stores the session and runs again.</summary>
public sealed class BrowserCheckTests
{
    private const string Url = "https://www.example.org/series/1";
    private static readonly WebSessionData Session = new(["cf_clearance=abc; Domain=.example.org; Path=/"], "Mozilla/5.0 Test");

    [Fact]
    public async Task A_passed_check_runs_the_call_again()
    {
        var prompts = 0;
        var stored = new List<string>();
        var gate = new ChallengeGate(_ => { prompts++; return Task.FromResult<WebSessionData?>(Session); }, (u, _) => stored.Add(u));
        var calls = 0;

        var result = await CoreHost.RetryAfterChallenge(() => ++calls == 1 ? throw new CoreException.Challenge(Url) : 42, gate);

        Assert.Equal(42, result);
        Assert.Equal(2, calls);
        Assert.Equal(1, prompts);
        Assert.Equal([Url], stored);
    }

    [Theory]
    [InlineData(200, "Read manga online", false, CheckPage.Passed)]
    [InlineData(200, "Just a moment...", false, CheckPage.Check)]
    [InlineData(403, "Bir dakika lütfen...", true, CheckPage.Check)] // Cloudflare speaks the browser's language
    [InlineData(403, "Bir dakika lütfen...", false, CheckPage.Check)]
    [InlineData(503, "", false, CheckPage.Check)]
    [InlineData(200, "", true, CheckPage.Check)]
    [InlineData(405, "example.org/api/rpc/browse", false, CheckPage.NotAPage)] // a POST opened as a page (28 Dec)
    [InlineData(400, "example.org/wp-admin/admin-ajax.php", false, CheckPage.NotAPage)] // shows only "0"
    public void The_browser_knows_a_check_from_the_site_and_from_a_data_address(int status, string title, bool mitigated, CheckPage page) =>
        Assert.Equal(page, CheckPages.Judge(status, title, mitigated));

    [Fact]
    public void A_data_address_leads_to_the_front_page_once()
    {
        Assert.Equal("https://www.example.org/", CheckPages.FrontPage("https://www.example.org/wp-admin/admin-ajax.php?x=1"));
        Assert.Null(CheckPages.FrontPage("https://www.example.org/"));
        Assert.Null(CheckPages.FrontPage("nonsense"));
    }

    [Fact]
    public async Task Closing_the_browser_fails_the_call_with_the_url()
    {
        var gate = new ChallengeGate(_ => Task.FromResult<WebSessionData?>(null), (_, _) => Assert.Fail("nothing to store"));

        var failure = await Assert.ThrowsAsync<CoreFailure>(() => CoreHost.RetryAfterChallenge<int>(() => throw new CoreException.Challenge(Url), gate));

        Assert.Equal(CoreFailureKind.ChallengeRequired, failure.Kind);
        Assert.Equal(Url, failure.Url);
        Assert.Contains("example.org", failure.Message);
    }

    [Fact]
    public async Task Without_a_browser_the_call_fails_and_a_second_check_is_not_retried()
    {
        var none = await Assert.ThrowsAsync<CoreFailure>(() => CoreHost.RetryAfterChallenge<int>(() => throw new CoreException.Challenge(Url), null));
        Assert.Equal(CoreFailureKind.ChallengeRequired, none.Kind);

        var prompts = 0;
        var gate = new ChallengeGate(_ => { prompts++; return Task.FromResult<WebSessionData?>(Session); }, (_, _) => { });
        var again = await Assert.ThrowsAsync<CoreFailure>(() => CoreHost.RetryAfterChallenge<int>(() => throw new CoreException.Challenge(Url), gate));
        Assert.Equal(CoreFailureKind.ChallengeRequired, again.Kind);
        Assert.Equal(1, prompts);
    }

    [Fact]
    public async Task Calls_challenged_together_share_one_browser_per_host()
    {
        var open = new TaskCompletionSource<WebSessionData?>();
        var prompted = new List<string>();
        var gate = new ChallengeGate(u =>
        {
            prompted.Add(u);
            return u.Contains("example.org") ? open.Task : Task.FromResult<WebSessionData?>(Session);
        }, (_, _) => { });

        var first = gate.PassAsync(Url);
        var second = gate.PassAsync("https://example.org/series/2");
        await Task.Delay(50);
        Assert.Single(prompted);
        open.SetResult(Session);

        Assert.Same(Session, await first);
        Assert.Same(Session, await second);
        Assert.Single(prompted);

        // A later check on the same host opens the browser again; another host has its own.
        await gate.PassAsync(Url);
        await gate.PassAsync("https://other.example.net/");
        Assert.Equal(3, prompted.Count);
    }

    [Fact]
    public async Task A_closed_browser_answers_the_calls_that_waited_for_it()
    {
        var open = new TaskCompletionSource<WebSessionData?>();
        var prompts = 0;
        var gate = new ChallengeGate(_ => { prompts++; return open.Task; }, (_, _) => { });

        var first = gate.PassAsync(Url);
        var second = gate.PassAsync(Url);
        open.SetResult(null);

        Assert.Null(await first);
        Assert.Null(await second);
        Assert.Equal(1, prompts);
    }

    [Fact]
    public void Hosts_drop_www_and_global_search_names_the_check()
    {
        Assert.Equal("example.org", ChallengeGate.HostOf(Url));
        Assert.Equal("cdn.example.org", ChallengeGate.HostOf("https://cdn.example.org/a.jpg"));
        Assert.StartsWith("Asks for a quick browser check", SearchViewModel.FriendlySourceError(Url));
        Assert.Equal("Couldn't reach this source.", SearchViewModel.FriendlySourceError("network error: timed out"));
    }
}

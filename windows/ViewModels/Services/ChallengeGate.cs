namespace Comicly.ViewModels.Services;

/// <summary>What the in-app browser (B6) read after the check: its cookies for the URL and its user agent.</summary>
public sealed record WebSessionData(IReadOnlyList<string> Cookies, string? UserAgent);

/// <summary>Shows the in-app browser at a URL; null when the user closed it.</summary>
public interface IBrowserCheck
{
    Task<WebSessionData?> RunAsync(string url);
}

/// <summary>What the in-app browser has in front of it (B6).</summary>
public enum CheckPage
{
    /// <summary>The check, or a page that turns visitors away: the user's turn.</summary>
    Check,
    /// <summary>The site itself: the check is over.</summary>
    Passed,
    /// <summary>
    /// An address made for the source's own requests, not for people (a POST opened as a page answers "Method not
    /// allowed"). There is nothing to pass here: the site's front page has the check, if there is one.
    /// </summary>
    NotAPage,
}

public static class CheckPages
{
    // Titles of challenge interstitials that come with an ordinary status.
    private static readonly string[] Titles = ["just a moment", "attention required", "checking your browser", "ddos-guard", "please wait"];

    /// <param name="mitigated">Cloudflare's own word for it: the answer had <c>cf-mitigated: challenge</c>.</param>
    public static CheckPage Judge(int status, string title, bool mitigated) =>
        // Checks come with 403, 429 or 503; their titles are in the browser's language.
        mitigated || status is 403 or 429 or 503 || Titles.Any(t => title.Contains(t, StringComparison.OrdinalIgnoreCase)) ? CheckPage.Check
        : status >= 400 ? CheckPage.NotAPage
        : CheckPage.Passed;

    /// <summary>The site's front page; null when <paramref name="url"/> is it already.</summary>
    public static string? FrontPage(string url) =>
        Uri.TryCreate(url, UriKind.Absolute, out var u) && u.PathAndQuery != "/" ? u.GetLeftPart(UriPartial.Authority) + "/" : null;
}

/// <summary>
/// One browser check at a time (B6). Calls that hit a check while another call's check for the same
/// host is open wait for it and reuse its answer, so several challenged calls show the browser once.
/// The core judges whether the session works: the caller retries its call once afterwards.
/// </summary>
public sealed class ChallengeGate(Func<string, Task<WebSessionData?>> prompt, Action<string, WebSessionData> store)
{
    private readonly SemaphoreSlim _one = new(1, 1);
    private readonly Dictionary<string, (long Seq, WebSessionData? Session)> _answers = new(StringComparer.OrdinalIgnoreCase);
    private long _seq;

    /// <summary>The session that passed, or null when the user closed the browser.</summary>
    public async Task<WebSessionData?> PassAsync(string url)
    {
        var host = HostOf(url);
        var asked = Interlocked.Read(ref _seq);
        await _one.WaitAsync().ConfigureAwait(false);
        try
        {
            // Another call's check for this host finished while this one waited: same answer.
            if (_answers.TryGetValue(host, out var a) && a.Seq > asked)
            {
                return a.Session;
            }
            var session = await prompt(url).ConfigureAwait(false);
            if (session is not null)
            {
                store(url, session);
            }
            _answers[host] = (Interlocked.Increment(ref _seq), session);
            return session;
        }
        finally
        {
            _one.Release();
        }
    }

    /// <summary>The host without "www.", as the core keys its sessions.</summary>
    public static string HostOf(string url)
    {
        var host = Uri.TryCreate(url, UriKind.Absolute, out var u) ? u.Host : url;
        return host.StartsWith("www.", StringComparison.OrdinalIgnoreCase) ? host[4..] : host;
    }
}

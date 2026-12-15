namespace Comicly.ViewModels.Services;

/// <summary>What the in-app browser (B6) read after the check: its cookies for the URL and its user agent.</summary>
public sealed record WebSessionData(IReadOnlyList<string> Cookies, string? UserAgent);

/// <summary>Shows the in-app browser at a URL; null when the user closed it.</summary>
public interface IBrowserCheck
{
    Task<WebSessionData?> RunAsync(string url);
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

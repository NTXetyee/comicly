using System.Globalization;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels.Services;

/// <summary>A published version of Comicly for Windows. <see cref="Setup"/> is null when this PC's setup program isn't in it.</summary>
public sealed record AppRelease(string Version, string Page, string? Setup, string? Sha256, long Size);

/// <summary>What the last look at GitHub found; kept so a restart doesn't ask or download again.</summary>
public sealed record UpdateMemory(long CheckedAt, AppRelease? Newest);

[JsonSerializable(typeof(UpdateMemory))]
internal sealed partial class UpdateJson : JsonSerializerContext;

public enum UpdateState
{
    /// <summary>Nothing newer, or not known yet.</summary>
    None,

    /// <summary>There is a newer version that isn't here yet: it's fetched with the click (or its page opens).</summary>
    Available,

    /// <summary>Being fetched because the reader clicked.</summary>
    Downloading,

    /// <summary>The setup program is here and is what GitHub says it is.</summary>
    Ready,

    /// <summary>Making the backup, or waiting for Windows' question.</summary>
    Installing,

    Failed,
}

/// <summary>What a copy of Comicly can do with an update, and where it asks.</summary>
public sealed record UpdaterOptions(string CurrentVersion, string Architecture, string Folder)
{
    public const string GitHub = "https://github.com/NTXetyee/comicly/releases";

    public string Feed { get; init; } = "https://api.github.com/repos/NTXetyee/comicly/releases?per_page=30";

    /// <summary>The only place a setup program may come from.</summary>
    public string Downloads { get; init; } = GitHub + "/download/";

    /// <summary>Installed by the setup program; a copy from the zip can't be updated by it and gets the download page.</summary>
    public bool Installed { get; init; }

    public Func<bool> Enabled { get; init; } = () => true;

    public Func<bool> Unmetered { get; init; } = () => true;

    public Func<DateTimeOffset> Now { get; init; } = () => DateTimeOffset.UtcNow;
}

/// <summary>
/// Looks for a newer Comicly on GitHub, at most once a day, and fetches its setup program in the background. Nothing is
/// installed until the reader clicks. Only a file from Comicly's own releases counts, and only when it has the SHA-256
/// GitHub gives for it. GitHub learns nothing but that some Comicly asked.
/// </summary>
public sealed partial class AppUpdater(UpdaterOptions options, HttpMessageHandler? handler = null) : ObservableObject, IDisposable
{
    private static readonly TimeSpan Often = TimeSpan.FromHours(24);
    private const long MaxSize = 500L * 1024 * 1024;

    private readonly HttpClient _http = new(handler ?? new SocketsHttpHandler()) { Timeout = TimeSpan.FromMinutes(30) };
    private readonly SemaphoreSlim _one = new(1);
    private UpdateMemory _memory = new(0, null);

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasUpdate), nameof(Label), nameof(Hint), nameof(CanStart), nameof(AboutTitle), nameof(AboutText))]
    public partial UpdateState State { get; private set; }

    /// <summary>0–100 while <see cref="UpdateState.Downloading"/>.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Label))]
    public partial int Percent { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(AboutText))]
    public partial bool IsChecking { get; private set; }

    /// <summary>The last look didn't get an answer.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(AboutText))]
    public partial bool Unreachable { get; private set; }

    /// <summary>Why it failed, in the reader's words.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(Hint))]
    public partial string? Problem { get; private set; }

    public bool Installed => options.Installed && Update?.Setup is not null;

    /// <summary>The newer version, or null.</summary>
    public AppRelease? Update => _memory.Newest is { } n && IsNewer(n.Version, options.CurrentVersion) ? n : null;

    public bool HasUpdate => State != UpdateState.None;

    public bool CanStart => State is UpdateState.Available or UpdateState.Ready or UpdateState.Failed;

    /// <summary>The line in the sidebar.</summary>
    public string Label => Update is not { } u ? "" : State switch
    {
        UpdateState.Downloading => L.F($"Downloading v{Short(u.Version)}, {Percent}%"),
        UpdateState.Installing => L.F($"Updating to v{Short(u.Version)}…"),
        UpdateState.Failed => L.T("Update failed. Try again"),
        _ => L.F($"Update to v{Short(u.Version)}"),
    };

    public string Hint => State == UpdateState.Failed && Problem is { } p ? p
        : Installed ? L.T("Comicly backs up your library, closes, updates and opens again")
        : L.T("Opens the download page");

    public string AboutTitle => Update is { } u ? L.F($"Version {Short(u.Version)} is out") : L.T("Comicly is up to date");

    public string AboutText =>
        Update is { } u ? HasUpdate ? L.F($"“Update to v{Short(u.Version)}” in the sidebar gets it.") : L.T("It's being downloaded. The sidebar says when it's ready.")
        : IsChecking ? L.T("Checking…")
        : Unreachable ? L.T("GitHub couldn't be reached. Comicly tries again later.")
        : _memory.CheckedAt == 0 ? L.T("Not checked yet")
        : L.F($"Checked {DeviceSyncViewModel.When(_memory.CheckedAt, options.Now().LocalDateTime)}");

    /// <summary>What's new: the page of the newer version, or of this one.</summary>
    public string Page => _memory.Newest is { } n && !IsNewer(options.CurrentVersion, n.Version) ? n.Page : UpdaterOptions.GitHub;

    private string MemoryPath => Path.Combine(options.Folder, "update.json");

    private string SetupPath(AppRelease r) => Path.Combine(options.Folder, $"Comicly-Setup-v{r.Version}.exe");

    /// <summary>What was known before the restart. After an update it clears away the setup program that did it.</summary>
    public void Load()
    {
        try
        {
            if (File.Exists(MemoryPath) && JsonSerializer.Deserialize(File.ReadAllText(MemoryPath), UpdateJson.Default.UpdateMemory) is { } m)
            {
                _memory = m;
            }
            foreach (var old in Directory.Exists(options.Folder) ? Directory.GetFiles(options.Folder, "Comicly-Setup-*") : [])
            {
                if (Update is not { } u || old != SetupPath(u))
                {
                    File.Delete(old);
                }
            }
        }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException)
        {
            // Asked again with the next look.
        }
        Settle();
    }

    /// <summary>Looks when a day has passed (or <paramref name="now"/>, in Settings › About), then fetches in the background.</summary>
    public async Task CheckAsync(bool now = false, CancellationToken cancel = default)
    {
        if (!options.Enabled() || !await _one.WaitAsync(0, cancel))
        {
            return;
        }
        try
        {
            var passed = options.Now() - DateTimeOffset.FromUnixTimeSeconds(_memory.CheckedAt);
            // A clock set back must not stop the looking for good.
            if (passed >= (now ? TimeSpan.FromMinutes(1) : Often) || passed < TimeSpan.Zero)
            {
                IsChecking = true;
                await AskAsync(cancel);
            }
            if (Update is { } u && Installed && options.Unmetered() && State == UpdateState.None)
            {
                await FetchAsync(u, null, cancel);
            }
        }
        catch (Exception e) when (e is HttpRequestException or IOException or JsonException or UnauthorizedAccessException or InvalidDataException
            || (e is TaskCanceledException && !cancel.IsCancellationRequested))
        {
            // No connection, or GitHub is busy: it isn't the reader's problem.
            Unreachable = IsChecking;
        }
        finally
        {
            IsChecking = false;
            _one.Release();
            Settle();
        }
    }

    /// <summary>
    /// The setup program, checked and held open so nothing can put another in its place until it runs. Null when it
    /// couldn't be had; <see cref="Problem"/> says why.
    /// </summary>
    public async Task<FileStream?> TakeAsync(CancellationToken cancel = default)
    {
        if (Update is not { } u || !Installed)
        {
            return null;
        }
        await _one.WaitAsync(cancel);
        try
        {
            Problem = null;
            if (await OpenCheckedAsync(u, cancel) is { } here)
            {
                State = UpdateState.Installing;
                return here;
            }
            Percent = 0;
            State = UpdateState.Downloading;
            await FetchAsync(u, p => Percent = p, cancel);
            if (await OpenCheckedAsync(u, cancel) is { } fetched)
            {
                State = UpdateState.Installing;
                return fetched;
            }
            Fail(L.T("The download was damaged."));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException)
        {
            Fail(L.T("The download stopped. Check your internet connection."));
        }
        catch (InvalidDataException)
        {
            Fail(L.T("The download was damaged."));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            Fail(L.F($"The update couldn't be saved: {e.Message}"));
        }
        finally
        {
            _one.Release();
        }
        return null;
    }

    public void Fail(string why)
    {
        Problem = why;
        State = UpdateState.Failed;
    }

    /// <summary>The reader said no to Windows' question: the line stays for another time.</summary>
    public void PutBack()
    {
        State = UpdateState.None;
        Settle();
    }

    private void Settle()
    {
        if (State is UpdateState.None or UpdateState.Available or UpdateState.Ready)
        {
            State = Update is not { } u ? UpdateState.None
                : Installed && File.Exists(SetupPath(u)) ? UpdateState.Ready
                // An installed copy says so once it has the file, so the click doesn't wait; unless it may not fetch it now.
                : Installed && options.Unmetered() && !Unreachable ? UpdateState.None
                : UpdateState.Available;
        }
        OnPropertyChanged(nameof(AboutText));
        OnPropertyChanged(nameof(AboutTitle));
        OnPropertyChanged(nameof(Label));
    }

    private async Task AskAsync(CancellationToken cancel)
    {
        using var ask = new HttpRequestMessage(HttpMethod.Get, options.Feed);
        ask.Headers.UserAgent.Add(new ProductInfoHeaderValue("Comicly", options.CurrentVersion));
        ask.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancel);
        limit.CancelAfter(TimeSpan.FromSeconds(30));
        using var answer = await _http.SendAsync(ask, limit.Token);
        answer.EnsureSuccessStatusCode();
        _memory = new(options.Now().ToUnixTimeSeconds(), Newest(await answer.Content.ReadAsStringAsync(limit.Token), options.Architecture, options.Downloads));
        Unreachable = false;
        Directory.CreateDirectory(options.Folder);
        await File.WriteAllTextAsync(MemoryPath, JsonSerializer.Serialize(_memory, UpdateJson.Default.UpdateMemory), cancel);
    }

    private async Task FetchAsync(AppRelease r, Action<int>? progress, CancellationToken cancel)
    {
        var path = SetupPath(r);
        if (File.Exists(path))
        {
            return;
        }
        var part = path + ".part";
        Directory.CreateDirectory(options.Folder);
        try
        {
            using (var answer = await _http.GetAsync(r.Setup, HttpCompletionOption.ResponseHeadersRead, cancel))
            {
                answer.EnsureSuccessStatusCode();
                await using var from = await answer.Content.ReadAsStreamAsync(cancel);
                await using var to = new FileStream(part, FileMode.Create, FileAccess.Write, FileShare.None);
                var buffer = new byte[128 * 1024];
                long done = 0;
                int read;
                while ((read = await from.ReadAsync(buffer, cancel)) > 0)
                {
                    done += read;
                    if (done > r.Size)
                    {
                        throw new InvalidDataException();
                    }
                    await to.WriteAsync(buffer.AsMemory(0, read), cancel);
                    progress?.Invoke((int)(done * 100 / r.Size));
                }
            }
            await using (var whole = File.OpenRead(part))
            {
                if (!await MatchesAsync(whole, r, cancel))
                {
                    throw new InvalidDataException();
                }
            }
            File.Move(part, path, overwrite: true);
        }
        finally
        {
            try
            {
                File.Delete(part);
            }
            catch (IOException)
            {
                // The next start clears it away.
            }
        }
    }

    private async Task<FileStream?> OpenCheckedAsync(AppRelease r, CancellationToken cancel)
    {
        var path = SetupPath(r);
        if (!File.Exists(path))
        {
            return null;
        }
        // Others may read it (Windows, to run it), but not write, move or delete it.
        var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        if (await MatchesAsync(file, r, cancel))
        {
            return file;
        }
        await file.DisposeAsync();
        File.Delete(path);
        return null;
    }

    private static async Task<bool> MatchesAsync(Stream file, AppRelease r, CancellationToken cancel) =>
        file.Length == r.Size && Convert.ToHexString(await SHA256.HashDataAsync(file, cancel)).Equals(r.Sha256, StringComparison.OrdinalIgnoreCase);

    // GitHub's answer ------------------------------------------------------------------------------

    [GeneratedRegex(@"^windows-v(\d{1,4}\.\d{1,4}(?:\.\d{1,4})?)$", RegexOptions.CultureInvariant)]
    private static partial Regex Tag();

    /// <summary>The highest Windows version that is really out: the same place has drafts, tests, Android and iOS too.</summary>
    internal static AppRelease? Newest(string json, string architecture, string downloads)
    {
        using var all = JsonDocument.Parse(json);
        AppRelease? newest = null;
        foreach (var r in all.RootElement.EnumerateArray())
        {
            if (r.GetProperty("draft").GetBoolean() || r.GetProperty("prerelease").GetBoolean()
                || Tag().Match(r.GetProperty("tag_name").GetString() ?? "") is not { Success: true } tag)
            {
                continue;
            }
            var version = tag.Groups[1].Value;
            if (newest is not null && !IsNewer(version, newest.Version))
            {
                continue;
            }
            var found = new AppRelease(version, $"{UpdaterOptions.GitHub}/tag/{tag.Value}", null, null, 0);
            foreach (var a in r.GetProperty("assets").EnumerateArray())
            {
                if (a.GetProperty("name").GetString() == $"Comicly-Setup-v{version}-{architecture}.exe"
                    && a.GetProperty("browser_download_url").GetString() is { } url && url.StartsWith(downloads, StringComparison.Ordinal)
                    && a.TryGetProperty("digest", out var d) && d.GetString() is { Length: 71 } digest && digest.StartsWith("sha256:", StringComparison.Ordinal)
                    && a.GetProperty("size").GetInt64() is > 0 and <= MaxSize and var size)
                {
                    found = found with { Setup = url, Sha256 = digest[7..], Size = size };
                }
            }
            newest = found;
        }
        return newest;
    }

    internal static bool IsNewer(string a, string b) => Parse(a) > Parse(b);

    /// <summary>"2.1.0" is called 2.1, "2.1.1" stays.</summary>
    internal static string Short(string v) => v.Split('.') is [var major, var minor, "0"] ? $"{major}.{minor}" : v;

    private static Version Parse(string v)
    {
        var parts = v.Split('-', '+')[0].Split('.').Select(p => int.TryParse(p, NumberStyles.None, CultureInfo.InvariantCulture, out var n) ? n : 0).ToArray();
        return new Version(parts.ElementAtOrDefault(0), parts.ElementAtOrDefault(1), parts.ElementAtOrDefault(2));
    }

    public void Dispose()
    {
        _http.Dispose();
        _one.Dispose();
    }
}

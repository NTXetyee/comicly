using System.Security.Cryptography;
using Comicly.Core;
using Comicly.ViewModels.Models;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels.Services;

public enum UpdateState
{
    /// <summary>Nothing newer, or not known yet.</summary>
    None,

    /// <summary>There is a newer version that isn't here yet: it's fetched with the click (or its page opens).</summary>
    Available,

    /// <summary>Being fetched because the reader clicked.</summary>
    Downloading,

    /// <summary>The setup program is here and is the released one.</summary>
    Ready,

    /// <summary>Making the backup, or waiting for Windows' question.</summary>
    Installing,

    Failed,
}

/// <summary>Where updates come from: the core (app_update.rs), or a stand-in in tests.</summary>
public interface IUpdateSource
{
    /// <summary>The newer version, or null. <paramref name="now"/>: look even if it did today.</summary>
    Task<AppUpdate?> FindAsync(bool now);

    /// <summary>The path of the file, which is the released one.</summary>
    Task<string> DownloadAsync(AppUpdate update, string folder);

    /// <summary>When GitHub last answered, seconds since 1970.</summary>
    Task<long?> CheckedAtAsync();
}

/// <summary>What this copy of Comicly can do with an update.</summary>
public sealed record UpdaterOptions(string CurrentVersion, string Folder)
{
    /// <summary>Installed by the setup program; a copy from the zip can't be updated by it and gets the download page.</summary>
    public bool Installed { get; init; }

    public Func<bool> Unmetered { get; init; } = () => true;
}

/// <summary>
/// The newer Comicly the core found on GitHub: fetched in the background, offered in the sidebar, and handed to the setup
/// program when the reader clicks. Never installed by itself.
/// </summary>
public sealed partial class AppUpdater(UpdaterOptions options, IUpdateSource source) : ObservableObject
{
    private const string Releases = "https://github.com/NTXetyee/comicly/releases";

    private readonly SemaphoreSlim _one = new(1);
    private long? _checkedAt;

    /// <summary>The newer version, or null.</summary>
    public AppUpdate? Update { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasUpdate), nameof(Label), nameof(Hint), nameof(CanStart), nameof(AboutTitle), nameof(AboutText))]
    public partial UpdateState State { get; private set; }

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

    public bool Installed => options.Installed;

    public bool HasUpdate => State != UpdateState.None;

    public bool CanStart => State is UpdateState.Available or UpdateState.Ready or UpdateState.Failed;

    /// <summary>The line in the sidebar.</summary>
    public string Label => Update is not { } u ? "" : State switch
    {
        UpdateState.Downloading => L.F($"Downloading v{u.Version}…"),
        UpdateState.Installing => L.F($"Updating to v{u.Version}…"),
        UpdateState.Failed => L.T("Update failed. Try again"),
        _ => L.F($"Update to v{u.Version}"),
    };

    public string Hint => State == UpdateState.Failed && Problem is { } p ? p
        : Installed ? L.T("Comicly backs up your library, closes, updates and opens again")
        : L.T("Opens the download page");

    public string AboutTitle => Update is { } u ? L.F($"Version {u.Version} is out") : L.T("Comicly is up to date");

    public string AboutText =>
        Update is { } u ? HasUpdate ? L.F($"“Update to v{u.Version}” in the sidebar gets it.") : L.T("It's being downloaded. The sidebar says when it's ready.")
        : IsChecking ? L.T("Checking…")
        : Unreachable ? L.T("GitHub couldn't be reached. Comicly tries again later.")
        : _checkedAt is not { } at ? L.T("Not checked yet")
        : L.F($"Checked {DeviceSyncViewModel.When(at, DateTime.Now)}");

    /// <summary>What's new: the page of the newer version, or of this one.</summary>
    public string Page => Update?.PageUrl ?? $"{Releases}/tag/windows-v{Short(options.CurrentVersion)}";

    /// <summary>Looks (the core decides whether a day has passed, unless <paramref name="now"/>), then fetches in the background.</summary>
    public async Task CheckAsync(bool now = false)
    {
        // While the reader's click is being served, nothing changes under it.
        if (State is UpdateState.Downloading or UpdateState.Installing || !await _one.WaitAsync(0))
        {
            return;
        }
        string? file = null;
        try
        {
            _checkedAt = await source.CheckedAtAsync();
            // Going in and out of Settings › About isn't asking again.
            now &= _checkedAt is not { } at || Math.Abs(DateTimeOffset.UtcNow.ToUnixTimeSeconds() - at) > 60;
            IsChecking = now;
            Update = await source.FindAsync(now);
            Unreachable = false;
            _checkedAt = await source.CheckedAtAsync();
            if (Update is null)
            {
                Clear(null);
            }
            else if (Installed && options.Unmetered())
            {
                Clear(Update.FileName);
                OnPropertyChanged(nameof(AboutTitle));
                OnPropertyChanged(nameof(AboutText));
                file = await source.DownloadAsync(Update, options.Folder);
            }
        }
        catch (CoreFailure)
        {
            // No connection, or GitHub is busy: it isn't the reader's problem. What is known is still offered.
            Unreachable = Update is null;
        }
        finally
        {
            IsChecking = false;
            _one.Release();
        }
        Problem = null;
        State = Update is null ? UpdateState.None : file is null ? UpdateState.Available : UpdateState.Ready;
        // The version can have changed while the state didn't.
        OnPropertyChanged(nameof(Label));
        OnPropertyChanged(nameof(AboutTitle));
        OnPropertyChanged(nameof(AboutText));
    }

    /// <summary>
    /// The setup program, checked and held open so nothing can put another in its place until it runs. Null when it
    /// couldn't be had; <see cref="Problem"/> says why.
    /// </summary>
    public async Task<FileStream?> TakeAsync()
    {
        if (Update is not { } u || !Installed)
        {
            return null;
        }
        await _one.WaitAsync();
        try
        {
            Problem = null;
            State = State == UpdateState.Ready ? UpdateState.Installing : UpdateState.Downloading;
            var path = await source.DownloadAsync(u, options.Folder); // Only checks it when it's here already.
            // Others may read it (Windows, to run it), but not write, move or delete it.
            var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            if (Convert.ToHexString(await SHA256.HashDataAsync(file)).Equals(u.Sha256, StringComparison.OrdinalIgnoreCase))
            {
                State = UpdateState.Installing;
                return file;
            }
            await file.DisposeAsync();
            Fail(L.T("The download was damaged."));
        }
        catch (CoreFailure e)
        {
            Fail(L.Core(e.Message));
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
    public void PutBack() => State = UpdateState.Ready;

    /// <summary>Takes away setup programs that did their work, or that a newer one replaced.</summary>
    private void Clear(string? keep)
    {
        try
        {
            foreach (var old in Directory.Exists(options.Folder) ? Directory.GetFiles(options.Folder) : [])
            {
                if (Path.GetFileName(old) != keep)
                {
                    File.Delete(old);
                }
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // The next look tries again.
        }
    }

    /// <summary>"2.1.0" is released as v2.1, "2.1.1" as v2.1.1.</summary>
    private static string Short(string v) => v.Split('.') is [var major, var minor, "0"] ? $"{major}.{minor}" : v;
}

/// <summary>Settings › About: whether Comicly looks by itself.</summary>
public sealed partial class UpdateSettingsViewModel(CoreHost core) : SettingsEditor(core)
{
    [ObservableProperty]
    public partial bool CheckForUpdates { get; set; }

    partial void OnCheckForUpdatesChanged(bool value) => Update(s => s with { CheckForUpdates = value });

    protected override void OnApply(AppSettings settings) => CheckForUpdates = settings.CheckForUpdates;
}

using System.Collections.ObjectModel;
using System.Globalization;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

/// <summary>Another device that syncs through the same folder or Google account.</summary>
public sealed record SyncedDeviceRow(string Name, string When)
{
    public string AutomationName => $"{Name}, {When}";
}

/// <summary>Settings › Sync between devices: the folder or Google account, this device's name, and how the last round went.</summary>
public sealed partial class DeviceSyncViewModel(CoreHost core, string computerName) : CoreViewModel(core)
{
    public static string WhatText => L.T("Your library, folders, sources and reading, and what you remove. Not sign-ins, settings, downloads or your own files.");

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSync), nameof(IsOff), nameof(OffersGoogle), nameof(ThroughGoogle), nameof(ThroughFolder), nameof(PlaceTitle), nameof(PlaceText))]
    public partial bool IsOn { get; private set; }

    [ObservableProperty]
    public partial string Folder { get; private set; } = "";

    /// <summary>The Google account whose Drive carries it; null with a folder.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ThroughGoogle), nameof(ThroughFolder), nameof(PlaceTitle), nameof(PlaceText))]
    public partial string? Google { get; private set; }

    /// <summary>Google ended the sign-in.</summary>
    [ObservableProperty]
    public partial bool NeedsSignIn { get; private set; }

    public bool IsOff => !IsOn;

    public bool OffersGoogle => IsOff && CoreHost.HasGoogleDrive;

    public bool ThroughGoogle => IsOn && Google is not null;

    public bool ThroughFolder => IsOn && Google is null;

    public string PlaceTitle => ThroughGoogle ? "Google Drive" : L.T("Folder");

    public string PlaceText => Google is { } account ? L.F($"Signed in as {account}") : Folder;

    [ObservableProperty]
    public partial string DeviceName { get; private set; } = computerName;

    [ObservableProperty]
    public partial string StatusText { get; private set; } = "";

    /// <summary>What didn't work last time; Comicly tries again by itself.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasProblem))]
    public partial string? Problem { get; private set; }

    public bool HasProblem => Problem is not null;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSync))]
    public partial bool IsSyncing { get; private set; }

    public bool CanSync => IsOn && !IsSyncing;

    public ObservableCollection<SyncedDeviceRow> Others { get; } = [];

    [ObservableProperty]
    public partial bool HasOthers { get; private set; }

    [ObservableProperty]
    public partial string OthersText { get; private set; } = "";

    public async Task LoadAsync(DeviceSyncResult? result = null, bool syncing = false)
    {
        await Attempt(async () => Show(await Core.GetDeviceSyncAsync(), result, syncing, DateTime.Now), busy: false);
    }

    /// <returns>Whether syncing is on (again) now.</returns>
    public async Task<bool> TurnOnAsync(string folder) =>
        await Attempt(() => Core.SetDeviceSyncAsync(folder, DeviceName), busy: false) is null;

    /// <summary>Takes what the browser came back with. Returns what to keep safe, or null (<see cref="CoreViewModel.ErrorMessage"/> says why).</summary>
    public async Task<string?> FinishGoogleAsync(string answer)
    {
        string? token = null;
        await Attempt(async () => token = await Core.FinishGoogleSignInAsync(answer, DeviceName), busy: false);
        return token;
    }

    public async Task TurnOffAsync()
    {
        await Attempt(() => Core.SetDeviceSyncAsync(null, DeviceName), busy: false);
        await LoadAsync();
    }

    public async Task RenameAsync(string name)
    {
        name = name.Trim();
        if (name.Length == 0 || name == DeviceName || !IsOn)
        {
            OnPropertyChanged(nameof(DeviceName)); // The box goes back to the name in use.
            return;
        }
        if (await Attempt(() => Core.RenameSyncDeviceAsync(name), busy: false) is null)
        {
            DeviceName = name;
        }
    }

    internal void Show(DeviceSyncState s, DeviceSyncResult? result, bool syncing, DateTime now)
    {
        Google = s.GoogleAccount;
        Folder = s.Folder ?? "";
        IsOn = (s.Folder ?? s.GoogleAccount) is not null;
        NeedsSignIn = s.NeedsSignIn;
        OnPropertyChanged(nameof(PlaceText));
        DeviceName = s.DeviceName is { Length: > 0 } name ? name : computerName;
        IsSyncing = syncing;
        Problem = !IsOn ? null
            : NeedsSignIn ? L.T("Google needs you to sign in again. Nothing is lost: syncing goes on where it stopped.")
            : s.LastError is { } error ? L.F($"{L.Core(error)}. Comicly tries again by itself.")
            : result is { Problems.Length: > 0 } ? string.Join("\n", result.Problems.Select(p => L.Core(p) + ".")) : null;
        StatusText = syncing ? L.T("Syncing…")
            : s.LastAt is not { } at ? L.T("Not synced yet")
            : L.F($"Last synced {When(at, now)}{(result is null ? "" : Brought(result))}");
        Others.Clear();
        foreach (var d in s.Others)
        {
            Others.Add(new SyncedDeviceRow(d.Name.Length > 0 ? d.Name : L.T("Unnamed device"), L.F($"Last heard from {When(d.At, now)}")));
        }
        HasOthers = Others.Count > 0;
        OthersText = HasOthers ? "" : ThroughGoogle ? L.T("No other device yet. Sign in to the same Google account in Comicly there.")
            : L.T("No other device yet. Turn this on in Comicly there and pick the same folder.");
    }

    /// <summary>". 3 titles came in, 1 was removed": what the last round changed here.</summary>
    internal static string Brought(DeviceSyncResult r)
    {
        var parts = new List<string>();
        if (r.TitlesAdded > 0)
        {
            parts.Add(L.F($"{ImportViewModel.Count(r.TitlesAdded, "title")} came in"));
        }
        if (r.TitlesMoved > 0)
        {
            parts.Add(L.F($"{ImportViewModel.Count(r.TitlesMoved, "title")} changed to the other device's source"));
        }
        if (r.TitlesRemoved > 0)
        {
            parts.Add(L.F($"{ImportViewModel.Count(r.TitlesRemoved, "title")} removed"));
        }
        if (r.TitlesRead > 0)
        {
            parts.Add(L.F($"reading updated in {ImportViewModel.Count(r.TitlesRead, "title")}"));
        }
        if (r.SourcesAdded.Length > 0)
        {
            parts.Add(L.F($"{ImportViewModel.Count((uint)r.SourcesAdded.Length, "source")} added"));
        }
        return parts.Count == 0 ? "" : $" · {string.Join(", ", parts)}";
    }

    internal static string When(long at, DateTime now)
    {
        var t = DateTimeOffset.FromUnixTimeSeconds(at).LocalDateTime;
        var time = t.ToString("t", CultureInfo.CurrentCulture);
        return (now.Date - t.Date).Days switch
        {
            0 => L.F($"today, {time}"),
            1 => L.F($"yesterday, {time}"),
            _ => $"{t.ToString("D", CultureInfo.CurrentCulture)}, {time}",
        };
    }
}

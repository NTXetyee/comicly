using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>
/// T7 Settings › Tracking, M3 slice 1: connect AniList, see the account, back up the list,
/// sign out. Read only towards AniList: nothing is sent to the list yet.
/// </summary>
public sealed partial class TrackingViewModel(CoreHost core) : CoreViewModel(core)
{
    public const Tracker AniList = Tracker.AniList;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsConnected), nameof(IsDisconnected), nameof(AccountText), nameof(ExpiryText))]
    public partial TrackerAccount? Account { get; private set; }

    public bool IsConnected => Account is not null;
    public bool IsDisconnected => Account is null;

    public string AccountText => Account is { } a ? $"Signed in as {a.Name}" : "Not connected";

    public string ExpiryText => Account?.ExpiresAt is { } at
        ? $"Sign-in valid until {DateTimeOffset.FromUnixTimeSeconds(at).LocalDateTime.ToString("d", CultureInfo.CurrentCulture)}"
        : "";

    /// <summary>"142 titles on your AniList" after a successful read, else empty.</summary>
    [ObservableProperty]
    public partial string ListText { get; private set; } = "";

    /// <summary>The build has no AniList client id (sign-in can't start).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(SignInAvailable))]
    public partial bool SignInUnavailable { get; private set; }

    public bool SignInAvailable => !SignInUnavailable;

    public async Task LoadAsync()
    {
        await Attempt(async () => Account = await Core.GetTrackerAccountAsync(AniList), busy: false);
        try
        {
            Core.TrackerSignInUrl(AniList);
            SignInUnavailable = false;
        }
        catch (CoreException)
        {
            SignInUnavailable = true;
        }
    }

    /// <summary>The page shows the sign-in; this finishes it and returns the token to store.</summary>
    public async Task<string?> CompleteSignInAsync(string callbackUrl)
    {
        string? token = null;
        await Attempt(async () =>
        {
            var result = await Core.TrackerSignInAsync(AniList, callbackUrl);
            Account = result.Account;
            token = result.Token;
        });
        if (token is not null)
        {
            await CountListAsync();
        }
        return token;
    }

    /// <summary>Reads the list (read only) to show it's reachable.</summary>
    public async Task CountListAsync()
    {
        await Attempt(async () =>
        {
            var list = await Core.GetTrackerListAsync(AniList);
            ListText = list.Length == 1 ? "1 title on your AniList" : $"{list.Length} titles on your AniList";
        }, busy: false);
    }

    public Task<string> ExportAsync() => Core.TrackerExportAsync(AniList);

    public async Task SignOutAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(AniList), busy: false);
        Account = null;
        ListText = "";
    }
}

using System.Reflection;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Where a settings row leads.</summary>
public enum SettingsTarget
{
    Appearance,
    Library,
    Reader,
    Upscaling,
    Downloads,
    Tracking,
    About,
    SourceLists,
    Backups,
    DeviceSync,
    Advanced,
    /// <summary>Not built yet: opens the "Coming in M&lt;n&gt;" page.</summary>
    ComingSoon,
}

/// <summary>One row of Settings (T1). <see cref="Glyph"/> is a Segoe Fluent Icons code point.</summary>
public sealed record SettingsRow(string Key, string Title, string? Description, string Glyph, SettingsTarget Target, string? Milestone = null)
{
    public string AutomationName => Description is null ? Title : $"{Title}, {Description}";
}

public sealed record SettingsGroup(string? Header, IReadOnlyList<SettingsRow> Rows);

/// <summary>Settings root (T1): every row from the design, in order. Rows not built yet say when they arrive.</summary>
public static class SettingsCatalog
{
    public static readonly IReadOnlyList<SettingsGroup> Groups =
    [
        new(null,
        [
            new("tracker", L.T("Preferred tracker"), L.T("AniList, MyAnimeList, Kitsu, MangaUpdates or MangaBaka"), "", SettingsTarget.Tracking),
        ]),
        new(L.T("General"),
        [
            new("appearance", L.T("Appearance"), L.T("Theme, language, accent color, library grid"), "", SettingsTarget.Appearance),
            new("library", L.T("Library"), L.T("Folders, badges, library refresh"), "", SettingsTarget.Library),
            new("reader", L.T("Reader"), L.T("Reading mode, layout, controls"), "", SettingsTarget.Reader),
            new("upscaling", L.T("Upscaling"), L.T("Where it runs, scale, cache"), "", SettingsTarget.Upscaling),
            new("downloads", L.T("Downloads"), L.T("Storage location and space used"), "", SettingsTarget.Downloads),
        ]),
        new(L.T("Sync & data"),
        [
            new("tracking", L.T("Tracking"), L.T("Preferred tracker and manual trackers"), "", SettingsTarget.Tracking),
            new("lists", L.T("Source Lists"), L.T("Add Aidoku-compatible source lists"), "", SettingsTarget.SourceLists),
            new("devices", L.T("Sync between devices"), L.T("Keep your library the same on all your devices"), "\uE8EA", SettingsTarget.DeviceSync),
            new("backups", L.T("Backups & import"), L.T("Back up your library, or bring it from another app"), "\uE777", SettingsTarget.Backups),
        ]),
        new(L.T("Other"),
        [
            new("advanced", L.T("Advanced"), L.T("Browser checks, developer options"), "", SettingsTarget.Advanced),
            new("about", L.T("About"), L.T("Version, licenses, credits"), "", SettingsTarget.About),
        ]),
    ];

    public static IEnumerable<SettingsRow> AllRows => Groups.SelectMany(g => g.Rows);

    public static SettingsRow? Find(string key) => AllRows.FirstOrDefault(r => r.Key == key);

    /// <summary>
    /// The preferred tracker card (T1): while signed in, the tracker's name and the account with the
    /// last sync, and no Connect. Otherwise it invites connecting.
    /// </summary>
    public static (string Title, string Description, string? Action) TrackerCard(Comicly.Core.TrackerAccount? account, string syncStatus, string preferred = "AniList", bool signInAgain = false) =>
        account is { } a
            ? (Models.TrackerNames.Name(a.Tracker), string.IsNullOrEmpty(syncStatus)
                ? L.F($"Preferred tracker · Signed in as {a.Name}")
                // B26: a sign-in that stopped working doesn't say "Signed in".
                : signInAgain
                ? L.F($"Preferred tracker · {a.Name} · the sign-in stopped working: sign in again")
                : L.F($"Preferred tracker · Signed in as {a.Name} · {syncStatus}"), null)
            : (L.T("Preferred tracker"), L.F($"{preferred} · not connected"), L.T("Connect"));
}

/// <summary>The Incognito switch (W29: in the navigation pane), stored in the core; history and sync honour it.</summary>
public sealed partial class IncognitoViewModel(CoreHost core) : SettingsEditor(core)
{
    [CommunityToolkit.Mvvm.ComponentModel.ObservableProperty]
    public partial bool Incognito { get; set; }

    partial void OnIncognitoChanged(bool value) => Update(s => s with { Incognito = value });

    protected override void OnApply(Comicly.Core.AppSettings settings) => Incognito = settings.Incognito;
}

/// <summary>Parameter for the "Coming in M&lt;n&gt;" page.</summary>
public sealed record ComingSoonInfo(string Title, string Milestone, string? Section = "Settings")
{
    public string Heading => $"Coming in {Milestone}";

    public string Text => Milestone switch
    {
        "M1" => "This arrives with sources: the source runtime, source lists and browsing.",
        "M2" => "This arrives with the reader and downloads.",
        "M3" => "This arrives with trackers and sync.",
        "M4" => "This arrives with on-device upscaling.",
        "M5" => "This arrives with backups and import from other apps.",
        _ => "This isn't built yet.",
    };

    public static ComingSoonInfo From(SettingsRow row) => new(row.Title, row.Milestone ?? "a later version");
}

/// <summary>Settings › About (T12).</summary>
public sealed class AboutViewModel
{
    public AboutViewModel(Assembly appAssembly, string coreVersion)
    {
        var info = appAssembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        // Strip the "+<commit>" suffix the SDK appends.
        AppVersion = (info ?? appAssembly.GetName().Version?.ToString(3) ?? "0.0.0").Split('+')[0];
        Build = appAssembly.GetCustomAttribute<AssemblyFileVersionAttribute>()?.Version?.Split('.').LastOrDefault() ?? "1";
        CoreVersion = coreVersion;
    }

    public AboutViewModel(Assembly appAssembly)
        : this(appAssembly, CoreHost.CoreVersion)
    {
    }

    public string AppVersion { get; }
    public string Build { get; }
    public string CoreVersion { get; }
    public string VersionLine => L.F($"Version {AppVersion} ({Build})");
    public string CoreLine => L.F($"Core {CoreVersion}");
    public string License => L.T("Free and open source · GPL-3.0");
}

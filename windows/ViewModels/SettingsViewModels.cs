using System.Reflection;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Where a settings row leads.</summary>
public enum SettingsTarget
{
    Appearance,
    Library,
    Reader,
    About,
    SourceLists,
    Advanced,
    /// <summary>An on/off row on the root page itself (Incognito).</summary>
    Toggle,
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
            new("tracker", "Preferred tracker", "Not connected · AniList, MyAnimeList, MangaUpdates, Kitsu, MangaBaka, MangaDex", "", SettingsTarget.ComingSoon, "M3"),
        ]),
        new(null,
        [
            new("incognito", "Incognito mode", "Pauses history and tracker sync", "", SettingsTarget.Toggle),
        ]),
        new("General",
        [
            new("appearance", "Appearance", "Theme, true black, accent color", "", SettingsTarget.Appearance),
            new("library", "Library", "Folders, badges, library refresh", "", SettingsTarget.Library),
            new("reader", "Reader", "Reading mode, layout, controls", "", SettingsTarget.Reader),
            new("upscale", "Upscaling", "On-device upscaling with the NPU or GPU", "", SettingsTarget.ComingSoon, "M4"),
            new("downloads", "Downloads", "Network rules, storage location", "", SettingsTarget.ComingSoon, "M2"),
        ]),
        new("Sync & data",
        [
            new("tracking", "Tracking", "Preferred tracker and manual trackers", "", SettingsTarget.ComingSoon, "M3"),
            new("lists", "Source Lists", "Add Aidoku-compatible source lists", "", SettingsTarget.SourceLists),
            new("backups", "Backups & Import", "Comicly backups, Mihon, Aidoku, Paperback", "", SettingsTarget.ComingSoon, "M5"),
        ]),
        new("Other",
        [
            new("advanced", "Advanced", "Caches, logs, resets, developer options", "", SettingsTarget.Advanced),
            new("about", "About", "Version, licenses, credits", "", SettingsTarget.About),
        ]),
    ];

    public static IEnumerable<SettingsRow> AllRows => Groups.SelectMany(g => g.Rows);

    public static SettingsRow? Find(string key) => AllRows.FirstOrDefault(r => r.Key == key);
}

/// <summary>Settings root (T1): the Incognito switch, stored in the core (history and sync honour it from M2/M3).</summary>
public sealed partial class SettingsRootViewModel(CoreHost core) : SettingsEditor(core)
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
    /// <summary>The release name shown to testers; the assembly version stays numeric.</summary>
    public const string ReleaseName = "alpha v0.1";

    public string VersionLine => $"Version {ReleaseName} · {AppVersion} ({Build}) · sideloaded";
    public string CoreLine => $"Core {CoreVersion}";
    public string License => "Free and open source · GPL-3.0";
}

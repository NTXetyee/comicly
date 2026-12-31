using System.Text.Json;
using System.Text.Json.Serialization;

namespace Comicly.Services;

/// <summary>
/// Per-device options of the Windows app that the core doesn't hold: the hidden developer section
/// and the demo-sources switch it controls (read before the core opens). Kept in
/// %LOCALAPPDATA%\Comicly\windows-ui.json.
/// </summary>
public sealed class UiPrefs
{
    public bool DeveloperMode { get; set; }

    /// <summary>Opens the core with CoreConfig.DemoSources (demo list and source). Applies on restart.</summary>
    public bool DemoSources { get; set; }

    /// <summary>
    /// Developer option: upscales on the processor even when a GPU or NPU can, and lets Anime4K run in
    /// software (WARP). Users get the processor only when there is no usable GPU or NPU.
    /// </summary>
    public bool UpscaleOnCpu { get; set; }

    /// <summary>The graphics card that upscales, by its driver's name; null picks the fastest (Settings › Upscaling).</summary>
    public string? UpscaleGpu { get; set; }

    /// <summary>"en" or "tr"; null follows Windows (Settings › Appearance). Applies on restart.</summary>
    public string? Language { get; set; }

    /// <summary>UI zoom of the pages (1 = 100%), like a browser's; this device only.</summary>
    public double UiZoom { get; set; } = 1;

    /// <summary>Library sort and filter (L3). STUB until the core keeps them (CORE_REQUESTS #19).</summary>
    public Comicly.ViewModels.LibraryViewOptions? LibraryView { get; set; }

    /// <summary>Settings › About: look on GitHub for a new version once a day.</summary>
    public bool CheckForUpdates { get; set; } = true;

    /// <summary>Set while an update closes Comicly.</summary>
    public Whereabouts? Reopen { get; set; }

    private static string FilePath => Path.Combine(App.DataDirectory, "windows-ui.json");

    public static UiPrefs Load()
    {
        try
        {
            return File.Exists(FilePath) ? JsonSerializer.Deserialize(File.ReadAllText(FilePath), UiPrefsJson.Default.UiPrefs) ?? new() : new();
        }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException)
        {
            return new();
        }
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(App.DataDirectory);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this, UiPrefsJson.Default.UiPrefs));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            CrashLog.Note("Couldn't save windows-ui.json: " + e.Message);
        }
    }
}

/// <summary>Source-generated JSON for <see cref="UiPrefs"/> (reflection-based JSON is off in trimmed builds).</summary>
[JsonSerializable(typeof(UiPrefs))]
internal sealed partial class UiPrefsJson : JsonSerializerContext
{
}

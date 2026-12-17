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
    /// Developer option: lets upscaling run on the CPU when there is no NPU or GPU (design 5 says
    /// never the CPU for users). Slow; for checking the pipeline on machines without an accelerator.
    /// </summary>
    public bool UpscaleOnCpu { get; set; }

    /// <summary>UI zoom of the pages (1 = 100%), like a browser's; this device only.</summary>
    public double UiZoom { get; set; } = 1;

    /// <summary>Library sort and filter (L3). STUB until the core keeps them (CORE_REQUESTS #19).</summary>
    public Comicly.ViewModels.LibraryViewOptions? LibraryView { get; set; }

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

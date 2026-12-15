using System.Text.Json;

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

    private static string FilePath => Path.Combine(App.DataDirectory, "windows-ui.json");

    public static UiPrefs Load()
    {
        try
        {
            return File.Exists(FilePath) ? JsonSerializer.Deserialize<UiPrefs>(File.ReadAllText(FilePath)) ?? new() : new();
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
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            CrashLog.Note("Couldn't save windows-ui.json: " + e.Message);
        }
    }
}

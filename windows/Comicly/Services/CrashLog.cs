namespace Comicly.Services;

/// <summary>Writes unhandled exceptions to %LOCALAPPDATA%\Comicly\crash.log (local only, never sent anywhere).</summary>
internal static class CrashLog
{
    public static void Write(Exception e)
    {
        try
        {
            Directory.CreateDirectory(App.DataDirectory);
            File.AppendAllText(Path.Combine(App.DataDirectory, "crash.log"), $"{DateTimeOffset.Now:O}\n{e}\n\n");
        }
        catch (IOException)
        {
        }
        catch (UnauthorizedAccessException)
        {
        }
    }
}

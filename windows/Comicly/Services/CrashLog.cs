using System.Diagnostics;

namespace Comicly.Services;

/// <summary>
/// Local crash reporting (never sent anywhere), all in %LOCALAPPDATA%\Comicly:
/// <list type="bullet">
/// <item><c>crash.log</c>: unhandled exceptions with the last screens and actions before them.</item>
/// <item><c>session.log</c>: this run's trail (screens opened, background errors), and
/// <c>session-previous.log</c> for the run before. A crash Windows ends without telling the app
/// (a native fail-fast) still leaves the trail on disk.</item>
/// <item><c>running</c>: exists while the app runs; found at the next start, it means the app
/// didn't close normally, and the app says so.</item>
/// </list>
/// </summary>
internal static class CrashLog
{
    private const int TrailLength = 40;
    private static readonly Queue<string> Trail = new();
    private static readonly Lock Gate = new();

    private static string Dir => App.DataDirectory;
    public static string CrashFile => Path.Combine(Dir, "crash.log");
    private static string SessionFile => Path.Combine(Dir, "session.log");
    private static string PreviousSessionFile => Path.Combine(Dir, "session-previous.log");
    private static string RunningFile => Path.Combine(Dir, "running");

    /// <summary>True when the last run ended without closing normally (set by <see cref="StartSession"/>).</summary>
    public static bool LastRunCrashed { get; private set; }

    /// <summary>Call once at start: rolls the session log over and notes whether the last run crashed.</summary>
    public static void StartSession()
    {
        Safe(() =>
        {
            Directory.CreateDirectory(Dir);
            LastRunCrashed = File.Exists(RunningFile);
            if (File.Exists(SessionFile))
            {
                File.Copy(SessionFile, PreviousSessionFile, overwrite: true);
            }
            File.WriteAllText(SessionFile, "");
            File.WriteAllText(RunningFile, Environment.ProcessId.ToString(System.Globalization.CultureInfo.InvariantCulture));
            if (LastRunCrashed)
            {
                // A native fail-fast leaves no exception; keep the trail that led up to it.
                File.AppendAllText(CrashFile, $"{DateTimeOffset.Now:O}\nThe previous run ended without closing normally (no exception reached the app). Its last steps:\n{Tail(PreviousSessionFile, TrailLength)}\n\n");
            }
        });
        Step($"Start {typeof(CrashLog).Assembly.GetName().Version} on {Environment.OSVersion.VersionString}");
    }

    /// <summary>Call when the app closes normally.</summary>
    public static void EndSession() => Safe(() => File.Delete(RunningFile));

    /// <summary>Records a step (screen opened, action) in memory and in session.log.</summary>
    public static void Step(string text)
    {
        var line = $"{DateTimeOffset.Now:HH:mm:ss.fff} {text}";
        lock (Gate)
        {
            Trail.Enqueue(line);
            while (Trail.Count > TrailLength)
            {
                Trail.Dequeue();
            }
        }
        Safe(() => File.AppendAllText(SessionFile, line + "\n"));
    }

    public static void Write(Exception e, string where = "")
    {
        string trail;
        lock (Gate)
        {
            trail = string.Join("\n", Trail);
        }
        Note($"{(where.Length > 0 ? where + ": " : "")}{e}\n-- last steps --\n{trail}");
        Step("CRASH " + e.GetType().Name + ": " + e.Message);
    }

    public static void Note(string text) =>
        Safe(() => File.AppendAllText(CrashFile, $"{DateTimeOffset.Now:O}\n{text}\n\n"));

    public static void OpenFolder() => Safe(() => Process.Start(new ProcessStartInfo(Dir) { UseShellExecute = true }));

    private static string Tail(string path, int lines) =>
        File.Exists(path) ? string.Join("\n", File.ReadLines(path).TakeLast(lines)) : "(none)";

    private static void Safe(Action action)
    {
        try
        {
            action();
        }
        catch (IOException)
        {
        }
        catch (UnauthorizedAccessException)
        {
        }
        catch (InvalidOperationException)
        {
        }
        catch (System.ComponentModel.Win32Exception)
        {
        }
    }
}

/// <summary>
/// The UI thread's SynchronizationContext. WinUI ends the app with a native fail-fast when an
/// exception escapes a posted callback (an <c>async void</c> handler's continuation, say), without
/// raising Application.UnhandledException, so nothing was logged. This logs it first, then lets it
/// end the app as before (state after an unknown error isn't trusted).
/// </summary>
internal sealed class LoggingSynchronizationContext(Microsoft.UI.Dispatching.DispatcherQueue queue)
    : SynchronizationContext
{
    public override void Post(SendOrPostCallback d, object? state) =>
        queue.TryEnqueue(() => Run(d, state));

    public override void Send(SendOrPostCallback d, object? state)
    {
        if (queue.HasThreadAccess)
        {
            Run(d, state);
        }
        else
        {
            using var done = new ManualResetEventSlim();
            Exception? error = null;
            queue.TryEnqueue(() =>
            {
                try
                {
                    d(state);
                }
                catch (Exception e)
                {
                    error = e;
                }
                finally
                {
                    done.Set();
                }
            });
            done.Wait();
            if (error is not null)
            {
                throw new InvalidOperationException("A UI callback failed.", error);
            }
        }
    }

    public override SynchronizationContext CreateCopy() => new LoggingSynchronizationContext(queue);

    private static void Run(SendOrPostCallback d, object? state)
    {
        try
        {
            d(state);
        }
        catch (Exception e)
        {
            CrashLog.Write(e, "UI callback");
            throw;
        }
    }
}

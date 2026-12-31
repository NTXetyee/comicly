using Comicly.Services;
using Comicly.ViewModels.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;

namespace Comicly;

/// <summary>
/// Replaces the XAML-generated Main so that a failure before the first window (for example a
/// bad resource) still ends up in %LOCALAPPDATA%\Comicly\crash.log.
/// </summary>
public static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        // Upscaler capability probe (Services/Upscaler.cs): a child process per device, no UI.
        if (args is ["--probe-upscaler", var kind, var model, var output, var gpu])
        {
            return Upscaler.RunProbeChild(kind, model, output, gpu);
        }
        // The process that upscales pages for the app (Services/UpscaleWorker.cs), no UI.
        if (args is ["--upscale-worker"])
        {
            WinRT.ComWrappersSupport.InitializeComWrappers();
            return UpscaleWorker.RunChild();
        }
        // Developer benchmark: times real pages through each model and scale (Services/Upscaler.cs).
        if (args is ["--bench-upscaler", var benchOut, .. var images])
        {
            WinRT.ComWrappersSupport.InitializeComWrappers();
            return Upscaler.RunBenchmarkAsync(benchOut, images).GetAwaiter().GetResult();
        }
        // The browser sends a tracker's answer back (Services/SignInLink.cs), no UI.
        if (args is [SignInReply.Argument, var pipe, var link])
        {
            return SignInReply.Send(pipe, link) ? 0 : 1;
        }
        // For the setup program (Services/Uninstall.cs), no UI.
        if (args is ["--close"] or ["--clean-up", ..])
        {
            WinRT.ComWrappersSupport.InitializeComWrappers();
            return Uninstall.Run(args);
        }
        CrashLog.StartSession();
        AppDomain.CurrentDomain.UnhandledException += (_, e) =>
        {
            if (e.ExceptionObject is Exception ex)
            {
                CrashLog.Write(ex, "AppDomain");
            }
        };
        // Faulted tasks nobody awaited: not fatal, but worth knowing about.
        TaskScheduler.UnobservedTaskException += (_, e) => CrashLog.Note("Unobserved task: " + e.Exception);
        try
        {
            WinRT.ComWrappersSupport.InitializeComWrappers();
            // Before XAML starts: Windows' own controls read their language then.
            AppLanguage.Apply(App.Prefs.Language);
            Application.Start(_p =>
            {
                try
                {
                    var context = new LoggingSynchronizationContext(DispatcherQueue.GetForCurrentThread());
                    SynchronizationContext.SetSynchronizationContext(context);
                    _ = new App();
                }
                catch (Exception e)
                {
                    CrashLog.Write(e);
                    throw;
                }
            });
            return 0;
        }
        catch (Exception e)
        {
            CrashLog.Write(e);
            return 1;
        }
    }
}

using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Principal;
using Microsoft.Win32;
using Microsoft.Windows.AppNotifications;

namespace Comicly.Services;

/// <summary>
/// What the setup program (windows/installer) asks of Comicly itself, without a window:
/// <list type="bullet">
/// <item><c>--close</c>: closes this copy of Comicly wherever it runs, before an update or an uninstall.</item>
/// <item><c>--clean-up</c>: closes it and takes back what it registered in Windows for notifications.</item>
/// <item><c>--clean-up --data</c>: also deletes the library, settings, sign-ins and downloads. Backups in Documents stay.</item>
/// </list>
/// The setup program runs as an administrator, who can be someone else than the reader: the reader's things are
/// then cleaned up as the user whose desktop it is.
/// </summary>
internal static class Uninstall
{
    private const string AppIds = @"Software\Classes\AppUserModelId";
    private const string Classes = @"Software\Classes\CLSID";

    /// <returns>
    /// 0 when everything went; 1 when something stayed (a file in use, say); 2 to 4 when the desktop's user is someone
    /// else and nothing of theirs could be cleaned up.
    /// </returns>
    public static int Run(string[] args)
    {
        // With the library, every copy that may have it open.
        Close(everyCopy: args.Contains("--data"));
        if (args is ["--close"])
        {
            return 0;
        }
        if (RunAsDesktopUser(args) is { } code)
        {
            return code;
        }
        var clean = Try(RemoveNotifications) & Try(() => SignInLink.Unregister()) & Try(RemoveTempFiles);
        if (args.Contains("--data"))
        {
            // Downloads first: the library knows where they are.
            clean &= Try(() => Comicly.Core.ComiclyCoreMethods.RemoveAllDownloads(App.DataDirectory));
            clean &= Try(TokenStore.DeleteAll);
            clean &= Try(RemoveData);
        }
        return clean ? 0 : 1;
    }

    private static bool Try(Action action)
    {
        try
        {
            action();
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    /// <summary>Asks every window of this copy to close, as its own close button does, and ends what is left.</summary>
    private static void Close(bool everyCopy)
    {
        var others = Process.GetProcessesByName(Path.GetFileNameWithoutExtension(Environment.ProcessPath!))
            .Where(p => p.Id != Environment.ProcessId && (everyCopy || IsThisCopy(p))).ToList();
        foreach (var p in others)
        {
            Try(() => p.CloseMainWindow());
        }
        var end = Stopwatch.StartNew();
        // The upscaling process has no window; it ends with the app.
        while (others.Any(p => !p.HasExited) && end.Elapsed < TimeSpan.FromSeconds(10))
        {
            Thread.Sleep(100);
        }
        foreach (var p in others.Where(p => !p.HasExited))
        {
            Try(() => { p.Kill(entireProcessTree: true); p.WaitForExit(5000); });
        }
    }

    private static bool IsThisCopy(Process p)
    {
        try
        {
            return string.Equals(p.MainModule?.FileName, Environment.ProcessPath, StringComparison.OrdinalIgnoreCase);
        }
        catch (Exception e) when (e is Win32Exception or InvalidOperationException)
        {
            return false;
        }
    }

    private static void RemoveNotifications()
    {
        try
        {
            AppNotificationManager.Default.UnregisterAll();
        }
        catch (Exception)
        {
            // Never registered, or Windows' part is missing; the entries below are what counts.
        }
        // <exe path with dots> names an id; the id names the class that starts the app from a notice.
        var pathKey = AppIds + "\\" + Environment.ProcessPath!.Replace('\\', '.');
        using var entry = Registry.CurrentUser.OpenSubKey(pathKey);
        if (entry?.GetValue("NotificationGUID") is string id && Guid.TryParse(id, out _))
        {
            using (var app = Registry.CurrentUser.OpenSubKey(AppIds + "\\" + id))
            {
                if (app?.GetValue("CustomActivator") is string activator && Guid.TryParse(activator, out _))
                {
                    Registry.CurrentUser.DeleteSubKeyTree(Classes + "\\" + activator, throwOnMissingSubKey: false);
                }
            }
            Registry.CurrentUser.DeleteSubKeyTree(AppIds + "\\" + id, throwOnMissingSubKey: false);
        }
        Registry.CurrentUser.DeleteSubKeyTree(pathKey, throwOnMissingSubKey: false);
    }

    private static void RemoveTempFiles()
    {
        foreach (var pattern in new[] { "comicly-upscale-*.png", "comicly-probe-*.json" })
        {
            foreach (var file in Directory.EnumerateFiles(Path.GetTempPath(), pattern))
            {
                File.Delete(file);
            }
        }
    }

    private static void RemoveData()
    {
        // The browser's processes hold on to the profile for a moment after the app has closed.
        for (var attempt = 0; Directory.Exists(App.DataDirectory); attempt++)
        {
            try
            {
                Directory.Delete(App.DataDirectory, recursive: true);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException && attempt < 20)
            {
                Thread.Sleep(500);
            }
        }
    }

    // The user whose desktop it is -----------------------------------------------------------------

    /// <summary>Runs this again as the desktop's user when that is someone else; null when it's us.</summary>
    private static int? RunAsDesktopUser(string[] args)
    {
        nint process = 0, token = 0, primary = 0, environment = 0;
        try
        {
            _ = GetWindowThreadProcessId(GetShellWindow(), out var shell);
            if (shell == 0)
            {
                return null; // Nobody has a desktop here.
            }
            if ((process = OpenProcess(QueryLimited, false, shell)) == 0
                || !OpenProcessToken(process, TokenQuery | TokenDuplicate, out token))
            {
                return 2; // Someone else's, and we may not ask whose.
            }
            using var desktop = new WindowsIdentity(token);
            using var me = WindowsIdentity.GetCurrent();
            if (desktop.User == me.User)
            {
                return null;
            }
            if (!DuplicateTokenEx(token, TokenForStart, 0, 2, 1, out primary))
            {
                return 3;
            }
            // Their folders, not the administrator's.
            _ = CreateEnvironmentBlock(out environment, primary, false);
            var startup = new StartupInfo { Size = Marshal.SizeOf<StartupInfo>() };
            var command = new System.Text.StringBuilder($"\"{Environment.ProcessPath}\" {string.Join(' ', args)}");
            if (!CreateProcessWithTokenW(primary, 1, Environment.ProcessPath!, command, UnicodeEnvironment, environment, null, ref startup, out var started))
            {
                return 4;
            }
            _ = WaitForSingleObject(started.Process, 60_000);
            var code = GetExitCodeProcess(started.Process, out var c) ? c : 1;
            CloseHandle(started.Process);
            CloseHandle(started.Thread);
            return code;
        }
        finally
        {
            if (environment != 0)
            {
                DestroyEnvironmentBlock(environment);
            }
            foreach (var h in new[] { primary, token, process })
            {
                if (h != 0)
                {
                    CloseHandle(h);
                }
            }
        }
    }

    private const uint QueryLimited = 0x1000;
    private const uint UnicodeEnvironment = 0x400;
    private const uint TokenDuplicate = 0x2;
    private const uint TokenQuery = 0x8;
    private const uint TokenForStart = 0x18b; // assign, duplicate, query, adjust default and session

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct StartupInfo
    {
        public int Size;
        public string? Reserved, Desktop, Title;
        public int X, Y, Width, Height, CharsX, CharsY, Fill, Flags;
        public short Show, Reserved2Size;
        public nint Reserved2, Input, Output, Error;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Started
    {
        public nint Process, Thread;
        public int ProcessId, ThreadId;
    }

    [DllImport("user32.dll")] private static extern nint GetShellWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(nint window, out uint process);
    [DllImport("kernel32.dll")] private static extern nint OpenProcess(uint access, bool inherit, uint id);
    [DllImport("kernel32.dll")] private static extern uint WaitForSingleObject(nint handle, uint ms);
    [DllImport("kernel32.dll")] private static extern bool GetExitCodeProcess(nint process, out int code);
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(nint handle);
    [DllImport("advapi32.dll")] private static extern bool OpenProcessToken(nint process, uint access, out nint token);
    [DllImport("advapi32.dll")] private static extern bool DuplicateTokenEx(nint token, uint access, nint attributes, int level, int type, out nint copy);

    [DllImport("userenv.dll")] private static extern bool CreateEnvironmentBlock(out nint environment, nint token, bool inherit);
    [DllImport("userenv.dll")] private static extern bool DestroyEnvironmentBlock(nint environment);

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode)]
    private static extern bool CreateProcessWithTokenW(nint token, uint logon, string app, System.Text.StringBuilder command, uint flags, nint environment, string? directory, ref StartupInfo startup, out Started started);
}

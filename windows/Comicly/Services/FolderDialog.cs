using System.Runtime.InteropServices;

namespace Comicly.Services;

/// <summary>
/// Windows' own "Select Folder" dialog, from inside the app. The WinRT picker runs in another process and answered with a bare
/// error for places without a path; this one only offers places that have one.
/// </summary>
public static class FolderDialog
{
    /// <summary>The chosen folder's path, or null when cancelled. Starts in <paramref name="start"/> when it exists.</summary>
    public static Task<string?> PickAsync(string start)
    {
        var owner = WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow);
        var done = new TaskCompletionSource<string?>();
        // The dialog blocks its thread; as the window's owned dialog it still keeps the window from being used meanwhile.
        var thread = new Thread(() =>
        {
            try
            {
                done.SetResult(Show(owner, start));
            }
            catch (COMException e)
            {
                CrashLog.Note($"Folder dialog: 0x{e.HResult:X8}");
                done.SetResult(null);
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.IsBackground = true;
        thread.Start();
        return done.Task;
    }

    private static string? Show(nint owner, string start)
    {
        var dialog = (IFileOpenDialog)new FileOpenDialog();
        dialog.GetOptions(out var options);
        dialog.SetOptions(options | PickFolders | ForceFileSystem | PathMustExist);
        var shellItem = typeof(IShellItem).GUID;
        if (Directory.Exists(start) && SHCreateItemFromParsingName(start, 0, ref shellItem, out var at) == 0)
        {
            dialog.SetFolder(at);
        }
        var answer = dialog.Show(owner);
        if (answer == Cancelled)
        {
            return null;
        }
        Marshal.ThrowExceptionForHR(answer);
        dialog.GetResult(out var item);
        item.GetDisplayName(FileSystemPath, out var path);
        return path;
    }

    private const uint PickFolders = 0x20;
    private const uint ForceFileSystem = 0x40;
    private const uint PathMustExist = 0x800;
    private const uint FileSystemPath = 0x80058000;
    private const int Cancelled = unchecked((int)0x800704C7);

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern int SHCreateItemFromParsingName(string path, nint context, ref Guid type, out IShellItem item);

    [ComImport, Guid("DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7")]
    private class FileOpenDialog;

    // Only what's used has its real signature; the rest keeps the order of the table.
    [ComImport, Guid("d57c7288-d4ad-4768-be02-9d969532d960"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IFileOpenDialog
    {
        [PreserveSig]
        int Show(nint owner);

        void SetFileTypes(uint count, nint types);

        void SetFileTypeIndex(uint index);

        void GetFileTypeIndex(out uint index);

        void Advise(nint events, out uint cookie);

        void Unadvise(uint cookie);

        void SetOptions(uint options);

        void GetOptions(out uint options);

        void SetDefaultFolder(IShellItem folder);

        void SetFolder(IShellItem folder);

        void GetFolder(out IShellItem folder);

        void GetCurrentSelection(out IShellItem item);

        void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string name);

        void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string name);

        void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string title);

        void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string text);

        void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string text);

        void GetResult(out IShellItem item);
    }

    [ComImport, Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IShellItem
    {
        void BindToHandler(nint context, ref Guid handler, ref Guid type, out nint result);

        void GetParent(out IShellItem parent);

        void GetDisplayName(uint form, [MarshalAs(UnmanagedType.LPWStr)] out string name);
    }
}

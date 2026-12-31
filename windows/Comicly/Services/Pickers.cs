using System.Runtime.InteropServices;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Foundation;
using Windows.Storage;

namespace Comicly.Services;

/// <summary>
/// Waits for one of Windows' file or folder dialogs. They fail with a bare COM error for places they can't hand over
/// (a library, This PC, a phone, a folder that just went away), which closed the app. Now it says so and counts as Cancel.
/// </summary>
public static class Pickers
{
    public static async Task<T?> OrExplainAsync<T>(this IAsyncOperation<T> dialog)
        where T : class
    {
        try
        {
            var picked = await dialog;
            // A place without a path of its own (a library, a phone) can't be read or written by name.
            if (picked is not IStorageItem { Path: "" })
            {
                return picked;
            }
        }
        catch (Exception e) when (e is COMException or UnauthorizedAccessException or IOException)
        {
            CrashLog.Note($"File dialog: {e.GetType().Name} 0x{e.HResult:X8}");
        }
        await ExplainAsync(L.T("Comicly can't use that place"), L.T("Windows didn't hand it over. Pick a normal folder on a drive, for example in Documents."));
        return null;
    }

    public static async Task ExplainAsync(string title, object text)
    {
        if (App.MainWindow.Content is not FrameworkElement { XamlRoot: { } root } content)
        {
            return;
        }
        try
        {
            await new ContentDialog
            {
                XamlRoot = root,
                Title = title,
                Content = text,
                CloseButtonText = "OK",
                RequestedTheme = content.ActualTheme,
            }.ShowAsync();
        }
        catch (COMException)
        {
            // Another dialog is open already.
        }
    }
}

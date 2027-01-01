using System.ComponentModel;
using System.Diagnostics;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>
/// Signs in to a tracker in the reader's own browser, where they may be signed in already and have their password
/// manager. A dialog waits meanwhile and closes by itself when the tracker sends the browser back
/// (<see cref="SignInLink"/>, <see cref="SignInReply"/>).
/// </summary>
internal static class TrackerSignIn
{
    /// <summary>The redirect URL (with the token or code), or null when the user cancelled.</summary>
    public static async Task<string?> ShowAsync(XamlRoot root, string trackerName, string signInUrl, Func<string, bool> isRedirect)
    {
        var pipe = SignInReply.NewPipeName();
        try
        {
            SignInLink.Register(pipe);
            return await ShowAsync(root, trackerName, signInUrl, cancel => SignInReply.WaitAsync(pipe, isRedirect, cancel));
        }
        catch (Exception e) when (e is UnauthorizedAccessException or IOException)
        {
            CrashLog.Write(e, "Tracker sign-in");
            return null;
        }
        finally
        {
            SignInLink.Unregister(pipe);
        }
    }

    /// <summary>The same with another way back from the browser (Google: <see cref="LoopbackReply"/>).</summary>
    public static async Task<string?> ShowAsync(XamlRoot root, string trackerName, string signInUrl, Func<CancellationToken, Task<string>> wait)
    {
        string? result = null;
        using var closed = new CancellationTokenSource();
        var text = new TextBlock
        {
            Text = L.F($"Sign in to {trackerName} in your browser and allow Comicly there. This closes by itself when you're done."),
            TextWrapping = TextWrapping.Wrap,
        };
        var dialog = new ContentDialog
        {
            XamlRoot = root,
            Title = L.F($"Connect {trackerName}"),
            Content = text,
            PrimaryButtonText = L.T("Open the page again"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.None,
            RequestedTheme = ((FrameworkElement)App.MainWindow.Content).ActualTheme,
        };
        AutomationProperties.SetAutomationId(dialog, "TrackerSignIn");

        void OpenPage()
        {
            try
            {
                Process.Start(new ProcessStartInfo(signInUrl) { UseShellExecute = true })?.Dispose();
            }
            catch (Exception e) when (e is Win32Exception or InvalidOperationException)
            {
                text.Text = L.T("Windows couldn't open your browser. Check which browser is the default one in Windows' settings, then open the page again.");
            }
        }

        async Task WaitAsync()
        {
            try
            {
                result = await wait(closed.Token);
                dialog.Hide();
                App.MainWindow.Activate();
                _ = SetForegroundWindow(WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
            }
            catch (OperationCanceledException)
            {
            }
            catch (Exception e)
            {
                CrashLog.Write(e, "Tracker sign-in");
                dialog.Hide();
            }
        }

        dialog.PrimaryButtonClick += (_, a) =>
        {
            a.Cancel = true;
            OpenPage();
        };
        var waiting = Task.CompletedTask;
        dialog.Opened += (_, _) =>
        {
            waiting = WaitAsync();
            OpenPage();
        };
        try
        {
            await dialog.ShowAsync();
        }
        catch (Exception e) when (e is InvalidOperationException or System.Runtime.InteropServices.COMException or UnauthorizedAccessException or IOException)
        {
            CrashLog.Write(e, "Tracker sign-in");
            return null;
        }
        finally
        {
            await closed.CancelAsync();
            await waiting;
        }
        return result;
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(nint window);
}

using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.Web.WebView2.Core;

namespace Comicly.Services;

/// <summary>
/// Signs in to a tracker in an in-app WebView2 (M3). The tracker's page sends the browser to
/// Comicly's redirect URI with the token in the fragment; the view stops there and hands the
/// whole URL to the core. Nothing is registered with Windows, and the password is typed into the
/// tracker's own page, never into Comicly.
/// </summary>
internal static class TrackerSignInWindow
{
    /// <summary>The redirect URL (with the token), or null when the user cancelled.</summary>
    public static async Task<string?> ShowAsync(XamlRoot root, string trackerName, string signInUrl, Func<string, bool> isRedirect)
    {
        string? result = null;
        var size = App.MainWindow.Bounds;
        var web = new WebView2();
        AutomationProperties.SetName(web, L.F($"Sign in to {trackerName}"));
        var body = new Grid
        {
            Width = Math.Clamp(size.Width - 160, 360, 720),
            Height = Math.Clamp(size.Height - 240, 360, 720),
        };
        body.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        body.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        body.Children.Add(new TextBlock
        {
            Text = L.F($"Sign in on {trackerName}'s own page and allow Comicly. Your password goes to {trackerName} only."),
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 0, 0, 10),
            Style = (Style)Application.Current.Resources["BodyTextBlockStyle"],
        });
        Grid.SetRow(web, 1);
        body.Children.Add(web);

        var dialog = new ContentDialog
        {
            XamlRoot = root,
            Title = L.F($"Connect {trackerName}"),
            Content = body,
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.None,
            RequestedTheme = ((FrameworkElement)App.MainWindow.Content).ActualTheme,
        };
        dialog.Resources["ContentDialogMaxWidth"] = 1000d;
        dialog.Resources["ContentDialogMaxHeight"] = 1000d;
        AutomationProperties.SetAutomationId(dialog, "TrackerSignIn");

        dialog.Opened += async (_, _) =>
        {
            if (!BrowserCheck.RuntimeInstalled)
            {
                body.Children.Remove(web);
                var missing = new TextBlock
                {
                    Text = L.T("Signing in needs the Microsoft Edge WebView2 Runtime, which isn't installed on this PC."),
                    TextWrapping = TextWrapping.Wrap,
                };
                Grid.SetRow(missing, 1);
                body.Children.Add(missing);
                return;
            }
            try
            {
                await web.EnsureCoreWebView2Async();
                var core = web.CoreWebView2!;
                core.NewWindowRequested += (_, a) =>
                {
                    a.Handled = true;
                    core.Navigate(a.Uri);
                };
                core.NavigationStarting += (_, a) =>
                {
                    if (isRedirect(a.Uri))
                    {
                        a.Cancel = true;
                        result = a.Uri;
                        dialog.Hide();
                    }
                };
                // B9 (2026-12-17): the web page keeps Esc from the dialog. Pass it back unless the page
                // used it itself (closing its own pop-up, say).
                await core.AddScriptToExecuteOnDocumentCreatedAsync(
                    "window.addEventListener('keydown', e => { if (e.key === 'Escape' && !e.defaultPrevented) chrome.webview.postMessage('comicly-escape'); });");
                core.WebMessageReceived += (_, a) =>
                {
                    if (a.TryGetWebMessageAsString() == "comicly-escape")
                    {
                        dialog.Hide();
                    }
                };
                core.Navigate(signInUrl);
            }
            catch (Exception e)
            {
                CrashLog.Write(e, "Tracker sign-in");
                dialog.Hide();
            }
        };
        try
        {
            await dialog.ShowAsync();
        }
        catch (Exception e) when (e is InvalidOperationException or System.Runtime.InteropServices.COMException)
        {
            return null;
        }
        finally
        {
            web.Close();
        }
        return result;
    }
}

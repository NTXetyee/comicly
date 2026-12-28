using System.Globalization;
using System.Text.Json;
using Comicly.ViewModels.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.Web.WebView2.Core;

namespace Comicly.Services;

/// <summary>
/// B6 in-app browser. A source call that meets a browser check (Cloudflare and the like) opens this
/// over the window at the challenged page. When a page loads without a challenge, or the user clicks
/// Done, the cookies for the URL and the browser's own user agent go back to the core, which retries
/// the call. Cookies stay in Comicly's own WebView2 profile, under the data folder.
/// </summary>
public sealed class BrowserCheck : IBrowserCheck
{
    private const string RuntimeUrl = "https://go.microsoft.com/fwlink/p/?LinkId=2124703";

    private readonly DispatcherQueue _ui;

    public BrowserCheck(DispatcherQueue ui) => _ui = ui;

    /// <summary>The WebView2 profile. Set before the first WebView2 is created (WEBVIEW2_USER_DATA_FOLDER).</summary>
    public static string ProfileFolder => Path.Combine(App.DataDirectory, "WebView2");

    // A marker that says the next browser opened should drop every cookie first (Settings › Advanced
    // clears sessions while no WebView2 is open to delete them from).
    private static string ClearMarker => Path.Combine(App.DataDirectory, "webview-clear-cookies");

    public static void UseProfileFolder() =>
        Environment.SetEnvironmentVariable("WEBVIEW2_USER_DATA_FOLDER", ProfileFolder);

    public static void ClearCookiesOnNextOpen()
    {
        try
        {
            File.WriteAllText(ClearMarker, "");
        }
        catch (IOException)
        {
        }
    }

    public static bool RuntimeInstalled
    {
        get
        {
            try
            {
                return !string.IsNullOrEmpty(CoreWebView2Environment.GetAvailableBrowserVersionString());
            }
            catch (Exception)
            {
                return false;
            }
        }
    }

    public Task<WebSessionData?> RunAsync(string url)
    {
        var done = new TaskCompletionSource<WebSessionData?>(TaskCreationOptions.RunContinuationsAsynchronously);
        if (!_ui.TryEnqueue(async () =>
        {
            try
            {
                done.TrySetResult(await ShowAsync(url));
            }
            catch (Exception e)
            {
                CrashLog.Write(e);
                done.TrySetResult(null);
            }
        }))
        {
            done.TrySetResult(null);
        }
        return done.Task;
    }

    private static async Task<WebSessionData?> ShowAsync(string url)
    {
        var root = App.MainWindow.Content.XamlRoot;
        if (root is null)
        {
            return null;
        }
        var host = ChallengeGate.HostOf(url);
        WebSessionData? result = null;
        var size = root.Size;

        var banner = new InfoBar
        {
            IsOpen = true,
            IsClosable = false,
            Severity = InfoBarSeverity.Informational,
            Title = $"{host} asks for a quick browser check",
            Message = "Complete it and Comicly continues by itself. The cookies are only used for this site.",
        };
        var address = new TextBlock
        {
            Text = host,
            Style = (Style)Application.Current.Resources["CaptionTextBlockStyle"],
            Foreground = (Microsoft.UI.Xaml.Media.Brush)Application.Current.Resources["TextFillColorSecondaryBrush"],
            VerticalAlignment = VerticalAlignment.Center,
        };
        address.TextTrimming = TextTrimming.CharacterEllipsis;
        // As in a browser: Reload first, then the address.
        var addressRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, Margin = new Thickness(0, 6, 0, 4) };
        addressRow.Children.Add(new FontIcon { Glyph = "", FontSize = 12 });
        addressRow.Children.Add(address);

        var web = new WebView2();
        AutomationProperties.SetName(web, $"Browser check for {host}");
        AutomationProperties.SetAutomationId(web, "BrowserCheckView");

        var body = new Grid
        {
            Width = Math.Clamp(size.Width - 160, 360, 900),
            Height = Math.Clamp(size.Height - 260, 300, 640),
        };
        body.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        body.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        body.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        body.Children.Add(banner);
        Grid.SetRow(addressRow, 1);
        body.Children.Add(addressRow);
        Grid.SetRow(web, 2);
        body.Children.Add(web);

        var reload = new Button
        {
            Content = new FontIcon { Glyph = "", FontSize = 14 },
            Style = (Style)Application.Current.Resources["SubtleIconButtonStyle"],
        };
        AutomationProperties.SetName(reload, "Reload");
        ToolTipService.SetToolTip(reload, "Reload");
        addressRow.Children.Insert(0, reload);

        var dialog = new ContentDialog
        {
            XamlRoot = root,
            Title = host,
            Content = body,
            PrimaryButtonText = "Done",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.None,
            RequestedTheme = ((FrameworkElement)App.MainWindow.Content).ActualTheme,
        };
        // ContentDialog caps its size at 548 × 756 by default.
        dialog.Resources["ContentDialogMaxWidth"] = 1000d;
        dialog.Resources["ContentDialogMaxHeight"] = 1000d;
        AutomationProperties.SetAutomationId(dialog, "BrowserCheck");

        var closing = false;
        async Task<bool> CaptureAsync()
        {
            if (web.CoreWebView2 is not { } core)
            {
                return false;
            }
            var cookies = await core.CookieManager.GetCookiesAsync(url);
            var agent = JsonSerializer.Deserialize<string>(await core.ExecuteScriptAsync("navigator.userAgent"));
            result = new WebSessionData(cookies.Select(ToSetCookie).ToList(), agent);
            return true;
        }

        // Whether the page in front is Cloudflare's check; its title is in the browser's language.
        var mitigated = false;
        var frontPageTried = false;
        // Closes by itself once the site is there; whether the session works is the core's call on the retry.
        web.NavigationCompleted += async (_, e) =>
        {
            // An error status counts as "not successful", so only a page without an answer is left out.
            if (closing || e.HttpStatusCode == 0 || web.CoreWebView2 is not { } core)
            {
                return;
            }
            switch (CheckPages.Judge(e.HttpStatusCode, core.DocumentTitle ?? "", mitigated))
            {
                case CheckPage.Check:
                    return;
                case CheckPage.NotAPage:
                    if (!frontPageTried && CheckPages.FrontPage(url) is { } front)
                    {
                        frontPageTried = true;
                        core.Navigate(front);
                    }
                    return;
            }
            closing = true;
            if (await CaptureAsync())
            {
                dialog.Hide();
            }
            else
            {
                closing = false;
            }
        };
        reload.Click += (_, _) => web.CoreWebView2?.Reload();
        dialog.PrimaryButtonClick += async (_, e) =>
        {
            var deferral = e.GetDeferral();
            closing = true;
            if (!await CaptureAsync())
            {
                e.Cancel = true;
                closing = false;
            }
            deferral.Complete();
        };
        dialog.Opened += async (_, _) =>
        {
            if (!RuntimeInstalled)
            {
                ShowRuntimeMissing(body, web);
                dialog.IsPrimaryButtonEnabled = false;
                return;
            }
            try
            {
                await web.EnsureCoreWebView2Async();
                var core = web.CoreWebView2!;
                if (File.Exists(ClearMarker))
                {
                    core.CookieManager.DeleteAllCookies();
                    File.Delete(ClearMarker);
                }
                // The check opens in this pane; pop-ups and new windows too.
                core.NewWindowRequested += (_, a) =>
                {
                    a.Handled = true;
                    core.Navigate(a.Uri);
                };
                core.WebResourceResponseReceived += (_, a) =>
                {
                    if (a.Request.Uri == core.Source)
                    {
                        mitigated = a.Response.Headers.Contains("cf-mitigated")
                            && a.Response.Headers.GetHeader("cf-mitigated").Contains("challenge", StringComparison.OrdinalIgnoreCase);
                    }
                };
                core.DocumentTitleChanged += (_, _) => address.Text = $"{host} · {core.DocumentTitle}";
                core.Navigate(url);
                // The check has the keyboard, not Reload, the first button.
                web.Focus(FocusState.Programmatic);
            }
            catch (Exception e)
            {
                CrashLog.Write(e);
                ShowRuntimeMissing(body, web);
                dialog.IsPrimaryButtonEnabled = false;
            }
        };

        try
        {
            await dialog.ShowAsync();
        }
        catch (Exception e) when (e is InvalidOperationException or System.Runtime.InteropServices.COMException)
        {
            // Another dialog is open (only one ContentDialog at a time): the call fails with its message.
            return null;
        }
        finally
        {
            web.Close();
        }
        return result;
    }

    private static void ShowRuntimeMissing(Grid body, WebView2 web)
    {
        body.Children.Remove(web);
        var panel = new StackPanel { Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        panel.Children.Add(new TextBlock
        {
            Text = "The browser check needs the Microsoft Edge WebView2 Runtime, which isn't installed on this PC.",
            TextWrapping = TextWrapping.Wrap,
        });
        panel.Children.Add(new HyperlinkButton { Content = "Get the WebView2 Runtime", NavigateUri = new Uri(RuntimeUrl) });
        Grid.SetRow(panel, 2);
        body.Children.Add(panel);
    }

    // The core accepts Set-Cookie strings, so domain, path and expiry come along.
    private static string ToSetCookie(CoreWebView2Cookie c)
    {
        var s = $"{c.Name}={c.Value}; Domain={c.Domain}; Path={c.Path}";
        if (!c.IsSession && c.Expires > 0)
        {
            s += "; Expires=" + DateTimeOffset.FromUnixTimeSeconds((long)c.Expires).ToString("R", CultureInfo.InvariantCulture);
        }
        if (c.IsSecure)
        {
            s += "; Secure";
        }
        if (c.IsHttpOnly)
        {
            s += "; HttpOnly";
        }
        return s;
    }
}

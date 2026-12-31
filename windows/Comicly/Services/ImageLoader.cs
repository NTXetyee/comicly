using System.Collections.Concurrent;
using System.Net.Http;
using System.Runtime.InteropServices.WindowsRuntime;
using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Storage.Streams;

namespace Comicly.Services;

/// <summary>
/// Loads covers with the source's request headers (core image_request). WinUI's Image can't send
/// headers, so the bytes are fetched here, cached in memory, and decoded at cover size.
/// Usage: <c>services:ImageLoader.SourceId="{x:Bind SourceId}" services:ImageLoader.Url="{x:Bind CoverUrl}"</c>.
/// </summary>
public static class ImageLoader
{
    private const int MaxCached = 400;
    // Some image hosts reject requests without a User-Agent (HTTP 400). Headers from the source's
    // image_request win; otherwise the app identifies itself honestly, like the core's own requests.
    private static readonly string AppUserAgent =
        $"Comicly/{typeof(ImageLoader).Assembly.GetName().Version?.ToString(3) ?? "0"} (Windows)";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private static readonly SemaphoreSlim Gate = new(6);
    private static readonly ConcurrentDictionary<string, byte[]> Cache = new();
    private static readonly ConcurrentQueue<string> CacheOrder = new();

    public static readonly DependencyProperty SourceIdProperty = DependencyProperty.RegisterAttached(
        "SourceId", typeof(string), typeof(ImageLoader), new PropertyMetadata(null, OnChanged));

    public static readonly DependencyProperty UrlProperty = DependencyProperty.RegisterAttached(
        "Url", typeof(string), typeof(ImageLoader), new PropertyMetadata(null, OnChanged));

    /// <summary>
    /// Headers that come with the URL (reader pages carry their own, from the core's <c>pages</c>).
    /// When set, the source's image_request isn't asked and the bytes aren't kept in the cover cache.
    /// </summary>
    public static readonly DependencyProperty HeadersProperty = DependencyProperty.RegisterAttached(
        "Headers", typeof(object), typeof(ImageLoader), new PropertyMetadata(null, OnChanged));

    /// <summary>Width to decode at, in logical pixels; 0 keeps the image's own size (reader pages).</summary>
    public static readonly DependencyProperty DecodeWidthProperty = DependencyProperty.RegisterAttached(
        "DecodeWidth", typeof(int), typeof(ImageLoader), new PropertyMetadata(320));

    // Several properties change in one binding pass; only the last change loads.
    private static readonly DependencyProperty TicketProperty = DependencyProperty.RegisterAttached(
        "Ticket", typeof(int), typeof(ImageLoader), new PropertyMetadata(0));

    public static object? GetHeaders(DependencyObject o) => o.GetValue(HeadersProperty);
    public static void SetHeaders(DependencyObject o, object? v) => o.SetValue(HeadersProperty, v);
    public static int GetDecodeWidth(DependencyObject o) => (int)o.GetValue(DecodeWidthProperty);
    public static void SetDecodeWidth(DependencyObject o, int v) => o.SetValue(DecodeWidthProperty, v);

    public static string? GetSourceId(DependencyObject o) => (string?)o.GetValue(SourceIdProperty);
    public static void SetSourceId(DependencyObject o, string? v) => o.SetValue(SourceIdProperty, v);
    public static string? GetUrl(DependencyObject o) => (string?)o.GetValue(UrlProperty);
    public static void SetUrl(DependencyObject o, string? v) => o.SetValue(UrlProperty, v);

    private static void OnChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is Image image)
        {
            Load(image);
        }
    }

    /// <summary>Loads the page again, from the network (R7 "Reload page", the retry button).</summary>
    public static void Reload(Image image)
    {
        if (GetUrl(image) is { } url)
        {
            EvictPage(url);
        }
        Load(image);
    }

    // Reader pages: a sibling named PagePlaceholder holds the space until the page arrives, and one
    // named PageFailed (with a retry button) shows when it can't be loaded.
    private static void SetSibling(Image image, string name, bool visible)
    {
        if (image.Parent is Panel panel
            && panel.Children.OfType<FrameworkElement>().FirstOrDefault(c => c.Name == name) is { } sibling)
        {
            sibling.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private static async void Load(Image image)
    {
        var ticket = (int)image.GetValue(TicketProperty) + 1;
        image.SetValue(TicketProperty, ticket);
        // W26: a reader page decoded a moment ago goes back at once, at its full size. Waiting for
        // the decode let recycled strip pages shrink to the placeholder and the strip jump.
        if (GetHeaders(image) is not null && GetDecodeWidth(image) == 0 && GetUrl(image) is { } known
            && Decoded.TryGetValue(known, out var ready))
        {
            image.Source = ready;
            SetSibling(image, "PagePlaceholder", false);
            SetSibling(image, "PageFailed", false);
            return;
        }
        image.Source = null;
        if (GetHeaders(image) is not null)
        {
            SetSibling(image, "PagePlaceholder", true);
            SetSibling(image, "PageFailed", false);
        }
        await Task.Yield();
        if ((int)image.GetValue(TicketProperty) != ticket)
        {
            return;
        }
        var url = GetUrl(image);
        var sourceId = GetSourceId(image);
        var headers = GetHeaders(image) as IReadOnlyDictionary<string, string>;
        if (string.IsNullOrEmpty(url))
        {
            // A text page: nothing to wait for.
            SetSibling(image, "PagePlaceholder", false);
            return;
        }
        try
        {
            var bytes = headers is null ? await FetchAsync(sourceId, url) : await GetPageBytesAsync(url, headers);
            // The element may have been recycled for another item meanwhile.
            if ((int)image.GetValue(TicketProperty) != ticket || GetUrl(image) != url)
            {
                return;
            }
            if (bytes is null)
            {
                throw new InvalidOperationException("No image");
            }
            var bitmap = await DecodeAsync(bytes, GetDecodeWidth(image));
            if (headers is not null && GetDecodeWidth(image) == 0)
            {
                Remember(url, bitmap);
            }
            if ((int)image.GetValue(TicketProperty) == ticket && GetUrl(image) == url)
            {
                image.Source = bitmap;
                SetSibling(image, "PagePlaceholder", false);
            }
        }
        catch (Exception ex)
        {
            // A missing cover leaves the placeholder; never crash a list over it. A reader page
            // shows its failed state with a retry button.
            System.Diagnostics.Debug.WriteLine($"Image failed: {url}: {ex.Message}");
            if (headers is not null && (int)image.GetValue(TicketProperty) == ticket)
            {
                SetSibling(image, "PagePlaceholder", false);
                SetSibling(image, "PageFailed", true);
            }
        }
    }

    // Recently shown reader pages, decoded (UI thread only).
    private const int MaxDecoded = 24;
    private static readonly Dictionary<string, BitmapImage> Decoded = [];
    private static readonly LinkedList<string> DecodedOrder = new();

    private static void Remember(string url, BitmapImage bitmap)
    {
        if (Decoded.ContainsKey(url))
        {
            DecodedOrder.Remove(url);
        }
        Decoded[url] = bitmap;
        DecodedOrder.AddFirst(url);
        while (DecodedOrder.Count > MaxDecoded && DecodedOrder.Last is { } oldest)
        {
            DecodedOrder.RemoveLast();
            Decoded.Remove(oldest.Value);
        }
    }

    /// <summary>Decodes at a width in logical pixels (0 = the image's own size).</summary>
    public static async Task<BitmapImage> DecodeAsync(byte[] bytes, int decodeWidth)
    {
        var bitmap = new BitmapImage { DecodePixelWidth = decodeWidth, DecodePixelType = DecodePixelType.Logical };
        using var stream = new InMemoryRandomAccessStream();
        await stream.WriteAsync(bytes.AsBuffer());
        stream.Seek(0);
        await bitmap.SetSourceAsync(stream);
        return bitmap;
    }

    /// <summary>
    /// Decodes an image file at its own size, read straight from disk by the decoder: reading and
    /// copying an upscaled page (5–30 MB) on the UI thread held up the window (W9.2).
    /// </summary>
    public static async Task<BitmapImage> DecodeFileAsync(string path)
    {
        using var stream = await Task.Run(() => FileRandomAccessStream.OpenAsync(path, Windows.Storage.FileAccessMode.Read).AsTask());
        var bitmap = new BitmapImage();
        await bitmap.SetSourceAsync(stream);
        return bitmap;
    }

    // Reader pages -------------------------------------------------------------------------------
    // Pages are kept in memory up to a budget, so turning back, the page overview and preloading
    // don't download them again. Requests for the same page share one download.

    private const long PageBudget = 256L * 1024 * 1024;
    private static readonly object PageLock = new();
    private static readonly Dictionary<string, byte[]> Pages = [];
    private static readonly LinkedList<string> PageOrder = new();
    private static readonly Dictionary<string, Task<byte[]?>> PagesInFlight = [];
    private static readonly SemaphoreSlim PageGate = new(4);
    private static long _pageBytes;

    /// <summary>A reader page's bytes: from memory, a downloaded file (file://) or the network.</summary>
    public static Task<byte[]?> GetPageBytesAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        lock (PageLock)
        {
            if (Pages.TryGetValue(url, out var cached))
            {
                PageOrder.Remove(url);
                PageOrder.AddFirst(url);
                return Task.FromResult<byte[]?>(cached);
            }
            if (PagesInFlight.TryGetValue(url, out var running))
            {
                return running;
            }
            var task = FetchPageAsync(url, headers);
            PagesInFlight[url] = task;
            return task;
        }
    }

    /// <summary>Starts loading pages ahead (Settings › Pages to preload).</summary>
    public static void Preload(IEnumerable<(string Url, IReadOnlyDictionary<string, string> Headers)> pages)
    {
        foreach (var (url, headers) in pages)
        {
            _ = GetPageBytesAsync(url, headers);
        }
    }

    /// <summary>The bytes of a page that is in memory (save / copy), or null.</summary>
    public static byte[]? CachedPage(string url)
    {
        lock (PageLock)
        {
            return Pages.GetValueOrDefault(url);
        }
    }

    public static void EvictPage(string url)
    {
        CroppedPages.Evict(url);
        if (Decoded.Remove(url))
        {
            DecodedOrder.Remove(url);
        }
        lock (PageLock)
        {
            if (Pages.Remove(url, out var bytes))
            {
                PageOrder.Remove(url);
                _pageBytes -= bytes.Length;
            }
        }
    }

    private static async Task<byte[]?> FetchPageAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        byte[]? bytes = null;
        try
        {
            // Downloaded chapters (M2): pages() gives file:// URLs with no headers.
            bytes = Uri.TryCreate(url, UriKind.Absolute, out var uri) && uri.IsFile
                ? await File.ReadAllBytesAsync(uri.LocalPath)
                : uri is not null && OwnPageAsync(uri, cover: false) is { } own ? await own
                : await FetchWithHeadersAsync(url, headers);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Page failed: {url}: {ex.Message}");
        }
        lock (PageLock)
        {
            PagesInFlight.Remove(url);
            if (bytes is not null && !Pages.ContainsKey(url))
            {
                Pages[url] = bytes;
                PageOrder.AddFirst(url);
                _pageBytes += bytes.Length;
                while (_pageBytes > PageBudget && PageOrder.Last is { } oldest)
                {
                    PageOrder.RemoveLast();
                    if (Pages.Remove(oldest.Value, out var old))
                    {
                        _pageBytes -= old.Length;
                    }
                }
            }
        }
        return bytes;
    }

    private static async Task<byte[]?> FetchWithHeadersAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        await PageGate.WaitAsync();
        try
        {
            var request = new Comicly.Core.ImageRequest(url, headers.ToDictionary(h => h.Key, h => h.Value));
            var (bytes, challenged) = await SendAsync(request, replaceUserAgent: false);
            if (challenged && await PassImageCheckAsync(url) is { } session)
            {
                // STUB (CORE_REQUESTS #17): these headers came from pages() before the check, so the new
                // session's cookies and user agent are put in here; the core should hand out fresh ones.
                (bytes, _) = await SendAsync(WithSession(request, session), replaceUserAgent: false);
            }
            else if (bytes is null && !challenged && headers.Keys.Any(k => k.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            {
                (bytes, _) = await SendAsync(request, replaceUserAgent: true);
            }
            return bytes;
        }
        finally
        {
            PageGate.Release();
        }
    }

    private static async Task<byte[]?> FetchAsync(string? sourceId, string url)
    {
        var cacheKey = $"{sourceId}|{url}";
        if (Cache.TryGetValue(cacheKey, out var cached))
        {
            return cached;
        }
        await Gate.WaitAsync();
        try
        {
            if (Cache.TryGetValue(cacheKey, out cached))
            {
                return cached;
            }
            byte[]? bytes = null;
            if (Uri.TryCreate(url, UriKind.Absolute, out var uri) && OwnPageAsync(uri, cover: true) is { } own)
            {
                bytes = await own;
                return Keep(cacheKey, bytes);
            }
            var request = sourceId is null || App.Core is null
                ? new Comicly.Core.ImageRequest(url, [])
                : await Task.Run(() => App.Core.GetImageRequest(sourceId, url));
            (bytes, _) = await SendAsync(request, replaceUserAgent: false);
            // Covers never open the browser check (it would pop up while scrolling a grid); once a page
            // check passed, image_request carries the session and they load.
            // Some image hosts turn away browser User-Agents that a source sets (redirect to an HTML
            // page). Ask once more as Comicly, keeping the source's other headers.
            if (bytes is null && request.Headers.Keys.Any(k => k.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            {
                (bytes, _) = await SendAsync(request, replaceUserAgent: true);
            }
            return bytes is null ? null : Keep(cacheKey, bytes);
        }
        finally
        {
            Gate.Release();
        }
    }

    private static byte[] Keep(string cacheKey, byte[] cover)
    {
        Cache[cacheKey] = cover;
        CacheOrder.Enqueue(cacheKey);
        while (CacheOrder.Count > MaxCached && CacheOrder.TryDequeue(out var old))
        {
            Cache.TryRemove(old, out _);
        }
        return cover;
    }

    /// <summary>A page of one of the reader's own files (the core's comicly-file: and comicly-pdf: addresses), or null for any other.</summary>
    private static Task<byte[]>? OwnPageAsync(Uri url, bool cover) => url.Scheme switch
    {
        "comicly-file" => Task.Run(() => Comicly.Core.ComiclyCoreMethods.OwnPage(url.OriginalString)),
        "comicly-pdf" => Task.Run(() => cover ? PdfPages.RenderAsync(url, 700) : PdfPages.RenderAsync(url)),
        _ => null,
    };

    // B6 for image hosts: a host whose check the user closed isn't asked again for a while.
    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, DateTime> DeclinedHosts = new();

    private static async Task<WebSessionData?> PassImageCheckAsync(string url)
    {
        var host = ChallengeGate.HostOf(url);
        if (App.Core is null || (DeclinedHosts.TryGetValue(host, out var until) && DateTime.UtcNow < until))
        {
            return null;
        }
        var session = await App.Core.PassBrowserCheckAsync(url);
        if (session is null)
        {
            DeclinedHosts[host] = DateTime.UtcNow.AddMinutes(5);
        }
        return session;
    }

    /// <summary>The request with the session's cookies (name=value parts) and user agent.</summary>
    internal static Comicly.Core.ImageRequest WithSession(Comicly.Core.ImageRequest request, WebSessionData session)
    {
        var headers = request.Headers
            .Where(h => !h.Key.Equals("Cookie", StringComparison.OrdinalIgnoreCase)
                && !(session.UserAgent is not null && h.Key.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            .ToDictionary(h => h.Key, h => h.Value);
        var cookies = session.Cookies.Select(c => c.Split(';', 2)[0].Trim()).Where(c => c.Contains('=')).ToList();
        if (cookies.Count > 0)
        {
            headers["Cookie"] = string.Join("; ", cookies);
        }
        if (session.UserAgent is not null)
        {
            headers["User-Agent"] = session.UserAgent;
        }
        return new Comicly.Core.ImageRequest(request.Url, headers);
    }

    /// <summary>Whether an answer is a browser check (Cloudflare, DDoS-Guard), as core 0.2.8 tells them apart.</summary>
    internal static bool IsChallenge(HttpResponseMessage response)
    {
        if (response.Headers.TryGetValues("cf-mitigated", out var mitigated)
            && mitigated.Any(v => v.Contains("challenge", StringComparison.OrdinalIgnoreCase)))
        {
            return true;
        }
        var status = (int)response.StatusCode;
        return status is 403 or 429 or 503
            && response.Headers.Server.ToString() is var server
            && (server.Contains("cloudflare", StringComparison.OrdinalIgnoreCase) || server.Contains("ddos-guard", StringComparison.OrdinalIgnoreCase));
    }

    /// <summary>The image bytes (null when the answer is an error or not an image) and whether it was a browser check.</summary>
    private static async Task<(byte[]? Bytes, bool Challenged)> SendAsync(Comicly.Core.ImageRequest request, bool replaceUserAgent)
    {
        using var message = new HttpRequestMessage(HttpMethod.Get, request.Url);
        foreach (var (name, value) in request.Headers)
        {
            if (!(replaceUserAgent && name.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            {
                message.Headers.TryAddWithoutValidation(name, value);
            }
        }
        if (!message.Headers.Contains("User-Agent"))
        {
            message.Headers.TryAddWithoutValidation("User-Agent", AppUserAgent);
        }
        using var response = await Http.SendAsync(message);
        if (!response.IsSuccessStatusCode)
        {
            System.Diagnostics.Debug.WriteLine($"Image {(int)response.StatusCode}: {request.Url}");
            return (null, IsChallenge(response));
        }
        var bytes = await response.Content.ReadAsByteArrayAsync();
        if (!LooksLikeImage(bytes))
        {
            System.Diagnostics.Debug.WriteLine($"Image not an image ({response.Content.Headers.ContentType}): {request.Url}");
            return (null, false);
        }
        return (bytes, false);
    }

    /// <summary>JPEG, PNG, GIF, WebP, BMP or AVIF/HEIF by their first bytes (hosts sometimes send HTML with 200).</summary>
    internal static bool LooksLikeImage(ReadOnlySpan<byte> b) =>
        b.Length >= 12 && (
            (b[0] == 0xFF && b[1] == 0xD8) ||
            (b[0] == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) ||
            (b[0] == 0x47 && b[1] == 0x49 && b[2] == 0x46) ||
            (b[0] == 0x52 && b[1] == 0x49 && b[2] == 0x46 && b[3] == 0x46 && b[8] == 0x57 && b[9] == 0x45 && b[10] == 0x42 && b[11] == 0x50) ||
            (b[0] == 0x42 && b[1] == 0x4D) ||
            (b[4] == 0x66 && b[5] == 0x74 && b[6] == 0x79 && b[7] == 0x70));
}

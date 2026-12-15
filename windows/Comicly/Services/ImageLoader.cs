using System.Collections.Concurrent;
using System.Net.Http;
using System.Runtime.InteropServices.WindowsRuntime;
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

    private static async void OnChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is not Image image)
        {
            return;
        }
        var ticket = (int)image.GetValue(TicketProperty) + 1;
        image.SetValue(TicketProperty, ticket);
        image.Source = null;
        if (image.Parent is Panel owner
            && owner.Children.OfType<FrameworkElement>().FirstOrDefault(c => c.Name == "PagePlaceholder") is { } waiting
            && GetHeaders(image) is not null)
        {
            waiting.Visibility = Visibility.Visible;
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
            return;
        }
        try
        {
            // Downloaded chapters (M2): pages() gives file:// URLs with no headers.
            var bytes = Uri.TryCreate(url, UriKind.Absolute, out var uri) && uri.IsFile
                ? await File.ReadAllBytesAsync(uri.LocalPath)
                : headers is null ? await FetchAsync(sourceId, url) : await FetchWithHeadersAsync(url, headers);
            // The element may have been recycled for another item meanwhile.
            if (bytes is null || GetUrl(image) != url)
            {
                return;
            }
            var bitmap = new BitmapImage { DecodePixelWidth = GetDecodeWidth(image), DecodePixelType = DecodePixelType.Logical };
            using var stream = new InMemoryRandomAccessStream();
            await stream.WriteAsync(bytes.AsBuffer());
            stream.Seek(0);
            await bitmap.SetSourceAsync(stream);
            if (GetUrl(image) == url)
            {
                image.Source = bitmap;
                // Reader: a sibling named PagePlaceholder holds the space until the page arrives.
                if (image.Parent is Panel panel
                    && panel.Children.OfType<FrameworkElement>().FirstOrDefault(c => c.Name == "PagePlaceholder") is { } placeholder)
                {
                    placeholder.Visibility = Visibility.Collapsed;
                }
            }
        }
        catch (Exception ex)
        {
            // A missing cover leaves the placeholder; never crash a list over it.
            System.Diagnostics.Debug.WriteLine($"Image failed: {url}: {ex.Message}");
        }
    }

    private static async Task<byte[]?> FetchWithHeadersAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        await Gate.WaitAsync();
        try
        {
            var request = new Comicly.Core.ImageRequest(url, headers.ToDictionary(h => h.Key, h => h.Value));
            var bytes = await SendAsync(request, replaceUserAgent: false);
            if (bytes is null && headers.Keys.Any(k => k.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            {
                bytes = await SendAsync(request, replaceUserAgent: true);
            }
            return bytes;
        }
        finally
        {
            Gate.Release();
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
            var request = sourceId is null || App.Core is null
                ? new Comicly.Core.ImageRequest(url, [])
                : await Task.Run(() => App.Core.GetImageRequest(sourceId, url));
            var bytes = await SendAsync(request, replaceUserAgent: false);
            // Some image hosts turn away browser User-Agents that a source sets (redirect to an HTML
            // page). Ask once more as Comicly, keeping the source's other headers.
            if (bytes is null && request.Headers.Keys.Any(k => k.Equals("User-Agent", StringComparison.OrdinalIgnoreCase)))
            {
                bytes = await SendAsync(request, replaceUserAgent: true);
            }
            if (bytes is null)
            {
                return null;
            }
            Cache[cacheKey] = bytes;
            CacheOrder.Enqueue(cacheKey);
            while (CacheOrder.Count > MaxCached && CacheOrder.TryDequeue(out var old))
            {
                Cache.TryRemove(old, out _);
            }
            return bytes;
        }
        finally
        {
            Gate.Release();
        }
    }

    /// <summary>The image bytes, or null when the answer is an error or not an image.</summary>
    private static async Task<byte[]?> SendAsync(Comicly.Core.ImageRequest request, bool replaceUserAgent)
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
            return null;
        }
        var bytes = await response.Content.ReadAsByteArrayAsync();
        if (!LooksLikeImage(bytes))
        {
            System.Diagnostics.Debug.WriteLine($"Image not an image ({response.Content.Headers.ContentType}): {request.Url}");
            return null;
        }
        return bytes;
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

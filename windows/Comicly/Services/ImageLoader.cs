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
        var url = GetUrl(image);
        var sourceId = GetSourceId(image);
        image.Source = null;
        if (string.IsNullOrEmpty(url))
        {
            return;
        }
        try
        {
            var bytes = await FetchAsync(sourceId, url);
            // The element may have been recycled for another item meanwhile.
            if (bytes is null || GetUrl(image) != url)
            {
                return;
            }
            var bitmap = new BitmapImage { DecodePixelWidth = 320, DecodePixelType = DecodePixelType.Logical };
            using var stream = new InMemoryRandomAccessStream();
            await stream.WriteAsync(bytes.AsBuffer());
            stream.Seek(0);
            await bitmap.SetSourceAsync(stream);
            if (GetUrl(image) == url)
            {
                image.Source = bitmap;
            }
        }
        catch (Exception ex)
        {
            // A missing cover leaves the placeholder; never crash a list over it.
            System.Diagnostics.Debug.WriteLine($"Image failed: {url}: {ex.Message}");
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
            using var message = new HttpRequestMessage(HttpMethod.Get, request.Url);
            foreach (var (name, value) in request.Headers)
            {
                message.Headers.TryAddWithoutValidation(name, value);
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
}

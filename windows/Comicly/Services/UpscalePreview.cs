using System.Runtime.InteropServices.WindowsRuntime;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace Comicly.Services;

/// <summary>
/// STUB until the upscaler lands (design chapter 5: animevideov3 via Windows ML, Anime4K via
/// Direct3D compute, scheduled by the core). This only enlarges a page with high-quality
/// interpolation, so the reader's upscaling UI (R3, the chip, R7, R8, hold for original) can be
/// built and tried. The UI calls it a preview. Replace the body of <see cref="UpscaleAsync"/> with
/// the real pipeline; callers stay the same.
/// </summary>
public static class UpscalePreview
{
    private const int MaxCached = 12;
    private static readonly Dictionary<string, BitmapImage> Cache = [];
    private static readonly Queue<string> Order = new();

    /// <summary>The page at <paramref name="scale"/>×, or null when it can't be decoded.</summary>
    public static async Task<BitmapImage?> UpscaleAsync(byte[] bytes, string url, string model, int scale)
    {
        var key = $"{model}|{scale}|{url}";
        if (Cache.TryGetValue(key, out var cached))
        {
            return cached;
        }
        try
        {
            using var input = new InMemoryRandomAccessStream();
            await input.WriteAsync(bytes.AsBuffer());
            input.Seek(0);
            var decoder = await BitmapDecoder.CreateAsync(input);
            // Keep within what a texture can hold.
            var factor = Math.Min(scale, 16384.0 / Math.Max(decoder.PixelWidth, decoder.PixelHeight));
            var transform = new BitmapTransform
            {
                ScaledWidth = (uint)(decoder.PixelWidth * factor),
                ScaledHeight = (uint)(decoder.PixelHeight * factor),
                InterpolationMode = BitmapInterpolationMode.Fant,
            };
            var pixels = await decoder.GetPixelDataAsync(
                BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied, transform,
                ExifOrientationMode.RespectExifOrientation, ColorManagementMode.DoNotColorManage);
            using var output = new InMemoryRandomAccessStream();
            var encoder = await BitmapEncoder.CreateAsync(BitmapEncoder.PngEncoderId, output);
            encoder.SetPixelData(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied,
                transform.ScaledWidth, transform.ScaledHeight, 96, 96, pixels.DetachPixelData());
            await encoder.FlushAsync();
            output.Seek(0);
            var bitmap = new BitmapImage();
            await bitmap.SetSourceAsync(output);
            Cache[key] = bitmap;
            Order.Enqueue(key);
            while (Order.Count > MaxCached && Order.TryDequeue(out var old))
            {
                Cache.Remove(old);
            }
            return bitmap;
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Upscale preview failed: {ex.Message}");
            return null;
        }
    }

    public static void Forget(string url)
    {
        foreach (var key in Cache.Keys.Where(k => k.EndsWith("|" + url, StringComparison.Ordinal)).ToList())
        {
            Cache.Remove(key);
        }
    }
}

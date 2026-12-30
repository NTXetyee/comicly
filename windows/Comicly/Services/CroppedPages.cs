using System.Buffers.Binary;
using System.Runtime.InteropServices.WindowsRuntime;
using Comicly.Core;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace Comicly.Services;

/// <summary>
/// "Crop borders": reader pages without their empty margins. The core says where those end; the cut page is a bitmap
/// in memory that everything after it (the strip, the paged modes, upscaling) takes for the page. Files, "Save page"
/// and "Copy" keep the whole page.
/// </summary>
internal static class CroppedPages
{
    /// <param name="Bytes">The page to show: cut, or the file itself when there was nothing to cut.</param>
    /// <param name="Width">The whole page's size, before the cut.</param>
    public sealed record Page(byte[] Bytes, int Width, int Height, PageCrop Shown)
    {
        public bool IsWide => Width > Height;
    }

    private const long Budget = 160L * 1024 * 1024;
    private static readonly object Lock = new();
    private static readonly Dictionary<string, Task<Page?>> Pages = [];
    private static readonly LinkedList<string> Order = new();

    /// <summary>Null when the page couldn't be loaded.</summary>
    public static Task<Page?> GetAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        lock (Lock)
        {
            if (Pages.TryGetValue(url, out var known))
            {
                Order.Remove(url);
                Order.AddFirst(url);
                return known;
            }
            Order.AddFirst(url);
            return Pages[url] = LoadAsync(url, headers);
        }
    }

    /// <summary>What was cut from a page that has been shown, or null.</summary>
    public static Page? Known(string? url)
    {
        lock (Lock)
        {
            return url is not null && Pages.TryGetValue(url, out var page) && page.IsCompletedSuccessfully ? page.Result : null;
        }
    }

    public static void Evict(string url)
    {
        lock (Lock)
        {
            Pages.Remove(url);
            Order.Remove(url);
        }
    }

    private static async Task<Page?> LoadAsync(string url, IReadOnlyDictionary<string, string> headers)
    {
        Page? page = null;
        if (await ImageLoader.GetPageBytesAsync(url, headers) is { } bytes)
        {
            page = await Task.Run(() => CutAsync(bytes));
        }
        lock (Lock)
        {
            if (page is null)
            {
                Pages.Remove(url); // The next try asks again.
                Order.Remove(url);
            }
            var total = Pages.Values.Where(p => p.IsCompletedSuccessfully).Sum(p => (long)(p.Result?.Bytes.Length ?? 0)) + (page?.Bytes.Length ?? 0);
            while (total > Budget && Order.Last is { } last && last.Value != url)
            {
                Order.RemoveLast();
                if (Pages.Remove(last.Value, out var old) && old.IsCompletedSuccessfully)
                {
                    total -= old.Result?.Bytes.Length ?? 0;
                }
            }
        }
        return page;
    }

    private static async Task<Page> CutAsync(byte[] file)
    {
        try
        {
            using var input = new InMemoryRandomAccessStream();
            await input.WriteAsync(file.AsBuffer());
            input.Seek(0);
            var decoder = await BitmapDecoder.CreateAsync(input);
            var (width, height) = ((int)decoder.OrientedPixelWidth, (int)decoder.OrientedPixelHeight);
            var whole = new Page(file, width, height, new PageCrop(0, 0, (uint)width, (uint)height));
            if (decoder.FrameCount > 1)
            {
                return whole; // Something that moves.
            }
            var data = await decoder.GetPixelDataAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore, new BitmapTransform(),
                ExifOrientationMode.RespectExifOrientation, ColorManagementMode.DoNotColorManage);
            var pixels = data.DetachPixelData();
            return ComiclyCoreMethods.PageCrop(Gray(pixels), (uint)width, (uint)height) is { } cut
                ? new Page(Bitmap(pixels, width, cut), width, height, cut)
                : whole;
        }
        catch (Exception e) when (e is not OutOfMemoryException)
        {
            // A format only the page view can read: it shows as it is.
            return new Page(file, 0, 0, new PageCrop(0, 0, 0, 0));
        }
    }

    private static byte[] Gray(byte[] bgra)
    {
        var gray = new byte[bgra.Length / 4];
        for (int i = 0, p = 0; i < gray.Length; i++, p += 4)
        {
            gray[i] = (byte)((bgra[p] * 29 + bgra[p + 1] * 150 + bgra[p + 2] * 77) >> 8);
        }
        return gray;
    }

    /// <summary>An uncompressed BMP: packing it would take longer than reading the page.</summary>
    private static byte[] Bitmap(byte[] bgra, int width, PageCrop cut)
    {
        const int Header = 54;
        var (w, h) = ((int)(cut.Right - cut.Left), (int)(cut.Bottom - cut.Top));
        var file = new byte[Header + w * h * 4];
        var head = file.AsSpan(0, Header);
        (head[0], head[1]) = ((byte)'B', (byte)'M');
        BinaryPrimitives.WriteInt32LittleEndian(head[2..], file.Length);
        BinaryPrimitives.WriteInt32LittleEndian(head[10..], Header);
        BinaryPrimitives.WriteInt32LittleEndian(head[14..], 40);
        BinaryPrimitives.WriteInt32LittleEndian(head[18..], w);
        BinaryPrimitives.WriteInt32LittleEndian(head[22..], -h); // The first row is the top one.
        BinaryPrimitives.WriteInt16LittleEndian(head[26..], 1);
        BinaryPrimitives.WriteInt16LittleEndian(head[28..], 32);
        for (var y = 0; y < h; y++)
        {
            var from = (((int)cut.Top + y) * width + (int)cut.Left) * 4;
            System.Buffer.BlockCopy(bgra, from, file, Header + y * w * 4, w * 4);
        }
        return file;
    }
}

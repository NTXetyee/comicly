using System.Runtime.InteropServices.WindowsRuntime;
using Comicly.Core;
using Windows.Data.Pdf;
using Windows.Storage;
using Windows.Storage.Streams;

namespace Comicly.Services;

/// <summary>PDFs, drawn by Windows: the core asks how many pages there are, the reader for one page at a time.</summary>
internal sealed class PdfPages : PdfReader
{
    /// <summary>Tall enough for a page over the whole height of a 4K screen.</summary>
    private const double Height = 2400;
    private const double MaxWidth = 3000;

    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static readonly Timer Forget = new(_ => Close());
    private static (string Path, PdfDocument Document)? _open;

    public uint PageCount(string path)
    {
        try
        {
            return Task.Run(() => OpenAsync(path)).GetAwaiter().GetResult().PageCount;
        }
        catch (Exception)
        {
            return 0; // Damaged, or it needs a password.
        }
    }

    /// <summary>One page as a PNG; the url is the core's, <c>comicly-pdf:///path?page=n</c>.</summary>
    public static async Task<byte[]> RenderAsync(Uri url, double height = Height)
    {
        var path = Uri.UnescapeDataString(url.AbsolutePath[1..]);
        var number = uint.Parse(url.Query["?page=".Length..], System.Globalization.CultureInfo.InvariantCulture);
        await Gate.WaitAsync();
        try
        {
            if (_open?.Path != path)
            {
                _open = (path, await OpenAsync(path));
            }
            // An open document holds on to its file; the reader may want to move it.
            Forget.Change(TimeSpan.FromSeconds(20), Timeout.InfiniteTimeSpan);
            using var page = _open.Value.Document.GetPage(number);
            var scale = Math.Min(height / page.Size.Height, MaxWidth / page.Size.Width);
            using var stream = new InMemoryRandomAccessStream();
            await page.RenderToStreamAsync(stream, new PdfPageRenderOptions
            {
                DestinationWidth = (uint)Math.Max(1, Math.Round(page.Size.Width * scale)),
                DestinationHeight = (uint)Math.Max(1, Math.Round(page.Size.Height * scale)),
            });
            var bytes = new byte[stream.Size];
            stream.Seek(0);
            await stream.ReadAsync(bytes.AsBuffer(), (uint)bytes.Length, InputStreamOptions.None);
            return bytes;
        }
        finally
        {
            Gate.Release();
        }
    }

    private static async Task<PdfDocument> OpenAsync(string path) =>
        await PdfDocument.LoadFromFileAsync(await StorageFile.GetFileFromPathAsync(path));

    private static void Close()
    {
        if (Gate.Wait(0))
        {
            _open = null;
            Gate.Release();
            GC.Collect(); // The document has no way to be closed.
        }
        else
        {
            Forget.Change(TimeSpan.FromSeconds(20), Timeout.InfiniteTimeSpan);
        }
    }
}

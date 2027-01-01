using Comicly.Core;

namespace Comicly.Services;

/// <summary>
/// Live upscaling for the reader (design 5, live pipeline): the page on screen first, then the
/// pages ahead in the order the core gives; results go to the core's disk cache and come back
/// through <see cref="PageReady"/>. One page runs at a time; a new schedule drops pages that
/// haven't started.
/// </summary>
public sealed class LiveUpscaler : IDisposable
{
    public sealed record Job(string Url, IReadOnlyDictionary<string, string> Headers, UpscaleKey Key, int SkipTallerThan);

    private readonly List<Job> _queue = [];
    private readonly HashSet<string> _skipped = [];
    private CancellationTokenSource _cts = new();
    private Job? _running;
    private Job? _delivered;
    private bool _pumping;
    private bool _disposed;

    /// <summary>Url and the upscaled file; raised on the UI thread.</summary>
    public event Action<string, string>? PageReady;

    /// <summary>The long strip: a page's pixels, some time before its file. On the UI thread; the listener disposes them.</summary>
    public Action<string, SharedPixels>? PagePixels { get; set; }

    /// <summary>A page that was found too tall (or failed) and is shown as it is.</summary>
    public bool WasSkipped(string url, UpscaleKey key) => _skipped.Contains(Id(url, key));

    /// <summary>The upscaled file if the core has it already.</summary>
    public static async Task<string?> CachedAsync(UpscaleKey key)
    {
        try
        {
            return await App.Core.UpscaleCachedAsync(key);
        }
        catch (Exception)
        {
            return null;
        }
    }

    /// <summary>Replaces what's waiting with <paramref name="jobs"/> (in order); keeps a running page that's still wanted.</summary>
    public void Schedule(IEnumerable<Job> jobs)
    {
        if (_disposed)
        {
            return;
        }
        var wanted = jobs.Where(j => !_skipped.Contains(Id(j.Url, j.Key))).ToList();
        _queue.Clear();
        _queue.AddRange(wanted.Where(j => _running is null || Id(j.Url, j.Key) != Id(_running.Url, _running.Key)));
        // Shown already: only its file is still to come, for the next time.
        if (_running is { } r && r != _delivered && !wanted.Any(j => Id(j.Url, j.Key) == Id(r.Url, r.Key)))
        {
            _cts.Cancel();
            _cts = new CancellationTokenSource();
        }
        if (!_pumping)
        {
            _ = PumpAsync();
        }
    }

    public void Clear() => Schedule([]);

    private async Task PumpAsync()
    {
        _pumping = true;
        try
        {
            while (!_disposed && _queue.Count > 0 && Upscaler.Available)
            {
                var job = _queue[0];
                _queue.RemoveAt(0);
                _running = job;
                var ct = _cts.Token;
                try
                {
                    var path = await CachedAsync(job.Key);
                    if (path is null)
                    {
                        if (await (job.Key.Cropped ? CroppedAsync(job) : ImageLoader.GetPageBytesAsync(job.Url, job.Headers)) is not { } bytes)
                        {
                            continue;
                        }
                        InputLog.Write($"upscale start page {job.Key.Page}");
                        var (outcome, file) = await Upscaler.UpscalePageAsync(bytes, job.Key.Model, (int)job.Key.Scale, job.SkipTallerThan, ct, PixelsFor(job, ct));
                        if (outcome != Upscaler.Outcome.Done || file is null)
                        {
                            if (outcome is Upscaler.Outcome.Skipped or Upscaler.Outcome.Failed)
                            {
                                _skipped.Add(Id(job.Url, job.Key));
                            }
                            continue;
                        }
                        path = await App.Core.UpscaleStoreFileAsync(job.Key, file);
                    }
                    if (!_disposed && !ct.IsCancellationRequested)
                    {
                        PageReady?.Invoke(job.Url, path);
                    }
                }
                catch (OperationCanceledException)
                {
                }
                catch (Exception e)
                {
                    CrashLog.Note("Upscaling a page failed: " + e.Message);
                }
                finally
                {
                    _running = null;
                }
            }
        }
        finally
        {
            _pumping = false;
        }
    }

    private static async Task<byte[]?> CroppedAsync(Job job) => (await CroppedPages.GetAsync(job.Url, job.Headers))?.Bytes;

    private Action<SharedPixels>? PixelsFor(Job job, CancellationToken ct)
    {
        if (PagePixels is null || SynchronizationContext.Current is not { } ui)
        {
            return null;
        }
        return pixels => ui.Post(_ =>
        {
            if (PagePixels is { } show && !_disposed && !ct.IsCancellationRequested)
            {
                _delivered = job;
                show(job.Url, pixels);
            }
            else
            {
                pixels.Dispose();
            }
        }, null);
    }

    private static string Id(string url, UpscaleKey key) => $"{url}|{key.Model}|{key.Scale}|{key.Cropped}";

    public void Dispose()
    {
        _disposed = true;
        _queue.Clear();
        _cts.Cancel();
    }
}

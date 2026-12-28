using System.Diagnostics;
using Comicly.Core;

namespace Comicly.Services;

/// <summary>
/// W9.2: upscaling runs in a second Comicly process (<c>--upscale-worker</c>), one page at a time. In the
/// app's own process its memory use made WinUI ask for full garbage collections, which stopped the
/// window for 20 ms and more, about once a page, while the strip was scrolling. It also keeps a
/// graphics driver that fails hard from ending the app. The process starts with the first page,
/// ends after a minute without one, and ends by itself when the app does (its input closes). It hands a
/// page's pixels over in shared memory as soon as they exist, then makes the PNG for the cache.
/// </summary>
internal static class UpscaleWorker
{
    private const byte RunPage = 1;
    private const byte CancelPage = 2;
    private const byte PixelsReady = 1;
    private const byte PageDone = 2;
    private static readonly TimeSpan IdleTime = TimeSpan.FromMinutes(1);

    /// <param name="Device">Where animevideov3 runs.</param>
    /// <param name="Gpu">The GPU to use, by name; empty for the fastest.</param>
    /// <param name="Software">Anime4K may use Windows' software renderer (the developer switch).</param>
    public sealed record Job(byte[] Image, UpscaleModel Model, UpscaleDevice Device, string Gpu, bool Software, int Scale, int SkipTallerThan);

    /// <param name="DeviceFailed">The model or the driver failed, not the image.</param>
    /// <param name="File">The upscaled PNG, in the temp folder; the caller moves or deletes it.</param>
    public sealed record Result(Upscaler.Outcome Outcome, bool DeviceFailed, string? File);

    // The app's side ----------------------------------------------------------------------------

    private static readonly object WriteLock = new();
    private static readonly SemaphoreSlim OnePage = new(1, 1);
    private static readonly Timer Idle = new(_ => StopIfIdle());
    private static Process? _process;
    private static BinaryWriter? _to;
    private static BinaryReader? _from;
    private static int _lastId;

    /// <param name="pixels">Gets the upscaled page before its PNG exists, on another thread, and disposes it.</param>
    public static async Task<Result> RunAsync(Job job, Action<SharedPixels>? pixels, CancellationToken ct)
    {
        await OnePage.WaitAsync(ct);
        try
        {
            Idle.Change(Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
            var id = ++_lastId;
            var file = Path.Combine(Path.GetTempPath(), $"comicly-upscale-{Environment.ProcessId}-{id}.png");
            var result = await Task.Run(() => Exchange(id, job, file, pixels, ct), CancellationToken.None);
            if (result.File is null || ct.IsCancellationRequested)
            {
                Delete(file);
            }
            ct.ThrowIfCancellationRequested();
            return result;
        }
        finally
        {
            Idle.Change(IdleTime, Timeout.InfiniteTimeSpan);
            OnePage.Release();
        }
    }

    private static Result Exchange(int id, Job job, string file, Action<SharedPixels>? pixels, CancellationToken ct)
    {
        try
        {
            Start();
            var to = _to!;
            lock (WriteLock)
            {
                to.Write(RunPage);
                to.Write(id);
                to.Write((int)job.Model);
                to.Write((int)job.Device);
                to.Write(job.Gpu);
                to.Write(job.Software);
                to.Write(job.Scale);
                to.Write(job.SkipTallerThan);
                to.Write(file);
                to.Write(pixels is not null);
                to.Write(job.Image.Length);
                to.Write(job.Image);
                to.Flush();
            }
            // The worker drops the page before its next tile and answers as usual.
            using var cancel = ct.Register(() => Task.Run(() => Cancel(to, id)));
            while (_from!.ReadByte() == PixelsReady)
            {
                var (name, width, height) = (_from.ReadString(), _from.ReadInt32(), _from.ReadInt32());
                if (SharedPixels.Open(name, width, height) is { } page)
                {
                    pixels!(page);
                }
            }
            var outcome = (Upscaler.Outcome)_from.ReadByte();
            var deviceFailed = _from.ReadBoolean();
            return new Result(outcome, deviceFailed, outcome == Upscaler.Outcome.Done ? file : null);
        }
        catch (Exception e) when (e is IOException or System.ComponentModel.Win32Exception or InvalidOperationException)
        {
            CrashLog.Note("The upscaling process stopped: " + e.Message);
            Stop();
            return new Result(Upscaler.Outcome.Failed, DeviceFailed: true, null);
        }
    }

    private static void Cancel(BinaryWriter to, int id)
    {
        try
        {
            lock (WriteLock)
            {
                to.Write(CancelPage);
                to.Write(id);
                to.Flush();
            }
        }
        catch (Exception e) when (e is IOException or ObjectDisposedException)
        {
            // It has ended; the page fails on its own.
        }
    }

    private static void Start()
    {
        if (_process is { HasExited: false })
        {
            return;
        }
        Stop();
        var start = new ProcessStartInfo(Environment.ProcessPath!)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
        };
        start.ArgumentList.Add("--upscale-worker");
        _process = Process.Start(start)!;
        _to = new BinaryWriter(new BufferedStream(_process.StandardInput.BaseStream));
        _from = new BinaryReader(_process.StandardOutput.BaseStream);
        try
        {
            // Copying tiles and packing the PNG use every core: the window and scrolling go first.
            _process.PriorityClass = ProcessPriorityClass.BelowNormal;
        }
        catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException)
        {
        }
    }

    private static void StopIfIdle()
    {
        if (OnePage.Wait(0))
        {
            try
            {
                Stop();
            }
            finally
            {
                OnePage.Release();
            }
        }
    }

    private static void Stop()
    {
        if (_process is not { } process)
        {
            return;
        }
        _process = null;
        try
        {
            if (!process.HasExited)
            {
                process.Kill();
            }
        }
        catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException)
        {
        }
        process.Dispose();
    }

    private static void Delete(string file)
    {
        try
        {
            File.Delete(file);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
        }
    }

    // The worker's side ---------------------------------------------------------------------------

    public static int RunChild()
    {
        using var from = new BinaryReader(Console.OpenStandardInput());
        using var to = new BinaryWriter(Console.OpenStandardOutput());
        Console.SetOut(TextWriter.Null); // Only answers may go to the app.
        using var pages = new System.Collections.Concurrent.BlockingCollection<(Job Job, string File, bool Pixels, CancellationTokenSource Cts)>();
        new Thread(() => ReadRequests(from, pages)) { IsBackground = true }.Start();
        // Kept until the next page, long after the app has opened them.
        SharedPixels? shared = null;
        var count = 0;
        foreach (var (job, file, wantsPixels, cts) in pages.GetConsumingEnumerable())
        {
            void Share(byte[] page, int width, int height)
            {
                shared?.Dispose();
                shared = SharedPixels.Create($"Local\\comicly-upscaled-{Environment.ProcessId}-{++count}", page, width, height);
                to.Write(PixelsReady);
                to.Write(shared.Name);
                to.Write(width);
                to.Write(height);
                to.Flush();
            }
            var outcome = Upscaler.Outcome.Failed;
            var failures = Upscaler.FailedTiles;
            try
            {
                (outcome, var png) = Upscaler.UpscaleHereAsync(job, cts.Token, wantsPixels ? Share : null).GetAwaiter().GetResult();
                if (png is not null)
                {
                    File.WriteAllBytes(file, png);
                }
            }
            catch (OperationCanceledException)
            {
                // The app has moved on and doesn't look at the outcome.
            }
            catch (Exception e)
            {
                outcome = Upscaler.Outcome.Failed;
                Debug.WriteLine("Upscale worker: " + e.Message);
            }
            to.Write(PageDone);
            to.Write((byte)outcome);
            to.Write(Upscaler.FailedTiles > failures);
            to.Flush();
            if (pages.Count == 0)
            {
                // A page takes 100 MB and more of buffers. Nothing here minds the wait: give them back.
                GC.Collect(GC.MaxGeneration, GCCollectionMode.Aggressive, blocking: true, compacting: true);
            }
        }
        return 0;
    }

    private static void ReadRequests(BinaryReader from, System.Collections.Concurrent.BlockingCollection<(Job, string, bool, CancellationTokenSource)> pages)
    {
        var (current, cts) = (0, new CancellationTokenSource());
        try
        {
            while (true)
            {
                if (from.ReadByte() == CancelPage)
                {
                    if (from.ReadInt32() == current)
                    {
                        cts.Cancel();
                    }
                    continue;
                }
                current = from.ReadInt32();
                cts = new CancellationTokenSource();
                var (model, device, gpu, software) = ((UpscaleModel)from.ReadInt32(), (UpscaleDevice)from.ReadInt32(), from.ReadString(), from.ReadBoolean());
                var (scale, skip, file) = (from.ReadInt32(), from.ReadInt32(), from.ReadString());
                var pixels = from.ReadBoolean();
                var image = from.ReadBytes(from.ReadInt32());
                pages.Add((new Job(image, model, device, gpu, software, scale, skip), file, pixels, cts));
            }
        }
        catch (IOException)
        {
            // The app closed or ended.
            Environment.Exit(0);
        }
    }
}

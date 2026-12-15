using System.Collections.Concurrent;
using Comicly.ViewModels.Services;

namespace Comicly.Tests;

/// <summary>
/// Runs a test body on one thread with its own SynchronizationContext, the way view models run
/// on the WinUI dispatcher in the app. Core events posted through <see cref="IUiDispatcher"/>
/// are queued onto the same thread.
/// </summary>
internal static class UiThread
{
    public static void Run(Func<CoreHost, Task> body) => Run(d => CoreHost.OpenInMemory(d), body);

    public static void Run(Func<IUiDispatcher, CoreHost> open, Func<CoreHost, Task> body)
    {
        var previous = SynchronizationContext.Current;
        var context = new PumpContext();
        SynchronizationContext.SetSynchronizationContext(context);
        try
        {
            using var core = open(new ContextDispatcher(context));
            var task = body(core);
            task.ContinueWith(_ => context.Complete(), TaskScheduler.Default);
            context.RunLoop();
            task.GetAwaiter().GetResult();
        }
        finally
        {
            SynchronizationContext.SetSynchronizationContext(previous);
        }
    }

    private sealed class ContextDispatcher(SynchronizationContext context) : IUiDispatcher
    {
        public void Post(Action action) => context.Post(_ => action(), null);
    }

    private sealed class PumpContext : SynchronizationContext
    {
        private readonly BlockingCollection<(SendOrPostCallback Callback, object? State)> _queue = [];

        public override void Post(SendOrPostCallback d, object? state)
        {
            try
            {
                _queue.Add((d, state));
            }
            catch (InvalidOperationException)
            {
                // Test finished; late events are dropped.
            }
        }

        public void Complete() => _queue.CompleteAdding();

        public void RunLoop()
        {
            foreach (var (callback, state) in _queue.GetConsumingEnumerable())
            {
                callback(state);
            }
        }
    }
}

internal static class UiThreadDisk
{
    public static void Run(string dataDir, Func<CoreHost, Task> body) =>
        UiThread.Run(d => CoreHost.Open(dataDir, d), body);
}

using Comicly.ViewModels.Services;
using Microsoft.UI.Dispatching;

namespace Comicly.Services;

/// <summary>Posts core events onto the WinUI UI thread.</summary>
public sealed class DispatcherQueueUiDispatcher(DispatcherQueue queue) : IUiDispatcher
{
    public void Post(Action action)
    {
        if (queue.HasThreadAccess)
        {
            action();
        }
        else
        {
            queue.TryEnqueue(() =>
            {
                // An exception here would end the app with a native fail-fast and no log.
                try
                {
                    action();
                }
                catch (Exception e)
                {
                    CrashLog.Write(e, "Core event");
                    throw;
                }
            });
        }
    }
}

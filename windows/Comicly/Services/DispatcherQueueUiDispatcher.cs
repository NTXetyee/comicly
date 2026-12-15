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
            queue.TryEnqueue(() => action());
        }
    }
}

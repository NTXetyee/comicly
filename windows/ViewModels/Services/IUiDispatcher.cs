namespace Comicly.ViewModels.Services;

/// <summary>Runs work on the UI thread. The app wraps DispatcherQueue; tests run inline.</summary>
public interface IUiDispatcher
{
    void Post(Action action);
}

/// <summary>Runs actions immediately on the calling thread (tests, previews).</summary>
public sealed class InlineDispatcher : IUiDispatcher
{
    public static readonly InlineDispatcher Instance = new();

    public void Post(Action action) => action();
}

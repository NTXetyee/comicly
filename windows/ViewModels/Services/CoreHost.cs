using Comicly.Core;
using Comicly.ViewModels.Models;

namespace Comicly.ViewModels.Services;

/// <summary>
/// The app's single connection to the Rust core. Calls run off the UI thread (Task.Run, as
/// docs/core-api.md asks) and core events are re-raised on the UI thread.
/// Shared behaviour stays in the core: this class only converts types and errors.
/// </summary>
public sealed class CoreHost : IDisposable
{
    private readonly Comicly.Core.Core _core;
    private readonly IUiDispatcher _dispatcher;
    private readonly Listener _listener; // kept alive for the core's callback handle

    private CoreHost(Comicly.Core.Core core, IUiDispatcher dispatcher, string? openError)
    {
        _core = core;
        _dispatcher = dispatcher;
        OpenError = openError;
        _listener = new Listener(this);
        _core.Subscribe(_listener);
    }

    /// <summary>
    /// Opens the core with its database in <paramref name="dataDir"/>. If that fails the app
    /// still starts on an in-memory core and <see cref="OpenError"/> explains why.
    /// </summary>
    public static CoreHost Open(string dataDir, IUiDispatcher dispatcher)
    {
        try
        {
            Directory.CreateDirectory(dataDir);
            return new CoreHost(new Comicly.Core.Core(new CoreConfig(dataDir)), dispatcher, null);
        }
        catch (Exception e)
        {
            var message = e is CoreException ce ? Translate(ce).Message : e.Message;
            return new CoreHost(Comicly.Core.Core.InMemory(), dispatcher, message);
        }
    }

    public static CoreHost OpenInMemory(IUiDispatcher dispatcher) =>
        new(Comicly.Core.Core.InMemory(), dispatcher, null);

    /// <summary>Why the on-disk database couldn't be opened, or null when it was.</summary>
    public string? OpenError { get; }

    public static string CoreVersion => ComiclyCoreMethods.CoreVersion();

    public event EventHandler? FoldersChanged;
    public event EventHandler? LibraryChanged;
    public event EventHandler? SettingsChanged;

    public Task<IReadOnlyList<FolderInfo>> GetFoldersAsync() =>
        Run<IReadOnlyList<FolderInfo>>(() => _core.Folders().Select(ToFolder).ToList());

    public Task<IReadOnlyList<LibraryEntry>> GetLibraryAsync(long? folderId) =>
        Run<IReadOnlyList<LibraryEntry>>(() => _core.Library(folderId)
            .Select(i => new LibraryEntry(i.TitleId, i.Name, i.CoverUrl, i.SourceId, i.UnreadCount, i.DownloadedCount))
            .ToList());

    public Task<FolderInfo> CreateFolderAsync(string name) => Run(() => ToFolder(_core.CreateFolder(name)));

    public Task RenameFolderAsync(long id, string name) => Run(() => { _core.RenameFolder(id, name); return true; });

    public Task DeleteFolderAsync(long id) => Run(() => { _core.DeleteFolder(id); return true; });

    /// <summary>Number of titles in "All".</summary>
    public Task<uint> GetLibraryCountAsync() => Run(() => _core.LibraryCount());

    /// <summary>New order of the custom folders (every custom folder id once).</summary>
    public Task ReorderFoldersAsync(IReadOnlyList<long> customFolderIds) =>
        Run(() => { _core.ReorderFolders(customFolderIds.ToArray()); return true; });

    /// <summary>
    /// The core's settings record. Change it with <c>with { … }</c> copies so fields added by
    /// later core versions are kept (docs/core-api.md).
    /// </summary>
    public Task<AppSettings> GetSettingsAsync() => Run(() => _core.Settings());

    public Task SetSettingsAsync(AppSettings settings) => Run(() => { _core.SetSettings(settings); return true; });

    public void Dispose() => _core.Dispose();

    private static FolderInfo ToFolder(Folder f) =>
        new(f.Id, f.Name, f.Kind == FolderKind.TrackerStatus, f.StatusKey, f.TitleCount);

    private static async Task<T> Run<T>(Func<T> work)
    {
        try
        {
            return await Task.Run(work).ConfigureAwait(false);
        }
        catch (CoreException e)
        {
            throw Translate(e);
        }
    }

    internal static CoreFailure Translate(CoreException e) => e switch
    {
        CoreException.InvalidName => new(CoreFailureKind.InvalidName, "Folder names can't be empty.", e),
        CoreException.DuplicateName => new(CoreFailureKind.DuplicateName, "A folder with this name already exists.", e),
        CoreException.FolderLocked => new(CoreFailureKind.FolderLocked, "Tracker folders follow your preferred tracker, so they can't be renamed or deleted.", e),
        CoreException.FolderNotFound => new(CoreFailureKind.FolderNotFound, "This folder doesn't exist any more.", e),
        CoreException.Database => new(CoreFailureKind.Database, $"Comicly couldn't read or write its database ({e.Message}).", e),
        _ => new(CoreFailureKind.Unknown, e.Message, e),
    };

    private void Raise(CoreEvent e)
    {
        var handler = e switch
        {
            CoreEvent.FoldersChanged => FoldersChanged,
            CoreEvent.LibraryChanged => LibraryChanged,
            CoreEvent.SettingsChanged => SettingsChanged,
            _ => null,
        };
        if (handler is not null)
        {
            _dispatcher.Post(() => handler(this, EventArgs.Empty));
        }
    }

    private sealed class Listener(CoreHost host) : EventListener
    {
        public void OnEvent(CoreEvent @event) => host.Raise(@event);
    }
}

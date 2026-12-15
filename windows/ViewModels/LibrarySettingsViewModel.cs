using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

public sealed class FolderRowViewModel(FolderInfo folder)
{
    public FolderInfo Folder { get; } = folder;
    public long Id => Folder.Id;
    public string Name => Folder.Name;
    public bool IsCustom => !Folder.IsTracker;
    public bool IsTracker => Folder.IsTracker;

    public string RenameLabel => $"Rename {Name}";
    public string DeleteLabel => $"Delete {Name}";

    public string Description => IsTracker
        ? "Follows your preferred tracker"
        : Folder.TitleCount == 1 ? "1 title" : $"{Folder.TitleCount} titles";
}

/// <summary>Settings › Library (T3): create, rename and delete custom folders.</summary>
public sealed partial class LibrarySettingsViewModel : ObservableObject, IDisposable
{
    private readonly CoreHost _core;

    public LibrarySettingsViewModel(CoreHost core)
    {
        _core = core;
        _core.FoldersChanged += OnFoldersChanged;
    }

    public ObservableCollection<FolderRowViewModel> Folders { get; } = [];

    [ObservableProperty]
    public partial string Summary { get; private set; } = "";

    /// <summary>The last CoreError, translated for display; null when the last action worked.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; set; }

    public bool HasError => ErrorMessage is not null;

    public async Task LoadAsync()
    {
        try
        {
            var folders = await _core.GetFoldersAsync();
            Folders.Clear();
            foreach (var f in folders)
            {
                Folders.Add(new FolderRowViewModel(f));
            }
            var tracker = folders.Count(f => f.IsTracker);
            var custom = folders.Count - tracker;
            Summary = $"{tracker} tracker folders · {custom} custom";
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    /// <summary>Returns null on success, or the message to show.</summary>
    public Task<string?> CreateFolderAsync(string name) => Attempt(() => _core.CreateFolderAsync(name));

    public Task<string?> RenameFolderAsync(long id, string name) => Attempt(() => _core.RenameFolderAsync(id, name));

    public Task<string?> DeleteFolderAsync(long id) => Attempt(() => _core.DeleteFolderAsync(id));

    public void Dispose() => _core.FoldersChanged -= OnFoldersChanged;

    private async Task<string?> Attempt(Func<Task> action)
    {
        try
        {
            await action();
            ErrorMessage = null;
            return null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
            return e.Message;
        }
    }

    private async void OnFoldersChanged(object? sender, EventArgs e)
    {
        try
        {
            await LoadAsync();
        }
        catch (Exception)
        {
            // LoadAsync reports core errors itself.
        }
    }
}

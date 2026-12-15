using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Library page (L1, and L12 while the library is empty).</summary>
public sealed partial class LibraryViewModel : ObservableObject, IDisposable
{
    private readonly CoreHost _core;

    public LibraryViewModel(CoreHost core)
    {
        _core = core;
        _core.LibraryChanged += OnChanged;
        _core.FoldersChanged += OnChanged;
    }

    public ObservableCollection<LibraryEntry> Items { get; } = [];

    /// <summary>Null shows every title ("All").</summary>
    [ObservableProperty]
    public partial long? FolderId { get; private set; }

    [ObservableProperty]
    public partial string FolderName { get; private set; } = ShellViewModel.AllFolderName;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmptyState), nameof(ShowGrid))]
    public partial bool IsEmpty { get; private set; } = true;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmptyState), nameof(ShowGrid))]
    public partial bool IsLoading { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; private set; }

    public bool HasError => ErrorMessage is not null;

    public bool ShowEmptyState => IsEmpty;
    public bool ShowGrid => !IsEmpty;

    /// <summary>Page subtitle: the folder being shown.</summary>
    public string Subtitle => FolderId is null ? "All titles" : FolderName;

    public async Task LoadAsync(long? folderId)
    {
        FolderId = folderId;
        IsLoading = true;
        try
        {
            if (folderId is { } id)
            {
                var folder = (await _core.GetFoldersAsync()).FirstOrDefault(f => f.Id == id);
                FolderName = folder?.Name ?? ShellViewModel.AllFolderName;
            }
            else
            {
                FolderName = ShellViewModel.AllFolderName;
            }
            OnPropertyChanged(nameof(Subtitle));

            var items = await _core.GetLibraryAsync(folderId);
            Items.Clear();
            foreach (var i in items)
            {
                Items.Add(i);
            }
            IsEmpty = Items.Count == 0;
            ErrorMessage = null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
        finally
        {
            IsLoading = false;
        }
    }

    public void Dispose()
    {
        _core.LibraryChanged -= OnChanged;
        _core.FoldersChanged -= OnChanged;
    }

    private async void OnChanged(object? sender, EventArgs e)
    {
        try
        {
            await LoadAsync(FolderId);
        }
        catch (Exception)
        {
            // LoadAsync reports core errors itself.
        }
    }
}

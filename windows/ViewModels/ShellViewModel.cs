using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>A folder entry under Library in the navigation pane. <see cref="Id"/> is null for "All".</summary>
public sealed partial class NavFolderViewModel : ObservableObject
{
    public NavFolderViewModel(long? id, string name, bool isTracker, uint count)
    {
        Id = id;
        Name = name;
        IsTracker = isTracker;
        Count = count;
    }

    public long? Id { get; }
    public string Name { get; }
    public bool IsTracker { get; }
    public bool IsAll => Id is null;
    public uint Count { get; }
    public string CountText => Count.ToString(System.Globalization.CultureInfo.CurrentCulture);

    /// <summary>Narrator text, e.g. "Reading, tracker folder, 0 titles".</summary>
    public string AutomationName =>
        $"{Name}, {(IsAll ? L.T("all titles") : IsTracker ? L.T("tracker folder") : L.T("folder"))}, {L.Count(Count, "title")}";
}

/// <summary>Navigation shell: folder items under Library and the current theme settings.</summary>
public sealed partial class ShellViewModel : ObservableObject
{
    public static string AllFolderName => L.T("All");

    private readonly CoreHost _core;

    public ShellViewModel(CoreHost core)
    {
        _core = core;
        _core.FoldersChanged += async (_, _) => await RefreshFoldersAsync();
        _core.LibraryChanged += async (_, _) => await RefreshFoldersAsync();
        _core.SettingsChanged += async (_, _) =>
        {
            var showAll = Settings.ShowAllFolder;
            await RefreshSettingsAsync();
            if (showAll != Settings.ShowAllFolder)
            {
                await RefreshFoldersAsync();
            }
        };
    }

    /// <summary>"All" first (unless Settings › Library hides it), then the core's folders in its order (tracker folders, then custom A–Z).</summary>
    public ObservableCollection<NavFolderViewModel> Folders { get; } = [];

    [ObservableProperty]
    public partial AppSettings Settings { get; set; } = Defaults;

    /// <summary>Used until the core's settings are read.</summary>
    public static readonly AppSettings Defaults = new(
        Theme.System, false, 3, CoverTitle.OnCover, CoverTapAction.OpenDetails,
        // Reader enums have no binding default; these are the core's (model.rs AppSettings::default).
        PageLayout.Auto, ReaderBackground.Black, PageScaling.FitScreen, TapZones.Halves);

    public string? StartupError => _core.OpenError;

    /// <summary>The last error from reading folders or settings; null when the last read worked.</summary>
    [ObservableProperty]
    public partial string? LastError { get; private set; }

    /// <summary>Raised after <see cref="Folders"/> was rebuilt.</summary>
    public event EventHandler? FoldersRefreshed;

    public async Task LoadAsync()
    {
        await RefreshSettingsAsync();
        await RefreshFoldersAsync();
    }

    public async Task RefreshFoldersAsync()
    {
        try
        {
            var folders = await _core.GetFoldersAsync();
            var allCount = await _core.GetLibraryCountAsync();
            Folders.Clear();
            if (Settings.ShowAllFolder)
            {
                Folders.Add(new NavFolderViewModel(null, AllFolderName, false, allCount));
            }
            foreach (var f in folders)
            {
                Folders.Add(new NavFolderViewModel(f.Id, f.Name, f.IsTracker, f.TitleCount));
            }
            LastError = null;
            FoldersRefreshed?.Invoke(this, EventArgs.Empty);
        }
        catch (CoreFailure e)
        {
            // Keep the previous list.
            LastError = e.Message;
        }
    }

    public async Task RefreshSettingsAsync()
    {
        try
        {
            Settings = await _core.GetSettingsAsync();
        }
        catch (CoreFailure e)
        {
            // Keep defaults.
            LastError = e.Message;
        }
    }
}

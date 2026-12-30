using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

public sealed class FolderRowViewModel(FolderInfo folder, bool canMoveUp, bool canMoveDown)
{
    public FolderInfo Folder { get; } = folder;
    public long Id => Folder.Id;
    public string Name => Folder.Name;
    public bool IsCustom => !Folder.IsTracker;
    public bool IsTracker => Folder.IsTracker;
    public bool CanMoveUp { get; } = canMoveUp;
    public bool CanMoveDown { get; } = canMoveDown;

    public string RenameLabel => L.F($"Rename {Name}");
    public string DeleteLabel => L.F($"Delete {Name}");
    public string MoveUpLabel => L.F($"Move {Name} up");
    public string MoveDownLabel => L.F($"Move {Name} down");

    public string Description => IsTracker
        ? L.T("Follows your preferred tracker")
        : Folder.TitleCount == 1 ? L.T("1 title") : L.F($"{Folder.TitleCount} titles");
}

/// <summary>An entry of "Default folder for new titles". Id null = ask every time.</summary>
public sealed record FolderOption(long? Id, string Name)
{
    public override string ToString() => Name;
}

/// <summary>Settings › Library (T3): custom folders plus the library options stored in the core.</summary>
public sealed partial class LibrarySettingsViewModel : SettingsEditor
{
    public static string AskEveryTime => L.T("Ask every time");
    private long? _defaultFolderId;

    public LibrarySettingsViewModel(CoreHost core)
        : base(core)
    {
        Core.FoldersChanged += OnFoldersChanged;
    }

    public ObservableCollection<FolderRowViewModel> Folders { get; } = [];

    public ObservableCollection<FolderOption> DefaultFolderOptions { get; } = [new(null, AskEveryTime)];

    [ObservableProperty]
    public partial string Summary { get; private set; } = "";

    [ObservableProperty]
    public partial int DefaultFolderIndex { get; set; }

    [ObservableProperty]
    public partial bool ShowAllFolder { get; set; } = true;

    [ObservableProperty]
    public partial bool BadgeUnread { get; set; } = true;

    [ObservableProperty]
    public partial bool BadgeDownloaded { get; set; } = true;

    [ObservableProperty]
    public partial bool BadgeTrackerStatus { get; set; }

    [ObservableProperty]
    public partial bool BadgeUpscaled { get; set; }

    /// <summary>0 = Open details, 1 = Resume reading (CoverTapAction's order).</summary>
    [ObservableProperty]
    public partial int TapOnCoverIndex { get; set; }

    [ObservableProperty]
    public partial bool ResumeButton { get; set; } = true;

    [ObservableProperty]
    public partial bool RefreshOngoingOnly { get; set; } = true;

    [ObservableProperty]
    public partial bool RefreshWifiOnly { get; set; }

    [ObservableProperty]
    public partial bool RefreshOnAppOpen { get; set; }

    [ObservableProperty]
    public partial bool RefreshSkipUnstarted { get; set; }

    [ObservableProperty]
    public partial bool NotifyNewChapters { get; set; } = true;

    public override async Task LoadAsync()
    {
        await LoadFoldersAsync();
        await base.LoadAsync();
    }

    public async Task LoadFoldersAsync()
    {
        try
        {
            var folders = await Core.GetFoldersAsync();
            var custom = folders.Where(f => !f.IsTracker).ToList();
            Folders.Clear();
            foreach (var f in folders)
            {
                var i = custom.IndexOf(f);
                Folders.Add(new FolderRowViewModel(f, i > 0, i >= 0 && i < custom.Count - 1));
            }
            Summary = L.F($"{folders.Count - custom.Count} tracker folders · {custom.Count} custom");

            DefaultFolderOptions.Clear();
            DefaultFolderOptions.Add(new FolderOption(null, AskEveryTime));
            foreach (var f in folders)
            {
                DefaultFolderOptions.Add(new FolderOption(f.Id, f.Name));
            }
            SelectDefaultFolder();
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    /// <summary>Returns null on success, or the message to show.</summary>
    public Task<string?> CreateFolderAsync(string name) => Attempt(() => Core.CreateFolderAsync(name));

    public Task<string?> RenameFolderAsync(long id, string name) => Attempt(() => Core.RenameFolderAsync(id, name));

    public Task<string?> DeleteFolderAsync(long id) => Attempt(() => Core.DeleteFolderAsync(id));

    /// <summary>Moves a custom folder one place up (-1) or down (+1) among the custom folders.</summary>
    public Task<string?> MoveFolderAsync(long id, int delta)
    {
        var ids = Folders.Where(f => f.IsCustom).Select(f => f.Id).ToList();
        var i = ids.IndexOf(id);
        var j = i + delta;
        if (i < 0 || j < 0 || j >= ids.Count)
        {
            return Task.FromResult<string?>(null);
        }
        (ids[i], ids[j]) = (ids[j], ids[i]);
        return Attempt(() => Core.ReorderFoldersAsync(ids));
    }

    public override void Dispose()
    {
        base.Dispose();
        Core.FoldersChanged -= OnFoldersChanged;
    }

    protected override void OnApply(AppSettings s)
    {
        _defaultFolderId = s.DefaultFolderId;
        SelectDefaultFolder();
        ShowAllFolder = s.ShowAllFolder;
        BadgeUnread = s.BadgeUnread;
        BadgeDownloaded = s.BadgeDownloaded;
        BadgeTrackerStatus = s.BadgeTrackerStatus;
        BadgeUpscaled = s.BadgeUpscaled;
        TapOnCoverIndex = (int)s.TapOnCover;
        ResumeButton = s.ResumeButton;
        RefreshOngoingOnly = s.RefreshOngoingOnly;
        RefreshWifiOnly = s.RefreshWifiOnly;
        RefreshOnAppOpen = s.RefreshOnAppOpen;
        RefreshSkipUnstarted = s.RefreshSkipUnstarted;
        NotifyNewChapters = s.NotifyNewChapters;
    }

    partial void OnDefaultFolderIndexChanged(int value)
    {
        if (value < 0 || value >= DefaultFolderOptions.Count)
        {
            return;
        }
        var id = DefaultFolderOptions[value].Id;
        _defaultFolderId = id;
        Update(s => s with { DefaultFolderId = id });
    }

    partial void OnShowAllFolderChanged(bool value) => Update(s => s with { ShowAllFolder = value });
    partial void OnBadgeUnreadChanged(bool value) => Update(s => s with { BadgeUnread = value });
    partial void OnBadgeDownloadedChanged(bool value) => Update(s => s with { BadgeDownloaded = value });
    partial void OnBadgeTrackerStatusChanged(bool value) => Update(s => s with { BadgeTrackerStatus = value });
    partial void OnBadgeUpscaledChanged(bool value) => Update(s => s with { BadgeUpscaled = value });
    partial void OnTapOnCoverIndexChanged(int value) => Update(s => s with { TapOnCover = (CoverTapAction)Math.Clamp(value, 0, 1) });
    partial void OnResumeButtonChanged(bool value) => Update(s => s with { ResumeButton = value });
    partial void OnRefreshOngoingOnlyChanged(bool value) => Update(s => s with { RefreshOngoingOnly = value });
    partial void OnRefreshWifiOnlyChanged(bool value) => Update(s => s with { RefreshWifiOnly = value });
    partial void OnRefreshOnAppOpenChanged(bool value) => Update(s => s with { RefreshOnAppOpen = value });
    partial void OnRefreshSkipUnstartedChanged(bool value) => Update(s => s with { RefreshSkipUnstarted = value });
    partial void OnNotifyNewChaptersChanged(bool value) => Update(s => s with { NotifyNewChapters = value });

    private void SelectDefaultFolder()
    {
        var index = 0;
        for (var i = 0; i < DefaultFolderOptions.Count; i++)
        {
            if (DefaultFolderOptions[i].Id == _defaultFolderId)
            {
                index = i;
            }
        }
        // Selecting from the core's value must not write it back.
        if (DefaultFolderIndex != index)
        {
            var id = _defaultFolderId;
            DefaultFolderIndex = index;
            _defaultFolderId = id;
        }
    }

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
            await LoadFoldersAsync();
            // A deleted default folder reads back as null.
            await base.LoadAsync();
        }
        catch (Exception)
        {
            // Reported through ErrorMessage.
        }
    }
}

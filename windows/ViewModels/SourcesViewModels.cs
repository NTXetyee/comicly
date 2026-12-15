using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Base for view models that show a busy state and the last core error.</summary>
public abstract partial class CoreViewModel(CoreHost core) : ObservableObject
{
    protected CoreHost Core { get; } = core;

    [ObservableProperty]
    public partial bool IsBusy { get; protected set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; set; }

    public bool HasError => ErrorMessage is not null;

    /// <summary>Runs a core call; returns null on success or the message shown.</summary>
    protected async Task<string?> Attempt(Func<Task> action, bool busy = true)
    {
        if (busy)
        {
            IsBusy = true;
        }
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
        finally
        {
            if (busy)
            {
                IsBusy = false;
            }
        }
    }
}

// Source lists (T9) ----------------------------------------------------------------------

public sealed record SourceListRow(string Url, string Name, uint SourceCount, string? Error)
{
    public string Subtitle => $"{Url} · {(SourceCount == 1 ? "1 source" : $"{SourceCount} sources")}";
    public bool HasError => Error is not null;
    public string RemoveLabel => $"Remove {Name}";

    public static SourceListRow From(SourceList l) => new(l.Url, l.Name, l.SourceCount, l.Error);
}

/// <summary>Settings › Source Lists (T9): list, add by URL, remove, refresh.</summary>
public sealed partial class SourceListsViewModel : CoreViewModel, IDisposable
{
    public SourceListsViewModel(CoreHost core)
        : base(core)
    {
        Core.SourcesChanged += OnSourcesChanged;
    }

    public ObservableCollection<SourceListRow> Lists { get; } = [];

    [ObservableProperty]
    public partial bool IsEmpty { get; private set; }

    [ObservableProperty]
    public partial string NewUrl { get; set; } = "";

    public async Task LoadAsync() => await Attempt(async () => Fill(await Core.GetSourceListsAsync()), busy: false);

    public async Task<string?> AddAsync()
    {
        var url = NewUrl.Trim();
        if (url.Length == 0)
        {
            ErrorMessage = "Paste the address of a source list first.";
            return ErrorMessage;
        }
        var error = await Attempt(() => Core.AddSourceListAsync(url));
        if (error is null)
        {
            NewUrl = "";
            await LoadAsync();
        }
        return error;
    }

    public Task<string?> RemoveAsync(string url) => Attempt(() => Core.RemoveSourceListAsync(url));

    public Task<string?> RefreshAsync() => Attempt(async () => Fill(await Core.RefreshSourceListsAsync()));

    public void Dispose() => Core.SourcesChanged -= OnSourcesChanged;

    private void Fill(IEnumerable<SourceList> lists)
    {
        Lists.Clear();
        foreach (var l in lists)
        {
            Lists.Add(SourceListRow.From(l));
        }
        IsEmpty = Lists.Count == 0;
    }

    private async void OnSourcesChanged(object? sender, EventArgs e)
    {
        try { await LoadAsync(); } catch (Exception) { }
    }
}

// Browse (B1) ----------------------------------------------------------------------------

/// <summary>One source in Browse.</summary>
public sealed partial class SourceRowViewModel(SourceInfo info) : ObservableObject
{
    public SourceInfo Info { get; } = info;
    public string Id => Info.Id;
    public string Name => Info.Name;
    public string? IconUrl => Info.IconUrl;
    public bool Installed => Info.Installed;
    public bool UpdateAvailable => Info.Installed && Info.UpdateAvailable;
    public bool Preferred => Info.Preferred;
    public bool CanInstall => !Info.Installed;
    public bool IsNsfw => Info.ContentRating != SourceContentRating.Safe;

    public string Subtitle
    {
        get
        {
            var parts = new List<string> { LanguageName(Info.Lang), $"v{Info.Version}" };
            if (Info.ContentRating == SourceContentRating.PrimarilyNsfw)
            {
                parts.Add("18+");
            }
            else if (Info.ContentRating == SourceContentRating.ContainsNsfw)
            {
                parts.Add("Some 18+");
            }
            if (Info.Preferred)
            {
                parts.Add("Preferred");
            }
            return string.Join(" · ", parts);
        }
    }

    public string AutomationName => $"{Name}, {Subtitle}{(UpdateAvailable ? ", update available" : "")}";
    public string InstallId => "Install_" + Id;
    public string InstallLabel => $"Install {Name}";
    public string UpdateLabel => $"Update {Name}";
    public string MoreLabel => $"More options for {Name}";
    public string PreferredActionText => Preferred ? "Stop preferring this source" : "Make preferred source";

    [ObservableProperty]
    public partial bool IsWorking { get; set; }

    public static string LanguageName(string code)
    {
        if (code == "multi")
        {
            return "Multi-language";
        }
        try
        {
            return CultureInfo.GetCultureInfo(code).EnglishName;
        }
        catch (CultureNotFoundException)
        {
            return code;
        }
    }
}

/// <summary>Browse (B1): installed sources (preferred first, then the user's order) and sources from the lists.</summary>
public sealed partial class BrowseViewModel : CoreViewModel, IDisposable
{
    public BrowseViewModel(CoreHost core)
        : base(core)
    {
        Core.SourcesChanged += OnSourcesChanged;
    }

    public ObservableCollection<SourceRowViewModel> Installed { get; } = [];

    public ObservableCollection<SourceRowViewModel> Available { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmpty), nameof(HasInstalled), nameof(HasAvailable))]
    public partial int Revision { get; private set; }

    public bool HasInstalled => Installed.Count > 0;
    public bool HasAvailable => Available.Count > 0;
    public bool ShowEmpty => !HasInstalled && !HasAvailable;

    // Lists that were never fetched are fetched once per launch, so their sources show up
    // without a manual refresh.
    private static int _fetchedNewLists;

    public async Task LoadAsync() => await Attempt(async () =>
    {
        if (Interlocked.Exchange(ref _fetchedNewLists, 1) == 0
            && (await Core.GetSourceListsAsync()).Any(l => l.LastRefreshed is null))
        {
            await Core.RefreshSourceListsAsync();
        }
        var installed = await Core.GetInstalledSourcesAsync();
        var available = await Core.GetAvailableSourcesAsync();
        Installed.Clear();
        foreach (var s in installed)
        {
            Installed.Add(new SourceRowViewModel(s));
        }
        Available.Clear();
        foreach (var s in available.Where(s => !s.Installed))
        {
            Available.Add(new SourceRowViewModel(s));
        }
        Revision++;
    }, busy: false);

    public Task<string?> InstallAsync(SourceRowViewModel row) => Work(row, () => Core.InstallSourceAsync(row.Id));

    public Task<string?> UpdateAsync(SourceRowViewModel row) => Work(row, () => Core.UpdateSourceAsync(row.Id));

    /// <summary>A picked source file: its file name (for messages) and contents.</summary>
    public sealed record SourceFile(string FileName, byte[] Data);

    /// <summary>
    /// Installs several source files one after another and returns one summary, e.g.
    /// "Installed 12 sources, 1 failed: broken.aix: …". Null when <paramref name="files"/> is empty.
    /// </summary>
    public async Task<string?> InstallFilesAsync(IReadOnlyList<SourceFile> files)
    {
        if (files.Count == 0)
        {
            return null;
        }
        IsBusy = true;
        var installed = 0;
        var failures = new List<string>();
        try
        {
            foreach (var file in files)
            {
                try
                {
                    await Core.InstallSourcePackageAsync(file.Data);
                    installed++;
                }
                catch (CoreFailure e)
                {
                    failures.Add($"{file.FileName}: {e.Message}");
                }
            }
        }
        finally
        {
            IsBusy = false;
        }
        var summary = $"Installed {installed} {(installed == 1 ? "source" : "sources")}";
        if (failures.Count > 0)
        {
            summary += $", {failures.Count} failed: {string.Join("; ", failures)}";
        }
        LastInstallSummary = summary + ".";
        LastInstallHadFailures = failures.Count > 0;
        ErrorMessage = null;
        return LastInstallSummary;
    }

    /// <summary>The summary of the last <see cref="InstallFilesAsync"/> (shown in an InfoBar).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasInstallSummary))]
    public partial string? LastInstallSummary { get; set; }

    [ObservableProperty]
    public partial bool LastInstallHadFailures { get; private set; }

    public bool HasInstallSummary => LastInstallSummary is not null;

    /// <summary>Installs a picked source file (.aix). Returns the installed source's name, or throws nothing and sets ErrorMessage.</summary>
    public async Task<string?> InstallFileAsync(byte[] data)
    {
        string? name = null;
        await Attempt(async () => name = (await Core.InstallSourcePackageAsync(data)).Name);
        return name;
    }

    public Task<string?> UninstallAsync(SourceRowViewModel row) => Work(row, () => Core.UninstallSourceAsync(row.Id));

    public Task<string?> SetPreferredAsync(SourceRowViewModel row) =>
        Work(row, () => Core.SetPreferredSourceAsync(row.Preferred ? null : row.Id));

    public void Dispose() => Core.SourcesChanged -= OnSourcesChanged;

    private async Task<string?> Work(SourceRowViewModel row, Func<Task> action)
    {
        row.IsWorking = true;
        try
        {
            return await Attempt(action, busy: false);
        }
        finally
        {
            row.IsWorking = false;
        }
    }

    private async void OnSourcesChanged(object? sender, EventArgs e)
    {
        try { await LoadAsync(); } catch (Exception) { }
    }
}

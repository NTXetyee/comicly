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
    public string Subtitle => $"{Url} · {(SourceCount == 1 ? L.T("1 source") : L.F($"{SourceCount} sources"))}";
    public bool HasError => Error is not null;
    public string RemoveLabel => L.F($"Remove {Name}");

    public static SourceListRow From(SourceList l) => new(l.Url, l.Name, l.SourceCount, l.Error is { } e ? L.Core(e) : null);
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

    // B14: an error about the previous address goes away as soon as it is edited.
    partial void OnNewUrlChanged(string value) => ErrorMessage = null;

    public async Task LoadAsync() => await Attempt(async () => Fill(await Core.GetSourceListsAsync()), busy: false);

    public async Task<string?> AddAsync()
    {
        var url = NewUrl.Trim();
        if (url.Length == 0)
        {
            ErrorMessage = L.T("Paste the address of a source list first.");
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

    /// <summary>U15: what the last refresh did ("Updated 3 lists."), shown next to Refresh.</summary>
    [ObservableProperty]
    public partial string? RefreshStatus { get; private set; }

    public async Task<string?> RefreshAsync()
    {
        RefreshStatus = L.T("Refreshing…");
        var error = await Attempt(async () => Fill(await Core.RefreshSourceListsAsync()));
        var failed = Lists.Count(l => l.HasError);
        RefreshStatus = error is not null ? null
            : failed == 1 ? L.T("Updated; 1 list couldn't be read.")
            : failed > 0 ? L.F($"Updated; {failed} lists couldn't be read.")
            : Lists.Count == 1 ? L.T("Updated 1 list.") : L.F($"Updated {Lists.Count} lists.");
        return error;
    }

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
public sealed partial class SourceRowViewModel(SourceInfo info, string? listName = null, bool justInstalled = false) : ObservableObject
{
    public SourceInfo Info { get; } = info;
    /// <summary>The list the source comes from, shown when several lists are added (U19).</summary>
    public string? ListName { get; } = listName;
    /// <summary>U20: installed from the Available list just now; the row stays put, marked Installed.</summary>
    public bool JustInstalled { get; } = justInstalled;
    public bool ShowInstallButton => !JustInstalled;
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
                parts.Add(L.T("Some 18+"));
            }
            if (Info.Preferred)
            {
                parts.Add(L.T("Preferred"));
            }
            if (ListName is not null)
            {
                parts.Add(ListName);
            }
            return string.Join(" · ", parts);
        }
    }

    public string AutomationName => $"{Name}, {Subtitle}{(UpdateAvailable ? ", " + L.T("update available") : "")}";
    public string InstallId => "Install_" + Id;
    public string InstallLabel => L.F($"Install {Name}");
    public string OpenLabel => L.F($"Open {Name}");
    public string UpdateLabel => L.F($"Update {Name}");
    public string MoreLabel => L.F($"More options for {Name}");
    public string PreferredActionText => Preferred ? L.T("Stop preferring this source") : L.T("Make preferred source");

    [ObservableProperty]
    public partial bool IsWorking { get; set; }

    public static string LanguageName(string code)
    {
        if (code == "multi")
        {
            return L.T("Multi-language");
        }
        try
        {
            var language = CultureInfo.GetCultureInfo(code);
            return L.Language == "en" ? language.EnglishName : language.DisplayName;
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
    public bool HasAvailable => _available.Count > 0;
    public bool ShowEmpty => !HasInstalled && !HasAvailable;

    // U19: the lists can offer hundreds of sources; search, language and 18+ narrow them down.
    private IReadOnlyList<SourceRowViewModel> _available = [];

    [ObservableProperty]
    public partial string AvailableQuery { get; set; } = "";

    /// <summary>"All languages" first, then each language the lists offer (English names).</summary>
    [ObservableProperty]
    public partial IReadOnlyList<string> Languages { get; private set; } = [AllLanguages];

    [ObservableProperty]
    public partial int LanguageIndex { get; set; }

    [ObservableProperty]
    public partial bool ShowNsfw { get; set; } = true;

    [ObservableProperty]
    public partial string AvailableCountText { get; private set; } = "";

    public static string AllLanguages => L.T("All languages");

    partial void OnAvailableQueryChanged(string value) => ApplyFilter();
    partial void OnLanguageIndexChanged(int value) => ApplyFilter();
    partial void OnShowNsfwChanged(bool value) => ApplyFilter();

    private void ApplyFilter()
    {
        var query = AvailableQuery.Trim();
        var language = LanguageIndex > 0 && LanguageIndex < Languages.Count ? Languages[LanguageIndex] : null;
        var shown = _available.Where(r =>
            (query.Length == 0 || r.Name.Contains(query, StringComparison.InvariantCultureIgnoreCase))
            && (language is null || SourceRowViewModel.LanguageName(r.Info.Lang) == language
                || r.Info.Languages.Any(l => SourceRowViewModel.LanguageName(l) == language))
            && (ShowNsfw || !r.IsNsfw)).ToList();
        Available.Clear();
        foreach (var r in shown)
        {
            Available.Add(r);
        }
        AvailableCountText = shown.Count == _available.Count
            ? _available.Count == 1 ? L.T("1 source") : L.F($"{_available.Count} sources")
            : L.F($"{shown.Count} of {_available.Count} sources");
    }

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
        var lists = await Core.GetSourceListsAsync();
        // Name the list on each row only when there is more than one (same-named sources).
        var listNames = lists.Length > 1 ? lists.ToDictionary(l => l.Url, l => l.Name) : [];
        string? ListOf(SourceInfo s) => s.ListUrl is { } url && listNames.TryGetValue(url, out var n) ? n : null;
        Installed.Clear();
        // W10: an installed source shows under Installed straight away and leaves Available.
        foreach (var s in installed)
        {
            Installed.Add(new SourceRowViewModel(s, ListOf(s)));
        }
        _available = available
            .Where(s => !s.Installed)
            .Select(s => new SourceRowViewModel(s, ListOf(s)))
            .ToList();
        var languages = _available.SelectMany(r => r.Info.Languages.Append(r.Info.Lang))
            .Where(l => l != "multi")
            .Select(SourceRowViewModel.LanguageName)
            .Distinct()
            .Order(StringComparer.CurrentCulture)
            .ToList();
        var current = LanguageIndex > 0 && LanguageIndex < Languages.Count ? Languages[LanguageIndex] : null;
        Languages = [AllLanguages, .. languages];
        LanguageIndex = current is null ? 0 : Math.Max(0, Languages.ToList().IndexOf(current));
        ApplyFilter();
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
        var reinstalled = 0;
        var failures = new List<string>();
        try
        {
            var before = (await Core.GetInstalledSourcesAsync()).ToDictionary(s => s.Id, s => s.Version);
            foreach (var file in files)
            {
                try
                {
                    var info = await Core.InstallSourcePackageAsync(file.Data);
                    // U16: the same version again is a reinstall, not a new source.
                    if (before.TryGetValue(info.Id, out var version) && version == info.Version)
                    {
                        reinstalled++;
                    }
                    else
                    {
                        installed++;
                    }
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
        var parts = new List<string>();
        if (installed > 0 || reinstalled == 0)
        {
            parts.Add(installed == 1 ? L.T("Installed 1 source") : L.F($"Installed {installed} sources"));
        }
        if (reinstalled > 0)
        {
            var again = L.Count((uint)reinstalled, "already installed source");
            parts.Add(parts.Count == 0 ? L.F($"Reinstalled {again}") : L.F($"reinstalled {again}"));
        }
        var summary = string.Join(", ", parts);
        if (failures.Count > 0)
        {
            summary += L.F($", {failures.Count} failed: {string.Join("; ", failures)}");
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
        LastInstallSummary = null; // B17: the file-install banner is about an earlier action.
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

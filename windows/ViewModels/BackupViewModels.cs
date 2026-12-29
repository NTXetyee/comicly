using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Where opening a backup is.</summary>
public enum ImportStage
{
    /// <summary>Nothing chosen yet.</summary>
    None,
    Reading,
    /// <summary>What's in the file, before anything changes.</summary>
    Preview,
    Importing,
    Done,
}

/// <summary>
/// Opening a backup (T10): choose a file, see what's in it, import it, read what happened. The Backups page
/// and the welcome screen show the same panel. The core does all of it; this only words it.
/// </summary>
public sealed partial class ImportViewModel(CoreHost core) : CoreViewModel(core)
{
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsReading), nameof(IsPreview), nameof(IsImporting), nameof(IsDone), nameof(CanOpen))]
    public partial ImportStage Stage { get; private set; }

    public bool IsReading => Stage == ImportStage.Reading;
    public bool IsPreview => Stage == ImportStage.Preview;
    public bool IsImporting => Stage == ImportStage.Importing;
    public bool IsDone => Stage == ImportStage.Done;
    public bool CanOpen => Stage is not (ImportStage.Reading or ImportStage.Importing);

    [ObservableProperty]
    public partial string Title { get; private set; } = "";

    /// <summary>The preview's or the result's lines.</summary>
    public ObservableCollection<string> Lines { get; } = [];

    /// <summary>What didn't work, one line each.</summary>
    public ObservableCollection<string> Problems { get; } = [];

    [ObservableProperty]
    public partial bool HasProblems { get; private set; }

    /// <summary>The file is Comicly's own and has settings to take over.</summary>
    [ObservableProperty]
    public partial bool OffersSettings { get; private set; }

    [ObservableProperty]
    public partial bool UseSettings { get; set; }

    [ObservableProperty]
    public partial string ProgressText { get; private set; } = "";

    [ObservableProperty]
    public partial double Progress { get; private set; }

    /// <summary>No count yet: the file itself is going in.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanStop))]
    public partial bool IsIndeterminate { get; private set; } = true;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanStop))]
    public partial bool IsStopping { get; private set; }

    /// <summary>Only the search for sources can be stopped; adding the titles takes a moment.</summary>
    public bool CanStop => !IsIndeterminate && !IsStopping;

    private string? _path;

    public async Task OpenAsync(string path)
    {
        if (!CanOpen)
        {
            return;
        }
        Clear();
        Stage = ImportStage.Reading;
        BackupSummary? s = null;
        uint library = 0;
        var error = await Attempt(async () =>
        {
            s = await Core.ReadBackupAsync(path);
            library = await Core.GetLibraryCountAsync();
        });
        if (error is not null || s is null)
        {
            Stage = ImportStage.None;
            return;
        }
        var sources = 0;
        if (s.TitlesToMatch > 0)
        {
            await Attempt(async () => sources = (await Core.GetInstalledSourcesAsync()).Length);
        }
        _path = path;
        Title = TitleOf(s);
        foreach (var line in Describe(s, sources))
        {
            Lines.Add(line);
        }
        OffersSettings = s.HasSettings;
        // A new PC wants everything back; a library in use keeps its settings unless asked.
        UseSettings = s.HasSettings && library == 0;
        Stage = ImportStage.Preview;
    }

    public async Task ImportAsync()
    {
        if (_path is not { } path || Stage != ImportStage.Preview)
        {
            return;
        }
        Stage = ImportStage.Importing;
        IsIndeterminate = true;
        IsStopping = false;
        ProgressText = "Adding titles…";
        Core.Importing += OnProgress;
        ImportResult? r = null;
        var error = await Attempt(async () => r = await Core.ImportBackupAsync(path, OffersSettings && UseSettings));
        Core.Importing -= OnProgress;
        if (error is not null || r is null)
        {
            // Nothing went in: the preview is still true and Import can be pressed again.
            Stage = ImportStage.Preview;
            return;
        }
        Lines.Clear();
        Title = r.Cancelled ? "Imported; the search for sources was stopped" : "Imported";
        foreach (var line in Describe(r))
        {
            Lines.Add(line);
        }
        foreach (var p in r.Problems)
        {
            Problems.Add(p);
        }
        HasProblems = Problems.Count > 0;
        _path = null;
        Stage = ImportStage.Done;
    }

    public void Stop()
    {
        IsStopping = true;
        ProgressText = "Stopping…";
        Core.CancelImport();
    }

    /// <summary>Back to nothing chosen (Cancel in the preview, Close on the result).</summary>
    public void Clear()
    {
        _path = null;
        Title = "";
        Lines.Clear();
        Problems.Clear();
        HasProblems = false;
        OffersSettings = false;
        ErrorMessage = null;
        Stage = ImportStage.None;
    }

    private void OnProgress(object? sender, CoreEvent.Importing e)
    {
        if (e.Total == 0 || IsStopping)
        {
            return;
        }
        IsIndeterminate = false;
        Progress = 100.0 * e.Done / e.Total;
        ProgressText = SearchText(e);
    }

    internal static string SearchText(CoreEvent.Importing e) =>
        $"Looking for titles in your sources: {N(e.Done)} of {N(e.Total)}, {N(e.Found)} found";

    internal static string AppName(BackupApp app) => app switch
    {
        BackupApp.Mihon => "Mihon or Tachiyomi",
        BackupApp.Aidoku => "Aidoku",
        BackupApp.Paperback => "Paperback",
        _ => "Comicly",
    };

    internal static string TitleOf(BackupSummary s) =>
        s.CreatedAt is { } at
            ? $"{AppName(s.App)} backup from {DateTimeOffset.FromUnixTimeSeconds(at).LocalDateTime:D}"
            : $"{AppName(s.App)} backup";

    internal static IEnumerable<string> Describe(BackupSummary s, int installedSources)
    {
        if (s.Titles == 0)
        {
            yield return "There are no library titles in it.";
        }
        else
        {
            var known = s.Titles - s.NewTitles;
            yield return $"{Join(Count(s.Titles, "title"), Count(s.Folders, "folder"), Count(s.ReadChapters, "read chapter"))}."
                + (known == 0 ? "" : known == s.Titles ? " All of them are in your library already: only their reading is added." : $" {N(known)} of them are in your library already.");
        }
        if (s.SourceListsAdded.Length > 0)
        {
            yield return $"Adds {(s.SourceListsAdded.Length == 1 ? "the source list" : "these source lists:")} {string.Join(", ", s.SourceListsAdded)}";
        }
        if (s.SourcesAdded.Length > 0)
        {
            yield return $"Installs {Names(s.SourcesAdded)}.";
        }
        if (s.TitlesToMatch > 0)
        {
            var titles = s.TitlesToMatch == 1 ? "1 title is" : $"{N(s.TitlesToMatch)} titles are";
            yield return $"{titles} from sources you don't have here: {Names(s.SourcesMissing)}. "
                + (installedSources == 0
                    ? $"You have no sources yet, so {(s.TitlesToMatch == 1 ? "it comes" : "they come")} in marked “Needs a source”. Add sources first and Comicly looks there."
                    : s.TitlesToMatch == 1
                    ? "Comicly looks for it in the sources you have; if it isn't there, it comes in marked “Needs a source”."
                    : "Comicly looks for them in the sources you have; the rest come in marked “Needs a source”.");
        }
    }

    internal static IEnumerable<string> Describe(ImportResult r)
    {
        yield return r.Added == 0 && r.AlreadyThere == 0
            ? "There were no titles to add."
            : $"{(r.Added == 0 ? "No new titles" : Count(r.Added, "new title"))} in your library"
                + (r.AlreadyThere == 0 ? "." : $", {N(r.AlreadyThere)} {(r.AlreadyThere == 1 ? "was" : "were")} there already.");
        if (r.ChaptersRead > 0 || r.FoldersAdded > 0)
        {
            yield return $"Added {Join(r.FoldersAdded == 0 ? "" : Count(r.FoldersAdded, "folder"), r.ChaptersRead == 0 ? "" : Count(r.ChaptersRead, "read chapter"))}.";
        }
        if (r.SourcesAdded.Length > 0)
        {
            yield return $"Installed {Names(r.SourcesAdded)}.";
        }
        if (r.Matched > 0)
        {
            yield return $"{Count(r.Matched, "title")} found in your sources.";
        }
        if (r.NeedSource.Length > 0)
        {
            yield return $"{Count((uint)r.NeedSource.Length, "title")} still {(r.NeedSource.Length == 1 ? "needs" : "need")} a source.";
        }
    }

    /// <summary>At most eight names, then how many more.</summary>
    internal static string Names(IReadOnlyList<string> names) =>
        names.Count <= 8 ? string.Join(", ", names) : $"{string.Join(", ", names.Take(8))} and {N((uint)names.Count - 8)} more";

    internal static string Count(uint n, string what) => $"{N(n)} {what}{(n == 1 ? "" : "s")}";

    private static string Join(params string[] parts) => string.Join(", ", parts.Where(p => p.Length > 0));

    internal static string N(uint n) => n.ToString("N0", CultureInfo.CurrentCulture);
}

/// <summary>Settings › Backups &amp; import (T10).</summary>
public sealed partial class BackupsViewModel : CoreViewModel, IDisposable
{
    private readonly string _defaultFolder;
    private bool _loading;
    private bool _finding;

    public BackupsViewModel(CoreHost core, string defaultFolder)
        : base(core)
    {
        _defaultFolder = defaultFolder;
        Import = new ImportViewModel(core);
        Import.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(ImportViewModel.CanOpen))
            {
                OnPropertyChanged(nameof(CanFind));
                OnPropertyChanged(nameof(CanChoose));
            }
        };
        Folder = defaultFolder;
        core.LibraryChanged += OnChanged;
        core.TrackersChanged += OnChanged;
        core.SourcesChanged += OnChanged;
        core.Importing += OnImporting;
    }

    public ImportViewModel Import { get; }

    // Back up -----------------------------------------------------------------------------------

    public const string CreateHint = "Library, reading, folders, sources and settings in one file. Not downloads or sign-ins.";

    [ObservableProperty]
    public partial string CreateText { get; private set; } = CreateHint;

    public string SuggestedName => Core.BackupFileName();

    public async Task CreateAsync(string path)
    {
        if (await Attempt(() => Core.CreateBackupAsync(path)) is null)
        {
            CreateText = $"Saved to {path}";
        }
    }

    [ObservableProperty]
    public partial bool Automatic { get; set; } = true;

    [ObservableProperty]
    public partial string AutomaticText { get; private set; } = "";

    /// <summary>Why the last automatic backup failed.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasAutomaticError))]
    public partial string? AutomaticError { get; private set; }

    public bool HasAutomaticError => AutomaticError is not null && Automatic;

    [ObservableProperty]
    public partial string Folder { get; private set; }

    partial void OnAutomaticChanged(bool value)
    {
        OnPropertyChanged(nameof(HasAutomaticError));
        if (!_loading)
        {
            _ = SaveAsync(s => s with { Automatic = value });
        }
    }

    public Task SetFolderAsync(string folder) =>
        SaveAsync(s => s with { Folder = string.Equals(folder, _defaultFolder, StringComparison.OrdinalIgnoreCase) ? null : folder });

    private async Task SaveAsync(Func<BackupSettings, BackupSettings> change)
    {
        await Attempt(async () =>
        {
            var next = change(await Core.GetBackupSettingsAsync());
            await Core.SetBackupSettingsAsync(next);
            if (next.Automatic)
            {
                try
                {
                    // The new choice shows at once that it works, or why it doesn't.
                    await Core.AutomaticBackupAsync(_defaultFolder);
                }
                catch (CoreFailure)
                {
                    // Read back below, under the switch it's about.
                }
            }
        }, busy: false);
        await LoadAsync();
    }

    public async Task LoadAsync()
    {
        _sent = null;
        await Attempt(async () =>
        {
            var s = await Core.GetBackupSettingsAsync();
            _loading = true;
            Automatic = s.Automatic;
            _loading = false;
            Folder = s.Folder ?? _defaultFolder;
            AutomaticError = s.LastError;
            AutomaticText = AutomaticTextFor(s, DateTime.Now);
            OnPropertyChanged(nameof(HasAutomaticError));
        }, busy: false);
        await LoadTitlesAsync();
    }

    internal static string AutomaticTextFor(BackupSettings s, DateTime now)
    {
        const string how = "Once a day when something changed. The last 7 are kept.";
        if (!s.Automatic || s.LastAt is not { } at)
        {
            return how;
        }
        var t = DateTimeOffset.FromUnixTimeSeconds(at).LocalDateTime;
        var day = (now.Date - t.Date).Days switch { 0 => "today", 1 => "yesterday", _ => t.ToString("D", CultureInfo.CurrentCulture) };
        return $"{how} Last one: {day}, {t.ToString("t", CultureInfo.CurrentCulture)}.";
    }

    // After an import ---------------------------------------------------------------------------

    /// <summary>Titles whose source isn't installed.</summary>
    public ObservableCollection<UnsourcedRow> Unsourced { get; } = [];

    [ObservableProperty]
    public partial bool HasUnsourced { get; private set; }

    [ObservableProperty]
    public partial string UnsourcedHeader { get; private set; } = "";

    [ObservableProperty]
    public partial string UnsourcedText { get; private set; } = UnsourcedHint;

    private const string UnsourcedHint = "Comicly searches the sources you have for the same name. Or open a title and use Change source.";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanFind), nameof(CanChoose))]
    public partial bool IsFinding { get; private set; }

    /// <summary>One at a time: an import searches the sources too.</summary>
    public bool CanFind => !IsFinding && Import.CanOpen;

    public bool CanChoose => !IsFinding && Import.CanOpen;

    [ObservableProperty]
    public partial bool HasToSend { get; private set; }

    [ObservableProperty]
    public partial string SendHeader { get; private set; } = "";

    [ObservableProperty]
    public partial string SendText { get; private set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSend))]
    public partial bool IsSending { get; private set; }

    public bool CanSend => !IsSending;

    private async Task LoadTitlesAsync()
    {
        try
        {
            var titles = await Core.GetTitlesWithoutSourceAsync();
            // Rows stay where they are while nothing changed: this runs on every library change.
            if (!titles.Select(t => t.TitleId).SequenceEqual(Unsourced.Select(u => u.Title.TitleId)))
            {
                Unsourced.Clear();
                foreach (var t in titles)
                {
                    Unsourced.Add(new UnsourcedRow(t));
                }
            }
            HasUnsourced = Unsourced.Count > 0;
            UnsourcedHeader = Unsourced.Count == 1 ? "1 title needs a source" : $"{ImportViewModel.N((uint)Unsourced.Count)} titles need a source";
            var waiting = await Core.GetImportedTitlesToSendAsync();
            if (!waiting.Select(t => t.TitleId).SequenceEqual(ToSend.Select(u => u.Title.TitleId)))
            {
                ToSend.Clear();
                foreach (var t in waiting)
                {
                    ToSend.Add(new UnsourcedRow(t));
                }
            }
            var send = (uint)waiting.Length;
            HasToSend = send > 0;
            var tracker = Core.PreferredName;
            SendHeader = send == 1 ? $"1 imported title isn't up to date on {tracker}" : $"{ImportViewModel.N(send)} imported titles aren't up to date on {tracker}";
            if (!IsSending && _sent is null)
            {
                SendText = $"{tracker} hasn't been told about them. Sending adds the titles it doesn't have and raises progress; it never lowers it.";
            }
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    public async Task FindAsync()
    {
        IsFinding = _finding = true;
        UnsourcedText = "Looking for them…";
        uint found = 0;
        var error = await Attempt(async () => found = await Core.FindMissingSourcesAsync(), busy: false);
        IsFinding = _finding = false;
        await LoadTitlesAsync();
        UnsourcedText = error is not null ? UnsourcedHint
            : found == 0 ? $"None of them were found in your sources. {UnsourcedHint}"
            : $"{ImportViewModel.Count(found, "title")} found. {UnsourcedHint}";
    }

    /// <summary>Imported titles the tracker hasn't been told about.</summary>
    public ObservableCollection<UnsourcedRow> ToSend { get; } = [];

    // Set once Send ran: the card then says what happened until the page is opened again.
    private uint? _sent;

    internal static string SentText(uint sent, uint left, string tracker) =>
        (sent == 0 ? "" : $"{ImportViewModel.Count(sent, "title")} sent. ")
        + (left == 1
            ? $"Comicly isn't sure which title on {tracker} this one is: there may be several with its name, or none. Open it and choose under Tracking."
            : $"Comicly isn't sure which titles on {tracker} these are: there may be several with the same name, or none. Open each and choose under Tracking.");

    public async Task SendAsync()
    {
        IsSending = true;
        SendText = "Sending…";
        uint sent = 0;
        var error = await Attempt(async () => sent = await Core.SendImportedTitlesAsync(), busy: false);
        IsSending = false;
        _sent = error is null ? sent : null;
        await LoadTitlesAsync();
        if (_sent is not null)
        {
            SendText = SentText(sent, (uint)ToSend.Count, Core.PreferredName);
        }
    }

    private void OnImporting(object? sender, CoreEvent.Importing e)
    {
        if (_finding && e.Total > 0)
        {
            UnsourcedText = ImportViewModel.SearchText(e);
        }
    }

    private bool _pending;

    // An import raises many changes in a row: one look a moment later.
    private async void OnChanged(object? sender, EventArgs e)
    {
        if (_pending)
        {
            return;
        }
        _pending = true;
        await Task.Delay(300);
        _pending = false;
        await LoadTitlesAsync();
    }

    public void Dispose()
    {
        Core.LibraryChanged -= OnChanged;
        Core.TrackersChanged -= OnChanged;
        Core.SourcesChanged -= OnChanged;
        Core.Importing -= OnImporting;
    }
}

/// <summary>Titles imported from an app whose sources can't be installed here (the core's ids for them).</summary>
public static class AnotherApp
{
    public static bool Is(string sourceId) =>
        sourceId.StartsWith("mihon:", StringComparison.Ordinal) || sourceId.StartsWith("paperback:", StringComparison.Ordinal);
}

public sealed record UnsourcedRow(UnsourcedTitle Title)
{
    public string Name => Title.Name;

    /// <summary>"From MangaDex", or the source's id when the backup had no name for it.</summary>
    public string From => $"From {(Title.From.Length > 0 ? Title.From : Title.SourceId)}";
}

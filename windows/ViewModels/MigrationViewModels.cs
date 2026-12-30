using System.Collections.ObjectModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

/// <summary>A title on another source a library title can move to.</summary>
public sealed class MigrationRow(MigrationCandidate candidate, string sourceName)
{
    public MigrationCandidate Candidate { get; } = candidate;
    public string Title => Candidate.Title;
    public string? CoverUrl => Candidate.CoverUrl;
    public string SourceId => Candidate.SourceId;
    public string Key => Candidate.Key;
    public string SourceName { get; } = sourceName;
    public bool IsConfident => Candidate.Score >= 0.9;

    /// <summary>"Source · 97% match", or "· in library" when it's there already.</summary>
    public string Detail
    {
        get
        {
            var text = L.F($"{SourceName} · {Math.Round(Candidate.Score * 100)}% match");
            return Candidate.InLibrary is null ? text : text + L.T(" · in library");
        }
    }

    public string AutomationName => $"{LanguageLabels.Spoken(Title, SourceId, Key)}, {Detail}";
}

/// <summary>A source in the "move to" picker.</summary>
public sealed record SourceChoice(string Id, string Name)
{
    public override string ToString() => Name;
}

/// <summary>
/// Change source (M10): every other installed source is searched for the title, results filling
/// in as each source answers, best name match first. Read chapters, folders, History and the
/// tracker link move with it (core <c>migrate_title</c>).
/// </summary>
public sealed partial class ChangeSourceViewModel(CoreHost core, long titleId, string sourceId, string title) : CoreViewModel(core)
{
    private const int PerSource = 6;
    private int _search;

    public long TitleId { get; } = titleId;
    public string CurrentSourceId { get; } = sourceId;
    public string TitleName { get; } = title;

    public ObservableCollection<MigrationRow> Results { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSwitch))]
    public partial MigrationRow? Selected { get; set; }

    [ObservableProperty]
    public partial bool IsSearching { get; private set; }

    [ObservableProperty]
    public partial string StatusText { get; private set; } = "";

    [ObservableProperty]
    public partial bool KeepRead { get; set; } = true;

    [ObservableProperty]
    public partial bool KeepFolders { get; set; } = true;

    [ObservableProperty]
    public partial bool DeleteOldDownloads { get; set; }

    public bool CanSwitch => Selected is not null;

    /// <summary>Searches every other installed source; null searches the title's own name.</summary>
    public async Task SearchAsync(string? query = null)
    {
        var run = ++_search;
        Results.Clear();
        Selected = null;
        IsSearching = true;
        StatusText = L.T("Searching your other sources…");
        SourceInfo[] sources = [];
        await Attempt(async () => sources = await Core.GetInstalledSourcesAsync(), busy: false);
        var others = sources.Where(s => s.Id != CurrentSourceId).ToList();
        if (others.Count == 0)
        {
            IsSearching = false;
            StatusText = L.T("Install another source first: this title can only move to a source you have.");
            return;
        }
        var failed = new List<string>();
        var pending = others.Select(async s =>
        {
            try
            {
                var found = await Core.MigrationSearchAsync(TitleId, s.Id, query);
                if (run != _search)
                {
                    return;
                }
                foreach (var c in found.Take(PerSource))
                {
                    Insert(new MigrationRow(c, s.Name));
                }
            }
            catch (CoreFailure)
            {
                failed.Add(s.Name);
            }
        }).ToList();
        await Task.WhenAll(pending);
        if (run != _search)
        {
            return;
        }
        IsSearching = false;
        StatusText = Results.Count == 0
            ? L.T("None of your other sources found it. Try another name.")
            : Results[0].IsConfident ? L.T("Best matches first.") : L.T("No clear match: check the name before you switch.");
        if (failed.Count > 0)
        {
            StatusText += L.F($" Couldn't search {string.Join(", ", failed)}.");
        }
        Selected ??= Results.FirstOrDefault(r => r.IsConfident);
    }

    private void Insert(MigrationRow row)
    {
        var i = 0;
        while (i < Results.Count && Results[i].Candidate.Score >= row.Candidate.Score)
        {
            i++;
        }
        Results.Insert(i, row);
    }

    /// <summary>Moves the title. Returns the new title on success, null when it failed (ErrorMessage says why).</summary>
    public async Task<MigrateResult?> SwitchAsync()
    {
        if (Selected is not { } pick)
        {
            return null;
        }
        MigrateResult? result = null;
        await Attempt(async () => result = await Core.MigrateTitleAsync(
            TitleId, pick.Candidate.SourceId, pick.Candidate.Key,
            new MigrateOptions(KeepRead, KeepFolders, DeleteOldDownloads)));
        return result;
    }
}

/// <summary>
/// Moving many library titles to one source at once (core <c>migrate_titles</c>): each goes to its
/// clear name match there; the rest are listed to move one by one.
/// </summary>
public sealed partial class MoveTitlesViewModel(CoreHost core, IReadOnlyList<long> titleIds) : CoreViewModel(core)
{
    public IReadOnlyList<long> TitleIds { get; } = titleIds;

    public ObservableCollection<SourceChoice> Sources { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanMove))]
    public partial SourceChoice? Target { get; set; }

    [ObservableProperty]
    public partial bool KeepRead { get; set; } = true;

    [ObservableProperty]
    public partial bool KeepFolders { get; set; } = true;

    [ObservableProperty]
    public partial bool DeleteOldDownloads { get; set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanMove))]
    public partial bool IsMoving { get; private set; }

    [ObservableProperty]
    public partial string ProgressText { get; private set; } = "";

    [ObservableProperty]
    public partial double Progress { get; private set; }

    public bool CanMove => Target is not null && !IsMoving;

    public string Heading => TitleIds.Count == 1 ? L.T("Move 1 title to another source") : L.F($"Move {TitleIds.Count} titles to another source");

    public async Task LoadAsync()
    {
        SourceInfo[] sources = [];
        await Attempt(async () => sources = await Core.GetInstalledSourcesAsync(), busy: false);
        Sources.Clear();
        foreach (var s in sources)
        {
            Sources.Add(new SourceChoice(s.Id, s.Name));
        }
        Target ??= Sources.FirstOrDefault();
    }

    public async Task<MigrateBatchResult?> MoveAsync()
    {
        if (Target is not { } target)
        {
            return null;
        }
        IsMoving = true;
        ProgressText = L.T("Searching…");
        Progress = 0;
        // One search first, so a browser check opens now (the batch can't show it) and a source
        // that's down says so at once.
        if (await Attempt(() => Core.MigrationSearchAsync(TitleIds[0], target.Id, null)) is not null)
        {
            IsMoving = false;
            ProgressText = "";
            return null;
        }
        void OnProgress(object? sender, CoreEvent.Migrating m)
        {
            Progress = m.Total == 0 ? 0 : 100.0 * m.Done / m.Total;
            ProgressText = L.F($"{m.Done} of {m.Total} checked, {m.Moved} moved");
        }
        Core.Migrating += OnProgress;
        MigrateBatchResult? result = null;
        try
        {
            await Attempt(async () => result = await Core.MigrateTitlesAsync(
                TitleIds, target.Id, new MigrateOptions(KeepRead, KeepFolders, DeleteOldDownloads)));
        }
        finally
        {
            Core.Migrating -= OnProgress;
            IsMoving = false;
        }
        return result;
    }

    /// <summary>The summary shown when a move is done.</summary>
    public static string Describe(MigrateBatchResult r, string sourceName)
    {
        var lines = new List<string>
        {
            r.Moved == 1 ? L.F($"1 title moved to {sourceName}.") : L.F($"{r.Moved} titles moved to {sourceName}."),
        };
        if (r.Skipped > 0)
        {
            lines.Add(r.Skipped == 1 ? L.T("1 was already there.") : L.F($"{r.Skipped} were already there."));
        }
        if (r.NotFound.Length > 0)
        {
            lines.Add(L.F($"No clear match, so they stayed (use Change source… on each): {string.Join(", ", r.NotFound)}."));
        }
        if (r.Failed.Length > 0)
        {
            lines.Add(L.F($"Couldn't move: {string.Join("; ", r.Failed)}."));
        }
        return string.Join("\n\n", lines);
    }
}

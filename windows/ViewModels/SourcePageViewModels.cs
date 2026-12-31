using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

// Filters (B3) ---------------------------------------------------------------------------

/// <summary>One source filter (Aidoku model). <see cref="Value"/> is what goes to browse(), or null when unset.</summary>
public abstract partial class FilterViewModel(Filter filter) : ObservableObject
{
    public string Id { get; } = filter.Id;
    public string Title { get; } = filter.Title ?? "";
    public bool HideFromHeader { get; } = filter.HideFromHeader;

    public abstract FilterValue? Value { get; }

    /// <summary>Back to the source's defaults.</summary>
    public abstract void Reset();

    public static FilterViewModel From(Filter f) => f.Kind switch
    {
        FilterKind.Text t => new TextFilterViewModel(f, t),
        FilterKind.Sort s => new SortFilterViewModel(f, s),
        FilterKind.Check c => new CheckFilterViewModel(f, c),
        FilterKind.Select s => new SelectFilterViewModel(f, s),
        FilterKind.MultiSelect m => new MultiSelectFilterViewModel(f, m),
        FilterKind.Range r => new RangeFilterViewModel(f, r),
        FilterKind.Note n => new NoteFilterViewModel(f, n),
        _ => new NoteFilterViewModel(f, null),
    };
}

public sealed partial class TextFilterViewModel(Filter f, FilterKind.Text kind) : FilterViewModel(f)
{
    public string Placeholder { get; } = kind.Placeholder ?? "";

    [ObservableProperty]
    public partial string Text { get; set; } = "";

    public override FilterValue? Value => string.IsNullOrWhiteSpace(Text) ? null : new FilterValue.Text(Id, Text.Trim());

    public override void Reset() => Text = "";
}

public sealed partial class SortFilterViewModel : FilterViewModel
{
    private readonly FilterKind.Sort _kind;

    public SortFilterViewModel(Filter f, FilterKind.Sort kind)
        : base(f)
    {
        _kind = kind;
        Reset();
    }

    public IReadOnlyList<string> Options => _kind.Options;
    public bool CanAscend => _kind.CanAscend;

    [ObservableProperty]
    public partial int Index { get; set; }

    [ObservableProperty]
    public partial bool Ascending { get; set; }

    public override FilterValue? Value => Index < 0 ? null : new FilterValue.Sort(Id, Index, Ascending);

    public override void Reset()
    {
        Index = _kind.DefaultIndex ?? 0;
        Ascending = _kind.DefaultAscending;
    }
}

/// <summary>Check: null = not set, true = include, false = exclude (when the source allows it).</summary>
public sealed partial class CheckFilterViewModel : FilterViewModel
{
    private readonly FilterKind.Check _kind;

    public CheckFilterViewModel(Filter f, FilterKind.Check kind)
        : base(f)
    {
        _kind = kind;
        Reset();
    }

    public string Name => _kind.Name ?? Title;
    public bool CanExclude => _kind.CanExclude;

    [ObservableProperty]
    public partial bool? State { get; set; }

    public override FilterValue? Value => State switch
    {
        true => new FilterValue.Check(Id, 1),
        false when CanExclude => new FilterValue.Check(Id, 0),
        _ => null,
    };

    public override void Reset() => State = _kind.DefaultValue == true ? true : null;
}

public sealed partial class SelectFilterViewModel : FilterViewModel
{
    private readonly FilterKind.Select _kind;

    public SelectFilterViewModel(Filter f, FilterKind.Select kind)
        : base(f)
    {
        _kind = kind;
        Reset();
    }

    public IReadOnlyList<string> Options => _kind.Options;

    [ObservableProperty]
    public partial int Index { get; set; }

    public override FilterValue? Value => Index < 0 || Index >= _kind.Options.Length
        ? null
        : new FilterValue.Select(Id, _kind.Ids?[Index] ?? _kind.Options[Index]);

    public override void Reset()
    {
        var ids = _kind.Ids ?? _kind.Options;
        var i = _kind.DefaultValue is { } d ? Array.IndexOf(ids, d) : 0;
        Index = Math.Max(0, i);
    }
}

/// <summary>An option of a multi-select filter: 0 = off, 1 = include, 2 = exclude.</summary>
public sealed partial class FilterOptionViewModel(string name, string id, bool canExclude) : ObservableObject
{
    public string Name { get; } = name;
    public string Id { get; } = id;
    public bool CanExclude { get; } = canExclude;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsIncluded), nameof(IsExcluded), nameof(AutomationName))]
    public partial int State { get; set; }

    public bool IsIncluded => State == 1;
    public bool IsExcluded => State == 2;
    public string AutomationName => $"{Name}, {(State switch { 1 => L.T("included"), 2 => L.T("excluded"), _ => L.T("off") })}";

    /// <summary>Click cycles off → include → exclude (if allowed) → off.</summary>
    public void Cycle() => State = State switch { 0 => 1, 1 when CanExclude => 2, _ => 0 };
}

public sealed partial class MultiSelectFilterViewModel : FilterViewModel
{
    private readonly FilterKind.MultiSelect _kind;

    public MultiSelectFilterViewModel(Filter f, FilterKind.MultiSelect kind)
        : base(f)
    {
        _kind = kind;
        for (var i = 0; i < kind.Options.Length; i++)
        {
            Options.Add(new FilterOptionViewModel(kind.Options[i], kind.Ids?[i] ?? kind.Options[i], kind.CanExclude));
        }
        Reset();
    }

    public ObservableCollection<FilterOptionViewModel> Options { get; } = [];

    public override FilterValue? Value
    {
        get
        {
            var inc = Options.Where(o => o.IsIncluded).Select(o => o.Id).ToArray();
            var exc = Options.Where(o => o.IsExcluded).Select(o => o.Id).ToArray();
            return inc.Length == 0 && exc.Length == 0 ? null : new FilterValue.MultiSelect(Id, inc, exc);
        }
    }

    public override void Reset()
    {
        foreach (var o in Options)
        {
            o.State = _kind.DefaultIncluded.Contains(o.Id) ? 1 : _kind.DefaultExcluded.Contains(o.Id) ? 2 : 0;
        }
    }
}

public sealed partial class RangeFilterViewModel(Filter f, FilterKind.Range kind) : FilterViewModel(f)
{
    public double Minimum { get; } = kind.Min ?? double.MinValue;
    public double Maximum { get; } = kind.Max ?? double.MaxValue;
    public bool IsDecimal { get; } = kind.Decimal;

    [ObservableProperty]
    public partial double From { get; set; } = double.NaN;

    [ObservableProperty]
    public partial double To { get; set; } = double.NaN;

    public override FilterValue? Value => double.IsNaN(From) && double.IsNaN(To)
        ? null
        : new FilterValue.Range(Id, double.IsNaN(From) ? null : (float)From, double.IsNaN(To) ? null : (float)To);

    public override void Reset()
    {
        From = double.NaN;
        To = double.NaN;
    }
}

public sealed class NoteFilterViewModel(Filter f, FilterKind.Note? kind) : FilterViewModel(f)
{
    public string Text { get; } = kind?.Content ?? "";

    public override FilterValue? Value => null;

    public override void Reset()
    {
    }
}

// Source page (B2/B3) --------------------------------------------------------------------

/// <summary>One source: its listings (Popular, Latest …) or a search with the source's filters, paged.</summary>
public sealed partial class SourceBrowseViewModel(CoreHost core, string sourceId) : CoreViewModel(core)
{
    private uint _page;
    private int _generation;

    public string SourceId { get; } = sourceId;

    [ObservableProperty]
    public partial string SourceName { get; private set; } = "";

    public ObservableCollection<Listing> Listings { get; } = [];

    public ObservableCollection<FilterViewModel> Filters { get; } = [];

    public ObservableCollection<MangaSummary> Items { get; } = [];

    /// <summary>The listing shown, or -1 while searching.</summary>
    [ObservableProperty]
    public partial int ListingIndex { get; private set; } = -1;

    [ObservableProperty]
    public partial string Query { get; set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmpty))]
    public partial bool HasNext { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowEmpty))]
    public partial bool IsLoading { get; private set; }

    public bool ShowEmpty => !IsLoading && Items.Count == 0 && !HasError;

    public bool IsSearching => ListingIndex < 0;

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            var installed = await Core.GetInstalledSourcesAsync();
            SourceName = installed.FirstOrDefault(s => s.Id == SourceId)?.Name ?? SourceId;
            Listings.Clear();
            foreach (var l in await Core.GetListingsAsync(SourceId))
            {
                Listings.Add(l);
            }
            Filters.Clear();
            foreach (var f in await Core.GetFiltersAsync(SourceId))
            {
                Filters.Add(FilterViewModel.From(f));
            }
            _defaultKeys = Filters.Select(f => f.Value).OfType<FilterValue>().Select(KeyOf).ToHashSet();
        }, busy: false);
        if (HasError)
        {
            return;
        }
        if (Listings.Count > 0)
        {
            await SelectListingAsync(0);
        }
        else
        {
            await SearchAsync();
        }
    }

    public Task SelectListingAsync(int index)
    {
        ListingIndex = index;
        OnPropertyChanged(nameof(IsSearching));
        return ReloadAsync();
    }

    /// <summary>Search inside this source with <see cref="Query"/> and the current filters.</summary>
    public Task SearchAsync()
    {
        ListingIndex = -1;
        OnPropertyChanged(nameof(IsSearching));
        return ReloadAsync();
    }

    public void ResetFilters()
    {
        foreach (var f in Filters)
        {
            f.Reset();
        }
    }

    // W12: like Aidoku, only filters the user changed are sent. Some sources can't take their
    // own defaults (one reads a year filter's "All" id, "", as a number and fails).
    private HashSet<string> _defaultKeys = [];

    private static string KeyOf(FilterValue v) => System.Text.Json.JsonSerializer.Serialize((object)v);

    /// <summary>The filter values that differ from the source's defaults.</summary>
    public IReadOnlyList<FilterValue> CurrentFilterValues() =>
        Filters.Select(f => f.Value).OfType<FilterValue>().Where(v => !_defaultKeys.Contains(KeyOf(v))).ToList();

    public async Task LoadMoreAsync()
    {
        if (!HasNext || IsLoading)
        {
            return;
        }
        await LoadPageAsync(_page + 1, _generation);
    }

    private async Task ReloadAsync()
    {
        var generation = ++_generation;
        Items.Clear();
        HasNext = false;
        await LoadPageAsync(1, generation);
    }

    private async Task LoadPageAsync(uint page, int generation)
    {
        IsLoading = true;
        try
        {
            var listing = ListingIndex >= 0 && ListingIndex < Listings.Count ? Listings[ListingIndex].Id : null;
            MangaPage result = null!;
            var error = await Attempt(async () =>
                result = await Core.BrowseAsync(SourceId, listing, listing is null ? Query : null, listing is null ? CurrentFilterValues() : [], page), busy: false);
            if (error is not null || generation != _generation)
            {
                return;
            }
            foreach (var item in result.Items)
            {
                Items.Add(item);
            }
            _page = page;
            HasNext = result.HasNext;
        }
        finally
        {
            if (generation == _generation)
            {
                IsLoading = false;
            }
        }
    }
}

/// <summary>Opens a source page with a search already run (Search › See all).</summary>
public sealed record SourceSearch(string SourceId, string Query);

// Global search (S1/S2) ------------------------------------------------------------------

/// <summary>Results of one source (or the library) in global search.</summary>
public sealed partial class SearchSectionViewModel(string id, string name) : ObservableObject
{
    public string Id { get; } = id;
    public string Name { get; } = name;
    public ObservableCollection<MangaSummary> Items { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowNoResults), nameof(StatusText))]
    public partial bool IsLoading { get; set; } = true;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError), nameof(ShowNoResults), nameof(StatusText))]
    public partial string? Error { get; set; }

    public bool HasError => Error is not null;
    public bool ShowNoResults => !IsLoading && !HasError && Items.Count == 0;
    public bool HasItems => Items.Count > 0;
    /// <summary>U9: a source section links to that source's own search; the library has none.</summary>
    public bool CanSeeAll => HasItems && Id != SearchViewModel.LibrarySectionId;
    public string SeeAllLabel => L.F($"See all results from {Name}");

    public string StatusText => IsLoading ? L.T("Searching…") : HasError ? Error! : Items.Count switch { 0 => L.T("No results"), 1 => L.T("1 result"), var n => L.F($"{n} results") };

    public void Fill(IEnumerable<MangaSummary> items, string? error)
    {
        Items.Clear();
        foreach (var i in items)
        {
            Items.Add(i);
        }
        Error = error;
        IsLoading = false;
        OnPropertyChanged(nameof(ShowNoResults));
        OnPropertyChanged(nameof(StatusText));
        OnPropertyChanged(nameof(HasItems));
        OnPropertyChanged(nameof(CanSeeAll));
    }
}

/// <summary>Global search: the library, then every installed source (preferred first); rows fill in as sources answer.</summary>
public sealed partial class SearchViewModel(CoreHost core) : CoreViewModel(core)
{
    public const string LibrarySectionId = "library";
    private int _generation;

    public ObservableCollection<SearchSectionViewModel> Sections { get; } = [];

    [ObservableProperty]
    public partial string Query { get; set; } = "";

    /// <summary>0 = All, 1 = Library only.</summary>
    [ObservableProperty]
    public partial int Scope { get; set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowStart))]
    public partial bool HasSearched { get; private set; }

    [ObservableProperty]
    public partial bool HasSources { get; private set; } = true;

    public bool ShowStart => !HasSearched;

    public async Task SearchAsync()
    {
        var query = Query.Trim();
        if (query.Length == 0)
        {
            return;
        }
        var generation = ++_generation;
        HasSearched = true;
        Sections.Clear();

        var library = new SearchSectionViewModel(LibrarySectionId, L.T("In your library"));
        Sections.Add(library);
        var sourcesSections = new Dictionary<string, SearchSectionViewModel>();
        if (Scope == 0)
        {
            SourceInfo[] installed = [];
            await Attempt(async () => installed = await Core.GetInstalledSourcesAsync(), busy: false);
            if (generation != _generation)
            {
                return; // A newer search started meanwhile and owns Sections now.
            }
            HasSources = installed.Length > 0;
            foreach (var s in installed)
            {
                var section = new SearchSectionViewModel(s.Id, s.Name);
                sourcesSections[s.Id] = section;
                Sections.Add(section);
            }
        }

        // Library matches are local and instant.
        IReadOnlyList<Models.LibraryEntry> entries = [];
        await Attempt(async () => entries = await Core.GetLibraryAsync(null), busy: false);
        if (generation != _generation)
        {
            return;
        }
        library.Fill(entries
            // Invariant, not current culture: in Turkish "i" and "I" are different letters.
            .Where(e => e.Name.Contains(query, StringComparison.InvariantCultureIgnoreCase))
            .Select(e => new MangaSummary(e.SourceId, e.Key, e.Name, e.CoverUrl, e.TitleId)), null);

        if (sourcesSections.Count == 0)
        {
            return;
        }
        IsBusy = true;
        try
        {
            void Apply(SourceResults r)
            {
                if (generation == _generation && sourcesSections.TryGetValue(r.SourceId, out var section) && section.IsLoading)
                {
                    section.Fill(r.Items, r.Error is null ? null : FriendlySourceError(r.Error));
                    // U22: sources without results drop to the end, as one line each.
                    if (!section.HasItems && Sections.IndexOf(section) is var i and >= 0 && i != Sections.Count - 1)
                    {
                        Sections.Move(i, Sections.Count - 1);
                    }
                }
            }
            SourceResults[] all = [];
            var error = await Attempt(async () => all = await Core.GlobalSearchAsync(query, Apply), busy: false);
            if (generation != _generation)
            {
                return;
            }
            foreach (var r in all)
            {
                Apply(r);
            }
            foreach (var s in sourcesSections.Values.Where(s => s.IsLoading))
            {
                s.Fill([], error ?? L.T("No answer from this source."));
            }
        }
        finally
        {
            if (generation == _generation)
            {
                IsBusy = false;
            }
        }
    }

    /// <summary>Per-source errors come back as plain text; make the known ones friendly.</summary>
    public static string FriendlySourceError(string error) =>
        // A browser check comes back as the challenged URL (core 0.2.8).
        Uri.TryCreate(error, UriKind.Absolute, out var u) && u.Scheme is "http" or "https"
            ? L.T("Asks for a quick browser check. Open this source to do it.")
            : error.Contains("WASM runtime", StringComparison.OrdinalIgnoreCase)
            ? L.T("This source needs the source runtime, which arrives in a later update.")
            : error.StartsWith("network error", StringComparison.OrdinalIgnoreCase)
                ? L.T("Couldn't reach this source.")
                : error;
}

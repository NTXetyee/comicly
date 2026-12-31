using System.Collections.Frozen;
using Comicly.Core;
using Comicly.ViewModels.Models;

namespace Comicly.ViewModels.Services;

/// <summary>
/// The language on every title ("TR"). The core says which source or title is in which language; the answer is kept
/// here, so a cover that scrolls in only looks it up.
/// </summary>
public static class LanguageLabels
{
    private static FrozenDictionary<string, string> _sources = FrozenDictionary<string, string>.Empty;
    private static FrozenDictionary<(string, string), string> _titles = FrozenDictionary<(string, string), string>.Empty;
    private static CoreHost? _core;
    private static bool _loading, _again;

    /// <summary>Raised on the UI thread when a label may read differently now.</summary>
    public static event EventHandler? Changed;

    /// <summary>Loads them, and again whenever sources or titles change. Call on the UI thread.</summary>
    public static Task StartAsync(CoreHost core)
    {
        _core = core;
        core.SourcesChanged += (_, _) => _ = LoadAsync();
        core.LibraryChanged += (_, _) => _ = LoadAsync();
        return LoadAsync();
    }

    private static async Task LoadAsync()
    {
        // Many changes in a row (an import) make one more load, not one each.
        if (_loading)
        {
            _again = true;
            return;
        }
        _loading = true;
        try
        {
            do
            {
                _again = false;
                Set(await _core!.GetTitleLanguagesAsync());
            }
            while (_again);
        }
        catch (CoreFailure)
        {
            // The labels stay as they were.
        }
        finally
        {
            _loading = false;
        }
    }

    public static void Set(TitleLanguages languages)
    {
        var titles = languages.Titles.ToDictionary(t => (t.SourceId, t.Key), t => t.Lang);
        if (Same(_sources, languages.Sources) && Same(_titles, titles))
        {
            return;
        }
        _sources = languages.Sources.ToFrozenDictionary();
        _titles = titles.ToFrozenDictionary();
        Changed?.Invoke(null, EventArgs.Empty);
    }

    private static bool Same<T>(FrozenDictionary<T, string> old, Dictionary<T, string> now)
        where T : notnull =>
        old.Count == now.Count && now.All(p => old.TryGetValue(p.Key, out var v) && v == p.Value);

    private static string? Code(string? sourceId, string? key) =>
        sourceId is null ? null
        : key is not null && _titles.TryGetValue((sourceId, key), out var own) ? own
        : _sources.GetValueOrDefault(sourceId);

    /// <summary>"TR", "Multi" for a source with several languages, or null when nothing is known.</summary>
    public static string? Text(string? sourceId, string? key) => Code(sourceId, key) switch
    {
        null => null,
        "multi" => L.T("Multi"),
        var code => code.ToUpperInvariant(),
    };

    /// <summary>"Turkish", for the tooltip and screen readers.</summary>
    public static string? Name(string? sourceId, string? key) =>
        Code(sourceId, key) is { } code ? SourceRowViewModel.LanguageName(code) : null;

    /// <summary>What a screen reader says for a title: "Berserk, Turkish".</summary>
    public static string Spoken(string title, string? sourceId, string? key) =>
        Name(sourceId, key) is { } name ? $"{title}, {name}" : title;
}

using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Comicly.Localization;

/// <summary>
/// The app's languages. English is what stands in the code; every other language is a table in Strings/, looked up by
/// the English text, with {0}, {1}… where a value goes. A text missing from the table stays English, and a test fails.
/// </summary>
public static class L
{
    private static Dictionary<string, string> _texts = [];
    private static List<(Regex From, string To)> _core = [];

    /// <summary>"en" or "tr". Picked once at the start: pages keep the texts they were made with.</summary>
    public static string Language { get; private set; } = "en";

    /// <param name="chosen">The reader's choice (Settings › Appearance); null follows Windows.</param>
    public static void Use(string? chosen, CultureInfo windows)
    {
        Language = Resolve(chosen, windows);
        (_texts, var core) = Language == "en" ? ([], []) : Load(Language);
        // The longest first: "This folder isn't there" before "{0} isn't there".
        _core = [.. core.OrderByDescending(p => p.Key.Length).Select(p => (Pattern(p.Key), p.Value))];
    }

    public static string Resolve(string? chosen, CultureInfo windows) =>
        (chosen ?? windows.TwoLetterISOLanguageName) == "tr" ? "tr" : "en";

    internal static (Dictionary<string, string> App, Dictionary<string, string> Core) Load(string language)
    {
        using var file = typeof(L).Assembly.GetManifestResourceStream($"Comicly.Strings.{language}.json")!;
        using var json = JsonDocument.Parse(file);
        Dictionary<string, string> Part(string name) =>
            json.RootElement.GetProperty(name).EnumerateObject().ToDictionary(p => p.Name, p => p.Value.GetString()!);
        return (Part("app"), Part("core"));
    }

    /// <summary>A text without values.</summary>
    public static string T(string english) => _texts.GetValueOrDefault(english, english);

    /// <summary>A text with values: L.F($"{n} titles") looks up "{0} titles".</summary>
    public static string F(FormattableString english) =>
        string.Format(CultureInfo.CurrentCulture, T(english.Format), english.GetArguments());

    /// <summary>"3 titles", "1 title". Both forms are in the table ("{0} title", "{0} titles").</summary>
    public static string Count(uint n, string what) =>
        string.Format(CultureInfo.CurrentCulture, T(n == 1 ? $"{{0}} {what}" : $"{{0}} {what}s"), n.ToString("N0", CultureInfo.CurrentCulture));

    /// <summary>A message the core wrote. The values in it (names, reasons) can be such messages themselves.</summary>
    public static string Core(string message)
    {
        foreach (var (from, to) in _core)
        {
            if (from.Match(message) is { Success: true } m)
            {
                return string.Format(CultureInfo.CurrentCulture, to,
                    [.. Enumerable.Range(0, m.Groups.Count - 1).Select(i => (object)Core(m.Groups["v" + i].Value))]);
            }
        }
        return message;
    }

    /// <summary>"Vol. 1 Ch. 12", as the core keeps chapters in the history.</summary>
    public static string Chapter(string label) => Language == "en" ? label
        : Regex.Replace(label, @"\b(Vol|Ch)\. (\d[\d.]*)", m => string.Format(CultureInfo.CurrentCulture, T(m.Groups[1].Value + ". {0}"), m.Groups[2].Value));

    /// <summary>The middle of a sentence: "İndirildi" becomes "indirildi", not "i̇ndirildi".</summary>
    public static string Lower(string text) => Language == "en" ? text.ToLowerInvariant() : text.ToLower(CultureInfo.GetCultureInfo(Language));

    private static Regex Pattern(string key) =>
        new("^" + Regex.Replace(Regex.Escape(key), @"\\\{(\d)}", "(?<v$1>.+?)") + "$", RegexOptions.Singleline | RegexOptions.CultureInvariant);
}

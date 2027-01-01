using System.Globalization;
using System.Net;
using System.Text.RegularExpressions;
using Comicly.Localization;
using Xunit;

namespace Comicly.Tests;

[CollectionDefinition("Language", DisableParallelization = true)]
public sealed class LanguageCollection;

/// <summary>Turkish is complete, and its texts take the same values as the English ones.</summary>
[Collection("Language")]
public sealed partial class LanguageTests
{
    private static readonly CultureInfo Turkish = CultureInfo.GetCultureInfo("tr-TR");

    [Fact]
    public void Every_text_in_the_app_has_a_translation()
    {
        var (app, _) = L.Load("tr");
        var missing = Used().Where(k => !app.ContainsKey(k)).Distinct().ToList();
        Assert.True(missing.Count == 0, "Add these to Strings/tr.json:\n" + string.Join("\n", missing));
        var used = Used().ToHashSet();
        var unused = app.Keys.Where(k => !used.Contains(k)).ToList();
        Assert.True(unused.Count == 0, "Not used any more, remove them from Strings/tr.json:\n" + string.Join("\n", unused));
    }

    [Fact]
    public void Translations_take_the_same_values()
    {
        var (app, core) = L.Load("tr");
        foreach (var (en, tr) in app.Concat(core))
        {
            Assert.Equal(Holes(en), Holes(tr));
            Assert.Equal(en.StartsWith(' '), tr.StartsWith(' '));
            Assert.Equal(en.EndsWith(' '), tr.EndsWith(' '));
            Assert.Equal(en.EndsWith('…'), tr.EndsWith('…'));
        }

        static string Holes(string s) => string.Join(" ", Hole().Matches(s).Select(m => m.Value).Distinct().Order());
    }

    /// <summary>Runs apart from the other tests (see the collection): the language is the whole app's.</summary>
    [Fact]
    public void Core_messages_counts_and_chapters_are_translated()
    {
        var before = CultureInfo.CurrentCulture;
        try
        {
            L.Use("tr", CultureInfo.InvariantCulture);
            CultureInfo.CurrentCulture = Turkish;
            Assert.Equal("3 seri", L.Count(3, "title"));
            Assert.Equal("1.234 okunmuş bölüm", L.Count(1234, "read chapter"));
            Assert.Equal("Sayfa 2 / 7", L.F($"Page {2} of {7}"));
            Assert.Equal("AniList oturumunu yeniden aç", L.Core("Sign in to AniList again"));
            Assert.Equal("a.cbz kurulamadı: Dosya bozuk ya da ZIP arşivi değil", L.Core("a.cbz couldn't be installed: The file is damaged or not a ZIP archive"));
            Assert.Equal("Access is denied. (os error 5)", L.Core("Access is denied. (os error 5)"));
            Assert.Equal("Cilt 1 Bölüm 12.5 · Ch. A", L.Chapter("Vol. 1 Ch. 12.5 · Ch. A"));
            Assert.Equal("indirildi, ılık", L.Lower("İndirildi, Ilık"));
        }
        finally
        {
            L.Use("en", CultureInfo.InvariantCulture);
            CultureInfo.CurrentCulture = before;
        }
        Assert.Equal("3 titles", L.Count(3, "title"));
        Assert.Equal("en", L.Resolve(null, CultureInfo.GetCultureInfo("de-DE")));
        Assert.Equal("tr", L.Resolve(null, Turkish));
        Assert.Equal("en", L.Resolve("en", Turkish));
    }

    /// <summary>The keys as they stand in the sources: {l:T Text='…'}, L.T("…"), L.F($"…") and Count(n, "…").</summary>
    private static IEnumerable<string> Used()
    {
        var root = AppContext.BaseDirectory;
        while (!Directory.Exists(Path.Combine(root, "Strings")))
        {
            root = Path.GetDirectoryName(root)!;
        }
        var files = new[] { "Comicly", "ViewModels" }.SelectMany(d => Directory.EnumerateFiles(Path.Combine(root, d), "*.*", SearchOption.AllDirectories))
            .Where(f => Path.GetExtension(f) is ".cs" or ".xaml" && !Regex.IsMatch(f, @"[\\/](obj|bin)[\\/]") && Path.GetFileName(f) is not ("L.cs" or "T.cs"));
        foreach (var file in files)
        {
            var text = File.ReadAllText(file);
            foreach (Match m in Xaml().Matches(text))
            {
                yield return WebUtility.HtmlDecode(m.Groups[1].Value).Replace('`', '\'');
            }
            foreach (Match m in Plain().Matches(text))
            {
                yield return Regex.Unescape(m.Groups[1].Value);
            }
            foreach (Match m in Counted().Matches(text))
            {
                yield return "{0} " + m.Groups[1].Value;
                yield return "{0} " + m.Groups[1].Value + "s";
            }
            for (var i = text.IndexOf("L.F($\"", StringComparison.Ordinal); i >= 0; i = text.IndexOf("L.F($\"", i + 1, StringComparison.Ordinal))
            {
                yield return Format(text, i + 6);
            }
        }
        foreach (var folder in new[] { "Reading", "Plan to Read", "Completed", "On Hold", "Dropped", "Rereading", "Vol. {0}", "Ch. {0}" })
        {
            yield return folder; // Named by the core.
        }
    }

    // $"{n:0.#} of {(a ? "x" : "y")}" -> "{0:0.#} of {1}"
    private static string Format(string text, int i)
    {
        var key = new System.Text.StringBuilder();
        for (var hole = 0; text[i] != '"'; i++)
        {
            if (text[i] != '{')
            {
                key.Append(text[i] == '\\' ? text[++i] == 'n' ? '\n' : text[i] : text[i]);
                continue;
            }
            var (depth, round, quoted, format) = (1, 0, false, -1);
            var start = ++i;
            for (; ; i++)
            {
                if (text[i] == '"')
                {
                    quoted = !quoted;
                }
                else if (!quoted && text[i] is '(' or '[')
                {
                    round++;
                }
                else if (!quoted && text[i] is ')' or ']')
                {
                    round--;
                }
                else if (!quoted && round == 0 && text[i] == ':' && format < 0)
                {
                    format = i;
                }
                else if (!quoted && text[i] == '{')
                {
                    depth++;
                }
                else if (!quoted && text[i] == '}' && --depth == 0)
                {
                    break;
                }
            }
            key.Append('{').Append(hole++).Append(format < 0 ? "" : text[format..i]).Append('}');
        }
        return key.ToString();
    }

    [GeneratedRegex(@"\{l:T Text='([^']*)'\}")]
    private static partial Regex Xaml();

    [GeneratedRegex(@"\bL\.T\(""((?:[^""\\]|\\.)*)""\)")]
    private static partial Regex Plain();

    [GeneratedRegex(@"\bCount\([^""\n]*?, ""([a-z ]+)""\)")]
    private static partial Regex Counted();

    [GeneratedRegex(@"\{\d+[^}]*\}")]
    private static partial Regex Hole();
}

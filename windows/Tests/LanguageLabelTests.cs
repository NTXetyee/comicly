using Comicly.Core;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>The language on every title: its own first, then its source's.</summary>
public class LanguageLabelTests
{
    [Fact]
    public void A_title_says_its_own_language_before_its_sources()
    {
        LanguageLabels.Set(new TitleLanguages(
            new() { ["label.tr"] = "tr", ["label.multi"] = "multi" },
            [new TitleLanguage("label.multi", "one", "tr")]));

        Assert.Equal("TR", LanguageLabels.Text("label.tr", "any"));
        Assert.Equal("TR", LanguageLabels.Text("label.multi", "one"));
        Assert.Equal("Multi", LanguageLabels.Text("label.multi", "two"));
        Assert.Null(LanguageLabels.Text("label.unknown", "one"));
        Assert.Equal("Berserk, Turkish", LanguageLabels.Spoken("Berserk", "label.tr", "any"));
        Assert.Equal("Berserk", LanguageLabels.Spoken("Berserk", "label.unknown", "any"));
    }

    [Fact]
    public void The_core_knows_the_demo_sources_languages() => UiThread.Run(async core =>
    {
        var languages = await core.GetTitleLanguagesAsync();
        Assert.Equal("en", languages.Sources["comicly.demo"]);
        Assert.Empty(languages.Titles);
    });
}

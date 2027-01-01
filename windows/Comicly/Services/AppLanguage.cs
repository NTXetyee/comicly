using System.Globalization;

namespace Comicly.Services;

/// <summary>The app's language, set once at the start (Settings › Appearance; ViewModels/Services/L.cs has the texts).</summary>
internal static class AppLanguage
{
    /// <summary>The choices, in the order of the list in Settings; null follows Windows.</summary>
    public static readonly string?[] Choices = [null, "en", "tr"];

    /// <summary>Windows' own language, before the reader's choice replaces it.</summary>
    private static readonly CultureInfo Windows = CultureInfo.CurrentUICulture;

    /// <summary>Whether a choice needs a restart to show: pages keep the texts they were made with.</summary>
    public static bool NeedsRestart(string? chosen) => L.Resolve(chosen, Windows) != L.Language;

    public static void Restart()
    {
        DeviceSync.Finish();
        CrashLog.EndSession();
        Microsoft.Windows.AppLifecycle.AppInstance.Restart("");
    }

    public static void Apply(string? chosen)
    {
        L.Use(chosen, Windows);
        if (L.Language != CultureInfo.CurrentCulture.TwoLetterISOLanguageName && (chosen is not null || L.Language != "en"))
        {
            // Dates and numbers in the app's language; otherwise they stay as the reader set them up in Windows.
            var culture = CultureInfo.GetCultureInfo(L.Language == "tr" ? "tr-TR" : "en-US");
            CultureInfo.CurrentCulture = CultureInfo.DefaultThreadCurrentCulture = culture;
        }
        if (chosen is null)
        {
            return;
        }
        CultureInfo.CurrentUICulture = CultureInfo.DefaultThreadCurrentUICulture = CultureInfo.GetCultureInfo(L.Language == "tr" ? "tr-TR" : "en-US");
        try
        {
            // The words Windows' own controls bring along ("On", "Cut", "Paste").
            Microsoft.Windows.Globalization.ApplicationLanguages.PrimaryLanguageOverride = L.Language == "tr" ? "tr-TR" : "en-US";
        }
        catch (Exception e)
        {
            CrashLog.Note("Language of Windows' controls: " + e.Message);
        }
    }
}

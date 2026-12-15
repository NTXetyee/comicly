using System.Text.RegularExpressions;
using Microsoft.UI.Xaml.Markup;

namespace Comicly.Services;

/// <summary>
/// XamlParseException from InitializeComponent only says "XAML parsing failed". When that
/// happens we re-parse a copy of the file with XamlReader (events and x:Class stripped), whose
/// error carries the line and position, and write that to crash.log.
/// </summary>
internal static partial class XamlDiagnostics
{
    public static void Explain(string fileName)
    {
        try
        {
            var path = Path.Combine(AppContext.BaseDirectory, "xamlsrc", fileName + ".txt");
            if (!File.Exists(path))
            {
                CrashLog.Note($"XAML diagnostics: {path} missing");
                return;
            }
            var xaml = File.ReadAllText(path);
            xaml = ClassAttr().Replace(xaml, "");
            xaml = EventAttr().Replace(xaml, "");
            var window = WindowRoot().Match(xaml);
            if (window.Success)
            {
                // XamlReader can't create a Window; load its content instead.
                var inner = window.Groups[1].Value.Trim();
                xaml = FirstTag().Replace(inner,
                    m => m.Value + " xmlns=\"http://schemas.microsoft.com/winfx/2006/xaml/presentation\" xmlns:x=\"http://schemas.microsoft.com/winfx/2006/xaml\"", 1);
            }
            XamlReader.Load(xaml);
            CrashLog.Note($"XAML diagnostics: {fileName} loads fine through XamlReader.");
        }
        catch (Exception e)
        {
            CrashLog.Note($"XAML diagnostics for {fileName}: {e.Message}");
        }
    }

    [GeneratedRegex("\\sx:Class=\"[^\"]*\"")]
    private static partial Regex ClassAttr();

    [GeneratedRegex("\\s(Invoked|BackRequested|PaneToggleRequested|QuerySubmitted|Click|DisplayModeChanged|ItemInvoked|Navigated|ItemClicked|Closed|LinkClick|PrimaryClick|SecondaryClick)=\"[^\"]*\"")]
    private static partial Regex EventAttr();

    [GeneratedRegex("<Window[^>]*>(.*)</Window>", RegexOptions.Singleline)]
    private static partial Regex WindowRoot();

    [GeneratedRegex("<[A-Za-z][\\w:.]*")]
    private static partial Regex FirstTag();
}

using Windows.UI.ViewManagement;

namespace Comicly.Services;

/// <summary>Windows' own text size (Settings › Accessibility › Text size, 1 to 2.25), for the few places with a fixed size around text.</summary>
public static class TextSize
{
    private static readonly UISettings Settings = new();

    public static double Scale => Settings.TextScaleFactor;

    /// <summary>Room below a cover for a title of two lines.</summary>
    public static double TitleBelowCover => 24 + 40 * Scale;
}

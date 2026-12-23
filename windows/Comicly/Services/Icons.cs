using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Markup;
using Microsoft.UI.Xaml.Media;

namespace Comicly.Services;

/// <summary>
/// Icons the app draws itself. The incognito glyph (Hide, U+ED1A) is missing from the Segoe MDL2
/// Assets font of some Windows 10 versions, where FontIcon showed nothing; a vector shape always draws.
/// </summary>
public static class Icons
{
    // A crossed-out eye in a 16 × 16 box. Nonzero fill: the outline runs clockwise, its inner edge
    // counter-clockwise (a hole), the pupil and the slash clockwise again.
    private const string IncognitoPath =
        "F1 M1,8 C3,4 13,4 15,8 C13,12 3,12 1,8 Z "
        + "M2.4,8 C4.3,10.8 11.7,10.8 13.6,8 C11.7,5.2 4.3,5.2 2.4,8 Z "
        + "M8,6 A2,2 0 0 1 8,10 A2,2 0 0 1 8,6 Z "
        + "M2.7,1.6 L14.4,13.3 L13.3,14.4 L1.6,2.7 Z";

    public static Geometry IncognitoGeometry() =>
        (Geometry)XamlBindingHelper.ConvertValue(typeof(Geometry), IncognitoPath);

    public static PathIcon Incognito() => new() { Data = IncognitoGeometry() };
}

using Comicly.Core;
using Page = Microsoft.UI.Xaml.Controls.Page;
using Microsoft.UI.Composition.SystemBackdrops;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Windows.UI;

namespace Comicly.Services;

/// <summary>
/// Applies Settings › Appearance to the window: theme (System / Light / Dark), true black, Mica.
/// Design 6.2: Mica on Windows 11, solid fill on Windows 10; true black disables Mica.
/// All colors come from App.xaml's tokens.
/// </summary>
public sealed class ThemeService(Window window, FrameworkElement root)
{
    private static readonly string[] SwappedKeys = ["Window", "Layer", "Card", "Card2"];
    private bool? _trueBlackApplied;

    public bool MicaSupported { get; } = MicaController.IsSupported();

    public void Apply(AppSettings settings)
    {
        root.RequestedTheme = settings.Theme switch
        {
            Theme.Light => ElementTheme.Light,
            Theme.Dark => ElementTheme.Dark,
            _ => ElementTheme.Default,
        };

        var dark = root.ActualTheme == ElementTheme.Dark;
        var trueBlack = settings.TrueBlack && dark;
        if (_trueBlackApplied != settings.TrueBlack)
        {
            SetDarkPalette(settings.TrueBlack);
            _trueBlackApplied = settings.TrueBlack;
            if (dark)
            {
                // Theme resources are resolved once per theme; bounce the theme so every
                // element picks up the swapped colors.
                var requested = root.RequestedTheme;
                root.RequestedTheme = ElementTheme.Light;
                root.RequestedTheme = requested;
            }
        }

        var useMica = MicaSupported && !trueBlack;
        if (useMica)
        {
            if (window.SystemBackdrop is not MicaBackdrop)
            {
                window.SystemBackdrop = new MicaBackdrop { Kind = MicaKind.Base };
            }
            if (root is Microsoft.UI.Xaml.Controls.Panel p)
            {
                p.Background = new SolidColorBrush(Colors.Transparent);
            }
        }
        else
        {
            window.SystemBackdrop = null;
            if (root is Microsoft.UI.Xaml.Controls.Panel p)
            {
                p.Background = (Brush)LookUp(dark, "ComiclyWindowBrush");
            }
        }

        ApplyCaptionButtons(dark);
    }

    private static void SetDarkPalette(bool trueBlack)
    {
        var resources = Application.Current.Resources;
        if (resources.ThemeDictionaries["Dark"] is not ResourceDictionary darkDict)
        {
            return;
        }
        foreach (var key in SwappedKeys)
        {
            var source = (Color)resources[(trueBlack ? "TrueBlack" : "Dark") + key + "Color"];
            if (darkDict[$"Comicly{key}Brush"] is SolidColorBrush brush)
            {
                brush.Color = source;
            }
        }
    }

    private void ApplyCaptionButtons(bool dark)
    {
        if (!AppWindowTitleBar.IsCustomizationSupported())
        {
            return;
        }
        var bar = window.AppWindow.TitleBar;
        var transparent = Colors.Transparent;
        bar.ButtonBackgroundColor = transparent;
        bar.ButtonInactiveBackgroundColor = transparent;
        bar.ButtonForegroundColor = (Color)LookUp(dark, "ComiclyCaptionForegroundColor");
        bar.ButtonHoverForegroundColor = bar.ButtonForegroundColor;
        bar.ButtonPressedForegroundColor = bar.ButtonForegroundColor;
        bar.ButtonInactiveForegroundColor = (Color)LookUp(dark, "ComiclyCaptionInactiveForegroundColor");
        bar.ButtonHoverBackgroundColor = (Color)LookUp(dark, "ComiclyCaptionHoverBackgroundColor");
        bar.ButtonPressedBackgroundColor = (Color)LookUp(dark, "ComiclyCaptionPressedBackgroundColor");
    }

    private static object LookUp(bool dark, string key)
    {
        var dict = (ResourceDictionary)Application.Current.Resources.ThemeDictionaries[dark ? "Dark" : "Light"];
        return dict[key];
    }

    private static class Colors
    {
        public static readonly Color Transparent = Color.FromArgb(0, 0, 0, 0);
    }
}

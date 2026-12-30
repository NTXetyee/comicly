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
    private uint? _accentApplied;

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
        var bounce = false;
        if (_trueBlackApplied != settings.TrueBlack)
        {
            SetDarkPalette(settings.TrueBlack);
            _trueBlackApplied = settings.TrueBlack;
            bounce = dark;
        }
        if (_accentApplied != settings.AccentColor)
        {
            SetAccent(settings.AccentColor);
            _accentApplied = settings.AccentColor;
            bounce = true;
        }
        if (bounce)
        {
            // Theme resources are resolved once per theme; bounce the theme so every
            // element picks up the swapped colors.
            var requested = root.RequestedTheme;
            root.RequestedTheme = dark ? ElementTheme.Light : ElementTheme.Dark;
            root.RequestedTheme = requested;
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

    /// <summary>The reader's own accent color (null: lime), in the shades the core makes of it.</summary>
    private static void SetAccent(uint? accent)
    {
        var p = ComiclyCoreMethods.AccentPalette(accent);
        var resources = Application.Current.Resources;
        foreach (var (theme, fill, on, text) in new[] { ("Dark", p.FillDark, p.OnFillDark, p.TextDark), ("Light", p.FillLight, p.OnFillLight, p.TextLight) })
        {
            var brushes = (ResourceDictionary)resources.ThemeDictionaries[theme];
            void Set(string key, uint rgb, byte alpha = 0xFF)
            {
                if (brushes[key] is SolidColorBrush brush)
                {
                    brush.Color = FromRgb(rgb, alpha);
                }
            }
            Set("ComiclyAccentFillBrush", fill);
            Set("AccentFillColorSecondaryBrush", fill, 0xE6);
            Set("AccentFillColorTertiaryBrush", fill, 0xCC);
            Set("ComiclyOnAccentBrush", on);
            Set("TextOnAccentFillColorSecondaryBrush", on, 0xB3);
            Set("ComiclyAccentTextBrush", text);
        }
        // What WinUI's own controls take: Light2 is the accent button on dark, Dark1 the one on light. Lime has its own set.
        uint[] shades = accent is null or Lime
            ? [Lime, 0xB2D44A, 0xC9E86A, 0xD3EE8C, 0x7F9C22, 0x4E6B07, 0x3C5008]
            : [p.FillDark, Mix(p.FillDark, p.TextDark), p.ButtonDark, p.TextDark, p.ButtonLight, p.TextLight, Mix(p.TextLight, 0)];
        string[] names = ["", "Light1", "Light2", "Light3", "Dark1", "Dark2", "Dark3"];
        foreach (var (name, rgb) in names.Zip(shades))
        {
            resources["SystemAccentColor" + name] = FromRgb(rgb);
        }
    }

    private const uint Lime = 0x9FC131;

    internal static Color FromRgb(uint rgb, byte alpha = 0xFF) => Color.FromArgb(alpha, (byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb);

    /// <summary>A quarter of the way from one to the other.</summary>
    private static uint Mix(uint from, uint to)
    {
        uint Channel(int shift) => (3 * (from >> shift & 0xFF) + (to >> shift & 0xFF)) / 4 << shift;
        return Channel(16) | Channel(8) | Channel(0);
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

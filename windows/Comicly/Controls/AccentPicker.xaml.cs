using Comicly.Core;
using Comicly.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;

namespace Comicly.Controls;

/// <summary>Settings › Appearance › Accent color: eight ready ones and the reader's own.</summary>
public sealed partial class AccentPicker : UserControl
{
    /// <summary>Null is lime, Comicly's own.</summary>
    private static readonly (uint? Color, string Name)[] Ready =
    [
        (null, L.T("Lime")), (0x22A699, L.T("Teal")), (0x3E8EF7, L.T("Blue")), (0x8B6CF0, L.T("Violet")),
        (0xE85D9E, L.T("Pink")), (0xE5484D, L.T("Red")), (0xF2803A, L.T("Orange")), (0xE8B931, L.T("Yellow")),
    ];

    private const uint Lime = 0x9FC131;

    public static readonly DependencyProperty ColorProperty = DependencyProperty.Register(
        nameof(Color), typeof(object), typeof(AccentPicker), new PropertyMetadata(null, (d, _) => ((AccentPicker)d).Show()));

    private readonly DispatcherTimer _soon = new() { Interval = TimeSpan.FromMilliseconds(200) };
    private bool _showing;

    public AccentPicker()
    {
        InitializeComponent();
        foreach (var (color, name) in Ready)
        {
            var swatch = new RadioButton
            {
                Style = (Style)Resources["SwatchStyle"],
                Background = new SolidColorBrush(ThemeService.FromRgb(color ?? Lime)),
                GroupName = Own.GroupName,
                Tag = color ?? Lime,
            };
            AutomationProperties.SetName(swatch, name);
            AutomationProperties.SetAutomationId(swatch, $"Accent_{color ?? Lime:X6}");
            ToolTipService.SetToolTip(swatch, name);
            swatch.Checked += (_, _) =>
            {
                if (!_showing)
                {
                    Color = color;
                }
            };
            Row.Children.Insert(Row.Children.Count - 1, swatch);
        }
        // The app is drawn anew with each color: not for every step of a drag.
        _soon.Tick += (_, _) => TakePicked();
        OwnFlyout.Closed += (_, _) => TakePicked();
        Show();
    }

    /// <summary>0xRRGGBB, or null for lime.</summary>
    public uint? Color
    {
        get => (uint?)GetValue(ColorProperty);
        set => SetValue(ColorProperty, value);
    }

    private void Show()
    {
        _showing = true;
        var known = Row.Children.OfType<RadioButton>().FirstOrDefault(s => s.Tag is uint c && c == (Color ?? Lime));
        (known ?? Own).IsChecked = true;
        // Once there is an own color its swatch shows it; until then it looks like a place for one.
        // The styles' colors follow the app's theme; a brush read from the resources here would be the one of Windows' theme.
        if (known is null)
        {
            Own.Background = new SolidColorBrush(ThemeService.FromRgb(Color ?? Lime));
            OwnIcon.Foreground = new SolidColorBrush(ThemeService.FromRgb(ComiclyCoreMethods.AccentPalette(Color).OnFillDark));
        }
        else
        {
            Own.ClearValue(BackgroundProperty);
            OwnIcon.ClearValue(IconElement.ForegroundProperty);
        }
        _showing = false;
    }

    private void OnOwnClick(object sender, RoutedEventArgs e)
    {
        _showing = true;
        Picker.Color = ThemeService.FromRgb(Color ?? Lime);
        _showing = false;
        FlyoutBase.ShowAttachedFlyout(Own);
    }

    private void OnPicked(ColorPicker sender, ColorChangedEventArgs args)
    {
        if (!_showing)
        {
            _soon.Stop();
            _soon.Start();
        }
    }

    private void TakePicked()
    {
        if (_soon.IsEnabled)
        {
            _soon.Stop();
            var c = Picker.Color;
            Color = (uint)(c.R << 16 | c.G << 8 | c.B);
        }
        if (!OwnFlyout.IsOpen)
        {
            Show(); // Nothing picked: back to the color in use.
        }
    }
}

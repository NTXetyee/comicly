using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Settings › Appearance (T2).</summary>
public sealed partial class AppearanceViewModel(CoreHost core) : SettingsEditor(core)
{
    /// <summary>0 = System, 1 = Light, 2 = Dark (the segmented control's order = Theme's order).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowTrueBlack))]
    public partial int ThemeIndex { get; set; }

    /// <summary>Whether Windows itself is in dark mode (set by the page; matters for System).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(ShowTrueBlack))]
    public partial bool SystemIsDark { get; set; }

    /// <summary>True black only applies to dark, so it's hidden when the app ends up light (W2).</summary>
    public bool ShowTrueBlack => ThemeIndex == (int)Theme.Dark || (ThemeIndex == (int)Theme.System && SystemIsDark);

    [ObservableProperty]
    public partial bool TrueBlack { get; set; }

    /// <summary>0 = On cover, 1 = Below, 2 = Hidden (CoverTitle's order).</summary>
    [ObservableProperty]
    public partial int CoverTitleIndex { get; set; }

    /// <summary>The reader's own accent color, 0xRRGGBB; null is lime.</summary>
    [ObservableProperty]
    public partial uint? AccentColor { get; set; }

    partial void OnAccentColorChanged(uint? value) => Update(s => s with { AccentColor = value });

    partial void OnThemeIndexChanged(int value) =>
        Update(s => s with { Theme = (Theme)Math.Clamp(value, 0, 2) });

    partial void OnTrueBlackChanged(bool value) => Update(s => s with { TrueBlack = value });

    partial void OnCoverTitleIndexChanged(int value) =>
        Update(s => s with { CoverTitle = (CoverTitle)Math.Clamp(value, 0, 2) });

    protected override void OnApply(AppSettings s)
    {
        ThemeIndex = (int)s.Theme;
        TrueBlack = s.TrueBlack;
        CoverTitleIndex = (int)s.CoverTitle;
        AccentColor = s.AccentColor;
    }
}

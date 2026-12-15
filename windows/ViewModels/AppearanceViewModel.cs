using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Settings › Appearance (T2).</summary>
public sealed partial class AppearanceViewModel(CoreHost core) : SettingsEditor(core)
{
    public const int MinColumns = 2;
    public const int MaxColumns = 10;

    /// <summary>0 = System, 1 = Light, 2 = Dark (the segmented control's order = Theme's order).</summary>
    [ObservableProperty]
    public partial int ThemeIndex { get; set; }

    [ObservableProperty]
    public partial bool TrueBlack { get; set; }

    /// <summary>Covers per row on Windows: the core's landscape columns (2–10).</summary>
    [ObservableProperty]
    public partial double GridColumns { get; set; } = 5;

    /// <summary>0 = On cover, 1 = Below, 2 = Hidden (CoverTitle's order).</summary>
    [ObservableProperty]
    public partial int CoverTitleIndex { get; set; }

    partial void OnThemeIndexChanged(int value) =>
        Update(s => s with { Theme = (Theme)Math.Clamp(value, 0, 2) });

    partial void OnTrueBlackChanged(bool value) => Update(s => s with { TrueBlack = value });

    partial void OnGridColumnsChanged(double value)
    {
        if (!double.IsNaN(value))
        {
            Update(s => s with { GridColumnsLandscape = (byte)Math.Clamp((int)Math.Round(value), MinColumns, MaxColumns) });
        }
    }

    partial void OnCoverTitleIndexChanged(int value) =>
        Update(s => s with { CoverTitle = (CoverTitle)Math.Clamp(value, 0, 2) });

    protected override void OnApply(AppSettings s)
    {
        ThemeIndex = (int)s.Theme;
        TrueBlack = s.TrueBlack;
        GridColumns = s.GridColumnsLandscape;
        CoverTitleIndex = (int)s.CoverTitle;
    }
}

using Comicly.Core;
using Comicly.ViewModels.Services;
using CommunityToolkit.Mvvm.ComponentModel;

namespace Comicly.ViewModels;

/// <summary>
/// T4 Settings › Reader: the reader defaults the core stores. Rows the core can't do yet (split
/// wide images, mark read at, skip duplicates) and phone-only ones (volume keys,
/// double tap) are left out, per decision 13. The reader's own pane (R3) changes the same values.
/// </summary>
public sealed partial class ReaderSettingsViewModel(CoreHost core) : SettingsEditor(core)
{
    /// <summary>Reading mode choices, in the combo box's order; null is Auto.</summary>
    public static readonly ReadingMode?[] Modes = [null, ReadingMode.RightToLeft, ReadingMode.LeftToRight, ReadingMode.Vertical, ReadingMode.Webtoon];

    [ObservableProperty]
    public partial int ModeIndex { get; set; }

    /// <summary>PageLayout's order: Auto, Single, Double.</summary>
    [ObservableProperty]
    public partial int LayoutIndex { get; set; }

    /// <summary>ReaderBackground's order: Black, Gray, White.</summary>
    [ObservableProperty]
    public partial int BackgroundIndex { get; set; }

    /// <summary>PageScaling's order: Fit screen, Fit width, Fit height, Original.</summary>
    [ObservableProperty]
    public partial int ScalingIndex { get; set; }

    /// <summary>TapZones' order: Halves, Edges, Off.</summary>
    [ObservableProperty]
    public partial int ZonesIndex { get; set; }

    [ObservableProperty]
    public partial bool InvertZones { get; set; }

    [ObservableProperty]
    public partial bool HideBars { get; set; } = true;

    /// <summary>W5.5: leaving on the last page of the last chapter asks to mark the series completed.</summary>
    [ObservableProperty]
    public partial bool AskMarkCompleted { get; set; } = true;

    [ObservableProperty]
    public partial double PreloadPages { get; set; } = 4;

    [ObservableProperty]
    public partial bool StripGaps { get; set; }

    [ObservableProperty]
    public partial bool CropBorders { get; set; }

    [ObservableProperty]
    public partial bool KeepScreenOn { get; set; } = true;

    protected override void OnApply(AppSettings s)
    {
        ModeIndex = Array.IndexOf(Modes, s.ReaderDefaultMode);
        LayoutIndex = (int)s.ReaderPageLayout;
        BackgroundIndex = (int)s.ReaderBackground;
        ScalingIndex = (int)s.ReaderScaling;
        ZonesIndex = (int)s.ReaderTapZones;
        InvertZones = s.ReaderInvertTapZones;
        HideBars = s.ReaderHideBars;
        AskMarkCompleted = s.ReaderAskMarkCompleted;
        PreloadPages = s.ReaderPreloadPages;
        StripGaps = s.ReaderStripGaps;
        CropBorders = s.ReaderCropBorders;
        KeepScreenOn = s.ReaderKeepScreenOn;
    }

    partial void OnModeIndexChanged(int value)
    {
        if (value >= 0 && value < Modes.Length)
        {
            Update(s => s with { ReaderDefaultMode = Modes[value] });
        }
    }

    partial void OnLayoutIndexChanged(int value)
    {
        if (value >= 0)
        {
            Update(s => s with { ReaderPageLayout = (PageLayout)value });
        }
    }

    partial void OnBackgroundIndexChanged(int value)
    {
        if (value >= 0)
        {
            Update(s => s with { ReaderBackground = (ReaderBackground)value });
        }
    }

    partial void OnScalingIndexChanged(int value)
    {
        if (value >= 0)
        {
            Update(s => s with { ReaderScaling = (PageScaling)value });
        }
    }

    partial void OnZonesIndexChanged(int value)
    {
        if (value >= 0)
        {
            Update(s => s with { ReaderTapZones = (TapZones)value });
        }
    }

    partial void OnInvertZonesChanged(bool value) => Update(s => s with { ReaderInvertTapZones = value });

    partial void OnHideBarsChanged(bool value) => Update(s => s with { ReaderHideBars = value });

    partial void OnAskMarkCompletedChanged(bool value) => Update(s => s with { ReaderAskMarkCompleted = value });

    // The core clamps to 0–10; NumberBox gives NaN when cleared.
    partial void OnPreloadPagesChanged(double value)
    {
        if (!double.IsNaN(value))
        {
            Update(s => s with { ReaderPreloadPages = (byte)Math.Clamp(Math.Round(value), 0, 10) });
        }
    }

    partial void OnStripGapsChanged(bool value) => Update(s => s with { ReaderStripGaps = value });

    partial void OnCropBordersChanged(bool value) => Update(s => s with { ReaderCropBorders = value });

    partial void OnKeepScreenOnChanged(bool value) => Update(s => s with { ReaderKeepScreenOn = value });
}

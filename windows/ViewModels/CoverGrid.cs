namespace Comicly.ViewModels;

/// <summary>
/// W8.5: how many covers fit in a row. It follows the width there is, so a bigger window (or a
/// smaller Ctrl zoom, which leaves the page more room) shows more covers, not bigger ones.
/// </summary>
public static class CoverGrid
{
    /// <summary>The widest a cover's cell gets, in effective pixels.</summary>
    public const double MaxCellWidth = 200;

    public static int Columns(double width) => Math.Max(2, (int)Math.Ceiling(width / MaxCellWidth));

    /// <summary>A cell's width with the row split evenly.</summary>
    public static double CellWidth(double width) => Math.Max(80, Math.Floor(width / Columns(width)) - 4);
}

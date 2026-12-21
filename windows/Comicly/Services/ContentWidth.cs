using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>
/// W8.6: a page's content stops growing at a set width and stays centred. Set on the page's root grid:
/// its rows get wider side margins, and lists and scroll viewers wider padding instead, so their
/// scroll bar stays at the window's edge and the wheel works beside the content too.
/// </summary>
public static class ContentWidth
{
    /// <summary>The margin every page keeps on each side (PageHeaderMargin, PageContentMargin).</summary>
    private const double PageMargin = 36;

    public static readonly DependencyProperty MaxProperty = DependencyProperty.RegisterAttached(
        "Max", typeof(double), typeof(ContentWidth), new PropertyMetadata(0d, OnMaxChanged));

    /// <summary>
    /// Whether the limit is measured on screen rather than in the zoomed page: zooming out then fits
    /// more covers in the same width instead of shrinking the whole block.
    /// </summary>
    public static readonly DependencyProperty FollowsZoomProperty = DependencyProperty.RegisterAttached(
        "FollowsZoom", typeof(bool), typeof(ContentWidth), new PropertyMetadata(false));

    private static readonly DependencyProperty OriginalProperty = DependencyProperty.RegisterAttached(
        "Original", typeof(object), typeof(ContentWidth), new PropertyMetadata(null));

    public static double GetMax(DependencyObject o) => (double)o.GetValue(MaxProperty);

    public static void SetMax(DependencyObject o, double value) => o.SetValue(MaxProperty, value);

    public static bool GetFollowsZoom(DependencyObject o) => (bool)o.GetValue(FollowsZoomProperty);

    public static void SetFollowsZoom(DependencyObject o, bool value) => o.SetValue(FollowsZoomProperty, value);

    /// <summary>What to add on each side of a page this wide.</summary>
    public static double Extra(double width, double max) => Math.Max(0, Math.Ceiling((width - max - 2 * PageMargin) / 2));

    private static void OnMaxChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is Panel root)
        {
            root.SizeChanged -= OnSizeChanged;
            root.SizeChanged += OnSizeChanged;
        }
    }

    private static void OnSizeChanged(object sender, SizeChangedEventArgs e)
    {
        var root = (Panel)sender;
        var max = GetMax(root) / (GetFollowsZoom(root) ? App.MainWindow.UiZoom : 1);
        var extra = Extra(root.ActualWidth, max);
        foreach (var row in root.Children.OfType<FrameworkElement>())
        {
            var scrolls = row is ListViewBase or ScrollViewer;
            if (row.GetValue(OriginalProperty) is not Thickness original)
            {
                original = scrolls ? ((Control)row).Padding : row.Margin;
                row.SetValue(OriginalProperty, original);
            }
            var sides = new Thickness(original.Left + extra, original.Top, original.Right + extra, original.Bottom);
            if (scrolls)
            {
                ((Control)row).Padding = sides;
            }
            else
            {
                row.Margin = sides;
            }
        }
    }
}

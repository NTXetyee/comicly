using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Foundation;

namespace Comicly.Controls;

/// <summary>Lays its children out at Width × <see cref="Ratio"/> (covers: 1.5 = 2:3), whatever they contain.</summary>
public sealed partial class AspectRatioPanel : Panel
{
    public double Ratio { get; set; } = 1.5;

    /// <summary>Width used when the parent offers unlimited width (e.g. horizontal stacks).</summary>
    public double FallbackWidth { get; set; } = 120;

    protected override Size MeasureOverride(Size availableSize)
    {
        var width = double.IsInfinity(availableSize.Width) ? FallbackWidth : availableSize.Width;
        var size = new Size(width, width * Ratio);
        foreach (var child in Children)
        {
            child.Measure(size);
        }
        return size;
    }

    protected override Size ArrangeOverride(Size finalSize)
    {
        var size = new Size(finalSize.Width, finalSize.Width * Ratio);
        foreach (var child in Children)
        {
            child.Arrange(new Rect(new Point(0, 0), size));
        }
        return size;
    }
}

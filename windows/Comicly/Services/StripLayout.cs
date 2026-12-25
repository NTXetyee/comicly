using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Foundation;

namespace Comicly.Services;

/// <summary>
/// W33: the long strip's layout. StackLayout guesses the height of pages it hasn't realized from the
/// ones it has, so the strip's height changed whenever a page was realized or recycled and the view
/// jumped while scrolling. Here every page has a known height: image pages from their proportions
/// (<see cref="ImageHeight"/>, an estimate until the page has loaded), text pages from their last
/// measure. Only pages near the viewport are realized.
/// </summary>
public sealed class StripLayout : VirtualizingLayout
{
    private readonly Dictionary<int, double> _measured = [];
    private readonly List<int> _realized = [];
    private double _spacing;

    /// <summary>Height of an image page at a width, or null for a text page.</summary>
    public Func<int, double, double?> ImageHeight { get; set; } = (_, _) => null;

    public double Spacing
    {
        get => _spacing;
        set
        {
            _spacing = value;
            InvalidateMeasure();
        }
    }

    /// <summary>A page's height changed (its image loaded).</summary>
    public void Refresh() => InvalidateMeasure();

    /// <summary>New chapter: forget measured text heights.</summary>
    public void Reset()
    {
        _measured.Clear();
        InvalidateMeasure();
    }

    private double _width;
    private int _count;

    /// <summary>Top of a page in the strip's own units (as last laid out).</summary>
    public double TopOf(int index)
    {
        double y = 0;
        for (var i = 0; i < Math.Min(index, _count); i++)
        {
            y += HeightOf(i, _width) + _spacing;
        }
        return y;
    }

    /// <summary>Top of every page at a width, and the height of them all together.</summary>
    public (double[] Tops, double Total) Tops(int count, double width)
    {
        var tops = new double[count];
        double y = 0;
        for (var i = 0; i < count; i++)
        {
            tops[i] = y;
            y += HeightOf(i, width) + (i < count - 1 ? _spacing : 0);
        }
        return (tops, y);
    }

    /// <summary>The page at a height in the strip (the last one whose top is at or above it).</summary>
    public int IndexAt(double y)
    {
        double top = 0;
        for (var i = 0; i < _count; i++)
        {
            top += HeightOf(i, _width) + _spacing;
            if (top > y)
            {
                return i;
            }
        }
        return _count - 1;
    }

    private double HeightOf(int index, double width) =>
        ImageHeight(index, width) ?? (_measured.TryGetValue(index, out var h) ? h : 160);

    protected override Size MeasureOverride(VirtualizingLayoutContext context, Size availableSize)
    {
        var width = double.IsInfinity(availableSize.Width) ? 900 : availableSize.Width;
        _width = width;
        _count = context.ItemCount;
        var window = context.RealizationRect;
        var keep = new List<int>();
        double y = 0;
        for (var i = 0; i < context.ItemCount; i++)
        {
            var height = HeightOf(i, width);
            if (y + height >= window.Y && y <= window.Y + window.Height)
            {
                var element = context.GetOrCreateElementAt(i);
                element.Measure(new Size(width, ImageHeight(i, width) ?? double.PositiveInfinity));
                if (ImageHeight(i, width) is null)
                {
                    height = _measured[i] = element.DesiredSize.Height;
                }
                keep.Add(i);
            }
            y += height + (i < context.ItemCount - 1 ? _spacing : 0);
        }
        foreach (var old in _realized.Except(keep).Where(i => i < context.ItemCount))
        {
            context.RecycleElement(context.GetOrCreateElementAt(old));
        }
        _realized.Clear();
        _realized.AddRange(keep);
        return new Size(width, y);
    }

    protected override Size ArrangeOverride(VirtualizingLayoutContext context, Size finalSize)
    {
        var width = finalSize.Width;
        double y = 0;
        for (var i = 0; i < context.ItemCount; i++)
        {
            var height = HeightOf(i, width);
            if (_realized.Contains(i))
            {
                context.GetOrCreateElementAt(i).Arrange(new Rect(0, y, width, height));
            }
            y += height + _spacing;
        }
        return finalSize;
    }

    protected override void OnItemsChangedCore(VirtualizingLayoutContext context, object source, System.Collections.Specialized.NotifyCollectionChangedEventArgs args)
    {
        // Pages are only ever appended after a clear, so indices of realized pages stay valid on Add.
        if (args.Action != System.Collections.Specialized.NotifyCollectionChangedAction.Add)
        {
            _realized.Clear();
            _measured.Clear();
        }
        InvalidateMeasure();
    }
}

using Comicly.Services;
using Xunit;

namespace Comicly.Tests;

/// <summary>W11: the speed a right-drag is let go with.</summary>
public class DragSpeedTests
{
    private static DragSpeed Drag(double seconds, double every, Func<double, (double X, double Y)> at)
    {
        var drag = new DragSpeed();
        drag.Start(10, at(0).X, at(0).Y);
        for (var t = every; t <= seconds + 1e-9; t += every)
        {
            drag.Add(10 + t, at(t).X, at(t).Y);
        }
        return drag;
    }

    [Theory]
    [InlineData(0.001)] // a 1000 Hz mouse
    [InlineData(0.008)]
    [InlineData(0.016)]
    public void A_steady_drag_has_its_speed(double every)
    {
        var (x, y) = Drag(0.3, every, t => (-500 * t, 3000 * t)).At(10.305);
        Assert.Equal(-500, x, 1.0);
        Assert.Equal(3000, y, 1.0);
    }

    [Fact]
    public void Only_the_end_of_the_drag_counts()
    {
        // Slow at first, then a flick back up.
        var (_, y) = Drag(0.5, 0.008, t => (0, t < 0.4 ? 200 * t : 80 - 4000 * (t - 0.4))).At(10.5);
        Assert.Equal(-4000, y, 1.0);
    }

    [Fact]
    public void Held_still_before_letting_go_it_stays()
    {
        Assert.Equal((0, 0), Drag(0.3, 0.008, t => (0, 3000 * t)).At(10.4));
        // Trembling after a rest: only what came after it counts.
        var drag = Drag(0.3, 0.008, t => (0, 3000 * t));
        drag.Add(10.6, 0, 901);
        Assert.Equal((0, 0), drag.At(10.601));
    }

    [Fact]
    public void A_click_and_repeated_reports_have_no_speed()
    {
        var drag = new DragSpeed();
        drag.Start(5, 100, 100);
        Assert.Equal((0, 0), drag.At(5.01));
        drag.Add(5, 300, 300);
        Assert.Equal((0, 0), drag.At(5.01));
    }
}

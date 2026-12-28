namespace Comicly.Services;

/// <summary>
/// How fast the pointer was going when a drag was let go (W11), from its last moves. A drag that
/// came to rest first has no speed: the page stays where it was put.
/// </summary>
public sealed class DragSpeed
{
    /// <summary>The moves that count, in seconds before the last one.</summary>
    private const double Window = 0.05;

    /// <summary>Without a move for this long the pointer was at rest.</summary>
    private const double Rest = 0.04;

    private readonly List<(double T, double X, double Y)> _moves = [];

    public void Start(double seconds, double x, double y)
    {
        _moves.Clear();
        Add(seconds, x, y);
    }

    public void Add(double seconds, double x, double y)
    {
        // The same move can be reported twice, or late.
        if (_moves.Count > 0 && seconds <= _moves[^1].T)
        {
            return;
        }
        if (_moves.Count > 0 && seconds - _moves[^1].T > Rest)
        {
            _moves.Clear();
        }
        _moves.RemoveAll(m => seconds - m.T > Window);
        _moves.Add((seconds, x, y));
    }

    /// <summary>The speed in units a second: the line that fits the last moves best.</summary>
    public (double X, double Y) At(double seconds)
    {
        if (_moves.Count < 2 || seconds - _moves[^1].T > Rest)
        {
            return (0, 0);
        }
        var t = _moves.Average(m => m.T);
        var (x, y) = (_moves.Average(m => m.X), _moves.Average(m => m.Y));
        var spread = _moves.Sum(m => (m.T - t) * (m.T - t));
        return spread < 1e-9 ? (0, 0)
            : (_moves.Sum(m => (m.T - t) * (m.X - x)) / spread, _moves.Sum(m => (m.T - t) * (m.Y - y)) / spread);
    }
}

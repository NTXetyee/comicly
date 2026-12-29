using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Input;

namespace Comicly.Services;

/// <summary>Diagnostic: with COMICLY_INPUT_LOG=1, reader pointer and scroll events go to input.log in the data folder.</summary>
internal static class InputLog
{
    public static readonly bool On = Environment.GetEnvironmentVariable("COMICLY_INPUT_LOG") == "1";

    private static readonly System.Text.StringBuilder Lines = new();
    private static Timer? _writer;

    // Written a few times a second on another thread: a file write per event would itself hold up the frames.
    public static void Write(string line)
    {
        if (!On)
        {
            return;
        }
        lock (Lines)
        {
            Lines.Append($"{DateTimeOffset.Now:HH:mm:ss.fff} {line}\n");
            _writer ??= new Timer(_ => Flush(), null, 200, 200);
        }
    }

    private static void Flush()
    {
        string lines;
        lock (Lines)
        {
            lines = Lines.ToString();
            Lines.Clear();
        }
        try
        {
            if (lines.Length > 0)
            {
                File.AppendAllText(Path.Combine(App.DataDirectory, "input.log"), lines);
            }
        }
        catch (IOException)
        {
        }
    }

    public static void Pointer(string what, PointerRoutedEventArgs e, UIElement root)
    {
        var p = e.GetCurrentPoint(root);
        Write($"{what} {p.PointerDeviceType} id={p.PointerId} t={p.Timestamp / 1000} kind={p.Properties.PointerUpdateKind} right={p.Properties.IsRightButtonPressed} mid={p.Properties.IsMiddleButtonPressed} wheel={p.Properties.MouseWheelDelta} sideways={p.Properties.IsHorizontalMouseWheel} keys={e.KeyModifiers} handled={e.Handled} src={e.OriginalSource?.GetType().Name} at={p.Position.X:F0},{p.Position.Y:F0}");
    }
}

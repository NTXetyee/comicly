using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Input;

namespace Comicly.Services;

/// <summary>Diagnostic: with COMICLY_INPUT_LOG=1, reader pointer and scroll events go to input.log in the data folder.</summary>
internal static class InputLog
{
    public static readonly bool On = Environment.GetEnvironmentVariable("COMICLY_INPUT_LOG") == "1";

    public static void Write(string line)
    {
        if (!On)
        {
            return;
        }
        try
        {
            File.AppendAllText(Path.Combine(App.DataDirectory, "input.log"), $"{DateTimeOffset.Now:HH:mm:ss.fff} {line}\n");
        }
        catch (IOException)
        {
        }
    }

    public static void Pointer(string what, PointerRoutedEventArgs e, UIElement root)
    {
        var p = e.GetCurrentPoint(root);
        Write($"{what} kind={p.Properties.PointerUpdateKind} mid={p.Properties.IsMiddleButtonPressed} wheel={p.Properties.MouseWheelDelta} handled={e.Handled} src={e.OriginalSource?.GetType().Name} at={p.Position.X:F0},{p.Position.Y:F0}");
    }
}

using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Comicly.Services;

/// <summary>
/// B16 (2026-12-17): a search box inside a dialog keeps Esc to itself, so the dialog never closes.
/// Esc in an empty box closes the dialog it sits in; with text in it, the first Esc still clears it.
/// </summary>
public static class DialogEscape
{
    public static void Attach(AutoSuggestBox box) =>
        box.PreviewKeyDown += (_, e) => OnPreviewKeyDown(box, box.Text, e);

    public static void Attach(TextBox box) =>
        box.PreviewKeyDown += (_, e) => OnPreviewKeyDown(box, box.Text, e);

    private static void OnPreviewKeyDown(DependencyObject box, string? text, KeyRoutedEventArgs e)
    {
        if (e.Key != Windows.System.VirtualKey.Escape || !string.IsNullOrEmpty(text))
        {
            return;
        }
        if (FindDialog(box) is { } dialog)
        {
            e.Handled = true;
            dialog.Hide();
        }
    }

    private static ContentDialog? FindDialog(DependencyObject start)
    {
        for (var node = start; node is not null; node = VisualTreeHelper.GetParent(node))
        {
            if (node is ContentDialog dialog)
            {
                return dialog;
            }
        }
        return null;
    }
}

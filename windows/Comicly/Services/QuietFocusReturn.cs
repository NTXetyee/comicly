using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Comicly.Services;

/// <summary>
/// When a dialog, menu or flyout closes, WinUI hands focus back to the control that opened it as
/// keyboard focus, which pops that control's tooltip up away from the pointer, where it stays until
/// the mouse moves (B13, B23). Focus coming back from a popup is made programmatic instead: the
/// control still has focus (Tab and Enter keep working), but no tooltip opens.
/// </summary>
internal static class QuietFocusReturn
{
    public static void Attach(FrameworkElement root)
    {
        root.GettingFocus += (_, e) =>
        {
            if (e.FocusState != FocusState.Keyboard || e.NewFocusedElement is not UIElement target) return;
            if (e.OldFocusedElement is DependencyObject old && IsInside(old, root)) return;
            if (!e.TryCancel()) return;
            root.DispatcherQueue.TryEnqueue(() =>
            {
                if (target is Microsoft.UI.Xaml.Controls.Control c) c.Focus(FocusState.Programmatic);
                else target.Focus(FocusState.Programmatic);
            });
        };
    }

    private static bool IsInside(DependencyObject element, DependencyObject root)
    {
        for (var e = element; e is not null; e = VisualTreeHelper.GetParent(e))
            if (ReferenceEquals(e, root)) return true;
        return false;
    }
}

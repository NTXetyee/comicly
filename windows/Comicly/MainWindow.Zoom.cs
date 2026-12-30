using Comicly.Views;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Comicly;

/// <summary>
/// UI zoom, like a browser's: Ctrl+wheel, Ctrl+plus, Ctrl+minus and Ctrl+0 make the pages larger or
/// smaller. The title bar and the navigation pane stay as they are. In the reader the same keys
/// zoom the comic page instead (it has its own Ctrl+wheel zoom, W14). The level is kept on this
/// device; a "110%" button in the title bar shows it while it isn't 100% and changes or resets it
/// with the mouse.
/// </summary>
public sealed partial class MainWindow
{
    private static readonly double[] ZoomSteps = [0.5, 0.67, 0.75, 0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2];

    private double _uiZoom = 1;

    /// <summary>The pages' zoom (1 = 100%).</summary>
    public double UiZoom => _uiZoom;

    private void InitZoom()
    {
        _uiZoom = ZoomSteps.Contains(App.Prefs.UiZoom) ? App.Prefs.UiZoom : 1;
        foreach (var key in new[] { VirtualKey.Add, (VirtualKey)187 })
        {
            AddZoomKey(key, +1);
        }
        foreach (var key in new[] { VirtualKey.Subtract, (VirtualKey)189 })
        {
            AddZoomKey(key, -1);
        }
        foreach (var key in new[] { VirtualKey.Number0, VirtualKey.NumberPad0 })
        {
            AddZoomKey(key, 0);
        }
        RootGrid.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler(OnZoomWheel), true);
        ApplyZoom();
    }

    private void AddZoomKey(VirtualKey key, int step)
    {
        var accelerator = new KeyboardAccelerator { Key = key, Modifiers = VirtualKeyModifiers.Control };
        accelerator.Invoked += (_, args) =>
        {
            args.Handled = true;
            if (!OnboardingVisible)
            {
                Zoom(step);
            }
        };
        RootGrid.KeyboardAccelerators.Add(accelerator);
    }

    private bool InReader => ContentFrame.Content is ReaderPage;

    /// <summary>One step in (+1), out (-1), or back to 100% (0).</summary>
    private void Zoom(int step)
    {
        if (ContentFrame.Content is ReaderPage reader)
        {
            reader.ZoomPage(step);
            return;
        }
        var index = Array.IndexOf(ZoomSteps, _uiZoom);
        var next = step == 0 ? 1 : ZoomSteps[Math.Clamp(index + step, 0, ZoomSteps.Length - 1)];
        if (next == _uiZoom)
        {
            return;
        }
        _uiZoom = next;
        App.Prefs.UiZoom = next;
        App.Prefs.Save();
        ApplyZoom();
    }

    // The wheel event reaches the window after the page; a scroll viewer doesn't scroll with Ctrl
    // held, so nothing has moved. The reader handles Ctrl+wheel itself.
    private void OnZoomWheel(object sender, PointerRoutedEventArgs e)
    {
        if (!e.KeyModifiers.HasFlag(VirtualKeyModifiers.Control) || InReader || OnboardingVisible)
        {
            return;
        }
        var delta = e.GetCurrentPoint(RootGrid).Properties.MouseWheelDelta;
        if (delta != 0)
        {
            e.Handled = true;
            Zoom(Math.Sign(delta));
        }
    }

    private void OnZoomHostSizeChanged(object sender, SizeChangedEventArgs e) => ApplyZoom();

    private void ApplyZoom()
    {
        var zoom = InReader ? 1 : _uiZoom;
        var width = ZoomHost.ActualWidth;
        var height = ZoomHost.ActualHeight;
        if (width > 0 && height > 0)
        {
            ContentFrame.Width = width / zoom;
            ContentFrame.Height = height / zoom;
        }
        ContentFrame.RenderTransform = zoom == 1 ? null : new ScaleTransform { ScaleX = zoom, ScaleY = zoom };
        var text = $"{Math.Round(_uiZoom * 100)}%";
        ZoomText.Text = text;
        ZoomFlyoutText.Text = text;
        ZoomButton.Visibility = _uiZoom != 1 && !InReader ? Visibility.Visible : Visibility.Collapsed;
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(ZoomButton, L.F($"Zoom {text}"));
    }

    private void OnZoomInClick(object sender, RoutedEventArgs e) => Zoom(+1);

    private void OnZoomOutClick(object sender, RoutedEventArgs e) => Zoom(-1);

    private void OnZoomResetClick(object sender, RoutedEventArgs e)
    {
        Zoom(0);
        ZoomButton.Flyout.Hide();
    }
}

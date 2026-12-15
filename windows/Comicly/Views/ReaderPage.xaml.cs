using Comicly.ViewModels;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

/// <summary>Alpha reader: pages of one chapter top to bottom, previous / next chapter, full screen.</summary>
public sealed partial class ReaderPage : Page
{
    public ReaderViewModel ViewModel { get; private set; } = null!;

    public ReaderPage()
    {
        InitializeComponent();
        KeyboardAccelerators.Add(Accelerator(Windows.System.VirtualKey.F11, (_, _) => ToggleFullScreen()));
        KeyboardAccelerators.Add(Accelerator(Windows.System.VirtualKey.Escape, (_, _) =>
        {
            if (IsFullScreen)
            {
                ToggleFullScreen();
            }
            else
            {
                App.MainWindow.GoBack();
            }
        }));
    }

    private static KeyboardAccelerator Accelerator(Windows.System.VirtualKey key, Action<KeyboardAccelerator, KeyboardAcceleratorInvokedEventArgs> action)
    {
        var a = new KeyboardAccelerator { Key = key };
        a.Invoked += (s, e) =>
        {
            e.Handled = true;
            action(s, e);
        };
        return a;
    }

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel = new ReaderViewModel(App.Core, (ReaderRef)e.Parameter);
        Bindings.Update();
        await ViewModel.LoadAsync();
        await ScrollToPendingAsync();
    }

    // Resume: bring the saved page to the top once the repeater has laid out the chapter.
    private async Task ScrollToPendingAsync()
    {
        var page = ViewModel.PendingScrollPage;
        if (page < 0)
        {
            return;
        }
        await Task.Yield();
        PageList.UpdateLayout();
        var element = PageList.GetOrCreateElement(page);
        element.UpdateLayout();
        element.StartBringIntoView(new BringIntoViewOptions { AnimationDesired = false, VerticalAlignmentRatio = 0 });
        ViewModel.ScrolledToPending();
    }

    // The page on screen is the last one whose top is above the middle of the viewport; at the very
    // bottom it is the last page (which marks the chapter read).
    private async void OnViewChanged(object? sender, ScrollViewerViewChangedEventArgs e)
    {
        if (ViewModel is null || ViewModel.Pages.Count == 0 || ViewModel.PendingScrollPage >= 0)
        {
            return;
        }
        int page;
        if (Scroller.ScrollableHeight > 0 && Scroller.VerticalOffset >= Scroller.ScrollableHeight - 2)
        {
            page = ViewModel.Pages.Count - 1;
        }
        else
        {
            page = -1;
            var middle = Scroller.ViewportHeight / 2;
            for (var i = 0; i < ViewModel.Pages.Count; i++)
            {
                if (PageList.TryGetElement(i) is not { } element)
                {
                    continue;
                }
                var top = element.TransformToVisual(Scroller).TransformPoint(default).Y;
                if (top <= middle)
                {
                    page = i;
                }
                else if (page >= 0)
                {
                    break;
                }
            }
        }
        if (page >= 0)
        {
            await ViewModel.ReportPageAsync(page);
        }
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        _ = ViewModel.FlushProgressAsync();
        if (IsFullScreen)
        {
            ToggleFullScreen();
        }
    }

    private async void OnNextClick(object sender, RoutedEventArgs e)
    {
        Scroller.ChangeView(0, 0, 1, disableAnimation: true);
        await ViewModel.NextAsync();
        await ScrollToPendingAsync();
    }

    private async void OnPreviousClick(object sender, RoutedEventArgs e)
    {
        Scroller.ChangeView(0, 0, 1, disableAnimation: true);
        await ViewModel.PreviousAsync();
        await ScrollToPendingAsync();
    }

    private void OnFullScreenClick(object sender, RoutedEventArgs e) => ToggleFullScreen();

    private static bool IsFullScreen => App.MainWindow.AppWindow.Presenter.Kind == AppWindowPresenterKind.FullScreen;

    private static void ToggleFullScreen() =>
        App.MainWindow.AppWindow.SetPresenter(IsFullScreen ? AppWindowPresenterKind.Default : AppWindowPresenterKind.FullScreen);
}

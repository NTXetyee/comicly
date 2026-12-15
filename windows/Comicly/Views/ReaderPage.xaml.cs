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
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        if (IsFullScreen)
        {
            ToggleFullScreen();
        }
    }

    private async void OnNextClick(object sender, RoutedEventArgs e)
    {
        Scroller.ChangeView(0, 0, 1, disableAnimation: true);
        await ViewModel.NextAsync();
    }

    private async void OnPreviousClick(object sender, RoutedEventArgs e)
    {
        Scroller.ChangeView(0, 0, 1, disableAnimation: true);
        await ViewModel.PreviousAsync();
    }

    private void OnFullScreenClick(object sender, RoutedEventArgs e) => ToggleFullScreen();

    private static bool IsFullScreen => App.MainWindow.AppWindow.Presenter.Kind == AppWindowPresenterKind.FullScreen;

    private static void ToggleFullScreen() =>
        App.MainWindow.AppWindow.SetPresenter(IsFullScreen ? AppWindowPresenterKind.Default : AppWindowPresenterKind.FullScreen);
}

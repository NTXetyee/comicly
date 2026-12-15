using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Views;

public sealed partial class AboutPage : Page
{
    public AboutPage()
    {
        InitializeComponent();
    }

    public AboutViewModel ViewModel { get; } = new(typeof(App).Assembly);

    public string[] Crumbs { get; } = ["Settings", "About"];

    public IconElement OpenIcon => new FontIcon { Glyph = "" };

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnLinkClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: string url } && Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            await Windows.System.Launcher.LaunchUriAsync(uri);
        }
    }

    private void OnComingSoonClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: string title })
        {
            App.MainWindow.NavigateSub(typeof(ComingSoonPage), new ComingSoonInfo(title, "a later version"));
        }
    }
}

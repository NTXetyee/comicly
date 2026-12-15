using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class AdvancedPage : Page
{
    public AdvancedPage()
    {
        InitializeComponent();
    }

    public string[] Crumbs { get; } = ["Settings", "Advanced"];

    protected override void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        DeveloperSection.Visibility = App.Prefs.DeveloperMode ? Visibility.Visible : Visibility.Collapsed;
        DemoToggle.IsOn = App.Prefs.DemoSources;
    }

    private void OnDemoToggled(object sender, RoutedEventArgs e)
    {
        if (App.Prefs.DemoSources != DemoToggle.IsOn)
        {
            App.Prefs.DemoSources = DemoToggle.IsOn;
            App.Prefs.Save();
        }
    }

    private void OnHideDeveloperClick(object sender, RoutedEventArgs e)
    {
        App.Prefs.DeveloperMode = false;
        App.Prefs.Save();
        DeveloperSection.Visibility = Visibility.Collapsed;
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

using Comicly.ViewModels;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class ComingSoonPage : Page
{
    public ComingSoonPage()
    {
        InitializeComponent();
    }

    public ComingSoonInfo Info { get; private set; } = new("Coming soon", "a later version");

    protected override void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        if (e.Parameter is ComingSoonInfo info)
        {
            Info = info;
        }
        Crumbs.ItemsSource = Info.Section is { } section ? new[] { section, Info.Title } : new[] { Info.Title };
        Empty.Title = Info.Heading;
        Empty.Text = Info.Text;
        Empty.Refresh();
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

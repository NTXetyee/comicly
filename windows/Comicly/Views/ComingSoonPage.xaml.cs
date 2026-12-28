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
        // Section may be a path ("Settings › About"); each part is a crumb (B23).
        Crumbs.ItemsSource = Info.Section is { } section
            ? [.. section.Split(" › "), Info.Title]
            : new[] { Info.Title };
        Empty.Title = Info.Heading;
        Empty.Text = Info.Text;
        Empty.Refresh();
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        // Each crumb is one page further back.
        var steps = ((IList<string>)Crumbs.ItemsSource).Count - 1 - args.Index;
        for (var i = 0; i < steps; i++)
        {
            App.MainWindow.GoBack();
        }
    }
}

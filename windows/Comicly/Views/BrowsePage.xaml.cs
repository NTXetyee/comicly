using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Views;

public sealed partial class BrowsePage : Page
{
    public BrowsePage()
    {
        InitializeComponent();
    }

    private void OnAddSourceListClick(object sender, RoutedEventArgs e) =>
        App.MainWindow.NavigateSub(typeof(ComingSoonPage), ComingSoonInfo.From(SettingsCatalog.Find("lists")!));
}

using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class AppearancePage : Page
{
    public AppearancePage()
    {
        InitializeComponent();
    }

    public AppearanceViewModel ViewModel { get; } = new(App.Core);

    public string[] Crumbs { get; } = [L.T("Settings"), L.T("Appearance")];

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel.SystemIsDark = Application.Current.RequestedTheme == ApplicationTheme.Dark;
        LanguageBox.SelectedIndex = Math.Max(0, Array.IndexOf(Services.AppLanguage.Choices, App.Prefs.Language));
        await ViewModel.LoadAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        ViewModel.Dispose();
    }

    private void OnLanguagePicked(object sender, SelectionChangedEventArgs e)
    {
        var picked = Services.AppLanguage.Choices[Math.Max(0, LanguageBox.SelectedIndex)];
        if (picked != App.Prefs.Language)
        {
            App.Prefs.Language = picked;
            App.Prefs.Save();
        }
        var restart = Services.AppLanguage.NeedsRestart(picked);
        RestartButton.Visibility = restart ? Visibility.Visible : Visibility.Collapsed;
        LanguageCard.Description = restart ? L.T("Applies when Comicly restarts.") : null;
    }

    private void OnRestartClick(object sender, RoutedEventArgs e) => Services.AppLanguage.Restart();

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }
}

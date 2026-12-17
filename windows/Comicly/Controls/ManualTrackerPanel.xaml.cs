using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Body of the M7 (edit) and M8 (track) dialogs for a tracker edited by hand.</summary>
public sealed partial class ManualTrackerPanel : UserControl
{
    public ManualTrackerPanel(ManualTrackerViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
        Services.DialogEscape.Attach(SearchBox);
    }

    public ManualTrackerViewModel ViewModel { get; }

    /// <summary>Raised after tracking stopped, so the dialog can close.</summary>
    public event EventHandler? Stopped;

    private async void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        await ViewModel.SearchAsync(args.QueryText);

    private void OnUseLocalClick(object sender, RoutedEventArgs e) => ViewModel.UseLocal();

    private async void OnStopConfirmClick(object sender, RoutedEventArgs e)
    {
        StopFlyout.Hide();
        if (await ViewModel.StopAsync(AlsoRemove.IsChecked == true))
        {
            Stopped?.Invoke(this, EventArgs.Empty);
        }
    }
}

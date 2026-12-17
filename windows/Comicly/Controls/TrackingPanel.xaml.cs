using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Body of the tracking sheet (M6/M8).</summary>
public sealed partial class TrackingPanel : UserControl
{
    public TrackingPanel(TrackingSheetViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
        Services.DialogEscape.Attach(Search);
    }

    public TrackingSheetViewModel ViewModel { get; }

    /// <summary>Raised after the title was taken off the tracker, so the dialog can close.</summary>
    public event EventHandler? Removed;

    /// <summary>Connect, Track or Edit on another tracker: the dialog closes and opens that step.</summary>
    public event EventHandler<OtherTrackerRow>? OtherRequested;

    private void OnOtherClick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is OtherTrackerRow row)
        {
            OtherRequested?.Invoke(this, row);
        }
    }

    private async void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        await ViewModel.SearchAsync(args.QueryText);

    private async void OnRemoveConfirmClick(object sender, RoutedEventArgs e)
    {
        RemoveFlyout.Hide();
        if (await ViewModel.RemoveAsync())
        {
            Removed?.Invoke(this, EventArgs.Empty);
        }
    }
}

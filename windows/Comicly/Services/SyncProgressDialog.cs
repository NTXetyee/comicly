using Comicly.Controls;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>
/// The sync progress screen as a dialog (Settings › Tracking: after connecting or switching the
/// preferred tracker, and from its "Sync progress" row). Closing it leaves the work running.
/// </summary>
public static class SyncProgressDialog
{
    public static async Task ShowAsync(FrameworkElement owner, bool pull)
    {
        using var vm = new SyncProgressViewModel(App.Core, App.Sync, App.Core.Preferred);
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = vm.Title,
            Content = new ScrollViewer { Content = new SyncProgressPanel(vm), MaxHeight = 620 },
            CloseButtonText = vm.CloseText,
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = owner.ActualTheme,
        };
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(SyncProgressViewModel.CloseText))
            {
                dialog.CloseButtonText = vm.CloseText;
            }
        };
        var shown = dialog.ShowAsync();
        _ = vm.StartAsync(pull);
        await shown;
    }
}

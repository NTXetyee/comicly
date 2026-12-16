using Comicly.Controls;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>The tracking sheet (M6) from the title page's tracker tile.</summary>
public static class TrackingDialogs
{
    /// <summary>True when something was changed (saved, tracked or removed).</summary>
    public static async Task<bool> TrackingAsync(FrameworkElement owner, long titleId, string title)
    {
        var vm = new TrackingSheetViewModel(App.Core, titleId, title);
        await vm.LoadAsync();
        var panel = new TrackingPanel(vm);
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = $"Tracking · {title}",
            Content = new ScrollViewer { Content = panel, MaxHeight = 620 },
            CloseButtonText = "Close",
            RequestedTheme = owner.ActualTheme,
        };
        void UpdateButtons()
        {
            if (vm.IsTracked)
            {
                dialog.PrimaryButtonText = vm.IsRemoved ? "" : "Save";
                dialog.IsPrimaryButtonEnabled = vm.HasChanges;
                dialog.DefaultButton = ContentDialogButton.Primary;
            }
            else if (vm.IsSignedIn)
            {
                dialog.PrimaryButtonText = "Track";
                dialog.IsPrimaryButtonEnabled = vm.CanTrack;
                dialog.DefaultButton = ContentDialogButton.Primary;
            }
            else
            {
                dialog.PrimaryButtonText = "";
            }
        }
        UpdateButtons();
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName is nameof(TrackingSheetViewModel.HasChanges) or nameof(TrackingSheetViewModel.CanTrack)
                or nameof(TrackingSheetViewModel.IsTracked) or nameof(TrackingSheetViewModel.Entry) or nameof(TrackingSheetViewModel.IsSignedIn))
            {
                UpdateButtons();
            }
        };
        var changed = false;
        panel.Removed += (_, _) =>
        {
            changed = true;
            dialog.Hide();
        };
        dialog.PrimaryButtonClick += async (_, args) =>
        {
            var deferral = args.GetDeferral();
            var ok = vm.IsTracked ? await vm.SaveAsync() : await vm.TrackAsync();
            if (ok)
            {
                changed = true;
            }
            else
            {
                args.Cancel = true;
            }
            deferral.Complete();
        };
        await dialog.ShowAsync();
        return changed;
    }
}

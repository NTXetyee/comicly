using Comicly.Controls;
using Comicly.Core;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>The tracking sheet (M6) from the title page's tracker tile, and its M7/M8 steps.</summary>
public static class TrackingDialogs
{
    /// <summary>True when something was changed (saved, tracked or removed).</summary>
    public static async Task<bool> TrackingAsync(FrameworkElement owner, long titleId, string title)
    {
        var changed = false;
        while (true)
        {
            var (sheetChanged, request) = await SheetAsync(owner, titleId, title);
            changed |= sheetChanged;
            if (request?.Info is not { } info)
            {
                return changed;
            }
            switch (request.Action)
            {
                case OtherTrackerAction.Connect:
                    if (info.Tracker == Tracker.MyAnimeList)
                    {
                        await Views.TrackingSettingsPage.SignInMalAsync(owner);
                    }
                    else if (info.Tracker is Tracker.Kitsu or Tracker.MangaUpdates or Tracker.MangaDex)
                    {
                        await Views.TrackingSettingsPage.SignInPasswordAsync(owner, info.Tracker);
                    }
                    break;
                case OtherTrackerAction.Track:
                case OtherTrackerAction.Edit:
                    changed |= await ManualAsync(owner, titleId, title, info);
                    break;
            }
            // Back to the sheet, which shows the new state.
        }
    }

    private static async Task<(bool Changed, OtherTrackerRow? Request)> SheetAsync(FrameworkElement owner, long titleId, string title)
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
        OtherTrackerRow? request = null;
        panel.Removed += (_, _) =>
        {
            changed = true;
            dialog.Hide();
        };
        panel.OtherRequested += (_, row) =>
        {
            request = row;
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
        return (changed, request);
    }

    /// <summary>M7 (edit) or M8 (track) for a tracker edited by hand. True when something was sent.</summary>
    private static async Task<bool> ManualAsync(FrameworkElement owner, long titleId, string title, ManualTracker info)
    {
        var vm = new ManualTrackerViewModel(App.Core, titleId, title, info);
        var panel = new ManualTrackerPanel(vm);
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = vm.IsTracked ? $"{vm.Name} · {title}" : $"Track on {vm.Name}",
            Content = new ScrollViewer { Content = panel, MaxHeight = 620 },
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = owner.ActualTheme,
        };
        void UpdateButtons()
        {
            dialog.PrimaryButtonText = vm.IsTracked ? "Save" : "Track";
            dialog.IsPrimaryButtonEnabled = vm.IsTracked ? vm.Status is not null : vm.CanTrack;
        }
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName is nameof(ManualTrackerViewModel.IsTracked) or nameof(ManualTrackerViewModel.Entry)
                or nameof(ManualTrackerViewModel.CanTrack) or nameof(ManualTrackerViewModel.Status))
            {
                UpdateButtons();
            }
        };
        UpdateButtons();
        var changed = false;
        panel.Stopped += (_, _) =>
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
        _ = vm.LoadAsync();
        await dialog.ShowAsync();
        return changed;
    }
}

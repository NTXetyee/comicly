using Comicly.Controls;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Services;

/// <summary>The Change source (M10) and Move titles dialogs, shared by the title page and the library.</summary>
public static class MigrationDialogs
{
    /// <summary>Returns the moved title's new source and key, or null when cancelled or it failed.</summary>
    public static async Task<(string SourceId, string Key)?> ChangeSourceAsync(FrameworkElement owner, long titleId, string sourceId, string title)
    {
        var vm = new ChangeSourceViewModel(App.Core, titleId, sourceId, title);
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = L.F($"Change source for “{title}”"),
            Content = new ChangeSourcePanel(vm),
            PrimaryButtonText = L.T("Switch"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Primary,
            IsPrimaryButtonEnabled = false,
            RequestedTheme = owner.ActualTheme,
        };
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(ChangeSourceViewModel.CanSwitch) || e.PropertyName == nameof(ChangeSourceViewModel.IsBusy))
            {
                dialog.IsPrimaryButtonEnabled = vm.CanSwitch && !vm.IsBusy;
            }
        };
        dialog.PrimaryButtonClick += async (d, args) =>
        {
            var deferral = args.GetDeferral();
            var result = await vm.SwitchAsync();
            if (result is null)
            {
                args.Cancel = true;
                d.Title = vm.ErrorMessage ?? d.Title;
            }
            deferral.Complete();
        };
        // Esc cancels, even from the search box or the list (they'd keep it for themselves).
        dialog.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Windows.System.VirtualKey.Escape && !vm.IsBusy)
            {
                e.Handled = true;
                dialog.Hide();
            }
        };
        _ = vm.SearchAsync();
        if (await dialog.ShowAsync() == ContentDialogResult.Primary && vm.Selected is { } pick)
        {
            return (pick.Candidate.SourceId, pick.Candidate.Key);
        }
        return null;
    }

    /// <summary>Moves the titles to one source; shows what happened. False when cancelled.</summary>
    public static async Task<bool> MoveTitlesAsync(FrameworkElement owner, IReadOnlyList<long> titleIds)
    {
        var vm = new MoveTitlesViewModel(App.Core, titleIds);
        await vm.LoadAsync();
        if (vm.Sources.Count == 0)
        {
            await Message(owner, L.T("No sources installed"), L.T("Install a source in Browse first."));
            return false;
        }
        Comicly.Core.MigrateBatchResult? result = null;
        var dialog = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = vm.Heading,
            Content = new MoveTitlesPanel(vm),
            PrimaryButtonText = L.T("Move"),
            CloseButtonText = L.T("Cancel"),
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = owner.ActualTheme,
        };
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(MoveTitlesViewModel.CanMove))
            {
                dialog.IsPrimaryButtonEnabled = vm.CanMove;
                dialog.IsSecondaryButtonEnabled = vm.CanMove;
            }
        };
        // The dialog stays open with its progress bar while the titles move.
        dialog.PrimaryButtonClick += async (_, args) =>
        {
            var deferral = args.GetDeferral();
            result = await vm.MoveAsync();
            if (result is null && vm.ErrorMessage is { } error)
            {
                // The source didn't answer: stay open so another one can be picked.
                args.Cancel = true;
                dialog.Title = error;
            }
            deferral.Complete();
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary)
        {
            return false;
        }
        await Message(owner, L.T("Done"), result is null ? vm.ErrorMessage ?? L.T("Nothing moved.") : MoveTitlesViewModel.Describe(result, vm.Target?.Name ?? ""));
        return true;
    }

    private static async Task Message(FrameworkElement owner, string title, string text)
    {
        var done = new ContentDialog
        {
            XamlRoot = owner.XamlRoot,
            Title = title,
            Content = new ScrollViewer { MaxHeight = 360, Content = new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap } },
            CloseButtonText = "OK",
            RequestedTheme = owner.ActualTheme,
        };
        await done.ShowAsync();
    }
}

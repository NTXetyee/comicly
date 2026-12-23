using Comicly.ViewModels;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Body of the Change source dialog (M10).</summary>
public sealed partial class ChangeSourcePanel : UserControl
{
    public ChangeSourcePanel(ChangeSourceViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
        Services.DialogEscape.Attach(Query);
    }

    public ChangeSourceViewModel ViewModel { get; }

    private async void OnQuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        await ViewModel.SearchAsync(string.IsNullOrWhiteSpace(args.QueryText) ? null : args.QueryText.Trim());
}

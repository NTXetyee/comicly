using Comicly.ViewModels;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Body of the Move to another source dialog (library selection).</summary>
public sealed partial class MoveTitlesPanel : UserControl
{
    public MoveTitlesPanel(MoveTitlesViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
    }

    public MoveTitlesViewModel ViewModel { get; }
}

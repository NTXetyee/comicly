using Comicly.ViewModels;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>The sync progress screen's body (O5, and Settings › Tracking).</summary>
public sealed partial class SyncProgressPanel : UserControl
{
    public SyncProgressPanel(SyncProgressViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
    }

    public SyncProgressViewModel ViewModel { get; }
}

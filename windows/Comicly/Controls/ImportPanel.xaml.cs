using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>The steps after a backup was chosen (T10): preview, progress, result.</summary>
public sealed partial class ImportPanel : UserControl
{
    public ImportPanel()
        : this(new ImportViewModel(App.Core))
    {
    }

    public ImportPanel(ImportViewModel viewModel)
    {
        ViewModel = viewModel;
        InitializeComponent();
        ViewModel.PropertyChanged += (_, e) =>
        {
            switch (e.PropertyName)
            {
                case nameof(ImportViewModel.UseSettings):
                    Bindings.Update();
                    break;
                case nameof(ImportViewModel.Stage):
                    if (ViewModel.Stage != ImportStage.None)
                    {
                        // Low: once the new card has its size, so all of it scrolls into view (large text, small windows).
                        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
                        {
                            UpdateLayout();
                            StartBringIntoView();
                            if (ViewModel.IsPreview)
                            {
                                // Enter imports.
                                ImportButton.Focus(FocusState.Programmatic);
                            }
                        });
                    }
                    StageChanged?.Invoke(this, EventArgs.Empty);
                    break;
            }
        };
    }

    public ImportViewModel ViewModel { get; }

    public event EventHandler? StageChanged;

    public bool? Settings
    {
        get => ViewModel.UseSettings;
        set => ViewModel.UseSettings = value == true;
    }

    /// <summary>Lets the user choose a backup and shows what's in it.</summary>
    public async Task PickAsync()
    {
        var picker = new Windows.Storage.Pickers.FileOpenPicker
        {
            SuggestedStartLocation = Windows.Storage.Pickers.PickerLocationId.DocumentsLibrary,
        };
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        // Comicly; Mihon and Tachiyomi; Aidoku; Paperback. What's in the file decides, so any file may be tried.
        foreach (var type in new[] { ".comicly", ".tachibk", ".gz", ".aib", ".pas4", ".json", "*" })
        {
            picker.FileTypeFilter.Add(type);
        }
        if (await picker.PickSingleFileAsync().OrExplainAsync() is { } file)
        {
            await ViewModel.OpenAsync(file.Path);
        }
    }

    private async void OnImportClick(object sender, RoutedEventArgs e) => await ViewModel.ImportAsync();

    private void OnStopClick(object sender, RoutedEventArgs e) => ViewModel.Stop();

    private void OnClearClick(object sender, RoutedEventArgs e) => ViewModel.Clear();
}

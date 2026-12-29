using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;
using Windows.ApplicationModel.DataTransfer;

namespace Comicly.Views;

public sealed partial class BackupsPage : Page
{
    public BackupsPage()
    {
        Panel = new Controls.ImportPanel(ViewModel.Import);
        InitializeComponent();
        // Kept while a title from the list is open, so the result is still there on the way back.
        NavigationCacheMode = NavigationCacheMode.Enabled;
    }

    /// <summary>Navigate here with this to go straight to choosing a file (the empty library's link).</summary>
    public const string OpenFile = "open";

    public BackupsViewModel ViewModel { get; } = new(App.Core, Services.AutomaticBackups.DefaultFolder);

    private Controls.ImportPanel Panel { get; }

    public string[] Crumbs { get; } = ["Settings", "Backups & import"];

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        await ViewModel.LoadAsync();
        if (e.NavigationMode == NavigationMode.New && e.Parameter as string == OpenFile)
        {
            await Panel.PickAsync();
        }
    }

    private void OnCrumbClicked(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Index == 0)
        {
            App.MainWindow.GoBack();
        }
    }

    private async void OnCreateClick(object sender, RoutedEventArgs e)
    {
        var picker = new Windows.Storage.Pickers.FileSavePicker
        {
            SuggestedStartLocation = Windows.Storage.Pickers.PickerLocationId.DocumentsLibrary,
            SuggestedFileName = Path.GetFileNameWithoutExtension(ViewModel.SuggestedName),
        };
        picker.FileTypeChoices.Add("Comicly backup", [".comicly"]);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickSaveFileAsync() is { } file)
        {
            await ViewModel.CreateAsync(file.Path);
        }
    }

    private async void OnOpenFolderClick(object sender, RoutedEventArgs e)
    {
        try
        {
            Directory.CreateDirectory(ViewModel.Folder);
            await Windows.System.Launcher.LaunchFolderPathAsync(ViewModel.Folder);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            ViewModel.ErrorMessage = $"This folder can't be opened: {ex.Message}";
        }
    }

    private async void OnChangeFolderClick(object sender, RoutedEventArgs e)
    {
        var picker = new Windows.Storage.Pickers.FolderPicker();
        picker.FileTypeFilter.Add("*");
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickSingleFolderAsync() is { } folder)
        {
            await ViewModel.SetFolderAsync(folder.Path);
        }
    }

    private async void OnOpenClick(object sender, RoutedEventArgs e) => await Panel.PickAsync();

    private async void OnFindClick(object sender, RoutedEventArgs e) => await ViewModel.FindAsync();

    private async void OnSendClick(object sender, RoutedEventArgs e) => await ViewModel.SendAsync();

    private void OnUnsourcedClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: UnsourcedRow row })
        {
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(row.Title.SourceId, row.Title.Key, row.Name));
        }
    }

    // A backup dropped anywhere on the page opens like one that was picked.
    private void OnDragOver(object sender, DragEventArgs e)
    {
        if (e.DataView.Contains(StandardDataFormats.StorageItems) && ViewModel.CanChoose)
        {
            e.AcceptedOperation = DataPackageOperation.Copy;
            e.DragUIOverride.Caption = "Open this backup";
        }
    }

    private async void OnDrop(object sender, DragEventArgs e)
    {
        if (e.DataView.Contains(StandardDataFormats.StorageItems)
            && ViewModel.CanChoose
            && (await e.DataView.GetStorageItemsAsync()).OfType<Windows.Storage.StorageFile>().FirstOrDefault() is { } file)
        {
            await Panel.ViewModel.OpenAsync(file.Path);
        }
    }
}

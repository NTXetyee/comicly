using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;
using Comicly.Views;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Storage.Pickers;

namespace Comicly.Services;

/// <summary>"Your files": picking or dropping CBZ, ZIP, EPUB and PDF files. The core groups and reads them (own_files.rs).</summary>
internal static class OwnFiles
{
    public static readonly string SourceId = ComiclyCoreMethods.OwnFilesSource();

    /// <summary>Files are being added; the library says so.</summary>
    public static bool Busy { get; private set; }

    public static event Action? BusyChanged;

    public static async Task PickAsync(long? folder)
    {
        var picker = new FileOpenPicker { SuggestedStartLocation = PickerLocationId.DocumentsLibrary };
        foreach (var type in new[] { ".cbz", ".zip", ".epub", ".pdf" })
        {
            picker.FileTypeFilter.Add(type);
        }
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(App.MainWindow));
        if (await picker.PickMultipleFilesAsync().OrExplainAsync() is { Count: > 0 } files)
        {
            await AddAsync(files.Select(f => f.Path), folder);
        }
    }

    /// <summary>Adds files and folders of them, then shows where they went: the title, or the library.</summary>
    public static async Task AddAsync(IEnumerable<string> paths, long? folder)
    {
        var all = paths.Where(p => p.Length > 0).ToArray();
        if (Busy || all.Length == 0)
        {
            return;
        }
        SetBusy(true);
        AddFilesResult result;
        try
        {
            result = await App.Core.AddFilesAsync(all, folder is { } id ? [id] : []);
        }
        catch (CoreFailure e)
        {
            await Pickers.ExplainAsync(L.T("The files weren't added"), e.Message);
            return;
        }
        finally
        {
            SetBusy(false);
        }
        if (result.OnlyTitle is { } key)
        {
            App.MainWindow.Navigate("library");
            App.MainWindow.NavigateSub(typeof(TitlePage), new TitleRef(SourceId, key));
        }
        else if (result.Added > 0 && App.MainWindow.CurrentPage is not LibraryPage)
        {
            App.MainWindow.Navigate("library");
        }
        if (result.Problems.Length > 0)
        {
            await ExplainAsync(result);
        }
        else if (result.Added == 0 && result.Known == 0)
        {
            await Pickers.ExplainAsync(L.T("Nothing to add"), L.T("There are no CBZ, ZIP, EPUB or PDF files in there."));
        }
    }

    private static async Task ExplainAsync(AddFilesResult result)
    {
        const int Most = 30;
        var list = new StackPanel { Spacing = 12 };
        foreach (var p in result.Problems.Take(Most))
        {
            list.Children.Add(new StackPanel
            {
                Children =
                {
                    new TextBlock { Text = p.Name, TextWrapping = TextWrapping.Wrap },
                    new TextBlock { Text = L.Core(p.Reason), TextWrapping = TextWrapping.Wrap, Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"] },
                },
            });
        }
        if (result.Problems.Length > Most)
        {
            list.Children.Add(new TextBlock { Text = L.F($"And {result.Problems.Length - Most} more.") });
        }
        var n = result.Problems.Length;
        await Pickers.ExplainAsync(n == 1 ? L.T("1 file wasn't added") : L.F($"{n} files weren't added"), new ScrollViewer { Content = list, MaxHeight = 360 });
    }

    private static void SetBusy(bool busy)
    {
        Busy = busy;
        BusyChanged?.Invoke();
    }

    /// <summary>Opens File Explorer with the file selected, or its folder when the file is gone.</summary>
    public static async Task ShowInFolderAsync(string path)
    {
        if (File.Exists(path))
        {
            System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{path}\"");
        }
        else if (Path.GetDirectoryName(path) is { } folder && Directory.Exists(folder))
        {
            System.Diagnostics.Process.Start("explorer.exe", $"\"{folder}\"");
        }
        else
        {
            await Pickers.ExplainAsync(L.T("The file isn't there any more"), L.F($"{path}\n\nIf you moved it, add it again from its new place. Comicly remembers how far you were."));
        }
    }
}

using Comicly.Services;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Storage.Pickers;

namespace Comicly;

/// <summary>
/// Export as CBZ, from the chapter menus (M3), the selection bar and the reader's top bar. One
/// chapter becomes a .cbz, several a .zip of .cbz files (the core writes them). The user picks
/// where; progress and the result show in one InfoBar at the bottom right of the window.
/// </summary>
public sealed partial class MainWindow
{
    private CancellationTokenSource? _exportCancel;
    private string? _exportedPath;

    public bool IsExporting => _exportCancel is not null;

    public async Task ExportChaptersAsync(string sourceId, string mangaKey, IReadOnlyList<string> chapterKeys)
    {
        if (chapterKeys.Count == 0 || IsExporting)
        {
            return;
        }
        string name;
        try
        {
            name = await App.Core.GetExportFileNameAsync(sourceId, mangaKey, chapterKeys);
        }
        catch (Exception e)
        {
            ShowExportResult(L.T("Couldn't export"), ExportError(e), InfoBarSeverity.Error, null);
            return;
        }
        var cbz = name.EndsWith(".cbz", StringComparison.OrdinalIgnoreCase);
        var picker = new FileSavePicker
        {
            SuggestedStartLocation = PickerLocationId.DocumentsLibrary,
            SuggestedFileName = Path.GetFileNameWithoutExtension(name),
        };
        picker.FileTypeChoices.Add(cbz ? L.T("Comic book archive") : L.T("ZIP archive"), [cbz ? ".cbz" : ".zip"]);
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
        if (await picker.PickSaveFileAsync().OrExplainAsync() is not { } file)
        {
            return;
        }

        var cancel = _exportCancel = new CancellationTokenSource();
        _exportedPath = null;
        ExportInfoBar.Severity = InfoBarSeverity.Informational;
        ExportInfoBar.Title = chapterKeys.Count == 1 ? L.T("Exporting 1 chapter") : L.F($"Exporting {chapterKeys.Count} chapters");
        ExportInfoBar.Message = file.Name;
        ExportInfoBar.IsClosable = false;
        ExportProgressBar.Visibility = Visibility.Visible;
        ExportProgressBar.IsIndeterminate = true;
        ExportActionButton.Content = L.T("Cancel");
        ExportActionButton.Visibility = Visibility.Visible;
        ExportInfoBar.IsOpen = true;

        var progress = new ExportReporter(DispatcherQueue, cancel.Token, (done, total) =>
        {
            ExportProgressBar.IsIndeterminate = total == 0;
            ExportProgressBar.Value = total == 0 ? 0 : (double)done / total;
        });
        try
        {
            var finished = await App.Core.ExportCbzAsync(sourceId, mangaKey, chapterKeys, file.Path, progress);
            if (finished)
            {
                ShowExportResult(L.T("Exported"), file.Name, InfoBarSeverity.Success, file.Path);
            }
            else
            {
                ExportInfoBar.IsOpen = false;
            }
        }
        catch (Exception e)
        {
            ShowExportResult(L.T("Couldn't export"), ExportError(e), InfoBarSeverity.Error, null);
        }
        finally
        {
            _exportCancel = null;
            cancel.Dispose();
        }
    }

    private void ShowExportResult(string title, string message, InfoBarSeverity severity, string? path)
    {
        _exportedPath = path;
        ExportInfoBar.Severity = severity;
        ExportInfoBar.Title = title;
        ExportInfoBar.Message = message;
        ExportInfoBar.IsClosable = true;
        ExportProgressBar.Visibility = Visibility.Collapsed;
        ExportActionButton.Content = L.T("Show in folder");
        ExportActionButton.Visibility = path is null ? Visibility.Collapsed : Visibility.Visible;
        ExportInfoBar.IsOpen = true;
    }

    private void OnExportActionClick(object sender, RoutedEventArgs e)
    {
        if (_exportCancel is { } cancel)
        {
            cancel.Cancel();
            ExportActionButton.Visibility = Visibility.Collapsed;
            ExportInfoBar.Title = L.T("Cancelling");
            return;
        }
        if (_exportedPath is { } path)
        {
            System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{path}\"");
            ExportInfoBar.IsOpen = false;
        }
    }

    /// <summary>File errors from the core arrive as "database" errors; say it was the file.</summary>
    private static string ExportError(Exception e) => e switch
    {
        CoreFailure { Kind: CoreFailureKind.Database } f => L.F($"The file couldn't be written. ({f.InnerException?.Message ?? f.Message})"),
        CoreFailure f => f.Message,
        _ => e.Message,
    };

    private void OnExportInfoBarClosed(InfoBar sender, InfoBarClosedEventArgs args) => _exportedPath = null;

    /// <summary>The core's progress callback: on its worker thread, so the UI part is queued.</summary>
    private sealed class ExportReporter(Microsoft.UI.Dispatching.DispatcherQueue queue, CancellationToken token, Action<uint, uint> show)
        : ExportProgress
    {
        public bool Progress(uint pagesDone, uint pageCount)
        {
            queue.TryEnqueue(() => show(pagesDone, pageCount));
            return !token.IsCancellationRequested;
        }
    }
}

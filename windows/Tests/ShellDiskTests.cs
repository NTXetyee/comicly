using Comicly.ViewModels;
using Comicly.ViewModels.Services;
using Xunit;

namespace Comicly.Tests;

public sealed class ShellDiskTests
{
    [Fact]
    public void Shell_lists_folders_from_a_fresh_database_on_disk()
    {
        var dir = Path.Combine(Path.GetTempPath(), "comicly-shell-" + Guid.NewGuid().ToString("N"));
        try
        {
            UiThreadDisk.Run(dir, async core =>
            {
                Assert.Null(core.OpenError);
                var shell = new ShellViewModel(core);
                await shell.LoadAsync();
                Assert.Null(shell.LastError);
                Assert.Equal(7, shell.Folders.Count);
            });
        }
        finally
        {
            try { Directory.Delete(dir, true); } catch (IOException) { }
        }
    }
}

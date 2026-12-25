using System.IO.MemoryMappedFiles;

namespace Comicly.Services;

/// <summary>
/// An upscaled page's pixels (opaque BGRA rows) in memory two processes share: the upscaling process
/// writes them, the strip's renderer reads them. They stay as long as either side holds this.
/// </summary>
public sealed class SharedPixels : IDisposable
{
    private readonly MemoryMappedFile _memory;

    private SharedPixels(MemoryMappedFile memory, string name, int width, int height) =>
        (_memory, Name, Width, Height) = (memory, name, width, height);

    public string Name { get; }

    public int Width { get; }

    public int Height { get; }

    public static SharedPixels Create(string name, byte[] pixels, int width, int height)
    {
        var memory = MemoryMappedFile.CreateNew(name, pixels.Length);
        using var view = memory.CreateViewAccessor(0, pixels.Length, MemoryMappedFileAccess.Write);
        view.WriteArray(0, pixels, 0, pixels.Length);
        return new SharedPixels(memory, name, width, height);
    }

    /// <summary>Null when the other process has let go of them.</summary>
    public static SharedPixels? Open(string name, int width, int height)
    {
        try
        {
            return new SharedPixels(MemoryMappedFile.OpenExisting(name, MemoryMappedFileRights.Read), name, width, height);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    public void Dispose() => _memory.Dispose();
}

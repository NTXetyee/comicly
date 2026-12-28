namespace Comicly;

/// <summary>A page that uses Esc before it means Back (clearing a selection, say).</summary>
public interface IHandlesEscape
{
    /// <summary>True when the page used the key.</summary>
    bool HandleEscape();
}

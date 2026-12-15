namespace Comicly.ViewModels.Models;

/// <summary>A library folder as returned by <c>Core.Folders()</c>.</summary>
public sealed record FolderInfo(long Id, string Name, bool IsTracker, string? StatusKey, uint TitleCount);

/// <summary>A library title as returned by <c>Core.Library()</c>.</summary>
public sealed record LibraryEntry(long TitleId, string Name, string? CoverUrl, string SourceId, uint UnreadCount, uint DownloadedCount);

public enum CoreFailureKind
{
    Database,
    FolderNotFound,
    FolderLocked,
    InvalidName,
    DuplicateName,
    Unknown,
}

/// <summary>A CoreError, translated into a message that can be shown to the user as-is.</summary>
public sealed class CoreFailure : Exception
{
    public CoreFailure(CoreFailureKind kind, string message, Exception? inner = null)
        : base(message, inner) => Kind = kind;

    public CoreFailureKind Kind { get; }
}

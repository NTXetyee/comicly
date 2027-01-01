namespace Comicly.ViewModels.Models;

/// <summary>A library folder as returned by <c>Core.Folders()</c>.</summary>
public sealed record FolderInfo(long Id, string Name, bool IsTracker, string? StatusKey, uint TitleCount);

/// <summary>A library title as returned by <c>Core.Library()</c>.</summary>
public sealed record LibraryEntry(long TitleId, string Name, string? CoverUrl, string SourceId, string Key, uint UnreadCount, uint DownloadedCount, bool Tracked = false, bool TrackerRemoved = false, bool NeedsSource = false);

public enum CoreFailureKind
{
    Database,
    FolderNotFound,
    FolderLocked,
    InvalidName,
    DuplicateName,
    Network,
    Source,
    /// <summary>A real (.aix) source while the WASM runtime isn't in this build.</summary>
    SourceRuntimeMissing,
    InvalidSourceList,
    DuplicateSourceList,
    /// <summary>The site asks for a browser check (B6); <see cref="CoreFailure.Url"/> is the page to open.</summary>
    ChallengeRequired,
    Unknown,
}

/// <summary>A CoreError, translated into a message that can be shown to the user as-is.</summary>
public sealed class CoreFailure : Exception
{
    public CoreFailure(CoreFailureKind kind, string message, Exception? inner = null)
        : base(message, inner) => Kind = kind;

    public CoreFailureKind Kind { get; }

    /// <summary>The tracker's sign-in stopped working ("Sign in to AniList again").</summary>
    public bool SignInAgain { get; init; }

    /// <summary>For <see cref="CoreFailureKind.ChallengeRequired"/>: the URL to open in the in-app browser.</summary>
    public string? Url { get; init; }
}

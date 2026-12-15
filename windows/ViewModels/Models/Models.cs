namespace Comicly.ViewModels.Models;

/// <summary>App theme as stored by the core (Settings › Appearance).</summary>
public enum AppTheme
{
    System = 0,
    Light = 1,
    Dark = 2,
}

/// <summary>UI-side copy of the core's AppSettings.</summary>
public sealed record SettingsSnapshot(AppTheme Theme, bool TrueBlack, int GridColumnsPortrait)
{
    public const int MinColumns = 2;
    public const int MaxColumns = 5;
}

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

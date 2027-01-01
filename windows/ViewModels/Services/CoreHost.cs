using Comicly.Core;
using Comicly.ViewModels.Models;

namespace Comicly.ViewModels.Services;

/// <summary>
/// The app's single connection to the Rust core. Calls run off the UI thread (Task.Run, as
/// docs/core-api.md asks) and core events are re-raised on the UI thread.
/// Shared behaviour stays in the core: this class only converts types and errors.
/// </summary>
public sealed class CoreHost : IDisposable
{
    private readonly Comicly.Core.Core _core;
    private readonly IUiDispatcher _dispatcher;
    private readonly Listener _listener; // kept alive for the core's callback handle

    private CoreHost(Comicly.Core.Core core, IUiDispatcher dispatcher, string? openError)
    {
        _core = core;
        _dispatcher = dispatcher;
        OpenError = openError;
        _listener = new Listener(this);
        _core.Subscribe(_listener);
    }

    /// <summary>
    /// Opens the core with its database in <paramref name="dataDir"/>. If that fails the app
    /// still starts on an in-memory core and <see cref="OpenError"/> explains why.
    /// </summary>
    public static CoreHost Open(string dataDir, IUiDispatcher dispatcher, bool demoSources = false)
    {
        try
        {
            Directory.CreateDirectory(dataDir);
            return new CoreHost(new Comicly.Core.Core(new CoreConfig(dataDir, demoSources)), dispatcher, null);
        }
        catch (Exception e)
        {
            var message = e is CoreException ce ? Translate(ce).Message : e.Message;
            return new CoreHost(Comicly.Core.Core.InMemory(), dispatcher, message);
        }
    }

    public static CoreHost OpenInMemory(IUiDispatcher dispatcher) =>
        new(Comicly.Core.Core.InMemory(), dispatcher, null);

    /// <summary>Why the on-disk database couldn't be opened, or null when it was.</summary>
    public string? OpenError { get; }

    public static string CoreVersion => ComiclyCoreMethods.CoreVersion();

    public event EventHandler? FoldersChanged;
    public event EventHandler? LibraryChanged;
    public event EventHandler? SettingsChanged;
    public event EventHandler? SourcesChanged;
    public event EventHandler? HistoryChanged;

    /// <summary>The download queue changed (added, removed, state, order).</summary>
    public event EventHandler? DownloadsChanged;

    /// <summary>Progress of the chapter downloading now (a few times a second at most).</summary>
    public event EventHandler<CoreEvent.DownloadProgress>? DownloadProgress;

    /// <summary>A chapter finished downloading.</summary>
    public event EventHandler<CoreEvent.ChapterDownloaded>? ChapterDownloaded;

    // Downloads (M2, core 0.2.10): the core owns the queue, the worker and the files. ----------

    public Task<DownloadItem[]> GetDownloadsAsync() => Run(() => _core.Downloads());

    public Task EnqueueDownloadsAsync(string sourceId, string key, IReadOnlyList<Chapter> chapters) =>
        Run(() => { _core.EnqueueDownloads(sourceId, key, chapters.ToArray()); return true; });

    // Download upscaled (M4, core 0.18.0): the core bakes with the platform's upscaler. ---------

    public Task EnqueueUpscaledDownloadsAsync(string sourceId, string key, IReadOnlyList<Chapter> chapters) =>
        Run(() => { _core.EnqueueUpscaledDownloads(sourceId, key, chapters.ToArray()); return true; });

    /// <summary>"Title - Vol. 1 Ch. 5.cbz" or "Title - 3 chapters.zip".</summary>
    public Task<string> GetExportFileNameAsync(string sourceId, string key, IReadOnlyList<string> chapterKeys) =>
        Run(() => _core.ExportFileName(sourceId, key, chapterKeys.ToArray()));

    /// <summary>Writes the CBZ (or ZIP of CBZs) to <paramref name="path"/>; false when <paramref name="progress"/> stopped it.</summary>
    public Task<bool> ExportCbzAsync(string sourceId, string key, IReadOnlyList<string> chapterKeys, string path, ExportProgress progress) =>
        Run(() => _core.ExportCbz(sourceId, key, chapterKeys.ToArray(), path, progress));

    public Task<ChapterUpscaled[]> GetUpscaledChaptersAsync(string sourceId, string key) =>
        Run(() => _core.UpscaledChapters(sourceId, key));

    /// <summary>Called once at start; the core calls it from its bake thread.</summary>
    public void SetPageUpscaler(PageUpscaler upscaler) => _core.SetPageUpscaler(upscaler);

    /// <summary>For the language on every title (v2, core 0.29.0); see <see cref="LanguageLabels"/>.</summary>
    public Task<TitleLanguages> GetTitleLanguagesAsync() => Run(() => _core.TitleLanguages());

    // Sync between devices (v2, core 0.28.0).
    public Task<DeviceSyncState> GetDeviceSyncAsync() => Run(() => _core.DeviceSyncState());

    public Task SetDeviceSyncAsync(string? folder, string deviceName) => Run(() => { _core.SetDeviceSync(folder, deviceName); return true; });

    public Task RenameSyncDeviceAsync(string name) => Run(() => { _core.RenameSyncDevice(name); return true; });

    /// <summary>Sync through Google Drive without its app. False: this build has no Google client, so nothing about it shows.</summary>
    public static bool HasGoogleDrive => ComiclyCoreMethods.GoogleDriveAvailable();

    public Task<string> GoogleSignInUrlAsync(string redirect) => Run(() => _core.GoogleDriveSignInUrl(redirect));

    /// <summary>Signs in and turns syncing on; returns what Credential Manager keeps.</summary>
    public Task<string> FinishGoogleSignInAsync(string answer, string deviceName) => Run(() => _core.GoogleDriveFinishSignIn(answer, deviceName));

    public void UseGoogleToken(string? token) => _core.GoogleDriveUseToken(token);

    public Task<DeviceSyncResult> SyncDevicesAsync() => Run(() => _core.SyncDevices());

    // Your own files (v2, core 0.28.0).
    public void SetPdfReader(PdfReader reader) => _core.SetPdfReader(reader);

    public Task<AddFilesResult> AddFilesAsync(string[] paths, long[] folderIds) => Run(() => _core.AddFiles(paths, folderIds));

    public void SetPowerState(bool onBattery, bool batterySaver) => _core.SetPowerState(onBattery, batterySaver);

    public Task PauseDownloadsAsync() => Run(() => { _core.PauseDownloads(); return true; });

    public Task ResumeDownloadsAsync() => Run(() => { _core.ResumeDownloads(); return true; });

    public Task CancelDownloadAsync(long id) => Run(() => { _core.CancelDownload(id); return true; });

    public Task CancelAllDownloadsAsync() => Run(() => { _core.CancelAllDownloads(); return true; });

    // Trackers (M3, core 0.3.0). Tokens come from and go to the platform's secure store. ----------

    /// <summary>Signed in or out, or the list or waiting changes changed.</summary>
    public event EventHandler? TrackersChanged;

    /// <summary>Finding sources for unlinked tracker titles (3.4).</summary>
    public event EventHandler<CoreEvent.TrackerMatching>? TrackerMatching;

    /// <summary>Moving library titles to another source.</summary>
    public event EventHandler<CoreEvent.Migrating>? Migrating;

    // Backups and imports (M5, core 0.26.0). -----------------------------------------------------

    /// <summary>Searching sources for titles without one, during an import or on request.</summary>
    public event EventHandler<CoreEvent.Importing>? Importing;

    public string BackupFileName() => _core.BackupFileName();

    public Task CreateBackupAsync(string path) => Run(() => { _core.CreateBackup(path); return true; });

    // New versions of Comicly itself (core 0.31.0, app_update.rs). --------------------------------

    public Task<AppUpdate?> CheckAppUpdateAsync(string running, string fileName, bool now) =>
        Run(() => _core.CheckAppUpdate(AppPlatform.Windows, running, fileName, now));

    public Task<string> DownloadAppUpdateAsync(AppUpdate update, string folder) => Run(() => _core.DownloadAppUpdate(update, folder));

    public Task<long?> AppUpdateCheckedAtAsync() => Run(() => _core.AppUpdateCheckedAt());

    public Task BackupBeforeUpdateAsync() => Run(() => { _core.BackupBeforeUpdate(); return true; });

    public Task<BackupSummary> ReadBackupAsync(string path) => Run(() => _core.ReadBackup(path));

    public Task<ImportResult> ImportBackupAsync(string path, bool useSettings) => Run(() => _core.ImportBackup(path, useSettings));

    public void CancelImport() => _core.CancelImport();

    public Task<BackupSettings> GetBackupSettingsAsync() => Run(() => _core.BackupSettings());

    public Task SetBackupSettingsAsync(BackupSettings settings) => Run(() => { _core.SetBackupSettings(settings); return true; });

    /// <summary>Writes today's backup when one is due; the file, or null.</summary>
    public Task<string?> AutomaticBackupAsync(string defaultFolder) => Run(() => _core.AutomaticBackup(defaultFolder));

    public Task<UnsourcedTitle[]> GetTitlesWithoutSourceAsync() => Run(() => _core.TitlesWithoutSource());

    public Task<uint> FindMissingSourcesAsync() => Run(() => _core.FindMissingSources());

    public Task<UnsourcedTitle[]> GetImportedTitlesToSendAsync() => Run(() => _core.ImportedTitlesToSend());

    public Task<uint> SendImportedTitlesAsync() => Run(() => _core.SendImportedTitles());

    public string TrackerSignInUrl(Tracker tracker) => _core.TrackerSignInUrl(tracker);

    public string TrackerRedirectUri(Tracker tracker) => _core.TrackerRedirectUri(tracker);

    public bool TrackerIsRedirect(Tracker tracker, string url) => _core.TrackerIsRedirect(tracker, url);

    /// <summary>
    /// The core refreshed a tracker's token (MyAnimeList). Raised on the core's thread so the app
    /// can store it before anything else happens.
    /// </summary>
    public event EventHandler<CoreEvent.TrackerTokenChanged>? TrackerTokenChanged;

    // Trackers edited by hand (M3 slice 5, core 0.8.0: M6–M8). ---------------------------------

    public Task<ManualTracker[]> GetManualTrackersAsync(long titleId) => Run(() => _core.ManualTrackers(titleId));

    public Task<ManualSearchResult[]> ManualSearchAsync(Tracker tracker, string query) => Run(() => _core.ManualSearch(tracker, query));

    public Task<ManualEntry> ManualTrackAsync(long titleId, Tracker tracker, ManualSearchResult result, TrackerStatus? status) =>
        Run(() => _core.ManualTrack(titleId, tracker, result, status));

    public Task<ManualEntry> ManualSaveAsync(long titleId, Tracker tracker, TrackerStatus status, uint progress, double score) =>
        Run(() => _core.ManualSave(titleId, tracker, status, progress, score));

    public Task<ManualEntry?> ManualRefreshAsync(long titleId, Tracker tracker) => Run(() => _core.ManualRefresh(titleId, tracker));

    public Task ManualStopAsync(long titleId, Tracker tracker, bool removeFromList) =>
        Run(() => { _core.ManualStop(titleId, tracker, removeFromList); return true; });

    public Task<TrackerSignIn> TrackerSignInAsync(Tracker tracker, string callbackUrl) => Run(() => _core.TrackerSignIn(tracker, callbackUrl));

    /// <summary>Kitsu: the password goes to the core once and is never kept.</summary>
    public Task<TrackerSignIn> TrackerSignInPasswordAsync(Tracker tracker, string username, string password) =>
        Run(() => _core.TrackerSignInPassword(tracker, username, password));

    public void TrackerUseToken(Tracker tracker, string token) => _core.TrackerUseToken(tracker, token);

    public Task TrackerSignOutAsync(Tracker tracker) => Run(() => { _core.TrackerSignOut(tracker); return true; });

    public Task<TrackerAccount?> GetTrackerAccountAsync(Tracker tracker) => Run(() => _core.TrackerAccount(tracker));

    public Task<TrackerEntry[]> GetTrackerListAsync(Tracker tracker) => Run(() => _core.TrackerList(tracker));

    public Task<string> TrackerExportAsync(Tracker tracker) => Run(() => _core.TrackerExport(tracker));

    // Preferred tracker (core 0.14.0, T7/T13): any of AniList, MyAnimeList, Kitsu, MangaUpdates, MangaBaka.

    /// <summary>The tracker that syncs both ways. A quick database read, safe on the UI thread.</summary>
    public Tracker Preferred => _core.PreferredTracker();

    public string PreferredName => TrackerNames.Name(Preferred);

    public Tracker[] PreferredChoices => _core.PreferredTrackerChoices();

    /// <summary>Raised after <see cref="SetPreferredTrackerAsync"/> switched trackers.</summary>
    public event EventHandler? PreferredChanged;

    /// <summary>
    /// Switches the preferred tracker (it must be signed in). Changes waiting for the old one are
    /// sent first; nothing changes on either tracker. Sync the new one next.
    /// </summary>
    public async Task SetPreferredTrackerAsync(Tracker tracker)
    {
        await Run(() => { _core.SetPreferredTracker(tracker); return true; });
        PreferredChanged?.Invoke(this, EventArgs.Empty);
    }

    /// <summary>Counts for the sync progress screen (O5 and Settings). No network.</summary>
    public Task<TrackerOverview> GetTrackerOverviewAsync(Tracker tracker) => Run(() => _core.TrackerOverview(tracker));

    // Sync (M3 slice 2, core 0.4.0): the core pulls, applies the rules and sends the queue. ----------

    public Task<TrackerSyncResult?> TrackerSyncAsync(Tracker tracker, bool force) => Run(() => _core.TrackerSync(tracker, force));

    public Task<TrackedTitle[]> GetTrackedTitlesAsync(Tracker tracker) => Run(() => _core.TrackerTitles(tracker));

    public Task<TrackedTitle?> GetTrackedTitleAsync(long titleId) => Run(() => _core.TrackerTitle(titleId));

    /// <summary>Title page opens (core 0.15.0): pulls this title's entry; true when the title changed.</summary>
    public Task<bool> TrackerPullTitleAsync(long titleId) => Run(() => _core.TrackerPullTitle(titleId));

    /// <summary>Library refresh (core 0.16.0): new chapters for library titles. Long; network.</summary>
    public Task<LibraryRefreshResult> RefreshLibraryAsync() => Run(() => _core.RefreshLibrary());

    public Task<ChapterUpdate[]> GetChapterUpdatesAsync(uint limit, uint offset) => Run(() => _core.ChapterUpdates(limit, offset));

    // Upscaling (M4) -------------------------------------------------------------------------------

    public Task<UpscaleSettings> GetUpscaleSettingsAsync() => Run(() => _core.UpscaleSettings());

    public Task SetUpscaleSettingsAsync(UpscaleSettings settings) => Run(() => { _core.SetUpscaleSettings(settings); return true; });

    public Task<TitleUpscale> GetTitleUpscaleAsync(string sourceId, string key) => Run(() => _core.TitleUpscale(sourceId, key));

    public Task SetTitleUpscaleAsync(string sourceId, string key, TitleUpscale upscale) =>
        Run(() => { _core.SetTitleUpscale(sourceId, key, upscale); return true; });

    public Task<string?> UpscaleCachedAsync(UpscaleKey key) => Run(() => _core.UpscaleCached(key));

    /// <summary>Moves an upscaled page's file into the cache; returns where it is now.</summary>
    public Task<string> UpscaleStoreFileAsync(UpscaleKey key, string file) => Run(() => _core.UpscaleStoreFile(key, file));

    public Task<ulong> UpscaleCacheSizeAsync() => Run(() => _core.UpscaleCacheSize());

    public Task ClearUpscaleCacheAsync() => Run(() => { _core.ClearUpscaleCache(); return true; });

    public uint[] UpscaleOrder(uint current, uint count, uint ahead, bool forward) => _core.UpscaleOrder(current, count, ahead, forward);

    public Task<long> TrackerLinkAsync(Tracker tracker, long mediaId, string sourceId, string key) =>
        RunSource(() => _core.TrackerLink(tracker, mediaId, sourceId, key));

    public Task TrackerUnlinkAsync(long titleId) => Run(() => { _core.TrackerUnlink(titleId); return true; });

    public Task<MigrationCandidate[]> MigrationSearchAsync(long titleId, string sourceId, string? query) =>
        RunSource(() => _core.MigrationSearch(titleId, sourceId, query));

    public Task<MigrateResult> MigrateTitleAsync(long titleId, string sourceId, string key, MigrateOptions options) =>
        RunSource(() => _core.MigrateTitle(titleId, sourceId, key, options));

    public Task<MigrateBatchResult> MigrateTitlesAsync(IReadOnlyList<long> titleIds, string sourceId, MigrateOptions options) =>
        Run(() => _core.MigrateTitles(titleIds.ToArray(), sourceId, options));

    public Task TrackerSearchAgainAsync(Tracker tracker) => Run(() => { _core.TrackerSearchAgain(tracker); return true; });

    public Task TrackerForgetAsync(Tracker tracker, long mediaId) => Run(() => { _core.TrackerForget(tracker, mediaId); return true; });

    public Task<SyncQueueItem[]> GetSyncQueueAsync(Tracker? tracker = null) => Run(() => _core.SyncQueue(tracker));

    public Task<uint> TrackerSendNowAsync(Tracker tracker) => Run(() => _core.TrackerSendNow(tracker));

    public Task<string?> GetTrackerBackupPathAsync(Tracker tracker) => Run(() => _core.TrackerBackupPath(tracker));

    public string TrackerBackupFolder() => _core.TrackerBackupFolder();

    // Sync center, tracking sheet, tracking on add (M3 slice 4, core 0.7.0). ----------------------

    public Task<SyncLogItem[]> GetSyncLogAsync(uint limit) => Run(() => _core.SyncLog(limit));

    public Task SyncUndoAsync(long id) => Run(() => { _core.SyncUndo(id); return true; });

    public Task TrackerUpdateAsync(long titleId, TrackerStatus? status, uint? progress, double? score) =>
        Run(() => { _core.TrackerUpdate(titleId, status, progress, score); return true; });

    public Task<TrackerSearchResult[]> TrackerSearchAsync(Tracker tracker, string query) => Run(() => _core.TrackerSearch(tracker, query));

    public Task TrackerTrackAsync(long titleId, TrackerSearchResult result, TrackerStatus? status) =>
        Run(() => { _core.TrackerTrack(titleId, result, status); return true; });

    public Task TrackerRemoveEntryAsync(long titleId) => Run(() => { _core.TrackerRemoveEntry(titleId); return true; });

    public Task<string?> GetTitleCoverFallbackAsync(long titleId) => Run(() => _core.TitleCoverFallback(titleId));

    public Task RetryDownloadAsync(long id) => Run(() => { _core.RetryDownload(id); return true; });

    public Task MoveDownloadAsync(long id, int toIndex) => Run(() => { _core.MoveDownload(id, (uint)Math.Max(0, toIndex)); return true; });

    /// <summary>Keys of the chapters of a title that are fully downloaded.</summary>
    public Task<string[]> GetDownloadedChaptersAsync(string sourceId, string key) => Run(() => _core.DownloadedChapters(sourceId, key));

    public Task DeleteDownloadsAsync(string sourceId, string key, IReadOnlyList<string> chapterKeys) =>
        Run(() => { _core.DeleteDownloads(sourceId, key, chapterKeys.ToArray()); return true; });

    /// <summary>Bytes on disk: everything, one source, or one title.</summary>
    public Task<ulong> GetDownloadSizeAsync(string? sourceId = null, string? key = null) => Run(() => _core.DownloadSize(sourceId, key));

    public Task<string> GetDownloadDirAsync() => Run(() => _core.DownloadDir());

    public Task SetDownloadDirAsync(string path) => Run(() => { _core.SetDownloadDir(path); return true; });

    public Task<IReadOnlyList<FolderInfo>> GetFoldersAsync() =>
        Run<IReadOnlyList<FolderInfo>>(() => _core.Folders().Select(ToFolder).ToList());

    public Task<IReadOnlyList<LibraryEntry>> GetLibraryAsync(long? folderId) =>
        Run<IReadOnlyList<LibraryEntry>>(() => _core.Library(folderId)
            .Select(i => new LibraryEntry(i.TitleId, i.Name, i.CoverUrl, i.SourceId, i.Key, i.UnreadCount, i.DownloadedCount, i.Tracked, i.TrackerRemoved, i.NeedsSource))
            .ToList());

    public Task<FolderInfo> CreateFolderAsync(string name) => Run(() => ToFolder(_core.CreateFolder(name)));

    public Task RenameFolderAsync(long id, string name) => Run(() => { _core.RenameFolder(id, name); return true; });

    public Task DeleteFolderAsync(long id) => Run(() => { _core.DeleteFolder(id); return true; });

    /// <summary>Number of titles in "All".</summary>
    public Task<uint> GetLibraryCountAsync() => Run(() => _core.LibraryCount());

    /// <summary>New order of the custom folders (every custom folder id once).</summary>
    public Task ReorderFoldersAsync(IReadOnlyList<long> customFolderIds) =>
        Run(() => { _core.ReorderFolders(customFolderIds.ToArray()); return true; });

    /// <summary>
    /// The core's settings record. Change it with <c>with { … }</c> copies so fields added by
    /// later core versions are kept (docs/core-api.md).
    /// </summary>
    public Task<AppSettings> GetSettingsAsync() => Run(() => _core.Settings());

    public Task SetSettingsAsync(AppSettings settings) => Run(() => { _core.SetSettings(settings); return true; });

    // Onboarding --------------------------------------------------------------------------

    public Task<OnboardingStep[]> GetPendingOnboardingStepsAsync() => Run(() => _core.OnboardingState().PendingSteps);

    public Task CompleteOnboardingStepAsync(OnboardingStep step) => Run(() => { _core.CompleteOnboardingStep(step); return true; });

    // Source lists and sources ---------------------------------------------------------------

    public Task<SourceList[]> GetSourceListsAsync() => Run(() => _core.SourceLists());

    public Task<SourceList> AddSourceListAsync(string url) => Run(() => _core.AddSourceList(url.Trim()));

    public Task RemoveSourceListAsync(string url) => Run(() => { _core.RemoveSourceList(url); return true; });

    public Task<SourceList[]> RefreshSourceListsAsync() => Run(() => _core.RefreshSourceLists());

    public Task<SourceInfo[]> GetAvailableSourcesAsync() => Run(() => _core.AvailableSources());

    public Task<SourceInfo[]> GetInstalledSourcesAsync() => Run(() => _core.InstalledSources());

    public Task<SourceInfo> InstallSourceAsync(string id) => Run(() => _core.InstallSource(id));

    public Task<SourceInfo> UpdateSourceAsync(string id) => Run(() => _core.UpdateSource(id));

    /// <summary>Installs a source file (.aix) the user picked.</summary>
    public Task<SourceInfo> InstallSourcePackageAsync(byte[] data) => Run(() => _core.InstallSourcePackage(data));

    public Task UninstallSourceAsync(string id) => Run(() => { _core.UninstallSource(id); return true; });

    public Task SetPreferredSourceAsync(string? id) => Run(() => { _core.SetPreferredSource(id); return true; });

    public Task ReorderSourcesAsync(IReadOnlyList<string> ids) => Run(() => { _core.ReorderSources(ids.ToArray()); return true; });

    public Task<Listing[]> GetListingsAsync(string sourceId) => RunSource(() => _core.SourceListings(sourceId));

    public Task<Filter[]> GetFiltersAsync(string sourceId) => RunSource(() => _core.SourceFilters(sourceId));

    /// <summary><paramref name="page"/> is 1-based. A listing id ignores query and filters.</summary>
    public Task<MangaPage> BrowseAsync(string sourceId, string? listingId, string? query, IReadOnlyList<FilterValue> filters, uint page) =>
        RunSource(() => _core.Browse(sourceId, listingId, string.IsNullOrWhiteSpace(query) ? null : query, filters.ToArray(), page));

    /// <summary>
    /// Searches every installed source. <paramref name="onResults"/> is called on the UI thread as
    /// each source finishes; the task completes when all are done. The core call blocks, so it
    /// runs on a background thread.
    /// </summary>
    public Task<SourceResults[]> GlobalSearchAsync(string query, Action<SourceResults> onResults) =>
        Run(() => _core.GlobalSearchStreaming(query, new SearchRelay(r => _dispatcher.Post(() => onResults(r)))));

    // Titles --------------------------------------------------------------------------------

    public Task<MangaWithChapters> GetMangaWithChaptersAsync(string sourceId, string key) =>
        RunSource(() => _core.MangaWithChapters(sourceId, key));

    // Reading progress (M2, core 0.2.9). Incognito is handled by the core: record_progress
    // records nothing then, mark_read still works (an explicit action).

    public Task<ChapterProgress[]> GetChapterProgressAsync(string sourceId, string key) =>
        Run(() => _core.ChapterProgress(sourceId, key));

    public Task RecordProgressAsync(string sourceId, string key, Chapter chapter, uint page, uint pageCount) =>
        Run(() => { _core.RecordProgress(sourceId, key, chapter, page, pageCount); return true; });

    public Task MarkReadAsync(string sourceId, string key, IReadOnlyList<string> chapterKeys, bool read) =>
        Run(() => { _core.MarkRead(sourceId, key, chapterKeys.ToArray(), read); return true; });

    /// <summary>W5.4: every chapter read, Completed folder, sent to the preferred tracker.</summary>
    public Task MarkTitleCompletedAsync(long titleId) => Run(() => { _core.MarkTitleCompleted(titleId); return true; });

    public Task<ResumePoint?> GetResumePointAsync(string sourceId, string key) =>
        Run(() => _core.ResumePoint(sourceId, key));

    public Task<Chapter[]> GetStoredChaptersAsync(string sourceId, string key) =>
        Run(() => _core.StoredChapters(sourceId, key));

    /// <summary>The mode to read a title in (title choice → Settings › Reader → automatic).</summary>
    /// <summary>Whether "Crop borders" can cut this title's pages the way it is read now: not a webtoon's strip.</summary>
    public Task<bool> CropFitsAsync(string sourceId, string key) => RunSource(() => _core.CropFits(sourceId, key));

    public Task<ReadingMode> GetEffectiveReadingModeAsync(string sourceId, string key) =>
        RunSource(() => _core.EffectiveReadingMode(sourceId, key));

    public Task<TitleReadingMode> GetTitleReadingModeAsync(string sourceId, string key) =>
        Run(() => _core.TitleReadingMode(sourceId, key));

    public Task SetTitleReadingModeAsync(string sourceId, string key, TitleReadingMode mode) =>
        Run(() => { _core.SetTitleReadingMode(sourceId, key, mode); return true; });

    /// <summary>Previous / next in reading order (pure, no database): the core skips duplicates by number.</summary>
    public static AdjacentChapters Adjacent(IReadOnlyList<Chapter> chapters, string currentKey) =>
        ComiclyCoreMethods.AdjacentChapters(chapters.ToArray(), currentKey);

    /// <summary>Pages of a chapter with the headers to load each image (core <c>pages</c>).</summary>
    public Task<Page[]> GetPagesAsync(string sourceId, string key, Chapter chapter) =>
        RunSource(() => _core.Pages(sourceId, key, chapter));

    public Task<long> AddToLibraryAsync(string sourceId, string key, IReadOnlyList<long> folderIds) =>
        RunSource(() => _core.AddToLibrary(sourceId, key, folderIds.ToArray()));

    public Task RemoveFromLibraryAsync(long titleId) => Run(() => { _core.RemoveFromLibrary(titleId); return true; });

    public Task<long[]> GetTitleFoldersAsync(long titleId) => Run(() => _core.TitleFolders(titleId));

    public Task SetTitleFoldersAsync(long titleId, IReadOnlyList<long> folderIds) =>
        Run(() => { _core.SetTitleFolders(titleId, folderIds.ToArray()); return true; });

    /// <summary>URL and headers to load a cover or page image with (synchronous and local).</summary>
    public ImageRequest GetImageRequest(string sourceId, string url)
    {
        try
        {
            return _core.ImageRequest(sourceId, url);
        }
        catch (CoreException)
        {
            return new ImageRequest(url, []);
        }
    }

    // History -------------------------------------------------------------------------------

    public Task RecordOpenedAsync(string sourceId, string key) => Run(() => { _core.RecordOpened(sourceId, key); return true; });

    public Task<HistoryEntry[]> GetHistoryAsync(uint limit, uint offset) => Run(() => _core.History(limit, offset));

    public Task RemoveHistoryAsync(long entryId) => Run(() => { _core.RemoveHistory(entryId); return true; });

    public Task ClearHistoryAsync() => Run(() => { _core.ClearHistory(); return true; });

    public void Dispose() => _core.Dispose();

    private static FolderInfo ToFolder(Folder f) =>
        new(f.Id, f.Kind == FolderKind.TrackerStatus ? L.T(f.Name) : f.Name, f.Kind == FolderKind.TrackerStatus, f.StatusKey, f.TitleCount);

    // B6 browser check ---------------------------------------------------------------------

    private ChallengeGate? _gate;

    /// <summary>
    /// The in-app browser. When set, a source call that meets a browser check (Cloudflare and the
    /// like) opens it, stores the session it returns and runs the call once more.
    /// </summary>
    public IBrowserCheck? BrowserCheck
    {
        set => _gate = value is null ? null : new ChallengeGate(value.RunAsync, StoreWebSession);
    }

    /// <summary>Opens the browser check for <paramref name="url"/> (image hosts); the session, or null when closed.</summary>
    public Task<WebSessionData?> PassBrowserCheckAsync(string url) =>
        _gate is null ? Task.FromResult<WebSessionData?>(null) : _gate.PassAsync(url);

    private void StoreWebSession(string url, WebSessionData session) =>
        _core.SetWebSession(url, session.Cookies.ToArray(), session.UserAgent);

    public Task<WebSession[]> GetWebSessionsAsync() => Run(() => _core.WebSessions());

    /// <summary>Forgets every site's browser-check cookies and user agent (null) or one site's.</summary>
    public Task ClearWebSessionsAsync(string? url = null) => Run(() => { _core.ClearWebSessions(url); return true; });

    /// <summary>A source call: a browser check opens the in-app browser, then the call runs once more.</summary>
    private Task<T> RunSource<T>(Func<T> work) => RetryAfterChallenge(work, _gate);

    internal static async Task<T> RetryAfterChallenge<T>(Func<T> work, ChallengeGate? gate)
    {
        try
        {
            return await Task.Run(work).ConfigureAwait(false);
        }
        catch (CoreException.Challenge c) when (gate is not null)
        {
            if (await gate.PassAsync(c.Message).ConfigureAwait(false) is null)
            {
                throw Translate(c);
            }
        }
        catch (CoreException e)
        {
            throw Translate(e);
        }
        // The core judges the new session. "Try again to open it" would only go round in circles then.
        try
        {
            return await Task.Run(work).ConfigureAwait(false);
        }
        catch (CoreException.Challenge c)
        {
            throw new CoreFailure(CoreFailureKind.ChallengeRequired,
                L.F($"{ChallengeGate.HostOf(c.Message)} still turns Comicly away after the browser check, so this source can't load right now."), c) { Url = c.Message };
        }
        catch (CoreException e)
        {
            throw Translate(e);
        }
    }

    private static async Task<T> Run<T>(Func<T> work)
    {
        try
        {
            return await Task.Run(work).ConfigureAwait(false);
        }
        catch (CoreException e)
        {
            throw Translate(e);
        }
    }

    internal static CoreFailure Translate(CoreException e) => e switch
    {
        CoreException.InvalidName => new(CoreFailureKind.InvalidName, L.T("Folder names can't be empty."), e),
        CoreException.DuplicateName => new(CoreFailureKind.DuplicateName, L.T("A folder with this name already exists."), e),
        CoreException.FolderLocked => new(CoreFailureKind.FolderLocked, L.T("Tracker folders follow your preferred tracker, so they can't be renamed or deleted."), e),
        CoreException.FolderNotFound => new(CoreFailureKind.FolderNotFound, L.T("This folder doesn't exist any more."), e),
        CoreException.Database => new(CoreFailureKind.Database, L.F($"Comicly couldn't read or write its database ({Detail(e)})."), e),
        CoreException.Network when HttpStatus(e) is >= 400 and < 500 and var status =>
            new(CoreFailureKind.Network, L.F($"The server answered, but there's nothing Comicly can use at this address (HTTP {status}). Check the address."), e),
        CoreException.Network => new(CoreFailureKind.Network, L.F($"Couldn't reach the server. Check your connection and try again. ({Detail(e)})"), e),
        CoreException.Source when e.Message.Contains("WASM runtime", StringComparison.OrdinalIgnoreCase) =>
            new(CoreFailureKind.SourceRuntimeMissing, L.T("This source needs the source runtime, which arrives in a later update. The demo source works already."), e),
        CoreException.Source => new(CoreFailureKind.Source, L.F($"The source reported a problem: {Detail(e)}"), e),
        CoreException.SourceNotFound => new(CoreFailureKind.Source, L.T("This source isn't in any of your source lists."), e),
        CoreException.SourceNotInstalled => new(CoreFailureKind.Source, L.T("This source isn't installed any more."), e),
        // B21: parser details ("expected value at line 1 column 1") mean nothing to people.
        CoreException.InvalidSourceList when Detail(e).Contains("line ", StringComparison.Ordinal) =>
            new(CoreFailureKind.InvalidSourceList, L.T("That address isn't a source list Comicly can read. Use the link to the list's index file (it usually ends in .json)."), e),
        CoreException.InvalidSourceList => new(CoreFailureKind.InvalidSourceList, L.F($"That address isn't a source list Comicly can read. ({Detail(e)})"), e),
        CoreException.DuplicateSourceList => new(CoreFailureKind.DuplicateSourceList, L.T("This source list is already added."), e),
        CoreException.InvalidPackage => new(CoreFailureKind.Source, L.F($"This source package can't be installed. ({Detail(e)})"), e),
        CoreException.TitleNotFound => new(CoreFailureKind.Unknown, L.T("This title isn't available any more."), e),
        CoreException.Challenge => new(CoreFailureKind.ChallengeRequired,
            L.F($"{ChallengeGate.HostOf(e.Message)} asks for a quick browser check. Try again to open it."), e) { Url = e.Message },
        _ => new(CoreFailureKind.Unknown, L.Core(e.Message), e) { SignInAgain = e.Message.Contains("Sign in to ", StringComparison.Ordinal) },
    };

    // The core reports non-2xx answers as "network error: HTTP 404 for <url>".
    private static int? HttpStatus(CoreException e)
    {
        var m = System.Text.RegularExpressions.Regex.Match(e.Message, @"\bHTTP (\d{3})\b");
        return m.Success ? int.Parse(m.Groups[1].Value, System.Globalization.CultureInfo.InvariantCulture) : null;
    }

    // Flat errors carry the core's Display text ("network error: …"); keep the part after the prefix.
    private static string Detail(CoreException e)
    {
        var i = e.Message.IndexOf(": ", StringComparison.Ordinal);
        return L.Core(i >= 0 ? e.Message[(i + 2)..] : e.Message);
    }

    private void Raise(CoreEvent e)
    {
        var handler = e switch
        {
            CoreEvent.FoldersChanged => FoldersChanged,
            CoreEvent.LibraryChanged => LibraryChanged,
            CoreEvent.SettingsChanged => SettingsChanged,
            CoreEvent.SourcesChanged => SourcesChanged,
            CoreEvent.HistoryChanged => HistoryChanged,
            _ => null,
        };
        if (handler is not null)
        {
            _dispatcher.Post(() => handler(this, EventArgs.Empty));
        }
        switch (e)
        {
            case CoreEvent.DownloadsChanged:
                _dispatcher.Post(() => DownloadsChanged?.Invoke(this, EventArgs.Empty));
                break;
            case CoreEvent.TrackersChanged:
                _dispatcher.Post(() => TrackersChanged?.Invoke(this, EventArgs.Empty));
                break;
            case CoreEvent.TrackerTokenChanged token:
                TrackerTokenChanged?.Invoke(this, token);
                break;
            case CoreEvent.TrackerMatching matching:
                _dispatcher.Post(() => TrackerMatching?.Invoke(this, matching));
                break;
            case CoreEvent.Migrating migrating:
                _dispatcher.Post(() => Migrating?.Invoke(this, migrating));
                break;
            case CoreEvent.Importing importing:
                _dispatcher.Post(() => Importing?.Invoke(this, importing));
                break;
            case CoreEvent.DownloadProgress progress:
                _dispatcher.Post(() => DownloadProgress?.Invoke(this, progress));
                break;
            case CoreEvent.ChapterDownloaded done:
                _dispatcher.Post(() => ChapterDownloaded?.Invoke(this, done));
                break;
        }
    }

    private sealed class SearchRelay(Action<SourceResults> onResults) : SearchListener
    {
        public void OnSourceResults(SourceResults @results) => onResults(@results);
    }

    private sealed class Listener(CoreHost host) : EventListener
    {
        public void OnEvent(CoreEvent @event) => host.Raise(@event);
    }
}

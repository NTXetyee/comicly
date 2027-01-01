package app.comicly.tracking

import app.comicly.core.ManualEntry
import app.comicly.core.ManualSearchResult
import app.comicly.core.ManualTracker
import app.comicly.core.SyncLogItem
import app.comicly.core.SyncQueueItem
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.core.TrackerAccount
import app.comicly.core.TrackerOverview
import app.comicly.core.TrackerSearchResult
import app.comicly.core.TrackerSignIn
import app.comicly.core.TrackerStatus
import app.comicly.core.TrackerSyncResult
import app.comicly.data.CoreGateway

/** The trackers every screen offers. MangaDex is not one of them. */
val TRACKERS = listOf(Tracker.ANI_LIST, Tracker.MY_ANIME_LIST, Tracker.KITSU, Tracker.MANGA_UPDATES, Tracker.MANGA_BAKA)

/** Trackers that sign in with a name and password; the others sign in on their own web page. */
val Tracker.usesPassword: Boolean get() = this == Tracker.KITSU || this == Tracker.MANGA_UPDATES

/**
 * The core's tracker calls. Open, because most of them need a real account and the network: tests
 * answer for the tracker.
 */
open class TrackerCalls(private val core: CoreGateway) {
    open suspend fun preferred(): Tracker = core.call { preferredTracker() }

    open suspend fun preferredChoices(): List<Tracker> = core.call { preferredTrackerChoices() }.filter { it in TRACKERS }

    open suspend fun setPreferred(tracker: Tracker) = core.call { setPreferredTracker(tracker) }

    open suspend fun account(tracker: Tracker): TrackerAccount? = core.call { trackerAccount(tracker) }

    open suspend fun signInUrl(tracker: Tracker): String = core.call { trackerSignInUrl(tracker) }

    open suspend fun isRedirect(tracker: Tracker, url: String): Boolean = core.call { trackerIsRedirect(tracker, url) }

    open suspend fun signIn(tracker: Tracker, url: String): TrackerSignIn = core.call { trackerSignIn(tracker, url) }

    open suspend fun signInPassword(tracker: Tracker, user: String, password: String): TrackerSignIn =
        core.call { trackerSignInPassword(tracker, user, password) }

    open suspend fun signOut(tracker: Tracker) = core.call { trackerSignOut(tracker) }

    open suspend fun sync(tracker: Tracker, force: Boolean): TrackerSyncResult? = core.call { trackerSync(tracker, force) }

    open suspend fun overview(tracker: Tracker): TrackerOverview = core.call { trackerOverview(tracker) }

    open suspend fun titles(tracker: Tracker): List<TrackedTitle> = core.call { trackerTitles(tracker) }

    open suspend fun queue(tracker: Tracker): List<SyncQueueItem> = core.call { syncQueue(tracker) }

    open suspend fun export(tracker: Tracker): String = core.call { trackerExport(tracker) }

    // A library title on the preferred tracker (M6).
    open suspend fun entry(titleId: Long): TrackedTitle? = core.call { trackerTitle(titleId) }

    open suspend fun update(titleId: Long, status: TrackerStatus?, progress: Int?, score: Double?) =
        core.call { trackerUpdate(titleId, status, progress?.toUInt(), score) }

    open suspend fun search(tracker: Tracker, query: String): List<TrackerSearchResult> = core.call { trackerSearch(tracker, query) }

    open suspend fun track(titleId: Long, result: TrackerSearchResult, status: TrackerStatus?) =
        core.call { trackerTrack(titleId, result, status) }

    open suspend fun removeEntry(titleId: Long) = core.call { trackerRemoveEntry(titleId) }

    open suspend fun unlink(titleId: Long) = core.call { trackerUnlink(titleId) }

    open suspend fun forget(tracker: Tracker, mediaId: Long) = core.call { trackerForget(tracker, mediaId) }

    // The trackers edited by hand.
    open suspend fun manualTrackers(titleId: Long): List<ManualTracker> =
        core.call { manualTrackers(titleId) }.filter { it.tracker in TRACKERS }

    open suspend fun manualSearch(tracker: Tracker, query: String): List<ManualSearchResult> = core.call { manualSearch(tracker, query) }

    open suspend fun manualTrack(titleId: Long, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?): ManualEntry =
        core.call { manualTrack(titleId, tracker, result, status) }

    open suspend fun manualSave(titleId: Long, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double): ManualEntry =
        core.call { manualSave(titleId, tracker, status, progress.toUInt(), score) }

    open suspend fun manualRefresh(titleId: Long, tracker: Tracker): ManualEntry? = core.call { manualRefresh(titleId, tracker) }

    open suspend fun manualStop(titleId: Long, tracker: Tracker, removeFromList: Boolean) =
        core.call { manualStop(titleId, tracker, removeFromList) }

    // Sync center and Link titles.
    open suspend fun log(limit: Int): List<SyncLogItem> = core.call { syncLog(limit.toUInt()) }

    open suspend fun undo(id: Long) = core.call { syncUndo(id) }

    open suspend fun link(tracker: Tracker, mediaId: Long, sourceId: String, key: String): Long =
        core.call { trackerLink(tracker, mediaId, sourceId, key) }

    open suspend fun searchAgain(tracker: Tracker) = core.call { trackerSearchAgain(tracker) }
}

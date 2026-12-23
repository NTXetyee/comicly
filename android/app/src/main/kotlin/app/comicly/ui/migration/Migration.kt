package app.comicly.ui.migration

import app.comicly.core.MigrationCandidate
import app.comicly.core.SourceInfo

/** Candidates shown per source, as on Windows. */
internal const val PER_SOURCE = 6

/** A score from here on is a clear name match (Windows uses the same to preselect). */
private const val CONFIDENT = 0.9

/** A title on another source, with what the screen shows about it. */
data class Candidate(
    val match: MigrationCandidate,
    val sourceName: String,
    val language: String?,
    /** Null while being counted, or when [countFailed]. */
    val chapters: Int? = null,
    val countFailed: Boolean = false,
) {
    val id: Pair<String, String> get() = match.sourceId to match.key
    val confident: Boolean get() = match.score >= CONFIDENT
}

internal fun candidate(match: MigrationCandidate, source: SourceInfo) =
    Candidate(match, source.name, source.languages.singleOrNull())

/** Best name match first; equal ones keep the order they came in. */
internal fun List<Candidate>.merged(more: List<Candidate>): List<Candidate> = (this + more).sortedByDescending { it.match.score }

/** How far a match picked without being looked at must be ahead of the next one on its source (the core's matching asks the same). */
private const val AHEAD = 0.08

/**
 * The match to suggest for one of many titles: a clear name match, unless its source has another
 * that is nearly as good (a colored edition, a side story). Expects the best one first.
 */
internal fun List<Candidate>.clearMatch(): Candidate? = firstOrNull { best ->
    best.confident && none { it !== best && it.match.sourceId == best.match.sourceId && best.match.score - it.match.score < AHEAD }
}

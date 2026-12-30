package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.refresh.GuideHosts

/** Whether [guideId] waits for no end of what plays: it comes from none of the sources ([apart]), or has nothing to show yet where [mayComeBesideAStream]. */
suspend fun comesWhateverPlays(guideId: String, apart: GuideHosts, guides: GuideStore, sources: SourceRegistry, isCapped: suspend () -> Boolean): Boolean =
    // Whether it is apart may take long to read.
    mayFirstComeBesideAStream(guideId, guides, sources, isCapped) || apart.isApart(guideId)

/**
 * Whether [guideId], which holds no programme yet, may be downloaded beside what plays: each account that uses it is known to allow more than one
 * connection. One whose limit is not known is taken to allow a single one, which the guide would take from the stream. For a profile that has a
 * rating cap ([isCapped]) it comes whatever the accounts allow: a channel would soon play with nothing to tell that it is above the cap.
 */
suspend fun mayFirstComeBesideAStream(guideId: String, guides: GuideStore, sources: SourceRegistry, isCapped: suspend () -> Boolean): Boolean =
    !guides.hasProgrammes(guideId) && (allowMoreThanOneConnection(guideId, guides, sources) || isCapped())

private suspend fun allowMoreThanOneConnection(guideId: String, guides: GuideStore, sources: SourceRegistry): Boolean {
    val using = guides.sourcesUsing(guideId).mapTo(HashSet()) { it.sourceId }
    return using.isNotEmpty() && sources.all().filter { it.id in using }.all { it.max_connections > 1 }
}

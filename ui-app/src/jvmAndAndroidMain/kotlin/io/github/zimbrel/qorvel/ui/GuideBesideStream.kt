package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.refresh.GuideHosts

/** Whether [guideId] waits for no end of what plays: it comes from none of the sources ([apart]), or has nothing to show yet where [mayComeBesideAStream]. */
suspend fun comesWhateverPlays(guideId: String, apart: GuideHosts, guides: GuideStore, sources: SourceRegistry): Boolean =
    // Whether it is apart may take long to read.
    (!guides.hasProgrammes(guideId) && mayComeBesideAStream(guideId, guides, sources)) || apart.isApart(guideId)

/**
 * Whether [guideId] may be downloaded beside what plays: each account that uses it is known to allow more than one connection. One whose limit
 * is not known is taken to allow a single one, which the guide would take from the stream.
 */
suspend fun mayComeBesideAStream(guideId: String, guides: GuideStore, sources: SourceRegistry): Boolean {
    val using = guides.sourcesUsing(guideId).mapTo(HashSet()) { it.sourceId }
    return using.isNotEmpty() && sources.all().filter { it.id in using }.all { it.max_connections > 1 }
}

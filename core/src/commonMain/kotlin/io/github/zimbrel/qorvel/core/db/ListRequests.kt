package io.github.zimbrel.qorvel.core.db

/** Stands for the list of all the sources together where that of one is asked for. */
const val ALL_SOURCES = ""

/** The list that profile [profileId] has of source [sourceId], or of [ALL_SOURCES]. */
data class ListKey(val profileId: String, val sourceId: String)

/**
 * The list of every profile no longer holds: what the providers deliver, or what was found of it, changes. To be called in the
 * transaction that changes it, so that nothing that stops the app leaves a list that looks right; [EffectiveListStore] then makes
 * another, from all of it read again. What the user alone does is told by [outdateOverlays], which spares that reading: when in doubt,
 * this one.
 *
 * Only the lists that source [sourceId] is in when it alone changes: those of the other sources hold.
 */
internal fun QorvelDatabase.outdateLists(sourceId: String? = null) {
    // One for them all, which are made from the same channels; what follows it is the request of each.
    val delivered = newRecordId()
    profileQueries.selectAll().executeAsList().forEach { profile ->
        val request = "$delivered$DELIVERED_END${newRecordId()}"
        if (sourceId == null) effectiveListQueries.outdate(request, profile.id) else effectiveListQueries.outdateOfSource(request, profile.id, sourceId)
    }
}

/** As [outdateLists], when only what the user did or chose for the household changed: no channel nor group of a provider did. */
internal fun QorvelDatabase.outdateOverlays(sourceId: String? = null) = profileQueries.selectAll().executeAsList().forEach { outdateList(it.id, sourceId) }

/** As [outdateOverlays], for what profile [profileId] alone has. */
internal fun QorvelDatabase.outdateList(profileId: String, sourceId: String? = null) {
    val request = newRecordId()
    if (sourceId == null) effectiveListQueries.outdateOverlay(request, profileId) else effectiveListQueries.outdateOverlayOfSource(request, profileId, sourceId)
}

/** As [outdateOverlays], for the lists of one source each alone. */
internal fun QorvelDatabase.outdateListsOfSources() =
    profileQueries.selectAll().executeAsList().forEach { effectiveListQueries.outdateOverlaysOfSources(newRecordId(), it.id) }

/** Deletes the list that each profile has of source [sourceId]; the rows go with those of the lists that are replaced. */
internal fun QorvelDatabase.deleteLists(sourceId: String) = profileQueries.selectAll().executeAsList().forEach { effectiveListQueries.deleteBySource(it.id, sourceId) }

/** The first request of a list, for what is [delivered] when it is known. */
internal fun newListRequest(delivered: String? = null): String = (delivered ?: newRecordId()) + DELIVERED_END + newRecordId()

/** The part of a request that is another one each time [outdateLists] is called: as long as it stays, the providers deliver the same. */
internal val Effective_list.delivered: String get() = request.substringBefore(DELIVERED_END, missingDelimiterValue = "")

/** Between the two parts of a request; the query `outdateOverlay` looks for it. */
private const val DELIVERED_END = "/"

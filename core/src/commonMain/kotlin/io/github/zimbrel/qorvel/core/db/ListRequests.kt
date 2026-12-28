package io.github.zimbrel.qorvel.core.db

/**
 * The list of every profile no longer holds: what the providers deliver, or what was found of it, changes. To be called in the
 * transaction that changes it, so that nothing that stops the app leaves a list that looks right; [EffectiveListStore] then makes
 * another, from all of it read again. What the user alone does is told by [outdateOverlays], which spares that reading: when in doubt,
 * this one.
 */
internal fun QorvelDatabase.outdateLists() {
    // One for them all, which are made from the same channels; what follows it is the request of each.
    val delivered = newRecordId()
    profileQueries.selectAll().executeAsList().forEach { effectiveListQueries.outdate("$delivered$DELIVERED_END${newRecordId()}", it.id) }
}

/** As [outdateLists], when only what the user did or chose for the household changed: no channel nor group of a provider did. */
internal fun QorvelDatabase.outdateOverlays() = profileQueries.selectAll().executeAsList().forEach { outdateList(it.id) }

/** As [outdateOverlays], for what profile [profileId] alone has. */
internal fun QorvelDatabase.outdateList(profileId: String) {
    effectiveListQueries.outdateOverlay(request = newRecordId(), profile_id = profileId)
}

/** The first request of a profile. */
internal fun newListRequest(): String = newRecordId() + DELIVERED_END + newRecordId()

/** The part of a request that is another one each time [outdateLists] is called: as long as it stays, the providers deliver the same. */
internal val Effective_list.delivered: String get() = request.substringBefore(DELIVERED_END, missingDelimiterValue = "")

/** Between the two parts of a request; the query `outdateOverlay` looks for it. */
private const val DELIVERED_END = "/"

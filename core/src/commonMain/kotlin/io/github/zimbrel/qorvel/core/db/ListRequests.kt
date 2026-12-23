package io.github.zimbrel.qorvel.core.db

/**
 * The list of every profile no longer holds: something they all are made from changes. To be called in the transaction that changes
 * it, so that nothing that stops the app leaves a list that looks right; [EffectiveListStore] then makes another.
 */
internal fun QorvelDatabase.outdateLists() = profileQueries.selectAll().executeAsList().forEach { outdateList(it.id) }

/** As [outdateLists], for what profile [profileId] alone has. */
internal fun QorvelDatabase.outdateList(profileId: String) {
    effectiveListQueries.outdate(request = newRecordId(), profile_id = profileId)
}

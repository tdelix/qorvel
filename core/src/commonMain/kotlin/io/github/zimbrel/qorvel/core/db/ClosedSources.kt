package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.ChildAccess
import io.github.zimbrel.qorvel.core.overlay.childSources
import io.github.zimbrel.qorvel.core.profile.ChildrenHeldBefore
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sync.HeldChildren

/**
 * Those that a profile is not to be shown anything of, be they on this device or not: something may be organised of one that is still to come. [exceptions], or all but these when [areOthers].
 */
internal data class ClosedSources(private val areOthers: Boolean, private val exceptions: Set<String>) {
    /** Whether the profile is shown everything. */
    val areNone: Boolean get() = !areOthers && exceptions.isEmpty()

    /** False without a source, and for [ALL_SOURCES], which is none. */
    operator fun contains(sourceId: String?): Boolean = sourceId != null && sourceId != ALL_SOURCES && (sourceId in exceptions) != areOthers

    companion object {
        val NONE = ClosedSources(areOthers = false, emptySet())
        val ALL = ClosedSources(areOthers = true, emptySet())
    }
}

/**
 * The sources that profile [profileId] is not to be shown anything of: none but for a child's, those that a parent refused, or is still to answer about; all of them as long as
 * this device never read all of its vault ([HeldChildren]). Whatever reads something else than the
 * list of the profile, which has none of them, is to leave out what is theirs. In a transaction.
 */
internal fun QorvelDatabase.closedSources(profileId: String, isListPerSource: Boolean): ClosedSources {
    if (profileQueries.selectIsChild(profileId).executeAsOneOrNull() != true) return ClosedSources.NONE
    if (HeldChildren(this).areHeld()) return ClosedSources.ALL
    val answers = childSources()
    val before = if (isListPerSource) ChildrenHeldBefore(this).read() else null
    fun isClosed(sourceId: String) = answers.accessOf(profileId, sourceId, before, isListPerSource) != ChildAccess.SHOWN
    // No source has that name: it is as any that nothing is said of.
    val areOthers = isClosed(ALL_SOURCES)
    return ClosedSources(areOthers, (answers.sources() + before?.sources.orEmpty()).filterTo(HashSet()) { isClosed(it) != areOthers })
}

/** Has no list of profile [profileId] show anything of its [closedSources], from this transaction on: one that does is no longer in place, until another one is made. */
internal fun QorvelDatabase.withdrawClosedSources(profileId: String, isListPerSource: Boolean) {
    val closed = closedSources(profileId, isListPerSource).also { if (it.areNone) return }
    val here = sourceQueries.selectAll().executeAsList().map { it.id }.filter { it in closed }
    effectiveListQueries.selectLists(profileId).executeAsList()
        .filter { list -> list.list_id?.let { listId -> here.any { effectiveListQueries.selectHasSource(listId, it).executeAsOne() } } == true }
        .forEach { effectiveListQueries.withdraw(newRecordId(), profileId, it.source_id) }
}

/**
 * What a former version of the app did not know of, a refusal that another device told of among others, is held to from the opening of the database on, before any screen reads a list: nothing
 * else would have the lists made again. Writes nothing when no child is shown what it is not to be.
 */
fun QorvelDatabase.withdrawClosedLists(isListPerSource: Boolean = IS_LIST_PER_SOURCE) = transaction {
    profileQueries.selectAll().executeAsList().filter { it.is_child }.forEach { withdrawClosedSources(it.id, isListPerSource) }
}

/** No list of profile [profileId] is in place any more: a child is not to read what was made for an adult, nor anything as long as this device has the vault in part. In the transaction that says so. */
internal fun QorvelDatabase.withdrawLists(profileId: String) =
    effectiveListQueries.selectLists(profileId).executeAsList().forEach { effectiveListQueries.withdraw(newRecordId(), profileId, it.source_id) }

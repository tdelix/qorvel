package io.github.zimbrel.qorvel.core.db

import kotlin.time.Instant

/**
 * Notes the channels and the groups each refresh brings, and the groups it takes away, for [RenamedChannelStore] and
 * [RenameProposalStore] to tell what those that are gone became. A list read with
 * another address or other secrets than the one before may be that of another provider: nothing from before it is compared to
 * anything from then on.
 *
 * To be called in the transaction that puts a list in place.
 */
internal class ChannelTurnover(database: QorvelDatabase) {
    private val appeared = database.channelAppearedQueries
    private val channels = database.channelQueries
    private val groups = database.providerGroupQueries
    private val movedGroups = database.groupTurnoverQueries
    private val proposals = database.renameProposalQueries
    private val settings = database.deviceSettingQueries

    /** Before the staged channels of [sourceId] and the groups [newGroups], by their keys, are put in place, its list being read [at] that time. */
    fun note(sourceId: String, newGroups: Set<String>, at: Instant) {
        if (channels.selectIsFormer(sourceId).executeAsOneOrNull() == true) {
            appeared.deleteBySource(sourceId)
            movedGroups.deleteBySource(sourceId)
            proposals.deleteBySource(sourceId)
            settings.replace(key(sourceId), at.toEpochMilliseconds().toString(), at.toEpochMilliseconds())
        } else if (channels.selectAnyKey(sourceId).executeAsOneOrNull() != null) {
            // Otherwise it is the first list: nothing was there before.
            appeared.insertStaged(at.toEpochMilliseconds(), sourceId)
            noteGroups(sourceId, newGroups, at)
        }
    }

    private fun noteGroups(sourceId: String, newGroups: Set<String>, at: Instant) {
        val stored = groups.selectAdults(sourceId).executeAsList().associateBy { it.key }
        if (newGroups == stored.keys) return
        val known = movedGroups.selectBySource(sourceId).executeAsList().associateBy { it.key }
        for (key in newGroups - stored.keys) {
            // One that is back is no news.
            if (known[key]?.gone_name != null) movedGroups.deleteOne(sourceId, key) else movedGroups.replace(sourceId, key, null, 0L, null, at.toEpochMilliseconds())
        }
        for (group in stored.values) {
            if (group.key in newGroups) continue
            // Most of all it had: the few that kept their key tell nothing of the others.
            val most = channels.selectWhereGroupGoes(sourceId, group.key).executeAsList().firstOrNull()
                ?.takeIf { it.channels * 2 > channels.selectCountOfGroup(sourceId, group.key).executeAsOne() }
            movedGroups.replace(sourceId, group.key, group.name, group.adult_found, most?.group_key, at.toEpochMilliseconds())
        }
    }

    /** The list of [sourceId] changed: what was proposed may not hold any more, and is to be looked for again. */
    fun askProposals(sourceId: String, at: Instant) {
        proposals.deleteBySource(sourceId)
        settings.replace(dueKey(sourceId), at.toEpochMilliseconds().toString(), at.toEpochMilliseconds())
    }

    /** When the list of [sourceId] changed, as long as its proposals were not looked for since; null then. */
    fun proposalsDue(sourceId: String): Long? = settings.selectByKey(dueKey(sourceId)).executeAsOneOrNull()?.value_?.toLongOrNull()

    fun proposalsFound(sourceId: String) = settings.deleteByKey(dueKey(sourceId))

    /** The channels of [sourceId] gone by that time are not to be compared; null when all may be. */
    fun comparedSince(sourceId: String): Long? = settings.selectByKey(key(sourceId)).executeAsOneOrNull()?.value_?.toLongOrNull()

    /** Forgets what came or left [before], which is no news any more, and what was proposed by then. */
    fun deleteBefore(sourceId: String, before: Instant) {
        appeared.deleteBefore(sourceId, before.toEpochMilliseconds())
        movedGroups.deleteBefore(sourceId, before.toEpochMilliseconds())
        proposals.deleteBefore(sourceId, before.toEpochMilliseconds())
    }

    /** Forgets all of [sourceId], which is deleted. */
    fun forget(sourceId: String) {
        appeared.deleteBySource(sourceId)
        movedGroups.deleteBySource(sourceId)
        proposals.deleteBySource(sourceId)
        settings.deleteByKey(key(sourceId))
        settings.deleteByKey(dueKey(sourceId))
    }

    private fun key(sourceId: String) = "channels_compared_since:$sourceId"

    private fun dueKey(sourceId: String) = "renames_due:$sourceId"
}

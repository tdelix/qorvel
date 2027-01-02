package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import kotlin.time.Duration.Companion.days

/**
 * Where the journal of a storage holds something sealed under a later vault key than that of the keyring in force: this device goes on without it, and
 * reads the journal again from there once it has that key. Nothing proves the epoch that is said: whoever writes to the storage may say any. In a transaction.
 */
internal class LaterKeys(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    /** [epoch] is the lowest one that is waited for; [position] is before the first thing that waits, null for the beginning. It waits since [since]. */
    class Waiting(val epoch: Long, val position: String?, val since: Long)

    fun of(storageId: String): Waiting? =
        settings.selectByKey(PREFIX + storageId).executeAsOneOrNull()?.let { row ->
            row.value_.split(' ', limit = 2).let { Waiting(it[0].toLong(), it.getOrNull(1), row.updated_at) }
        }

    /** Whether the household is to do without snapshots at [now] for what waits: no longer than [LONGEST], for the epoch may be one that nobody ever had. */
    fun isHeldUp(storageId: String, now: Long): Boolean = of(storageId)?.let { !it.isTooOld(now) } == true

    /** Whether anything waits, of any storage and since whenever: what is not waited for any more is not read for all that. */
    fun isAnyWaiting(): Boolean = settings.countBetween(PREFIX, PREFIX_END).executeAsOne() > 0

    /** Whether what waits did so for too long: it is read if its key comes all the same, and nothing else is kept back for it. */
    fun isGivenUp(storageId: String, now: Long): Boolean = of(storageId)?.isTooOld(now) == true

    private fun Waiting.isTooOld(now: Long) = now - since >= LONGEST.inWholeMilliseconds

    /**
     * When the journal of [storageId], read at [now], is to be said to have been read last. As before, for a device that was away for longer than removals
     * are remembered, as long as the snapshot to start again from may be what waits: it is to be taken as by whoever comes back.
     */
    fun readAt(storageId: String, now: Long): Long {
        val before = database.syncCursorQueries.selectUpdatedAt(storageId).executeAsOneOrNull() ?: return now
        return if (now - before > Snapshots.REMEMBERED.inWholeMilliseconds && isHeldUp(storageId, now)) before else now
    }

    /** Something of [epoch] comes after how far the journal of [storageId] is read. */
    fun note(storageId: String, epoch: Long, now: Long) {
        val former = of(storageId)
        if (former != null && former.epoch <= epoch) return
        val position = if (former == null) database.syncCursorQueries.selectPosition(storageId).executeAsOneOrNull() else former.position
        settings.replace(PREFIX + storageId, listOfNotNull(epoch, position).joinToString(" "), former?.since ?: now)
    }

    /** Has the journal of [storageId] read again from what waited, when [epoch] is one that was waited for. The time of the last reading stays. */
    fun takeUp(storageId: String, epoch: Long) {
        val waiting = of(storageId)?.takeIf { it.epoch <= epoch } ?: return
        settings.deleteByKey(PREFIX + storageId)
        val cursors = database.syncCursorQueries
        val readAt = cursors.selectUpdatedAt(storageId).executeAsOneOrNull() ?: return
        if (waiting.position == null) cursors.forget(storageId) else cursors.replace(storageId, waiting.position, readAt)
    }

    /** The journal is to be read again from its beginning, or belongs to a vault that is given up. */
    fun forgetAll() = settings.deleteBetween(PREFIX, PREFIX_END)

    internal companion object {
        val LONGEST = 30.days
        private const val PREFIX = "vault_later_key:"

        /** The character after the last one of [PREFIX]. */
        private const val PREFIX_END = "vault_later_key;"
    }
}

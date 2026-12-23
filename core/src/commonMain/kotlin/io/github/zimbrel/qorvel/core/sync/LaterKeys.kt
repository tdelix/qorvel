package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * Where the journal of a storage holds something sealed under a later vault key than that of the keyring in force: this device goes on without it, and
 * reads the journal again from there once it has that key. Nothing proves the epoch that is said: whoever writes to the storage may say any. In a transaction.
 */
internal class LaterKeys(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    /** [epoch] is the lowest one that is waited for; [position] is before the first thing that waits, null for the beginning. */
    class Waiting(val epoch: Long, val position: String?)

    fun of(storageId: String): Waiting? =
        settings.selectByKey(PREFIX + storageId).executeAsOneOrNull()?.value_?.split(' ', limit = 2)?.let { Waiting(it[0].toLong(), it.getOrNull(1)) }

    /** Something of [epoch] comes after how far the journal of [storageId] is read. */
    fun note(storageId: String, epoch: Long, now: Long) {
        val former = of(storageId)
        if (former != null && former.epoch <= epoch) return
        val position = if (former == null) database.syncCursorQueries.selectPosition(storageId).executeAsOneOrNull() else former.position
        settings.replace(PREFIX + storageId, listOfNotNull(epoch, position).joinToString(" "), now)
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

    private companion object {
        const val PREFIX = "vault_later_key:"

        /** The character after the last one of [PREFIX]. */
        const val PREFIX_END = "vault_later_key;"
    }
}

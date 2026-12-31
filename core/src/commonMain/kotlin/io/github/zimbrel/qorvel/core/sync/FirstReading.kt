package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * The first reading of a storage, by a device that joined its vault or put it there: what its user has just asked for, and waits for. It is noted from its
 * beginning until the journal was read to its end once, whatever launches that takes. A journal that is read again from its beginning is none. In a transaction.
 */
internal class FirstReading(private val database: QorvelDatabase, private val storageId: String) {
    private val settings = database.deviceSettingQueries

    /** Whether the reading that starts at [now], or goes on, is that one. */
    fun isUnderWay(now: Long): Boolean {
        if (settings.selectByKey(KEY + storageId).executeAsOneOrNull() != null) return true
        // What was read of a storage once stays known, though its journal is to be read again.
        val isKnown = database.syncCursorQueries.selectPosition(storageId).executeAsOneOrNull() != null || database.snapshotReadQueries.selectOne(storageId).executeAsOneOrNull() != null
        if (!isKnown) settings.replace(KEY + storageId, "", now)
        return !isKnown
    }

    /** The journal is read to its end. */
    fun end() = settings.deleteByKey(KEY + storageId)

    internal companion object {
        private const val KEY = "vault_first_reading:"

        /** The character after the last one of [KEY]. */
        private const val KEY_END = "vault_first_reading;"

        /** Whether that of any storage is not over. */
        fun isAnyUnderWay(database: QorvelDatabase): Boolean = database.deviceSettingQueries.countBetween(KEY, KEY_END).executeAsOne() > 0

        /** The vault is given up, or put on another storage. */
        fun forgetAll(database: QorvelDatabase) = database.deviceSettingQueries.deleteBetween(KEY, KEY_END)
    }
}

/**
 * Whether this device knows that it read its storage in part: the first reading is not over, or something waits for a later key of the vault, which may come with other words. However long it has
 * waited: the words that are known here may be former ones all the same. In a transaction.
 */
internal fun isReadInPart(database: QorvelDatabase): Boolean = FirstReading.isAnyUnderWay(database) || LaterKeys(database).isAnyWaiting()

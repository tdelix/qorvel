package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.db.withdrawLists

/**
 * The first reading of a storage, by a device that joined its vault or put it there: what its user has just asked for, and waits for. It is noted from its
 * beginning until the journal was read to its end once, whatever launches that takes. A journal that is read again from its beginning is none. In a transaction.
 */
internal class FirstReading(private val database: QorvelDatabase, private val storageId: String) {
    private val settings = database.deviceSettingQueries

    /** Whether the reading that starts at [now], or goes on, is that one. */
    fun isUnderWay(now: Long): Boolean {
        if (settings.selectByKey(KEY + storageId).executeAsOneOrNull() == null) {
            // What was read of a storage once stays known, though its journal is to be read again.
            val isKnown = database.syncCursorQueries.selectPosition(storageId).executeAsOneOrNull() != null || database.snapshotReadQueries.selectOne(storageId).executeAsOneOrNull() != null
            if (isKnown) return false
            settings.replace(KEY + storageId, "", now)
        }
        HeldChildren(database).begin(now)
        return true
    }

    /** The journal is read to its end at [now]. */
    fun end(now: Long) {
        settings.deleteByKey(KEY + storageId)
        val later = LaterKeys(database)
        // Nor was all of it read as long as something waits for a later key of the vault, unless nobody ever had that key.
        if (!later.isAnyWaiting() || later.isGivenUp(storageId, now)) HeldChildren(database).end(now)
    }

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

/**
 * The profiles of children are shown nothing from the beginning of the first reading of a vault until this device read all of it once: what a parent refused them may be in what is still to come.
 * That never comes back for this vault, whatever is read again, and wherever the vault or the device goes. In a transaction.
 */
internal class HeldChildren(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    private fun vault(): String? = database.vaultQueries.selectOne().executeAsOneOrNull()?.vault_id?.toHexString()

    private fun noted(): String? = settings.selectByKey(KEY).executeAsOneOrNull()?.value_

    fun areHeld(): Boolean = noted()?.takeIf { it.startsWith(IN_PART) }?.let { it == IN_PART + vault() } == true

    /** The first reading of the vault is under way at [now], for all that is known of it. */
    fun begin(now: Long) {
        val vault = vault() ?: return
        if (noted()?.removePrefix(IN_PART) == vault) return
        settings.replace(KEY, IN_PART + vault, now)
        children().forEach { database.withdrawLists(it) }
    }

    /** This device has all that its vault held at [now]. Written once: whoever follows the settings is not to be told for nothing. */
    fun end(now: Long) {
        val vault = vault() ?: return
        if (noted() == vault) return
        val wereHeld = areHeld()
        settings.replace(KEY, vault, now)
        if (wereHeld) children().forEach { database.outdateList(it) }
    }

    /** The vault is given up. That it was read whole stays known, for a device that takes its place in it again. */
    fun giveUp() {
        if (noted()?.startsWith(IN_PART) != true) return
        settings.deleteByKey(KEY)
        children().forEach { database.outdateList(it) }
    }

    private fun children(): List<String> = database.profileQueries.selectAll().executeAsList().filter { it.is_child }.map { it.id }

    private companion object {
        /** The vault that was read whole, in hexadecimal, or after [IN_PART] the one that never was. */
        const val KEY = "vault_read_whole"
        const val IN_PART = "in part "
    }
}

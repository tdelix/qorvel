package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * The storage that this device put the vault on, as long as no snapshot is known of it: its journal began empty, and nobody but this device can tell what
 * was written before. In a transaction.
 */
internal class BareStorage(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    /**
     * The vault is put on a storage. What was read of any other says nothing of this one, even at the same address, where the vault may have been lost: it is
     * read from its beginning, and what was refused elsewhere is not in it. A vault that never changed its key is a new one: all that it holds is still to be
     * sent there, and no snapshot is to tell it.
     */
    fun begin(now: Long) {
        RefusedEntries(database, appVersion = "").leaveBehind(now)
        LaterKeys(database).forgetAll()
        FirstReading.forgetAll(database)
        // Nobody has more of the vault than this device, unless it was still reading it itself.
        HeldChildren(database).run { if (!areHeld()) end(now) }
        database.syncCursorQueries.deleteAll()
        database.snapshotReadQueries.deleteAll()
        if (database.keyringQueries.selectLatest().executeAsOne().epoch > 1) settings.replace(KEY, "", now) else end()
    }

    fun isIt(): Boolean = settings.selectByKey(KEY).executeAsOneOrNull() != null

    /** It has a snapshot, or the vault is given up. */
    fun end() = settings.deleteByKey(KEY)

    private companion object {
        const val KEY = "vault_bare_storage"
    }
}

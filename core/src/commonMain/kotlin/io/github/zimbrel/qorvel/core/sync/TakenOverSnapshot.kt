package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * The snapshot, by the hash of its header, that this device takes though the one that made it has no place in the vault any more: this device took that
 * place away as it joined, before it had read anything, and no other device may be left to publish what the snapshot alone holds.
 *
 * It is noted before the storage takes that place away, as nothing says afterwards whose snapshot it was: the app may stop right then. Nor does this device forget it as
 * it gives a vault up, for it may not have read it yet. It names these very bytes: of another vault, or once they are read, it says nothing. In a transaction, or alone.
 */
internal class TakenOverSnapshot(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    fun isIt(hash: ByteArray): Boolean = settings.selectByKey(KEY).executeAsOneOrNull()?.value_ == hash.toHexString()

    fun keep(hash: ByteArray, now: Long) = settings.replace(KEY, hash.toHexString(), now)

    private companion object {
        const val KEY = "vault_taken_over_snapshot"
    }
}

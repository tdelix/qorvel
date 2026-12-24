package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * The snapshot, by the hash of its header, that this device takes though the one that made it has no place in the vault any more: this device took that
 * place away as it joined, before it had read anything, and no other device may be left to publish what the snapshot alone holds. In a transaction, or alone.
 */
internal class TakenOverSnapshot(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    fun isIt(hash: ByteArray): Boolean = kept().contentEquals(hash)

    fun kept(): ByteArray? = settings.selectByKey(KEY).executeAsOneOrNull()?.value_?.hexToByteArray()

    fun keep(hash: ByteArray, now: Long) = settings.replace(KEY, hash.toHexString(), now)

    fun forget() = settings.deleteByKey(KEY)

    private companion object {
        const val KEY = "vault_taken_over_snapshot"
    }
}

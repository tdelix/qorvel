package io.github.zimbrel.qorvel.core.secret

/**
 * Where [CipherSecretVault] keeps its encrypted rows, one per source: the `source_secret` table,
 * through `SourceStore`. Blocking; the vault calls it on its I/O context.
 */
interface SecretRows {

    /** Every stored row, by source id. */
    fun allSecrets(): Map<String, ByteArray>

    /** Stores [cipher] for [sourceId], replacing any previous row. */
    fun putSecret(sourceId: String, cipher: ByteArray)

    /** Deletes the row of [sourceId]; does nothing when there is none. */
    fun deleteSecret(sourceId: String)
}

package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.SourceContent
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamAccount
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Instant

/** A source and its secrets, null when the vault misses one of them: they are to be asked again. */
class OpenedSource(val source: Source, val secrets: SourceSecrets?) {
    // Never the source: its generated toString prints the port and the base path.
    override fun toString(): String = "OpenedSource(type=${source.type}, secrets=$secrets)"
}

/**
 * The user's sources with their secrets: what [store] keeps in clear and what [vault] encrypts.
 *
 * No transaction covers both, and the vault writes one field at a time. So each change runs alone and to
 * its end, even when its caller is cancelled, in an order that never leaves credentials next to the
 * address of another provider: at worst the secrets are missing, and are asked again.
 *
 * What the user typed is checked before anything is written; a refusal is an [IllegalArgumentException]
 * whose message quotes no value.
 */
class SourceRegistry(
    private val store: SourceStore,
    private val vault: SecretVault,
    private val ioContext: CoroutineContext,
) {
    private val writeLock = Mutex()

    /** Source [id] with the secrets of the vault, read between two changes; null when there is no such source. */
    suspend fun open(id: String): OpenedSource? = writeLock.withLock { read(id) }

    /**
     * Runs [block] if source [opened] still has the address and the secrets it was opened with, and returns
     * its result; null when it was deleted or changed (a new name is no change). No change of a source
     * happens during [block], which must not call this registry.
     */
    suspend fun <T : Any> ifUnchanged(opened: OpenedSource, block: suspend () -> T): T? = writeLock.withLock {
        val current = read(opened.source.id)
        val same = current != null && current.source.address() == opened.source.address() &&
            current.secrets?.fields() == opened.secrets?.fields()
        if (same) block() else null
    }

    private suspend fun read(id: String): OpenedSource? {
        val source = withContext(ioContext) { store.get(id) } ?: return null
        val fields = SecretField.entries.mapNotNull { field -> vault.get(field.keyOf(id))?.let { field to it } }.toMap()
        return OpenedSource(source, SourceSecrets.of(source.type, fields))
    }

    /** Every source, in the order they were added. */
    suspend fun all(): List<Source> = withContext(ioContext) { store.all() }

    /**
     * Adds a source of the type of [secrets] and returns its identifier. Nothing is left of it when the
     * vault fails. [address] may be null for an M3U source only.
     */
    suspend fun add(
        name: String,
        address: SourceAddress?,
        secrets: SourceSecrets,
        streamFormatOverride: XtreamStreamFormat? = null,
    ): String {
        check(secrets.type, address, secrets.fields().values)
        return writeWhole {
            val id = withContext(ioContext) { store.add(secrets.type, name, address, streamFormatOverride) }
            try {
                putSecrets(id, secrets)
            } catch (e: Exception) {
                deleteAll(id) { store.discard(id) }
                throw e
            }
            id
        }
    }

    /**
     * Replaces what the user sets on source [id]; with [secrets], of the source's type, its secrets too.
     * Without them those of the vault stay. When the vault fails, the source is left without any secret.
     */
    suspend fun update(
        id: String,
        name: String,
        address: SourceAddress?,
        streamFormatOverride: XtreamStreamFormat?,
        secrets: SourceSecrets? = null,
    ) = writeWhole {
        val type = requireNotNull(withContext(ioContext) { store.get(id) }) { "no such source" }.type
        require(secrets == null || secrets.type == type) { "secrets of another source type" }
        check(type, address, secrets?.fields()?.values ?: SecretField.entries.mapNotNull { vault.get(it.keyOf(id)) })

        if (secrets != null) removeSecrets(id)
        withContext(ioContext) { store.update(id, name, address, streamFormatOverride, newSecrets = secrets != null) }
        if (secrets != null) {
            try {
                putSecrets(id, secrets)
            } catch (e: Exception) {
                removeSecrets(id)
                throw e
            }
        }
    }

    /**
     * Sets the minutes added to the programme times of source [id] at display. A running import of the
     * source goes on, its list not depending on it; does nothing once the source is deleted.
     */
    suspend fun setOffset(id: String, offsetMinutes: Int) = writeWhole { withContext(ioContext) { store.setOffset(id, offsetMinutes) } }

    /**
     * Sets how often source [id] is refreshed, [RefreshPlan.MIN_INTERVAL] at least. As [setOffset], it leaves a running
     * import alone.
     */
    suspend fun setRefreshInterval(id: String, interval: Duration) = writeWhole {
        val kept = interval.coerceAtLeast(RefreshPlan.MIN_INTERVAL)
        withContext(ioContext) { store.setRefreshInterval(id, kept.inWholeMilliseconds) }
    }

    /**
     * Sets how many streams source [id] allows at the same time, one at least. As [setOffset], it leaves a running import
     * alone. Refused for an Xtream source, whose account tells it at each refresh.
     */
    suspend fun setMaxConnections(id: String, count: Int) = writeWhole {
        withContext(ioContext) {
            require(store.get(id)?.type != SourceType.XTREAM) { "the account of this source tells its limit" }
            store.setMaxConnections(id, count.coerceAtLeast(MIN_CONNECTIONS))
        }
    }

    /**
     * Keeps the limit and the stream format [account] told, unless source [opened] changed since. An account that
     * tells no limit, or none above zero, is taken to allow one stream.
     */
    internal suspend fun noteAccount(opened: OpenedSource, account: XtreamAccount) {
        val limit = (account.maxConnections ?: MIN_CONNECTIONS).coerceAtLeast(MIN_CONNECTIONS)
        val format = XtreamStreamFormat.automatic(account.outputFormats)
        ifUnchanged(opened) { withContext(ioContext) { store.noteAccount(opened.source.id, limit, format, account.expiresAt) } }
    }

    /** Keeps that the account of source [opened] was refused as expired, on [endedAt] when the refusal told it, unless the source changed since. */
    internal suspend fun noteExpiry(opened: OpenedSource, endedAt: Instant?) {
        ifUnchanged(opened) { withContext(ioContext) { store.noteExpiry(opened.source.id, endedAt) } }
    }

    /** Keeps how the refresh of [opened] ended, as [SourceStore.noteOutcome], unless the source changed since. */
    internal suspend fun noteOutcome(opened: OpenedSource, failure: RefreshFailure?, shrunkTo: Int? = null) {
        ifUnchanged(opened) { withContext(ioContext) { store.noteOutcome(opened.source.id, failure, shrunkTo) } }
    }

    /** [all], now and after each change of a source, refreshes included. */
    fun observe(): Flow<List<Source>> = store.changes().map { all() }

    /** Whether the guides source [id] announces were added without asking, once in its life. */
    internal suspend fun guidesAdded(id: String): Boolean = withContext(ioContext) { store.guidesAdded(id) }

    internal suspend fun noteGuidesAdded(id: String) = withContext(ioContext) { store.noteGuidesAdded(id) }

    /** Deletes source [id], its secrets (from the open vault too), its cache and the user's changes of its list, for good. */
    suspend fun delete(id: String) = writeWhole { deleteAll(id) { store.delete(id) } }

    /**
     * Gives source [id] what the other devices tell of it, as [told] finds it once no change of a source runs: added, or changed where it differs.
     * Its former secrets are gone before its address changes. Nobody is told of it again. Does nothing when [told] gives nothing, or something no
     * source can be.
     */
    internal suspend fun follow(id: String, told: suspend () -> SourceContent?): Unit = writeWhole {
        val content = told() ?: return@writeWhole
        val current = read(id)
        val address = try {
            content.host?.let { SourceAddress(it, content.scheme, content.basePath) }
                .also { check(content.type, it, content.secrets.values) }
        } catch (_: IllegalArgumentException) {
            return@writeWhole
        }
        if (current != null && current.source.type != content.type) return@writeWhole
        val secrets = SourceSecrets.of(content.type, SecretField.entries.mapNotNull { field -> content.secrets[field.fieldName]?.let { field to it } }.toMap())
        val isMoved = current != null && current.source.address() != address
        val isRekeyed = if (secrets == null) isMoved else secrets.fields() != current?.secrets?.fields()
        val waiting = withContext(ioContext) { store.waitingSecrets(id) }
        try {
            if (isRekeyed && current != null) removeSecrets(id)
            withContext(ioContext) { store.follow(id, content, address, isRekeyed) }
            if (isRekeyed) secrets?.let { putSecrets(id, it) }
        } finally {
            if (isRekeyed) withContext(ioContext) { store.forgetWaitingSecrets(id, but = waiting) }
        }
    }

    /** Takes back source [id], just added and never shown: as [delete], but it leaves no trace. */
    suspend fun discard(id: String) = writeWhole { deleteAll(id) { store.discard(id) } }

    private suspend fun <T> writeWhole(change: suspend () -> T): T =
        writeLock.withLock { withContext(NonCancellable) { change() } }

    private fun check(type: SourceType, address: SourceAddress?, secretValues: Collection<String>) {
        if (type == SourceType.M3U) {
            // The path of a list is part of its address, which is secret whole.
            require(address == null || address.basePath.isEmpty()) { "an M3U source keeps no path in clear" }
        } else {
            requireNotNull(address) { "this source type needs an address" }
        }
        require(address == null || address.segments.none { it in secretValues }) { "the base path holds a credential" }
    }

    private suspend fun putSecrets(id: String, secrets: SourceSecrets) {
        secrets.fields().forEach { (field, value) -> vault.put(field.keyOf(id), value) }
    }

    private suspend fun removeSecrets(id: String) {
        SecretField.entries.forEach { vault.remove(it.keyOf(id)) }
        // The vault leaves a row it did not open, or any row when it is in memory only: it would come back.
        withContext(ioContext) { store.deleteSecret(id) }
    }

    /** The vault first: it alone knows the values it keeps decrypted, and [SourceStore] never calls it. */
    private suspend fun deleteAll(id: String, deleteRows: () -> Unit) {
        SecretField.entries.forEach { vault.remove(it.keyOf(id)) }
        withContext(ioContext) { deleteRows() }
    }

    private companion object {
        const val MIN_CONNECTIONS = 1
    }
}

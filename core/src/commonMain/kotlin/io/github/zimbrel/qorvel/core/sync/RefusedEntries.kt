package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.signedJson
import io.github.zimbrel.qorvel.core.crypto.toCovered
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * The entries read of a journal of which something was refused: no device of version [appVersion] can hold it. As long as there is one of an active
 * device, this one publishes no snapshot, which would stand for what is not in it. Another version may read them: the journal is then read again, once. In a transaction.
 */
internal class RefusedEntries(private val database: QorvelDatabase, private val appVersion: String) {
    private val settings = database.deviceSettingQueries

    private class Noted(val version: String, val entries: Map<Identifier, SeenCounters>)

    private fun noted(storageId: String): Noted? = settings.selectByKey(PREFIX + storageId).executeAsOneOrNull()?.let { row ->
        val (version, entries) = row.value_.split('\n', limit = 2)
        Noted(version, checkNotNull(signedJson(entries.encodeToByteArray())?.toCovered()))
    }

    private fun keep(storageId: String, version: String, entries: Map<Identifier, SeenCounters>, now: Long) {
        if (entries.isEmpty()) settings.deleteByKey(PREFIX + storageId) else settings.replace(PREFIX + storageId, "$version\n${entries.toJson()}", now)
    }

    fun of(storageId: String): Map<Identifier, SeenCounters> = noted(storageId)?.entries.orEmpty()

    /** Of the entries [read], by their authors and numbers, something of the [refused] ones was left out, and nothing of the others. */
    fun note(storageId: String, read: Collection<Pair<Identifier, Long>>, refused: Set<Pair<Identifier, Long>>, now: Long) {
        val former = noted(storageId)
        if (former == null && refused.isEmpty()) return
        val entries = former?.entries.orEmpty().without(read.toCounters()) + refused.toCounters()
        if (entries != former?.entries) keep(storageId, former?.version ?: appVersion, entries, now)
    }

    /** What the entries [covered] say is here, from a snapshot. */
    fun drop(storageId: String, covered: Map<Identifier, SeenCounters>, now: Long) {
        val former = noted(storageId) ?: return
        keep(storageId, former.version, former.entries.without(covered), now)
    }

    /** Has the journal of [storageId] read again when another version refused something of it: what stops on the way goes on from there. */
    fun takeUp(storageId: String, now: Long) {
        val former = noted(storageId)?.takeIf { it.version != appVersion } ?: return
        keep(storageId, appVersion, former.entries, now)
        database.syncCursorQueries.forget(storageId)
    }

    private fun Collection<Pair<Identifier, Long>>.toCounters() = groupBy({ it.first }, { it.second }).mapValues { (_, counters) -> seenCountersOf(counters.sorted().distinct()) }

    companion object {
        private const val PREFIX = "vault_refused:"

        /** The character after the last one of [PREFIX]. */
        private const val PREFIX_END = "vault_refused;"

        /** The vault is given up. */
        fun forgetAll(database: QorvelDatabase) = database.deviceSettingQueries.deleteBetween(PREFIX, PREFIX_END)
    }
}

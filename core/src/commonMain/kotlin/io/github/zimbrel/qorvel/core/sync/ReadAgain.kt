package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.db.QorvelDatabase

/**
 * A storage that does not know a position any more was put back from a copy: what came after the copy is not there, though the devices sent it and think
 * no more of it. Its journal is read again to its end, and what it does have is counted, for a snapshot to bring back the rest. That it is to be done is
 * noted in the database ([begin]): a launch that did not see it to its end leaves it to the next one, which counts from the beginning.
 */
internal class ReadAgain(private val database: QorvelDatabase, private val storageId: String) {
    private val settings = database.deviceSettingQueries
    private var found: MutableMap<Identifier, MutableSet<Long>>? = null
    private var covered: Map<Identifier, SeenCounters> = emptyMap()

    /** Whether the journal is to be read again, and is not yet by this launch. In a transaction. */
    fun isDue(): Boolean = found == null && settings.selectByKey(KEY + storageId).executeAsOneOrNull() != null

    /** The journal is read from its beginning from then on, whatever snapshot was taken before. In a transaction. */
    fun begin(nowMillis: Long) {
        found = HashMap()
        covered = emptyMap()
        settings.replace(KEY + storageId, "", nowMillis)
        database.syncCursorQueries.forget(storageId)
        database.snapshotReadQueries.forgetHeader(storageId)
    }

    /** The entry [counter] of [author] is there, known here already or not. */
    fun note(author: Identifier, counter: Long) {
        found?.getOrPut(author, ::HashSet)?.add(counter)
    }

    /** The latest snapshot stands for [counters]. */
    fun noteCovered(counters: Map<Identifier, SeenCounters>) {
        covered = counters
    }

    /** Whether something of [known] is not there, all of it being read. */
    fun isMissing(known: Map<Identifier, SeenCounters>): Boolean =
        found?.let { found -> !((covered + found.mapValues { (_, counters) -> seenCountersOf(counters.sorted()) }) covers known) } == true

    /** Nothing is missing any more. In a transaction. */
    fun end() {
        if (found == null) return
        found = null
        settings.deleteByKey(KEY + storageId)
    }

    private companion object {
        const val KEY = "vault_read_again:"
    }
}

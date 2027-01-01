package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.profile.ChildrenHeldBefore
import io.github.zimbrel.qorvel.core.sync.sweepSourceParts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Makes the lists of each profile again once something it is made from changed: whatever changes it says so in the database
 * ([outdateLists]), so that what a killed process left is made at the next start.
 *
 * A classification outdates every list at each page of channels it writes: its end is waited for, as long as it moves. One that
 * does not, failing or stopped with the app's tasks, may stay so for hours: the lists are then made without it, for the channels of a
 * new source to show.
 *
 * One instance per database: [computeDue] runs alone.
 */
class EffectiveListUpkeep(
    private val database: QorvelDatabase,
    private val lists: EffectiveListStore,
    private val ioContext: CoroutineContext,
) {
    private val classification = database.classificationDueQueries.selectNext()

    private val alone = Mutex()

    private var isSwept = false

    /** Where a classification stopped moving: it is not waited for again there. */
    private var stalled: Classification_due? = null

    /** Emits at once, then each time a list may have to be made: [computeDue] is to be called. */
    fun asked(): Flow<Unit> = lists.outdatedChanges()

    /**
     * Makes the lists that no longer hold, each once; but the one a screen waits for comes again before the next one when it changed meanwhile, and
     * right away, one time, when it changed as it was made, for a gesture not to wait for all the others. Another one that a change overtakes waits for
     * the next call, which that change asks for. One that fails leaves the others theirs, then throws: nothing asks for it again until
     * something changes, the caller does.
     *
     * The rows of the lists they replace go after them all, and those a killed process left at the first call; a change that comes in
     * the meantime does not wait for them.
     */
    suspend fun computeDue(): Unit = alone.withLock {
        try {
            makeDue()
        } finally {
            // Stopped on its way too.
            lists.forgetLastRead()
        }
    }

    private suspend fun makeDue() {
        withContext(ioContext) {
            // The first call of a launch comes before any list is made.
            if (!isSwept) {
                if (lists.isListPerSource) noteChildren()
                database.sweepSourceParts(Clock.System)
            }
            isSwept = true
            // Nothing may be written when every list holds: that alone would ask for another call, without end.
            if (lists.outdated().isEmpty()) return@withContext purge(failed = emptySet())
            awaitClassification()
            val failures = LinkedHashMap<ListKey, Exception>()
            val tried = HashSet<ListKey>()
            var last: ListKey? = null
            var isOvertaken = false
            while (true) {
                val due = lists.outdated().filter { it !in failures }
                val next = due.firstOrNull { it !in tried }
                if (next == null && !isOvertaken) break
                // Twice in a row at most, and only when it changed as it was made: what changes it time after time would leave the others without theirs.
                val list = due.firstOrNull { lists.isAwaited(it) && (it != last || isOvertaken) } ?: next ?: break
                val isAgain = list == last
                tried += list
                last = list
                isOvertaken = false
                try {
                    isOvertaken = !lists.compute(list.profileId, list.sourceId) && !isAgain && lists.isAwaited(list)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures[list] = e
                }
            }
            try {
                purge(failures.keys)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw failures.values.firstOrNull() ?: e
            }
            failures.values.firstOrNull()?.let { throw it }
        }
    }

    /** Without a vault, nobody else has anything to say of them. */
    private fun noteChildren() = database.transaction {
        val now = Clock.System.now().toEpochMilliseconds()
        ChildrenHeldBefore(database).run {
            note(now)
            if (database.vaultQueries.selectOne().executeAsOneOrNull() == null) settle(now)
        }
    }

    /** Until a list is to be made, but those that [failed]: what they left goes too, as the storage may be full of it. */
    private suspend fun purge(failed: Set<ListKey>) = lists.purgeReplaced(goesOn = { failed.containsAll(lists.outdated()) })

    private suspend fun awaitClassification() {
        while (true) {
            val at = classification.executeAsOneOrNull()
            if (at == null || at == stalled) return
            withTimeoutOrNull(QUIET) { classification.changes().first { classification.executeAsOneOrNull() != at } }
                ?: return run { stalled = at }
        }
    }

    companion object {
        /** A classification that writes nothing for that long is held back; a page takes much less, even on an old box. */
        val QUIET: Duration = 3.seconds
    }
}

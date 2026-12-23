package io.github.zimbrel.qorvel.core.db

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Makes the list of each profile again once something it is made from changed: whatever changes it says so in the database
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
    private val outdated = database.effectiveListQueries.selectOutdated()
    private val classification = database.classificationDueQueries.selectNext()

    private val alone = Mutex()

    /** Where a classification stopped moving: it is not waited for again there. */
    private var stalled: Classification_due? = null

    /** Emits at once, then each time a list may have to be made: [computeDue] is to be called. */
    fun asked(): Flow<Unit> = outdated.changes()

    /**
     * Makes the lists that no longer hold. One that a change overtakes waits for the next call, which that change asks for. One that
     * fails leaves the others theirs, then throws: nothing asks for it again until something changes, the caller does.
     *
     * The rows of the lists they replace go after them all, and those a killed process left at the first call; a change that comes in
     * the meantime does not wait for them.
     */
    suspend fun computeDue(): Unit = alone.withLock {
        withContext(ioContext) {
            // Nothing may be written when every list holds: that alone would ask for another call, without end.
            if (outdated.executeAsList().isEmpty()) return@withContext purge(failed = emptySet())
            awaitClassification()
            val failures = LinkedHashMap<String, Exception>()
            outdated.executeAsList().forEach { profile ->
                try {
                    lists.compute(profile)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures[profile] = e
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

    /** Until a list is to be made, but those that [failed]: what they left goes too, as the storage may be full of it. */
    private suspend fun purge(failed: Set<String>) = lists.purgeReplaced(goesOn = { failed.containsAll(outdated.executeAsList()) })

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

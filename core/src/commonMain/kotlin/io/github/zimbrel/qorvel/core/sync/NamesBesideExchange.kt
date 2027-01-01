package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** [follow] of what [open] gives. That it cannot be opened is told to [onFailed] as well: the exchange beside goes on without the names. */
suspend fun followNames(open: suspend () -> WatchedNames, engine: SyncEngine, viewing: Flow<Viewing>, onFailed: (Exception) -> Unit) {
    val names = try {
        open()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        return onFailed(e)
    }
    names.follow(engine, viewing, onFailed)
}

/**
 * Brings the names of each source up to date, once [engine] left nothing to exchange and nothing plays, each time a catalogue of it was read, until it is cancelled. To be run as long as [engine] does,
 * with the same [viewing]. What fails otherwise than by the storage is told to [onFailed], and is for the next exchange, which follows the names anew.
 */
internal suspend fun WatchedNames.follow(engine: SyncEngine, viewing: Flow<Viewing>, onFailed: (Exception) -> Unit) {
    val isReady = combine(engine.state, engine.warnings, viewing) { state, warnings, watched ->
        state == SyncState.UP_TO_DATE && watched == Viewing.NOTHING && warnings.none { it in INCOMPLETE }
    }.distinctUntilChanged()
    try {
        while (true) {
            val due = combine(isReady, due(engine.storageId)) { isReady, due -> due.takeIf { isReady } }.filterNotNull().first()
            val isDone = bringUpToDate(due) { hasWritten ->
                if (hasWritten) engine.bringUpToDate()
                isReady.first { it }
            }
            // The clock of the device is wrong: nothing is written before it is right, nor before the next exchange.
            if (!isDone) return
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        onFailed(e)
    }
}

/** Something of the household is not here: a name there may be is not known. */
private val INCOMPLETE = setOf(JournalWarning.MISSING_ENTRY, JournalWarning.REFUSED_SNAPSHOT, JournalWarning.LATER_KEY)

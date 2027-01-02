package io.github.zimbrel.qorvel.core.device

import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the screen of a search does with the last ones of its viewer. Each is asked for at once, and written though the screen goes. */
class SearchHistory(
    /** Those to show, the latest first, then each time they change. */
    val recent: Flow<List<String>>,
    /** That one was of use: it was ended, or what it found was opened. Not at each letter. */
    val add: (text: String) -> Unit,
    val remove: (text: String) -> Unit,
    /** All of them, those that are not shown too. */
    val clear: () -> Unit,
) {
    companion object {
        /** Nothing is kept. */
        val NONE = SearchHistory(flowOf(emptyList()), {}, {}, {})
    }
}

/**
 * The [SearchHistory] of each viewer of the app, over one [store]: one change after the other, in the order they are asked for.
 *
 * @param ioContext where the database is read and written.
 * @param onFailure what could not be read or written is told of, never what was searched for.
 */
class SearchHistories(
    private val scope: CoroutineScope, private val ioContext: CoroutineContext, private val store: suspend () -> SearchHistoryStore, private val onFailure: (Exception) -> Unit,
) {
    private val writing = Mutex()

    /** That of the profile [profileId], its adult channels being visible or not: to be made again when that changes, as the screens are. */
    fun of(profileId: String, showsAdults: Boolean) = SearchHistory(
        recent = flow { emitAll(store().follow(profileId, showsAdults)) }.retryWhen { e, _ ->
            if (e !is Exception) return@retryWhen false
            onFailure(e)
            emit(emptyList())
            delay(RETRY)
            true
        }.flowOn(ioContext),
        add = { text -> write { it.add(profileId, text, showsAdults) } },
        remove = { text -> write { it.remove(profileId, text) } },
        clear = { write { it.clear(profileId) } },
    )

    private fun write(change: (SearchHistoryStore) -> Unit) {
        // In line at once, whatever the thread that asks.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            writing.withLock {
                try {
                    withContext(ioContext) { change(store()) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onFailure(e)
                }
            }
        }
    }

    private companion object {
        val RETRY = 1.minutes
    }
}

package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlin.concurrent.Volatile

/** What the viewer watches, as far as the exchanges with the storage give way to it. */
enum class Viewing {
    NOTHING,

    /** A channel or a movie opens, and its first picture is awaited: nothing is asked of the storage. */
    OPENING,

    /** It plays: what is short is exchanged, and what is long waits. */
    PLAYING,
}

/** Something long was to be asked of the storage while the viewer watches: it waits for the end of that. */
internal class GivesWay : Exception("something plays")

/**
 * [storage], which nothing is asked of as long as something opens, by [viewing]: a request waits, and one under way is cut, then asked again. The snapshots,
 * what they hold and what is asked within [long] are for when nothing plays: a [GivesWay] otherwise, one under way being cut. As long as [isAwaited], they wait
 * for what opens alone, as all the rest.
 */
internal class YieldingStorage(private val storage: JournalStorage, private val viewing: Flow<Viewing>) : JournalStorage by storage {
    /** What is long goes to its end beside what plays: the user waits for it. */
    @Volatile
    var isAwaited = false

    override suspend fun append(entries: List<ByteArray>) = short { storage.append(entries) }

    override suspend fun readSince(position: String?, limit: Int) = short { storage.readSince(position, limit) }

    override suspend fun keyring() = short { storage.keyring() }

    override suspend fun keyringsOf(version: Long) = short { storage.keyringsOf(version) }

    override suspend fun replaceKeyring(expected: Long, next: ByteArray) = short { storage.replaceKeyring(expected, next) }

    override suspend fun dropDevice(id: String) = short { storage.dropDevice(id) }

    override suspend fun snapshots() = long { storage.snapshots() }

    override suspend fun readAttachment(id: String) = long { storage.readAttachment(id) }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray) = long { storage.publishSnapshot(snapshot, id, attachment) }

    /** Connected to when nothing opens. A connection that is there stays: nothing is asked by it. */
    override fun changes(mayConnect: suspend () -> Unit): Flow<Unit> = storage.changes {
        awaitOpened()
        mayConnect()
    }

    /** Waits until nothing opens. */
    suspend fun awaitOpened() {
        viewing.first { it != Viewing.OPENING }
    }

    suspend fun isAnythingPlaying(): Boolean = viewing.first() != Viewing.NOTHING

    suspend fun <T> long(request: suspend () -> T): T {
        if (isAwaited) return short(request)
        if (isAnythingPlaying()) throw GivesWay()
        return (until({ it != Viewing.NOTHING }, request) ?: throw GivesWay()).value
    }

    private suspend fun <T> short(request: suspend () -> T): T {
        while (true) {
            awaitOpened()
            until({ it == Viewing.OPENING }, request)?.let { return it.value }
        }
    }

    private class Answer<T>(val value: T)

    /** The answer to [request], null when it was cut as the viewer began what [isFirst]. */
    private suspend fun <T> until(isFirst: (Viewing) -> Boolean, request: suspend () -> T): Answer<T>? = supervisorScope {
        var isCut = false
        val asking = async { request() }
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            viewing.first(isFirst)
            isCut = true
            asking.cancel()
        }
        try {
            Answer(asking.await())
        } catch (e: Exception) {
            // The caller's own cancel goes on.
            currentCoroutineContext().ensureActive()
            // A connection that is cut may fail as a network that breaks. A request that took too long is a cancellation too.
            if (!isCut) throw e
            null
        } finally {
            watch.cancel()
        }
    }
}

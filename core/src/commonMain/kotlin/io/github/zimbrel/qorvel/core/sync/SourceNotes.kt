package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.net.NetException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What the app remembers of the sources of its household for as long as its process, whichever screen or exchange comes and goes. */
internal class SourceNotes {
    /** The sources as they were last looked at, and whether the list of each was here; null before the first look. */
    val known = MutableStateFlow<Map<String, Boolean>?>(null)

    val isStorageAway = MutableStateFlow(false)

    /** Until when each list that could not be told waits. */
    val waits = MutableStateFlow(emptyMap<String, Instant>())

    /** The storage asked to be left alone until then. */
    private val storageRests = MutableStateFlow(Instant.DISTANT_PAST)

    /** When the list of [sourceId] may be told, maybe already. */
    fun mayBeToldFrom(sourceId: String): Instant = maxOf(waits.value[sourceId] ?: Instant.DISTANT_PAST, storageRests.value)

    fun told(sourceId: String) = waits.update { it - sourceId }

    fun failed(sourceId: String, now: Instant, e: Exception) {
        val asked = (e as? StorageException)?.retryAfter
        if (asked != null) storageRests.update { maxOf(it, now + asked) }
        waits.update { it + (sourceId to now + maxOf(LATER, asked ?: LATER)) }
    }

    private companion object {
        val LATER = 30.minutes
    }
}

/** Tells the lists one at a time. One that could not be told waits, and nothing shortens it: the storage would be asked at each change of anything here. */
internal class ListTeller(private val classifier: ChannelClassifier, private val publisher: SourceIndexPublisher, private val notes: SourceNotes, private val clock: Clock) {

    fun mustWait(sourceId: String): Boolean = notes.mayBeToldFrom(sourceId) > clock.now()

    /** Null when it failed, or [mustWait]. */
    suspend fun tell(sourceId: String, mayLack: Boolean = false): IndexOutcome? {
        if (mustWait(sourceId)) return null
        return try {
            classifier.classifyDue()
            publisher.publish(sourceId, mayLack).also { if (it == IndexOutcome.PUBLISHED || it == IndexOutcome.UNCHANGED) notes.told(sourceId) }
        } catch (e: Exception) {
            // A request that took too long is a failure like another; one that is cut is not, nor the app going behind another.
            currentCoroutineContext().ensureActive()
            if (e is NetException.Behind) throw e
            notes.failed(sourceId, clock.now(), e)
            null
        }
    }
}

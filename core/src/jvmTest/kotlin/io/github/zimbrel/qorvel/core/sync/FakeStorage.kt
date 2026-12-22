package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** A storage in memory, where the position is the number of entries read. It fails where a test asks for it, and counts who asks at once. */
internal class FakeStorage(override val id: String = "fake") : JournalStorage {
    val entries = mutableListOf<ByteArray>()
    val appends = mutableListOf<Int>()

    /** When each request came, by the clock given. */
    val requests = mutableListOf<Duration>()
    var now: () -> Duration = { Duration.ZERO }

    /** Takes the place of the answer to a request, which it is given the name of, before it is carried out. */
    var before: suspend (String) -> Unit = {}

    /** The same once it is, before the answer arrives. */
    var after: suspend (String) -> Unit = {}
    var atOnce = 0
        private set
    var mostAtOnce = 0
        private set
    var listeners = 0
        private set
    var version = 1L
    override var lastContact: StorageContact? = null
    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 100)

    private suspend fun <T> request(name: String, answer: () -> T): T {
        requests += now()
        atOnce++
        mostAtOnce = maxOf(mostAtOnce, atOnce)
        try {
            delay(LATENCY)
            before(name)
            return answer().also { after(name) }
        } finally {
            atOnce--
        }
    }

    fun says(date: Instant, receivedAt: Instant) {
        lastContact = StorageContact(date, receivedAt)
    }

    override suspend fun append(entries: List<ByteArray>) = request(APPEND) {
        appends += entries.size
        entries.filter { entry -> this.entries.none { it.contentEquals(entry) } }.forEach { this.entries += it }
        changed.tryEmit(Unit)
        Unit
    }

    override suspend fun readSince(position: String?, limit: Int): JournalPage = request(READ) {
        val from = position?.toInt() ?: 0
        if (from > entries.size) throw StorageException(isPositionUnknown = true)
        val to = minOf(from + limit, entries.size)
        JournalPage(entries.subList(from, to).toList(), "$to", to < entries.size)
    }

    override suspend fun keyringVersion(): Long = request(KEYRING) { version }

    override fun changes(): Flow<Unit> = flow {
        listeners++
        try {
            changed.collect { emit(it) }
        } finally {
            listeners--
        }
    }

    companion object {
        const val APPEND = "append"
        const val READ = "read"
        const val KEYRING = "keyring"
        val LATENCY = 10.milliseconds
    }
}

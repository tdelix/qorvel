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

    /** The epoch of the keyring in force: like the server, a new entry sealed under an older one is refused and nothing is stored. */
    var epochInForce = 1L
    val attachments = mutableMapOf<String, ByteArray>()
    val snapshots = mutableListOf<StoredSnapshot>()

    /** The entries that the storage deleted: the positions stay. */
    var purged = 0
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
        val fresh = entries.filter { entry -> this.entries.none { it.contentEquals(entry) } }
        if (fresh.any { entryEpoch(it) < epochInForce }) throw StorageException()
        entries.filter { entry -> this.entries.none { it.contentEquals(entry) } }.forEach { this.entries += it }
        changed.tryEmit(Unit)
        Unit
    }

    override suspend fun readSince(position: String?, limit: Int): JournalPage = request(READ) {
        val from = position?.toInt() ?: 0
        if (from > entries.size) throw StorageException(isPositionUnknown = true)
        val start = maxOf(from, purged)
        val to = minOf(start + limit, entries.size)
        JournalPage(entries.subList(start, to).toList(), "$to", to < entries.size, snapshots.lastOrNull())
    }

    override suspend fun readAttachment(id: String): ByteArray? = request(ATTACHMENT) { attachments[id] }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray): Boolean = request(PUBLISH) {
        attachments[id] = attachment
        val isLatest = snapshots.all { it.position.toInt() <= snapshot.position.toInt() }
        if (isLatest) snapshots += snapshot
        isLatest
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

    /** The epoch in the clear header of a sealed entry: bytes 1 to 4, big-endian. */
    private fun entryEpoch(entry: ByteArray) = (1..4).fold(0L) { acc, i -> (acc shl 8) or (entry[i].toLong() and 0xff) }

    companion object {
        const val APPEND = "append"
        const val READ = "read"
        const val KEYRING = "keyring"
        const val ATTACHMENT = "attachment"
        const val PUBLISH = "publish"
        val LATENCY = 10.milliseconds
    }
}

package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.sha256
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

    /** From where the journal was read, each time. */
    val readFrom = mutableListOf<String?>()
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

    /** Those of each version: more than one where devices wrote without knowing of one another. The first of the last version is in force. */
    val keyrings = sortedMapOf<Long, List<ByteArray>>()
    val dropped = mutableListOf<String>()
    val attachments = mutableMapOf<String, ByteArray>()
    val snapshots = mutableListOf<StoredSnapshot>()

    /** The entries that the storage deleted: the positions stay. */
    var purged = 0
    override var lastContact: StorageContact? = null
    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 100)
    override val answersAgain = MutableSharedFlow<Unit>(extraBufferCapacity = 100)

    /** How many times it was to be asked at once. */
    var askedAgain = 0
        private set

    override fun askAgain() {
        askedAgain++
    }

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
        if (fresh.any { entryEpoch(it) < epochInForce() }) throw StorageException()
        this.entries += fresh
        changed.tryEmit(Unit)
        Unit
    }

    override suspend fun readSince(position: String?, limit: Int): JournalPage = request(READ) {
        readFrom += position
        val from = position?.toInt() ?: 0
        if (from > entries.size) throw StorageException(isPositionUnknown = true)
        val start = maxOf(from, purged)
        val to = minOf(start + limit, entries.size)
        JournalPage(entries.subList(start, to).toList(), "$to", to < entries.size, snapshots.lastOrNull())
    }

    /** How many times the snapshots were asked for, and whether the answer says that the journal is whole. */
    var askedForSnapshots = 0
        private set
    var saysWhole = true

    override suspend fun snapshots() = request(SNAPSHOTS) {
        askedForSnapshots++
        StoredSnapshots(snapshots.asReversed().toList(), isWhole = (purged == 0).takeIf { saysWhole })
    }

    override suspend fun readAttachment(id: String): ByteArray? = request(ATTACHMENT) { attachments[id] }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray): Boolean = request(PUBLISH) {
        attachments[id] = attachment
        val isLatest = snapshots.all { it.position.toInt() <= snapshot.position.toInt() }
        if (isLatest) snapshots += snapshot
        isLatest
    }

    override suspend fun keyring() = request(KEYRING) { StoredKeyring(keyrings.lastKey(), keyrings.getValue(keyrings.lastKey()).first()) }

    override suspend fun keyringsOf(version: Long) = request(KEYRING) { keyrings[version].orEmpty() }

    override suspend fun replaceKeyring(expected: Long, next: ByteArray) = request(REPLACE) {
        (keyrings.lastKey() == expected).also { if (it) keyrings[expected + 1] = listOf(next) }
    }

    /** As with the right of the 24 words: those that came after [expected] are not served any more. False, and nothing done, unless the one in force is that of hash [inForce]. */
    fun takeBack(expected: Long, inForce: ByteArray, next: ByteArray): Boolean {
        if (!sha256(keyrings.getValue(keyrings.lastKey()).first()).contentEquals(inForce)) return false
        keyrings.keys.removeAll { it > expected }
        keyrings[expected + 1] = listOf(next)
        return true
    }

    override suspend fun dropDevice(id: String) = request(DROP) {
        dropped += id
        Unit
    }

    /** Has the keyrings that [device] took, those of the same versions being gone. */
    fun learnFrom(device: JournalBench) {
        val held = device.database.keyringQueries
        keyrings.clear()
        generateSequence(held.selectLatest().executeAsOne()) { held.selectVersion(it.version - 1).executeAsOneOrNull() }.forEach { keyrings[it.version] = listOf(it.sealed_) }
    }

    override fun changes(mayConnect: suspend () -> Unit): Flow<Unit> = flow {
        mayConnect()
        listeners++
        try {
            changed.collect { emit(it) }
        } finally {
            listeners--
        }
    }

    /** Like the server, a new entry sealed under an older one is refused and nothing is stored. None when what is in force is no keyring. */
    private fun epochInForce(): Long = runCatching { SealedKeyring(keyrings.getValue(keyrings.lastKey()).first()).epoch }.getOrDefault(0)

    /** The epoch in the clear header of a sealed entry: bytes 1 to 4, big-endian. */
    private fun entryEpoch(entry: ByteArray) = (1..4).fold(0L) { acc, i -> (acc shl 8) or (entry[i].toLong() and 0xff) }

    companion object {
        const val APPEND = "append"
        const val READ = "read"
        const val KEYRING = "keyring"
        const val REPLACE = "replace"
        const val DROP = "drop"
        const val ATTACHMENT = "attachment"
        const val SNAPSHOTS = "snapshots"
        const val PUBLISH = "publish"
        val LATENCY = 10.milliseconds
    }
}

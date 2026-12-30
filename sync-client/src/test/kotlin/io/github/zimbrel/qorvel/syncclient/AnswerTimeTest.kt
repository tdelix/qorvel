package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.StoredSnapshot
import io.github.zimbrel.qorvel.spec.store.Limits
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** How long the exchange with a storage may last. */
class AnswerTimeTest {
    @get:Rule
    val trickling = TricklingServer()

    private val id = "b".repeat(32)
    private val time = AnswerTime(least = 300, bytesPerSecond = Long.MAX_VALUE)
    private val journal get() = HttpJournalStorage(trickling.client, trickling.origin, "a".repeat(32), "token", time = time)
    private val attachments get() = HttpAttachmentStorage(HttpSyncStore(trickling.client, trickling.origin, "a".repeat(32), "token", time = time))

    @Test
    fun noRequestOfTheExchangeIsWaitedForWithoutEnd() = runBlocking(Dispatchers.Default) {
        val requests = mapOf<String, suspend () -> Any?>(
            "append" to { journal.append(listOf(ByteArray(10))) },
            "read" to { journal.readSince(null, 10) },
            "snapshots" to { journal.snapshots() },
            "attachment" to { journal.readAttachment(id) },
            "publish" to { journal.publishSnapshot(StoredSnapshot(ByteArray(10), "1"), id, ByteArray(10)) },
            "keyring" to { journal.keyring() },
            "former keyring" to { journal.keyringsOf(1) },
            "next keyring" to { journal.replaceKeyring(1, ByteArray(10)) },
            "drop" to { journal.dropDevice(id) },
            "put" to { attachments.put(id, ByteArray(10)) },
            "read to" to { attachments.read(id, Buffer(), 1_000_000) },
        )
        for ((name, request) in requests) {
            val failure = withTimeoutOrNull(5_000) { runCatching { request() }.exceptionOrNull() }
            assertTrue("$name: $failure", failure is StorageException)
        }
    }

    /** The other device waits as well, for five minutes at most. */
    @Test
    fun noRequestThatAddsADeviceIsWaitedForWithoutEnd() = runBlocking(Dispatchers.Default) {
        val pairing = PairingClient(trickling.client, trickling.origin, "token", answerMillis = 300)
        val requests = mapOf<String, suspend () -> Any?>(
            "open" to { pairing.open("a".repeat(32), id) },
            "fill" to { pairing.fill(id, PairingSlot.Response, ByteArray(10)) },
            "read" to { pairing.read(id, PairingSlot.Commitment) },
            "approve" to { pairing.approve("a".repeat(32), id, id, ByteArray(32)) },
            "enrol" to { pairing.enrol(id, ByteArray(32)) },
            "close" to { pairing.close("a".repeat(32), id) },
            "close by the other one" to { pairing.closeByCommitter(id, ByteArray(32)) },
        )
        for ((name, request) in requests) {
            val failure = withTimeoutOrNull(5_000) { runCatching { request() }.exceptionOrNull() }
            assertTrue("$name: $failure", failure is PairingUnreachable)
        }
    }

    /** Its address was typed, or came by a code: this device keeps none of what it sends without end, and does not ask it again. */
    @Test
    fun anAnswerThatNoStorageGivesIsLeftAtOnce() = runBlocking(Dispatchers.Default) {
        val requests = mapOf<String, suspend (PairingClient) -> Any?>(
            "a slot" to { it.read(id, PairingSlot.Response) },
            "a wait" to { it.waitSlot(id, PairingSlot.Response) },
            "a refusal" to { it.fill(id, PairingSlot.Commitment, ByteArray(33)) },
            "a token" to { it.waitEnrolment(id, ByteArray(32)) },
        )
        for ((name, request) in requests) {
            val pairing = PairingClient(trickling.client, trickling.origin + TricklingServer.FLOOD, "token", pollMillis = 10)
            val failure = withTimeoutOrNull(5_000) { runCatching { request(pairing) }.exceptionOrNull() }
            assertTrue("$name: $failure", failure is PairingRefused)
        }
    }

    /** It is open for as long as the app is in front: its silence alone ends it. */
    @Test
    fun theStreamOfTheChangesHasNoEnd() = runBlocking(Dispatchers.Default) {
        var connections = 0
        assertNull(withTimeoutOrNull(1_500) { journal.changes { connections++ }.collect() })
        assertEquals(1, connections)
    }

    @Test
    fun aLargeSnapshotHasTheTimeThatASlowLineTakes() {
        val given = AnswerTime()
        assertEquals(60.seconds.inWholeMilliseconds, given.millisFor(0))
        // Half a megabit per second.
        val slow = Limits.BLOB_BYTES * 8 * 1_000 / 500_000
        assertTrue(given.millisFor(Limits.BLOB_BYTES) > slow)
        assertTrue(given.millisFor(Limits.BLOB_BYTES) < 30.minutes.inWholeMilliseconds)
    }
}

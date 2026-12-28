package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.StoredSnapshot
import io.github.zimbrel.qorvel.server.sync.sha256
import io.github.zimbrel.qorvel.spec.store.Sealed
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What the engine of the app gets of the real server. */
class HttpJournalStorageTest {
    @get:Rule
    val testServer = TestServers()

    private val server = testServer()
    private val here = Instant.fromEpochMilliseconds(5)
    private val clock = object : Clock {
        override fun now() = here
    }

    private fun storage(token: String = server.deviceToken) = HttpJournalStorage(server.client, "http://localhost/", server.vault, token, clock)

    @Test
    fun theEntriesComeBackInPagesFromAPosition() = runBlocking {
        val storage = storage()
        assertNull(storage.lastContact)
        val entries = List(3) { Sealed.entry() }
        storage.append(entries)
        val first = storage.readSince(null, 2)
        assertEquals(listOf(2, true), listOf(first.entries.size, first.hasMore))
        val second = storage.readSince(first.position, 2)
        assertArrayEquals(entries.last(), second.entries.single())
        assertEquals(false, second.hasMore)
        assertEquals(second.position, storage.readSince(second.position, 2).position)
        assertEquals(1L, storage.keyring().version)
        assertArrayEquals(server.first, storage.keyring().bytes)
        assertArrayEquals(server.first, storage.keyringsOf(1).single())
        assertEquals(emptyList<ByteArray>(), storage.keyringsOf(2))
        assertEquals("http://localhost/${server.vault}", storage.id)
    }

    @Test
    fun anEntrySealedBeforeAChangeOfKeyIsToldOlderAndWhatWasStoredStaysReadableAndCanBeSentAgain() = runBlocking {
        val storage = storage()
        val old = Sealed.entry(epoch = 1)
        storage.append(listOf(old))
        val next = Sealed.next(server.vault, server.first, epoch = 2)
        assertTrue(server.store().swapKeyring(1, next))

        val refused = runCatching { storage.append(listOf(Sealed.entry(epoch = 1))) }.exceptionOrNull()
        assertTrue("$refused", refused is StorageException)
        assertEquals(io.github.zimbrel.qorvel.spec.store.StoreError.EpochOlder, (refused!!.cause as io.github.zimbrel.qorvel.spec.store.StoreException).error)
        assertEquals("the storage tells a newer keyring is in force", 2L, storage.keyring().version)
        assertEquals(1, storage.readSince(null, 10).entries.size)
        storage.append(listOf(old))
        storage.append(listOf(old, Sealed.entry(epoch = 2)))
        assertEquals(2, storage.readSince(null, 10).entries.size)
    }

    @Test
    fun theTimeOfTheStorageComesWithThatOfTheDevice() = runBlocking {
        val storage = storage(token = "wrong")
        runCatching { storage.keyring() }.exceptionOrNull().let { assertTrue("$it", it is StorageException) }
        val contact = storage.lastContact!!
        assertEquals(here, contact.receivedAt)
        assertTrue(contact.date > here)
    }

    @Test
    fun aPositionTheStorageDoesNotKnowIsSaidSo() = runBlocking {
        val failure = runCatching { storage().readSince("999999", 10) }.exceptionOrNull() as StorageException
        assertTrue(failure.isPositionUnknown)
        assertEquals("the token is known", false, failure.isTokenRefused)
    }

    @Test
    fun aSnapshotComesBackWithItsAttachmentUnlessALaterOneIsThere() = runBlocking {
        val storage = storage()
        storage.append(listOf(Sealed.entry()))
        val first = storage.readSince(null, 10)
        assertNull(first.snapshot)
        storage.append(listOf(Sealed.entry()))
        val last = storage.readSince(null, 10)
        val id = Sealed.id()
        val header = Sealed.header(id)
        assertTrue(storage.publishSnapshot(StoredSnapshot(header, last.position), id, byteArrayOf(1, 2)))
        val snapshot = storage.readSince(last.position, 10).snapshot!!
        assertArrayEquals(header, snapshot.header)
        assertEquals(last.position, snapshot.position)
        assertArrayEquals(byteArrayOf(1, 2), storage.readAttachment(id))
        assertNull(storage.readAttachment(Sealed.id()))

        val older = Sealed.id()
        assertEquals(false, storage.publishSnapshot(StoredSnapshot(Sealed.header(older), first.position), older, byteArrayOf(3)))
        assertArrayEquals(header, storage.readSince(null, 10).snapshot!!.header)
    }

    @Test
    fun aVaultThatHasNoRoomLeftIsSaidSoAndStillTakesASnapshot() = runBlocking {
        val small = testServer(quotaBytes = 20_000)
        val storage = HttpJournalStorage(small.client, "http://localhost/", small.vault, small.deviceToken, clock)
        var failure: StorageException? = null
        repeat(200) { if (failure == null) failure = runCatching { storage.append(listOf(Sealed.entry())) }.exceptionOrNull() as StorageException? }
        assertTrue("${failure?.cause}", failure!!.isFull)
        assertEquals("the token is known", false, failure!!.isTokenRefused)
        val id = Sealed.id()
        val last = storage.readSince(null, 500)
        assertEquals(false, last.hasMore)
        assertTrue(storage.publishSnapshot(StoredSnapshot(Sealed.header(id), last.position), id, byteArrayOf(1, 2)))
        val unknown = runCatching { storage(token = "wrong").keyring() }.exceptionOrNull() as StorageException
        assertEquals("another refusal", false, unknown.isFull)
    }

    @Test
    fun aChangeIsSaid() = runBlocking {
        val storage = storage()
        val change = async { storage.changes().first() }
        while (!change.isCompleted) {
            storage.append(listOf(Sealed.entry()))
            kotlinx.coroutines.delay(50)
        }
        change.await()
    }

    @Test
    fun aKeyringTakesThePlaceOfTheOneItFollows() = runBlocking {
        val storage = storage()
        val next = Sealed.keyring(server.vault, 2, previous = sha256(server.first))
        assertTrue(storage.replaceKeyring(1, next))
        assertEquals(2L, storage.keyring().version)
        assertArrayEquals(next, storage.keyring().bytes)
        assertEquals("another one came first", false, storage.replaceKeyring(1, Sealed.keyring(server.vault, 2, previous = sha256(server.first))))
        assertArrayEquals(next, storage.keyring().bytes)
    }

    @Test
    fun aDeviceThatIsDroppedIsRefused() = runBlocking {
        storage().dropDevice(Sealed.id())
        assertEquals("one that is not known changes nothing", 1L, storage().keyring().version)
        storage().dropDevice(server.device)
        assertTrue((runCatching { storage().keyring() }.exceptionOrNull() as StorageException).isTokenRefused)
    }
}

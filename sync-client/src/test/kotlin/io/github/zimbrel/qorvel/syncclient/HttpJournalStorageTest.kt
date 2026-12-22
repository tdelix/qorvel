package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.spec.store.Cursor
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.github.zimbrel.qorvel.spec.store.SnapshotRef
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the engine of the app gets of the real server. */
class HttpJournalStorageTest {
    private val server = TestServer()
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
        assertEquals(1L, storage.keyringVersion())
        assertEquals("http://localhost/${server.vault}", storage.id)
    }

    @Test
    fun theTimeOfTheStorageComesWithThatOfTheDevice() = runBlocking {
        val storage = storage(token = "wrong")
        runCatching { storage.keyringVersion() }.exceptionOrNull().let { assertTrue("$it", it is StorageException) }
        val contact = storage.lastContact!!
        assertEquals(here, contact.receivedAt)
        assertTrue(contact.date > here)
    }

    @Test
    fun aPositionTheStorageDoesNotKnowIsSaidSo() = runBlocking {
        val failure = runCatching { storage().readSince("999999", 10) }.exceptionOrNull() as StorageException
        assertTrue(failure.isPositionUnknown)
    }

    /** What it stands for may be gone from the journal. */
    @Test
    fun aJournalWithASnapshotIsNotReadAsIfItWereWhole() = runBlocking {
        val storage = storage()
        storage.append(listOf(Sealed.entry()))
        val store = HttpSyncStore(server.client, "http://localhost/", server.vault, server.deviceToken)
        val blob = Sealed.id()
        store.putBlob(blob, 1, sequenceOf(byteArrayOf(1)))
        store.putSnapshot(SnapshotRef(blob, Sealed.header(blob), Cursor(storage.readSince(null, 10).position)))
        assertTrue(runCatching { storage.readSince(null, 10) }.exceptionOrNull() is StorageException)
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
}

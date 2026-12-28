package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.spec.store.Sealed
import kotlinx.coroutines.runBlocking
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What the attachments of the app become on the real server. */
class HttpAttachmentStorageTest {
    @get:Rule
    val testServer = TestServers()

    private val server = testServer()
    private val id = Sealed.id()
    private val bytes = ByteArray(5_000) { it.toByte() }

    @Test
    fun whatIsKeptComesBackAsItWas() = runBlocking {
        val storage = HttpAttachmentStorage(server.store())
        storage.put(id, bytes)
        assertArrayEquals(bytes, server.store().getBlob(id))
        // An answer may be lost: it is sent again.
        storage.put(id, bytes)
        assertArrayEquals(bytes, server.store().getBlob(id))
    }

    @Test
    fun whatIsReadIsLeftAtItsLimit() = runBlocking {
        val storage = HttpAttachmentStorage(server.store())
        storage.put(id, bytes)
        for (most in listOf(5_000L, 6_000L, 1_200L)) {
            val read = Buffer()
            assertTrue(storage.read(id, read, most))
            assertArrayEquals(bytes.copyOf(minOf(most.toInt(), bytes.size)), read.readByteArray())
        }
        assertFalse(storage.read(Sealed.id(), Buffer(), 5_000))
        assertTrue(runCatching { HttpAttachmentStorage(server.store(token = "wrong")).read(id, Buffer(), 5_000) }.exceptionOrNull() is StorageException)
    }

    @Test
    fun aRefusalIsSaidInTheWordsOfTheEngine() = runBlocking {
        val storage = HttpAttachmentStorage(server.store())
        storage.put(id, bytes)
        assertTrue(runCatching { storage.put(id, byteArrayOf(1)) }.exceptionOrNull() is StorageException)
        assertArrayEquals(bytes, server.store().getBlob(id))
        val other = Sealed.id()
        assertTrue(runCatching { HttpAttachmentStorage(server.store(token = "wrong")).put(other, bytes) }.exceptionOrNull() is StorageException)
        assertNull(server.store().getBlob(other))
    }
}

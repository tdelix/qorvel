package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.spec.store.Sealed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the attachments of the app become on the real server. */
class HttpAttachmentStorageTest {
    private val server = TestServer()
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

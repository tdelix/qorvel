package io.github.zimbrel.qorvel.syncclient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HttpRecoveryStorageTest {
    @get:Rule
    val trickling = TricklingServer()

    private fun storage(answerMillis: Long) = HttpRecoveryStorage(trickling.client, trickling.origin, answerMillis)

    @Test
    fun aStorageThatNeverEndsItsAnswerIsNotWaitedForWithoutEnd() = runBlocking(Dispatchers.Default) {
        val token = ByteArray(32)
        val requests = mapOf<String, suspend (HttpRecoveryStorage) -> Any?>(
            "find" to { it.findVault(token) },
            "keyring" to { it.keyring("a".repeat(32), "token", null) },
            "entries" to { it.entries("a".repeat(32), "token", null, 10) },
            "keep" to { it.keepOnly("a".repeat(32), emptySet(), 1, token, null, token) },
        )
        for ((name, request) in requests) {
            val failure = withTimeoutOrNull(5_000) { runCatching { request(storage(answerMillis = 300)) }.exceptionOrNull() }
            assertTrue("$name: $failure", failure is SyncHttpException)
            assertEquals(name, 0 to "unreachable", (failure as SyncHttpException).let { it.status to it.code })
        }
    }

    /** The end of the one who asks is not a storage that does not answer. */
    @Test
    fun whoeverGivesUpIsNotToldOfTheStorage() = runBlocking(Dispatchers.Default) {
        var failure: Throwable? = null
        val asked = async(start = CoroutineStart.UNDISPATCHED) {
            try {
                storage(answerMillis = 60_000).findVault(ByteArray(32))
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        asked.cancelAndJoin()
        assertTrue("$failure", failure is CancellationException)
    }
}

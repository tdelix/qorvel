package io.github.zimbrel.qorvel.tv.work

import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwaitedGuidesTest {
    private var elapsed = 1.hours
    private val guides = AwaitedGuides { elapsed }
    private val told = mutableListOf<String>()

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { body() } }

    /** A download that never ends, and takes a moment to let go of its connection. */
    private suspend fun download(id: String) = guides.run(id) {
        told += "$id asked"
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { delay(50) }
            told += "$id closed"
        }
    }

    @Test
    fun onlyTheOneAwaitedDownloadsAndItIsClosedOnceTheWaitIsOver() = test {
        val end = CompletableDeferred<Unit>()
        val (other, awaited) = listOf("other", "awaited").map { async { download(it) } }
        yield()
        assertEquals(listOf("other asked", "awaited asked"), told)

        val turn = launch { guides.during(setOf("awaited")) { end.await() }; told += "over" }
        assertFalse(other.await())
        assertTrue(awaited.isActive && guides.isAwaited.first())
        assertFalse("nor from then on", guides.run("list") { told += "list asked" })

        end.complete(Unit)
        turn.join()
        assertFalse(awaited.await())
        assertEquals(listOf("other asked", "awaited asked", "other closed", "awaited closed", "over"), told)
        assertFalse(guides.isAwaited.first())
        assertEquals(listOf(true, false), listOf("awaited", "other").map(guides::hadTurn))
        assertTrue(guides.run("list") { told += "list asked" })
    }

    /** One connection may be all there is. */
    @Test
    fun theOneAwaitedIsAskedForOnceTheOthersLetGoOfTheirConnections() = test {
        val other = async { download("other") }
        yield()
        val end = CompletableDeferred<Unit>()
        val turn = launch(start = CoroutineStart.UNDISPATCHED) { guides.during(setOf("awaited")) { end.await() } }
        assertTrue(guides.hasTurn("awaited") && !guides.hasTurn("other"))

        assertTrue(guides.run("awaited") { told += "awaited asked" })
        assertFalse(other.await())
        assertEquals(listOf("other asked", "other closed", "awaited asked"), told)
        end.complete(Unit)
        turn.join()
        assertFalse(guides.hasTurn("awaited"))
    }

    @Test
    fun theOneAwaitedIsGivenUpForAsLongAsItsScheduleIsPutOff() = test {
        val end = CompletableDeferred<Unit>()
        val turn = launch(start = CoroutineStart.UNDISPATCHED) { guides.during(setOf("awaited")) { end.await() } }
        assertFalse("not while a channel waits for it", guides.wasGivenUp("awaited"))

        end.complete(Unit)
        turn.join()
        assertEquals(listOf(true, false), listOf("awaited", "other").map(guides::wasGivenUp))

        elapsed += RefreshSchedule.YIELD
        assertFalse(guides.wasGivenUp("awaited"))
        assertTrue(guides.hadTurn("awaited"))
    }

    @Test
    fun aFailureOfItsOwnGoesToTheCaller() = test {
        val failure = runCatching { guides.run("one") { error("fictive") } }.exceptionOrNull()
        assertEquals("fictive", failure?.message)
    }
}

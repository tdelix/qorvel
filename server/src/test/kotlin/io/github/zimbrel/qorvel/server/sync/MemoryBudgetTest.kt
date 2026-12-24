package io.github.zimbrel.qorvel.server.sync

import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetTest {
    @Test
    fun neverMoreThanTheBudgetIsHeldAndEveryoneHasItsTurn() = runBlocking(Dispatchers.Default) {
        val budget = MemoryBudget(100, patience = 20.seconds)
        val held = AtomicInteger()
        val most = AtomicInteger()
        val done = List(20) {
            async {
                budget.holding(40) {
                    most.accumulateAndGet(held.addAndGet(40), ::maxOf)
                    delay(5)
                    held.addAndGet(-40)
                }
            }
        }.awaitAll()
        assertTrue("$most", most.get() in 40..100)
        assertTrue(done.all { it != null })
    }

    @Test
    fun aRequestThatFindsNoRoomGivesUpAndOneThatFailsGivesItsRoomBack() = runBlocking(Dispatchers.Default) {
        val budget = MemoryBudget(100, patience = 60.milliseconds)
        val end = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val first = launch { budget.holding(80) { started.complete(Unit); end.await() } }
        started.await()
        assertEquals(null, budget.holding(30) { "in" })
        assertEquals("a small one goes on", "in", budget.holding(20) { "in" })
        end.complete(Unit)
        first.join()
        runCatching { budget.holding<Unit>(100) { error("cut off") } }
        assertEquals("larger than all of it, alone", "in", budget.holding(1_000) { "in" })
    }
}

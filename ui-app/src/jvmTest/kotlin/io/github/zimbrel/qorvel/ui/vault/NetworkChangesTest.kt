package io.github.zimbrel.qorvel.ui.vault

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class NetworkChangesTest {
    @Volatile
    private var here = setOf("192.0.2.10")

    private val changes = networkChanges(every = 5.milliseconds) { here }

    /** What is told while it is heard, after [act]. */
    private fun told(act: suspend () -> Unit) = runBlocking {
        val count = AtomicInteger()
        val hearing = launch { changes.collect { count.incrementAndGet() } }
        delay(100)
        act()
        delay(200)
        hearing.cancel()
        count.get()
    }

    @Test
    fun anotherNetworkIsToldOnceAndTheFirstOneIsNoChange() {
        assertEquals(0, told { })
        assertEquals(1, told { here = setOf("198.51.100.7") })
    }

    @Test
    fun theSameNetworkFoundAgainIsNoChange() = assertEquals(0, told { here = emptySet(); delay(50); here = setOf("192.0.2.10") })

    @Test
    fun aChangeWhileNobodyHeardIsToldToTheNextOne() {
        assertEquals(0, told { })
        here = setOf("198.51.100.7")
        assertEquals(1, told { })
    }
}

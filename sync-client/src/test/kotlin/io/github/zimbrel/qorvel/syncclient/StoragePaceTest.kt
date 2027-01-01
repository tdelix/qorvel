package io.github.zimbrel.qorvel.syncclient

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How often an address that is not a storage is asked, by all that ask it together. A proxy bans whoever it refused 10 times in 10 minutes. */
class StoragePaceTest {
    private enum class Says { STORAGE, SOMETHING_ELSE, NOTHING }

    private inner class Address(private val test: TestScope, private val latency: Duration = 1.seconds) {
        private val started = test.testTimeSource.markNow()
        val pace = StoragePace(test.testTimeSource)
        var says = Says.SOMETHING_ELSE
        val asked = mutableListOf<Duration>()

        suspend fun ask() = pace.asking { turn ->
            asked += started.elapsedNow()
            val said = says
            delay(latency)
            when (said) {
                Says.STORAGE -> turn.answered()
                Says.SOMETHING_ELSE -> turn.refusedByAnother()
                Says.NOTHING -> throw SyncHttpException(0, "unreachable")
            }
        }

        /** As the engine and the stream do: again at once, or when they are told to. */
        fun CoroutineScope.insist() = launch {
            while (true) {
                pace.awaitOpen()
                runCatching { ask() }
                delay(2.seconds)
            }
        }

        fun assertNeverMoreThanFive() = asked.forEach { from ->
            assertTrue("$asked", asked.count { it >= from && it < from + 10.minutes } <= 5)
        }
    }

    @Test
    fun whatIsNoStorageIsAskedOnceAQuarterOfAnHourWhoeverAsks() = runTest {
        val address = Address(this)
        val askers = List(4) { with(address) { backgroundScope.insist() } }
        delay(61.minutes)
        assertEquals("${address.asked}", 5, address.asked.size)
        address.asked.zipWithNext { one, next -> assertTrue("$one $next", next - one in 15.minutes..16.minutes) }
        askers.forEach { it.cancel() }
    }

    @Test
    fun meanwhileWhoeverAsksIsAnsweredHereAndToldForHowLong() = runTest {
        val address = Address(this)
        assertTrue(runCatching { address.ask() }.exceptionOrNull().let { it is SyncHttpException && it.isForeign && it.retryAfterSeconds == 900L })
        delay(5.minutes)
        val refused = runCatching { address.ask() }.exceptionOrNull() as SyncHttpException
        assertEquals(listOf(true, 0, "unreachable", 600L), listOf(refused.isForeign, refused.status, refused.code, refused.retryAfterSeconds))
        assertEquals(1, address.asked.size)
    }

    @Test
    fun anotherNetworkHasItAskedAtOnceButNeverMoreThanFiveTimesInTenMinutes() = runTest {
        val address = Address(this)
        repeat(3) { with(address) { backgroundScope.insist() } }
        delay(1.minutes)
        assertEquals(1, address.asked.size)
        address.pace.askAgain()
        delay(1.seconds)
        assertEquals(2, address.asked.size)
        repeat(400) {
            delay(9.seconds)
            address.pace.askAgain()
        }
        address.assertNeverMoreThanFive()
        assertTrue("${address.asked}", address.asked.size > 25)
    }

    /** The app was at home, all at work, and is not any more. */
    @Test
    fun manyRequestsAtOnceAreNoMoreThanFiveRefusals() = runTest {
        val address = Address(this)
        address.says = Says.STORAGE
        address.ask()
        address.asked.clear()
        address.says = Says.SOMETHING_ELSE
        repeat(20) { with(address) { backgroundScope.insist() } }
        repeat(200) {
            delay(10.seconds)
            address.pace.askAgain()
        }
        address.assertNeverMoreThanFive()
    }

    @Test
    fun aStorageThatAnswersAgainIsAskedAsBefore() = runTest {
        val address = Address(this)
        runCatching { address.ask() }
        address.says = Says.STORAGE
        address.pace.askAgain()
        repeat(100) { address.ask() }
        assertEquals(101, address.asked.size)
    }

    @Test
    fun aStorageThatIsDownIsNotTakenForAnotherOne() = runTest {
        val address = Address(this)
        address.says = Says.NOTHING
        repeat(20) { assertEquals(false, (runCatching { address.ask() }.exceptionOrNull() as SyncHttpException).isForeign) }
        assertEquals(20, address.asked.size)
    }

    /** A first answer that is long to come, that of a stream that a proxy holds back, does not keep the others waiting. */
    @Test
    fun aSlowFirstAnswerHoldsNobodyForLong() = runTest {
        val address = Address(this, latency = 60.seconds)
        address.says = Says.STORAGE
        repeat(2) { backgroundScope.launch { address.ask() } }
        delay(6.seconds)
        assertEquals(2, address.asked.size)
    }
}

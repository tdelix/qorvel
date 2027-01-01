package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The channel of the small window as the screen is switched on again, over a simulated engine. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReopenedChannelTest {
    private val one = Channel("s", "1")
    private val lists = MutableStateFlow<EffectiveList?>(null)
    private var isAwaited = true
    private var closed = 0

    private fun list(vararg shown: Channel, isCurrent: Boolean) = EffectiveList(
        emptyList(), shown.associateWith { EffectiveChannel(it.key, 1, CountryTheme(null, null), hasReplay = false, replayDays = null) }, isCurrent, TimeSource.Monotonic.markNow(), showsNumbers = false,
    )

    private fun TestScope.left(): LiveHolder<Any> {
        val live = LiveHolder<Any>(backgroundScope, { FakePlaybackEngine<Any>() }, { PlaybackItem("http://stream.invalid/${it.key}") }, { awaitCancellation() })
        live.open(one, listOf(one))
        runCurrent()
        live.release()
        backgroundScope.launch { live.reopenWhereListed(lists, { isAwaited }) { closed++; live.release() } }
        runCurrent()
        return live
    }

    @Test
    fun itPlaysAtOnceFromTheListThereIsAndStopsWhereTheNextOneLacksIt() = runTest {
        lists.value = list(one, isCurrent = false)
        val live = left()
        assertEquals("while the list is made again", one, live.session?.state?.value?.channel)
        lists.value = list(isCurrent = true)
        runCurrent()
        assertNull(live.session)
        assertEquals(1, closed)
    }

    @Test
    fun itGoesOnWhereTheNextListHasIt() = runTest {
        lists.value = list(one, isCurrent = false)
        val live = left()
        val session = live.session
        lists.value = list(one, isCurrent = true)
        runCurrent()
        assertEquals(session, live.session)
        assertEquals(0, closed)
    }

    /** Whole again, the picture is the viewer's: a channel hidden meanwhile plays on until it is left. */
    @Test
    fun outOfTheSmallWindowItGoesOn() = runTest {
        lists.value = list(one, isCurrent = false)
        val live = left()
        isAwaited = false
        lists.value = list(isCurrent = true)
        runCurrent()
        assertEquals(one, live.session?.state?.value?.channel)
        assertEquals(0, closed)
    }

    @Test
    fun withoutAnyListItClosesAfterThreeSeconds() = runTest {
        val live = left()
        advanceTimeBy(2.seconds)
        assertEquals(0, closed)
        advanceTimeBy(2.seconds)
        assertEquals(1, closed)
        assertNull(live.session)
    }

    @Test
    fun aListThatLacksItClosesOnceItIsTheLastOne() = runTest {
        lists.value = list(isCurrent = false)
        val live = left()
        assertEquals("another one may have it", 0, closed)
        lists.value = list(isCurrent = true)
        runCurrent()
        assertEquals(1, closed)
        assertNull(live.session)
    }
}

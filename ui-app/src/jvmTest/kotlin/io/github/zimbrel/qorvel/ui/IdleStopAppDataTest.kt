package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout

/** After how long playback stops with nobody at the screen, as the app keeps it and holds to it. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class IdleStopAppDataTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    @Test
    fun itStopsBeforeAnyChoiceAndNeverOnceNeverIsChosen() = test {
        assertEquals(4, data.idleStop().first())
        assertEquals(SettingEnd.DONE, data.chooseIdleStop(2).await())
        assertEquals(2, data.idleStop().first { it != 4 })
        assertEquals(SettingEnd.DONE, data.chooseIdleStop(null).await())
        assertNull(data.idleStop().first { it != 2 })
        // As the TV keeps it: the same words in the same place.
        assertEquals("", DeviceSettingStore(data.database.await(), support.clock).get(IdleStopStore.SETTING_KEY))
    }

    @Test
    fun theSmallWindowOpensUntilItIsTurnedOff() = test {
        assertTrue(data.smallWindow().first())
        assertEquals(SettingEnd.DONE, data.chooseSmallWindow(false).await())
        assertFalse(data.smallWindow().first())
    }

    @Test
    fun itIsToldAMinuteBeforeAndATouchTakesItBack() = runTest {
        val touches = RemoteTouches { testScheduler.currentTime.let { it / 1000 }.seconds }
        val idle = IdleStop(IdleSource(MutableStateFlow(IDLE_STOP_AT_FIRST), touches), MutableStateFlow(openLive("a")), MutableStateFlow(LivePlayback.Playing))
        var stops = 0
        val running = launch { idle.run { stops++ } }
        testScheduler.advanceTimeBy(4.hours - 2.seconds)
        assertNull(idle.left)
        testScheduler.advanceTimeBy(30.seconds)
        assertTrue(checkNotNull(idle.left) in 25.seconds..35.seconds, "${idle.left}")
        touches.touch()
        testScheduler.advanceTimeBy(2.minutes)
        assertNull(idle.left)
        assertEquals(0, stops)
        testScheduler.advanceTimeBy(4.hours)
        assertEquals(1, stops)
        running.cancel()
    }
}

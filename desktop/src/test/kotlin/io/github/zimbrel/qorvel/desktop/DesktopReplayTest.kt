package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The keyboard over a replay, from the window as it opens: over simulated engines and a fictive panel whose first channel has an archive. */
class DesktopReplayTest {
    private val provider = MovieProvider(hasReplay = true)
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private val engine get() = engines.last()
    private val session get() = window.session.playing.live.session!!
    private val replay get() = session.state.value.replay

    @BeforeTest
    fun start() {
        window.launch(provider.source)
        window.waitFor("a channel") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
    }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    /** An hour of this morning, on a minute of the clock: the provider starts nowhere else. */
    private fun replays() {
        val start = Instant.fromEpochSeconds(Clock.System.now().epochSeconds / 60 * 60) - 5.hours
        window.onUi { session.tuneReplay(session.state.value.channel, LiveReplay(ReplaySlot(start, start + 1.hours), "Fictive")) }
        window.waitFor("the replay") { engine.preparations == 2 && session.moves.current?.canMove == true }
    }

    private fun isAt(): Duration? = window.onUi { session.moves.current?.at }

    @Test
    fun theArrowsMoveItAndThePagesStillChangeTheChannel() {
        replays()
        val fromItsBeginning = engine.item?.url
        window.press(Key.DirectionRight)
        window.press(Key.DirectionRight)
        assertEquals(2.minutes, isAt())
        window.capture("replay-aimed-1280")
        window.waitFor("the place") { session.moves.current?.isAimed == false && engine.preparations == 3 }
        window.moment()
        assertEquals(3, engine.preparations, "one stream for both")
        assertTrue(isAt()!! >= 2.minutes)
        assertNotEquals(fromItsBeginning, engine.item?.url, "another minute is named")

        window.press(Key.Spacebar, ' ')
        window.waitFor("the pause") { session.state.value.paused }
        window.press(Key.MediaPlay)
        window.waitFor("it goes on") { !session.state.value.paused }

        val channel = session.state.value.channel
        window.press(Key.PageDown)
        window.waitFor("the next channel, live") { session.state.value.channel != channel && replay == null }
    }

    /** As ever there, until the picture has the whole window. */
    @Test
    fun inTheListTheArrowsAreThoseOfTheList() {
        replays()
        window.press(Key.DirectionDown)
        window.press(Key.DirectionRight)
        assertEquals(Duration.ZERO, isAt())
        assertNotNull(replay)
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        window.press(Key.DirectionRight)
        assertEquals(1.minutes, isAt())
        assertTrue(window.onUi { session.touch.value.controls }, "where it goes is shown")
        window.capture("replay-fullscreen-1280")
    }

    @Test
    fun overALiveTheArrowsMoveNothing() {
        window.press(Key.DirectionRight)
        window.press(Key.MediaPause)
        window.moment()
        assertNull(window.onUi { session.moves.current })
        assertEquals(1 to PlaybackState.Playing, engine.preparations to engine.state.value)
    }
}

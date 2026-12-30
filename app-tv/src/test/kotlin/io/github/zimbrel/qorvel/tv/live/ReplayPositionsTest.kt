package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController

/** What is kept of how far a replay was seen, as the app is left and comes back; the time that passes is the test's own. */
@RunWith(RobolectricTestRunner::class)
class ReplayPositionsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val channel = Channel("s", "a")
    private val slot = ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 30.minutes)
    private val wanted = MutableStateFlow(replayFrom(20.minutes))
    private val played = MutableStateFlow(20.minutes)
    private val written = mutableListOf<Duration>()
    private val sink = PositionSink(elapsed = { 1.minutes }, write = { written += it })
    private lateinit var activity: ActivityController<ComponentActivity>

    private fun replayFrom(position: Duration) = openReplay(channel, LiveReplay(slot, "Film", position))

    private fun show() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { ReplayPositions(wanted, played, sink) }
        compose.waitForIdle()
    }

    private fun writtenSince(change: () -> Unit): List<Duration> {
        written.clear()
        compose.runOnIdle(change)
        compose.waitForIdle()
        return written.toList()
    }

    /** What the player says may still be of the replay before. */
    @Test
    fun aReplayThatStartsIsKeptFromWhereItWasAskedToStart() {
        played.value = 50.minutes
        show()
        assertEquals(listOf(20.minutes), written)
        assertEquals(listOf(5.minutes), writtenSince { wanted.value = replayFrom(5.minutes) })
    }

    @Test
    fun aPauseIsKeptWhereItIs() {
        show()
        assertEquals(listOf(31.minutes), writtenSince {
            played.value = 31.minutes
            wanted.value = wanted.value.copy(paused = true)
        })
    }

    /** The replay is the same one: coming back does not take it back to where it started. */
    @Test
    fun leavingKeepsWhereItIsAndComingBackDoesNotUndoIt() {
        show()
        played.value = 50.minutes
        assertEquals(listOf(50.minutes), writtenSince { activity.pause().stop() })
        assertEquals(emptyList<Duration>(), writtenSince { activity.restart().resume() })
    }

    /** At once, whatever was written: the screens that take the place of these ask for it as the app is left. */
    @Test
    fun whereItIsIsToldAsLongAsItsScreenIsThere() {
        assertNull(sink.seen())
        show()
        played.value = 42.minutes
        assertEquals(42.minutes, sink.seen())
        compose.runOnIdle { activity.pause().stop() }
        assertEquals(42.minutes, sink.seen())
        activity.destroy()
        compose.waitForIdle()
        assertNull(sink.seen())
    }
}

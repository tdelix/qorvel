package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.Rule
import org.junit.rules.TestRule

/** When a movie ends, from what is left of it and the time it is. */
@OptIn(ExperimentalComposeUiApi::class)
class EndTimeTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val start = Instant.parse("2026-01-15T20:38:20Z")
    private val end = EndMinute()

    private fun ends(now: Instant, remaining: kotlin.time.Duration?) = end.of(now, remaining?.inWholeMilliseconds)?.toString()

    @Test
    fun itIsTheMinuteTheClockThenShows() {
        assertEquals("2026-01-15T21:47:00Z", ends(start, 69.minutes))
        assertEquals("2026-01-15T21:47:00Z", ends(start + 30.minutes, 39.minutes))
        assertEquals("2026-01-15T20:38:00Z", EndMinute().of(start, -5_000)?.toString(), "over: now, and not before")
    }

    @Test
    fun itGoesBackWhileThePictureStandsStillAndFollowsAMove() {
        assertEquals("2026-01-15T21:47:00Z", ends(start, 69.minutes))
        assertEquals("2026-01-15T21:52:00Z", ends(start + 5.minutes, 69.minutes))
        assertEquals("2026-01-15T21:42:00Z", ends(start + 5.minutes, 59.minutes))
    }

    @Test
    fun withoutALengthThereIsNone() {
        assertNull(ends(start, null))
        ends(start, 69.minutes)
        assertNull(ends(start, null))
    }

    /** Where the movie is and the time are not read together: half a second either way is not another minute. */
    @Test
    fun byTheTurnOfAMinuteItStaysOnOne() {
        val left = 60.minutes + 39.seconds + 900.milliseconds
        assertEquals("2026-01-15T21:38:00Z", ends(start, left))
        repeat(10) { assertEquals("2026-01-15T21:38:00Z", ends(start, left + (if (it % 2 == 0) 500 else -500).milliseconds)) }
        assertEquals("2026-01-15T21:39:00Z", ends(start, left + 3.seconds))
        assertEquals("2026-01-15T21:39:00Z", ends(start, left))
        assertEquals("2026-01-15T21:38:00Z", ends(start, left - 3.seconds))
    }

    /** What is left is read twice a second: what shows the end is drawn again with its minutes alone. */
    @Test
    fun whatShowsItIsDrawnAgainWithItsMinutesAlone() {
        var now = start
        var left by mutableStateOf(69.minutes)
        val drawn = mutableListOf<String>()

        @Composable
        fun Shows(end: State<Instant?>) {
            val at = end.value
            SideEffect { drawn += at.toString() }
        }
        val loop = SceneLoop()
        val scene = ImageComposeScene(100, 100, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalDeviceClock provides object : Clock { override fun now() = now }) { Shows(rememberEnd { left.inWholeMilliseconds }) }
        }
        var nanos = 0L
        fun frames() = repeat(3) { loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }
        try {
            frames()
            repeat(240) {
                now += 500.milliseconds
                left -= 500.milliseconds
                frames()
            }
            assertEquals(listOf("2026-01-15T21:47:00Z"), drawn)
            left -= 10.minutes
            frames()
            assertEquals(listOf("2026-01-15T21:47:00Z", "2026-01-15T21:37:00Z"), drawn)
        } finally {
            scene.close()
        }
    }
}

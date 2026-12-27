package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes.Known
import io.github.zimbrel.qorvel.tv.movies.MovieCatalogues
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The episodes of a series asked for while the stream of the player that was left is slow to close. */
@OptIn(ExperimentalCoroutinesApi::class)
class HeldBackEpisodesTest {

    /** That stream is open for [stays]: a wait for it ends after ten seconds at most, as that of [StreamGate]. */
    private class Asked(scope: TestScope, stays: Duration) {
        val priority = PlaybackPriority(closed = {
            val left = stays - scope.currentTime.milliseconds
            delay(left.coerceIn(Duration.ZERO, 10.seconds))
            if (left > 10.seconds) throw StreamGate.StillOpenException()
        })
        val reading = Mutex()
        val told = mutableListOf<Known>()
        val collecting: Job

        init {
            val catalogues = MovieCatalogues(scope.backgroundScope, { MoviesHeld.Nothing }, priority, MutableStateFlow(true), Clock.System, { throw it }, reading)
            collecting = scope.backgroundScope.launch {
                priority.toldHeldBack { onStillOpen ->
                    flow {
                        emit(WAITING)
                        catalogues.aside(onStillOpen) { "asked" }
                        emit(READ)
                    }
                }.collect(told::add)
            }
            scope.runCurrent()
        }
    }

    @Test
    fun aStreamThatStaysOpenIsToldUntilTheEpisodesAreRead() = runTest {
        val asked = Asked(this, stays = 25.seconds)
        advanceTimeBy(9.seconds)
        assertEquals(listOf(WAITING), asked.told)
        advanceTimeBy(2.seconds)
        assertEquals(HELD_BACK, asked.told.last())
        advanceTimeBy(15.seconds)
        assertEquals(READ, asked.told.last())
        assertTrue("it ends with the read", asked.collecting.isCompleted)
    }

    @Test
    fun aStreamThatClosesInTimeIsNotTold() = runTest {
        val asked = Asked(this, stays = 9.seconds)
        advanceTimeBy(10.seconds)
        assertEquals(listOf(WAITING, READ), asked.told)
    }

    /** The stream is closed: what the episodes wait for is the catalogue, which may be long. */
    @Test
    fun aCatalogueReadBeforeThemEndsWhatWasTold() = runTest {
        val asked = Asked(this, stays = 12.seconds)
        backgroundScope.launch { asked.reading.withLock { asked.priority.unlessPlaying { delay(60.seconds) } } }
        advanceTimeBy(11.seconds)
        assertEquals(HELD_BACK, asked.told.last())
        advanceTimeBy(2.seconds)
        assertEquals(WAITING, asked.told.last())
        advanceTimeBy(60.seconds)
        assertEquals(READ, asked.told.last())
    }

    @Test
    fun aPlaybackEndsWhatWasTold() = runTest {
        val asked = Asked(this, stays = 60.seconds)
        advanceTimeBy(11.seconds)
        assertEquals(HELD_BACK, asked.told.last())
        val playing = backgroundScope.launch { asked.priority.playing() }
        runCurrent()
        assertEquals(WAITING, asked.told.last())
        playing.cancelAndJoin()
        advanceTimeBy(9.seconds)
        assertEquals(WAITING, asked.told.last())
        advanceTimeBy(2.seconds)
        assertEquals(HELD_BACK, asked.told.last())
    }

    private companion object {
        val WAITING = Known(null, isReading = true)
        val HELD_BACK = WAITING.copy(isHeldBack = true)
        val READ = Known(emptyList(), isReading = false)
    }
}

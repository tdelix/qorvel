package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.tv.ui.PlayerSign.BACK
import io.github.zimbrel.qorvel.tv.ui.PlayerSign.FORWARD
import io.github.zimbrel.qorvel.tv.ui.PlayerSign.PAUSE
import io.github.zimbrel.qorvel.tv.ui.PlayerSign.PLAY
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MovieSignsTest {

    @Test
    fun aMovieThatPlaysLightsNone() =
        assertEquals(listOf(BACK to false, PLAY to false, FORWARD to false), movieSigns(canMove = true, aimsForward = null, isPaused = false))

    @Test
    fun aPausedMovieLightsPause() =
        assertEquals(listOf(BACK to false, PAUSE to true, FORWARD to false), movieSigns(canMove = true, aimsForward = null, isPaused = true))

    @Test
    fun theWayTheViewerGoesIsLit() {
        assertEquals(listOf(BACK to true, PLAY to false, FORWARD to false), movieSigns(canMove = true, aimsForward = false, isPaused = false))
        assertEquals(listOf(BACK to false, PAUSE to true, FORWARD to true), movieSigns(canMove = true, aimsForward = true, isPaused = true))
    }

    @Test
    fun aMovieThatCannotBeMovedInHasPlayAndPauseAlone() {
        assertEquals(listOf(PLAY to false), movieSigns(canMove = false, aimsForward = null, isPaused = false))
        assertEquals(listOf(PAUSE to true), movieSigns(canMove = false, aimsForward = null, isPaused = true))
    }
}

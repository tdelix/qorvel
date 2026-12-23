package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.tv.movies.MovieButton.BACK
import io.github.zimbrel.qorvel.tv.movies.MovieButton.FORWARD
import io.github.zimbrel.qorvel.tv.movies.MovieButton.PLAY
import io.github.zimbrel.qorvel.tv.movies.MovieButton.SOUND
import io.github.zimbrel.qorvel.tv.movies.MovieButton.SUBTITLES
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.ui.PlayerSign
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MovieButtonsTest {

    private val none = MovieTracks(emptyList(), emptyMap())
    private val both = MovieTracks(listOf(PlaybackTrack("a1", TrackKind.AUDIO, "fr", null), PlaybackTrack("s1", TrackKind.SUBTITLE, "fr", null)), emptyMap())

    @Test
    fun onlyWhatDoesSomethingIsThere() {
        assertEquals(listOf(BACK, PLAY, FORWARD, SOUND, SUBTITLES), movieButtons(canMove = true, both))
        assertEquals(listOf(BACK, PLAY, FORWARD), movieButtons(canMove = true, none))
        assertEquals(listOf(PLAY, SOUND, SUBTITLES), movieButtons(canMove = false, both))
        assertEquals(listOf(PLAY), movieButtons(canMove = false, none))
    }

    @Test
    fun theSignIsWhatOkThenDoes() {
        assertEquals(PlayerSign.PAUSE, PLAY.sign(isPaused = false))
        assertEquals(PlayerSign.PLAY, PLAY.sign(isPaused = true))
    }

    @Test
    fun theRemoteGoesFromAButtonToTheNextAndStaysAtTheEnds() {
        val bar = MovieBarState()
        val buttons = movieButtons(canMove = true, both)
        fun step(forward: Boolean) = bar.apply { step(buttons, forward) }.buttonAmong(buttons)
        assertEquals(PLAY, bar.buttonAmong(buttons))
        assertEquals(listOf(FORWARD, SOUND, SUBTITLES, SUBTITLES), List(4) { step(forward = true) })
        assertEquals(listOf(SOUND, FORWARD, PLAY, BACK, BACK), List(5) { step(forward = false) })
    }

    @Test
    fun aButtonThatIsGoneLeavesTheRemoteOnPlayAndPause() {
        val bar = MovieBarState()
        bar.to(SUBTITLES)
        assertEquals(PLAY, bar.buttonAmong(movieButtons(canMove = true, none)))
    }

    @Test
    fun theLineGivesTheRemoteBackToItsButtonAndAHiddenBarToPlayAndPause() {
        val bar = MovieBarState()
        val buttons = movieButtons(canMove = true, both)
        bar.to(SOUND)
        bar.toLine(true)
        bar.toLine(false)
        assertEquals(SOUND, bar.buttonAmong(buttons))
        bar.toLine(true)
        bar.hide()
        assertEquals(false, bar.isOnLine)
        assertEquals(PLAY, bar.buttonAmong(buttons))
    }
}

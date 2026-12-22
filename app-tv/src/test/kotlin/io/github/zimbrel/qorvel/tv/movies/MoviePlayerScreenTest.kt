package io.github.zimbrel.qorvel.tv.movies

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.tv.live.QUALITIES_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** What the keys do while a movie plays: what the help of the remote says of it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-television")
class MoviePlayerScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()
    private val french = PlaybackTrack("a1", TrackKind.AUDIO, "fr", null)
    private val english = PlaybackTrack("a2", TrackKind.AUDIO, "en", null)
    private val subtitles = PlaybackTrack("s1", TrackKind.SUBTITLE, "fr", null)
    private var closed = 0
    private lateinit var activity: ActivityController<ComponentActivity>

    private val source = MoviePlayerSource(
        engine = { engine },
        itemOf = { movie, from -> PlaybackItem("http://stream.invalid/${movie.key}", isRecording = true, startMs = from) },
        keep = { _, _, _ -> },
        forget = {},
        resumeOf = { null },
        trackLanguages = emptyFlow(),
    )

    private fun open(mapping: RemoteMapping = RemoteMapping(), seekable: Boolean = true) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            CompositionLocalProvider(LocalRemoteControls provides RemoteControls(mapping)) {
                QorvelTheme { MoviePlayerScreen(source, ReadMovie("2001", "Fictive Film", "21", null, "mkv"), startMs = 0, RenderLevel.STANDARD) { closed++ } }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        compose.runOnIdle {
            engine.durationMs = if (seekable) 7_200_000 else null
            engine.isSeekable = seekable
            engine.positionMs = 600_000
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun back() = compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun pass(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun barGoes() {
        pass(BAR_SHOWN_FOR.inWholeMilliseconds + 500)
        assertEquals("gone by itself", false, has(MOVIE_BAR_TAG))
    }

    @Test
    fun theBarShowsAsTheMovieOpensThenGoesByItself() {
        open()
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertContentDescriptionEquals("10:00 of 2:00:00")
        barGoes()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun okAndPlayPausePauseWithTheBarAsLongAsItLasts() {
        open()
        for (key in listOf(Key.DirectionCenter, Key.MediaPlayPause)) {
            barGoes()
            press(key)
            assertEquals("$key", PlaybackState.Paused, engine.state.value)
            pass(20_000)
            assertEquals("$key", true, has(MOVIE_BAR_TAG))
            press(key)
            assertEquals("$key", PlaybackState.Playing, engine.state.value)
        }
        press(Key.MediaPlay)
        assertEquals(PlaybackState.Playing, engine.state.value)
        press(Key.MediaPause)
        assertEquals(PlaybackState.Paused, engine.state.value)
        assertEquals(0, closed)
    }

    @Test
    fun theArrowsAndTheKeysOfAPlayerMoveOnceTheyStop() {
        open()
        barGoes()
        press(Key.DirectionRight)
        press(Key.MediaFastForward)
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertContentDescriptionEquals("10:20 of 2:00:00")
        press(Key.DirectionLeft)
        assertEquals("nothing is asked yet", emptyList<Long>(), engine.seeks)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
        press(Key.MediaRewind)
        pass(1_000)
        press(Key.Five)
        pass(1_000)
        assertEquals(listOf(610_000L, 600_000L, 3_600_000L), engine.seeks)
    }

    @Test
    fun aKeyThatDoesNothingCallsTheBarToo() {
        open()
        barGoes()
        press(Key.ChannelUp)
        assertEquals(true, has(MOVIE_BAR_TAG))
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun backClosesTheBarAKeyCalledThenTheMovie() {
        open()
        barGoes()
        press(Key.DirectionUp)
        assertEquals(true, has(MOVIE_BAR_TAG))
        back()
        compose.waitForIdle()
        assertEquals(false, has(MOVIE_BAR_TAG))
        assertEquals(0, closed)
        back()
        assertEquals(1, closed)
    }

    @Test
    fun backClosesTheMovieAtOnceUnderTheBarItOpenedWith() {
        open()
        assertEquals(true, has(MOVIE_BAR_TAG))
        back()
        assertEquals(1, closed)
    }

    @Test
    fun theStopKeyClosesTheMovieWhateverShows() {
        open()
        press(Key.DirectionUp)
        press(Key.MediaStop)
        assertEquals(1, closed)
    }

    @Test
    fun aMovieThatCannotBeMovedInSaysSoAndPlaysOn() {
        open(seekable = false)
        barGoes()
        press(Key.DirectionRight)
        assertEquals(true, has(MOVIE_CANNOT_MOVE_TAG))
        assertEquals("no line that would mislead", false, has(MOVIE_TIMES_TAG))
        pass(1_000)
        assertEquals(emptyList<Long>(), engine.seeks)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun downGoesToTheSoundAndTheSubtitlesWhichOkLists() {
        open()
        compose.runOnIdle { engine.offerTracks(listOf(french, english, subtitles)) }
        barGoes()
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        compose.onNodeWithTag(MOVIE_SOUND_TAG).assertIsSelected()
        press(Key.DirectionCenter)
        assertEquals(true, has(QUALITIES_TAG))
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(english, engine.playing.value[TrackKind.AUDIO])
        assertEquals(false, has(QUALITIES_TAG))

        press(Key.DirectionRight)
        compose.onNodeWithTag(MOVIE_SUBTITLES_TAG).assertIsSelected()
        press(Key.DirectionCenter)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(subtitles, engine.playing.value[TrackKind.SUBTITLE])
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        assertEquals(null, engine.playing.value[TrackKind.SUBTITLE])

        press(Key.DirectionCenter)
        back()
        compose.waitForIdle()
        assertEquals("Back closes the list alone", false, has(QUALITIES_TAG))
        assertEquals(true, has(MOVIE_BAR_TAG))
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        pass(1_000)
        assertEquals("the arrows are the movie's again", 1, engine.seeks.size)
        assertEquals("the stream is never opened again for a track", 1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(0, closed)
    }

    @Test
    fun okAsksAgainAfterAFailure() {
        open()
        compose.runOnIdle { engine.fail(PlaybackError.NETWORK) }
        compose.waitForIdle()
        assertEquals(false, has(MOVIE_BAR_TAG))
        press(Key.DirectionRight)
        assertEquals(1, engine.preparations)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
    }

    @Test
    fun theKeysDoWhatTheyAreSetToDo() {
        val set = mapOf(
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.SEEK_FORWARD,
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.NONE,
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.GUIDE, Gesture.SHORT) to RemoteAction.SUBTITLES,
        )
        open(RemoteMapping(set))
        compose.runOnIdle { engine.offerTracks(listOf(french, subtitles)) }
        press(Key.DirectionRight)
        press(Key.ChannelUp)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
        press(Key.Guide)
        assertEquals(true, has(QUALITIES_TAG))
    }
}

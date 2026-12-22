package io.github.zimbrel.qorvel.tv.movies

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What the keys do while a movie plays: what the help of the remote says of it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class MoviePlayerScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()
    private var closed = 0

    private val source = MoviePlayerSource(
        engine = { engine },
        itemOf = { movie, from -> PlaybackItem("http://stream.invalid/${movie.key}", isRecording = true, startMs = from) },
        keep = { _, _, _ -> },
        forget = {},
        resumeOf = { null },
        trackLanguages = emptyFlow(),
    )

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun okAndPlayPausePauseAndGoOnTheArrowsDoNothingAndBackCloses() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { MoviePlayerScreen(source, ReadMovie("2001", "Fictive Film", "21", null, "mkv"), startMs = 0) { closed++ } } }
        activity.windowFocusChanged(true)
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }

        for (key in listOf(Key.DirectionCenter, Key.MediaPlayPause)) {
            press(key)
            assertEquals("$key", PlaybackState.Paused, engine.state.value)
            press(key)
            assertEquals("$key", PlaybackState.Playing, engine.state.value)
        }
        engine.positionMs = 60_000
        for (key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) press(key)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(60_000L, engine.positionMs)
        assertEquals(0, closed)

        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, closed)
    }
}

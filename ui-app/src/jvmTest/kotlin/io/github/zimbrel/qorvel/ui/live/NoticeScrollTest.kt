package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** Why a channel does not play, over the picture of a phone of 360 whose texts are twice as large: each button is within reach of a finger. */
@OptIn(ExperimentalComposeUiApi::class)
class NoticeScrollTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val engine = FakePlaybackEngine<Any>().apply { refusal = PlaybackError.FORMAT }
    private val touched = mutableListOf<String>()
    private val engines = LiveEngines<String>({ flowOf(EngineChoice.AUTOMATIC) }) { touched += "libVLC" }
    private val session = LiveSession(scope, engine, MutableStateFlow(listOf("Un")), "Un", engines = engines) { PlaybackItem("http://stream.invalid/$it") }
    private var nanos = 0L
    private val scene by lazy {
        ImageComposeScene(360, 203, density = Density(1f, 2f), coroutineContext = loop) {
            val playback by session.playback.collectAsState()
            UiAppTheme { Notice(playback, session, offersChoices = true) { touched += "channels" } }
        }
    }

    @AfterTest
    fun stop() {
        scene.close()
        session.close()
        scope.cancel()
    }

    private fun frames(count: Int) = repeat(count) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }

    private fun event(type: PointerEventType, y: Float) {
        scene.sendPointerEvent(type, Offset(180f, y), timeMillis = nanos / 1_000_000, type = PointerType.Touch)
        frames(2)
    }

    private fun drag(from: Float, to: Float) {
        event(PointerEventType.Press, from)
        repeat(10) { event(PointerEventType.Move, from + (to - from) * (it + 1) / 10) }
        event(PointerEventType.Release, to)
        frames(60)
    }

    private fun touch(y: Float) {
        event(PointerEventType.Press, y)
        event(PointerEventType.Release, y)
        frames(5)
    }

    @Test
    fun theLastButtonIsAScrollAwayAndTheFirstOneBack() {
        session.start()
        frames(60)
        assertEquals(true, (session.playback.value as LivePlayback.Failed).offersLibVlc)
        drag(from = 180f, to = 20f)
        assertEquals(emptyList(), touched, "a scroll is no touch")
        // The last line of the buttons, at the bottom of the picture.
        touch(187f - 24)
        assertEquals(listOf("channels"), touched)
        drag(from = 30f, to = 190f)
        // Under the two lines of the text.
        touch(116f)
        assertEquals(listOf("channels", "libVLC"), touched)
    }
}

package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** The clicks on the picture, in a window of 1280 by 800, over a simulated engine. */
@OptIn(ExperimentalComposeUiApi::class)
class DoubleClickTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val engine = FakePlaybackEngine<Any>()
    private val names = listOf("Un", "Deux", "Trois")
    private val session = LiveSession(scope, engine, MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/live") }
    private var millis = 0L
    private val scene by lazy { ImageComposeScene(1280, 800, density = Density(1f), coroutineContext = loop) { UiAppTheme { LiveScreen(session, names, { it }, { }) } } }

    @AfterTest
    fun stop() {
        scene.close()
        session.close()
        scope.cancel()
    }

    private fun frames(count: Int) = repeat(count) { loop.run(); millis += 10; scene.render(millis * 1_000_000).close(); loop.run() }

    private fun clicks(times: Int, apart: Int, type: PointerType = PointerType.Mouse) = repeat(times) {
        listOf(PointerEventType.Press, PointerEventType.Release).forEach { event -> scene.sendPointerEvent(event, Offset(300f, 300f), timeMillis = millis, type = type); frames(3) }
        frames(apart)
    }

    @Test
    fun twoClicksInARowGiveThePictureAloneThenTheScreenBack() {
        session.start()
        frames(30)
        clicks(2, apart = 5)
        assertTrue(session.touch.value.fullscreen)
        assertFalse(session.touch.value.controls)
        frames(60)
        clicks(2, apart = 5)
        assertFalse(session.touch.value.fullscreen)
        assertEquals(Triple(1, "Deux", false), Triple(engine.preparations, session.state.value.channel, session.state.value.paused), "neither a pause nor another channel")
    }

    @Test
    fun twoSlowClicksAreTwoClicksAndTwoTouchesAreTwoTouches() {
        frames(10)
        clicks(2, apart = 80)
        assertFalse(session.touch.value.fullscreen)
        clicks(2, apart = 5, PointerType.Touch)
        assertFalse(session.touch.value.fullscreen)
    }
}

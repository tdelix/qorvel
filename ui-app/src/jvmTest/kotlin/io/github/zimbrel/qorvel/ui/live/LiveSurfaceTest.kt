package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** The place of the picture is made once: the engine's surface is bound once whatever the window does. */
@OptIn(ExperimentalComposeUiApi::class)
class LiveSurfaceTest {
    @Test
    fun theVideoSlotIsMadeOnceAcrossResizesFullscreenAndMenuChanges() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val names = listOf("Un", "Deux", "Trois")
        val session = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/live") }
        var made = 0
        var gone = 0
        var sizeClass by mutableStateOf(WindowSizeClass.of(360f, 640f))
        val scene = ImageComposeScene(360, 640, density = Density(1f)) {
            UiAppTheme {
                LiveScreen(session, names, { it }, { _ ->
                    DisposableEffect(Unit) { made++; onDispose { gone++ } }
                }, sizeClass = sizeClass)
            }
        }
        try {
            fun frame(at: Long) { scene.render(at).close() }
            frame(0)
            sizeClass = WindowSizeClass.of(840f, 520f)
            frame(16_000_000)
            session.touched(Touch.ENTER_FULLSCREEN)
            frame(32_000_000)
            sizeClass = WindowSizeClass.of(640f, 360f)
            frame(48_000_000)
            session.touched(Touch.LEAVE_FULLSCREEN)
            frame(64_000_000)
            sizeClass = WindowSizeClass.of(360f, 640f)
            frame(80_000_000)
            assertEquals(1, made, "the slot was made once")
            assertEquals(0, gone, "and never taken down")
        } finally {
            scene.close()
            session.close()
            scope.cancel()
        }
    }
}

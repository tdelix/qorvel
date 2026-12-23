package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.capture
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The frame and the live screen at the widths of a phone, a tablet and a desktop window, over a simulated engine. */
class LiveCaptureTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val names = listOf("Un", "Deux", "Trois", "Quatre", "Cinq", "Six")
    private val session = LiveSession(scope, engine, MutableStateFlow(names), "Deux") { PlaybackItem("http://stream.invalid/live") }

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
    }

    private fun shown(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, entry: MainEntry = MainEntry.TV) {
        session.start()
        runBlocking { delay(300) }
        capture(name, width, height, fontScale, direction) {
            MainFrame(entry, {}, reduced = { ReducedBar("Deux", {}) }, isFullscreen = session.touch.value.fullscreen) {
                if (entry == MainEntry.TV) {
                    LiveScreen(session, names, { it }, { m -> Box(m.background(Color(0xFF1B2F4B))) })
                } else LaterScreen(entry)
            }
        }
    }

    @Test fun playing360() = shown("live-playing-360", 360)

    @Test fun playing600() = shown("live-playing-600", 600)

    @Test fun playing840() = shown("live-playing-840", 840, 520)

    @Test fun playingSideways() = shown("live-playing-640x360", 640, 360)

    @Test fun fullscreenPausedSideways() {
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.TAP)
        session.togglePause()
        shown("live-fullscreen-paused-640x360", 640, 360)
    }

    @Test fun fullscreenWithItsControls360() { fullscreen(); shown("live-fullscreen-360", 360) }

    @Test fun fullscreenWithItsControls840() { fullscreen(); shown("live-fullscreen-840", 840, 520) }

    private fun fullscreen() {
        session.touched(Touch.ENTER_FULLSCREEN)
        session.touched(Touch.TAP)
    }

    @Test fun loading360() { engine.loading = true; shown("live-loading-360", 360) }

    @Test fun failure360() { engine.refusal = PlaybackError.FORMAT; shown("live-failure-360", 360) }

    @Test fun limit360() { engine.refusal = PlaybackError.LIMIT_REACHED; shown("live-limit-360", 360) }

    /** Above the cap of the profile: the PIN is asked for by a touch. */
    private fun blocked(name: String, width: Int, height: Int, fontScale: Float = 1f) = capture(name, width, height, fontScale) {
        Notice(LivePlayback.Blocked(16), session, offersChoices = true, PinSource({ null }, { Duration.ZERO }))
    }

    @Test fun blocked360() = blocked("live-blocked-360", 360, 203)

    @Test fun blocked360AtLargeText() = blocked("live-blocked-360-text200", 360, 203, 2f)

    @Test fun reducedUnderAnotherScreen360() = shown("live-reduced-360", 360, entry = MainEntry.SETTINGS)

    @Test fun largeText360() = shown("live-playing-360-text130", 360, fontScale = 1.3f)

    @Test fun rightToLeft360() = shown("live-playing-360-rtl", 360, direction = LayoutDirection.Rtl)
}

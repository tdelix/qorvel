package io.github.zimbrel.qorvel.mobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.live.LiveEngines
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Over a channel that does not play, libVLC is proposed where it may read it, and nowhere else. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class)
class LibVlcOfferTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val scope = MainScope()
    private val engine = FakePlaybackEngine<Any>()
    private val choice = MutableStateFlow(EngineChoice.AUTOMATIC)
    private var session: LiveSession<String>? = null

    private fun open(engines: LiveEngines<String>? = LiveEngines({ choice }) { choice.value = EngineChoice.LIBVLC }) {
        val opened = LiveSession(scope, engine, MutableStateFlow(listOf("Kilo")), "Kilo", engines = engines) { PlaybackItem("http://stream.invalid/1") }
        session = opened
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { UiAppTheme { LiveScreen(opened, listOf("Kilo"), { it }, {}) } }
        opened.start()
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
    }

    @After
    fun stop() {
        session?.close()
        scope.cancel()
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, condition: () -> Boolean) {
        repeat(300) {
            compose.waitForIdle()
            if (condition()) return
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        }
        throw AssertionError("never: $what; ${session?.playback?.value}")
    }

    private fun fails(error: PlaybackError, status: Int? = null) {
        engine.fail(error, status)
        waitFor("it is said") { session?.playback?.value is LivePlayback.Failed && shows("Try again") }
    }

    @Test
    fun aFormatThatCannotBeReadHasItProposedAndATouchPlaysIt() {
        open()
        assertFalse(shows(LIBVLC))
        fails(PlaybackError.FORMAT)
        assertTrue(shows(LIBVLC))
        assertEquals("not by itself", 1, engine.preparations)
        compose.onNode(hasText(LIBVLC) and hasClickAction()).performClick()
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertEquals(EngineChoice.LIBVLC to 2, engine.item?.engine to engine.preparations)
        assertFalse(shows(LIBVLC))
        fails(PlaybackError.FORMAT)
        assertFalse("libVLC cannot read it either", shows(LIBVLC))
    }

    @Test
    fun aRefusalOfTheProviderHasNot() {
        open()
        fails(PlaybackError.NETWORK, 403)
        assertFalse(shows(LIBVLC))
    }

    /** One that came since the channel was opened too. */
    @Test
    fun behindAProxyItWouldChangeNothing() {
        open()
        System.setProperty("http.proxyHost", "proxy.invalid")
        try {
            fails(PlaybackError.FORMAT)
            assertFalse(shows(LIBVLC))
        } finally {
            System.clearProperty("http.proxyHost")
        }
    }

    @Test
    fun oneEngineAloneHasNot() {
        open(engines = null)
        fails(PlaybackError.FORMAT)
        assertFalse(shows(LIBVLC))
    }

    private companion object {
        /** The words of the button. */
        const val LIBVLC = "Play with libVLC"
    }
}

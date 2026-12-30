package io.github.zimbrel.qorvel.mobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Instant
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

/** What the live screen says of a programme above the cap of the profile, and how the PIN opens it. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class)
class BlockedScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val scope = MainScope()
    private val engine = FakePlaybackEngine<Any>()
    private val shown = MutableStateFlow(RatedProgramme(null, null, isOnAdultChannel = false, isAwaited = true))
    private val gate = RatingGate<String>("p", cap = 12) { _, _ -> shown }
    private val session = LiveSession(scope, engine, MutableStateFlow(listOf("Kilo")), "Kilo", gate = gate) { PlaybackItem("http://stream.invalid/1") }

    // What a PIN never tells the app.
    private fun Pin.typed() = Pin::class.java.getDeclaredField("digits").apply { isAccessible = true }.get(this)
    private val pass = PinPass::class.java.getDeclaredConstructor(String::class.java).newInstance("p")
    private val pin = PinSource(attempt = { if (it.typed() == "1379") PinAttempt.Right(pass) else PinAttempt.Wrong(Duration.ZERO) }, waitLeft = { Duration.ZERO })

    private fun open() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            UiAppTheme { LiveScreen(session, listOf("Kilo"), { it }, {}, pin = pin) }
        }
        session.start()
    }

    @After
    fun stop() {
        session.close()
        scope.cancel()
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String, condition: () -> Boolean = { shows(text) }) {
        val comes = comesWithin(300, { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }) { compose.waitForIdle(); condition() }
        if (!comes) throw AssertionError("never: $text; ${session.playback.value}")
    }

    private fun type(digits: String) {
        compose.onNode(hasSetTextAction()).performTextInput(digits)
        compose.onNode(hasText("OK") and hasClickAction()).performClick()
    }

    private fun askThePin() {
        compose.onNode(hasText("Enter the PIN") and hasClickAction()).performClick()
        waitFor("PIN")
    }

    @Test
    fun aGuideOnItsWayIsNotToldAsAProgrammeWithoutARating() {
        open()
        waitFor("Checking the programme")
        assertFalse(shows("No rating, on a channel for adults"))

        shown.value = RatedProgramme(START, null, isOnAdultChannel = true)
        waitFor("No rating, on a channel for adults")
        assertFalse(shows("Checking the programme"))

        shown.value = RatedProgramme(START, 16, isOnAdultChannel = false)
        waitFor("Meant for ages 16 and over")
        assertEquals(0, engine.preparations)
    }

    /** The next programme above the cap is asked for anew, by a touch: nothing opens over the picture by itself. */
    @Test
    fun thePinIsAskedForAgainForTheNextProgramme() {
        shown.value = RatedProgramme(START, 16, isOnAdultChannel = false)
        open()
        waitFor("Meant for ages 16 and over")
        askThePin()
        type("2468")
        waitFor("That is not the PIN.")
        assertTrue(session.playback.value is LivePlayback.Blocked)
        type("1379")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertFalse(shows("PIN"))
        assertEquals(1, engine.preparations)

        shown.value = RatedProgramme(START + Duration.parse("1h"), 18, isOnAdultChannel = false)
        waitFor("Meant for ages 18 and over")
        assertFalse("still the one stream", engine.state.value == PlaybackState.Playing)
        assertFalse(shows("PIN"))
        askThePin()
        type("1379")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertEquals(2, engine.preparations)
    }

    /** The PIN was for a programme nobody knew: the first one that is known is looked at. */
    @Test
    fun aGuideThatComesAfterThePinBlocksWhatIsAboveTheCap() {
        open()
        waitFor("Checking the programme")
        askThePin()
        type("1379")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }

        shown.value = RatedProgramme(START, 16, isOnAdultChannel = false)
        waitFor("Meant for ages 16 and over")
        assertFalse(engine.state.value == PlaybackState.Playing)
        assertEquals(1, engine.preparations)
    }

    /** The question was for the one before: its PIN does not open the next. */
    @Test
    fun aQuestionLeftOpenGoesWithItsProgramme() {
        shown.value = RatedProgramme(START, 16, isOnAdultChannel = false)
        open()
        waitFor("Meant for ages 16 and over")
        askThePin()
        shown.value = RatedProgramme(START + Duration.parse("1h"), 18, isOnAdultChannel = false)
        waitFor("Meant for ages 18 and over")
        waitFor("the question is gone") { !shows("PIN") }
        assertEquals(0, engine.preparations)
    }

    private companion object {
        val START = Instant.parse("2026-01-01T20:00:00Z")
    }
}

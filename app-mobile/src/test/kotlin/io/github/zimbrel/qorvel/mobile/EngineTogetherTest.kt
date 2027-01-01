package io.github.zimbrel.qorvel.mobile

import androidx.activity.ComponentDialog
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The engine of a channel chosen from its menu, through the screens of the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class EngineTogetherTest : OpenedAppTest() {
    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun choose(engine: String, of: String) {
        openMenuOf(of)
        press("Playback engine…")
        waitFor("the engines") { isAsked("Media3") }
        press(engine)
    }

    private fun isChosen(engine: String) = compose.onAllNodes(hasText(engine) and isSelected()).fetchSemanticsNodes().isNotEmpty()

    private fun waitForStreams(count: Int) = waitFor("$count streams") { engine.preparations == count && engine.state.value == PlaybackState.Playing }

    @Test
    fun theChannelThatPlaysGoesOnWithTheEngineChosenAndTheOthersAreLeftAsTheyAre() {
        watch()
        choose("libVLC", of = "Channel 1")
        waitForStreams(2)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        waitFor("it is told") { words().any { it.startsWith("Engine of") && "Channel 1" in it && it.endsWith("libVLC") } }

        openMenuOf("Channel 1")
        press("Playback engine…")
        waitFor("the one it has") { isChosen("libVLC") }
        press("libVLC")
        moment()
        assertEquals("the same again changes nothing", 2, engine.preparations)

        compose.onNode(hasText("Channel 2") and hasClickAction()).performClick()
        waitForStreams(3)
        assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)
        choose("Media3", of = "Channel 1")
        waitFor("it is told") { words().any { it.startsWith("Engine of") && it.endsWith("Media3") } }
        moment()
        assertEquals("of a channel that does not play", 3, engine.preparations)
    }

    /** Known before the first stream: none is opened with the wrong engine first. */
    @Test
    fun theChoiceHoldsOnceTheAppWasLeftOrClosed() {
        watch()
        choose("libVLC", of = "Channel 1")
        waitForStreams(2)
        val engines = application.engines.size
        controller.pause().stop()
        controller.restart().resume()
        waitFor("it plays again") { application.engines.size == engines + 1 && engine.state.value == PlaybackState.Playing }
        assertEquals(EngineChoice.LIBVLC to 1, engine.item?.engine to engine.preparations)
        openOnceKilled()
        waitFor("it plays again") { application.engines.size == engines + 2 && engine.state.value == PlaybackState.Playing }
        assertEquals(EngineChoice.LIBVLC to 1, engine.item?.engine to engine.preparations)
    }

    /** Media3 reads every channel there: no choice is offered, and the one that was made comes back once the proxy is gone. */
    @Test
    fun behindAProxyTheEntryIsGoneAndTheChoiceIsKept() {
        watch()
        choose("libVLC", of = "Channel 1")
        waitForStreams(2)
        System.setProperty("http.proxyHost", "proxy.invalid")
        try {
            openMenuOf("Channel 1")
            waitFor("the menu") { isAsked("Rename") }
            assertFalse(isAsked("Playback engine…"))
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
            waitFor("it is closed") { !isAsked("Rename") }
            play("Channel 2", streams = 3)
            play("Channel 1", streams = 4)
            assertEquals(EngineChoice.MEDIA3, engine.item?.engine)
        } finally {
            System.clearProperty("http.proxyHost")
        }
        play("Channel 2", streams = 5)
        play("Channel 1", streams = 6)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        openMenuOf("Channel 1")
        press("Playback engine…")
        waitFor("the one it had") { isChosen("libVLC") }
    }

    /** Between the menu and the touch: nothing is kept that would have no effect. */
    @Test
    fun aProxyThatComesOverTheEnginesEmptiesTheirList() {
        watch()
        openMenuOf("Channel 1")
        press("Playback engine…")
        waitFor("the engines") { isAsked("Media3") }
        System.setProperty("http.proxyHost", "proxy.invalid")
        try {
            press("libVLC")
            moment()
            assertFalse(isAsked("Media3"))
            assertTrue(graph.data.engines.chosen.value.isEmpty())
            assertEquals(1, engine.preparations)
        } finally {
            System.clearProperty("http.proxyHost")
        }
        (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        choose("libVLC", of = "Channel 1")
        waitForStreams(2)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }

    private fun play(channel: String, streams: Int) {
        compose.onNode(hasText(channel) and hasClickAction()).performClick()
        waitForStreams(streams)
    }

    private fun <T> ended(what: String, change: Deferred<T>): T {
        waitFor(what) { change.isCompleted }
        return runBlocking { change.await() }
    }

    /** The choice is the device's: the one who comes in while the channel plays has it from the first stream, once the one before is closed. */
    @Test
    fun theNextProfileHasTheEngineChosenBeforeWhileTheChannelPlays() {
        val viewers = graph.data.viewers
        watch()
        choose("libVLC", of = "Channel 1")
        waitForStreams(2)
        val before = engine
        val engines = application.engines.size
        assertTrue(ended("the profile", viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null)).isMade)
        val child = runBlocking { viewers.all.first() }.single { it.isChild }
        assertEquals("nothing is opened before it is in use", engines to 2, application.engines.size to engine.preparations)
        assertTrue(ended("it is in use", viewers.use(child.id)))
        waitFor("it plays for it") { viewers.current.value?.profile?.id == child.id && application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertTrue("the former one is released", runCatching { before.stop() }.isFailure)
        assertEquals("one stream, with the engine chosen", EngineChoice.LIBVLC to 1, engine.item?.engine to engine.preparations)
        assertEquals("one engine", engines + 1, application.engines.size)
    }

    @Test
    fun aChildIsAskedForThePin() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first().single { it.isChild }.id).await())
        }
        watch()
        choose("libVLC", of = "Channel 1")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        moment()
        assertEquals("nothing changes before it", EngineChoice.AUTOMATIC to 1, engine.item?.engine to engine.preparations)
        assertTrue(graph.data.engines.chosen.value.isEmpty())
        typePin("1379")
        waitForStreams(2)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }
}

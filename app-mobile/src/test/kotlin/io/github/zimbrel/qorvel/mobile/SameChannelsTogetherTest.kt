package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two sources that have a channel in common: the viewer says so, and one takes over when the other fails. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SameChannelsTogetherTest : OpenedAppTest() {
    override fun prepare() {
        super.prepare()
        runBlocking {
            server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Channel 1\nhttp://other.invalid/1\n").build())
            graph.data.importer.await().import(graph.data.sources.await().add("Travel", null, SourceSecrets.M3u(server.url("/b.m3u").toString())))
        }
    }

    private fun press(text: String) {
        val asked = hasText(text) and hasClickAction()
        waitFor(text) { compose.onAllNodes(asked).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(asked).onFirst().performClick()
        compose.waitForIdle()
    }

    /** The words on the screen, without the marks that set the names of the provider apart. */
    private fun said() = words().map { text -> text.filterNot { it in "\u2068\u2069" } }

    private fun openThem() {
        awaitInTheMenu("Settings")
        goTo("Settings")
        press("Organise")
        press("Duplicate channels")
        waitFor("what there is to confirm") { "To confirm" in words() }
    }

    private fun variants() = runBlocking { graph.data.overlayEditor.await().profile(graph.data.viewers.all.first().first().id).variants.all() }

    @Test
    fun oneIsConfirmedFromTheSettingsThenTakesOverThenIsSeparated() {
        watch()
        goTo("Settings")
        press("Organise")
        waitFor("how many there are") { "1 to review" in words() }
        press("Duplicate channels")
        press("Channel 1")
        waitFor("it is asked") { isAsked("Are these the same channel?") }
        assertTrue("nothing changes before the answer", variants().isEmpty())
        press("Yes, the same channel")
        waitFor("it is told") { "Channel 1: one source now takes over from the other." in said() }
        waitFor("it is among the linked ones") { "Linked" in words() && "To confirm" !in words() }
        assertEquals("what plays was left alone", 1, engine.preparations)

        goTo("TV")
        assertEquals("http://stream.invalid/1", engine.item?.url)
        compose.onNode(hasContentDescription("Choose quality")).performClick()
        press("Travel")
        waitFor("the one chosen plays") { engine.item?.url == "http://other.invalid/1" }
        assertFalse("${words()}", "Switched to Travel" in words())
        compose.onNode(hasContentDescription("Choose quality")).performClick()
        press("List")
        waitFor("that of the line is back") { engine.item?.url == "http://stream.invalid/1" }
        engine.fail(PlaybackError.NETWORK)
        waitFor("the other source plays") { engine.item?.url == "http://other.invalid/1" }
        waitFor("it is told") { "Switched to Travel" in words() }
        waitFor("the line is the one asked for, and known to be an ordinary one") { graph.mayStayOver.value == graph.live.last && graph.live.last != null }

        goTo("Settings")
        if ("Linked" !in words()) {
            press("Organise")
            press("Duplicate channels")
        }
        waitFor("the linked ones") { "Linked" in words() }
        press("Channel 1")
        press("Separate")
        waitFor("it is told") { "Channel 1: no longer linked." in said() }
        assertTrue(variants().isEmpty())
    }

    private fun menuEntry(): Boolean {
        compose.onAllNodes(hasContentDescription("Actions for", substring = true) and hasContentDescription("Channel 1", substring = true)).onFirst().performClick()
        compose.waitForIdle()
        moment()
        return isAsked("Also at Travel…") || isAsked("Also at List…")
    }

    @Test
    fun oneIsRefusedFromTheMenuOfTheChannelAndNoLongerProposed() {
        watch()
        waitFor("the menu") { words().any { "Actions for" in it && "Channel 1" in it } }
        assertTrue("${words()}", menuEntry())
        press(if (isAsked("Also at Travel…")) "Also at Travel…" else "Also at List…")
        press("No, not the same")
        waitFor("it is told") { "Channel 1 is no longer proposed as a duplicate." in said() }
        waitFor("nothing asks") { !isAsked("Are these the same channel?") }
        assertFalse(menuEntry())
        assertTrue(variants().isEmpty())
    }

    /** It is the same for every profile. */
    @Test
    fun aChildGivesItsPin() {
        runBlocking {
            assertTrue(graph.data.viewers.source.create("Tim", checkNotNull(Pin.of("4826")), null).await().isMade)
            assertTrue(graph.data.viewers.use(graph.data.viewers.all.first().single { it.isChild }.id).await())
        }
        open()
        openThem()
        press("Channel 1")
        press("Yes, the same channel")
        waitFor("its PIN is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(variants().isEmpty())
        typePin("4826")
        waitFor("it is made") { variants().size == 1 }
    }
}

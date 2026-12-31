package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUP_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** The playlist watched last, found again at the next launch, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class LastPlaylistAppTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()

    private fun last(profile: String) = runBlocking { graph.lastPlaylist(profile).first() }

    /** Two playlists, the second one with Epsilon, that the list shows. */
    private fun opened() {
        graph = app.start(key)
        app.answer("/play") { app.heldStream() }
        showPortal()
        runBlocking {
            assertEquals(SettingEnd.DONE, graph.chooseStartScreen(StartScreen.LIST).await())
            val epsilon = graph.channelLists().filterNotNull().first().channels.entries.single { it.value.name == "Epsilon" }.key
            of(inUse()).playlists.create("Matin", emptyList())
            of(inUse()).playlists.create("Soirée", listOf(Delivered(epsilon, "Epsilon", null)))
            graph.channelLists().filterNotNull().first { it.playlists.size == 2 }
        }
        compose.waitForIdle()
    }

    private fun tap(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** From the list, the remote in the column of the groups. */
    private fun watchTheEvening() {
        press(Remote.UP, Remote.UP)
        awaitCursor("Soirée")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), TIMEOUT_MS)
    }

    @Test
    fun theColumnOpensOnItAtTheNextLaunch() {
        opened()
        press(Remote.LEFT)
        assertEquals("nothing was watched yet", emptyList<Any>(), compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG)).fetchSemanticsNodes().filter { "Soirée" in "${it.config}" })
        watchTheEvening()
        compose.waitUntil(TIMEOUT_MS) { last(inUse()) != null }
        close()
        graph = app.start(key)
        app.routes()
        show()
        awaitCursor("Delta")
        press(Remote.LEFT)
        awaitCursor("Soirée")
        assertTrue("nothing plays until it is chosen", app.routes().none { it == "/play" })
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), TIMEOUT_MS)
    }

    /** Left goes to the column as soon as there is a list: it is not shown before it is known which playlist the column opens on. */
    @Test
    fun theListWaitsForTheOneItsColumnOpensOn() {
        opened()
        runBlocking { graph.playlistWatched(inUse(), of(inUse()).playlists.all().entries.single { it.value.name == "Soirée" }.key).join() }
        close()
        graph = app.start(key)
        val late = AtomicBoolean()
        app.beforeSetting = { if (it.startsWith("last_playlist:") && late.compareAndSet(false, true)) Thread.sleep(3_000) }
        show()
        awaitCursor("Delta")
        press(Remote.LEFT)
        awaitCursor("Soirée")
        assertTrue("it was read late", late.get())
    }

    /** The guide too, over the whole app: what was watched is told it as it is told to the list. */
    @Test
    fun theColumnOfTheGuideOpensOnItToo() {
        opened()
        runBlocking { graph.playlistWatched(inUse(), of(inUse()).playlists.all().entries.single { it.value.name == "Soirée" }.key).join() }
        tap(Key.Guide)
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        compose.waitForIdle()
        tap(Key.Back)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(GUIDE_GROUP_TAG), useUnmergedTree = true).fetchSemanticsNodes().any { "Soirée" in "${it.config}" } }
        assertTrue(app.routes().none { it == "/play" })
    }

    @Test
    fun itGoesWithTheHistoryAndWithItsProfile() {
        graph = app.start(key)
        showPortal()
        val other = create("Léa")
        runBlocking {
            listOf(inUse(), other).forEach { graph.playlistWatched(it, "evening").join() }
            assertEquals(listOf("evening", "evening"), listOf(inUse(), other).map(::last))
            assertEquals(SettingEnd.DONE, graph.clearWatched(inUse()).await())
            assertEquals(listOf(null, "evening"), listOf(inUse(), other).map(::last))
            assertTrue(graph.deleteProfile(other).await())
        }
        compose.waitUntil(TIMEOUT_MS) { last(other) == null }
    }
}

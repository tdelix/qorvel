package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUP_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.BANNER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The channel in the window, asked for again from another group: the whole screen is in that group, on the same stream. */
@OptIn(ExperimentalTestApi::class)
class PlaylistInTheWindowTest : ProfilesAppTest() {

    private val seen = mutableListOf<String>()

    /** How many times an address, then a stream, was asked for: each is one more connection for the provider. */
    private fun asked(): List<Int> {
        seen += app.routes()
        return listOf(seen.count { it == "/portal.php#create_link" }, seen.count { it == "/play" })
    }

    /** Delta, Epsilon and Zeta in their genre; a playlist of Epsilon then Delta. */
    private fun opened() {
        graph = app.start(AesGcmCipher.sessionKey())
        app.answer("/play") { app.heldStream() }
        showPortal("Delta", "Epsilon", "Zeta")
        runBlocking {
            val channels = graph.channelLists().filterNotNull().first().channels.entries.associate { it.value.name to it.key }
            of(inUse()).playlists.create("Soirée", listOf("Epsilon", "Delta").map { Delivered(channels.getValue(it), it) })
            graph.channelLists().filterNotNull().first { it.playlists.size == 1 }
        }
        compose.waitForIdle()
    }

    private fun awaitPlaying() {
        compose.waitUntilExactlyOneExists(hasTestTag(INSET_TAG), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { asked()[1] == 1 }
    }

    private fun awaitBanner(channel: String) = compose.waitUntilAtLeastOneExists(hasText(channel, substring = true) and (hasTestTag(BANNER_TAG) or hasAnyAncestor(hasTestTag(BANNER_TAG))), TIMEOUT_MS)

    private fun key(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** The whole screen on Epsilon, on the stream of the window; then Channel + leads to [next]. */
    private fun assertWatchedIn(next: String) {
        compose.waitUntilDoesNotExist(hasTestTag(INSET_TAG), TIMEOUT_MS)
        awaitBanner("Epsilon")
        assertEquals("the same connection", listOf(1, 1), asked())
        key(Key.ChannelUp)
        awaitBanner(next)
    }

    @Test
    fun fromItsGroupToAPlaylist() {
        opened()
        press(Remote.DOWN, Remote.OK)
        awaitPlaying()
        press(Remote.LEFT, Remote.UP, Remote.UP)
        awaitCursor("Soirée")
        press(Remote.RIGHT)
        awaitCursor("Epsilon")
        press(Remote.OK)
        assertWatchedIn(next = "Delta")
    }

    @Test
    fun fromAPlaylistToItsGroup() {
        opened()
        press(Remote.LEFT, Remote.UP, Remote.UP)
        awaitCursor("Soirée")
        press(Remote.RIGHT, Remote.OK)
        awaitPlaying()
        press(Remote.LEFT, Remote.DOWN, Remote.DOWN, Remote.RIGHT, Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.OK)
        assertWatchedIn(next = "Zeta")
    }

    @Test
    fun fromItsGroupToAPlaylistInTheGuide() {
        opened()
        press(Remote.DOWN, Remote.OK)
        awaitPlaying()
        key(Key.Guide)
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        // On a line still to be read, Left would wait for it, and Up would take its place.
        compose.waitUntilAtLeastOneExists(hasText("Aucun programme dans le guide") and hasAnyAncestor(hasTestTag(GUIDE_TAG)), TIMEOUT_MS)
        press(Remote.LEFT, Remote.UP, Remote.UP)
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_GROUP_TAG) and hasText("Soirée"), TIMEOUT_MS)
        press(Remote.RIGHT, Remote.OK)
        assertWatchedIn(next = "Delta")
    }
}

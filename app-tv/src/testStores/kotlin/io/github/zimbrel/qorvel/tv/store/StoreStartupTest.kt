package io.github.zimbrel.qorvel.tv.store

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.tv.ProfilesAppTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A build its store updates starts without asking anything of an update server, and its settings offer no update. */
@OptIn(ExperimentalTestApi::class)
class StoreStartupTest : ProfilesAppTest() {

    /** Where the GitHub build would ask for its releases: the local server, whose requests are kept. */
    private fun serveReleases() {
        app.updateApiUrl = app.address("").removeSuffix("/")
    }

    private fun updateRequests() = app.routes().filter { it.startsWith("/repos/") }

    @Test
    fun theAppStartsWithoutAskingForAnUpdate() {
        serveReleases()
        graph = app.start()
        showPortal()
        awaitCursor("Delta")
        compose.waitForIdle()

        assertNull(graph.updates)
        assertEquals("requests to the update API", emptyList<String>(), updateRequests())
    }

    /** The version alone, which OK does nothing on. */
    @Test
    fun theApplicationSectionOffersNoUpdate() {
        serveReleases()
        graph = app.start()
        showPortal()
        openSettings("Application")
        press(Remote.RIGHT)
        awaitFocus("Mise à jour")
        compose.onNode(hasText("Version installée", substring = true)).assertExists()
        compose.onNode(hasText(SEARCH, substring = true)).assertDoesNotExist()
        press(Remote.OK)
        compose.waitForIdle()
        compose.onNode(hasText(TEST_VERSIONS)).assertDoesNotExist()
        assertEquals("requests to the update API", emptyList<String>(), updateRequests())
    }

    private companion object {
        const val SEARCH = "rechercher une nouvelle version"
        const val TEST_VERSIONS = "Versions de test"
    }
}
